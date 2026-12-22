package com.chaomixian.vflow.core.logging

import android.app.Application
import android.content.Context
import com.chaomixian.vflow.core.execution.ExecutionState
import com.chaomixian.vflow.core.execution.ExecutionStateBus
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, manifest = Config.NONE)
class ExecutionLoggerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private var initialSubscriptionCount = 0

    @Before
    fun setUp() {
        ExecutionLogger.stop()
        ExecutionLogger.recordOverride = null
        runBlocking { awaitSubscriptionCount(0) }
        initialSubscriptionCount = subscriptionCount()
    }

    @After
    fun tearDown() {
        ExecutionLogger.stop()
        ExecutionLogger.recordOverride = null
    }

    @Test
    fun duplicateInitializeKeepsSingleSubscription() = runBlocking {
        ExecutionLogger.initialize(context)
        awaitSubscriptionCount(initialSubscriptionCount + 1)

        ExecutionLogger.initialize(context)

        assertEquals(initialSubscriptionCount + 1, subscriptionCount())
    }

    @Test
    fun stopRemovesSubscriptionAndReinitializeRestoresIt() {
        runBlocking {
            ExecutionLogger.initialize(context)
            awaitSubscriptionCount(initialSubscriptionCount + 1)

            ExecutionLogger.stop()
            awaitSubscriptionCount(initialSubscriptionCount)

            ExecutionLogger.initialize(context)
            awaitSubscriptionCount(initialSubscriptionCount + 1)
        }
    }

    @Test
    fun consumesStatesInPostOrder() = runBlocking {
        val workflowIds = CopyOnWriteArrayList<String>()
        ExecutionLogger.recordOverride = { state -> workflowIds += state.workflowId }
        ExecutionLogger.initialize(context)
        awaitSubscriptionCount(initialSubscriptionCount + 1)

        ExecutionStateBus.postState(ExecutionState.Finished("workflow-1", "execution-1", null))
        ExecutionStateBus.postState(ExecutionState.Cancelled("workflow-2", "execution-2", null))
        ExecutionStateBus.postState(ExecutionState.Failure("workflow-3", "execution-3", 0, null))

        awaitSize(workflowIds, 3)
        assertEquals(listOf("workflow-1", "workflow-2", "workflow-3"), workflowIds.toList())
    }

    @Test
    fun duplicateStatesAreNotDeduplicated() = runBlocking {
        val received = CopyOnWriteArrayList<ExecutionState>()
        ExecutionLogger.recordOverride = { state -> received += state }
        ExecutionLogger.initialize(context)
        awaitSubscriptionCount(initialSubscriptionCount + 1)

        val state = ExecutionState.Finished("workflow-1", "execution-1", null)
        ExecutionStateBus.postState(state)
        ExecutionStateBus.postState(state)

        awaitSize(received, 2)
        assertEquals(2, received.size)
    }

    private suspend fun awaitSubscriptionCount(expected: Int): Int =
        withTimeout(SUBSCRIBE_TIMEOUT_MS) {
            while (subscriptionCount() != expected) {
                delay(10)
            }
            subscriptionCount()
        }

    private suspend fun awaitSize(list: List<*>, expected: Int) {
        withTimeout(SUBSCRIBE_TIMEOUT_MS) {
            while (list.size < expected) {
                delay(10)
            }
        }
    }

    private companion object {
        const val SUBSCRIBE_TIMEOUT_MS = 5_000L
    }

    /**
     * [ExecutionStateBus.stateFlow] 对外只暴露 [SharedFlow]，测试通过反射读取其背后的
     * [MutableSharedFlow] 订阅数，避免为测试改动生产总线 API。
     */
    private fun subscriptionCount(): Int {
        val field = ExecutionStateBus::class.java.getDeclaredField("_stateFlow")
        field.isAccessible = true
        val flow = field.get(ExecutionStateBus) as MutableSharedFlow<*>
        return flow.subscriptionCount.value
    }
}
