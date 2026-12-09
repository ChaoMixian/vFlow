package com.chaomixian.vflow.core.execution

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.chaomixian.vflow.core.logging.LogManager
import com.chaomixian.vflow.core.logging.LogMessageKey
import com.chaomixian.vflow.core.module.ActionMetadata
import com.chaomixian.vflow.core.module.BaseModule
import com.chaomixian.vflow.core.module.ExecutionResult
import com.chaomixian.vflow.core.module.ProgressUpdate
import com.chaomixian.vflow.core.module.ModuleRegistry
import com.chaomixian.vflow.core.workflow.model.ActionStep
import com.chaomixian.vflow.core.workflow.model.Workflow
import com.chaomixian.vflow.core.workflow.model.WorkflowReentryBehavior
import com.chaomixian.vflow.services.ExecutionNotificationManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, manifest = Config.NONE)
class WorkflowExecutorTest {
    private val executor = WorkflowExecutor
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun initialize() {
        LogManager.initialize(context)
        ExecutionNotificationManager.initialize(context)
    }

    @Test
    fun simultaneousStartsAdmitOnlyOneBlockNewExecution() = runTest {
        val workflow = newWorkflow()
        val callerScope = this
        val start = CompletableDeferred<Unit>()
        val requests = List(8) {
            async(Dispatchers.Default) {
                start.await()
                executor.executeInScope(callerScope, workflow, context)
            }
        }
        start.complete(Unit)

        val admitted = requests.awaitAll().filter(String::isNotEmpty)
        assertEquals(1, admitted.size)
        assertEquals(7, LogManager.getAllLogs().count {
            it.workflowId == workflow.id && it.messageKey == LogMessageKey.REENTRY_BLOCKED_NEW_EXECUTION
        })
        runCurrent()
        assertFalse(executor.isRunning(workflow.id))
    }

    @Test
    fun immediatelyCompletingBodySeesRegistration() = runTest(UnconfinedTestDispatcher()) {
        val workflow = newWorkflow()
        val runningInBody = mutableListOf<Boolean>()
        workflow.steps = listOf(step {
            runningInBody += executor.isRunning(workflow.id)
            ExecutionResult.Success(emptyMap())
        })
        val states = collectStates(workflow)

        val id = executor.executeInScope(this, workflow, context)

        assertEquals(listOf(true), runningInBody)
        assertFalse(executor.isRunning(workflow.id))
        assertTrue(states.terminals(id).single() is ExecutionState.Finished)
    }

    @Test
    fun cancellationBeforeDispatchPublishesOneTerminalAndReleasesAdmission() = runTest {
        val workflow = newWorkflow()
        var ran = false
        workflow.steps = listOf(step {
            ran = true
            ExecutionResult.Success(emptyMap())
        })
        val states = collectStates(workflow)
        val id = executor.executeInScope(this, workflow, context)

        executor.stopExecution(workflow.id)
        runCurrent()

        assertFalse(ran)
        assertFalse(executor.isRunning(workflow.id))
        assertEquals(listOf(id), states.map { it.executionInstanceId })
        assertTrue(states.terminals(id).single() is ExecutionState.Cancelled)
        assertTrue(executor.executeInScope(this, workflow, context).isNotEmpty())
    }

    @Test
    fun rootExceptionPublishesOnlyCancelledAndKeepsExceptionNotification() = runTest {
        val workflow = newWorkflow()
        val trigger = step { error("trigger exploded") }
        workflow.triggers = listOf(trigger)
        val states = collectStates(workflow)

        val id = executor.executeInScope(this, workflow, context, triggerStepId = trigger.id)
        runCurrent()

        val terminal = states.terminals(id).single() as ExecutionState.Cancelled
        assertFalse(executor.isRunning(workflow.id))
        assertEquals("执行异常", notificationText())
        assertTrue(LogManager.readLogTail(terminal.logFile).contains("trigger exploded"))
    }

