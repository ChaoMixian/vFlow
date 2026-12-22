package com.chaomixian.vflow.services

import com.chaomixian.vflow.shell.ShellProcessResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit

class RootAvailabilityProbeTest {
    private var nowNanos = 0L

    private fun cache(ttlMillis: Long = 60_000L) = RootAvailabilityCache(
        ttlNanos = TimeUnit.MILLISECONDS.toNanos(ttlMillis),
        clockNanos = { nowNanos }
    )

    private fun advance(millis: Long) {
        nowNanos += TimeUnit.MILLISECONDS.toNanos(millis)
    }

    @Test
    fun `cache tracks empty fresh and expired results across ttl`() {
        val empty = cache()
        assertNull(empty.cachedValue())
        assertNull(empty.cachedFreshValue())
        assertFalse(empty.isFresh())

        val unavailable = cache(ttlMillis = 1_000)
        unavailable.record(RootProbeResult(available = false, failure = RootFailureKind.SU_NOT_EXECUTABLE))
        assertFalse(unavailable.cachedFreshValue() ?: true)
        assertTrue(unavailable.isFresh())
        advance(999)
        assertFalse(unavailable.cachedFreshValue() ?: true)
        assertTrue(unavailable.isFresh())
        advance(1)
        assertNull(unavailable.cachedFreshValue())
        assertFalse(unavailable.isFresh())
        assertFalse(unavailable.cachedValue() ?: true)

        val available = cache(ttlMillis = 1_000)
        available.record(RootProbeResult(available = true))
        assertTrue(available.cachedFreshValue() ?: false)
        advance(1_001)
        assertNull(available.cachedFreshValue())
        assertTrue(available.cachedValue() ?: false)
    }

    @Test
    fun `failure logging suppresses identical errors but logs new kinds and recovery`() {
        val cache = cache()
        val unavailable = RootProbeResult(false, RootFailureKind.SU_NOT_EXECUTABLE)

        assertTrue(cache.record(unavailable))
        assertFalse(cache.record(unavailable))
        assertFalse(cache.record(unavailable.copy(detail = "different detail")))
        assertTrue(cache.record(RootProbeResult(false, RootFailureKind.TIMED_OUT)))
        assertFalse(cache.record(RootProbeResult(available = true)))
        assertTrue(cache.record(unavailable))
    }

    @Test
    fun `launch errors are classified as permission missing or unknown`() {
        val notExecutable = classifyRootProbeError(
            IOException("Cannot run program \"su\": error=13, Permission denied")
        )
        assertEquals(RootFailureKind.SU_NOT_EXECUTABLE, notExecutable.failure)
        assertFalse(notExecutable.available)

        val missing = classifyRootProbeError(
            IOException("Cannot run program \"su\": error=2, No such file or directory")
        )
        assertEquals(RootFailureKind.SU_NOT_FOUND, missing.failure)

        val fileMissing = classifyRootProbeError(FileNotFoundException("su"))
        assertEquals(RootFailureKind.SU_NOT_FOUND, fileMissing.failure)

        val result = classifyRootProbeError(IllegalStateException("boom"))

        assertEquals(RootFailureKind.UNKNOWN, result.failure)
        assertEquals("boom", result.detail)
    }

    @Test
    fun `shell results distinguish outcomes and failure summaries stay concise`() {
        val success = classifyRootProbeResult(ShellProcessResult("", "", 0))
        assertTrue(success.available)
        assertNull(success.failure)

        val timeout = classifyRootProbeResult(
            ShellProcessResult("", "", -1, failure = "Shell command timed out after 60000 ms")
        )
        assertFalse(timeout.available)
        assertEquals(RootFailureKind.TIMED_OUT, timeout.failure)

        val denied = classifyRootProbeResult(ShellProcessResult("", "Permission denied", 1))
        assertFalse(denied.available)
        assertEquals(RootFailureKind.NON_ZERO_EXIT, denied.failure)
        assertEquals(1, denied.exitCode)

        val summary = describeRootProbeFailure(
            RootProbeResult(false, RootFailureKind.SU_NOT_EXECUTABLE)
        )

        assertEquals("su is not executable by this app (error=13, Permission denied)", summary)
        assertFalse(summary.contains("\n"))
        assertFalse(summary.contains("\tat "))
    }
}
