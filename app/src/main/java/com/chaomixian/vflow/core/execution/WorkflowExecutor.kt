// 文件: main/java/com/chaomixian/vflow/core/execution/WorkflowExecutor.kt
package com.chaomixian.vflow.core.execution

import android.content.Context
import android.os.Parcelable
import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.locale.LocaleManager
import com.chaomixian.vflow.core.locale.longToast
import com.chaomixian.vflow.core.logging.ExecutionLogFiles
import com.chaomixian.vflow.core.logging.LogEntry
import com.chaomixian.vflow.core.logging.LogManager
import com.chaomixian.vflow.core.logging.LogMessageKey
import com.chaomixian.vflow.core.logging.LogStatus
import com.chaomixian.vflow.core.module.*
import com.chaomixian.vflow.core.types.VObject
import com.chaomixian.vflow.core.types.VTypeRegistry
import com.chaomixian.vflow.core.types.VObjectFactory
import com.chaomixian.vflow.core.types.basic.VNull
import com.chaomixian.vflow.core.types.basic.VString
import com.chaomixian.vflow.core.types.basic.VNumber
import com.chaomixian.vflow.core.types.basic.VBoolean
import com.chaomixian.vflow.core.types.basic.VList
import com.chaomixian.vflow.core.types.basic.VDictionary
import com.chaomixian.vflow.core.types.complex.VImage
import com.chaomixian.vflow.core.utils.StorageManager
import com.chaomixian.vflow.core.workflow.model.ActionStep
import com.chaomixian.vflow.core.workflow.model.ActionStepExecutionSettings
import com.chaomixian.vflow.core.workflow.model.Workflow
import com.chaomixian.vflow.core.workflow.model.WorkflowReentryBehavior
import com.chaomixian.vflow.core.workflow.module.logic.*
import com.chaomixian.vflow.extension.ExternalModuleManager
import com.chaomixian.vflow.services.ExecutionNotificationManager
import com.chaomixian.vflow.services.ExecutionNotificationState
import com.chaomixian.vflow.services.ExecutionUIService
import com.chaomixian.vflow.services.ServiceStateBus
import com.chaomixian.vflow.services.WorkflowExecutionWakeLockManager
import kotlinx.coroutines.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import com.chaomixian.vflow.core.logging.DebugLogger as GlobalDebugLogger

object WorkflowExecutor {

    internal class ExecutionInstance internal constructor(
        val instanceId: String,
        private val job: Job,
        private val terminal: Deferred<ExecutionState>
    ) {
        fun cancel() = job.cancel()

        suspend fun awaitTerminal(): ExecutionState = terminal.await()
    }

    private data class ExecutionResources(
        val instanceId: String,
        val log: ExecutionLogFiles.OpenLog?
    )

    private sealed interface GraphResult {
        data class Finished(val value: Any? = null) : GraphResult
        data class Failed(val stepIndex: Int, val errorMessage: String?) : GraphResult
        data object Stopped : GraphResult
    }

    private val executorScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val runningWorkflows = mutableMapOf<String, MutableList<ExecutionInstance>>()

    // 用于存储每个正在运行的工作流的详细日志。
    // 日志行流式写入磁盘文件，堆内存占用与日志总量无关，避免长循环执行导致 OOM。
    // 与执行的注册和注销共用同一把锁。
    private val executionLogs = mutableMapOf<String, ExecutionLogFiles.OpenLog>()

    private fun getOrCreateExecutionLog(workflowId: String, context: Context): ExecutionLogFiles.OpenLog? =
        executionLogs[workflowId] ?: LogManager.executionLogFiles(context)
            .open(LogManager.newLogFileName(workflowId, System.currentTimeMillis()))?.also {
                executionLogs[workflowId] = it
        }

    /** 结束一次执行的日志写入：关闭文件并保留内容（历史记录条目仍需读取）。 */
    private fun closeExecutionLog(workflowId: String) {
        executionLogs.remove(workflowId)?.let { live ->
            runCatching { live.writer.close() }
        }
    }

    // 子工作流共用根实例的日志和通知。
    private val currentExecution = ThreadLocal<ExecutionResources>()

    private val logDateFormat by lazy {
        val locale = Locale.getDefault()
        val zone = TimeZone.getDefault()
        ThreadLocal.withInitial {
            SimpleDateFormat("HH:mm:ss.SSS", locale).apply { timeZone = zone }
        }
    }

    internal fun formatLogTimestamp(timestamp: Long): String =
        checkNotNull(logDateFormat.get()).format(Date(timestamp))

