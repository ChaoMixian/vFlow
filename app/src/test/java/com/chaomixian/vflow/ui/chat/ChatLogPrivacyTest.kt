package com.chaomixian.vflow.ui.chat

import com.chaomixian.vflow.core.logging.DebugLogger
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatLogPrivacyTest {

    private val fakeKey = "sk-" + "test-sentinel-do-not-use-0123456789"
    private val userMessage = "PRIVATE_USER_MESSAGE_SENTINEL_148"
    private val toolOutput = "TOOL_OUTPUT_SENTINEL_148"
    private val email = "user@example.com"

    @Test
    fun safeUrl_keepsOnlySchemeHostPortAndPath() {
        val userInfo = "user:" + "fake-" + "userinfo-" + "secret"
        val url = "https://$userInfo@api.example.com:8443/v1/chat/completions" +
            "?api_key=$fakeKey&contact=$email#fragment"

        val safe = ChatLogPrivacy.safeUrl(url)

        assertTrue(safe == "https://api.example.com:8443/v1/chat/completions")
        assertFalse(safe.contains(userInfo))
        assertFalse(safe.contains(fakeKey))
        assertFalse(safe.contains(email))
        assertFalse(safe.contains("?"))
        assertFalse(safe.contains("#"))
    }

    @Test
    fun textMetadata_neverContainsBody() {
        val text = "$userMessage\n$toolOutput\n$email\n$fakeKey"

        val description = ChatLogPrivacy.describeText("content", text)

        assertTrue(description.contains("contentChars=${text.length}"))
        assertTrue(description.contains("contentLines=4"))
        assertTrue(description.contains("contentEmpty=false"))
        assertFalse(description.contains(userMessage))
        assertFalse(description.contains(toolOutput))
        assertFalse(description.contains(email))
        assertFalse(description.contains(fakeKey))
    }

    @Test
    fun toolMetadata_keepsIdsAndLengthsOnly() {
        val calls = listOf(
            ChatToolCall(
                id = "call_148",
                name = "vflow_test_tool",
                argumentsJson = """{"text":"$userMessage","key":"$fakeKey"}""",
            )
        )
        val results = listOf(
            ChatToolResult(
                callId = "call_148",
                name = "vflow_test_tool",
                status = ChatToolResultStatus.SUCCESS,
                summary = "summary $userMessage",
                outputText = toolOutput,
            )
        )

        val callDescription = ChatLogPrivacy.describeToolCalls(calls)
        val resultDescription = ChatLogPrivacy.describeToolResults(results)

        assertTrue(callDescription.contains("name=vflow_test_tool"))
        assertTrue(callDescription.contains("id=call_148"))
        assertTrue(callDescription.contains("argsChars="))
        assertTrue(resultDescription.contains("status=SUCCESS"))
        assertTrue(resultDescription.contains("summaryChars="))
        assertTrue(resultDescription.contains("outputChars=${toolOutput.length}"))
        listOf(callDescription, resultDescription).forEach { description ->
            assertFalse(description.contains(userMessage))
            assertFalse(description.contains(toolOutput))
            assertFalse(description.contains(fakeKey))
            assertFalse(description.contains(email))
        }
    }

    @Test
    fun httpFailures_haveControlledPromptsAndCorrelationMetadata() {
        val errorBody = """{"error":{"code":"invalid_api_key","message":"$userMessage $fakeKey $email"}}"""

        val auth = ChatRequestFailure.fromHttp(
            status = 401,
            body = errorBody,
            requestId = "req_test_148",
            code = "invalid_api_key",
        ).userMessage()
        val unavailable = ChatRequestFailure.fromHttp(
            status = 503,
            body = errorBody,
            requestId = "req_test_148",
            code = "server_error",
        ).userMessage()
        val invalidJson = ChatRequestFailure.invalidJson(
            status = 200,
            body = errorBody,
            requestId = "req_test_148",
        ).userMessage()
        val empty = ChatRequestFailure.emptyResponse(
            status = 200,
            requestId = "req_test_148",
        ).userMessage()

        assertTrue(auth.contains("认证失败"))
        assertTrue(auth.contains("status=401"))
        assertTrue(auth.contains("code=invalid_api_key"))
        assertTrue(auth.contains("requestId=req_test_148"))
        assertTrue(auth.contains("bodyChars=${errorBody.length}"))
        assertTrue(auth.contains("bodyHash="))
        assertTrue(unavailable.contains("服务暂时不可用"))
        assertTrue(unavailable.contains("status=503"))
        assertTrue(invalidJson.contains("无法解析的 JSON"))
        assertTrue(invalidJson.contains("bodyChars=${errorBody.length}"))
        assertTrue(empty.contains("空响应"))
        listOf(auth, unavailable, invalidJson, empty).forEach { message ->
            assertFalse(message.contains(userMessage))
            assertFalse(message.contains(fakeKey))
            assertFalse(message.contains(email))
        }
    }

    @Test
    fun toolFailureReason_doesNotEchoExceptionMessage() {
        val throwable = IllegalStateException("$userMessage $fakeKey $email $toolOutput")

        val reason = ChatLogPrivacy.toolFailureReason(throwable)
        val userFacing = ChatLogPrivacy.userFacingFailure(throwable)

        assertTrue(reason.contains("IllegalStateException"))
        assertFalse(reason.contains(userMessage))
        assertFalse(reason.contains(fakeKey))
        assertFalse(reason.contains(email))
        assertFalse(userFacing.contains(userMessage))
        assertFalse(userFacing.contains(fakeKey))
        assertFalse(userFacing.contains(email))
    }

    @Test
    fun chatClient_logsAndErrorsDoNotContainSentinels() = runBlocking {
        val responseBody = """
            {"error":{"code":"invalid_api_key","type":"authentication_error",
            "message":"echo $userMessage $fakeKey $email $toolOutput"}}
        """.trimIndent()

        FakeHttpServer(
            status = 401,
            body = responseBody,
            headers = mapOf("x-request-id" to "req_test_148"),
        ).use { server ->
            val client = ChatCompletionClient(OkHttpClient.Builder().build())
            val userInfo = "user:" + "fake-userinfo-" + "sentinel"
            val preset = ChatPresetConfig(
                name = "privacy-test",
                model = "test-model",
                apiKey = fakeKey,
                baseUrl = "http://$userInfo@127.0.0.1:${server.port}/v1?token=$userMessage#fragment",
            )
            val history = listOf(
                ChatMessage(
                    role = ChatMessageRole.USER,
                    content = "$userMessage $email",
                    timestampMillis = 1L,
                )
            )

            val failure = runCatching {
                client.generateReply(preset = preset, history = history)
            }.exceptionOrNull()

            assertTrue(failure is ChatRequestException)
            val message = failure?.message.orEmpty()
            assertTrue(message.contains("认证失败"))
            assertTrue(message.contains("status=401"))
            assertTrue(message.contains("code=invalid_api_key"))
            assertTrue(message.contains("bodyChars="))
            assertTrue(message.contains("bodyHash="))
            assertFalse(message.contains(fakeKey))
            assertFalse(message.contains(userMessage))
            assertFalse(message.contains(email))
            assertFalse(message.contains(toolOutput))
            assertFalse(message.contains(userInfo))
            assertFalse(message.contains("token="))
            assertFalse(message.contains("#fragment"))
        }

        val logs = DebugLogger.getRecentLogsForCrash().joinToString(separator = "\n")
        assertTrue(logs.contains("HTTP response"))
        assertTrue(logs.contains("code=401"))
        assertTrue(logs.contains("bodyChars="))
        assertTrue(logs.contains("lastUserChars="))
        assertFalse(logs.contains(fakeKey))
        assertFalse(logs.contains(userMessage))
        assertFalse(logs.contains(email))
        assertFalse(logs.contains(toolOutput))
        assertFalse(logs.contains("fake-userinfo"))
        assertFalse(logs.contains("token="))
        assertFalse(logs.contains("#fragment"))
    }

    @Test
    fun chatClient_distinguishesInvalidJsonEmptyAndUnavailable() = runBlocking {
        val invalidBody = """$userMessage $fakeKey {"broken":"""
        val unavailableBody = """{"error":{"code":"server_error","message":"$userMessage $fakeKey"}}"""

        val invalidMessage = clientFailureMessage(server = FakeHttpServer(200, invalidBody))
        val emptyMessage = clientFailureMessage(server = FakeHttpServer(200, ""))
        val unavailableMessage = clientFailureMessage(server = FakeHttpServer(503, unavailableBody))

        assertTrue(invalidMessage.contains("无法解析的 JSON"))
        assertTrue(invalidMessage.contains("bodyChars=${invalidBody.length}"))
        assertTrue(emptyMessage.contains("空响应"))
        assertTrue(unavailableMessage.contains("服务暂时不可用"))
        assertTrue(unavailableMessage.contains("status=503"))
        assertTrue(unavailableMessage.contains("code=server_error"))
        listOf(invalidMessage, emptyMessage, unavailableMessage).forEach { message ->
            assertFalse(message.contains(userMessage))
            assertFalse(message.contains(fakeKey))
        }
    }

    @Test
    fun chatClient_doesNotConvertCancellation() = runBlocking {
        FakeHttpServer(status = 200, body = "", delayMillis = 5_000).use { server ->
            val client = ChatCompletionClient(OkHttpClient.Builder().build())
            val thrown = runCatching {
                withTimeout(300) {
                    client.generateReply(
                        preset = ChatPresetConfig(
                            model = "test-model",
                            baseUrl = "${server.baseUrl}/v1",
                        ),
                        history = listOf(
                            ChatMessage(
                                role = ChatMessageRole.USER,
                                content = userMessage,
                                timestampMillis = 1L,
                            )
                        ),
                    )
                }
            }.exceptionOrNull()

            assertTrue(thrown is CancellationException)
        }
    }

    @Test
    fun chatClient_cancelsDuringBodyReadAfterHeaders() = runBlocking {
        SlowBodyHttpServer(body = "$userMessage $fakeKey $toolOutput").use { server ->
            val client = ChatCompletionClient(
                OkHttpClient.Builder()
                    .readTimeout(2, TimeUnit.SECONDS)
                    .build()
            )
            val request = async(Dispatchers.IO) {
                client.generateReply(
                    preset = ChatPresetConfig(
                        model = "test-model",
                        baseUrl = "${server.baseUrl}/v1",
                    ),
                    history = listOf(
                        ChatMessage(
                            role = ChatMessageRole.USER,
                            content = userMessage,
                            timestampMillis = 1L,
                        )
                    ),
                )
            }

            assertTrue(
                "server never flushed response headers",
                server.headersFlushed.await(5, TimeUnit.SECONDS),
            )
            delay(100)

            val startedNanos = System.nanoTime()
            request.cancel()
            val joinFailure = runCatching {
                withTimeout(300) { request.join() }
            }.exceptionOrNull()
            val elapsedMillis = (System.nanoTime() - startedNanos) / 1_000_000

            assertNull(
                "cancellation was blocked by the response body read after ${elapsedMillis}ms: $joinFailure",
                joinFailure,
            )
            assertTrue("cancellation took ${elapsedMillis}ms", elapsedMillis < 1_000)

            val thrown = runCatching { request.await() }.exceptionOrNull()
            assertTrue("expected CancellationException but got $thrown", thrown is CancellationException)

            val logs = DebugLogger.getRecentLogsForCrash().joinToString(separator = "\n")
            assertFalse(logs.contains(userMessage))
            assertFalse(logs.contains(fakeKey))
            assertFalse(logs.contains(toolOutput))
        }
    }

    @Test
    fun chatClient_mapsBodyReadIoExceptionToNetworkFailure() = runBlocking {
        TruncatedBodyHttpServer().use { server ->
            val client = ChatCompletionClient(
                OkHttpClient.Builder()
                    .readTimeout(500, TimeUnit.MILLISECONDS)
                    .build()
            )
            val failure = runCatching {
                client.generateReply(
                    preset = ChatPresetConfig(
                        model = "test-model",
                        baseUrl = "${server.baseUrl}/v1",
                    ),
                    history = listOf(
                        ChatMessage(
                            role = ChatMessageRole.USER,
                            content = userMessage,
                            timestampMillis = 1L,
                        )
                    ),
                )
            }.exceptionOrNull()

            assertTrue("expected ChatRequestException but got $failure", failure is ChatRequestException)
            val message = failure?.message.orEmpty()
            assertTrue(message.contains("无法连接模型服务"))
            assertTrue(message.contains("requestId=req_"))
            assertFalse(message.contains(userMessage))
            assertFalse(message.contains(fakeKey))
        }
    }

    private suspend fun clientFailureMessage(server: FakeHttpServer): String {
        server.use {
            val client = ChatCompletionClient(OkHttpClient.Builder().build())
            val failure = runCatching {
                client.generateReply(
                    preset = ChatPresetConfig(
                        model = "test-model",
                        baseUrl = "${server.baseUrl}/v1",
                    ),
                    history = listOf(
                        ChatMessage(
                            role = ChatMessageRole.USER,
                            content = userMessage,
                            timestampMillis = 1L,
                        )
                    ),
                )
            }.exceptionOrNull()
            assertTrue(failure is ChatRequestException)
            return failure?.message.orEmpty()
        }
    }

    private class FakeHttpServer(
        private val status: Int,
        private val body: String,
        private val headers: Map<String, String> = emptyMap(),
        private val delayMillis: Long = 0,
    ) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.requestBody.readBytes()
                if (delayMillis > 0) {
                    Thread.sleep(delayMillis)
                }
                headers.forEach { (name, value) ->
                    exchange.responseHeaders.add(name, value)
                }
                val responseBytes = body.toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(status, responseBytes.size.toLong())
                exchange.responseBody.use { output ->
                    output.write(responseBytes)
                }
            }
            start()
        }

        val baseUrl: String
            get() = "http://127.0.0.1:${server.address.port}"

        val port: Int
            get() = server.address.port

        override fun close() {
            server.stop(0)
        }
    }

    private class SlowBodyHttpServer(
        private val body: String,
    ) : AutoCloseable {
        val headersFlushed = CountDownLatch(1)
        private val releaseBody = CountDownLatch(1)

        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.requestBody.readBytes()
                val responseBytes = body.toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, responseBytes.size.toLong())
                exchange.responseBody.use { output ->
                    output.flush()
                    headersFlushed.countDown()
                    releaseBody.await(5, TimeUnit.SECONDS)
                    runCatching { output.write(responseBytes) }
                }
            }
            start()
        }

        val baseUrl: String
            get() = "http://127.0.0.1:${server.address.port}"

        override fun close() {
            releaseBody.countDown()
            server.stop(0)
        }
    }

    private class TruncatedBodyHttpServer : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.requestBody.readBytes()
                exchange.sendResponseHeaders(200, 64)
                runCatching {
                    exchange.responseBody.flush()
                    exchange.responseBody.close()
                }
                exchange.close()
            }
            start()
        }

        val baseUrl: String
            get() = "http://127.0.0.1:${server.address.port}"

        override fun close() {
            server.stop(0)
        }
    }
}
