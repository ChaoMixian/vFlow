// 文件: main/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewRelay.kt
// 描述: WebView 模块的主框架请求中继引擎。
//
// File: main/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewRelay.kt
// Description: The main-frame request relay engine of the WebView module.

package com.chaomixian.vflow.core.workflow.module.network.webview

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/**
 * 单次不自动跟随重定向的阻塞式 HTTP 跳跃。由 OkHttp 实现生产版本，
 * JVM 单元测试中使用脚本化的假实现。
 *
 * One HTTP hop with automatic redirects disabled. The
 * production implementation is OkHttp-based; JVM unit tests use a scripted
 * fake implementation.
 */
interface HopHttpClient {
    @Throws(Exception::class)
    suspend fun execute(request: HopRequest): HopResponse
}

data class HopRequest(
    val url: String,
    val method: String,
    val headers: List<Pair<String, String>>,
    val body: ByteArray?
) {
    override fun equals(other: Any?): Boolean = other is HopRequest &&
        other.url == url && other.method == method && other.headers == headers &&
        other.body.contentEquals(body)

    override fun hashCode(): Int = 31 * (31 * url.hashCode() + method.hashCode()) + headers.hashCode()
}

data class HopResponse(
    val requestedUrl: String,
    val statusCode: Int,
    val reasonPhrase: String,
    val headers: List<Pair<String, String>>,
    val body: ByteArray,
    val isRedirect: Boolean,
    val redirectLocation: String?,
    /** 跳跃实际发出的请求头（含 HTTP 客户端补充的 Host / Connection 等）。
     *  模块的 request_headers 输出由最终跳跃的这一字段提供。 / The
     *  request headers actually sent on this hop (including the ones added
     *  by the HTTP client, e.g. Host / Connection). The module's
     *  request_headers output comes from this field of the final hop. */
    val requestHeaders: List<Pair<String, String>> = emptyList()
) {
    fun headerValues(name: String): List<String> =
        headers.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }

    fun header(name: String): String? = headerValues(name).firstOrNull()

    override fun equals(other: Any?): Boolean = other is HopResponse &&
        other.requestedUrl == requestedUrl && other.statusCode == statusCode &&
        other.reasonPhrase == reasonPhrase && other.headers == headers &&
        other.body.contentEquals(body) && other.isRedirect == isRedirect &&
        other.redirectLocation == redirectLocation && other.requestHeaders == requestHeaders

    override fun hashCode(): Int = requestedUrl.hashCode()
}

/**
 * WebView 的 Cookie 存储。读取提供某个 URL 当前的 `Cookie:` 头；
 * 写入应用 `Set-Cookie` 值，使 WebView、它的 JavaScript 以及后续所有
 * 请求都能观察到（正常的 WebView Cookie 行为）。
 *
 * The cookie store of the WebView. Reads provide the current `Cookie:`
 * header for a URL; writes apply `Set-Cookie` values so that the WebView,
 * its JavaScript and every subsequent request can observe them (normal
 * WebView cookie behavior).
 */
interface CookieStore {
    fun requestCookieHeader(url: String): String?
    fun applySetCookie(url: String, setCookieValue: String)
}

/** 中继跳跃在网络层失败时抛出。
 *  Thrown when a relay hop fails at the network layer. */
class RelayHopException(val requestedUrl: String, cause: Throwable) :
    Exception("relay hop failed", cause)

/** A relay policy rejection, such as a non-HTTP(S) redirect. */
class RelayPolicyException(val requestedUrl: String, val reason: String) :
    Exception(reason)

/**
 * Fetches the initial main-frame chain on a worker thread. Android WebResourceResponse
 * rejects 3xx, so OkHttp follows the redirects explicitly and WebView makes one local
 * presentation request at the final URL. The network request retains its HTTP method,
 * body and status. Intermediate statuses and Location headers stay in the relay.
 */
