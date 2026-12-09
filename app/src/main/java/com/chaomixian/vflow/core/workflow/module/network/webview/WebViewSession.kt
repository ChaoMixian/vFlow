// 文件: main/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewSession.kt
// 描述: WebView 模块的一次执行会话：WebView 生命周期、主框架中继、
//      自定义 JS、返回变量求值与确认界面（非后台模式）。
//      工作流协程通过 CompletableDeferred 直接挂起等待会话完成。
//
// File: main/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewSession.kt
// Description: One execution session of the WebView module: WebView
//      lifecycle, main-frame relay, custom JS, return-variable evaluation
//      and the confirmation screen (non-headless mode).
//      The workflow coroutine suspends on a CompletableDeferred until
//      the session completes.

package com.chaomixian.vflow.core.workflow.module.network.webview

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.chaomixian.vflow.ui.webview.WebViewConfirmationActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Owns one WebView and its confirmation gate on the main thread. The initial HTTP
 * chain runs on a worker, then the main-frame interceptor delivers its final result
 * at the final URL. Later navigations use the native WebView network stack.
 */
class WebViewSession(
    val sessionId: String,
    val spec: WebViewRequestSpec,
    private val appContext: Context
) {
    /** 由会话在主线程完成；由模块的 execute() 协程挂起等待。
     *  Completed by the session on the main thread; awaited by the module's
     *  execute() coroutine. */
    private val completion = CompletableDeferred<SessionOutcome>()
    val deferred: CompletableDeferred<SessionOutcome> get() = completion

    /** 挂起等待会话结束（支持协程取消 —— 取消时调用方负责 [cancel]）。
     *  Suspends until the session ends (cancellation-aware — the caller is
     *  responsible for calling [cancel] when cancelled). */
    suspend fun await(): SessionOutcome = completion.await()

    private val startedAt = SystemClock.elapsedRealtime()
    private val mainHandler: Handler = Handler(Looper.getMainLooper())
    private val userAgent: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(appContext) }.getOrDefault("Android")
    }

    // --- 主线程状态 / Main-thread state -------------------------------------
    private var webView: WebView? = null
    private val relayScope = CoroutineScope(Dispatchers.Main)
    private val pendingResponse = AtomicReference<HopResponse?>()
    private val mainFrameRequests = AtomicLong()
    private var pageRequest = 0L
    private val navigation = WebViewNavigation()
    private var initialRelay: MainFrameRelay? = null
    private var initialResult: MainFrameRelay.Result? = null
    private var cookieCollector: CookieCollector? = null
    private var initialGeneration: Long? = null
    private var finishedCandidate: WebViewNavigation.Page? = null
    private var verifyingPage: WebViewNavigation.Page? = null
    private var documentToken: String? = null
    private var customJsPending = false
    private var attached = false
    private var jsRuns = 0
    private var jsErrorText = ""
    private val collecting: Boolean get() = navigation.collecting != null
    private var activity: WebViewConfirmationActivity? = null
    private var activityReady = false
    private val cleaned = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)

    // --- 公开入口（线程安全） / Public entry points (thread-safe) ------------

    /** 启动会话（主线程）。
     *  Starts the session (main thread). */
    fun start() {
        mainHandler.post {
            if (finished.get()) return@post
            try {
                startOnMain()
            } catch (e: Exception) {
                fail(SessionFailure.INTERNAL, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** 从任意线程使会话失败（幂等）。工作流取消时调用 [cancel]。
     *  Fails the session from any thread (idempotent). [cancel] is invoked
     *  when the workflow is cancelled. */
    fun cancel() {
        postFailure(SessionFailure.CANCELLED)
    }

    /** 从任意线程投递一个失败（幂等）。
     *  Posts a failure from any thread (idempotent). */
    fun postFailure(failure: SessionFailure, detail: String? = null) {
        mainHandler.post { fail(failure, detail) }
    }

    /** The page and network request shown as confirmable in the toolbar. */
    internal data class Confirmation(val page: WebViewNavigation.Page, val request: Long)

    internal fun confirmFromUi(expected: Confirmation): Boolean {
        if (startCompletion(expected)) return true
        webView?.let(::publishConfirmation)
        return false
    }

    fun canConfirm(): Boolean = confirmation() != null

    internal fun confirmation(): Confirmation? {
        if (finished.get() || customJsPending || pendingResponse.get() != null ||
            mainFrameRequests.get() != pageRequest || documentToken == null
        ) return null
        val page = navigation.confirmablePage(currentUrl(webView?.url)) ?: return null
        return Confirmation(page, pageRequest)
    }

    fun onActivityDestroyed() {
        activity = null
        if (!collecting && !finished.get()) fail(SessionFailure.CANCELLED)
    }

    /** 附着由后台驱动或确认界面创建的 WebView。
     *  Attaches the WebView created by the background driver or the
     *  confirmation screen. */
    @SuppressLint("SetJavaScriptEnabled")
    fun attachWebView(view: WebView, fromActivity: WebViewConfirmationActivity?) {
        mainHandler.post {
            if (attached || finished.get()) {
                // 会话已结束：调用方持有该视图的所有权。
                // The session already ended: the caller owns the view.
                return@post
            }
            activity = fromActivity
            if (fromActivity != null) activityReady = true
            attached = true
            webView = view
            configureWebView(view)
            triggerInitialLoad(view)
        }
    }

    // --- 内部 / Internal ------------------------------------------------------

    private fun startOnMain() {
        val cookieManager = CookieManager.getInstance()
        runCatching { cookieManager.setAcceptCookie(true) }

        val plan = RequestPlan(
            url = spec.url,
            method = spec.method,
            userHeaders = spec.headers,
            bodyText = spec.body
        )
        val collector = CookieCollector()
        collector.observeUrl(spec.url)
        val r = MainFrameRelay(
            plan = plan,
            client = OkHttpHopClient(),
            cookieStore = WebViewCookieStore(),
            cookieCollector = collector,
            userAgent = userAgent
        )
        cookieCollector = collector
        initialRelay = r

        if (spec.headless) {
            val view = WebView(appContext.applicationContext)
            attachWebView(view, null)
        } else {
            val intent = Intent(appContext, WebViewConfirmationActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(WebViewConfirmationActivity.EXTRA_SESSION_ID, sessionId)
            }
            runCatching { appContext.startActivity(intent) }
                .onFailure { fail(SessionFailure.ACTIVITY_LAUNCH_FAILED) }
        }

        mainHandler.post(watchdogRunnable)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(view: WebView) {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            supportZoom()
            setSupportMultipleWindows(false)
            // 明确关闭文件/内容访问：http(s) 页面不得读取本地文件或
            // ContentProvider，也不得借此绕过同源策略。
            // Explicitly disable file/content access: http(s) pages must not
            // read local files or ContentProviders, nor use them to bypass
            // the same-origin policy.
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
        }
        runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(view, true) }
        view.webViewClient = RelayWebViewClient()
        view.webChromeClient = TitleChromeClient()
    }

    private fun triggerInitialLoad(view: WebView) {
        val relay = checkNotNull(initialRelay)
        initialRelay = null
        relayScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { relay.fetch() }
                if (finished.get()) return@launch
                initialResult = result
                pendingResponse.set(result.response)
                // The fetch has already sent the real method and body. This GET is intercepted
                // locally so the document gets the final URL, origin and relative resource base.
                view.loadUrl(result.response.requestedUrl)
            } catch (_: RelayRedirectLimitException) {
                fail(SessionFailure.REDIRECT_LOOP)
            } catch (e: RelayHopException) {
                fail(SessionFailure.NETWORK, "network error at ${WebViewUrlPolicy.sanitizeForLog(e.requestedUrl)}")
            } catch (e: RelayPolicyException) {
                fail(SessionFailure.NETWORK, "${e.reason} (${WebViewUrlPolicy.sanitizeForLog(e.requestedUrl)})")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(SessionFailure.INTERNAL, "could not load the initial WebView page")
            }
        }
    }

    /**
     * 标题更新驱动确认界面的应用栏（onReceivedTitle 位于 WebChromeClient）：
     * 页面的文档标题，页面没有标题时使用 URL 的域名。
     *
     * Title updates drive the confirmation screen's app bar
     * (onReceivedTitle lives on WebChromeClient): the page's document
     * title, falling back to the URL's domain when the page has no title.
     */
    private inner class TitleChromeClient : android.webkit.WebChromeClient() {
        override fun onReceivedTitle(view: WebView, title: String?) {
            activity?.onPageStateChanged(view.url, title, confirmation())
        }
    }

    private inner class RelayWebViewClient : WebViewClient() {

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
        ): WebResourceResponse? {
            if (!request.isForMainFrame) return null
            val response = pendingResponse.get()
            if (response == null) {
                // Some providers deliver onPageStarted only when the response commits.
                // Disable confirmation while the browser is still waiting for headers.
                val sequence = mainFrameRequests.updateAndGet { if (it == REQUESTS_CLOSED) it else it + 1 }
                if (sequence == REQUESTS_CLOSED) return null
                mainHandler.post {
                    if (!finished.get() && sequence > pageRequest) mainFrameRequestStarted(view)
                }
                return null
            }
            val requestUrl = request.url.toString().toHttpUrlOrNull()
            val expectedUrl = response.requestedUrl.toHttpUrlOrNull()?.newBuilder()?.fragment(null)?.build()
            if (requestUrl?.newBuilder()?.fragment(null)?.build() != expectedUrl ||
                !pendingResponse.compareAndSet(response, null)
            ) {
                postFailure(SessionFailure.NETWORK, "unexpected initial page request")
                return errorResponse()
            }
            return response.toWebResourceResponse()
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (!WebViewUrlPolicy.isAllowedNavigation(url)) {
                postFailure(
                    SessionFailure.NETWORK,
                    "navigation blocked: only http/https is allowed (${WebViewUrlPolicy.sanitizeForLog(url)})"
                )
                return true
            }
            if (request.isForMainFrame && requestTargetsNewDocument(view.url, url)) {
                mainFrameRequestStarted(view)
                return finished.get()
            }
            return false
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (finished.get()) return
            if (collecting) {
                failCollection()
                return
            }
            val pageUrl = currentUrl(url) ?: run {
                if (url != "about:blank") fail(SessionFailure.NETWORK, "unsupported main-frame URL")
                return
            }
            pageRequest = mainFrameRequests.get()
            val page = navigation.start(pageUrl)
            if (initialGeneration == null && initialResult?.response?.requestedUrl == pageUrl) {
                initialGeneration = page.generation
            }
            finishedCandidate = null
            verifyingPage = null
            documentToken = null
            customJsPending = false
            jsErrorText = ""
            cancelSettleTimer()
            activity?.onPageStateChanged(pageUrl, view.title, null)
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            val pageUrl = currentUrl(url) ?: return
            if (navigation.current?.url != currentUrl(view.url) || !navigation.commit(pageUrl)) return
            // Some providers report onPageStarted before requesting the document.
            pageRequest = mainFrameRequests.get()
            finishedCandidate?.let { verifyFinishedPage(view, it) }
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (finished.get() || pendingResponse.get() != null) return
            val pageUrl = currentUrl(url) ?: return
            val page = navigation.finishCandidate(pageUrl, currentUrl(view.url)) ?: return
            finishedCandidate = page
            verifyFinishedPage(view, page)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (finished.get()) return
            val pageUrl = currentUrl(url) ?: return
            if (collecting && (isReload || pageUrl != navigation.collecting?.url)) {
                failCollection()
                return
            }
            if (isReload || pageUrl == navigation.current?.url || pageUrl != currentUrl(view.url) ||
                mainFrameRequests.get() != pageRequest
            ) return
            navigation.sameDocumentUrlChanged(pageUrl)
            finishedCandidate?.let { verifyFinishedPage(view, it) }
            publishConfirmation(view)
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: android.webkit.WebResourceError
        ) {
            if (!request.isForMainFrame || finished.get()) return
            val url = currentUrl(request.url.toString()) ?: return
            if (navigation.current != null && !navigation.fail(url) && url != currentUrl(view.url)) return
            fail(SessionFailure.NETWORK, "network error at ${WebViewUrlPolicy.sanitizeForLog(url)}")
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            // 默认拒绝无效证书并让会话失败。自动化流程不能静默关闭 TLS
            // 校验：WebView 的后续导航、子资源与 XHR 都会受影响。
            // Reject invalid certificates by default and fail the session.
            // Automated flows must not silently disable TLS validation:
            // subsequent WebView navigation, subresources and XHR would all
            // be affected.
            handler.cancel()
            postFailure(
                SessionFailure.NETWORK,
                "TLS certificate error at ${WebViewUrlPolicy.sanitizeForLog(error.url)}"
            )
        }
    }

    private fun requestTargetsNewDocument(current: String?, target: String): Boolean {
        val from = current?.toHttpUrlOrNull() ?: return true
        val to = target.toHttpUrlOrNull() ?: return true
        return from.fragment == to.fragment || from.newBuilder().fragment(null).build() !=
            to.newBuilder().fragment(null).build()
    }

    private fun mainFrameRequestStarted(view: WebView) {
        if (collecting) {
            failCollection()
            return
        }
        navigation.requestStarted()
        cancelSettleTimer()
        activity?.onPageStateChanged(view.url, view.title, null)
    }

    private fun HopResponse.toWebResourceResponse(): WebResourceResponse {
        val contentType = headers.firstOrNull { it.first.equals("Content-Type", ignoreCase = true) }?.second
        val (mime, encoding) = parseContentType(contentType)
        val headerMap = LinkedHashMap<String, String>()
        val connectionHeaders = headerValues("Connection").flatMap { value ->
            value.split(',').map { it.trim().lowercase() }
        }.toSet()
        for ((name, value) in headers) {
            if (WebViewUrlPolicy.isRelayResponseHeaderExcluded(name) || name.lowercase() in connectionHeaders) continue
            val existing = headerMap.keys.firstOrNull { it.equals(name, ignoreCase = true) }
            if (existing != null) {
                headerMap[existing] = "${headerMap[existing]}, $value"
            } else {
                headerMap[name] = value
            }
        }
        val reason = reasonPhrase.takeIf { it.isNotBlank() && it.all { c -> c in ' '..'~' } }
            ?: "HTTP $statusCode"
        val deliveredBody = if (body.size > RELAY_MAX_BODY_BYTES) body.copyOf(RELAY_MAX_BODY_BYTES) else body
        return WebResourceResponse(mime, encoding, statusCode, reason, headerMap, deliveredBody.inputStream())
    }

    private fun parseContentType(contentType: String?): Pair<String, String> {
        if (contentType.isNullOrBlank()) return "text/html" to "utf-8"
        val parts = contentType.split(';')
        val mime = parts[0].trim().ifEmpty { "text/html" }
        val charset = parts.drop(1)
            .firstOrNull { it.trim().lowercase().startsWith("charset=") }
            ?.substringAfter('=')?.trim()
        return mime to (charset ?: "utf-8")
    }

    private fun errorResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", 502, "vFlow WebView Relay Error", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))

    private fun currentUrl(url: String?): String? = url?.toHttpUrlOrNull()?.toString()

    private fun verifyFinishedPage(view: WebView, page: WebViewNavigation.Page) {
        if (!isActiveDocument(page) || verifyingPage?.documentGeneration == page.documentGeneration ||
            !navigation.canVerify(page, currentUrl(view.url))
        ) return
        verifyingPage = page
        val token = UUID.randomUUID().toString()
        // Android does not supply a navigation ID with onPageFinished. For a same-URL
        // reload, require the current document to have completed and committed as well.
        val script = """(function() {
            if (document.readyState !== 'complete') return null;
            window.__vflowDocumentToken = '$token';
            return location.href;
        })()"""
        evaluateAsync(view, script, JS_EVAL_TIMEOUT_MS) { result ->
            if (verifyingPage == page) verifyingPage = null
            if (!isActiveDocument(page)) return@evaluateAsync
            val renderedUrl = currentUrl(JsScripts.decodeStringResult(result)) ?: return@evaluateAsync
            val visibleUrl = currentUrl(view.url)
            if (renderedUrl != visibleUrl) {
                // A same-document URL change may race with the renderer callback.
                if (navigation.current != page) verifyFinishedPage(view, page)
                return@evaluateAsync
            }
            if (!navigation.markReady(page, visibleUrl)) return@evaluateAsync
            documentToken = token
            finishedCandidate = null
            runCustomJsAndSettle(view, page)
        }
    }

    private fun isActiveDocument(page: WebViewNavigation.Page): Boolean = !finished.get() &&
        pageRequest == mainFrameRequests.get() && navigation.isCurrentDocument(page)

    private fun publishConfirmation(view: WebView) {
        val ready = confirmation()
        activity?.onPageStateChanged(view.url, view.title, ready)
        if (spec.headless && ready != null) armSettleTimer()
    }

    private fun runCustomJsAndSettle(view: WebView, page: WebViewNavigation.Page) {
        if (!isActiveDocument(page) || collecting) return
        if (spec.hasCustomJs && jsRuns < MAX_JS_RUNS) {
            jsRuns++
            customJsPending = true
            publishConfirmation(view)
            runCustomJs(view, page) { errorText ->
                if (!isActiveDocument(page)) return@runCustomJs
                customJsPending = false
                jsErrorText = errorText
                publishConfirmation(view)
            }
        } else {
            publishConfirmation(view)
        }
    }

    /**
     * 两阶段执行自定义 JS：
     *  1. 顶层尝试 —— 用户脚本原样拼接在脚本顶层执行，var / let /
     *     const / 隐式全局声明都成为全局绑定，随后的返回变量求值可以
     *     看到它们（函数包装会把声明限制在局部作用域，返回值将总是
     *     missing）；
     *  2. 回调丢失（运行时错误或解析失败，如顶层 return）时执行恢复
     *     脚本 —— 上报运行时错误，或以函数包装重跑（顶层 return 合法，
     *     返回值进入桥变量供返回变量求值回退）。
     *
     * Runs the custom JS in two stages:
     *  1. The top-level attempt — the user script is concatenated verbatim
     *     at script top level, so var / let / const / implicit-global
     *     declarations all become global bindings the later
     *     return-variable evaluation can see (a function wrapper would
     *     confine them to its local scope, leaving the return value
     *     always missing);
     *  2. When the callback is dropped (a runtime error or a parse failure
     *     such as a top-level return), the recovery script runs — it
     *     reports the runtime error, or re-runs the code function-wrapped
     *     (a top-level return is legal; its value goes into the bridge
     *     variable the return-variable evaluation falls back to).
     */
    private fun runCustomJs(view: WebView, page: WebViewNavigation.Page, onDone: (String) -> Unit) {
        evaluateAsync(view, JsScripts.buildCustomJsAttemptScript(spec.customJs), JS_EVAL_TIMEOUT_MS) { attemptResult ->
            if (!isActiveDocument(page)) return@evaluateAsync
            when (val attempt = JsScripts.parseCustomJsAttempt(attemptResult)) {
                is JsScripts.CustomJsAttempt.Ran -> onDone(attempt.error ?: "")
                is JsScripts.CustomJsAttempt.NeedsRecovery ->
                    evaluateAsync(
                        view,
                        JsScripts.buildCustomJsRecoveryScript(spec.customJs),
                        JS_EVAL_TIMEOUT_MS
                    ) { recoveryResult ->
                        val errorText = when (val recovery = JsScripts.parseCustomJsRecovery(recoveryResult)) {
                            is JsScripts.CustomJsRecovery.Error -> recovery.message
                            is JsScripts.CustomJsRecovery.RanClean -> ""
                            is JsScripts.CustomJsRecovery.FailedToRun -> CUSTOM_JS_SYNTAX_ERROR_MESSAGE
                        }
                        onDone(errorText)
                    }
            }
        }
    }

    private fun armSettleTimer() {
        cancelSettleTimer()
        mainHandler.postDelayed(settleRunnable, SETTLE_MS)
    }

    private fun cancelSettleTimer() {
        mainHandler.removeCallbacks(settleRunnable)
    }

    private val settleRunnable = Runnable {
        if (spec.headless) confirmation()?.let(::startCompletion)
    }

    private val watchdogRunnable: Runnable = object : Runnable {
        override fun run() {
            if (finished.get()) return
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - startedAt
            val deadline = spec.executionDeadlineMs

            if (!spec.headless && !activityReady && elapsed > ACTIVITY_READY_TIMEOUT_MS) {
                fail(SessionFailure.ACTIVITY_LAUNCH_FAILED)
                return
            }

            if (deadline != null && elapsed >= deadline) {
                if (collecting) {
                    // 给进行中的 JS 收集链多留一秒，然后硬性中止，
                    // 保证调用方总能拿到结果。
                    // Give the in-flight JS collection chain one extra
                    // second, then abort hard so the caller always gets a
                    // result.
                    if (elapsed >= deadline + JS_EVAL_TIMEOUT_MS) {
                        fail(SessionFailure.TIMEOUT)
                    }
                } else {
                    fail(SessionFailure.TIMEOUT)
                }
            }

            if (!finished.get()) {
                mainHandler.postDelayed(this, WATCHDOG_INTERVAL_MS)
            }
        }
    }

    private fun startCompletion(expected: Confirmation): Boolean {
        val view = webView ?: return false
        val token = documentToken ?: return false
        if (confirmation() != expected) return false
        // Reserve the displayed page only if no main-frame request appeared during validation.
        if (!mainFrameRequests.compareAndSet(expected.request, expected.request) ||
            !navigation.beginCollection(expected.page, currentUrl(view.url))
        ) return false
        val page = expected.page
        cancelSettleTimer()
        activity?.onPageStateChanged(view.url, view.title, null)

        val returnScript = spec.returnVariable?.let(JsScripts::buildReturnVariableScript)
            ?: "({v: 'missing'})"
        // Keep JS, HTML and document cookies in one renderer task. The token detects
        // same-URL document replacement even before WebView delivers navigation callbacks.
        // Create the return-value reader outside this scope to preserve page variable names.
        val snapshotScript = """(function(readReturnValue) {
            if (window.__vflowDocumentToken !== '$token') return null;
            var url = location.href;
            var result = readReturnValue();
            var html = ${JsScripts.buildDocumentHtmlScript()};
            var cookie = ${JsScripts.buildDocumentCookieScript()};
            if (window.__vflowDocumentToken !== '$token' || location.href !== url) return null;
            return {url: url, result: result, html: html, cookie: cookie.value, title: document.title};
        })(function() { return $returnScript; })"""
        evaluateAsync(view, snapshotScript, JS_EVAL_TIMEOUT_MS) { result ->
            if (finished.get()) return@evaluateAsync
            val snapshot = JsScripts.parseDocumentSnapshot(result)
            if (snapshot == null || currentUrl(snapshot.url) != page.url ||
                !isCollectionCurrent(view, expected)
            ) {
                failCollection()
            } else {
                collectCookies(view, expected, token, snapshot)
            }
        }
        return true
    }

    private fun collectCookies(
        view: WebView,
        expected: Confirmation,
        token: String,
        snapshot: JsScripts.DocumentSnapshot
    ) {
        val page = expected.page
        val collector = cookieCollector
        val urls = (initialResult?.hopUrls.orEmpty() + page.url).distinct()
        relayScope.launch {
            val headers = withContext(Dispatchers.IO) {
                val store = WebViewCookieStore()
                urls.associateWith(store::requestCookieHeader)
            }
            if (finished.get()) return@launch
            val script = "window.__vflowDocumentToken === '$token' ? location.href : null"
            evaluateAsync(view, script, JS_EVAL_TIMEOUT_MS) { result ->
                if (finished.get()) return@evaluateAsync
                if (currentUrl(JsScripts.decodeStringResult(result)) != page.url ||
                    !isCollectionCurrent(view, expected)
                ) {
                    failCollection()
                    return@evaluateAsync
                }
                for ((url, header) in headers) collector?.mergeCookieHeader(url, header, "cookie_manager")
                collector?.mergeCookieHeader(page.url, snapshot.cookie, "js")
                finishWith(view, expected, snapshot, collector?.toOutputList().orEmpty())
            }
        }
    }

    private fun isCollectionCurrent(view: WebView, expected: Confirmation): Boolean =
        mainFrameRequests.get() == expected.request && navigation.isCurrent(expected.page, currentUrl(view.url))

    private fun failCollection() = fail(SessionFailure.NETWORK, "page changed or became unavailable during collection")

    /**
     * 运行脚本并保证回调（页面导航可能静默丢弃 evaluateJavascript 的回调
     * —— 超时把它转换成 null）。
     *
     * Runs a script and guarantees the callback (page navigation can
     * silently drop evaluateJavascript's callback — the timeout converts
     * that to null).
     */
    private fun evaluateAsync(
        view: WebView,
        script: String,
        timeoutMs: Long,
        onResult: (String?) -> Unit
    ) {
        val done = AtomicBoolean(false)
        runCatching {
            view.evaluateJavascript(script) { result ->
                if (done.compareAndSet(false, true)) {
                    mainHandler.post { onResult(result) }
                }
            }
        }.onFailure {
            if (done.compareAndSet(false, true)) mainHandler.post { onResult(null) }
        }
        mainHandler.postDelayed({
            if (done.compareAndSet(false, true)) onResult(null)
        }, timeoutMs)
    }

    private fun finishWith(
        view: WebView,
        expected: Confirmation,
        document: JsScripts.DocumentSnapshot,
        cookies: List<Map<String, Any?>>
    ) {
        val finalResponse = initialResult?.response
        val responseMatches = finalResponse != null && initialGeneration == expected.page.documentGeneration
        val snapshot = WebViewOutputCollector.WebViewSnapshot(
            finalUrl = document.url,
            pageTitle = document.title,
            documentHtml = document.html,
            statusCode = finalResponse?.statusCode,
            responseHeaders = finalResponse?.headers,
            requestHeaders = finalResponse?.requestHeaders,
            cookies = cookies,
            returnValue = document.returnValue,
            jsError = jsErrorText,
            responseInfoMatchesDisplayedPage = responseMatches
        )
        val outputs = WebViewOutputCollector.buildOutputs(snapshot)
        // Claim completion against the same network generation. Interception may run
        // concurrently while the main thread assembles the output.
        if (!isCollectionCurrent(view, expected) ||
            !mainFrameRequests.compareAndSet(expected.request, REQUESTS_CLOSED)
        ) {
            failCollection()
            return
        }
        complete(SessionOutcome.Completed(outputs))
    }

    private fun complete(outcome: SessionOutcome) {
        if (!finished.compareAndSet(false, true)) return
        mainFrameRequests.set(REQUESTS_CLOSED)
        relayScope.cancel()
        activity?.onPageStateChanged(webView?.url, webView?.title, null)
        completion.complete(outcome)
        cleanup()
    }

    private fun fail(failure: SessionFailure, detail: String? = null) {
        complete(SessionOutcome.Failed(failure, detail))
    }

    /** 恰好一次地释放所有 Android 资源（主线程）。
     *  Releases every Android resource exactly once (main thread). */
    private fun cleanup() {
        mainHandler.post {
            if (!cleaned.compareAndSet(false, true)) return@post
            mainHandler.removeCallbacks(watchdogRunnable)
            cancelSettleTimer()

            val view = webView
            webView = null
            pendingResponse.set(null)
            initialResult = null
            cookieCollector = null
            if (view != null) {
                runCatching { view.stopLoading() }
                runCatching { (view.parent as? ViewGroup)?.removeView(view) }
                runCatching { view.removeAllViews() }
                runCatching { view.destroy() }
            }
            runCatching { CookieManager.getInstance().flush() }

            val currentActivity = activity
            activity = null
            if (currentActivity != null && !currentActivity.isFinishing) {
                runCatching { currentActivity.finish() }
            }
            WebViewSessionManager.unregister(this@WebViewSession)
        }
    }

    companion object {
        private const val REQUESTS_CLOSED = -1L

        /** 后台模式最后一次主框架加载后的静默期。
         *  Quiet period after the last main-frame load in headless mode. */
        private const val SETTLE_MS = 2_000L

        /** Check interval of the activity and execution deadline watchdog. */
        private const val WATCHDOG_INTERVAL_MS = 500L

        /** evaluateJavascript 回调的单脚本上限。
         *  Per-script timeout for evaluateJavascript callbacks. */
        private const val JS_EVAL_TIMEOUT_MS = 6_000L

        /** 自定义 JS 的重复执行上限（防止自导航脚本）。
         *  Maximum re-runs of custom JS (guards self-navigating scripts). */
        private const val MAX_JS_RUNS = 10

        /** 两阶段（顶层尝试与恢复脚本）都无法运行用户脚本 ——
         *  真正的语法错误。
         *  Neither stage (top-level attempt nor recovery script) could run
         *  the user script — a genuine syntax error. */
        private const val CUSTOM_JS_SYNTAX_ERROR_MESSAGE = "custom JS did not execute (syntax error?)"

        /** 确认界面必须在此窗口内出现。
         *  The confirmation screen must appear within this window. */
        private const val ACTIVITY_READY_TIMEOUT_MS = 6_000L
    }
}

