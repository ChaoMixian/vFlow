package com.chaomixian.vflow.webview

import android.app.Activity
import android.content.Context
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.workflow.module.network.webview.SessionOutcome
import com.chaomixian.vflow.core.workflow.module.network.webview.SessionFailure
import com.chaomixian.vflow.core.workflow.module.network.webview.SpecResult
import com.chaomixian.vflow.core.workflow.module.network.webview.WebViewRequestSpec
import com.chaomixian.vflow.core.workflow.module.network.webview.WebViewSession
import com.chaomixian.vflow.core.workflow.module.network.webview.WebViewSessionManager
import com.chaomixian.vflow.core.workflow.module.network.webview.WebViewUrlPolicy
import com.chaomixian.vflow.ui.webview.WebViewConfirmationActivity
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.io.File
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Runtime verification of the WebView module on a real Android WebView.
 *
 * The tests drive [WebViewSession] exactly like the module does (headless
 * for protocol checks, confirmation mode for UI checks) against loopback
 * HTTP/HTTPS servers. They do not alter production behavior.
 */
@RunWith(AndroidJUnit4::class)
class WebViewRuntimeTest {

    private lateinit var appContext: Context
    private val openResources = mutableListOf<Closeable>()
    private val startedSessions = mutableListOf<WebViewSession>()

    @Before
    fun setUp() {
        appContext = InstrumentationRegistry.getInstrumentation().targetContext
        clearCookies()
    }

    @After
    fun tearDown() {
        for (session in startedSessions) runCatching { session.cancel() }
        awaitCondition(5_000) {
            WebViewSessionManager.activeSessions().none { it in startedSessions }
        }
        for (resource in openResources.asReversed()) runCatching { resource.close() }
        startedSessions.clear()
        openResources.clear()
    }

    @Test
    fun httpServerPagePopulatesTitleUrlStatusAndBody() {
        val server = httpServer { request ->
            if (request.path == "/page") {
                TestResponse.html(
                    "<!DOCTYPE html><html><head><title>Local Page</title></head>" +
                        "<body><p id=\"value\">runtime-body-marker</p></body></html>"
                )
            } else {
                notFound()
            }
        }
        val url = server.url("/page")

        val outputs = completed(runHeadless(spec(url)))

        assertEquals(url, outputs["final_url"])
        assertEquals("Local Page", outputs["page_title"])
        assertEquals(200, outputs["status_code"])
        assertTrue((outputs["response_body"] as String).contains("runtime-body-marker"))
        val responseHeaders = outputs["response_headers"] as Map<*, *>
        assertTrue(responseHeaders.keys.any { it.toString().equals("Content-Type", true) })
        assertTrue(server.requests.any { it.path == "/page" })
    }

    @Test
    fun crossOrigin302DropsCredentialsButSameOriginKeepsThem() {
        val server = httpServer()
        server.router = { request ->
            when (request.path) {
                "/cross" -> TestResponse.redirect(server.url("/cross-target", host = "localhost"))
                "/cross-target" -> TestResponse.html("<html><head><title>Cross</title></head><body>ok</body></html>")
                "/same" -> TestResponse.redirect("/same-target")
                "/same-target" -> TestResponse.html("<html><head><title>Same</title></head><body>ok</body></html>")
                else -> notFound()
            }
        }

        val headers = mapOf(
            "Authorization" to "Bearer runtime-secret",
            "Cookie" to "sid=user-cookie",
            "X-Api-Key" to "runtime-key"
        )
        completed(runHeadless(spec(server.url("/cross"), headers = headers)))
        val crossTarget = server.requests.last { it.path == "/cross-target" }
        assertNull(crossTarget.header("Authorization"))
        assertNull(crossTarget.header("Cookie"))
        assertNull(crossTarget.header("X-Api-Key"))

        clearCookies()
        completed(runHeadless(spec(server.url("/same"), headers = headers)))
        val sameTarget = server.requests.last { it.path == "/same-target" }
        assertEquals("Bearer runtime-secret", sameTarget.header("Authorization"))
        assertEquals("sid=user-cookie", sameTarget.header("Cookie"))
        assertEquals("runtime-key", sameTarget.header("X-Api-Key"))
    }

