package com.chaomixian.vflow.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CoreLogFilesTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `external log directory is preferred when writable`() {
        val external = temp.newFolder("external")
        val fallback = temp.newFolder("fallback")

        val location = resolveCoreLogLocation(external, fallback) { true }

        assertEquals(external, location?.directory)
        assertFalse(location?.isFallback ?: true)
    }

    @Test
    fun `unwritable external directory falls back to the app external directory`() {
        val external = temp.newFolder("external")
        val fallback = temp.newFolder("fallback")

        val location = resolveCoreLogLocation(external, fallback) { it == fallback }

        assertEquals(fallback, location?.directory)
        assertTrue(location?.isFallback ?: false)
    }

    @Test
    fun `no usable directory is reported instead of failing later`() {
        val external = temp.newFolder("external")
        val fallback = temp.newFolder("fallback")

        assertNull(resolveCoreLogLocation(external, fallback) { false })
        assertNull(resolveCoreLogLocation(external, null) { false })
    }

    @Test
    fun `write probe rejects files and missing directories it cannot create`() {
        assertTrue(CoreLogFiles.isDirectoryUsable(temp.newFolder("usable")))
        assertFalse(CoreLogFiles.isDirectoryUsable(temp.newFile("not-a-directory")))

        val blocker = temp.newFile("blocker")
        assertFalse(CoreLogFiles.isDirectoryUsable(File(blocker, "logs")))
    }
}
