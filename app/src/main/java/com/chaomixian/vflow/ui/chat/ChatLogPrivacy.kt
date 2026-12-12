package com.chaomixian.vflow.ui.chat

import java.io.FileNotFoundException
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException

internal enum class ChatRequestFailureKind {
    AUTHENTICATION,
    RATE_LIMITED,
    SERVICE_UNAVAILABLE,
    INVALID_REQUEST,
    INVALID_JSON,
    EMPTY_RESPONSE,
    NETWORK,
    UNKNOWN,
}

internal data class ChatRequestFailure(
    val kind: ChatRequestFailureKind,
    val status: Int? = null,
    val code: String? = null,
    val requestId: String? = null,
    val bodyChars: Int? = null,
    val bodyHash: String? = null,
) {
    val diagnostics: String
        get() = buildList {
            status?.let { add("status=$it") }
            code?.let { add("code=$it") }
            requestId?.let { add("requestId=$it") }
            bodyChars?.let { add("bodyChars=$it") }
            bodyHash?.let { add("bodyHash=$it") }
        }.joinToString(separator = " ")

    fun userMessage(): String {
        val base = when (kind) {
            ChatRequestFailureKind.AUTHENTICATION ->
                "认证失败：请检查 API Key 是否正确，并确认当前账号有权访问该模型。"
            ChatRequestFailureKind.RATE_LIMITED ->
                "请求过于频繁或账户额度不足，请稍后重试。"
            ChatRequestFailureKind.SERVICE_UNAVAILABLE ->
                "模型服务暂时不可用，请稍后重试。"
            ChatRequestFailureKind.INVALID_REQUEST ->
                if (status != null) {
                    "模型服务拒绝了请求（HTTP $status），请检查模型名称、参数或服务地址。"
                } else {
                    "模型服务拒绝了请求，请检查模型名称、参数或服务地址。"
                }
            ChatRequestFailureKind.INVALID_JSON ->
                "模型服务返回了无法解析的 JSON 响应。"
            ChatRequestFailureKind.EMPTY_RESPONSE ->
                "模型服务返回了空响应。"
            ChatRequestFailureKind.NETWORK ->
                "无法连接模型服务，请检查网络连接和服务地址。"
            ChatRequestFailureKind.UNKNOWN ->
                "模型请求失败，请检查当前模型配置后重试。"
        }
        return if (diagnostics.isBlank()) base else "$base [$diagnostics]"
    }

    companion object {
        fun fromHttp(
            status: Int,
            body: String,
            requestId: String?,
            code: String?,
        ): ChatRequestFailure {
            val kind = when {
                status == 401 || status == 403 -> ChatRequestFailureKind.AUTHENTICATION
                status == 429 -> ChatRequestFailureKind.RATE_LIMITED
                status == 408 || status in 500..599 -> ChatRequestFailureKind.SERVICE_UNAVAILABLE
                else -> ChatRequestFailureKind.INVALID_REQUEST
            }
            return ChatRequestFailure(
                kind = kind,
                status = status,
                code = ChatLogPrivacy.safeErrorCode(code),
                requestId = ChatLogPrivacy.safeErrorCode(requestId),
                bodyChars = body.length,
                bodyHash = ChatLogPrivacy.bodyFingerprint(body),
            )
        }

        fun providerError(
            status: Int?,
            body: String,
            requestId: String?,
            code: String?,
        ): ChatRequestFailure {
            val safeCode = ChatLogPrivacy.safeErrorCode(code)
            val kind = when {
                safeCode == null -> ChatRequestFailureKind.INVALID_REQUEST
                safeCode.contains("auth") ||
                    safeCode.contains("unauthor") ||
                    safeCode.contains("api_key") ||
                    safeCode.contains("api-key") ||
                    safeCode.contains("invalid_key") -> ChatRequestFailureKind.AUTHENTICATION
                safeCode.contains("rate") ||
                    safeCode.contains("quota") ||
                    safeCode.contains("too_many") -> ChatRequestFailureKind.RATE_LIMITED
                safeCode.contains("overload") ||
                    safeCode.contains("unavailable") ||
                    safeCode.contains("server_error") ||
                    safeCode.contains("internal") -> ChatRequestFailureKind.SERVICE_UNAVAILABLE
                else -> ChatRequestFailureKind.INVALID_REQUEST
            }
            return ChatRequestFailure(
                kind = kind,
                status = status,
                code = safeCode,
                requestId = ChatLogPrivacy.safeErrorCode(requestId),
                bodyChars = body.length,
                bodyHash = ChatLogPrivacy.bodyFingerprint(body),
            )
        }

        fun invalidJson(
            status: Int?,
            body: String,
            requestId: String?,
        ): ChatRequestFailure = ChatRequestFailure(
            kind = ChatRequestFailureKind.INVALID_JSON,
            status = status,
            requestId = ChatLogPrivacy.safeErrorCode(requestId),
            bodyChars = body.length,
            bodyHash = ChatLogPrivacy.bodyFingerprint(body),
        )

        fun emptyResponse(
            status: Int?,
            requestId: String?,
        ): ChatRequestFailure = ChatRequestFailure(
            kind = ChatRequestFailureKind.EMPTY_RESPONSE,
            status = status,
            requestId = ChatLogPrivacy.safeErrorCode(requestId),
        )

        fun network(requestId: String?): ChatRequestFailure = ChatRequestFailure(
            kind = ChatRequestFailureKind.NETWORK,
            requestId = ChatLogPrivacy.safeErrorCode(requestId),
        )
    }
}