    /**
     * 本地 DebugLogger 代理对象。
     * 它拦截所有的日志调用，转发给全局 Logger，同时记录到当前执行的日志文件。
     */
    private object DebugLogger {
        fun d(tag: String, message: String, throwable: Throwable? = null) {
            GlobalDebugLogger.d(tag, message, throwable)
            appendToLog("D", tag, message, throwable)
        }

        fun i(tag: String, message: String, throwable: Throwable? = null) {
            GlobalDebugLogger.i(tag, message, throwable)
            appendToLog("I", tag, message, throwable)
        }

        fun w(tag: String, message: String, throwable: Throwable? = null) {
            GlobalDebugLogger.w(tag, message, throwable)
            appendToLog("W", tag, message, throwable)
        }

        fun e(tag: String, message: String, throwable: Throwable? = null) {
            GlobalDebugLogger.e(tag, message, throwable)
            appendToLog("E", tag, message, throwable)
        }

        private fun appendToLog(level: String, tag: String, message: String, throwable: Throwable?) {
            val liveLog = currentExecution.get()?.log ?: return

            val time = formatLogTimestamp(System.currentTimeMillis())
            liveLog.appendLine("[$time] $level/$tag: $message")
            if (throwable != null) {
                liveLog.appendLine(throwable.stackTraceToString())
            }
        }
    }

    /**
     * 检查一个工作流当前是否正在运行。
     * @param workflowId 要检查的工作流的ID。
     * @return 如果正在运行，则返回 true。
     */
    @Synchronized
    fun isRunning(workflowId: String): Boolean {
        return runningWorkflows[workflowId]?.isNotEmpty() == true
    }

    /**
     * 停止一个正在执行的工作流。
     * @param workflowId 要停止的工作流的ID。
     */
    fun stopExecution(workflowId: String) {
        val executions = synchronized(this) { runningWorkflows[workflowId]?.toList().orEmpty() }
        cancelExecutions(workflowId, executions)
    }

    private fun cancelExecutions(workflowId: String, executions: List<ExecutionInstance>) {
        executions.forEach {
            it.cancel()
            GlobalDebugLogger.d("WorkflowExecutor", "工作流 '$workflowId' 已被用户手动停止。")
        }
    }

    /**
     * 执行一个工作流。这是最外层的入口点。
     * @param workflow 要执行的工作流。
     * @param context Android 上下文。
     * @param triggerData (可选) 触发器传入的外部数据。
     */
    fun execute(
        workflow: Workflow,
        context: Context,
        triggerData: Parcelable? = null,
        triggerStepId: String? = null
    ): String = executeInstance(workflow, context, triggerData, triggerStepId)?.instanceId.orEmpty()