/**
 * 会话的最终结果。
 *
 * The final outcome of a session.
 */
sealed class SessionOutcome {
    data class Completed(val outputs: Map<String, Any?>) : SessionOutcome()
    data class Failed(val failure: SessionFailure, val detail: String?) : SessionOutcome()
}

/**
 * 失败原因；由模块翻译成本地化的错误标题与消息。
 *
 * Failure causes; translated by the module into localized error titles
 * and messages.
 */
enum class SessionFailure {
    NETWORK,
    REDIRECT_LOOP,
    TIMEOUT,
    ACTIVITY_LAUNCH_FAILED,
    CANCELLED,
    INTERNAL,
}

/**
 * 全进程范围的活跃 WebView 会话注册表。
 *
 * 注册表刻意独立于任何 Activity 实例：模块的 execute() 协程创建会话，
 * 而确认界面可能晚于会话启动出现，两者通过 sessionId 关联到同一个会话。
 *
 * A process-wide registry of active WebView sessions.
 *
 * The registry is deliberately independent of any Activity instance: the
 * module's execute() coroutine creates the session while the confirmation
 * screen may appear later; both are linked to the same session via the
 * sessionId.
 */
object WebViewSessionManager {

    private val sessions = ConcurrentHashMap<String, WebViewSession>()

