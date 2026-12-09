package com.chaomixian.vflow.core.workflow.module.network.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewNavigationTest {
    private val a = "https://example.test/a"
    private val b = "https://example.test/b"
    private val navigation = WebViewNavigation()

    @Test
    fun `old finish callback and verification cannot enable a newer URL`() {
        val old = navigation.start(a)
        navigation.commit(a)
        assertEquals(old, navigation.finishCandidate(a, a))
        val current = navigation.start(b)
        navigation.commit(b)

        assertNull(navigation.finishCandidate(a, b))
        assertFalse(navigation.markReady(old, b))
        assertNull(navigation.confirmablePage(b))
        assertTrue(navigation.markReady(current, b))
        assertEquals(current, navigation.confirmablePage(b))
    }

    @Test
    fun `a pending network navigation invalidates the preceding page before commit`() {
        val old = navigation.start(a)
        navigation.commit(a)
        assertTrue(navigation.markReady(old, a))
        navigation.requestStarted()

        assertNull(navigation.confirmablePage(a))
        assertFalse(navigation.markReady(old, a))
        assertFalse(navigation.isCurrent(old, a))
        val current = navigation.start(b)
        navigation.commit(b)
        assertTrue(navigation.markReady(current, b))
    }

    @Test
    fun `a document can commit when the network request follows page started`() {
        val page = navigation.start(a)
        navigation.requestStarted()
        assertEquals(page, navigation.finishCandidate(a, a))
        assertFalse(navigation.markReady(page, a))
        assertTrue(navigation.commit(a))
        assertTrue(navigation.markReady(page, a))
    }

    @Test
    fun `same URL reload requires the current generation to commit`() {
        val old = navigation.start(a)
        navigation.commit(a)
        val reloaded = navigation.start(a)
        assertFalse(navigation.markReady(reloaded, a))
        navigation.commit(a)
        assertFalse(navigation.markReady(old, a))
        assertTrue(navigation.markReady(reloaded, a))
    }

    @Test
    fun `failed main frame cannot become ready from a late finish`() {
        val page = navigation.start(a)
        navigation.commit(a)
        assertTrue(navigation.markReady(page, a))
        assertTrue(navigation.fail(a))
        assertNull(navigation.finishCandidate(a, a))
        assertFalse(navigation.markReady(page, a))
        assertNull(navigation.confirmablePage(a))
    }

    @Test
    fun `same-document URL change keeps document identity and refreshes the confirmation binding`() {
        val page = navigation.start(a)
        val fragment = "$a#details"
        navigation.sameDocumentUrlChanged(fragment)
        assertTrue(navigation.commit(a))
        assertTrue(navigation.markReady(page, fragment))

        val confirmable = navigation.confirmablePage(fragment)!!
        assertEquals(page.documentGeneration, confirmable.documentGeneration)
        assertFalse(navigation.isCurrent(page, fragment))
        assertTrue(navigation.isCurrentDocument(page))
        assertFalse(navigation.beginCollection(page, fragment))
        assertNull(navigation.collecting)
        assertTrue(navigation.beginCollection(confirmable, fragment))
    }

    @Test
    fun `stale confirmation after navigation is rejected and the current page can still be confirmed`() {
        val old = navigation.start(a)
        navigation.commit(a)
        assertTrue(navigation.markReady(old, a))
        val next = navigation.start(b)
        navigation.commit(b)
        assertTrue(navigation.markReady(next, b))

        assertFalse(navigation.beginCollection(old, b))
        assertNull(navigation.collecting)
        assertTrue(navigation.beginCollection(next, b))
    }

    @Test
    fun `collection is invalidated by a reload and by a same-document URL change`() {
        val page = navigation.start(a)
        navigation.commit(a)
        assertTrue(navigation.markReady(page, a))
        assertTrue(navigation.beginCollection(page, a))
        assertFalse(navigation.isCurrent(page, b))

        navigation.sameDocumentUrlChanged(b)
        navigation.sameDocumentUrlChanged(a)
        assertFalse(navigation.isCurrent(page, a))
        navigation.start(a)
        assertFalse(navigation.isCurrent(page, a))
        assertNull(navigation.confirmablePage(a))
    }
}
