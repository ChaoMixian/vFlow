package com.chaomixian.vflow.core.workflow.module.triggers.handlers

import com.chaomixian.vflow.core.workflow.module.triggers.ResolvedGKDRule
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS

class GKDSubscriptionTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `nested JSON5 preserves app and global rule order and prerequisites`() {
        val rules = parse(
            """
            {
              // GKD subscriptions accept JSON5.
              apps: [
                { id: 'disabled.app', enable: false, groups: [
                  { rules: [{ name: 'Skipped app', matches: '[text="Skip"]' }] },
                ] },
                { id: 'example.app', groups: [
                  { name: 'Disabled', enable: false, rules: [
                    { name: 'Skipped group', matches: '[text="Skip"]' },
                  ] },
                  { name: 'App group', rules: [
                    { name: 'Open', key: 7, matches: '[text="Open"]', activityIds: 'MainActivity' },
                    { name: 'Skipped rule', enable: false, matches: '[text="Skip"]' },
                    { name: 'Confirm', key: 8, preKeys: 7, matches: ['[clickable=true]', '[text="OK"]'],
                      anyMatches: '[text="Confirm"]', excludeMatches: '[text="Cancel"]',
                      excludeAllMatches: ['[text="Back"]', '[text="Close"]'], excludeActivityIds: ['Settings'],
                      resetMatch: 'activity', fastQuery: true },
                  ] },
                ] },
              ],
              globalGroups: [
                { name: 'Global group', rules: [
                  { name: 'Dismiss', preKeys: [7, 8], anyMatches: '[text="Dismiss"]' },
                ] },
              ],
            }
            """.trimIndent()
        )