    /** 保留实例句柄即可等待终态，即使执行已返回且全局事件已经发出。 */
    @OptIn(DelicateCoroutinesApi::class)
    internal fun executeInstance(
        workflow: Workflow,
        context: Context,
        triggerData: Parcelable? = null,
        triggerStepId: String? = null,
        scope: CoroutineScope = executorScope
    ): ExecutionInstance? {
        val executionInstanceId = "${workflow.id}_${UUID.randomUUID()}"
        val terminal = CompletableDeferred<ExecutionState>()
        val job: CompletableJob
        val instance: ExecutionInstance
        val liveLog: ExecutionLogFiles.OpenLog?
        val previous: List<ExecutionInstance>

        synchronized(this) {
            val running = runningWorkflows[workflow.id].orEmpty()
            previous = if (running.isEmpty()) {
                // 上一次异常残留的实时日志没有对应的历史记录条目，关闭并删除
                executionLogs.remove(workflow.id)?.let { leftover ->
                    runCatching { leftover.writer.close() }
                    runCatching { leftover.file.delete() }
                }
                emptyList()
            } else {
                when (workflow.reentryBehavior) {
                    WorkflowReentryBehavior.BLOCK_NEW -> {
                        GlobalDebugLogger.w("WorkflowExecutor", "工作流 '${workflow.name}' 已在运行，忽略新的执行请求。")
                        addReentryLog(workflow, LogMessageKey.REENTRY_BLOCKED_NEW_EXECUTION)
                        return null
                    }
                    WorkflowReentryBehavior.STOP_CURRENT_AND_RUN_NEW -> {
                        GlobalDebugLogger.i("WorkflowExecutor", "工作流 '${workflow.name}' 再次触发，停止当前执行并启动新执行。")
                        addReentryLog(workflow, LogMessageKey.REENTRY_STOPPED_RUNNING_EXECUTION)
                        running.toList()
                    }
                    WorkflowReentryBehavior.ALLOW_PARALLEL -> {
                        GlobalDebugLogger.i("WorkflowExecutor", "工作流 '${workflow.name}' 再次触发，允许并行执行。")
                        emptyList()
                    }
                }
            }

            liveLog = getOrCreateExecutionLog(workflow.id, context.applicationContext)
            liveLog?.let {
                if (it.file.length() > 0L) it.appendLine("") // 并行执行时与已有内容分隔
                it.appendLine("--- 开始执行: ${workflow.name} ---")
                it.appendLine("ID: ${workflow.id}")
                if (triggerData != null) it.appendLine("触发数据: $triggerData")
            }
            job = Job(scope.coroutineContext[Job])
            instance = ExecutionInstance(executionInstanceId, job, terminal)
            runningWorkflows.getOrPut(workflow.id, ::mutableListOf).add(instance)
        }

        cancelExecutions(workflow.id, previous)
        val resources = ExecutionResources(executionInstanceId, liveLog)
        // 即使在登记后、首次派发前取消，协程仍需进入统一收尾路径。
        scope.launch(job + currentExecution.asContextElement(resources), start = CoroutineStart.ATOMIC) {
            val logFile = liveLog?.reference
            var state: ExecutionState = ExecutionState.Cancelled(workflow.id, executionInstanceId, logFile)
            var started = false
            var createdWorkDir: File? = null
            try {
                ensureActive()
                started = true
                if (liveLog == null) {
                    GlobalDebugLogger.w(
                        "WorkflowExecutor",
                        "无法保存详细日志。请释放存储空间，或在系统设置中允许 vFlow 访问所有文件。"
                    )
                    launch(Dispatchers.Main) {
                        runCatching {
                            val appContext = context.applicationContext
                            val localized = LocaleManager.applyLanguage(appContext, LocaleManager.getLanguage(appContext))
                            localized.longToast(R.string.execution_log_storage_unavailable)
                        }.onFailure { GlobalDebugLogger.w("WorkflowExecutor", "显示日志存储提示失败", it) }
                    }
                }

                // 广播开始执行的状态，初始索引为-1表示准备阶段
                ExecutionStateBus.postState(
                    ExecutionState.Running(
                        workflowId = workflow.id,
                        executionInstanceId = executionInstanceId,
                        stepIndex = -1
                    )
                )
                DebugLogger.d("WorkflowExecutor", "开始执行主工作流: ${workflow.name} (ID: ${workflow.id})")
                updateNotification(workflow, ExecutionNotificationState.Running(0, "正在开始..."))
                WorkflowExecutionWakeLockManager.acquireIfEnabled(context.applicationContext, executionInstanceId)

                // 创建本次执行的独立工作目录
                val workDir = File(StorageManager.tempDir, "exec_$executionInstanceId")
                createdWorkDir = StorageManager.getOrCreateDirectory(workDir)

                val services = ExecutionServices()
                ServiceStateBus.getAccessibilityService()?.let { services.add(it) }
                services.add(ExecutionUIService(context.applicationContext))
                val initialContext = ExecutionContext(
                    applicationContext = context.applicationContext,
                    variables = mutableMapOf<String, VObject>(),
                    magicVariables = mutableMapOf<String, VObject>(),
                    services = services,
                    allSteps = workflow.steps,
                    currentStepIndex = -1,
                    stepOutputs = mutableMapOf(),
                    loopStack = Stack(),
                    triggerData = triggerData,
                    namedVariables = ConcurrentHashMap<String, VObject>(),
                    workflowStack = Stack<String>().apply { push(workflow.id) },
                    workDir = workDir
                )

                val maxExecutionTime = workflow.maxExecutionTime
                val result = if (maxExecutionTime != null && maxExecutionTime > 0) {
                    try {
                        withTimeout(maxExecutionTime * 1000L) {
                            seedTriggerOutputs(workflow, initialContext, triggerStepId)
                            executeWorkflowInternal(workflow, initialContext, executionInstanceId)
                        }
                    } catch (e: TimeoutCancellationException) {
                        DebugLogger.e("WorkflowExecutor", "工作流执行超时（最大 ${maxExecutionTime} 秒）")
                        updateNotification(workflow, ExecutionNotificationState.Cancelled("执行超时（${maxExecutionTime}秒）"))
                        try {
                            withContext(Dispatchers.Main) {
                                android.widget.Toast.makeText(
                                    initialContext.applicationContext,
                                    "工作流执行超时（${maxExecutionTime}秒）",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        } catch (toastException: Exception) {
                            DebugLogger.w("WorkflowExecutor", "显示超时 Toast 失败", toastException)
                        }
                        null
                    }
                } else {
                    seedTriggerOutputs(workflow, initialContext, triggerStepId)
                    executeWorkflowInternal(workflow, initialContext, executionInstanceId)
                }

                when (result) {
                    is GraphResult.Failed -> {
                        state = ExecutionState.Failure(
                            workflowId = workflow.id,
                            executionInstanceId = executionInstanceId,
                            stepIndex = result.stepIndex,
                            logFile = logFile,
                            errorMessage = result.errorMessage
                        )
                    }
                    is GraphResult.Finished, GraphResult.Stopped -> {
                        if (result is GraphResult.Finished) ensureActive()
                        updateNotification(workflow, ExecutionNotificationState.Completed("执行完毕"))
                        state = ExecutionState.Finished(workflow.id, executionInstanceId, logFile)
                    }
                    null -> Unit // 超时已在上面处理。
                }
            } catch (e: CancellationException) {
                DebugLogger.d("WorkflowExecutor", "主工作流 '${workflow.name}' 已被取消。")
                if (started) updateNotification(workflow, ExecutionNotificationState.Cancelled("已停止"))
            } catch (e: Exception) {
                DebugLogger.e("WorkflowExecutor", "主工作流 '${workflow.name}' 执行时发生未捕获的异常。", e)
                updateNotification(workflow, ExecutionNotificationState.Cancelled("执行异常"))
            } finally {
                job.complete()
                withContext(NonCancellable) {
                    try {
                        WorkflowExecutionWakeLockManager.release(executionInstanceId)
                    } catch (e: Exception) {
                        DebugLogger.w("WorkflowExecutor", "释放工作流唤醒锁失败", e)
                    }
                    try {
                        if (createdWorkDir?.deleteRecursively() == true) {
                            DebugLogger.d("WorkflowExecutor", "已清理工作目录")
                        }
                    } catch (e: Exception) {
                        DebugLogger.w("WorkflowExecutor", "清理工作目录失败: ${e.message}")
                    }

                    unregisterExecution(workflow.id, executionInstanceId)
                    terminal.complete(state)
                    ExecutionStateBus.postState(state)
                    if (state !is ExecutionState.Failure && started) {
                        DebugLogger.d("WorkflowExecutor", "主工作流 '${workflow.name}' 执行完毕。")
                    }
                    if (started) {
                        // 只移除本次执行仍拥有的通知，给用户时间查看最终状态。
                        delay(3000)
                        ExecutionNotificationManager.cancelNotification(executionInstanceId)
                    }
                }
            }
        }
        return instance
    }

    /**
     * 执行一个子工作流并返回结果。
     * @param workflow 要执行的子工作流。
     * @param parentContext 父工作流的执行上下文。
     * @return 包含子工作流返回值和所有变量的结果。
     */
    suspend fun executeSubWorkflow(workflow: Workflow, parentContext: ExecutionContext): SubWorkflowResult {
        DebugLogger.d("WorkflowExecutor", "开始执行子工作流: ${workflow.name}")

        // 创建子工作流的上下文，继承大部分父上下文状态，但使用自己的步骤列表和调用栈
        val subWorkflowContext = parentContext.copy(
            allSteps = workflow.steps,
            workflowStack = Stack<String>().apply {
                addAll(parentContext.workflowStack)
                push(workflow.id)
            }
            // 子工作流共享父工作流的 namedVariables，这样命名变量会自动传递
        )

        seedTriggerOutputs(workflow, subWorkflowContext, workflow.manualTrigger()?.id)

        // 调用内部执行循环，获取返回值
        val result = executeWorkflowInternal(workflow, subWorkflowContext, workflow.id)
        if (result is GraphResult.Failed) {
            // 子工作流沿用原有失败事件和返回值，注册和收尾由根实例负责。
            ExecutionStateBus.postState(
                ExecutionState.Failure(
                    workflowId = workflow.id,
                    executionInstanceId = workflow.id,
                    stepIndex = result.stepIndex,
                    logFile = currentExecution.get()?.log?.reference,
                    errorMessage = result.errorMessage
                )
            )
        }

        // 返回值 + 命名变量
        return SubWorkflowResult(
            returnValue = (result as? GraphResult.Finished)?.value,
            namedVariables = subWorkflowContext.namedVariables.toMap()
        )
    }

    private suspend fun seedTriggerOutputs(
        workflow: Workflow,
        executionContext: ExecutionContext,
        triggerStepId: String?
    ) {
        val effectiveTriggerId = triggerStepId ?: return
        val triggerStep = workflow.getTrigger(effectiveTriggerId) ?: return
        val module = ModuleRegistry.getModule(triggerStep.moduleId) ?: return

        val triggerContext = executionContext.copy(
            variables = triggerStep.parameters.mapValues { (_, value) -> VObjectFactory.from(value) }.toMutableMap(),
            magicVariables = mutableMapOf(),
            currentStepIndex = -1
        )

        when (val result = module.execute(triggerContext) {}) {
            is ExecutionResult.Success -> {
                val triggerOutputs = VObjectFactory.fromMapAny(result.outputs)
                val triggerOutputSchema = outputSchema(module, triggerStep, workflow.allSteps)
                workflow.triggers
                    .filter { sameTypeTrigger ->
                        sameTypeTrigger.moduleId == triggerStep.moduleId &&
                            outputSchema(module, sameTypeTrigger, workflow.allSteps) == triggerOutputSchema
                    }
                    .forEach { sameTypeTrigger ->
                        executionContext.stepOutputs[sameTypeTrigger.id] = triggerOutputs
                    }
            }
            is ExecutionResult.Failure -> {
                throw IllegalStateException(result.errorMessage)
            }
            else -> Unit
        }
    }

    private fun outputSchema(
        module: ActionModule,
        step: ActionStep,
        allSteps: List<ActionStep>
    ): List<Triple<String, String, String?>> {
        return module.getDynamicOutputs(step, allSteps).map { output ->
            Triple(output.id, output.typeName, output.listElementType)
        }
    }

    /**
     * 核心的工作流执行循环。
     * @param workflow 要执行的工作流。
     * @param initialContext 初始执行上下文。
     * @return 正常结束时的返回值、失败步骤或 Stop 信号。
     */
    private suspend fun executeWorkflowInternal(
        workflow: Workflow,
        initialContext: ExecutionContext,
        executionInstanceId: String
    ): GraphResult {
        val stepOutputs = initialContext.stepOutputs.toMutableMap()
        val namedVariables = initialContext.namedVariables
        val loopStack = initialContext.loopStack
        var pc = 0 // 程序计数器

        while (pc < workflow.steps.size && coroutineContext.isActive) {
            val step = workflow.steps[pc]
            var module = ModuleRegistry.getModule(step.moduleId)
            if (module == null) {
                ExternalModuleManager.loadModules(initialContext.applicationContext, force = true)
                module = ModuleRegistry.getModule(step.moduleId)
            }
            if (module == null) {
                DebugLogger.w("WorkflowExecutor", "模块未找到: ${step.moduleId}")
                pc++
                continue
            }

            if (step.isDisabled) {
                val behavior = module.blockBehavior
                val nextPc = when (behavior.type) {
                    BlockType.BLOCK_START -> {
                        val endPos = BlockNavigator.findEndBlockPosition(workflow.steps, pc, behavior.pairingId)
                        if (endPos != -1) endPos + 1 else pc + 1
                    }
                    BlockType.BLOCK_MIDDLE -> {
                        val endPos = BlockNavigator.findEndBlockPosition(workflow.steps, pc, behavior.pairingId)
                        if (endPos != -1) endPos + 1 else pc + 1
                    }
                    else -> pc + 1
                }
                DebugLogger.d("WorkflowExecutor", "[${workflow.name}][#${pc + 1}] -> 跳过已禁用步骤: ${module.metadata.name}")
                pc = nextPc
                continue
            }

            // 如果在循环内，注入循环变量
            if (loopStack.isNotEmpty()) {
                val loopState = loopStack.peek()
                val loopStartPos = BlockNavigator.findCurrentLoopStartPosition(workflow.steps, pc)
                if (loopStartPos != -1) {
                    val loopStartStep = workflow.steps[loopStartPos]

                    val loopOutputs = when {
                        loopStartStep.moduleId == LOOP_START_ID && loopState is LoopState.CountLoopState -> {
                            mapOf(
                                "loop_index" to VNumber(loopState.currentIteration + 1),
                                "loop_total" to VNumber(loopState.totalIterations)
                            )
                        }
                        loopStartStep.moduleId == FOREACH_START_ID && loopState is LoopState.ForEachLoopState -> {
                            mapOf(
                                "index" to VNumber(loopState.currentIndex + 1),
                                "item" to loopState.itemList.getOrNull(loopState.currentIndex)
                            )
                        }
                        else -> null
                    }

                    if (loopOutputs != null) {
                        stepOutputs[loopStartStep.id] = VObjectFactory.fromMapAny(loopOutputs)
                    }
                }
            }

            // 广播当前执行步骤的索引
            ExecutionStateBus.postState(
                ExecutionState.Running(
                    workflowId = workflow.id,
                    executionInstanceId = executionInstanceId,
                    stepIndex = pc
                )
            )

            // 更新进度通知
            val progress = (pc * 100) / workflow.steps.size
            val progressMessage = "步骤 ${pc + 1}/${workflow.steps.size}: ${module.metadata.name}"
            updateNotification(workflow, ExecutionNotificationState.Running(progress, progressMessage))

            // 为当前步骤创建执行上下文
            // 注意：step.parameters 是 Map<String, Any?>，需要转换为 Map<String, VObject>
            val executionContext = initialContext.copy(
                variables = step.parameters.mapValues { (_, value) -> VObjectFactory.from(value) }.toMutableMap(),
                magicVariables = mutableMapOf<String, VObject>(),
                currentStepIndex = pc,
                stepOutputs = stepOutputs,
                loopStack = loopStack,
                namedVariables = namedVariables
            )

            val parameterResolutionFailure = runCatching {
                // 统一解析所有变量引用
                step.parameters.forEach { (key, value) ->
                    if (value is String) {
                        when {
                            // 1. 魔法变量 ({{...}})
                            value.isMagicVariable() -> {
                                VariableResolver.resolveSingleVariableReference(value, executionContext)?.let { resolved ->
                                    executionContext.magicVariables[key] = resolved
                                }
                            }

                            // 2. 命名变量 ([[...]])
                            value.isNamedVariable() -> {
                                VariableResolver.resolveSingleVariableReference(value, executionContext)?.let { resolved ->
                                    executionContext.magicVariables[key] = resolved
                                }
                            }

                            // 3. 混合情况：包含变量引用的普通字符串 (如 "静态文本{{uuid.success}}")
                            VariableResolver.isComplex(value) -> {
                                // 使用 VariableResolver 解析混合字符串，然后包装为 VString
                                val resolved = VariableResolver.resolve(value, executionContext)
                                executionContext.magicVariables[key] = VString(resolved)
                            }
                        }
                    }
                }
            }.exceptionOrNull()

            val preExecutionFailure = parameterResolutionFailure?.let { error ->
                val message = formatExecutionExceptionMessage(error, "参数解析失败")
                DebugLogger.e("WorkflowExecutor", "步骤参数解析失败: $message")
                ExecutionResult.Failure("参数解析失败", message)
            }

            // 使用本地 DebugLogger，它会自动记录到本次执行的日志文件
            DebugLogger.d("WorkflowExecutor", "[${workflow.name}][#${pc + 1}] -> 执行: ${module.metadata.name}")

            // --- 错误处理与重试逻辑 ---
            val executionSettings = ActionStepExecutionSettings.fromParameters(step.parameters)
            val errorPolicy = executionSettings.policy
            val retryCount = executionSettings.retryCount
            val retryInterval = executionSettings.retryIntervalMillis

            var attempt = 0
            var finalResult: ExecutionResult? = null

            while (attempt <= retryCount || errorPolicy != ActionStepExecutionSettings.POLICY_RETRY) {
                if (attempt > 0) {
                    DebugLogger.w("WorkflowExecutor", "步骤执行失败，正在进行第 $attempt 次重试 (等待 ${retryInterval}ms)...")
                    // 在模块内部进度更新时，也刷新通知
                    updateNotification(workflow, ExecutionNotificationState.Running(progress, "重试 ($attempt/$retryCount): ${module.metadata.name}"))
                    delay(retryInterval)
                }

                finalResult = preExecutionFailure ?: try {
                    module.execute(executionContext) { progressUpdate ->
                        DebugLogger.d("WorkflowExecutor", "[进度] ${module.metadata.name}: ${progressUpdate.message}")
                        updateNotification(workflow, ExecutionNotificationState.Running(progress, progressUpdate.message))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DebugLogger.e("WorkflowExecutor", "模块执行异常: ${module.metadata.name}", e)
                    executionExceptionToFailure(e)
                }

                if (finalResult is ExecutionResult.Success || finalResult is ExecutionResult.Signal) {
                    break // 成功，跳出重试循环
                }

                // 只有策略是 RETRY 且是 Failure 时才继续循环
                if (errorPolicy == ActionStepExecutionSettings.POLICY_RETRY && finalResult is ExecutionResult.Failure) {
                    attempt++
                    if (attempt > retryCount) break
                } else {
                    break // 不是 RETRY 策略，直接处理结果
                }
            }

            // --- 结果处理 ---
            when (val result = finalResult) {
                is ExecutionResult.Success -> {
                    if (result.outputs.isNotEmpty()) {
                        stepOutputs[step.id] = VObjectFactory.fromMapAny(result.outputs)
                    }
                    pc++
                }
                is ExecutionResult.Failure -> {
                    DebugLogger.e("WorkflowExecutor", "模块执行失败: ${result.errorTitle} - ${result.errorMessage}")

                    if (errorPolicy == ActionStepExecutionSettings.POLICY_SKIP) {
                        DebugLogger.w("WorkflowExecutor", "根据策略，跳过错误继续执行。")

                        // 1. 如果模块提供了 partialOutputs，使用它们作为基础
                        // 2. 否则生成默认的 VNull 输出
                        val baseOutputs = if (result.partialOutputs.isNotEmpty()) {
                            // 使用模块提供的部分输出，转换为 VObject
                            VObjectFactory.fromMapAny(result.partialOutputs)
                        } else {
                            // 生成默认的 VNull 输出
                            generateDefaultOutputs(module, step)
                        }

                        // 3. 确保所有定义的输出都有值（没有在 partialOutputs 中的填 VNull）
                        val outputDefs = module.getOutputs(step)
                        val skipOutputs = baseOutputs.toMutableMap()
                        for (def in outputDefs) {
                            if (!skipOutputs.containsKey(def.id)) {
                                skipOutputs[def.id] = VNull
                            }
                        }

                        // 4. 添加错误元数据
                        skipOutputs.apply {
                            put("error", VString(result.errorMessage))
                            put("success", VBoolean(false))
                        }

                        stepOutputs[step.id] = skipOutputs
                        pc++ // 继续下一步
                    } else {
                        // POLICY_STOP (默认) 或 重试耗尽
                        updateNotification(workflow, ExecutionNotificationState.Cancelled("失败: ${result.errorMessage}"))

                        // 尝试获取 UI 服务并显示错误弹窗
                        // 仅当应用在前台或有悬浮窗权限时，弹窗才会显示（由 ExecutionUIService 处理）
                        try {
                            val localizedAppContext = LocaleManager.applyLanguage(
                                initialContext.applicationContext,
                                LocaleManager.getLanguage(initialContext.applicationContext)
                            )
                            val uiService = initialContext.services.get(ExecutionUIService::class)
                            uiService?.showError(
                                workflowName = workflow.name,
                                moduleName = localizedAppContext.getString(
                                    R.string.execution_error_step_module_name,
                                    pc + 1,
                                    module.metadata.getLocalizedName(localizedAppContext)
                                ),
                                errorMessage = result.errorMessage
                            )
                        } catch (e: Exception) {
                            DebugLogger.e("WorkflowExecutor", "显示错误弹窗失败", e)
                        }

                        return GraphResult.Failed(pc, result.errorMessage)
                    }
                }
                is ExecutionResult.Signal -> {
                    DebugLogger.d("WorkflowExecutor", "信号: ${result.signal}")
                    when (val signal = result.signal) {
                        is ExecutionSignal.Jump -> {
                            pc = signal.pc
                            continue
                        }
                        is ExecutionSignal.Loop -> {
                            when (signal.action) {
                                LoopAction.START -> pc++ // 循环开始，进入循环体第一个模块
                                LoopAction.END -> {
                                    val loopState = loopStack.peek() as? LoopState.CountLoopState
                                    if (loopState != null && loopState.currentIteration < loopState.totalIterations) {
                                        val loopStartPos = BlockNavigator.findBlockStartPosition(workflow.steps, pc, LOOP_START_ID)
                                        if (loopStartPos != -1) {
                                            pc = loopStartPos + 1
                                        } else {
                                            DebugLogger.w("WorkflowExecutor", "找不到循环起点，异常退出循环。")
                                            pc++
                                        }
                                    } else {
                                        loopStack.pop() // 循环结束
                                        pc++
                                    }
                                }
                            }
                        }
                        is ExecutionSignal.Break -> {
                            val currentLoopPairingId = BlockNavigator.findCurrentLoopPairingId(workflow.steps, pc)
                            val endBlockPosition = BlockNavigator.findEndBlockPosition(workflow.steps, pc, currentLoopPairingId)
                            if (endBlockPosition != -1) {
                                pc = endBlockPosition + 1
                                DebugLogger.d("WorkflowExecutor", "接收到Break信号，跳出循环 '$currentLoopPairingId' 到步骤 $pc")
                            } else {
                                DebugLogger.w("WorkflowExecutor", "接收到Break信号，但找不到匹配的结束循环块。")
                                pc++
                            }
                        }
                        is ExecutionSignal.Continue -> {
                            val loopStartPos = BlockNavigator.findCurrentLoopStartPosition(workflow.steps, pc)
                            if (loopStartPos != -1) {
                                val loopModule = ModuleRegistry.getModule(workflow.steps[loopStartPos].moduleId)
                                val endBlockPos = BlockNavigator.findEndBlockPosition(workflow.steps, loopStartPos, loopModule?.blockBehavior?.pairingId)
                                if (endBlockPos != -1) {
                                    pc = endBlockPos
                                } else {
                                    pc++
                                }
                                DebugLogger.d("WorkflowExecutor", "接收到Continue信号，跳转到步骤 $pc")
                            } else {
                                DebugLogger.w("WorkflowExecutor", "接收到Continue信号，但找不到循环起点。")
                                pc++
                            }
                        }
                        is ExecutionSignal.Stop -> {
                            DebugLogger.d("WorkflowExecutor", "接收到Stop信号，正常终止工作流。")
                            return GraphResult.Stopped
                        }
                        // 处理 Return 信号
                        is ExecutionSignal.Return -> {
                            DebugLogger.d("WorkflowExecutor", "接收到Return信号，返回值: ${signal.result}")
                            return GraphResult.Finished(signal.result)
                        }
                    }
                }
                null -> {
                    // 理论不应发生
                    pc++
                }
            }
        }
        return GraphResult.Finished()
    }

    private fun executionExceptionToFailure(error: Exception): ExecutionResult.Failure {
        return when (error) {
            is InlineScriptEvaluator.InlineScriptExecutionException -> {
                ExecutionResult.Failure(
                    errorTitle = "Inline JavaScript 执行失败",
                    errorMessage = formatExecutionExceptionMessage(error, "Inline JavaScript 执行失败")
                )
            }
            else -> {
                ExecutionResult.Failure(
                    errorTitle = "模块执行异常",
                    errorMessage = formatExecutionExceptionMessage(error, "模块执行异常")
                )
            }
        }
    }

    private fun formatExecutionExceptionMessage(error: Throwable, fallback: String): String {
        return error.localizedMessage ?: error.message ?: fallback
    }

    /**
     * 为跳过的模块生成默认的空输出值。
     * 避免魔法变量在解析时因找不到值而回退到原始字符串。
     */
    private fun generateDefaultOutputs(module: ActionModule, step: ActionStep): Map<String, VObject> {
        val outputs = mutableMapOf<String, VObject>()
        try {
            // 获取模块定义的所有输出
            val outputDefs = module.getOutputs(step)
            for (def in outputDefs) {
                // 统一返回 VNull，表示"操作失败，没有值"
                // 这样用户可以通过 IF 模块的"不存在"操作符来检测失败
                // 参考：EXCEPTION_HANDLING.md 和 VOBJECT_SEMANTICS.md
                outputs[def.id] = VNull
            }
        } catch (e: Exception) {
            DebugLogger.w("WorkflowExecutor", "生成默认输出时出错: ${e.message}")
        }
        return outputs
    }

    private fun updateNotification(workflow: Workflow, state: ExecutionNotificationState) {
        val instanceId = currentExecution.get()?.instanceId
        try {
            ExecutionNotificationManager.updateState(workflow, state, instanceId)
        } catch (e: Exception) {
            DebugLogger.w("WorkflowExecutor", "更新工作流执行通知失败", e)
        }
    }

    @Synchronized
    private fun unregisterExecution(workflowId: String, instanceId: String) {
        val executions = runningWorkflows[workflowId] ?: return
        if (executions.removeAll { it.instanceId == instanceId } && executions.isEmpty()) {
            runningWorkflows.remove(workflowId)
            closeExecutionLog(workflowId)
        }
    }

    private fun addReentryLog(workflow: Workflow, messageKey: LogMessageKey) {
        LogManager.addLog(
            LogEntry(
                workflowId = workflow.id,
                workflowName = workflow.name,
                timestamp = System.currentTimeMillis(),
                status = LogStatus.CANCELLED,
                messageKey = messageKey
            )
        )
    }
}