internal class ChatRequestException(
    val failure: ChatRequestFailure,
    cause: Throwable? = null,
) : Exception(failure.userMessage(), cause)

internal object ChatLogPrivacy {
    private val safeTokenPattern = Regex("""[A-Za-z0-9][A-Za-z0-9._:-]{0,63}""")

    fun safeUrl(raw: String): String {
        val parsed = runCatching { URI(raw.trim()) }.getOrNull() ?: return "<invalid-url>"
        val scheme = parsed.scheme?.lowercase()
        val host = parsed.host
        if ((scheme != "http" && scheme != "https") || host.isNullOrBlank()) {
            return "<invalid-url>"
        }
        return buildString {
            append(scheme)
            append("://")
            append(host)
            if (parsed.port >= 0) {
                append(":")
                append(parsed.port)
            }
            append(parsed.rawPath.orEmpty())
        }
    }

    fun describeText(label: String, text: String): String {
        return "${label}Chars=${text.length} ${label}Lines=${lineCount(text)} ${label}Empty=${text.isBlank()}"
    }

    fun describeToolCalls(toolCalls: List<ChatToolCall>): String {
        if (toolCalls.isEmpty()) return "none"
        return toolCalls.joinToString(separator = "; ") { toolCall ->
            "name=${toolCall.name} id=${toolCall.id ?: "none"} argsChars=${toolCall.argumentsJson.length}"
        }
    }

    fun describeToolResults(results: List<ChatToolResult>): String {
        if (results.isEmpty()) return "none"
        return results.joinToString(separator = "; ") { result ->
            "name=${result.name} id=${result.callId ?: "none"} status=${result.status} " +
                "summaryChars=${result.summary.length} ${describeText("output", result.outputText)}"
        }
    }

    fun bodyFingerprint(body: String): String? {
        if (body.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256").digest(body.toByteArray(Charsets.UTF_8))
        return digest.take(6).joinToString(separator = "") { byte -> "%02x".format(byte) }
    }

    fun safeErrorCode(value: String?): String? {
        val trimmed = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!safeTokenPattern.matches(trimmed)) return null
        return trimmed.lowercase()
    }

    fun userFacingFailure(throwable: Throwable): String {
        return when (throwable) {
            is ChatRequestException -> throwable.failure.userMessage()
            is CancellationException -> "请求已取消。"
            is SerializationException -> "请求参数或模型响应格式无效。"
            is IOException -> "网络连接失败，请检查网络连接和服务地址。"
            is SecurityException -> "权限不足或访问被拒绝。"
            else -> "请求失败，请检查当前模型配置后重试。"
        }
    }

    fun toolFailureReason(throwable: Throwable): String {
        return when (throwable) {
            is CancellationException -> "操作已取消。"
            is SerializationException, is IllegalArgumentException -> "参数格式无效。"
            is FileNotFoundException -> "文件不存在。"
            is IOException -> "I/O 操作失败。"
            is SecurityException -> "权限不足或访问被拒绝。"
            else -> "执行异常（${throwable.javaClass.simpleName}）。"
        }
    }

    fun failureKind(throwable: Throwable): String {
        return when (throwable) {
            is ChatRequestException -> throwable.failure.kind.name.lowercase()
            is CancellationException -> "cancelled"
            is SerializationException -> "serialization"
            is IOException -> "network"
            is SecurityException -> "permission"
            else -> "internal"
        }
    }

    private fun lineCount(text: String): Int {
        if (text.isEmpty()) return 0
        var count = 1
        text.forEach { char ->
            if (char == '\n') count++
        }
        return count
    }
}
