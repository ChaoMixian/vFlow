package com.chaomixian.vflow.services

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiLaunchCoordinatorTest {

    @Test
    fun directVisibleImmediately_doesNotFallBack() = runTest {
        val clock = FakeClock()
        var shizukuCalls = 0
        var notificationCalls = 0

        val outcome = coordinator(
            clock = clock,
            visibleProbe = { true }
        ).launch(
            token = 1L,
            directStart = {},
            shizukuStart = {
                shizukuCalls++
                false
            },
            postNotification = { notificationCalls++ }
        )

        assertEquals(LaunchDecision.DIRECT_VISIBLE, outcome.decision)
        assertFalse(outcome.directStartFailed)
        assertEquals(0, shizukuCalls)
        assertEquals(0, notificationCalls)
        assertEquals(0L, clock.now)
    }

    @Test
    fun directVisibilityTimeout_triesShizukuAndStopsWhenUiAppears() = runTest {
        val clock = FakeClock()
        var visibleToken = -1L
        var shizukuCalls = 0
        var notificationCalls = 0

        val outcome = coordinator(
            clock = clock,
            visibleProbe = { it == visibleToken }
        ).launch(
            token = 7L,
            directStart = {},
            shizukuStart = {
                shizukuCalls++
                visibleToken = 7L
                true
            },
            postNotification = { notificationCalls++ }
        )

        assertEquals(LaunchDecision.SHIZUKU_VISIBLE, outcome.decision)
        assertTrue(outcome.shizukuAttempted)
        assertTrue(outcome.shizukuSucceeded)
        assertEquals(1, shizukuCalls)
        assertEquals(0, notificationCalls)
        assertTrue(clock.now >= 1_800L)
    }

    @Test
    fun shizukuFailure_postsNotificationExactlyOnce() = runTest {
        val clock = FakeClock()
        var notificationCalls = 0

        val outcome = coordinator(
            clock = clock,
            visibleProbe = { false }
        ).launch(
            token = 3L,
            directStart = {},
            shizukuStart = { false },
            postNotification = { notificationCalls++ }
        )

        assertEquals(LaunchDecision.NOTIFICATION_FALLBACK, outcome.decision)
        assertTrue(outcome.shizukuAttempted)
        assertFalse(outcome.shizukuSucceeded)
        assertTrue(outcome.notificationPosted)
        assertEquals(1, notificationCalls)
    }

    @Test
    fun directStartException_fallsBackWithoutWaitingForTimeout() = runTest {
        val clock = FakeClock()
        var shizukuCalls = 0
        var notificationCalls = 0

        val outcome = coordinator(
            clock = clock,
            visibleProbe = { false }
        ).launch(
            token = 9L,
            directStart = { throw IllegalStateException("background launch blocked") },
            shizukuStart = {
                shizukuCalls++
                false
            },
            postNotification = { notificationCalls++ }
        )

        assertEquals(LaunchDecision.NOTIFICATION_FALLBACK, outcome.decision)
        assertTrue(outcome.directStartFailed)
        assertEquals(1, shizukuCalls)
        assertEquals(1, notificationCalls)
        assertEquals(0L, clock.now)
    }

    @Test
    fun fallbackPolicyOnlyContinuesWhenDirectLaunchIsUnverified() {
        assertFalse(LaunchFallbackPolicy.shouldFallbackAfterDirect(visible = true, startFailed = false))
        assertTrue(LaunchFallbackPolicy.shouldFallbackAfterDirect(visible = false, startFailed = false))
        assertTrue(LaunchFallbackPolicy.shouldFallbackAfterDirect(visible = true, startFailed = true))

        assertFalse(LaunchFallbackPolicy.shouldPostNotification(visible = true))
        assertTrue(LaunchFallbackPolicy.shouldPostNotification(visible = false))
    }

    private fun coordinator(
        clock: FakeClock,
        visibleProbe: (Long) -> Boolean
    ): UiLaunchCoordinator {
        return UiLaunchCoordinator(
            visibleProbe = visibleProbe,
            nowMs = { clock.now },
            sleepMs = { clock.sleep(it) }
        )
    }

    private class FakeClock {
        var now: Long = 0L

        fun sleep(durationMs: Long) {
            now += durationMs
        }
    }
}
