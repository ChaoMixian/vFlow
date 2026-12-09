package com.chaomixian.vflow.api.handler

import com.chaomixian.vflow.api.auth.RateLimiter
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

internal const val MAX_REQUEST_BODY_BYTES = 8 * 1024 * 1024

internal class RequestBodyException(val status: Status, message: String) : RuntimeException(message)

/**
 * 基础Handler
 * 提供通用方法
 */
abstract class BaseHandler(
    protected val rateLimiter: RateLimiter,
    protected val gson: Gson
) {
    private val requestBodyGson = gson.newBuilder().setStrictness(Strictness.STRICT).create()

    /**
     * 按 Content-Length 读取请求体，保留连接中后续请求的数据。
     */
    private fun readBody(session: NanoHTTPD.IHTTPSession): String? {
        val headers = session.headers
        if ("transfer-encoding" in headers) {
            throw RequestBodyException(Status.BAD_REQUEST, "Unsupported Transfer-Encoding")
        }

        val length = headers["content-length"] ?: return null
        if (length.isEmpty() || length.any { it !in '0'..'9' }) {
            throw RequestBodyException(Status.BAD_REQUEST, "Invalid Content-Length")
        }
        val contentLength = length.toLongOrNull()
        if (contentLength == null || contentLength > MAX_REQUEST_BODY_BYTES) {
            throw RequestBodyException(Status.PAYLOAD_TOO_LARGE, "Request body exceeds $MAX_REQUEST_BODY_BYTES bytes")
        }
        if (contentLength == 0L) return null

        val body = ByteArray(contentLength.toInt())
        try {
            DataInputStream(session.inputStream).readFully(body)
        } catch (e: EOFException) {
            throw RequestBodyException(Status.BAD_REQUEST, "Truncated request body")
        } catch (e: IOException) {
            throw RequestBodyException(Status.BAD_REQUEST, "Failed to read request body")
        }

        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()
        } catch (e: CharacterCodingException) {
            throw RequestBodyException(Status.BAD_REQUEST, "Invalid UTF-8 request body")
        }
    }

    /**
     * 解析 JSON 请求体。只有空请求体返回 null。
     */
    protected fun <T> parseRequestBody(session: NanoHTTPD.IHTTPSession, clazz: Class<T>): T? {
        val body = readBody(session) ?: return null
        return try {
            requestBodyGson.fromJson(body, clazz)
        } catch (e: JsonParseException) {
            throw RequestBodyException(Status.BAD_REQUEST, "Invalid request body")
        } ?: throw RequestBodyException(Status.BAD_REQUEST, "Invalid request body")
    }

    /**
     * 创建JSON响应
     */
    protected fun createJsonResponse(
        code: Int,
        message: String,
        data: Any? = null,
        details: Map<String, Any?>? = null
    ): NanoHTTPD.Response {
        val responseBody = mapOf(
            "code" to code,
            "message" to message,
            "data" to data,
            "details" to details
        )
        val status = when (code) {
            0 -> NanoHTTPD.Response.Status.OK
            400 -> NanoHTTPD.Response.Status.BAD_REQUEST
            401 -> NanoHTTPD.Response.Status.UNAUTHORIZED
            404 -> NanoHTTPD.Response.Status.NOT_FOUND
            500 -> NanoHTTPD.Response.Status.INTERNAL_ERROR
            else -> NanoHTTPD.Response.Status.OK
        }
        return NanoHTTPD.newFixedLengthResponse(
            status,
            "application/json",
            gson.toJson(responseBody)
        )
    }

    /**
     * 成功响应
     */
    protected fun successResponse(data: Any? = null, message: String = "success"): NanoHTTPD.Response {
        return createJsonResponse(0, message, data)
    }

    /**
     * 错误响应
     */
    protected fun errorResponse(
        code: Int,
        message: String,
        details: Map<String, Any?>? = null
    ): NanoHTTPD.Response {
        return createJsonResponse(code, message, null, details)
    }

    /**
     * 检查Rate Limit
     */
    protected suspend fun checkRateLimit(
        token: String,
        type: RateLimiter.RequestType
    ): com.chaomixian.vflow.api.auth.RateLimitResult? {
        val result = rateLimiter.checkLimit(token, type)
        if (!result.allowed) {
            return result
        }
        return null
    }

    /**
     * 创建Rate Limit响应
     */
    protected fun rateLimitResponse(result: com.chaomixian.vflow.api.auth.RateLimitResult): NanoHTTPD.Response {
        val response = errorResponse(
            7001,
            "Rate limit exceeded",
            mapOf(
                "limit" to result.limit,
                "remaining" to result.remaining,
                "resetAt" to result.resetAt
            )
        )
        response.addHeader("X-RateLimit-Limit", result.limit.toString())
        response.addHeader("X-RateLimit-Remaining", result.remaining.toString())
        response.addHeader("X-RateLimit-Reset", result.resetAt.toString())
        return response
    }

    /**
     * 从URL中提取路径参数
     * 例如: /api/v1/workflows/{id} -> 提取id
     */
    protected fun getPathParameter(uri: String, prefix: String, index: Int = 0): String? {
        val path = uri.removePrefix(prefix).trim('/')
        val segments = path.split('/')
        return segments.getOrNull(index)
    }

    /**
     * 解析查询参数
     */
    protected fun parseQueryParams(session: NanoHTTPD.IHTTPSession): Map<String, String> {
        return session.queryParameterString?.split('&')?.associate { param ->
            val parts = param.split('=', limit = 2)
            parts[0] to (parts.getOrNull(1) ?: "")
        } ?: emptyMap()
    }
}
