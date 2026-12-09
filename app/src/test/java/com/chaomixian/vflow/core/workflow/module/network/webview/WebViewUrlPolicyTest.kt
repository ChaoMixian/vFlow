package com.chaomixian.vflow.core.workflow.module.network.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewUrlPolicyTest {

    @Test
    fun `only http and https with a host are allowed`() {
        assertTrue(WebViewUrlPolicy.isAllowedNavigation("https://example.com/a"))
        assertTrue(WebViewUrlPolicy.isAllowedNavigation("http://example.com"))
        assertFalse(WebViewUrlPolicy.isAllowedNavigation("file:///data/local/tmp/x"))
        assertFalse(WebViewUrlPolicy.isAllowedNavigation("content://com.example/x"))
        assertFalse(WebViewUrlPolicy.isAllowedNavigation("intent://scan/#Intent;end"))
        assertFalse(WebViewUrlPolicy.isAllowedNavigation("javascript:alert(1)"))
        assertFalse(WebViewUrlPolicy.isAllowedNavigation("https://"))
        assertNull(WebViewUrlPolicy.originOf(null))
    }

    @Test
    fun `same origin compares scheme host and effective port`() {
        assertTrue(WebViewUrlPolicy.isSameOrigin("https://a.test/x", "https://a.test/y"))
        assertTrue(WebViewUrlPolicy.isSameOrigin("https://a.test:443/x", "https://a.test/y"))
        assertTrue(WebViewUrlPolicy.isSameOrigin("http://a.test:80/x", "http://a.test/y"))
        assertFalse(WebViewUrlPolicy.isSameOrigin("http://a.test/x", "https://a.test/x"))
        assertFalse(WebViewUrlPolicy.isSameOrigin("https://a.test:8443/x", "https://a.test/x"))
        assertFalse(WebViewUrlPolicy.isSameOrigin("https://a.test/x", "https://b.test/x"))
    }

    @Test
    fun `log urls drop userinfo query and fragment`() {
        assertEquals(
            "https://example.com:8443/path",
            WebViewUrlPolicy.sanitizeForLog(
                "https://user:" + "pw" + "@example.com:8443/path?token=secret#fragment"
            )
        )
        assertEquals(
            "https://example.com/",
            WebViewUrlPolicy.sanitizeForLog("https://example.com/?q=1")
        )
        assertEquals("[invalid-url]", WebViewUrlPolicy.sanitizeForLog("not a url"))
    }

    @Test
    fun `display urls keep query but drop userinfo and fragment`() {
        assertEquals(
            "https://example.com/a?b=1",
            WebViewUrlPolicy.sanitizeForDisplay(
                "https://user:" + "pw" + "@example.com/a?b=1#f"
            )
        )
    }

    @Test
    fun `cross origin headers drop credentials and custom sensitive headers`() {
        val headers = linkedMapOf(
            "Authorization" to "Bearer secret",
            "Proxy-Authorization" to "Basic x",
            "Cookie" to "sid=1",
            "X-Api-Key" to "key",
            "X-Auth-Token" to "token",
            "Accept" to "text/html",
            "Content-Type" to "application/json",
            "Host" to "evil.test"
        )

        val crossOrigin = WebViewUrlPolicy.filterUserHeaders(headers, crossOrigin = true)
        assertEquals(setOf("Accept", "Content-Type"), crossOrigin.keys)
        assertFalse(crossOrigin.containsKey("Authorization"))
        assertFalse(crossOrigin.containsKey("Cookie"))
        assertFalse(crossOrigin.containsKey("X-Api-Key"))
        assertFalse(crossOrigin.containsKey("Host"))

        val sameOrigin = WebViewUrlPolicy.filterUserHeaders(headers, crossOrigin = false)
        assertEquals("Bearer secret", sameOrigin["Authorization"])
        assertEquals("sid=1", sameOrigin["Cookie"])
        assertEquals("key", sameOrigin["X-Api-Key"])
        assertFalse(sameOrigin.containsKey("Host"))
    }
}
