// 文件: test/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewRelayTest.kt
// 描述: 主框架中继引擎的单元测试。
//      使用脚本化的假 HopHttpClient 验证初始请求链。
//
// File: test/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewRelayTest.kt
// Description: Unit tests for the main-frame relay engine.
//      Verifies the initial request chain with a scripted HopHttpClient.

package com.chaomixian.vflow.core.workflow.module.network.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class MainFrameRelayTest {

    private val base = "https://relay.test"
    private lateinit var client: ScriptedHopClient
    private lateinit var cookieStore: RecordingCookieStore

    private fun setUp(vararg responses: FakeResponse.() -> Unit) {
        client = ScriptedHopClient(responses.map { FakeResponse().apply(it) })
        cookieStore = RecordingCookieStore()
    }

    private fun plan(
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String = ""
    ) = RequestPlan("$base/start", method, headers, body)

    private fun relay(
        plan: RequestPlan,
        collector: CookieCollector = CookieCollector()
    ) = MainFrameRelay(
        plan,
        client,
        cookieStore,
        collector,
        "RelayTestUA/1.0"
    )

    @Test
    fun `get request applies user headers and returns final response`() {
        setUp(
            {
                statusCode = 200
                headers = listOf(
                    "Content-Type" to "text/html; charset=utf-8",
                    "X-Custom" to "v"
                )
                body = "<html><body>hello</body></html>".toByteArray()
            }
        )

        val decision = relay(plan(headers = mapOf("Authorization" to "Bearer tok")))
            .fetchChain().response

        assertEquals(200, decision.statusCode)
        assertEquals("<html><body>hello</body></html>", String(decision.body))
        assertTrue(decision.headers.any { it.first.equals("X-Custom", true) && it.second == "v" })

        val recorded = client.requests.single()
        assertEquals("GET", recorded.method)
        assertEquals("$base/start", recorded.url)
        assertEquals("Bearer tok", recorded.header("Authorization"))
        assertEquals("RelayTestUA/1.0", recorded.header("User-Agent"))
    }

    @Test
    fun `post request sends the configured body and content type`() {
        setUp({ statusCode = 200; body = "ok".toByteArray() })

        val decision = relay(plan(method = "POST", body = "user=a&pass=b"))
            .fetchChain().response

        assertEquals(200, decision.statusCode)
        val recorded = client.requests.single()
        assertEquals("POST", recorded.method)
        assertEquals("user=a&pass=b", recorded.body?.decodeToString())
        assertEquals("application/x-www-form-urlencoded; charset=utf-8", recorded.header("Content-Type"))
    }

    @Test
    fun `redirect chain relays each hop and applies set-cookies`() {
        setUp(
            {
                statusCode = 302
                headers = listOf(
                    "Location" to "/home",
                    "Set-Cookie" to "session=abc; Path=/; HttpOnly"
                )
                body = ByteArray(0)
            },
            {
                statusCode = 200
                body = "<html><body>home</body></html>".toByteArray()
            }
        )

        val collector = CookieCollector()
        val relay = relay(plan(), collector)

        val result = relay.fetchChain()
        assertEquals(listOf("$base/start", "$base/home"), result.hopUrls)
        assertEquals(200, result.response.statusCode)
        assertEquals("<html><body>home</body></html>", String(result.response.body))

        // Set-Cookie 连同属性被记录并应用到存储 / Set-Cookie is recorded with its attributes and applied to the store
        assertEquals(1, collector.allCookies().size)
        assertEquals("abc", collector.allCookies()[0].value)
        assertTrue(collector.allCookies()[0].httpOnly)
        assertEquals(listOf("$base/start" to "session=abc; Path=/; HttpOnly"), cookieStore.applied)
    }

    @Test
    fun `redirect request carries cookies from the cookie store`() {
        setUp(
            { statusCode = 302; headers = listOf("Location" to "/home"); body = ByteArray(0) },
            { statusCode = 200; body = "ok".toByteArray() }
        )
        cookieStore.header = "session=abc"

        relay(plan()).fetchChain()

        val followUp = client.requests[1]
        assertEquals("session=abc", followUp.header("Cookie"))
    }

    @Test
    fun `301 redirect switches POST to GET`() {
        setUp(
            { statusCode = 301; headers = listOf("Location" to "/done"); body = ByteArray(0) },
            { statusCode = 200; body = "ok".toByteArray() }
        )

        relay(plan(method = "POST", body = "a=1")).fetchChain()

        val followUp = client.requests[1]
        assertEquals("GET", followUp.method)
        assertNull(followUp.body)
    }

    @Test
    fun `307 redirect preserves method and body`() {
        setUp(
            { statusCode = 307; headers = listOf("Location" to "/retry"); body = ByteArray(0) },
            { statusCode = 200; body = "ok".toByteArray() }
        )

        relay(plan(method = "POST", body = "a=1")).fetchChain()

        val followUp = client.requests[1]
        assertEquals("POST", followUp.method)
        assertEquals("a=1", followUp.body?.decodeToString())
        assertEquals("application/x-www-form-urlencoded; charset=utf-8", followUp.header("Content-Type"))
    }

    @Test
    fun `302 followed by 307 keeps the method from the current hop`() {
        setUp(
            { statusCode = 302; headers = listOf("Location" to "/next"); body = ByteArray(0) },
            { statusCode = 307; headers = listOf("Location" to "/final"); body = ByteArray(0) },
            { statusCode = 200; body = "ok".toByteArray() }
        )

        relay(plan(method = "POST", body = "a=1")).fetchChain()

        assertEquals("GET", client.requests[1].method)
        assertEquals("GET", client.requests[2].method)
        assertNull(client.requests[2].body)
    }

    @Test
    fun `302 cross origin strips credentials and custom sensitive headers`() {
        setUp(
            {
                statusCode = 302
                headers = listOf("Location" to "https://evil.test/next")
                body = ByteArray(0)
            },
            { statusCode = 200; body = "ok".toByteArray() }
        )

        val relay = relay(
            plan(
                headers = mapOf(
                    "Authorization" to "Bearer secret",
                    "Proxy-Authorization" to "Basic x",
                    "Cookie" to "sid=user",
                    "X-Api-Key" to "key",
                    "X-Auth-Token" to "token",
                    "Accept" to "text/html"
                )
            )
        )
        relay.fetchChain()

        val followUp = client.requests[1]
        assertEquals("https://evil.test/next", followUp.url)
        assertNull(followUp.header("Authorization"))
        assertNull(followUp.header("Proxy-Authorization"))
        assertNull(followUp.header("Cookie"))
        assertNull(followUp.header("X-Api-Key"))
        assertNull(followUp.header("X-Auth-Token"))
        assertEquals("text/html", followUp.header("Accept"))
    }

    @Test
    fun `307 cross origin strips credentials but preserves method and body`() {
        setUp(
            {
                statusCode = 307
                headers = listOf("Location" to "https://evil.test/next")
                body = ByteArray(0)
            },
            { statusCode = 200; body = "ok".toByteArray() }
        )

        val relay = relay(
            plan(
                method = "POST",
                body = "a=1",
                headers = mapOf(
                    "Authorization" to "Bearer secret",
                    "Cookie" to "sid=user",
                    "X-Api-Key" to "key"
                )
            )
        )
        relay.fetchChain()

        val followUp = client.requests[1]
        assertEquals("POST", followUp.method)
        assertEquals("a=1", followUp.body?.decodeToString())
        assertNull(followUp.header("Authorization"))
        assertNull(followUp.header("Cookie"))
        assertNull(followUp.header("X-Api-Key"))
    }

    @Test
    fun `same origin redirect keeps user headers`() {
        setUp(
            { statusCode = 302; headers = listOf("Location" to "/home"); body = ByteArray(0) },
            { statusCode = 200; body = "ok".toByteArray() }
        )

        relay(plan(headers = mapOf("Authorization" to "Bearer secret"))).fetchChain()

        assertEquals("Bearer secret", client.requests[1].header("Authorization"))
    }

    @Test
    fun `redirect to a non http scheme fails immediately`() {
        setUp(
            {
                statusCode = 302
                headers = listOf("Location" to "file:///data/local/tmp/secret")
                body = ByteArray(0)
            }
        )

        try {
            relay(plan()).fetchChain()
            throw AssertionError("expected RelayPolicyException")
        } catch (e: RelayPolicyException) {
            assertTrue(e.reason.contains("only http/https"))
        }
    }

    @Test
    fun `limited body reader stops at max bytes plus one`() {
        val source = okio.Buffer().write(ByteArray(1_000) { 7 })
        val body = LimitedBodyReader.read(source, maxBodyBytes = 10)
        assertEquals(11, body.size)
        assertEquals(989L, source.size)
    }

    @Test
    fun `credentials stay stripped on same-origin hops after crossing the authorized origin`() {
        val b = "https://second.test/step"
        val bNext = "https://second.test/next"
        val c = "https://third.test/final"
        setUp(
            { statusCode = 302; headers = listOf("Location" to b) },
            { statusCode = 302; headers = listOf("Location" to "/next") },
            { statusCode = 302; headers = listOf("Location" to c) },
            { statusCode = 200 }
        )
        cookieStore.headerForUrl = { url -> if (url == bNext) "site=own" else null }

        val result = relay(plan(headers = credentials)).fetchChain()

        assertEquals(listOf("$base/start", b, bNext, c), result.hopUrls)
        assertEquals("Bearer sample", client.requests.first().header("Authorization"))
        assertEquals("sid=sample", client.requests.first().header("Cookie"))
        for (request in client.requests.drop(1)) {
            assertNull(request.header("Authorization"))
            assertNull(request.header("X-Api-Key"))
            assertEquals(if (request.url == bNext) "site=own" else null, request.header("Cookie"))
        }
    }

    @Test
    fun `returning to the authorized origin never restores user credentials`() {
        setUp(
            { statusCode = 302; headers = listOf("Location" to "https://second.test/step") },
            { statusCode = 302; headers = listOf("Location" to "$base/back") },
            { statusCode = 200 }
        )
        relay(plan(headers = credentials)).fetchChain()

        assertEquals("$base/back", client.requests.last().url)
        for (request in client.requests.drop(1)) {
            assertNull(request.header("Authorization"))
            assertNull(request.header("Cookie"))
            assertNull(request.header("X-Api-Key"))
        }
    }

    @Test
    fun `too many redirects terminates the chain`() {
        val looping = List(11) { index ->
            FakeResponse().apply {
                statusCode = 302
                headers = listOf("Location" to "/loop$index")
            }
        }
        client = ScriptedHopClient(looping)
        cookieStore = RecordingCookieStore()

        org.junit.Assert.assertThrows(RelayRedirectLimitException::class.java) { relay(plan()).fetchChain() }
        assertEquals(10, client.requests.size)
    }

    @Test
    fun `unsupported 3xx does not become a synthetic success`() {
        setUp({ statusCode = 304 })
        val error = org.junit.Assert.assertThrows(RelayPolicyException::class.java) { relay(plan()).fetchChain() }
        assertTrue(error.reason.contains("304"))
    }

    private val credentials = mapOf(
        "Authorization" to "Bearer sample",
        "Cookie" to "sid=sample",
        "X-Api-Key" to "sample"
    )

    private fun MainFrameRelay.fetchChain(): MainFrameRelay.Result = runBlocking { fetch() }

    @Test
    fun `error responses are delivered to the webview`() {
        setUp({ statusCode = 404; body = "not found".toByteArray() })
        val relay = relay(plan())
        val decision = relay.fetchChain().response
        assertEquals(404, decision.statusCode)
        assertEquals("not found", String(decision.body))
    }

    @Test
    fun `duplicate set-cookie headers are all recorded`() {
        setUp(
            {
                statusCode = 200
                headers = listOf(
                    "Set-Cookie" to "a=1; Path=/",
                    "Set-Cookie" to "b=2; Path=/"
                )
                body = "ok".toByteArray()
            }
        )
        val collector = CookieCollector()
        val relay = relay(plan(), collector)
        val decision = relay.fetchChain().response

        assertEquals(200, decision.statusCode)
        assertEquals(2, collector.allCookies().size)
        assertEquals(setOf("a", "b"), collector.allCookies().map { it.name }.toSet())
    }

    @Test
    fun `final response exposes the request headers actually sent`() {
        // request_headers 输出来自最终跳跃的请求头（含传输层补充头）。
        // The request_headers output comes from the final hop's request
        // headers (including transport-level additions).
        setUp(
            {
                statusCode = 302
                headers = listOf("Location" to "/home")
            },
            {
                statusCode = 200
                requestHeaders = listOf(
                    "Host" to "relay.test",
                    "Connection" to "keep-alive",
                    "User-Agent" to "RelayTestUA/1.0"
                )
            }
        )

        val relay = relay(plan())
        val finalResponse = relay.fetchChain().response
        assertEquals(
            listOf(
                "Host" to "relay.test",
                "Connection" to "keep-alive",
                "User-Agent" to "RelayTestUA/1.0"
            ),
            finalResponse.requestHeaders
        )
    }

    @Test
    fun `hop failure is wrapped into a relay exception`() {
        client = ScriptedHopClient(emptyList(), failWith = RuntimeException("connection refused"))
        cookieStore = RecordingCookieStore()

        val relay = relay(plan())
        try {
            relay.fetchChain()
            throw AssertionError("expected RelayHopException")
        } catch (e: RelayHopException) {
            assertEquals("$base/start", e.requestedUrl)
            assertEquals("relay hop failed", e.message)
        }
    }

    // --- 测试替身 / Test doubles ------------------------------------------------

    /** 可脚本化的 HopHttpClient：按序返回预置响应并记录所有请求。
     *  A scriptable HopHttpClient: returns the scripted responses in order
     *  and records every request. */
    private class ScriptedHopClient(
        private val responses: List<FakeResponse>,
        private val failWith: Exception? = null
    ) : HopHttpClient {
        val requests = mutableListOf<HopRequest>()
        private var index = 0

        override suspend fun execute(request: HopRequest): HopResponse {
            requests.add(request)
            failWith?.let { throw it }
            if (index >= responses.size) {
                throw IllegalStateException("no scripted response left")
            }
            val response = responses[index++]
            return HopResponse(
                requestedUrl = request.url,
                statusCode = response.statusCode,
                reasonPhrase = response.reasonPhrase,
                headers = response.headers,
                body = response.body,
                isRedirect = response.statusCode in 300..399 &&
                    response.headers.any { it.first.equals("Location", true) },
                redirectLocation = response.headers
                    .firstOrNull { it.first.equals("Location", true) }?.second,
                requestHeaders = response.requestHeaders ?: request.headers
            )
        }
    }

    private class FakeResponse {
        var statusCode: Int = 200
        var reasonPhrase: String = "OK"
        var headers: List<Pair<String, String>> = emptyList()
        var body: ByteArray = ByteArray(0)

        /** 该跳跃实际发出的请求头；缺省时镜像发出的请求。
         *  The request headers actually sent on this hop; defaults to
         *  mirroring the outgoing request. */
        var requestHeaders: List<Pair<String, String>>? = null
    }

    /** 内存版 CookieStore。
     *  An in-memory CookieStore. */
    private class RecordingCookieStore : CookieStore {
        val applied = mutableListOf<Pair<String, String>>()
        var header: String? = null

        var headerForUrl: ((String) -> String?)? = null

        override fun requestCookieHeader(url: String): String? = headerForUrl?.invoke(url) ?: header

        override fun applySetCookie(url: String, setCookieValue: String) {
            applied.add(url to setCookieValue)
        }

    }

    private fun HopRequest.header(name: String): String? =
        headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
}
