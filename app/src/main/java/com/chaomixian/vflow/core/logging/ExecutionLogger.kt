// 文件: main/java/com/chaomixian/vflow/core/logging/ExecutionLogger.kt
package com.chaomixian.vflow.core.logging

import android.content.Context
import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.execution.ExecutionState
import com.chaomixian.vflow.core.execution.ExecutionStateBus
import com.chaomixian.vflow.core.module.ModuleRegistry
import com.chaomixian.vflow.core.workflow.WorkflowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 监听工作流执行状态并记录日志。
 *
 * 进程级单例：首次 [initialize] 后持续订阅 [ExecutionStateBus]，重复初始化是幂等的。
 * 使用 `collect` 顺序消费状态，避免 collectLatest 在连续终态下取消上一条日志写入。
 * 日志器不随任何服务销毁，调用方不要在 onDestroy 中调用 [stop]。
 */
object ExecutionLogger {
    private const val TAG = "ExecutionLogger"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var started = false
    private var job: Job? = null
    private lateinit var appContext: Context
    private lateinit var workflowManager: WorkflowManager

    /** 测试注入点；为 null 时走生产写日志路径。 */
    @Volatile
    internal var recordOverride: ((ExecutionState) -> Unit)? = null

    /**
     * 启动进程级日志记录。重复调用只记录一次 debug，不会重复订阅。
     */
    @Synchronized
    fun initialize(context: Context) {
        if (started) {
            DebugLogger.d(TAG, "ExecutionLogger already initialized; ignoring duplicate initialize()")
            return
        }
        val applicationContext = context.applicationContext
        appContext = applicationContext
        workflowManager = WorkflowManager(applicationContext)
        job = scope.launch {
            ExecutionStateBus.stateFlow.collect { state ->
                record(appContext, state)
            }
        }
        started = true
    }

    /**
     * 停止订阅，仅供测试和显式关闭使用。
     * 日志器是进程级组件，调用方服务不应在 onDestroy 中调用；服务销毁不代表进程结束。
     */
    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
        started = false
    }

    internal fun record(context: Context, state: ExecutionState) {
        recordOverride?.invoke(state) ?: writeLog(context, state)
    }

    private fun writeLog(context: Context, state: ExecutionState) {
        // 根据不同的执行状态，记录相应的日志
        when (state) {
            is ExecutionState.Finished -> {
                val workflow = workflowManager.getWorkflow(state.workflowId)
                if (workflow != null) {
                    LogManager.addLog(
                        LogEntry(
                            workflowId = workflow.id,
                            workflowName = workflow.name,
                            timestamp = System.currentTimeMillis(),
                            status = LogStatus.SUCCESS,
                            message = context.getString(R.string.log_message_execution_completed),
                            logFile = state.logFile,
                            messageKey = LogMessageKey.EXECUTION_COMPLETED
                        )
                    )
                }
            }
            is ExecutionState.Cancelled -> {
                val workflow = workflowManager.getWorkflow(state.workflowId)
                if (workflow != null) {
                    LogManager.addLog(
                        LogEntry(
                            workflowId = workflow.id,
                            workflowName = workflow.name,
                            timestamp = System.currentTimeMillis(),
                            status = LogStatus.CANCELLED,
                            message = context.getString(R.string.log_message_execution_cancelled),
                            logFile = state.logFile,
                            messageKey = LogMessageKey.EXECUTION_CANCELLED
                        )
                    )
                }
            }
            is ExecutionState.Failure -> {
                // 当工作流执行失败时
                val workflow = workflowManager.getWorkflow(state.workflowId)
                if (workflow != null) {
                    // 尝试获取失败步骤的模块名称，以提供更详细的日志
                    val failedStep = workflow.steps.getOrNull(state.stepIndex)
                    val moduleName = failedStep?.let {
                        ModuleRegistry.getModule(it.moduleId)?.metadata?.getLocalizedName(context)
                    } ?: context.getString(R.string.ui_inspector_unknown)
                    val stepNumber = (state.stepIndex + 1).toString()
                    LogManager.addLog(
                        LogEntry(
                            workflowId = workflow.id,
                            workflowName = workflow.name,
                            timestamp = System.currentTimeMillis(),
                            status = LogStatus.FAILURE,
                            // 在日志消息中包含失败的步骤和模块名称
                            message = context.getString(
                                R.string.log_message_execution_failed_at_step,
                                stepNumber,
                                moduleName
                            ),
                            logFile = state.logFile,
                            messageKey = LogMessageKey.EXECUTION_FAILED_AT_STEP,
                            messageArgs = listOf(stepNumber, moduleName)
                        )
                    )
                }
            }
            is ExecutionState.Running -> {
                // 通常只记录结束状态，但也可以在这里记录开始
            }
        }
    }
}
