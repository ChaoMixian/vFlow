package com.chaomixian.vflow.api.server

import android.content.Context
import com.chaomixian.vflow.api.model.*
import com.chaomixian.vflow.core.execution.ExecutionState
import com.chaomixian.vflow.core.execution.ExecutionStateBus
import com.chaomixian.vflow.core.execution.WorkflowExecutor
import com.chaomixian.vflow.core.logging.LogManager
import com.chaomixian.vflow.core.workflow.WorkflowManager
import com.chaomixian.vflow.core.workflow.model.ActionStep
import com.chaomixian.vflow.core.workflow.model.Workflow
import com.chaomixian.vflow.core.module.ModuleRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 执行启动 seam。生产实现包装 [WorkflowExecutor.executeInstance]，测试实现返回可控句柄。
 */
fun interface ExecutionLauncher {
    fun launch(workflow: Workflow): ExecutionHandle?
}

/**
 * [ExecutionLauncher] 返回的执行句柄。API 层只能通过它取消或等待真实终态。
 */
interface ExecutionHandle {
    val instanceId: String

    fun cancel()

    suspend fun awaitTerminal(): ExecutionState
}

internal class WorkflowExecutorExecutionLauncher(
    private val context: Context
) : ExecutionLauncher {
    override fun launch(workflow: Workflow): ExecutionHandle? {
        val instance = WorkflowExecutor.executeInstance(
            workflow = workflow,
            context = context,
            triggerStepId = workflow.manualTrigger()?.id
        ) ?: return null

        return object : ExecutionHandle {
            override val instanceId: String = instance.instanceId

            override fun cancel() = instance.cancel()

            override suspend fun awaitTerminal(): ExecutionState = instance.awaitTerminal()
        }
    }
}

/**
 * 执行管理器。
 *
 * 阶段 A 中 `ExecutionInstance` 是唯一执行权威；这里的记录只缓存从实例句柄与
 * [ExecutionStateBus] 投影出的元数据。
 */