    @Test
    fun redirects307And308PreservePostAndRenderFinalResponseAtItsUrl() {
        val server = httpServer { request ->
            when (request.path) {
                "/start" -> TestResponse(307, headers = listOf("Location" to "/second"))
                "/second" -> TestResponse(308, headers = listOf("Location" to "/nested/page"))
                "/nested/page" -> TestResponse.html(
                    "<html><head><title>Final document</title></head><body>" +
                        "<script src='relative.js'></script></body></html>"
                ).copy(statusCode = 201, reasonPhrase = "Created")
                "/nested/relative.js" -> TestResponse(
                    200,
                    headers = listOf("Content-Type" to "application/javascript"),
                    body = "window.value = {url: location.href, origin: location.origin};".toByteArray()
                )
                else -> notFound()
            }
        }
        val url = server.url("/nested/page")
        val outputs = completed(runHeadless(spec(
            server.url("/start"), method = "POST", body = "field=sample", returnVariable = "value"
        )))

        val chain = server.requests.filter { it.path in listOf("/start", "/second", "/nested/page") }
        assertEquals(listOf("/start", "/second", "/nested/page"), chain.map { it.path })
        assertTrue(chain.all { it.method == "POST" && it.body == "field=sample" })
        assertEquals(201, outputs["status_code"])
        val requestHeaders = outputs["request_headers"] as Map<*, *>
        assertEquals(server.url("").substringAfter("://"), requestHeaders["Host"])
        assertEquals("field=sample".length.toString(), requestHeaders["Content-Length"])
        assertEquals(url, outputs["final_url"])
        assertEquals("Final document", outputs["page_title"])
        assertEquals(mapOf("url" to url, "origin" to server.url("")), outputs["return_value"])
        assertNull((outputs["response_headers"] as Map<*, *>)["Location"])
    }

    @Test
    fun crossOrigin307PreservesBodyAndNeverRestoresCredentialsOnReturn() {
        val server = httpServer()
        server.router = { request ->
            when (request.path) {
                "/start" -> TestResponse(307, headers = listOf("Location" to server.url("/cross", "localhost")))
                "/cross" -> TestResponse(307, headers = listOf("Location" to "/same"))
                "/same" -> TestResponse(308, headers = listOf("Location" to server.url("/back")))
                "/back" -> TestResponse.html("<title>Returned</title>")
                else -> notFound()
            }
        }
        val credentials = mapOf("Authorization" to "Bearer sample", "Cookie" to "sid=sample", "X-Api-Key" to "sample")
        val outputs = completed(runHeadless(spec(
            server.url("/start"), headers = credentials, method = "POST", body = "x=1"
        )))
        val chain = server.requests.filter { it.path in listOf("/start", "/cross", "/same", "/back") }
        assertEquals(listOf("/start", "/cross", "/same", "/back"), chain.map { it.path })
        assertEquals("Bearer sample", chain.first().header("Authorization"))
        assertTrue(chain.all { it.method == "POST" && it.body == "x=1" })
        for (hop in chain.drop(1)) credentials.keys.forEach { assertNull(hop.header(it)) }
        assertEquals(server.url("/back"), outputs["final_url"])
    }

    @Test
    fun unsupported304FailsWithItsRealStatus() {
        val server = httpServer { TestResponse(304, "Not Modified") }
        val result = failed(runHeadless(spec(server.url("/cached"))))
        assertEquals(SessionFailure.NETWORK, result.failure)
        assertTrue(result.detail.orEmpty().contains("HTTP 304"))
    }

    @Test
    fun setCookieIsReplayedAndSensitiveOutputsAreRedacted() {
        val server = httpServer()
        server.router = { request ->
            when (request.path) {
                "/cookie-start" -> TestResponse.redirect(
                    server.url("/cookie-target"),
                    setCookie = "sid=abc; Path=/; HttpOnly"
                )
                "/cookie-target" -> TestResponse(
                    200,
                    "OK",
                    listOf(
                        "Content-Type" to "text/html; charset=utf-8",
                        "Set-Cookie" to "final=1; Path=/"
                    ),
                    "<html><head><title>Cookie</title></head><body>ok</body></html>".toByteArray()
                )
                else -> notFound()
            }
        }

        val outputs = completed(runHeadless(spec(server.url("/cookie-start"))))
        val target = server.requests.last { it.path == "/cookie-target" }
        assertTrue(target.header("Cookie").orEmpty().contains("sid=abc"))

        val responseHeaders = outputs["response_headers"] as Map<*, *>
        assertTrue(responseHeaders.keys.none { it.toString().equals("Set-Cookie", true) })
        val requestHeaders = outputs["request_headers"] as Map<*, *>
        assertEquals("[redacted]", requestHeaders["Cookie"])
        val cookies = outputs["cookies"] as List<*>
        assertTrue(cookies.filterIsInstance<Map<*, *>>().any {
            it["name"] == "sid" && it["value"] == "[redacted]" && it["http_only"] == true
        })
    }

