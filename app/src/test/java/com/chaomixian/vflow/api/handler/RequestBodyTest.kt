package com.chaomixian.vflow.api.handler

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.chaomixian.vflow.api.auth.AuthManager
import com.chaomixian.vflow.api.auth.RateLimiter
import com.chaomixian.vflow.api.auth.TokenInfo
import com.chaomixian.vflow.api.model.ExecuteWorkflowRequest
import com.chaomixian.vflow.api.server.ApiDependencies
import com.chaomixian.vflow.api.server.ApiServer
import com.chaomixian.vflow.api.server.ExecutionManager
import com.chaomixian.vflow.core.workflow.WorkflowManager
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.lang.reflect.Proxy
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RequestBodyTest {
    private val gson = Gson()
    private val handler = object : BaseHandler(RateLimiter(), gson) {
        fun parse(session: NanoHTTPD.IHTTPSession): ExecuteWorkflowRequest? =
            parseRequestBody(session, ExecuteWorkflowRequest::class.java)

        fun parseImport(session: NanoHTTPD.IHTTPSession): ImportWorkflowDataRequest? =
            parseRequestBody(session, ImportWorkflowDataRequest::class.java)
    }

    @Test
    fun `short reads preserve UTF-8 and stop at the declared byte count`() {
        val value = "工作流 🚀"
        val body = requestJson(value)
        val stream = ShortReadStream(body + "next".encodeToByteArray())

        val request = handler.parse(Session(mapOf("content-length" to body.size.toString()), stream))

        assertEquals(value, request?.inputVariables?.get("text")?.value)
        assertEquals("next", stream.readBytes().decodeToString())
    }

    @Test
    fun `early EOF rejects even a complete JSON prefix`() {
        val body = "{}".encodeToByteArray()
        val error = assertThrows(RequestBodyException::class.java) {
            handler.parse(Session(mapOf("content-length" to "3"), ShortReadStream(body)))
        }

        assertEquals(Status.BAD_REQUEST, error.status)
        assertEquals("Truncated request body", error.message)
    }

    @Test
    fun `invalid UTF-8 and invalid JSON are rejected`() {
        val invalidUtf8 = "{\"unknown\":\"".encodeToByteArray() + byteArrayOf(0xE4.toByte()) +
            "\"}".encodeToByteArray()
        val encodingError = assertThrows(RequestBodyException::class.java) {
            handler.parse(Session.withBody(invalidUtf8))
        }
        assertEquals("Invalid UTF-8 request body", encodingError.message)

        for (json in listOf("null", " ", "{\"async\":", "{async:false}", "{} {}")) {
            val error = assertThrows(RequestBodyException::class.java) {
                handler.parse(Session.withBody(json.encodeToByteArray()))
            }
            assertEquals(Status.BAD_REQUEST, error.status)
            assertEquals("Invalid request body", error.message)
        }
    }

    @Test
    fun `body limit accepts the boundary and rejects larger declarations before reading`() {
        val body = ByteArray(MAX_REQUEST_BODY_BYTES) { ' '.code.toByte() }
        "{}".encodeToByteArray().copyInto(body)
        assertEquals(ExecuteWorkflowRequest(), handler.parse(Session.withBody(body)))

        for (length in listOf((MAX_REQUEST_BODY_BYTES + 1).toString(), "9223372036854775808")) {
            val error = assertThrows(RequestBodyException::class.java) {
                handler.parse(Session(mapOf("content-length" to length)))
            }
            assertEquals(Status.PAYLOAD_TOO_LARGE, error.status)
        }
    }

    @Test
    fun `a workflow import just under 8 MiB parses successfully`() {
        val prefix = """{"workflow":{"name":"大工作流","description":"""".encodeToByteArray()
        val suffix = "\"}}".encodeToByteArray()
        val body = ByteArray(8 * 1024 * 1024 - 1) { 'x'.code.toByte() }
        prefix.copyInto(body)
        suffix.copyInto(body, destinationOffset = body.size - suffix.size)

        val workflow = handler.parseImport(Session.withBody(body))?.workflow

        assertEquals("大工作流", workflow?.name)
        assertEquals(body.size - prefix.size - suffix.size, workflow?.description?.length)
    }

    @Test
    fun `absent and zero lengths are empty and invalid lengths are rejected`() {
        assertNull(handler.parse(Session(emptyMap())))
        assertNull(handler.parse(Session(mapOf("content-length" to "0"))))

        for (length in listOf("", "-1", "+1", "1.0")) {
            val error = assertThrows(RequestBodyException::class.java) {
                handler.parse(Session(mapOf("content-length" to length)))
            }
            assertEquals(Status.BAD_REQUEST, error.status)
            assertEquals("Invalid Content-Length", error.message)
        }

        val error = assertThrows(RequestBodyException::class.java) {
            handler.parse(Session(mapOf("transfer-encoding" to "chunked")))
        }
        assertEquals(Status.BAD_REQUEST, error.status)
        assertEquals("Unsupported Transfer-Encoding", error.message)
    }

    @Test
    fun `IO failures are distinct from early EOF`() {
        val stream = object : InputStream() {
            override fun read(): Int = throw IOException("read failed")
        }
        val error = assertThrows(RequestBodyException::class.java) {
            handler.parse(Session(mapOf("content-length" to "2"), stream))
        }

        assertEquals(Status.BAD_REQUEST, error.status)
        assertEquals("Failed to read request body", error.message)
    }

    @Test
    fun `a shared handler keeps concurrent request bodies independent`() {
        val values = (1..8).map { "请求 $it 🚀" }
        val readsStarted = CyclicBarrier(values.size)
        val pool = Executors.newFixedThreadPool(values.size)
        try {
            val results = values.map { value ->
                pool.submit(Callable {
                    val body = requestJson(value)
                    val stream = ShortReadStream(body) { readsStarted.await(5, TimeUnit.SECONDS) }
                    val request = handler.parse(Session(mapOf("content-length" to body.size.toString()), stream))
                    request?.inputVariables?.get("text")?.value
                })
            }
            assertEquals(values, results.map { it.get(5, TimeUnit.SECONDS) })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `API rejects invalid execution bodies before workflow lookup and accepts omitted bodies`() {
        val token = TokenInfo("test-token", null, "test-device", null, 0, Long.MAX_VALUE, null)
        val workflowLookups = AtomicInteger()
        val prefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            check(method.name == "getString")
            when (args[0]) {
                "tokens" -> gson.toJson(mapOf(token.token to token))
                "workflow_list" -> {
                    workflowLookups.incrementAndGet()
                    null
                }
                else -> error("Unexpected preference: ${args[0]}")
            }
        } as SharedPreferences
        val context = object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
        }
        val workflows = WorkflowManager(context)
        val server = ApiServer(0, AuthManager(context), ApiDependencies(context, workflows, null, ExecutionManager(workflows)))
        val auth = mapOf("authorization" to "Bearer ${token.token}")
        server.startServer()
        try {
            val invalid = Session(auth + ("content-length" to "1"), ByteArrayInputStream("{".encodeToByteArray()))
            server.serve(invalid).use { response ->
                assertEquals(Status.BAD_REQUEST, response.status)
                assertEquals("Invalid request body", response.json()["message"].asString)
                assertTrue(response.isCloseConnection)
            }
            server.serve(Session(auth + ("content-length" to (MAX_REQUEST_BODY_BYTES + 1).toString()))).use { response ->
                assertEquals(Status.PAYLOAD_TOO_LARGE, response.status)
                assertTrue(response.isCloseConnection)
            }
            assertEquals(0, workflowLookups.get())

            server.serve(Session(auth)).use { response ->
                val json = response.json()
                assertEquals(1003, json["code"].asInt)
                assertEquals("Workflow execution failed: Workflow not found", json["message"].asString)
            }
            server.serve(Session(auth, uri = "/api/v1/workflows/missing/duplicate")).use { response ->
                assertEquals(1001, response.json()["code"].asInt)
            }
            assertEquals(2, workflowLookups.get())
        } finally {
            server.stopServer()
        }
    }

    private fun requestJson(value: String): ByteArray =
        """{"input_variables":{"text":{"type":"string","value":"$value"}}}""".encodeToByteArray()

    private fun NanoHTTPD.Response.json(): JsonObject =
        JsonParser.parseReader(data.bufferedReader(Charsets.UTF_8)).asJsonObject

    private class ShortReadStream(body: ByteArray, private val onFirstRead: () -> Unit = {}) : ByteArrayInputStream(body) {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (pos == 0) onFirstRead()
            return super.read(buffer, offset, minOf(1, length))
        }
    }

    private class Session(
        private val headers: Map<String, String>,
        private val stream: InputStream? = null,
        private val uri: String = "/api/v1/workflows/missing/execute"
    ) : NanoHTTPD.IHTTPSession {
        override fun getHeaders() = headers
        override fun getInputStream() = checkNotNull(stream) { "Request should not read the input stream" }
        override fun getMethod() = NanoHTTPD.Method.POST
        override fun getUri() = uri
        override fun execute(): Unit = error("Unexpected execute")
        override fun getCookies(): NanoHTTPD.CookieHandler = error("Unexpected cookies")
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getParms(): Map<String, String> = error("Unexpected params")
        override fun getParameters(): Map<String, List<String>> = error("Unexpected parameters")
        override fun getQueryParameterString(): String = error("Unexpected query")
        override fun parseBody(files: MutableMap<String, String>): Unit = error("Unexpected parseBody")
        override fun getRemoteIpAddress(): String = error("Unexpected address")
        override fun getRemoteHostName(): String = error("Unexpected hostname")

        companion object {
            fun withBody(body: ByteArray) = Session(
                mapOf("content-length" to body.size.toString()),
                ByteArrayInputStream(body)
            )
        }
    }
}