class ExecutionManager(
    private val workflowManager: WorkflowManager,
    private val launcher: ExecutionLauncher = WorkflowExecutorExecutionLauncher(workflowManager.context),
    stateFlow: SharedFlow<ExecutionState> = ExecutionStateBus.stateFlow,
    scope: CoroutineScope? = null,
    private val ownsScope: Boolean = scope == null,
    private val stopTimeoutMillis: Long = 5_000L,
    private val logFileResolver: (String) -> File? = {
        LogManager.executionLogFiles(workflowManager.context).resolve(it)
    }
) {

    private val executionScope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val executions = ConcurrentHashMap<String, ExecutionProjection>()
    private val mutex = Mutex()
    @Volatile
    private var closed = false

    init {
        executionScope.launch(start = CoroutineStart.UNDISPATCHED) {
            stateFlow.collect { state ->
                applyState(state.executionInstanceId, state)
            }
        }
    }

    /**
     * 关闭管理器。只取消自身创建的 scope；注入 scope 的生命周期由调用方负责。
     * 幂等，重复调用不会报错。
     */
    fun close() {
        if (closed) return
        closed = true
        if (ownsScope) {
            executionScope.cancel()
        }
    }

    /**
     * 执行工作流。
     *
     * `async=true` 立即返回 `running` 句柄；`async=false` 是兼容窗口内的行为，
     * 会等待真实终态后返回，后续阶段将废弃该字段。
     */
    suspend fun executeWorkflow(
        workflowId: String,
        inputVariables: Map<String, VObjectDto>? = null,
        async: Boolean = true,
        timeout: Int? = null
    ): ExecutionDetail {

        val workflow = workflowManager.getWorkflow(workflowId)
            ?: throw IllegalArgumentException("Workflow not found")

        // 注意：通过API执行时，允许执行禁用的工作流（用户手动触发）
        // 只有自动触发器（如定时器、事件）才需要检查isEnabled状态

        val handle = launcher.launch(workflow)
            ?: throw IllegalStateException("Workflow is already running")
        val startedAt = System.currentTimeMillis()
        val projection = ExecutionProjection(
            handle = handle,
            record = ExecutionRecord(
                executionId = handle.instanceId,
                workflowId = workflow.id,
                workflowName = workflow.name,
                status = ExecutionStatus.RUNNING,
                startedAt = startedAt,
                completedAt = null,
                duration = null,
                triggeredBy = "manual",
                error = null
            ),
            steps = workflow.steps.toList()
        )
        executions[handle.instanceId] = projection

        executionScope.launch {
            val terminal = try {
                handle.awaitTerminal()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            applyState(handle.instanceId, terminal)
        }

        if (async) {
            return projection.toDetail()
        }

        applyState(handle.instanceId, handle.awaitTerminal())
        return getExecutionDetail(handle.instanceId) ?: projection.toDetail()
    }

    /**
     * 停止执行。只对运行中的实例生效，等待真实终态至多 [stopTimeoutMillis]。
     */
    suspend fun stopExecution(executionId: String): Boolean {
        val projection = executions[executionId] ?: return false
        if (projection.record.status != ExecutionStatus.RUNNING) {
            return false
        }

        projection.handle.cancel()

        val terminal = withTimeoutOrNull(stopTimeoutMillis) {
            projection.handle.awaitTerminal()
        }

        if (terminal != null) {
            applyState(executionId, terminal)
            return true
        }

        // 恰好完成的实例可能已由终态观察协程投影；只有确实没有终态时才报告超时。
        return executions[executionId]?.record?.status?.let { it != ExecutionStatus.RUNNING } ?: false
    }

    /**
     * 获取执行详情。
     */
    fun getExecutionDetail(executionId: String): ExecutionDetail? {
        return executions[executionId]?.toDetail()
    }

    /**
     * 获取执行日志。
     *
     * 日志来自终态 [ExecutionState] 携带的实例日志引用。读取复用
     * [LogManager.readLogTail] 的尾部上限，按行投影为 API [LogEntry]；
     * 引用缺失、不可解析或不可读时返回空列表与 `total=0`。
     */
    fun getExecutionLogs(
        executionId: String,
        level: LogLevel? = null,
        stepIndex: Int? = null,
        limit: Int = 100,
        offset: Int = 0
    ): ExecutionLogsResponse {
        val projection = executions[executionId]
        val reference = projection?.logFile
        val text = reference
            ?.let { runCatching { logFileResolver(it) }.getOrNull() }
            ?.let(LogManager::readLogTail)
            .orEmpty()

        return ExecutionLogProjection.project(
            text = text,
            startedAt = projection?.record?.startedAt ?: System.currentTimeMillis(),
            level = level,
            stepIndex = stepIndex,
            limit = limit,
            offset = offset
        )
    }

    /**
     * 列出执行记录。
     */
    fun listExecutions(
        workflowId: String? = null,
        status: ExecutionStatus? = null,
        limit: Int = 20,
        offset: Int = 0
    ): ExecutionListResponse {
        var filtered = executions.values.map { it.record }

        // 应用过滤器
        if (workflowId != null) {
            filtered = filtered.filter { it.workflowId == workflowId }
        }
        if (status != null) {
            filtered = filtered.filter { it.status == status }
        }

        // 按时间倒序排序
        filtered = filtered.sortedByDescending { it.startedAt }

        val total = filtered.size
        val paginated = filtered.drop(offset).take(limit)

        return ExecutionListResponse(
            executions = paginated,
            total = total,
            limit = limit,
            offset = offset
        )
    }

    /**
     * 删除执行历史。运行中的记录持有执行句柄，不得删除。
     */
    fun deleteExecutionHistory(
        executionId: String? = null,
        workflowId: String? = null,
        olderThan: Long? = null
    ): Int {
        val candidates = when {
            executionId != null -> setOf(executionId)
            workflowId != null -> executions
                .filter { it.value.record.workflowId == workflowId }
                .keys
            olderThan != null -> executions
                .filter { it.value.record.startedAt < olderThan }
                .keys
            else -> emptySet()
        }

        val toDelete = candidates.filter { id ->
            executions[id]?.record?.status != ExecutionStatus.RUNNING
        }

        toDelete.forEach { executions.remove(it) }

        return toDelete.size
    }

    /**
     * 清理旧的执行记录。
     */
    suspend fun cleanupOldExecutions(maxAge: Long = 86400000L * 7) { // 7天
        val now = System.currentTimeMillis()
        val oldExecutions = executions
            .filter {
                it.value.record.status != ExecutionStatus.RUNNING &&
                    now - it.value.record.startedAt > maxAge
            }
            .keys

        mutex.withLock {
            oldExecutions.forEach { executions.remove(it) }
        }
    }

    /**
     * 获取统计信息。
     */
    fun getStats(): ExecutionStats {
        val allExecutions = executions.values.map { it.record }
        val now = System.currentTimeMillis()
        val todayStart = now - (now % 86400000L)

        return ExecutionStats(
            totalExecutions = allExecutions.size,
            runningExecutions = allExecutions.count { it.status == ExecutionStatus.RUNNING },
            todayExecutions = allExecutions.count { it.startedAt >= todayStart },
            successfulExecutions = allExecutions.count { it.status == ExecutionStatus.COMPLETED },
            failedExecutions = allExecutions.count { it.status == ExecutionStatus.FAILED }
        )
    }

    private fun applyState(executionId: String, state: ExecutionState) {
        if (closed) return
        if (state.executionInstanceId != executionId) return

        executions.computeIfPresent(executionId) { _, current ->
            if (current.record.status != ExecutionStatus.RUNNING) {
                return@computeIfPresent current
            }

            when (state) {
                is ExecutionState.Running -> current.copy(currentStepIndex = state.stepIndex)
                is ExecutionState.Finished -> current.toTerminal(state, ExecutionStatus.COMPLETED)
                is ExecutionState.Failure -> current.toTerminal(
                    state = state,
                    status = ExecutionStatus.FAILED,
                    stepIndex = state.stepIndex
                )
                is ExecutionState.Cancelled -> current.toTerminal(state, ExecutionStatus.CANCELLED)
            }
        }
    }

    private fun ExecutionProjection.toTerminal(
        state: ExecutionState,
        status: ExecutionStatus,
        stepIndex: Int = currentStepIndex
    ): ExecutionProjection {
        val now = System.currentTimeMillis()
        return copy(
            record = record.copy(
                status = status,
                completedAt = now,
                duration = (now - record.startedAt).coerceAtLeast(0L),
                error = when (state) {
                    is ExecutionState.Failure -> state.errorMessage
                        ?.takeIf { it.isNotBlank() }
                        ?: "Workflow failed at step ${state.stepIndex + 1}"
                    else -> null
                }
            ),
            currentStepIndex = stepIndex,
            logFile = when (state) {
                is ExecutionState.Finished -> state.logFile
                is ExecutionState.Failure -> state.logFile
                is ExecutionState.Cancelled -> state.logFile
                is ExecutionState.Running -> null
            },
            terminal = state
        )
    }

    private fun ExecutionProjection.toDetail(): ExecutionDetail {
        val step = steps.getOrNull(currentStepIndex)
        val error = record.error?.let {
            ErrorResponse(
                title = "Execution Error",
                message = it,
                stepIndex = (terminal as? ExecutionState.Failure)?.stepIndex
            )
        }

        return ExecutionDetail(
            executionId = record.executionId,
            workflowId = record.workflowId,
            workflowName = record.workflowName,
            status = record.status,
            currentStepIndex = currentStepIndex,
            totalSteps = steps.size,
            currentStep = step?.let {
                CurrentStepInfo(
                    id = it.id,
                    moduleId = it.moduleId,
                    name = moduleName(it)
                )
            },
            startedAt = record.startedAt,
            completedAt = record.completedAt,
            duration = record.duration,
            outputs = emptyMap(), // 阶段 B 不提供实例输出，不伪造
            error = error,
            variables = emptyMap() // 阶段 B 不提供实例变量，不伪造
        )
    }

    private fun moduleName(step: ActionStep): String {
        return runCatching { ModuleRegistry.getModule(step.moduleId)?.metadata?.name }
            .getOrNull()
            ?: step.moduleId
    }

    private data class ExecutionProjection(
        val handle: ExecutionHandle,
        val record: ExecutionRecord,
        val steps: List<ActionStep>,
        val currentStepIndex: Int = -1,
        val logFile: String? = null,
        val terminal: ExecutionState? = null
    )
}

/**
 * 执行统计
 */
data class ExecutionStats(
    val totalExecutions: Int,
    val runningExecutions: Int,
    val todayExecutions: Int,
    val successfulExecutions: Int,
    val failedExecutions: Int
)