    @Test
    fun redirectToFileSchemeIsRejectedAndLocalFileIsNotLoaded() {
        val sentinel = "VFOW_LOCAL_FILE_SENTINEL"
        val localFile = File(appContext.cacheDir, "webview-local-secret.html").apply {
            writeText("<html><body>$sentinel</body></html>")
        }
        val server = httpServer { request ->
            if (request.path == "/file") {
                TestResponse.redirect("file://${localFile.absolutePath}")
            } else {
                notFound()
            }
        }

        val failed = failed(runHeadless(spec(server.url("/file"))))
        assertEquals(SessionFailure.NETWORK, failed.failure)
        assertTrue(failed.detail.orEmpty().contains("only http/https"))
    }

    @Test
    fun redirectToContentSchemeIsRejected() {
        val server = httpServer { request ->
            if (request.path == "/content") {
                TestResponse.redirect("content://com.chaomixian.vflow.test/secret")
            } else {
                notFound()
            }
        }

        val failed = failed(runHeadless(spec(server.url("/content"))))
        assertEquals(SessionFailure.NETWORK, failed.failure)
        assertTrue(failed.detail.orEmpty().contains("only http/https"))
    }

    @Test
    fun selfSignedHttpsSubresourceFailsWithoutProceeding() {
        val https = httpsServer()
        val http = httpServer { request ->
            if (request.path == "/tls-page") {
                TestResponse.html(
                    "<html><head><title>TLS</title></head><body>" +
                        "<p>tls-page</p><img src=\"${https.url("/pixel.png")}\">" +
                        "</body></html>"
                )
            } else {
                notFound()
            }
        }

        val outcome = runHeadless(spec(http.url("/tls-page")), timeoutMs = 40_000)
        val failed = failed(outcome)
        assertEquals(SessionFailure.NETWORK, failed.failure)
        assertTrue(
            "expected TLS certificate failure, got: ${failed.detail}",
            failed.detail.orEmpty().contains("TLS certificate error")
        )
    }

    @Test
    fun confirmationShowsRealUrlAndDisablesCheckUntilPageReady() {
        val longTitle = "TRUSTED BANK " + "A".repeat(220)
        val server = httpServer { request ->
            if (request.path == "/slow-page") {
                TestResponse.html(
                    "<html><head><title>$longTitle</title></head><body>slow page</body></html>"
                ).copy(delayMs = 10_000)
            } else {
                notFound()
            }
        }
        val url = server.url("/slow-page")

        val session = startSession(spec(url, headless = false))
        try {
            val activity = waitForConfirmationActivity(20_000)
            assertNotNull("confirmation activity did not start", activity)

            val initial = readConfirmationUi(activity!!)
            assertEquals(WebViewUrlPolicy.sanitizeForDisplay(url), initial.title)
            assertFalse("Check must be disabled before the page finishes", initial.checkEnabled)
            assertEquals(View.VISIBLE, initial.insecureWarning)
            assertFalse(initial.title.orEmpty().contains("TRUSTED BANK"))

            assertTrue(
                "session never became confirmable",
                awaitCondition(30_000) { onMain { session.canConfirm() } }
            )
            val ready = readConfirmationUi(activity)
            assertEquals(WebViewUrlPolicy.sanitizeForDisplay(url), ready.title)
            assertTrue("Check must be enabled after page completion", ready.checkEnabled)
            assertEquals(View.VISIBLE, ready.insecureWarning)
            assertNotNull(ready.subtitle)
            assertTrue(
                "page title must not replace the host in the toolbar",
                ready.title.orEmpty().contains("127.0.0.1")
            )
            assertTrue((ready.subtitle ?: "").startsWith("TRUSTED BANK"))
            assertTrue((ready.subtitle ?: "").length <= 81)
        } finally {
            session.cancel()
            awaitCondition(10_000) {
                WebViewSessionManager.activeSessions().none { it === session }
            }
        }
    }

