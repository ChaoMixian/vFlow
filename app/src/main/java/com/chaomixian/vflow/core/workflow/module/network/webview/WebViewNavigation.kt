package com.chaomixian.vflow.core.workflow.module.network.webview

/** Main-thread state for completion, confirmation and collection. */
internal class WebViewNavigation {
    data class Page(val generation: Long, val documentGeneration: Long, val url: String)

    private var generation = 0L
    private var startedUrl: String? = null
    var current: Page? = null
        private set
    private var committed = false
    private var failed = false
    private var pending = false
    private var ready: Page? = null
    var collecting: Page? = null
        private set

    fun start(url: String): Page {
        val next = ++generation
        val page = Page(next, next, url)
        current = page
        startedUrl = url
        ready = null
        committed = false
        failed = false
        pending = false
        return page
    }

    fun requestStarted() {
        pending = true
        ready = null
        committed = false
    }

    fun commit(url: String): Boolean {
        if (!matchesDocumentUrl(url) || failed) return false
        committed = true
        pending = false
        return true
    }

    fun finishCandidate(url: String, visibleUrl: String?): Page? =
        current?.takeIf { !failed && ready == null && matchesDocumentUrl(url) && it.url == visibleUrl }

    fun canVerify(page: Page, visibleUrl: String?): Boolean = committed && ready == null &&
        isCurrentDocument(page) && current?.url == visibleUrl

    fun markReady(page: Page, visibleUrl: String?): Boolean {
        if (!canVerify(page, visibleUrl)) return false
        ready = current
        return true
    }

    fun sameDocumentUrlChanged(url: String) {
        val page = current ?: return
        if (page.url == url || pending || failed) return
        current = page.copy(generation = ++generation, url = url)
        ready = current.takeIf { ready == page }
    }

    fun fail(url: String): Boolean {
        if (current?.url != url) return false
        failed = true
        ready = null
        return true
    }

    fun confirmablePage(visibleUrl: String?): Page? =
        ready?.takeIf { collecting == null && isCurrent(it, visibleUrl) }

    fun beginCollection(expected: Page, visibleUrl: String?): Boolean {
        if (confirmablePage(visibleUrl) != expected) return false
        collecting = expected
        return true
    }

    fun isCurrentDocument(page: Page): Boolean =
        !failed && !pending && current?.documentGeneration == page.documentGeneration

    private fun matchesDocumentUrl(url: String): Boolean = current?.url == url || startedUrl == url

    fun isCurrent(page: Page, visibleUrl: String?): Boolean =
        !failed && !pending && current == page && page.url == visibleUrl
}