    @Test
    fun concurrentExecutionsKeepSharedLogOpenUntilLastInstanceFinishes() = runTest {
        val workflow = newWorkflow(WorkflowReentryBehavior.ALLOW_PARALLEL)
        val gates = listOf(CompletableDeferred<Unit>(), CompletableDeferred())
        var next = 0
        workflow.steps = listOf(step { onProgress ->
            val index = next++
            onProgress(ProgressUpdate("before $index"))
            gates[index].await()
            onProgress(ProgressUpdate("after $index"))
            ExecutionResult.Success(emptyMap())
        })
        val states = collectStates(workflow)
        val firstId = executor.executeInScope(this, workflow, context)
        val secondId = executor.executeInScope(this, workflow, context)
        runCurrent()
        assertNotEquals(firstId, secondId)
        assertEquals(2, next)

        gates[0].complete(Unit)
        runCurrent()
        val first = states.terminals(firstId).single() as ExecutionState.Finished
        assertTrue(executor.isRunning(workflow.id))
        assertNotNull(first.logFile)

        gates[1].complete(Unit)
        runCurrent()
        val second = states.terminals(secondId).single() as ExecutionState.Finished
        assertEquals(first.logFile, second.logFile)
        assertFalse(executor.isRunning(workflow.id))
        val details = LogManager.readLogTail(second.logFile)
        listOf("before 0", "before 1", "after 0", "after 1").forEach { marker ->
            assertTrue(marker, details.contains(marker))
        }
    }

    @Test
    fun replacedExecutionsDelayedCleanupKeepsNewerNotificationVisible() = runTest {
        val workflow = newWorkflow(WorkflowReentryBehavior.STOP_CURRENT_AND_RUN_NEW)
        val oldGate = CompletableDeferred<Unit>()
        val newGate = CompletableDeferred<Unit>()
        var next = 0
        workflow.steps = listOf(step { onProgress ->
            if (next++ == 0) {
                oldGate.await()
            } else {
                onProgress(ProgressUpdate("new execution is running"))
                newGate.await()
            }
            ExecutionResult.Success(emptyMap())
        })
        val states = collectStates(workflow)
        val oldId = executor.executeInScope(this, workflow, context)
        runCurrent()
        val newId = executor.executeInScope(this, workflow, context)
        runCurrent()

        assertTrue(states.terminals(oldId).single() is ExecutionState.Cancelled)
        assertTrue(states.terminals(newId).isEmpty())
        assertEquals("new execution is running", notificationText())
        assertTrue(LogManager.getAllLogs().any {
            it.workflowId == workflow.id && it.messageKey == LogMessageKey.REENTRY_STOPPED_RUNNING_EXECUTION
        })

        advanceTimeBy(3_000)
        runCurrent()
        val afterOldCleanup = notificationText()

        newGate.complete(Unit)
        runCurrent()
        assertEquals("new execution is running", afterOldCleanup)
        assertTrue(states.terminals(newId).single() is ExecutionState.Finished)
        assertEquals("执行完毕", notificationText())
        advanceTimeBy(3_000)
        runCurrent()
        assertNull(notificationText())
    }

    private fun TestScope.collectStates(workflow: Workflow): List<ExecutionState> {
        val states = mutableListOf<ExecutionState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            ExecutionStateBus.stateFlow.collect { if (it.workflowId == workflow.id) states += it }
        }
        return states
    }

    private fun List<ExecutionState>.terminals(id: String) =
        filter { it.executionInstanceId == id && it !is ExecutionState.Running }

    private fun notificationText(): String? =
        shadowOf(context.getSystemService(NotificationManager::class.java))
            .getNotification(1998)?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    private fun newWorkflow(behavior: WorkflowReentryBehavior = WorkflowReentryBehavior.BLOCK_NEW) =
        Workflow(UUID.randomUUID().toString(), "Test workflow", reentryBehavior = behavior)

    private fun step(run: suspend (suspend (ProgressUpdate) -> Unit) -> ExecutionResult): ActionStep {
        val module = object : BaseModule() {
            override val id = UUID.randomUUID().toString()
            override val metadata = ActionMetadata("Test step", "", 0, "Test")

            override suspend fun execute(context: ExecutionContext, onProgress: suspend (ProgressUpdate) -> Unit) =
                run(onProgress)
        }
        ModuleRegistry.register(module)
        return ActionStep(module.id, emptyMap())
    }
}