    @Test
    fun slowNativeNavigationCannotConfirmThePreviousDocument() {
        val server = httpServer { request ->
            when (request.path) {
                "/start" -> TestResponse.html("<title>First</title>")
                "/next" -> TestResponse.html("<title>Second</title>").copy(delayMs = 2_000)
                else -> notFound()
            }
        }
        val session = startSession(spec(server.url("/start"), headless = false))
        val activity = waitForConfirmationActivity(20_000)!!
        assertTrue(awaitCondition(15_000) { onMain { session.canConfirm() } })
        onMain { activity.findViewById<WebView>(R.id.webview_confirmation).loadUrl(server.url("/next")) }
        assertTrue(awaitCondition(1_500) { !readConfirmationUi(activity).checkEnabled })
        assertTrue(awaitCondition(15_000) { onMain { session.canConfirm() } })
        onMain { pressConfirm(activity) }

        val outputs = completed(runBlocking { withTimeout(15_000) { session.await() } })
        assertEquals(server.url("/next"), outputs["final_url"])
        assertEquals("Second", outputs["page_title"])
        assertNull(outputs["status_code"])
    }

    @Test
    fun nativeMainFrameErrorFailsConfirmation() {
        val server = httpServer { TestResponse.html("<title>Ready</title>") }
        val session = startSession(spec(server.url("/start"), headless = false))
        val activity = waitForConfirmationActivity(20_000)!!
        assertTrue(awaitCondition(15_000) { onMain { session.canConfirm() } })

        val closedPort = ServerSocket(0).use { it.localPort }
        onMain { activity.findViewById<WebView>(R.id.webview_confirmation).loadUrl("http://127.0.0.1:$closedPort/fail") }

        val result = failed(runBlocking { withTimeout(15_000) { session.await() } })
        assertEquals(SessionFailure.NETWORK, result.failure)
        assertFalse(onMain { session.canConfirm() })
    }

    @Test
    fun navigationInsideReturnValueCollectionFailsTheSession() {
        val server = httpServer { request ->
            when (request.path) {
                "/start" -> TestResponse.html("""
                    <html><head><title>Before</title></head><body><script>
                    window.result = {get value() {
                        history.pushState({}, '', '/changed');
                        return 'old page result';
                    }};
                    </script></body></html>
                """.trimIndent())
                else -> notFound()
            }
        }
        val session = startSession(spec(server.url("/start"), headless = false, returnVariable = "result.value"))
        val activity = waitForConfirmationActivity(20_000)!!
        assertTrue(awaitCondition(15_000) { onMain { session.canConfirm() } })
        onMain { pressConfirm(activity) }

        val result = failed(runBlocking { withTimeout(15_000) { session.await() } })
        assertEquals(SessionFailure.NETWORK, result.failure)
        assertTrue(result.detail.orEmpty().contains("during collection"))
    }

    @Test
    fun customJsHistoryAndHashChangesKeepTheSameDocumentConfirmable() {
        val server = httpServer {
            TestResponse.html("<title>Same document</title><p id='marker'>original</p>")
                .copy(statusCode = 201, reasonPhrase = "Created")
        }
        val session = startSession(spec(
            server.url("/start"), headless = false, returnVariable = "runs",
            customJs = """
                window.runs = (window.runs || 0) + 1;
                history.pushState({}, '', '/step');
                history.replaceState({}, '', '/final');
                location.hash = 'marker';
                document.querySelector('#marker').textContent = 'changed';
            """.trimIndent()
        ))
        val activity = waitForConfirmationActivity(20_000)!!
        assertTrue(awaitCondition(15_000) {
            onMain { session.canConfirm() && session.confirmation()?.page?.url == server.url("/final#marker") }
        })
        assertTrue(readConfirmationUi(activity).checkEnabled)
        onMain { pressConfirm(activity) }

        val outputs = completed(runBlocking { withTimeout(15_000) { session.await() } })
        assertEquals(server.url("/final#marker"), outputs["final_url"])
        assertEquals(1L, outputs["return_value"])
        assertEquals(201, outputs["status_code"])
        assertTrue((outputs["response_body"] as String).contains(">changed</p>"))
        assertEquals(listOf("/start"), server.requests.filter { it.path != "/favicon.ico" }.map { it.path })
    }