        assertEquals(listOf("Open", "Confirm", "Dismiss"), rules.map { it.name })
        val (open, confirm, dismiss) = rules
        assertEquals("App group", open.groupName)
        assertEquals("example.app", open.appId)
        assertEquals(7, open.key)
        assertEquals(listOf("MainActivity"), open.activityIds)
        assertEquals(listOf(7), confirm.preKeys)
        assertEquals(listOf("Settings"), confirm.excludeActivityIds)
        assertEquals("activity", confirm.resetMatch)
        assertEquals(true, confirm.fastQuery)
        assertEquals(listOf("[clickable=true]", "[text=\"OK\"]"), confirm.matches.map { it.toString() })
        assertEquals(listOf("[text=\"Confirm\"]"), confirm.anyMatches.map { it.toString() })
        assertEquals(listOf("[text=\"Cancel\"]"), confirm.excludeMatches.map { it.toString() })
        assertEquals(listOf("[text=\"Back\"]", "[text=\"Close\"]"), confirm.excludeAllMatches.map { it.toString() })
        assertEquals("Global group", dismiss.groupName)
        assertNull(dismiss.appId)
        assertEquals(listOf(7, 8), dismiss.preKeys)
    }

    @Test
    fun `malformed fresh cache falls back to the remote subscription`() {
        val updated = subscription("Updated")
        withResponse(updated) { url ->
            val cache = cacheFile(url).apply { writeText("{ invalid subscription") }

            assertEquals(listOf("Updated"), load(url).map { it.name })
            assertEquals(updated, cache.readText())
        }
    }

    @Test
    fun `malformed update falls back to the last good cache without overwriting it`() {
        val original = subscription("Cached")
        withResponse("{ invalid subscription") { url ->
            val cache = cacheFile(url).apply { writeText(original) }
            expire(cache)

            assertEquals(listOf("Cached"), load(url).map { it.name })
            assertEquals(original, cache.readText())
        }
    }

    @Test
    fun `successful update replaces expired cache and serves it during the next load`() {
        val updated = subscription("Updated")
        val url = withResponse(updated) { url ->
            val cache = cacheFile(url).apply { writeText(subscription("Cached")) }
            expire(cache)

            assertEquals(listOf("Updated"), load(url).map { it.name })
            assertEquals(updated, cache.readText())
            assertEquals(listOf(cache.name), temp.root.list()!!.toList())
            url
        }

        assertEquals(listOf("Updated"), load(url).map { it.name })
    }

    @Test
    fun `a valid empty rules list replaces old rules`() {
        val emptySubscription = "{globalGroups: []}"
        withResponse(emptySubscription) { url ->
            val cache = cacheFile(url).apply { writeText(subscription("Cached")) }
            expire(cache)

            assertTrue(load(url).isEmpty())
            assertEquals(emptySubscription, cache.readText())
        }
    }

    @Test
    fun `editor download keeps the existing file when the response is not a subscription`() {
        withResponse("{ error: 'Service unavailable' }") { url ->
            val file = temp.newFile().apply { writeText(subscription("Existing")) }

            val result = runBlocking { runCatching { GKDSubscriptionLoader.downloadToFile(url, file) } }

            assertTrue(result.exceptionOrNull() is IOException)
            assertEquals(subscription("Existing"), file.readText())
        }
    }

    @Test
    fun `oversized files and chunked responses are rejected without overwriting valid cache`() {
        val oversized = subscription("Oversized").padEnd(GKDSubscriptionLoader.MAX_SUBSCRIPTION_BYTES.toInt() + 1)
        assertTrue(parse(oversized).isEmpty())

        val original = subscription("Cached")
        withResponse(oversized, chunked = true) { url ->
            val cache = cacheFile(url).apply { writeText(original) }
            expire(cache)

            assertEquals(listOf("Cached"), load(url).map { it.name })
            assertEquals(original, cache.readText())
        }
    }

    @Test
    fun `canceling during response body read leaves the last good cache available`() = runBlocking {
        val bodyStarted = CountDownLatch(1)
        val finishResponse = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/subscription") { exchange ->
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { body ->
                body.write("{ globalGroups: [".toByteArray())
                body.flush()
                bodyStarted.countDown()
                finishResponse.await(5, SECONDS)
            }
        }
        server.start()
        try {
            val original = subscription("Cached")
            val url = "http://127.0.0.1:${server.address.port}/subscription"
            val cache = cacheFile(url).apply { writeText(original) }
            expire(cache)

            val load = async { GKDSubscriptionLoader.loadRemote(url, temp.root) }
            assertTrue(withContext(Dispatchers.IO) { bodyStarted.await(5, SECONDS) })
            load.cancelAndJoin()
            assertTrue(load.isCancelled)
            assertEquals(original, cache.readText())
        } finally {
            finishResponse.countDown()
            server.stop(0)
        }
    }

    private fun subscription(name: String): String =
        """{ globalGroups: [{ rules: [{ name: '$name', matches: '[text="Button"]' }] }] }"""

    private fun expire(cache: File) {
        assertTrue(cache.setLastModified(System.currentTimeMillis() - 7_200_000L))
    }

    private fun cacheFile(url: String) = File(temp.root, "subscription_${url.hashCode()}.json")

    private fun <T> withResponse(content: String, chunked: Boolean = false, block: (String) -> T): T {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/subscription") { exchange ->
            val bytes = content.toByteArray()
            exchange.sendResponseHeaders(200, if (chunked) 0 else bytes.size.toLong())
            try {
                exchange.responseBody.use { it.write(bytes) }
            } catch (e: IOException) {
                if (!chunked) throw e
            }
        }
        server.start()
        try {
            return block("http://127.0.0.1:${server.address.port}/subscription")
        } finally {
            server.stop(0)
        }
    }

    private fun parse(content: String): List<ResolvedGKDRule> = runBlocking {
        val file = temp.newFile().apply { writeText(content) }
        GKDSubscriptionLoader.loadFile(file)
    }

    private fun load(url: String): List<ResolvedGKDRule> = runBlocking {
        GKDSubscriptionLoader.loadRemote(url, temp.root)
    }
}
