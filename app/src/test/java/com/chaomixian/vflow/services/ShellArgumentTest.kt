package com.chaomixian.vflow.services

import org.junit.Assert.assertEquals
import org.junit.Test

class ShellArgumentTest {

    @Test
    fun shellQuote_wrapsEmptyAndPlainValues() {
        assertEquals("''", shellQuote(""))
        assertEquals("'directory with spaces'", shellQuote("directory with spaces"))
    }

    @Test
    fun shellQuote_escapesSingleQuotesAndKeepsOtherCharacters() {
        val value = "it's \"quoted\"\n\\\$value"

        assertEquals("'it'\\''s \"quoted\"\n\\\$value'", shellQuote(value))
    }
}
