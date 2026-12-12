package com.chaomixian.vflow.ui.chat

import com.chaomixian.vflow.core.logging.DebugLogger
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val CHAT_MAX_TOOL_RESULT_INPUT_CHARS = 1_600

internal fun stripInlineToolMarkup(content: String): String {
    return content
        .replace(Regex("(?is)<tool_call\\b[^>]*>.*?</tool_call>"), " ")
        .replace(Regex("(?is)</?function_calls?\\b[^>]*>"), " ")
        .replace(Regex("(?is)</?tool_calls?\\b[^>]*>"), " ")
        .replace(Regex("(?m)^[ \t]+$"), "")
        .replace(Regex("[ \t]+\n"), "\n")
        .replace(Regex("""\n\s*\n+"""), "\n")
        .trim()
}

internal object ChatToolResultInputFormatter {
    fun format(
        message: ChatMessage,
        toolResult: ChatToolResult,
    ): String {
        val raw = message.content.ifBlank { toolResult.outputText }.trim()
        if (raw.length <= CHAT_MAX_TOOL_RESULT_INPUT_CHARS) return raw

        val marker = "... truncated"
        val maxArtifactBudget = (CHAT_MAX_TOOL_RESULT_INPUT_CHARS - marker.length - 2).coerceAtLeast(0)
        val artifactSection = buildArtifactSection(toolResult.artifacts, maxArtifactBudget)
        val suffix = listOf(marker, artifactSection.takeIf { it.isNotBlank() })
            .filterNotNull()
            .joinToString(separator = "\n\n")
        val headBudget = (CHAT_MAX_TOOL_RESULT_INPUT_CHARS - suffix.length - 2).coerceAtLeast(0)
        val head = raw.take(headBudget).trimEnd()

        return listOf(head.takeIf { it.isNotBlank() }, suffix)
            .filterNotNull()
            .joinToString(separator = "\n\n")
    }

    private fun buildArtifactSection(
        artifacts: List<ChatArtifactReference>,
        budget: Int,
    ): String {
        if (artifacts.isEmpty() || budget <= 0) return ""

        val lines = mutableListOf<String>()
        var remaining = budget

        fun appendLine(line: String): Boolean {
            val lineCost = if (lines.isEmpty()) line.length else line.length + 1
            if (lineCost > remaining) return false
            lines += line
            remaining -= lineCost
            return true
        }

        if (!appendLine("Artifacts:")) return ""

        artifacts.forEach { artifact ->
            val line = "- ${artifact.key} (${artifact.typeLabel}): ${artifact.handle}"
            if (!appendLine(line)) return@forEach
        }

        return lines.joinToString(separator = "\n")
    }
}

