package com.chaomixian.vflow.core.module

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleRegistryDuplicateTest {
    @Test
    fun `duplicate ids are reported once`() {
        assertEquals(listOf("a"), duplicateIds(listOf("a", "b", "a")))
        assertEquals(listOf("a", "b"), duplicateIds(listOf("a", "b", "a", "b", "b")))
    }

    @Test
    fun `unique ids report no duplicates`() {
        assertTrue(duplicateIds(listOf("a", "b", "c")).isEmpty())
        assertTrue(duplicateIds(emptyList()).isEmpty())
    }
}
