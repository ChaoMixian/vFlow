// 文件: test/java/com/chaomixian/vflow/ui/webview/WebViewUiLogicTest.kt
// 描述: 确认界面展示规则的纯逻辑单元测试。
//
// File: test/java/com/chaomixian/vflow/ui/webview/WebViewUiLogicTest.kt
// Description: Pure-logic unit tests for the confirmation screen's
//      presentation rules.

package com.chaomixian.vflow.ui.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewUiLogicTest {

    @Test
    fun `title always shows the real url not the page title`() {
        assertEquals("https://example.com/a", WebViewUiLogic.displayUrl("https://example.com/a"))
        assertEquals("", WebViewUiLogic.displayUrl(null))
    }

    @Test
    fun `userinfo and fragments are removed from the displayed url`() {
        val url = "https://user:" + "pw" + "@example.com:8443/a?b=1#frag"
        assertEquals(
            "https://example.com:8443/a?b=1",
            WebViewUiLogic.displayUrl(url)
        )
    }

    @Test
    fun `page title is only a bounded subtitle`() {
        assertEquals("My Page", WebViewUiLogic.pageSubtitle("  My Page  "))
        assertEquals("", WebViewUiLogic.pageSubtitle(null))
        assertEquals(81, WebViewUiLogic.pageSubtitle("x".repeat(200)).length)
    }

    @Test
    fun `https detection drives the insecure warning`() {
        assertFalse(WebViewUiLogic.isHttps("http://example.com"))
        assertTrue(WebViewUiLogic.isHttps("https://example.com"))
        assertFalse(WebViewUiLogic.isHttps("file:///data/local/tmp/x"))
    }

    @Test
    fun `confirmation requires a finished page and an inactive relay chain`() {
        assertFalse(WebViewUiLogic.canConfirm(pageFinished = false, relayChainActive = false))
        assertFalse(WebViewUiLogic.canConfirm(pageFinished = true, relayChainActive = true))
        assertTrue(WebViewUiLogic.canConfirm(pageFinished = true, relayChainActive = false))
    }
}
