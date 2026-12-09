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
        assertFalse(navigation.canConfirm(b))
        assertTrue(navigation.markReady(current, b))
        assertTrue(navigation.canConfirm(b))
    }

    @Test
    fun `a pending network navigation invalidates the preceding page before commit`() {
        val old = navigation.start(a)
        navigation.commit(a)
        assertTrue(navigation.markReady(old, a))
        navigation.requestStarted()

        assertFalse(navigation.canConfirm(a))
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
        assertFalse(navigation.canConfirm(a))
    }

    @Test
    fun `collection is invalidated by a reload and by a same-document URL change`() {
        val page = navigation.start(a)
        navigation.commit(a)
        assertTrue(navigation.markReady(page, a))
        assertEquals(page, navigation.beginCollection(a))
        assertFalse(navigation.isCurrent(page, b))

        navigation.sameDocumentUrlChanged(b)
        navigation.sameDocumentUrlChanged(a)
        assertFalse(navigation.isCurrent(page, a))
        navigation.start(a)
        assertFalse(navigation.isCurrent(page, a))
        assertFalse(navigation.canConfirm(a))
    }
}
