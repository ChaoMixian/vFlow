package com.chaomixian.vflow.api.server

import android.app.Application
import com.chaomixian.vflow.api.model.ExecutionStatus
import com.chaomixian.vflow.api.model.LogLevel
import com.chaomixian.vflow.core.execution.ExecutionState
import com.chaomixian.vflow.core.logging.ExecutionLogFiles
import com.chaomixian.vflow.core.workflow.WorkflowManager
import com.chaomixian.vflow.core.workflow.model.ActionStep
import com.chaomixian.vflow.core.workflow.model.Workflow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, manifest = Config.NONE)
class ExecutionManagerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var workflows: WorkflowManager
    private lateinit var workflow: Workflow

    @Before
    fun setUp() {
        workflows = WorkflowManager(RuntimeEnvironment.getApplication())
        workflow = Workflow(
            id = "workflow-194",
            name = "Issue 194",
            steps = listOf(
                step("step-0"),
                step("step-1")
            )
        )
        workflows.saveWorkflow(workflow)
    }

    @Test
    fun `start returns running with the instance id`() = runTest {
        val handle = FakeHandle("workflow-194_instance")
        val stateFlow = MutableSharedFlow<ExecutionState>(extraBufferCapacity = 16)
        val manager = manager(handle, stateFlow, this)

        val detail = manager.executeWorkflow(workflow.id)

        assertEquals(ExecutionStatus.RUNNING, detail.status)
        assertEquals("workflow-194_instance", detail.executionId)
        assertFalse(detail.executionId.startsWith("exec-"))
        assertEquals(2, detail.totalSteps)
        assertEquals(-1, detail.currentStepIndex)
        assertNull(detail.currentStep)
        assertEquals(detail, manager.getExecutionDetail(handle.instanceId))
    }

    @Test
    fun `running events update the current step`() = runTest {
        val handle = FakeHandle("workflow-194_running")
        val stateFlow = MutableSharedFlow<ExecutionState>(extraBufferCapacity = 16)
        val manager = manager(handle, stateFlow, this)
        manager.executeWorkflow(workflow.id)
        assertEquals(1, stateFlow.subscriptionCount.value)

        stateFlow.emit(
            ExecutionState.Running(
                workflowId = workflow.id,
                executionInstanceId = handle.instanceId,
                stepIndex = 1
            )
        )
        advanceUntilIdle()

        val detail = manager.getExecutionDetail(handle.instanceId)!!
        assertEquals(ExecutionStatus.RUNNING, detail.status)
        assertEquals(1, detail.currentStepIndex)
        assertEquals("step-1", detail.currentStep?.id)
        assertEquals("vflow.action.delay", detail.currentStep?.moduleId)
    }

    @Test
    fun `terminal states map to completed failed and cancelled`() = runTest {
        val cases = listOf(
            ExecutionState.Finished(workflow.id, "", null) to ExecutionStatus.COMPLETED,
            ExecutionState.Failure(workflow.id, "", 1, null) to ExecutionStatus.FAILED,
            ExecutionState.Cancelled(workflow.id, "", null) to ExecutionStatus.CANCELLED
        )

        cases.forEachIndexed { index, (template, expected) ->
            val handle = FakeHandle("workflow-194_terminal_$index")
            val stateFlow = MutableSharedFlow<ExecutionState>(extraBufferCapacity = 16)
            val manager = manager(handle, stateFlow, this)
            manager.executeWorkflow(workflow.id)

            handle.finish(template.withInstance(handle.instanceId))
            advanceUntilIdle()

            val detail = manager.getExecutionDetail(handle.instanceId)!!
            assertEquals(expected, detail.status)
            if (expected == ExecutionStatus.FAILED) {
                assertNotNull(detail.error)
                assertEquals(1, detail.currentStepIndex)
                assertEquals(1, detail.error?.stepIndex)
            } else {
                assertNull(detail.error)
            }
        }
    }

    @Test
    fun `terminal log file projects text lines with pagination`() = runTest {
        val logs = temp.newFolder("logs")
        val files = ExecutionLogFiles(logs) { null }
        val reference = "exec_199_1000.log"
        File(logs, reference).writeText(
            """
            [10:15:00.123] D/WorkflowExecutor: [Demo][#1] -> 执行: 延时
            [10:15:01.000] W/WorkflowExecutor: 参数较慢
            [10:15:02.000] E/WorkflowExecutor: 计算失败
            异常堆栈第一行
            """.trimIndent()
        )
        val startedAt = timestampOf(2026, Calendar.DECEMBER, 22, 10, 14, 0, 0)
        val handle = FakeHandle("workflow-199_logs")
        val manager = manager(
            handle = handle,
            stateFlow = MutableSharedFlow(extraBufferCapacity = 16),
            testScope = this,
            logFileResolver = { files.resolve(it) },
            clock = { startedAt }
        )
        manager.executeWorkflow(workflow.id)
        handle.finish(ExecutionState.Finished(workflow.id, handle.instanceId, reference))
        advanceUntilIdle()

        val all = manager.getExecutionLogs(handle.instanceId)

        assertEquals(4, all.total)
        assertEquals(4, all.logs.size)
        assertEquals(
            listOf(
                "[Demo][#1] -> 执行: 延时",
                "参数较慢",
                "计算失败",
                "异常堆栈第一行"
            ),
            all.logs.map { it.message }
        )
        assertEquals(
            listOf(LogLevel.INFO, LogLevel.WARNING, LogLevel.ERROR, LogLevel.INFO),
            all.logs.map { it.level }
        )
        assertEquals(startedAt + 60_123, all.logs[0].timestamp)
        assertTrue(all.logs[0].timestamp < all.logs[1].timestamp)
        assertTrue(all.logs[1].timestamp < all.logs[2].timestamp)
        assertEquals(null, all.logs[0].stepIndex)
        assertEquals(null, all.logs[0].moduleId)

        val page = manager.getExecutionLogs(handle.instanceId, limit = 2, offset = 1)

        assertEquals(4, page.total)
        assertEquals(2, page.limit)
        assertEquals(1, page.offset)
        assertEquals(listOf("参数较慢", "计算失败"), page.logs.map { it.message })
    }

    @Test
    fun `terminal log file carries timestamps across midnight`() = runTest {
        val logs = temp.newFolder("logs-midnight")
        val files = ExecutionLogFiles(logs) { null }
        val reference = "exec_236_midnight.log"
        File(logs, reference).writeText(
            """
            [23:59:59.000] I/WorkflowExecutor: 零点前
            [00:00:01.000] I/WorkflowExecutor: 跨天第一行
            [00:00:02.500] I/WorkflowExecutor: 零点后
            """.trimIndent()
        )
        val startedAt = timestampOf(2026, Calendar.DECEMBER, 22, 23, 59, 59, 0)
        val handle = FakeHandle("workflow-236_midnight")
        val manager = manager(
            handle = handle,
            stateFlow = MutableSharedFlow(extraBufferCapacity = 16),
            testScope = this,
            logFileResolver = { files.resolve(it) },
            clock = { startedAt }
        )
        manager.executeWorkflow(workflow.id)
        handle.finish(ExecutionState.Finished(workflow.id, handle.instanceId, reference))
        advanceUntilIdle()

        val all = manager.getExecutionLogs(handle.instanceId)

        assertEquals(3, all.total)
        assertEquals(
            listOf(startedAt, startedAt + 2_000, startedAt + 3_500),
            all.logs.map { it.timestamp }
        )
    }

    @Test
    fun `unknown log levels and step indexes are never filtered out`() = runTest {
        val logs = temp.newFolder("logs-filtered")
        val files = ExecutionLogFiles(logs) { null }
        val reference = "exec_199_filter.log"
        File(logs, reference).writeText(
            """
            [10:15:00.000] D/WorkflowExecutor: info
            [10:15:01.000] W/WorkflowExecutor: warning
            [10:15:02.000] E/WorkflowExecutor: error
            没有级别前缀
            """.trimIndent()
        )
        val handle = FakeHandle("workflow-199_filter")
        val manager = manager(
            handle = handle,
            stateFlow = MutableSharedFlow(extraBufferCapacity = 16),
            testScope = this,
            logFileResolver = { files.resolve(it) }
        )
        manager.executeWorkflow(workflow.id)
        handle.finish(ExecutionState.Finished(workflow.id, handle.instanceId, reference))
        advanceUntilIdle()

        val warnings = manager.getExecutionLogs(handle.instanceId, level = LogLevel.WARNING)
        val stepZero = manager.getExecutionLogs(handle.instanceId, stepIndex = 0)

        assertEquals(listOf("warning", "没有级别前缀"), warnings.logs.map { it.message })
        assertEquals(4, stepZero.total)
    }

    @Test
    fun `missing or unsafe log references project an empty log`() = runTest {
        val logs = temp.newFolder("logs-missing")
        val files = ExecutionLogFiles(logs) { null }
        val references = listOf(
            null,
            "exec_199_missing.log",
            "internal/exec_199/../../private.log"
        )

        references.forEachIndexed { index, reference ->
            val handle = FakeHandle("workflow-199_missing_$index")
            val manager = manager(
                handle = handle,
                stateFlow = MutableSharedFlow(extraBufferCapacity = 16),
                testScope = this,
                logFileResolver = { files.resolve(it) }
            )
            manager.executeWorkflow(workflow.id)
            handle.finish(ExecutionState.Finished(workflow.id, handle.instanceId, reference))
            advanceUntilIdle()

            val result = manager.getExecutionLogs(handle.instanceId)

            assertEquals(0, result.total)
            assertTrue(result.logs.isEmpty())
        }
    }

    @Test
    fun `failure error message maps to execution detail and keeps step index`() = runTest {
        val handle = FakeHandle("workflow-199_failure")
        val manager = manager(
            handle = handle,
            stateFlow = MutableSharedFlow(extraBufferCapacity = 16),
            testScope = this
        )
        manager.executeWorkflow(workflow.id)

        handle.finish(
            ExecutionState.Failure(
                workflowId = workflow.id,
                executionInstanceId = handle.instanceId,
                stepIndex = 1,
                logFile = null,
                errorMessage = "数学表达式无效"
            )
        )
        advanceUntilIdle()

        val detail = manager.getExecutionDetail(handle.instanceId)!!

        assertEquals(ExecutionStatus.FAILED, detail.status)
        assertEquals("数学表达式无效", detail.error?.message)
        assertEquals(1, detail.error?.stepIndex)
        assertEquals(1, detail.currentStepIndex)
        assertEquals("step-1", detail.currentStep?.id)
    }

    @Test
    fun `current step is null when the step index is out of range`() = runTest {
        val handle = FakeHandle("workflow-199_bounds")
        val stateFlow = MutableSharedFlow<ExecutionState>(extraBufferCapacity = 16)
        val manager = manager(handle, stateFlow, this)
        manager.executeWorkflow(workflow.id)

        stateFlow.emit(ExecutionState.Running(workflow.id, handle.instanceId, stepIndex = 99))
        advanceUntilIdle()

        val running = manager.getExecutionDetail(handle.instanceId)!!
        assertEquals(99, running.currentStepIndex)
        assertNull(running.currentStep)

        handle.finish(ExecutionState.Finished(workflow.id, handle.instanceId, null))
        advanceUntilIdle()

        val completed = manager.getExecutionDetail(handle.instanceId)!!
        assertEquals(ExecutionStatus.COMPLETED, completed.status)
        assertEquals(99, completed.currentStepIndex)
        assertNull(completed.currentStep)
    }

    @Test
    fun `stop cancels the instance and waits for cancelled`() = runTest {
        val handle = FakeHandle("workflow-194_stop")
        handle.onCancel = {
            handle.finish(ExecutionState.Cancelled(workflow.id, handle.instanceId, null))
        }
        val manager = manager(
            handle,
            MutableSharedFlow(extraBufferCapacity = 16),
            this
        )
        manager.executeWorkflow(workflow.id)

        assertTrue(manager.stopExecution(handle.instanceId))
        assertEquals(1, handle.cancelCount)
        assertEquals(
            ExecutionStatus.CANCELLED,
            manager.getExecutionDetail(handle.instanceId)?.status
        )
    }

    @Test
    fun `stop keeps the real state when execution finishes first`() = runTest {
        val handle = FakeHandle("workflow-194_finish_first")
        handle.onCancel = {
            handle.finish(ExecutionState.Finished(workflow.id, handle.instanceId, null))
        }
        val manager = manager(
            handle,
            MutableSharedFlow(extraBufferCapacity = 16),
            this
        )
        manager.executeWorkflow(workflow.id)

        assertTrue(manager.stopExecution(handle.instanceId))
        assertEquals(
            ExecutionStatus.COMPLETED,
            manager.getExecutionDetail(handle.instanceId)?.status
        )
    }

    @Test
    fun `stop returns false and keeps running when cancellation times out`() = runTest {
        val handle = FakeHandle("workflow-194_timeout")
        val manager = manager(
            handle,
            MutableSharedFlow(extraBufferCapacity = 16),
            this
        )
        manager.executeWorkflow(workflow.id)

        assertFalse(manager.stopExecution(handle.instanceId))
        assertEquals(1, handle.cancelCount)
        assertEquals(
            ExecutionStatus.RUNNING,
            manager.getExecutionDetail(handle.instanceId)?.status
        )
    }

    @Test
    fun `async false returns running and polling reaches completed`() = runTest {
        val handle = FakeHandle("workflow-194_sync")
        val manager = manager(
            handle,
            MutableSharedFlow(extraBufferCapacity = 16),
            this
        )

        val detail = manager.executeWorkflow(workflow.id, async = false)

        assertEquals(ExecutionStatus.RUNNING, detail.status)
        assertNull(detail.completedAt)
        assertEquals(handle.instanceId, detail.executionId)

        handle.finish(ExecutionState.Finished(workflow.id, handle.instanceId, null))
        advanceUntilIdle()

        val completed = manager.getExecutionDetail(handle.instanceId)!!
        assertEquals(ExecutionStatus.COMPLETED, completed.status)
        assertNotNull(completed.completedAt)
    }

    @Test
    fun `close cancels an owned scope and stops projecting events`() = runTest {
        val handle = FakeHandle("workflow-194_close_owned")
        val stateFlow = MutableSharedFlow<ExecutionState>(extraBufferCapacity = 16)
        val managerScope = CoroutineScope(
            SupervisorJob() + UnconfinedTestDispatcher(testScheduler)
        )
        val manager = ExecutionManager(
            workflowManager = workflows,
            launcher = ExecutionLauncher { handle },
            stateFlow = stateFlow,
            scope = managerScope,
            ownsScope = true,
            stopTimeoutMillis = 50
        )
        manager.executeWorkflow(workflow.id)

        manager.close()
        manager.close()
        assertFalse(managerScope.isActive)

        stateFlow.emit(
            ExecutionState.Running(workflow.id, handle.instanceId, stepIndex = 1)
        )
        advanceUntilIdle()

        assertEquals(-1, manager.getExecutionDetail(handle.instanceId)?.currentStepIndex)
    }

    @Test
    fun `close is idempotent and leaves an injected scope to its caller`() = runTest {
        val handle = FakeHandle("workflow-194_close_injected")
        val stateFlow = MutableSharedFlow<ExecutionState>(extraBufferCapacity = 16)
        val managerScope = CoroutineScope(
            SupervisorJob() + UnconfinedTestDispatcher(testScheduler)
        )
        val manager = ExecutionManager(
            workflowManager = workflows,
            launcher = ExecutionLauncher { handle },
            stateFlow = stateFlow,
            scope = managerScope,
            ownsScope = false,
            stopTimeoutMillis = 50
        )
        manager.executeWorkflow(workflow.id)

        manager.close()
        manager.close()
        assertTrue(managerScope.isActive)

        stateFlow.emit(
            ExecutionState.Running(workflow.id, handle.instanceId, stepIndex = 1)
        )
        advanceUntilIdle()

        assertEquals(-1, manager.getExecutionDetail(handle.instanceId)?.currentStepIndex)
        managerScope.cancel()
    }

    private fun manager(
        handle: FakeHandle,
        stateFlow: MutableSharedFlow<ExecutionState>,
        testScope: TestScope,
        logFileResolver: (String) -> File? = {
            ExecutionLogFiles(temp.root) { null }.resolve(it)
        },
        clock: () -> Long = System::currentTimeMillis
    ): ExecutionManager {
        val managerScope = CoroutineScope(
            SupervisorJob() + UnconfinedTestDispatcher(testScope.testScheduler)
        )
        return ExecutionManager(
            workflowManager = workflows,
            launcher = ExecutionLauncher { handle },
            stateFlow = stateFlow,
            scope = managerScope,
            stopTimeoutMillis = 50,
            logFileResolver = logFileResolver,
            clock = clock
        )
    }

    private fun timestampOf(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int,
        millis: Int
    ): Long = Calendar.getInstance().apply {
        set(year, month, day, hour, minute, second)
        set(Calendar.MILLISECOND, millis)
    }.timeInMillis

    private fun step(id: String): ActionStep = ActionStep(
        moduleId = "vflow.action.delay",
        parameters = emptyMap(),
        id = id
    )

    private fun ExecutionState.withInstance(instanceId: String): ExecutionState = when (this) {
        is ExecutionState.Running -> copy(executionInstanceId = instanceId)
        is ExecutionState.Finished -> copy(executionInstanceId = instanceId)
        is ExecutionState.Failure -> copy(executionInstanceId = instanceId)
        is ExecutionState.Cancelled -> copy(executionInstanceId = instanceId)
    }

    private class FakeHandle(
        override val instanceId: String
    ) : ExecutionHandle {
        private val terminal = CompletableDeferred<ExecutionState>()

        var cancelCount = 0
        var onCancel: (() -> Unit)? = null

        override fun cancel() {
            cancelCount++
            onCancel?.invoke()
        }

        override suspend fun awaitTerminal(): ExecutionState = terminal.await()

        fun finish(state: ExecutionState) {
            terminal.complete(state)
        }
    }
}