    @Test
    fun pageHistoryChangeBeforeLoadCompleteStillAllowsConfirmation() {
        val server = httpServer { request ->
            when (request.path) {
                "/start" -> TestResponse.html("""
                    <title>Before load</title>
                    <script>history.replaceState({}, '', '/renamed');</script>
                    <img src='/slow'>
                """.trimIndent())
                "/slow" -> TestResponse(204, "No Content", delayMs = 400)
                else -> notFound()
            }
        }
        val session = startSession(spec(server.url("/start"), headless = false))
        val activity = waitForConfirmationActivity(20_000)!!
        assertTrue(awaitCondition(15_000) {
            onMain { session.confirmation()?.page?.url == server.url("/renamed") }
        })
        onMain { pressConfirm(activity) }

        val outputs = completed(runBlocking { withTimeout(15_000) { session.await() } })
        assertEquals(server.url("/renamed"), outputs["final_url"])
        assertEquals(200, outputs["status_code"])
    }

    @Test
    fun staleToolbarConfirmationIsRejectedAndCanBeRetried() {
        val server = httpServer { request ->
            when (request.path) {
                "/start" -> TestResponse.html("<title>First</title><p>old document</p>")
                "/next" -> TestResponse.html("<title>Second</title><p>new document</p>")
                else -> notFound()
            }
        }
        val session = startSession(spec(server.url("/start"), headless = false))
        val activity = waitForConfirmationActivity(20_000)!!
        assertTrue(awaitCondition(15_000) { onMain { session.canConfirm() } })
        val old = onMain { checkNotNull(session.confirmation()) }
        onMain { activity.findViewById<WebView>(R.id.webview_confirmation).loadUrl(server.url("/next")) }
        assertTrue(awaitCondition(15_000) {
            onMain { session.confirmation()?.page?.url == server.url("/next") }
        })
        onMain {
            val current = checkNotNull(session.confirmation())
            // Deliver the old toolbar state just before the click. Rejection must refresh
            // the toolbar and leave the new document available for a second click.
            activity.onPageStateChanged(old.page.url, "First", old)
            pressConfirm(activity)
            assertEquals(current, session.confirmation())
            assertFalse(session.deferred.isCompleted)
            pressConfirm(activity)
        }
        val outputs = completed(runBlocking { withTimeout(15_000) { session.await() } })
        assertEquals(server.url("/next"), outputs["final_url"])
        assertTrue((outputs["response_body"] as String).contains("new document"))
    }

    @Test
    fun accessKeyAndForwardedAuthorizationAreRedactedInBothOutputs() {
        val names = listOf("X-Access-Key", "x-FoRwArDeD-AuThOrIzAtIoN")
        val server = httpServer {
            TestResponse.html("<title>Header output</title>").copy(headers =
                listOf("Content-Type" to "text/html", "X-Trace" to "visible") + names.map { it to "response-sample" }
            )
        }
        val outputs = completed(runHeadless(spec(server.url("/page"), headers = names.associateWith { "request-sample" })))
        val request = server.requests.first { it.path == "/page" }
        names.forEach { assertEquals("request-sample", request.header(it)) }
        for (field in listOf("request_headers", "response_headers")) {
            val headers = (outputs[field] as Map<*, *>).entries.associate { it.key.toString().lowercase() to it.value }
            names.forEach { assertEquals("[redacted]", headers[it.lowercase()]) }
            assertTrue(headers.values.none { it == "request-sample" || it == "response-sample" })
        }
    }

    @Test
    fun cancellingASessionReleasesIt() {
        val server = httpServer { _ ->
            TestResponse.html("<html><body>hang</body></html>").copy(delayMs = 10_000)
        }
        val session = startSession(spec(server.url("/hang")))
        assertTrue(
            "server never received the relay request",
            awaitCondition(10_000) { server.requests.any { it.path == "/hang" } }
        )

        session.cancel()
        val outcome = runBlocking { withTimeout(10_000) { session.await() } }
        val failed = failed(outcome)
        assertEquals(SessionFailure.CANCELLED, failed.failure)
        assertTrue(
            "session was not released",
            awaitCondition(10_000) {
                WebViewSessionManager.activeSessions().none { it === session }
            }
        )
    }