internal class ChatCompletionClient(
    private val httpClient: OkHttpClient = sharedHttpClient,
) {
    suspend fun generateReply(
        preset: ChatPresetConfig,
        history: List<ChatMessage>,
        skillSelection: ChatAgentSkillSelection = ChatAgentSkillSelection.EMPTY,
    ): ChatCompletionResult = withContext(Dispatchers.IO) {
        DebugLogger.i(
            LOG_TAG,
            "Generating reply provider=${preset.providerEnum.storageValue} model=${preset.model} " +
                "history=${history.size} tools=${skillSelection.availableTools.joinToString { it.name }} " +
                ChatLogPrivacy.describeText(
                    label = "lastUser",
                    text = history.lastOrNull { it.role == ChatMessageRole.USER }?.content.orEmpty(),
                )
        )
        val request = ChatProviderRequest(
            preset = preset,
            history = history.filter { it.role != ChatMessageRole.ERROR },
            skillSelection = skillSelection,
        )
        val adapter = when (preset.providerEnum) {
            ChatProvider.OPENAI -> OpenAICompatibleChatAdapter(httpClient, preset.providerEnum)
            ChatProvider.DEEPSEEK -> OpenAICompatibleChatAdapter(httpClient, preset.providerEnum)
            ChatProvider.OPENROUTER -> OpenAICompatibleChatAdapter(httpClient, preset.providerEnum)
            ChatProvider.OLLAMA -> OpenAICompatibleChatAdapter(httpClient, preset.providerEnum)
            ChatProvider.ANTHROPIC -> AnthropicChatAdapter(httpClient)
        }
        val result = adapter.complete(request)
        currentCoroutineContext().ensureActive()
        DebugLogger.i(
            LOG_TAG,
            "Reply ready provider=${preset.providerEnum.storageValue} model=${preset.model} " +
                "tokens=${result.totalTokens ?: -1} reasoningChars=${result.reasoningContent?.length ?: 0} " +
                "toolCalls=${ChatLogPrivacy.describeToolCalls(result.toolCalls)} " +
                ChatLogPrivacy.describeText(label = "content", text = result.content)
        )
        result
    }

    private companion object {
        private const val LOG_TAG = "ChatCompletion"
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }
        private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        private val sharedHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .build()
        }
    }

    private data class ChatProviderRequest(
        val preset: ChatPresetConfig,
        val history: List<ChatMessage>,
        val skillSelection: ChatAgentSkillSelection,
    )

    private interface ChatProviderAdapter {
        suspend fun complete(request: ChatProviderRequest): ChatCompletionResult
    }

    private inner class OpenAICompatibleChatAdapter(
        private val httpClient: OkHttpClient,
        private val provider: ChatProvider,
    ) : ChatProviderAdapter {

        override suspend fun complete(request: ChatProviderRequest): ChatCompletionResult {
            val mode = if (request.preset.providerEnum == ChatProvider.OPENAI && request.preset.useResponsesApi) {
                ChatEndpointMode.RESPONSES
            } else {
                ChatEndpointMode.CHAT_COMPLETIONS
            }
            val url = ChatEndpointResolver.resolve(
                provider = provider,
                rawBaseUrl = request.preset.baseUrl,
                mode = mode,
            )
            val payload = when (mode) {
                ChatEndpointMode.CHAT_COMPLETIONS -> buildChatCompletionPayload(request)
                ChatEndpointMode.RESPONSES -> buildResponsesPayload(request)
                ChatEndpointMode.ANTHROPIC_MESSAGES -> error("Unsupported OpenAI adapter mode")
            }
            val root = executeJsonRequest(
                url = url,
                payload = payload,
                headers = buildHeaders(request.preset),
            )
            return when (mode) {
                ChatEndpointMode.CHAT_COMPLETIONS -> parseChatCompletion(root)
                ChatEndpointMode.RESPONSES -> parseResponsesCompletion(root)
                ChatEndpointMode.ANTHROPIC_MESSAGES -> error("Unsupported OpenAI adapter mode")
            }
        }

        private fun buildHeaders(preset: ChatPresetConfig): Map<String, String> {
            val headers = linkedMapOf(
                "Content-Type" to "application/json",
                "Accept" to "application/json",
            )
            if (preset.apiKey.isNotBlank() && provider != ChatProvider.OLLAMA) {
                headers["Authorization"] = "Bearer ${preset.apiKey}"
            }
            if (provider == ChatProvider.OPENROUTER) {
                headers["X-Title"] = "vFlow"
            }
            return headers
        }

        private fun buildChatCompletionPayload(request: ChatProviderRequest): JsonObject {
            return buildJsonObject {
                put("model", request.preset.model)
                put("temperature", request.preset.temperature)
                put("stream", false)
                if (request.skillSelection.availableTools.isNotEmpty()) {
                    put("parallel_tool_calls", false)
                    put(
                        "tools",
                        buildJsonArray {
                            buildOpenAiChatToolDefinitions(request.skillSelection.availableTools).forEach(::add)
                        }
                    )
                }
                put(
                    "messages",
                    buildJsonArray {
                        buildChatCompletionHistoryMessages(request).forEach(::add)
                    }
                )
            }
        }

        private fun buildResponsesPayload(request: ChatProviderRequest): JsonObject {
            return buildJsonObject {
                put("model", request.preset.model)
                put("temperature", request.preset.temperature)
                put("store", false)
                if (request.skillSelection.availableTools.isNotEmpty()) {
                    put("parallel_tool_calls", false)
                    put(
                        "tools",
                        buildJsonArray {
                            buildOpenAiResponsesToolDefinitions(request.skillSelection.availableTools).forEach(::add)
                        }
                    )
                }
                put(
                    "input",
                    buildJsonArray {
                        buildResponsesInputItems(request).forEach(::add)
                    }
                )
            }
        }

        private fun buildChatCompletionHistoryMessages(request: ChatProviderRequest): List<JsonObject> {
            val items = mutableListOf<JsonObject>()
            val systemPrompt = buildSystemPrompt(request)
            if (systemPrompt.isNotBlank()) {
                items += buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                }
            }
            request.history.forEach { message ->
                when (message.role) {
                    ChatMessageRole.USER -> {
                        val content = message.content.trim()
                        if (content.isBlank()) return@forEach
                        items += buildJsonObject {
                            put("role", "user")
                            put("content", content)
                        }
                    }

                    ChatMessageRole.ASSISTANT -> {
                        val assistantObject = buildJsonObject {
                            put("role", "assistant")
                            if (message.content.isNotBlank()) {
                                put("content", message.content)
                            } else {
                                put("content", JsonNull)
                            }
                            if (message.toolCalls.isNotEmpty()) {
                                put(
                                    "tool_calls",
                                    buildJsonArray {
                                        message.toolCalls.forEach { toolCall ->
                                            add(
                                                buildJsonObject {
                                                    put("id", toolCall.id ?: "call_${message.id}")
                                                    put("type", "function")
                                                    put(
                                                        "function",
                                                        buildJsonObject {
                                                            put("name", toolCall.name)
                                                            put("arguments", toolCall.argumentsJson)
                                                        }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                )
                            }
                        }
                        if (message.content.isNotBlank() || message.toolCalls.isNotEmpty()) {
                            items += assistantObject
                        }
                    }

                    ChatMessageRole.TOOL -> {
                        val toolResult = message.toolResult ?: return@forEach
                        val callId = toolResult.callId ?: return@forEach
                        items += buildJsonObject {
                            put("role", "tool")
                            put("tool_call_id", callId)
                            put("content", ChatToolResultInputFormatter.format(message, toolResult))
                        }
                    }

                    ChatMessageRole.ERROR -> Unit
                }
            }
            return items
        }

        private fun buildResponsesInputItems(request: ChatProviderRequest): List<JsonObject> {
            val items = mutableListOf<JsonObject>()
            val systemPrompt = buildSystemPrompt(request)
            if (systemPrompt.isNotBlank()) {
                items += buildMessageInput(role = "system", text = systemPrompt)
            }
            request.history.forEach { message ->
                when (message.role) {
                    ChatMessageRole.USER -> {
                        val content = message.content.trim()
                        if (content.isBlank()) return@forEach
                        items += buildMessageInput(role = "user", text = content)
                    }

                    ChatMessageRole.ASSISTANT -> {
                        val content = message.content.trim()
                        if (content.isNotBlank()) {
                            items += buildMessageInput(role = "assistant", text = content)
                        }
                        message.toolCalls.forEach { toolCall ->
                            items += buildJsonObject {
                                put("type", "function_call")
                                put("call_id", toolCall.id ?: "call_${message.id}")
                                put("name", toolCall.name)
                                put("arguments", toolCall.argumentsJson)
                            }
                        }
                    }

                    ChatMessageRole.TOOL -> {
                        val toolResult = message.toolResult ?: return@forEach
                        val callId = toolResult.callId ?: return@forEach
                        items += buildJsonObject {
                            put("type", "function_call_output")
                            put("call_id", callId)
                            put("output", ChatToolResultInputFormatter.format(message, toolResult))
                        }
                    }

                    ChatMessageRole.ERROR -> Unit
                }
            }
            return items
        }

        private fun parseChatCompletion(root: JsonObject): ChatCompletionResult {
            val payload = unwrapPayload(root, expectedKey = "choices")
            if (containsServiceError(payload)) {
                throw ChatRequestException(
                    ChatRequestFailure.providerError(
                        status = null,
                        body = payload.toString(),
                        requestId = null,
                        code = extractServiceErrorCode(payload),
                    )
                )
            }
            val choice = payload["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: throw ChatRequestException(
                    ChatRequestFailure(
                        kind = ChatRequestFailureKind.INVALID_REQUEST,
                        code = "missing_choices",
                    )
                )
            val message = choice["message"]?.jsonObject
                ?: throw ChatRequestException(
                    ChatRequestFailure(
                        kind = ChatRequestFailureKind.INVALID_REQUEST,
                        code = "missing_message",
                    )
                )
            val normalized = normalizeAssistantReply(
                content = extractTextContent(message["content"]),
                reasoningContent = firstNonBlank(
                    extractTextContent(message["reasoning_content"]),
                    extractReasoningValue(message["reasoning"]),
                    extractReasoningFromContentArray(message["content"]),
                ),
            )
            return ChatCompletionResult(
                content = normalized.content,
                reasoningContent = normalized.reasoningContent,
                totalTokens = extractTotalTokens(payload["usage"]),
                toolCalls = parseOpenAiToolCalls(message["tool_calls"]),
            )
        }

        private fun parseResponsesCompletion(root: JsonObject): ChatCompletionResult {
            val payload = unwrapPayload(root, expectedKey = "output")
            if (containsServiceError(payload)) {
                throw ChatRequestException(
                    ChatRequestFailure.providerError(
                        status = null,
                        body = payload.toString(),
                        requestId = null,
                        code = extractServiceErrorCode(payload),
                    )
                )
            }
            val textChunks = mutableListOf<String>()
            val reasoningChunks = mutableListOf<String>()
            val toolCalls = mutableListOf<ChatToolCall>()

            payload["output_text"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?.let(textChunks::add)

            payload["output"]?.jsonArray?.forEach { item ->
                val obj = item.jsonObject
                when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                    "message" -> {
                        obj["content"]?.jsonArray?.forEach { part ->
                            val partObject = part.jsonObject
                            when (partObject["type"]?.jsonPrimitive?.contentOrNull) {
                                "output_text", "text" -> partObject["text"]?.jsonPrimitive?.contentOrNull
                                    ?.takeIf { it.isNotBlank() }
                                    ?.let(textChunks::add)
                                "reasoning_text" -> partObject["text"]?.jsonPrimitive?.contentOrNull
                                    ?.takeIf { it.isNotBlank() }
                                    ?.let(reasoningChunks::add)
                            }
                        }
                    }

                    "reasoning" -> {
                        obj["summary"]?.jsonArray?.forEach { summary ->
                            summary.jsonObject["text"]?.jsonPrimitive?.contentOrNull
                                ?.takeIf { it.isNotBlank() }
                                ?.let(reasoningChunks::add)
                        }
                        obj["content"]?.jsonArray?.forEach { part ->
                            part.jsonObject["text"]?.jsonPrimitive?.contentOrNull
                                ?.takeIf { it.isNotBlank() }
                                ?.let(reasoningChunks::add)
                        }
                    }

                    "function_call" -> {
                        val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (name.isNotBlank()) {
                            toolCalls += ChatToolCall(
                                id = obj["call_id"]?.jsonPrimitive?.contentOrNull
                                    ?: obj["id"]?.jsonPrimitive?.contentOrNull,
                                name = name,
                                argumentsJson = obj["arguments"]?.jsonPrimitive?.contentOrNull ?: "{}",
                            )
                        }
                    }
                }
            }

            val normalized = normalizeAssistantReply(
                content = textChunks.joinToString(separator = "").trim(),
                reasoningContent = reasoningChunks.joinToString(separator = "\n\n").trim().ifBlank { null },
            )
            return ChatCompletionResult(
                content = normalized.content,
                reasoningContent = normalized.reasoningContent,
                totalTokens = extractResponsesTotalTokens(payload["usage"]),
                toolCalls = toolCalls,
            )
        }

        private fun parseOpenAiToolCalls(element: JsonElement?): List<ChatToolCall> {
            val toolCalls = element as? JsonArray ?: return emptyList()
            return toolCalls.mapNotNull { item ->
                val obj = item.jsonObject
                val function = obj["function"]?.jsonObject ?: return@mapNotNull null
                val name = function["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (name.isBlank()) return@mapNotNull null
                ChatToolCall(
                    id = obj["id"]?.jsonPrimitive?.contentOrNull,
                    name = name,
                    argumentsJson = function["arguments"]?.jsonPrimitive?.contentOrNull ?: "{}",
                )
            }
        }
    }

    private inner class AnthropicChatAdapter(
        private val httpClient: OkHttpClient,
    ) : ChatProviderAdapter {

        override suspend fun complete(request: ChatProviderRequest): ChatCompletionResult {
            val url = ChatEndpointResolver.resolve(
                provider = ChatProvider.ANTHROPIC,
                rawBaseUrl = request.preset.baseUrl,
                mode = ChatEndpointMode.ANTHROPIC_MESSAGES,
            )
            val payload = buildJsonObject {
                put("model", request.preset.model)
                put("max_tokens", 4096)
                put("temperature", request.preset.temperature)
                put("system", buildSystemPrompt(request))
                if (request.skillSelection.availableTools.isNotEmpty()) {
                    put(
                        "tools",
                        buildJsonArray {
                            buildAnthropicToolDefinitions(request.skillSelection.availableTools).forEach(::add)
                        }
                    )
                }
                put(
                    "messages",
                    buildJsonArray {
                        buildAnthropicHistoryMessages(request).forEach(::add)
                    }
                )
            }
            val root = executeJsonRequest(
                url = url,
                payload = payload,
                headers = mapOf(
                    "Content-Type" to "application/json",
                    "Accept" to "application/json",
                    "x-api-key" to request.preset.apiKey,
                    "anthropic-version" to "2023-06-01",
                ),
            )
            if (containsServiceError(root)) {
                throw ChatRequestException(
                    ChatRequestFailure.providerError(
                        status = null,
                        body = root.toString(),
                        requestId = null,
                        code = extractServiceErrorCode(root),
                    )
                )
            }

            val textChunks = mutableListOf<String>()
            val reasoningChunks = mutableListOf<String>()
            val toolCalls = mutableListOf<ChatToolCall>()
            root["content"]?.jsonArray?.forEach { item ->
                val obj = item.jsonObject
                when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                    "text" -> obj["text"]?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.isNotBlank() }
                        ?.let(textChunks::add)
                    "thinking" -> obj["thinking"]?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.isNotBlank() }
                        ?.let(reasoningChunks::add)
                    "tool_use" -> {
                        val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (name.isNotBlank()) {
                            toolCalls += ChatToolCall(
                                id = obj["id"]?.jsonPrimitive?.contentOrNull,
                                name = name,
                                argumentsJson = obj["input"]?.toString() ?: "{}",
                            )
                        }
                    }
                }
            }

            val normalized = normalizeAssistantReply(
                content = textChunks.joinToString(separator = "").trim(),
                reasoningContent = reasoningChunks.joinToString(separator = "\n\n").trim().ifBlank { null },
            )
            return ChatCompletionResult(
                content = normalized.content,
                reasoningContent = normalized.reasoningContent,
                totalTokens = extractAnthropicTotalTokens(root["usage"]),
                toolCalls = toolCalls,
            )
        }
    }

    private suspend fun executeJsonRequest(
        url: String,
        payload: JsonObject,
        headers: Map<String, String>,
    ): JsonObject {
        val requestId = "req_${UUID.randomUUID().toString().take(8)}"
        val loggedUrl = ChatLogPrivacy.safeUrl(url)
        DebugLogger.d(
            LOG_TAG,
            "HTTP request url=$loggedUrl requestId=$requestId payloadChars=${payload.toString().length} " +
                "headers=${headers.keys.joinToString()}"
        )
        val requestBuilder = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
        headers.forEach { (name, value) ->
            if (value.isNotBlank()) {
                requestBuilder.header(name, value)
            }
        }
        try {
            executeCall(requestBuilder.build()).let { response ->
                val rawBody = response.body.trim()
                val parsedBody = parseJsonObject(rawBody)
                val serverRequestId = firstHeader(
                    response.headers,
                    "x-request-id",
                    "request-id",
                    "x-amzn-requestid",
                    "x-correlation-id",
                )
                val correlationId = ChatLogPrivacy.safeErrorCode(serverRequestId) ?: requestId
                val errorCode = parsedBody?.let(::extractServiceErrorCode)
                val responseDescription = "HTTP response url=$loggedUrl code=${response.code} " +
                    "requestId=$correlationId bodyChars=${rawBody.length} " +
                    "bodyLines=${if (rawBody.isEmpty()) 0 else rawBody.lines().size} code=${errorCode ?: "none"}"
                if (!response.isSuccessful) {
                    val failure = ChatRequestFailure.fromHttp(
                        status = response.code,
                        body = rawBody,
                        requestId = correlationId,
                        code = errorCode,
                    )
                    DebugLogger.d(
                        LOG_TAG,
                        "$responseDescription category=${failure.kind.name.lowercase()}"
                    )
                    throw ChatRequestException(failure)
                }
                DebugLogger.d(
                    LOG_TAG,
                    "$responseDescription category=http_success"
                )
                if (rawBody.isBlank()) {
                    throw ChatRequestException(
                        ChatRequestFailure.emptyResponse(
                            status = response.code,
                            requestId = correlationId,
                        )
                    )
                }
                val root = parsedBody ?: throw ChatRequestException(
                    ChatRequestFailure.invalidJson(
                        status = response.code,
                        body = rawBody,
                        requestId = correlationId,
                    )
                )
                if (containsServiceError(root)) {
                    throw ChatRequestException(
                        ChatRequestFailure.providerError(
                            status = response.code,
                            body = rawBody,
                            requestId = correlationId,
                            code = extractServiceErrorCode(root),
                        )
                    )
                }
                return root
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (exception: ChatRequestException) {
            throw exception
        } catch (exception: IOException) {
            currentCoroutineContext().ensureActive()
            DebugLogger.d(
                LOG_TAG,
                "HTTP request failed url=$loggedUrl requestId=$requestId category=network " +
                    "exception=${exception.javaClass.simpleName}"
            )
            throw ChatRequestException(ChatRequestFailure.network(requestId))
        }
    }

    private data class ChatHttpResponse(
        val code: Int,
        val headers: Headers,
        val body: String,
    ) {
        val isSuccessful: Boolean
            get() = code in 200..299
    }

    private suspend fun executeCall(request: Request): ChatHttpResponse {
        return suspendCancellableCoroutine { continuation ->
            val call = httpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!continuation.isActive) {
                        response.close()
                        return
                    }
                    val result = try {
                        response.use {
                            ChatHttpResponse(
                                code = it.code,
                                headers = it.headers,
                                body = it.body?.string().orEmpty(),
                            )
                        }
                    } catch (throwable: Throwable) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(throwable)
                        }
                        return
                    }
                    if (continuation.isActive) {
                        continuation.resume(result)
                    }
                }
            })
        }
    }

    private fun parseJsonObject(rawBody: String): JsonObject? {
        if (rawBody.isBlank()) return null
        val element = runCatching { json.parseToJsonElement(rawBody) }.getOrNull() ?: return null
        return element as? JsonObject
    }

    private fun unwrapPayload(root: JsonObject, expectedKey: String): JsonObject {
        if (root.containsKey(expectedKey)) return root
        val nested = root["data"] as? JsonObject
        if (nested != null && nested.containsKey(expectedKey)) {
            return nested
        }
        return root
    }

    private fun containsServiceError(root: JsonObject): Boolean {
        val error = root["error"]
        if (error != null && error !is JsonNull) return true
        return root["type"]?.jsonPrimitive?.contentOrNull.equals("error", ignoreCase = true)
    }

    private fun extractServiceErrorCode(root: JsonObject): String? {
        val error = root["error"]
        val nestedCode = when (error) {
            is JsonObject -> listOf("code", "type", "status").firstNotNullOfOrNull { key ->
                ChatLogPrivacy.safeErrorCode(error[key]?.jsonPrimitive?.contentOrNull)
            }
            is JsonPrimitive -> ChatLogPrivacy.safeErrorCode(error.contentOrNull)
            else -> null
        }
        if (nestedCode != null) return nestedCode
        return listOf("code", "error_code").firstNotNullOfOrNull { key ->
            ChatLogPrivacy.safeErrorCode(root[key]?.jsonPrimitive?.contentOrNull)
        } ?: ChatLogPrivacy.safeErrorCode(root["type"]?.jsonPrimitive?.contentOrNull)
            ?.takeUnless { it == "error" }
    }

    private fun firstHeader(
        headers: Headers,
        vararg names: String,
    ): String? {
        return names.firstNotNullOfOrNull { name ->
            headers[name]?.takeIf { it.isNotBlank() }
        }
    }

    private fun extractTextContent(element: JsonElement?): String {
        return when (element) {
            null, JsonNull -> ""
            is JsonPrimitive -> element.contentOrNull.orEmpty()
            is JsonArray -> element.joinToString(separator = "") { part ->
                val obj = part as? JsonObject ?: return@joinToString ""
                obj["text"]?.jsonPrimitive?.contentOrNull
                    ?: obj["content"]?.jsonPrimitive?.contentOrNull
                    ?: ""
            }
            is JsonObject -> {
                element["text"]?.jsonPrimitive?.contentOrNull
                    ?: element["content"]?.jsonPrimitive?.contentOrNull
                    ?: ""
            }
            else -> ""
        }
    }

    private fun extractReasoningFromContentArray(element: JsonElement?): String? {
        val array = element as? JsonArray ?: return null
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            if (obj["type"]?.jsonPrimitive?.contentOrNull == "reasoning_text") {
                obj["text"]?.jsonPrimitive?.contentOrNull
            } else {
                null
            }
        }.joinToString(separator = "\n\n").trim().ifBlank { null }
    }

    private fun extractReasoningValue(element: JsonElement?): String? {
        return when (element) {
            null, JsonNull -> null
            is JsonPrimitive -> element.contentOrNull?.trim()?.ifBlank { null }
            is JsonArray -> element.joinToString(separator = "\n\n") { extractTextContent(it) }
                .trim()
                .ifBlank { null }
            is JsonObject -> {
                val summary = (element["summary"] as? JsonArray)
                    ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
                    ?.joinToString(separator = "\n\n")
                    ?.trim()
                    .orEmpty()
                val content = extractTextContent(element["content"])
                firstNonBlank(summary, content)
            }
            else -> null
        }
    }

    private fun extractTotalTokens(element: JsonElement?): Int? {
        val usage = element as? JsonObject ?: return null
        return usage["total_tokens"]?.jsonPrimitive?.intOrNull
            ?: listOf(
                usage["prompt_tokens"]?.jsonPrimitive?.intOrNull,
                usage["completion_tokens"]?.jsonPrimitive?.intOrNull,
            ).filterNotNull().takeIf { it.isNotEmpty() }?.sum()
    }

    private fun extractResponsesTotalTokens(element: JsonElement?): Int? {
        val usage = element as? JsonObject ?: return null
        return usage["total_tokens"]?.jsonPrimitive?.intOrNull
            ?: listOf(
                usage["input_tokens"]?.jsonPrimitive?.intOrNull,
                usage["output_tokens"]?.jsonPrimitive?.intOrNull,
                usage["prompt_tokens"]?.jsonPrimitive?.intOrNull,
                usage["completion_tokens"]?.jsonPrimitive?.intOrNull,
            ).filterNotNull().takeIf { it.isNotEmpty() }?.sum()
    }

    private fun extractAnthropicTotalTokens(element: JsonElement?): Int? {
        val usage = element as? JsonObject ?: return null
        return listOf(
            usage["input_tokens"]?.jsonPrimitive?.intOrNull,
            usage["output_tokens"]?.jsonPrimitive?.intOrNull,
        ).filterNotNull().takeIf { it.isNotEmpty() }?.sum()
    }

    private fun firstNonBlank(vararg values: String?): String? {
        return values.firstOrNull { !it.isNullOrBlank() }?.trim()
    }

    private fun buildSystemPrompt(request: ChatProviderRequest): String {
        return ChatAgentSkillRouter.buildSystemPrompt(
            basePrompt = request.preset.systemPrompt,
            skillSelection = request.skillSelection,
        )
    }

    private fun buildMessageInput(role: String, text: String): JsonObject {
        return buildJsonObject {
            put("type", "message")
            put("role", role)
            put(
                "content",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("type", "input_text")
                            put("text", text)
                        }
                    )
                }
            )
        }
    }

    private fun buildOpenAiChatToolDefinitions(
        tools: List<ChatAgentToolDefinition>,
    ): List<JsonObject> {
        return tools.map { tool ->
            buildJsonObject {
                put("type", "function")
                put(
                    "function",
                    buildJsonObject {
                        put("name", tool.name)
                        put("description", tool.description)
                        put("parameters", tool.inputSchema)
                    }
                )
            }
        }
    }

    private fun buildOpenAiResponsesToolDefinitions(
        tools: List<ChatAgentToolDefinition>,
    ): List<JsonObject> {
        return tools.map { tool ->
            buildJsonObject {
                put("type", "function")
                put("name", tool.name)
                put("description", tool.description)
                put("parameters", tool.inputSchema)
            }
        }
    }

    private fun buildAnthropicToolDefinitions(
        tools: List<ChatAgentToolDefinition>,
    ): List<JsonObject> {
        return tools.map { tool ->
            buildJsonObject {
                put("name", tool.name)
                put("description", tool.description)
                put("input_schema", tool.inputSchema)
                put("strict", true)
            }
        }
    }

    private fun buildAnthropicHistoryMessages(request: ChatProviderRequest): List<JsonObject> {
        val items = mutableListOf<JsonObject>()
        request.history.forEach { message ->
            when (message.role) {
                ChatMessageRole.USER -> {
                    val content = message.content.trim()
                    if (content.isBlank()) return@forEach
                    items += buildJsonObject {
                        put("role", "user")
                        put("content", content)
                    }
                }

                ChatMessageRole.ASSISTANT -> {
                    val contentBlocks = buildJsonArray {
                        message.content.trim().takeIf { it.isNotBlank() }?.let { content ->
                            add(
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", content)
                                }
                            )
                        }
                        message.toolCalls.forEach { toolCall ->
                            add(
                                buildJsonObject {
                                    put("type", "tool_use")
                                    put("id", toolCall.id ?: "call_${message.id}")
                                    put("name", toolCall.name)
                                    put(
                                        "input",
                                        runCatching { json.parseToJsonElement(toolCall.argumentsJson) }
                                            .getOrNull() ?: buildJsonObject { }
                                    )
                                }
                            )
                        }
                    }
                    if (contentBlocks.isNotEmpty()) {
                        items += buildJsonObject {
                            put("role", "assistant")
                            put("content", contentBlocks)
                        }
                    }
                }

                ChatMessageRole.TOOL -> {
                    val toolResult = message.toolResult ?: return@forEach
                    val callId = toolResult.callId ?: return@forEach
                    items += buildJsonObject {
                        put("role", "user")
                        put(
                            "content",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("type", "tool_result")
                                        put("tool_use_id", callId)
                                        put("content", ChatToolResultInputFormatter.format(message, toolResult))
                                        put("is_error", toolResult.status != ChatToolResultStatus.SUCCESS)
                                    }
                                )
                            }
                        )
                    }
                }

                ChatMessageRole.ERROR -> Unit
            }
        }
        return items
    }

    private fun normalizeAssistantReply(
        content: String,
        reasoningContent: String?,
    ): ChatCompletionResult {
        val thinkRegex = Regex("(?is)<(?:think|thinking)>(.*?)</(?:think|thinking)>")
        val matches = thinkRegex.findAll(content).toList()
        val inlineReasoning = matches.joinToString(separator = "\n\n") { it.groupValues[1].trim() }
            .trim()
            .ifBlank { null }
        val visibleContent = if (matches.isEmpty()) {
            stripInlineToolMarkup(content)
        } else {
            stripInlineToolMarkup(thinkRegex.replace(content, ""))
        }
        val mergedReasoning = firstNonBlank(reasoningContent, inlineReasoning)
        val normalizedContent = when {
            visibleContent.isNotBlank() -> visibleContent
            mergedReasoning != null -> ""
            else -> content.trim()
        }
        return ChatCompletionResult(
            content = normalizedContent,
            reasoningContent = mergedReasoning,
            totalTokens = null,
        )
    }

}