class MainFrameRelay(
    private val plan: RequestPlan,
    private val client: HopHttpClient,
    private val cookieStore: CookieStore,
    private val cookieCollector: CookieCollector,
    private val userAgent: String,
    private val maxHops: Int = 10
) {
    data class Result(val response: HopResponse, val hopUrls: List<String>)

    suspend fun fetch(): Result {
        val context = currentCoroutineContext()
        var url = plan.url.toHttpUrlOrNull() ?: throw RelayPolicyException(plan.url, "invalid request URL")
        val authorizedOrigin = WebViewUrlPolicy.originOf(url.toString())
        var allowUserCredentials = true
        var method = plan.method
        val hopUrls = mutableListOf<String>()

        repeat(maxHops) { hop ->
            context.ensureActive()
            val target = url.toString()
            val cookieHeader = cookieStore.requestCookieHeader(target)
            val hopHasBody = method != "GET" && plan.hasBody
            allowUserCredentials = allowUserCredentials &&
                authorizedOrigin == WebViewUrlPolicy.originOf(target)
            val headers = if (hop == 0) {
                plan.firstHopHeaders(userAgent, cookieHeader)
            } else {
                plan.redirectHopHeaders(userAgent, cookieHeader, !allowUserCredentials, hopHasBody)
            }
            val response = try {
                context.ensureActive()
                client.execute(HopRequest(target, method, headers, plan.bodyBytes.takeIf { hopHasBody }))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw RelayHopException(target, e)
            }

            context.ensureActive()
            hopUrls.add(target)
            cookieCollector.observeUrl(target)
            response.headerValues("Set-Cookie").forEach { setCookie ->
                context.ensureActive()
                runCatching { cookieStore.applySetCookie(target, setCookie) }
                cookieCollector.recordSetCookie(target, setCookie)
            }

            if (response.statusCode in 300..399) {
                val location = response.redirectLocation
                if (!response.isRedirect || response.statusCode !in REDIRECT_STATUS_CODES || location.isNullOrBlank()) {
                    throw RelayPolicyException(target, "unsupported redirect response (HTTP ${response.statusCode})")
                }
                url = url.resolve(location)?.takeIf { WebViewUrlPolicy.isAllowedNavigation(it.toString()) }
                    ?: throw RelayPolicyException(target, "redirect blocked: only http/https is allowed")
                method = RequestPlan.methodForRedirect(response.statusCode, method)
            } else {
                if (response.statusCode !in 100..599) {
                    throw RelayPolicyException(target, "invalid HTTP status")
                }
                return Result(response, hopUrls)
            }
        }
        throw RelayRedirectLimitException()
    }
}

class RelayRedirectLimitException : Exception("too many redirects")

private val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)

/**
 * [HopHttpClient] 的 OkHttp 实现。每次跳跃一次可取消的调用，
 * 不自动跟随重定向（中继引擎逐跳走链，以便在每一步把 Cookie 喂给
 * WebView 的 CookieManager）。
 *
 * The OkHttp implementation of [HopHttpClient]. One cancellable call per hop,
 * with automatic redirects disabled (the relay engine walks the chain hop
 * by hop so it can feed cookies into the WebView's CookieManager at every
 * step).
 */
class OkHttpHopClient(
    connectTimeoutSeconds: Long = 12,
    readTimeoutSeconds: Long = 12,
    private val maxBodyBytes: Int = RELAY_MAX_BODY_BYTES
) : HopHttpClient {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    override suspend fun execute(request: HopRequest): HopResponse {
        val builder = Request.Builder().url(request.url)
        for ((name, value) in request.headers) {
            builder.header(name, value)
        }
        when (request.method) {
            "GET" -> builder.get()
            "HEAD" -> builder.head()
            else -> {
                val contentType = request.headers
                    .firstOrNull { it.first.equals("Content-Type", ignoreCase = true) }
                    ?.second?.toMediaType()
                builder.method(request.method, (request.body ?: ByteArray(0)).toRequestBody(contentType))
            }
        }

        val call = client.newCall(builder.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val outcome = runCatching { response.use { readResponse(request.url, it) } }
                    continuation.resumeWith(outcome)
                }
            })
        }
    }

    private fun readResponse(url: String, response: Response): HopResponse {
        val isRedirect = response.code in REDIRECT_STATUS_CODES && response.header("Location") != null
        val body = if (isRedirect) ByteArray(0) else {
            response.body?.source()?.let { LimitedBodyReader.read(it, maxBodyBytes) } ?: ByteArray(0)
        }
        val sentHeaders = response.networkResponse?.request?.headers ?: response.request.headers
        return HopResponse(
            requestedUrl = url,
            statusCode = response.code,
            reasonPhrase = response.message.ifEmpty { "HTTP ${response.code}" },
            headers = response.headers.map { it.first to it.second },
            body = body,
            isRedirect = isRedirect,
            redirectLocation = response.header("Location"),
            requestHeaders = sentHeaders.map { it.first to it.second }
        )
    }
}

/**
 * 以最多 `maxBodyBytes + 1` 字节读取响应体：多读的一个字节只用于判断
 * 是否超限，避免 `bytes()` 先整包分配内存导致 OOM。
 *
 * Reads a response body up to `maxBodyBytes + 1` bytes: the extra byte is
 * only used to detect truncation, avoiding the full-memory allocation of
 * `bytes()` and its OOM risk.
 */
internal const val RELAY_MAX_BODY_BYTES = 8 * 1024 * 1024

internal object LimitedBodyReader {
    fun read(source: okio.Source, maxBodyBytes: Int): ByteArray {
        val safeMax = maxBodyBytes.coerceAtLeast(0)
        val limit = safeMax.toLong() + 1L
        val buffer = okio.Buffer()
        while (buffer.size < limit) {
            val read = source.read(buffer, limit - buffer.size)
            if (read == -1L) break
        }
        return buffer.readByteArray()
    }
}
