package com.chaomixian.vflow.core.workflow.module.network.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewInputValidatorTest {

    private fun magic(name: String): String = "{" + "{" + name + "}" + "}"

    private fun named(name: String): String = "[" + "[" + name + "]" + "]"

    @Test
    fun `pure magic variable url skips static uri validation`() {
        assertNull(WebViewInputValidator.validate(magic("step1.url"), null, null))
        assertNull(WebViewInputValidator.validate(named("targetUrl"), null, null))
    }

    @Test
    fun `mixed variable url skips static uri validation`() {
        assertNull(
            WebViewInputValidator.validate("https://example.com/" + magic("step1.path"), null, null)
        )
        assertNull(
            WebViewInputValidator.validate(magic("step1.url") + "/a", null, null)
        )
    }

    @Test
    fun `dictionary variable headers skip json validation`() {
        assertNull(
            WebViewInputValidator.validate("https://example.com", null, magic("headers_dict"))
        )
        assertNull(
            WebViewInputValidator.validate("https://example.com", null, named("headers_dict"))
        )
    }

    @Test
    fun `pure literals are still validated strictly`() {
        assertEquals(WebViewInputIssue.EmptyUrl, WebViewInputValidator.validate("", null, null))
        assertEquals(
            WebViewInputIssue.InvalidUrl,
            WebViewInputValidator.validate("javascript:alert(1)", null, null)
        )
        assertEquals(
            WebViewInputIssue.InvalidReturnVariable("alert(1)"),
            WebViewInputValidator.validate("https://example.com", "alert(1)", null)
        )
        assertTrue(
            WebViewInputValidator.validate("https://example.com", null, "{not json")
                is WebViewInputIssue.InvalidHeaders
        )
        assertTrue(
            WebViewInputValidator.validate(
                "https://example.com",
                null,
                mapOf("Bad:Name" to "x")
            ) is WebViewInputIssue.InvalidHeaders
        )
    }

    @Test
    fun `valid literal inputs pass`() {
        assertNull(
            WebViewInputValidator.validate(
                "https://example.com/a",
                "result.items",
                """{"Authorization":"Bearer x"}"""
            )
        )
    }
}