    private fun spec(
        url: String,
        headless: Boolean = true,
        headers: Map<String, String> = emptyMap(),
        method: String = "GET",
        body: String = "",
        returnVariable: String? = null,
        customJs: String = ""
    ): WebViewRequestSpec {
        val result = WebViewRequestSpec.parse(
            url = url,
            method = method,
            headers = headers,
            body = body,
            customJs = customJs,
            returnVariable = returnVariable,
            headless = headless,
            timeoutSeconds = 60
        )
        return (result as SpecResult.Valid).spec
    }

    private fun runHeadless(spec: WebViewRequestSpec, timeoutMs: Long = 60_000): SessionOutcome {
        val session = startSession(spec)
        return try {
            runBlocking { withTimeout(timeoutMs) { session.await() } }
        } finally {
            session.cancel()
            awaitCondition(10_000) {
                WebViewSessionManager.activeSessions().none { it === session }
            }
        }
    }

    private fun startSession(spec: WebViewRequestSpec): WebViewSession {
        val session = WebViewSession(UUID.randomUUID().toString(), spec, appContext)
        WebViewSessionManager.register(session)
        startedSessions.add(session)
        session.start()
        return session
    }

    private fun completed(outcome: SessionOutcome): Map<String, Any?> {
        assertTrue("expected completion, got $outcome", outcome is SessionOutcome.Completed)
        return (outcome as SessionOutcome.Completed).outputs
    }

    private fun failed(outcome: SessionOutcome): SessionOutcome.Failed {
        assertTrue("expected failure, got $outcome", outcome is SessionOutcome.Failed)
        return outcome as SessionOutcome.Failed
    }

    private fun notFound() = TestResponse(
        404,
        "Not Found",
        listOf("Content-Type" to "text/plain"),
        "not found".toByteArray()
    )

    private fun httpServer(router: ((RecordedRequest) -> TestResponse)? = null): TestHttpServer {
        val server = TestHttpServer()
        if (router != null) server.router = router
        openResources.add(server)
        return server
    }

    private fun httpsServer(): TestHttpsServer = TestHttpsServer().also { openResources.add(it) }

    private fun clearCookies() {
        val latch = CountDownLatch(1)
        onMain {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies { latch.countDown() }
            cookieManager.flush()
        }
        latch.await(5, TimeUnit.SECONDS)
    }

    private data class ConfirmationUi(
        val title: String?,
        val subtitle: String?,
        val checkEnabled: Boolean,
        val insecureWarning: Int
    )

    private fun pressConfirm(activity: WebViewConfirmationActivity) {
        val toolbar = activity.findViewById<MaterialToolbar>(R.id.toolbar_webview_confirmation)
        assertTrue(toolbar.menu.performIdentifierAction(R.id.action_webview_check, 0))
    }

    private fun readConfirmationUi(activity: Activity): ConfirmationUi = onMain {
        val toolbar = activity.findViewById<MaterialToolbar>(R.id.toolbar_webview_confirmation)
        val warning = activity.findViewById<View>(R.id.text_webview_insecure_warning)
        val menuItem = toolbar.menu.findItem(R.id.action_webview_check)
        ConfirmationUi(
            title = toolbar.title?.toString(),
            subtitle = toolbar.subtitle?.toString(),
            checkEnabled = menuItem?.isEnabled == true,
            insecureWarning = warning.visibility
        )
    }

    private fun waitForConfirmationActivity(timeoutMs: Long): WebViewConfirmationActivity? {
        val found = AtomicReference<WebViewConfirmationActivity?>()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            onMain {
                found.set(
                    ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<WebViewConfirmationActivity>()
                        .firstOrNull()
                )
            }
            found.get()?.let { return it }
            Thread.sleep(100)
        }
        return null
    }

    private fun <T> onMain(block: () -> T): T {
        val result = AtomicReference<T>()
        val error = AtomicReference<Throwable>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            try {
                result.set(block())
            } catch (t: Throwable) {
                error.set(t)
            }
        }
        error.get()?.let { throw it }
        return result.get()
    }

    private fun awaitCondition(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(100)
        }
        return condition()
    }
}
