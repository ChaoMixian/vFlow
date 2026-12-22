package com.chaomixian.vflow.api.server

import android.app.Application
import com.chaomixian.vflow.api.model.ExecutionStatus
import com.chaomixian.vflow.core.execution.ExecutionState
import com.chaomixian.vflow.core.workflow.WorkflowManager
import com.chaomixian.vflow.core.workflow.model.ActionStep
import com.chaomixian.vflow.core.workflow.model.Workflow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, manifest = Config.NONE)
class ExecutionManagerTest {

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
    fun `async false waits for the real terminal state`() = runTest {
        val handle = FakeHandle("workflow-194_sync")
        val manager = manager(
            handle,
            MutableSharedFlow(extraBufferCapacity = 16),
            this
        )
        backgroundScope.launch {
            delay(100)
            handle.finish(ExecutionState.Finished(workflow.id, handle.instanceId, null))
        }

        val detail = manager.executeWorkflow(workflow.id, async = false)

        assertEquals(ExecutionStatus.COMPLETED, detail.status)
        assertEquals(handle.instanceId, detail.executionId)
        assertNotNull(detail.completedAt)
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
        testScope: TestScope
    ): ExecutionManager {
        val managerScope = CoroutineScope(
            SupervisorJob() + UnconfinedTestDispatcher(testScope.testScheduler)
        )
        return ExecutionManager(
            workflowManager = workflows,
            launcher = ExecutionLauncher { handle },
            stateFlow = stateFlow,
            scope = managerScope,
            stopTimeoutMillis = 50
        )
    }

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
