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
    fun `cache is empty until a probe result is recorded`() {
        val cache = cache()

        assertNull(cache.cachedValue())
        assertNull(cache.cachedFreshValue())
        assertFalse(cache.isFresh())
    }

    @Test
    fun `fresh results are reused until the ttl expires`() {
        val cache = cache(ttlMillis = 1_000)
        cache.record(RootProbeResult(available = false, failure = RootFailureKind.SU_NOT_EXECUTABLE))

        assertFalse(cache.cachedFreshValue() ?: true)
        assertTrue(cache.isFresh())

        advance(999)
        assertFalse(cache.cachedFreshValue() ?: true)
        assertTrue(cache.isFresh())

        advance(1)
        assertNull(cache.cachedFreshValue())
        assertFalse(cache.isFresh())
        assertFalse(cache.cachedValue() ?: true)
    }

    @Test
    fun `available results are cached as well`() {
        val cache = cache(ttlMillis = 1_000)
        cache.record(RootProbeResult(available = true))

        assertTrue(cache.cachedFreshValue() ?: false)
        advance(1_001)
        assertNull(cache.cachedFreshValue())
        assertTrue(cache.cachedValue() ?: false)
    }

    @Test
    fun `repeated identical failures are logged only once`() {
        val cache = cache()
        val result = RootProbeResult(available = false, failure = RootFailureKind.SU_NOT_EXECUTABLE)

        assertTrue(cache.record(result))
        assertFalse(cache.record(result))
        assertFalse(cache.record(result.copy(detail = "different detail")))
    }

    @Test
    fun `a different failure kind is logged again`() {
        val cache = cache()

        assertTrue(cache.record(RootProbeResult(false, RootFailureKind.SU_NOT_EXECUTABLE)))
        assertTrue(cache.record(RootProbeResult(false, RootFailureKind.TIMED_OUT)))
    }

    @Test
    fun `recovery resets failure log suppression`() {
        val cache = cache()
        val unavailable = RootProbeResult(false, RootFailureKind.SU_NOT_EXECUTABLE)

        assertTrue(cache.record(unavailable))
        assertFalse(cache.record(unavailable))
        assertFalse(cache.record(RootProbeResult(available = true)))
        assertTrue(cache.record(unavailable))
    }

    @Test
    fun `permission and missing binary errors are classified`() {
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
    }

    @Test
    fun `unexpected launch errors fall back to the unknown category`() {
        val result = classifyRootProbeError(IllegalStateException("boom"))

        assertEquals(RootFailureKind.UNKNOWN, result.failure)
        assertEquals("boom", result.detail)
    }

    @Test
    fun `shell results distinguish success timeout and non zero exits`() {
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
    }

    @Test
    fun `failure summaries are concise single lines`() {
        val summary = describeRootProbeFailure(
            RootProbeResult(false, RootFailureKind.SU_NOT_EXECUTABLE)
        )

        assertEquals("su is not executable by this app (error=13, Permission denied)", summary)
        assertFalse(summary.contains("\n"))
        assertFalse(summary.contains("\tat "))
    }
}
