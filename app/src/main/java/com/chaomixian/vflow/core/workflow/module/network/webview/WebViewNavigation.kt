package com.chaomixian.vflow.core.workflow.module.network.webview

/** Main-thread state for completion, confirmation and collection. */
internal class WebViewNavigation {
    data class Page(val generation: Long, val url: String)

    private var generation = 0L
    private var documentGeneration = 0L
    var current: Page? = null
        private set
    private var committed = false
    private var failed = false
    private var pending = false
    private var ready: Page? = null
    var collecting: Page? = null
        private set

    fun start(url: String): Page = Page(++generation, url).also {
        current = it
        documentGeneration = it.generation
        ready = null
        committed = false
        failed = false
        pending = false
    }

    fun requestStarted() {
        pending = true
        ready = null
        committed = false
    }

    fun commit(url: String): Boolean {
        if (current?.url != url || failed) return false
        committed = true
        pending = false
        return true
    }

    fun finishCandidate(url: String, visibleUrl: String?): Page? =
        current?.takeIf { !failed && ready == null && it.url == url && url == visibleUrl }

    fun canVerify(page: Page, visibleUrl: String?): Boolean = committed && ready == null &&
        isCurrent(page, visibleUrl)

    fun markReady(page: Page, visibleUrl: String?): Boolean {
        if (!canVerify(page, visibleUrl)) return false
        ready = page
        return true
    }

    fun sameDocumentUrlChanged(url: String) {
        val page = current ?: return
        if (page.url == url) return
        current = Page(++generation, url)
        ready = current.takeIf { ready == page }
    }

    fun fail(url: String): Boolean {
        if (current?.url != url) return false
        failed = true
        ready = null
        return true
    }

    fun canConfirm(visibleUrl: String?): Boolean = collecting == null &&
        ready?.let { isCurrent(it, visibleUrl) } == true

    fun beginCollection(visibleUrl: String?): Page? = ready?.takeIf { canConfirm(visibleUrl) }
        ?.also { collecting = it }

    fun isCurrentDocument(page: Page, visibleUrl: String?): Boolean =
        !failed && !pending && page.generation == documentGeneration && current != null && current?.url == visibleUrl

    fun isCurrent(page: Page, visibleUrl: String?): Boolean =
        !failed && !pending && current == page && page.url == visibleUrl
}
