// 文件: main/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewUrlPolicy.kt
// 描述: WebView 模块的 URL scheme/origin 策略、日志脱敏与跨域请求头过滤。
//      纯 JVM 逻辑，便于单元测试。
//
// File: main/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewUrlPolicy.kt
// Description: URL scheme/origin policy, log redaction and cross-origin
//      header filtering for the WebView module. Pure JVM logic so it stays
//      unit-testable.

package com.chaomixian.vflow.core.workflow.module.network.webview

import java.net.URI
import java.util.Locale

/**
 * WebView 模块唯一的 URL 与请求头安全策略。
 *
 * The single URL and request-header security policy of the WebView module.
 */
object WebViewUrlPolicy {

    private val ALLOWED_SCHEMES = setOf("http", "https")

    /** 仅当 scheme 为 http/https 且存在 host 时才允许导航。
     *  Navigation is allowed only for http/https URLs with a host. */
    fun isAllowedNavigation(url: String?): Boolean = originOf(url) != null

    /** 跨 origin 时唯一允许透传的用户请求头（大小写不敏感）。
     *  The only user headers forwarded across origins (case-insensitive). */
    private val CROSS_ORIGIN_SAFE_HEADERS = setOf(
        "accept",
        "accept-encoding",
        "accept-language",
        "cache-control",
        "content-language",
        "content-type",
        "if-match",
        "if-modified-since",
        "if-none-match",
        "if-unmodified-since",
        "pragma",
        "range",
        "user-agent"
    )

    /** 任何 origin 都不允许用户覆盖的传输层头。
     *  Transport-level headers users may never override. */
    private val HOP_BY_HOP_HEADERS = setOf(
        "connection",
        "content-length",
        "host",
        "keep-alive",
        "proxy-connection",
        "te",
        "trailer",
        "transfer-encoding",
        "upgrade"
    )

    data class Origin(val scheme: String, val host: String, val port: Int)

    /**
     * 解析 origin（scheme + host + 有效端口）。仅接受 http/https；
     * 默认端口归一化为 80/443，host 大小写归一化。
     *
     * Parses an origin (scheme + host + effective port). Only http/https
     * is accepted; default ports normalize to 80/443 and the host is
     * lower-cased.
     */
    fun originOf(url: String?): Origin? {
        if (url.isNullOrBlank()) return null
        return try {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
            if (scheme !in ALLOWED_SCHEMES) return null
            val host = uri.host?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
            if (uri.port > 65535 || uri.port == 0) return null
            val port = when {
                uri.port >= 0 -> uri.port
                scheme == "https" -> 443
                else -> 80
            }
            Origin(scheme, host, port)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 同源判断：scheme、host 与有效端口全部一致。
     *
     * Same-origin check: identical scheme, host and effective port.
     */
    fun isSameOrigin(a: String?, b: String?): Boolean {
        val left = originOf(a) ?: return false
        val right = originOf(b) ?: return false
        return left == right
    }

    /**
     * 日志/进度用 URL：保留 scheme、host、端口与 path，去掉 userinfo、
     * query 与 fragment（这些位置经常携带凭据或一次性 token）。
     * 无法解析的输入不会回显原文。
     *
     * URL for logs/progress: keeps scheme, host, port and path, dropping
     * userinfo, query and fragment (frequent carriers of credentials or
     * one-time tokens). Unparseable input is never echoed verbatim.
     */
    fun sanitizeForLog(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return try {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return "[invalid-url]"
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return "[invalid-url]"
            val port = if (uri.port >= 0) ":${uri.port}" else ""
            val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
            "$scheme://$host$port$path"
        } catch (_: Exception) {
            "[invalid-url]"
        }
    }

    /**
     * 确认界面展示用 URL：去掉 userinfo 与 fragment，保留 path 与 query，
     * 让用户能核对真实的 scheme/host/路径（userinfo 中的密码绝不显示）。
     *
     * URL for the confirmation screen: drops userinfo and fragment but
     * keeps path and query so users can verify the real scheme/host/path
     * (passwords in userinfo are never displayed).
     */
    fun sanitizeForDisplay(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return try {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return "[invalid-url]"
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return "[invalid-url]"
            val port = if (uri.port >= 0) ":${uri.port}" else ""
            val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
            val query = uri.rawQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" } ?: ""
            "$scheme://$host$port$path$query"
        } catch (_: Exception) {
            "[invalid-url]"
        }
    }

    fun isHttps(url: String?): Boolean = originOf(url)?.scheme == "https"

    /**
     * 过滤用户请求头：始终阻止传输层头；跨 origin 时只保留明确安全的
     * 端到端头，从而剥离 Authorization、Proxy-Authorization、Cookie 以及
     * 任意用户自定义的敏感头（X-Api-Key、X-Auth-Token 等）。
     *
     * Filters user headers: transport-level headers are always blocked;
     * across origins only an explicit safe end-to-end allowlist survives,
     * which strips Authorization, Proxy-Authorization, Cookie and any
     * user-defined sensitive header (X-Api-Key, X-Auth-Token, ...).
     */
    fun filterUserHeaders(
        headers: Map<String, String>,
        crossOrigin: Boolean
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((name, value) in headers) {
            val lower = name.lowercase(Locale.US)
            if (lower in HOP_BY_HOP_HEADERS) continue
            if (crossOrigin && lower !in CROSS_ORIGIN_SAFE_HEADERS) continue
            out[name] = value
        }
        return out
    }

    fun isRelayResponseHeaderExcluded(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower in HOP_BY_HOP_HEADERS || lower == "set-cookie" || lower == "set-cookie2"
    }

    private val CREDENTIAL_NAME_PARTS = setOf("auth", "key", "signature", "session", "sessionid")
    private val CREDENTIAL_NAME_MATCHES = setOf(
        "authorization", "authentication", "token", "apikey", "accesskey", "authkey",
        "secret", "credential", "password"
    )

    /** Recognizes conventional credential names and their prefixed variants. */
    fun isSensitiveHeader(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        val parts = lower.split('-', '_', '.')
        val compact = parts.joinToString("")
        return lower == "cookie" || lower == "cookie2" ||
            parts.any { it in CREDENTIAL_NAME_PARTS } || CREDENTIAL_NAME_MATCHES.any { it in compact }
    }
}
