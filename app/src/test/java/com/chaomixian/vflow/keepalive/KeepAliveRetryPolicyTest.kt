package com.chaomixian.vflow.keepalive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveRetryPolicyTest {

    @Test
    fun `first ten attempts use thirty second interval`() {
        (0 until KeepAliveRetryPolicy.FAST_RETRY_ATTEMPTS).forEach { attempt ->
            assertEquals(30_000L, KeepAliveRetryPolicy.nextDelay(attempt))
        }
    }

    @Test
    fun `attempts from ten onward use five minute interval`() {
        assertEquals(300_000L, KeepAliveRetryPolicy.nextDelay(10))
        assertEquals(300_000L, KeepAliveRetryPolicy.nextDelay(11))
        assertEquals(300_000L, KeepAliveRetryPolicy.nextDelay(1_000))
    }

    @Test
    fun `boundary attempts zero ten and eleven are stable`() {
        assertEquals(30_000L, KeepAliveRetryPolicy.nextDelay(0))
        assertEquals(300_000L, KeepAliveRetryPolicy.nextDelay(10))
        assertEquals(300_000L, KeepAliveRetryPolicy.nextDelay(11))
    }

    @Test
    fun `policy never terminates or returns a non-positive delay`() {
        (0..10_000).forEach { attempt ->
            assertTrue(KeepAliveRetryPolicy.nextDelay(attempt) > 0L)
        }
    }

    @Test
    fun `negative attempts are treated as the first attempt`() {
        assertEquals(30_000L, KeepAliveRetryPolicy.nextDelay(-1))
    }
}
