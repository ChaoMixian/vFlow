package com.chaomixian.vflow.api.auth

import com.chaomixian.vflow.api.auth.RateLimiter.RequestType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RateLimiterTest {

    @Test
    fun `each request type keeps its own defaults regardless of call order`() = runBlocking {
        val now = 1_000L
        val limits = listOf(
            RequestType.QUERY to 100,
            RequestType.EXECUTE to 10,
            RequestType.MODIFY to 60,
            RequestType.AUTH to 5
        )

        for (order in listOf(limits, limits.reversed())) {
            val limiter = RateLimiter { now }
            for ((type, limit) in order) {
                repeat(limit) { requestIndex ->
                    assertEquals(
                        RateLimitResult(true, limit, limit - requestIndex - 1, now + 60_000L),
                        limiter.checkLimit("client", type)
                    )
                }
                assertEquals(
                    RateLimitResult(false, limit, 0, now + 60_000L),
                    limiter.checkLimit("client", type)
                )
            }
        }
    }

    @Test
    fun `concurrent requests count independently per client and type`() = runBlocking {
        val limiter = RateLimiter { 1_000L }
        val start = CompletableDeferred<Unit>()
        val clients = listOf("first-client", "second-client", "third-client")
        val limits = listOf(RequestType.AUTH to 5, RequestType.EXECUTE to 10)
        val requestsPerBucket = 15
        val requests = clients.flatMap { client ->
            limits.map { (type, limit) ->
                limit to List(requestsPerBucket) {
                    async(Dispatchers.Default) {
                        start.await()
                        limiter.checkLimit(client, type)
                    }
                }
            }
        }

        start.complete(Unit)
        for ((limit, pending) in requests) {
            val (allowed, denied) = pending.awaitAll().partition { it.allowed }
            assertEquals(
                List(limit) { RateLimitResult(true, limit, it, 61_000L) },
                allowed.sortedBy { it.remaining }
            )
            assertEquals(List(requestsPerBucket - limit) { RateLimitResult(false, limit, 0, 61_000L) }, denied)
        }
    }

    @Test
    fun `window resets one millisecond after the reset timestamp`() = runBlocking {
        var now = 1_000L
        val limiter = RateLimiter { now }
        repeat(5) { limiter.checkLimit("client", RequestType.AUTH) }
        now = 2_000L
        limiter.checkLimit("client", RequestType.EXECUTE)

        val denied = RateLimitResult(false, 5, 0, 61_000L)
        now = 60_999L
        assertEquals(denied, limiter.checkLimit("client", RequestType.AUTH))
        now = 61_000L
        assertEquals(denied, limiter.checkLimit("client", RequestType.AUTH))
        now = 61_001L
        assertEquals(RateLimitResult(true, 5, 4, 121_001L), limiter.checkLimit("client", RequestType.AUTH))
        assertEquals(RateLimitResult(true, 10, 8, 62_000L), limiter.checkLimit("client", RequestType.EXECUTE))
    }

    @Test
    fun `cleanup removes only buckets past their reset timestamp`() = runBlocking {
        var now = 1_000L
        val limiter = RateLimiter { now }
        limiter.checkLimit("client", RequestType.EXECUTE)
        now = 2_000L
        limiter.checkLimit("client", RequestType.QUERY)

        now = 61_000L
        limiter.cleanup()
        assertEquals(RateLimitResult(true, 10, 8, 61_000L), limiter.checkLimit("client", RequestType.EXECUTE))

        now = 61_001L
        limiter.cleanup()
        // Move back to the boundary so checkLimit cannot reset a bucket that cleanup left behind.
        now = 61_000L
        assertEquals(RateLimitResult(true, 10, 9, 121_000L), limiter.checkLimit("client", RequestType.EXECUTE))
        assertEquals(RateLimitResult(true, 100, 98, 62_000L), limiter.checkLimit("client", RequestType.QUERY))
    }

    @Test
    fun `reset clears only the specified client and request type`() = runBlocking {
        var now = 1_000L
        val limiter = RateLimiter { now }
        repeat(10) { limiter.checkLimit("first-client", RequestType.EXECUTE) }
        limiter.checkLimit("first-client", RequestType.QUERY)
        limiter.checkLimit("second-client", RequestType.EXECUTE)

        now = 2_000L
        limiter.reset("first-client", RequestType.EXECUTE)

        assertEquals(RateLimitResult(true, 10, 9, 62_000L), limiter.checkLimit("first-client", RequestType.EXECUTE))
        assertEquals(RateLimitResult(true, 100, 98, 61_000L), limiter.checkLimit("first-client", RequestType.QUERY))
        assertEquals(RateLimitResult(true, 10, 8, 61_000L), limiter.checkLimit("second-client", RequestType.EXECUTE))
    }
}
