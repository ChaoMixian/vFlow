package com.chaomixian.vflow.core.logging

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

class DebugLogExportTest {
    @get:Rule val files = TemporaryFolder()

    @Test
    fun `export preserves the format and the full shell log beyond the preview limit`() = runBlocking {
        val shellFile = files.newFile()
        val shellLogs = "a".repeat(DEFAULT_BUFFER_SIZE - 1) + "🚀日志\r\n".repeat(40_000) + "end"
        shellFile.writeText(shellLogs)
        val output = ByteArrayOutputStream()

        val result = exportDebugLogs(Unit, { output }) { writer ->
            writeDebugLogs(writer, "device info\n", listOf("first", "second"), shellFile)
        }

        assertEquals(Unit, result?.getOrThrow())
        val expected = "device info\nfirst\nsecond\n\n========== Shell Script Logs ==========\n$shellLogs"
        assertArrayEquals(expected.toByteArray(), output.toByteArray())
    }

    @Test
    fun `export preserves the missing shell log message`() = runBlocking {
        val shellFile = files.root.resolve("missing.log")
        val output = ByteArrayOutputStream()

        val result = exportDebugLogs(Unit, { output }) { writer ->
            writeDebugLogs(writer, "device info\n", emptyList(), shellFile)
        }

        assertEquals(Unit, result?.getOrThrow())
        assertEquals("device info\n\n\n[Shell logs not found at ${shellFile.absolutePath}]\n", output.toString("UTF-8"))
    }

    @Test
    fun `canceling the document picker skips export`() = runBlocking {
        val result = exportDebugLogs<String>(null, { error("Unexpected open") }) {
            error("Unexpected write")
        }

        assertNull(result)
    }

    @Test
    fun `a provider returning no stream reports a failure`() = runBlocking {
        val result = exportDebugLogs(Unit, { null }) { error("Unexpected write") }

        assertTrue(result?.exceptionOrNull() is IOException)
    }

    @Test
    fun `a write failure is returned and closes the stream`() = runBlocking {
        val failure = IOException("disk full")
        var closed = false
        val output = object : OutputStream() {
            override fun write(value: Int) { throw failure }
            override fun close() { closed = true }
        }

        val result = exportDebugLogs(Unit, { output }) { writer ->
            writer.write("log")
        }

        assertSame(failure, result?.exceptionOrNull())
        assertTrue(closed)
    }

    @Test
    fun `cancellation propagates and closes an open stream`() = runBlocking {
        var closed = false
        val output = object : ByteArrayOutputStream() {
            override fun close() { closed = true }
        }

        try {
            exportDebugLogs(Unit, { output }) { throw CancellationException("export canceled") }
            fail("Expected cancellation")
        } catch (e: CancellationException) {
            assertEquals("export canceled", e.message)
        }
        assertTrue(closed)
    }
}