    /** 共享主线程 Handler：WebView 生命周期严格限定于主线程。
     *  Shared main-thread Handler: the WebView lifecycle is strictly
     *  confined to the main thread. */
    val mainHandler: Handler = Handler(Looper.getMainLooper())

    fun register(session: WebViewSession) {
        sessions[session.sessionId] = session
    }

    fun unregister(session: WebViewSession) {
        sessions.remove(session.sessionId, session)
    }

    fun get(sessionId: String): WebViewSession? = sessions[sessionId]

    fun activeSessions(): List<WebViewSession> = sessions.values.toList()

    /**
     * 取消所有活跃会话（例如宿主界面被销毁）：结束确认界面、
     * 销毁后台 WebView 并释放全部资源。
     *
     * Cancels all active sessions (e.g. when the host UI is destroyed):
     * finishes confirmation screens, destroys background WebViews and
     * releases all resources.
     */
    fun cancelAll() {
        for (session in sessions.values.toList()) {
            session.postFailure(SessionFailure.CANCELLED)
        }
    }
}

/**
 * [CookieStore] 的 WebView CookieManager 实现 —— 模块进程唯一的
 * Cookie 权威。在这里应用的 Cookie 立刻对 WebView 的 JavaScript
 * （document.cookie）可见，并被自动附加到 WebView 自身发起的每个请求，
 * 因此跨重定向与导航的浏览器 Cookie 行为得以保留。
 *
 * The WebView CookieManager implementation of [CookieStore] — the single
 * cookie authority of the module process. Cookies applied here are
 * immediately visible to the WebView's JavaScript (document.cookie) and
 * automatically attached to every request the WebView itself makes, so
 * browser-like cookie behavior is preserved across redirects and
 * navigation.
 */
class WebViewCookieStore : CookieStore {

    private val cookieManager: CookieManager = CookieManager.getInstance()

    override fun requestCookieHeader(url: String): String? = try {
        cookieManager.getCookie(url)
    } catch (_: Exception) {
        null
    }

    override fun applySetCookie(url: String, setCookieValue: String) {
        cookieManager.setCookie(url, setCookieValue)
    }
}
