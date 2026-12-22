package com.chaomixian.vflow.services.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CoreTransportSelectorTest {
    @Test
    fun `unset preference prefers unix then tcp`() {
        assertEquals(
            listOf(CoreTransport.UNIX, CoreTransport.TCP),
            CoreTransportSelector.transportOrder(null)
        )
    }

    @Test
    fun `explicit false keeps only tcp`() {
        assertEquals(
            listOf(CoreTransport.TCP),
            CoreTransportSelector.transportOrder(false)
        )
    }

    @Test
    fun `explicit true prefers unix then tcp`() {
        assertEquals(
            listOf(CoreTransport.UNIX, CoreTransport.TCP),
            CoreTransportSelector.transportOrder(true)
        )
    }

    @Test
    fun `production sources do not bypass the selector`() {
        val repoRoot = findRepoRoot()
        val appMain = File(repoRoot, "app/src/main/java")
        val selectorFile = File(
            appMain,
            "com/chaomixian/vflow/services/core/CoreTransportSelector.kt"
        )
        assertTrue("CoreTransportSelector.kt must exist: ${selectorFile.path}", selectorFile.isFile)

        val socketCall = Regex("(?<![A-Za-z])Socket\\s*\\(")
        val offenders = appMain.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.absoluteFile != selectorFile.absoluteFile }
            .filter { file ->
                val text = file.readText()
                text.contains("import java.net.Socket") ||
                    text.contains("import android.net.LocalSocket") ||
                    socketCall.containsMatchIn(text)
            }
            .map { it.relativeTo(repoRoot).invariantSeparatorsPath }
            .toList()

        assertTrue(
            "Production code outside CoreTransportSelector must not open Core sockets directly: $offenders",
            offenders.isEmpty()
        )
    }

    @Test
    fun `clipboard stream has no transport branch`() {
        val repoRoot = findRepoRoot()
        val bridge = File(
            repoRoot,
            "app/src/main/java/com/chaomixian/vflow/services/VFlowCoreBridge.kt"
        )
        assertTrue("VFlowCoreBridge.kt must exist", bridge.isFile)
        val text = bridge.readText()
        val start = text.indexOf("suspend fun streamClipboardEvents")
        val end = text.indexOf("private suspend fun bindStreamCancellation")
        assertTrue("streamClipboardEvents must be present", start >= 0)
        assertTrue("bindStreamCancellation must follow streamClipboardEvents", end > start)

        val body = text.substring(start, end)
        assertFalse(
            "streamClipboardEvents must not select transports itself:\n$body",
            body.contains("isUnixSocketEnabled")
        )
        assertFalse(
            "streamClipboardEvents must not open sockets directly:\n$body",
            body.contains("Socket(") || body.contains("LocalSocket")
        )
    }

    private fun findRepoRoot(): File {
        var directory: File? = File(".").absoluteFile
        while (directory != null) {
            if (File(directory, "settings.gradle.kts").isFile &&
                File(directory, "core/src/main").isDirectory &&
                File(directory, "app/src/main").isDirectory
            ) {
                return directory
            }
            directory = directory.parentFile
        }
        error("Unable to locate repository root from ${File(".").absolutePath}")
    }
}
