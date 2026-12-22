package com.chaomixian.vflow.services

import com.chaomixian.vflow.shell.ShellProcessResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ShellProcessResultExtensionsTest {
    @Test
    fun keepsLegacySuccessAndExitFailureFormatting() {
        val output = ShellProcessResult("\n\r\n  a\r\n\r\nb  \n", "ignored", 0)
        val empty = ShellProcessResult("", "ignored", 0)
        val missingStderr = ShellProcessResult("fallback output\n", "", 3)

        assertEquals("a\r\n\r\nb", output.asRootResult().output)
        assertEquals("  a\n\nb  ", output.asShizukuResult().output)
        assertEquals("Success", empty.asRootResult().output)
        assertEquals("Command executed successfully", empty.asShizukuResult().output)
        assertEquals("Error: fallback output", missingStderr.asRootResult().output)
        assertEquals("Error (code 3): Command failed with no error message", missingStderr.asShizukuResult().output)
        assertEquals("a\n", ShellProcessResult("a\n\r", "", 0).asShizukuResult().output)
    }

    @Test
    fun formatsNonZeroExitWithStderrAndStdoutFallbacks() {
        val stderrResult = ShellProcessResult("ignored\n", "\nproblem\r\n\r\ndetail\n", 23)
        val stdoutResult = ShellProcessResult("fallback output\n", "", 3)

        assertEquals("Error: problem\r\n\r\ndetail", stderrResult.asRootResult().output)
        assertEquals("Error (code 23): problem\n\ndetail", stderrResult.asShizukuResult().output)
        assertEquals("Error: fallback output", stdoutResult.asRootResult().output)
        assertEquals("Error (code 3): Command failed with no error message", stdoutResult.asShizukuResult().output)
    }

    @Test
    fun formatsRunnerFailuresWithCapturedStreams() {
        val result = ShellProcessResult(
            stdout = "partial output",
            stderr = "partial error",
            exitCode = -1,
            failure = "Shell command timed out after 300 ms"
        )

        val root = result.asRootResult()
        val shizuku = result.asShizukuResult()

        assertEquals(
            "Error: Shell command timed out after 300 ms\nstdout:\npartial output\nstderr:\npartial error",
            root.output
        )
        assertEquals(
            "Error: Shell command timed out after 300 ms\nstdout:\npartial output\nstderr:\npartial error",
            shizuku.output
        )
        assertEquals(-1, root.exitCode)
        assertEquals(-1, shizuku.exitCode)
        assertFalse(root.success)
        assertFalse(shizuku.success)
    }

    @Test
    fun carriesBase64FileContentWithoutChangingTheText() {
        val binary = ByteArray(2 * 1024 * 1024) { (it * 17).toByte() }
        val encoder = Base64.getMimeEncoder(76, byteArrayOf('\n'.code.toByte()))
        val base64 = encoder.encodeToString(binary)
        val result = ShellProcessResult("$base64\n", "", 0)

        assertEquals(base64, result.asRootResult().output)
        assertEquals(base64, result.asShizukuResult().output)
        assertTrue(binary.contentEquals(Base64.getMimeDecoder().decode(result.asShizukuResult().output)))
        assertNull(result.failure)
    }

    @Test
    fun androidRunnerReportsOutputAboveTheSharedLimit() {
        val process = PipedProcess()
        val prefix = "a".repeat(4 * 1024 * 1024)
        thread(isDaemon = true) {
            process.stdout.write(prefix.toByteArray())
            process.stdout.write('b'.code)
            process.finish(7)
        }

        val result = androidShellProcessRunner().run({ process })
        val shizuku = result.asShizukuResult()

        assertEquals(prefix, result.stdout)
        assertEquals(7, shizuku.exitCode)
        assertFalse(shizuku.success)
        assertEquals("Error: Shell output exceeded 4194304 bytes\nstdout:\n$prefix", shizuku.output)
    }

    private class PipedProcess : Process() {
        private val stdoutPipe = PipedInputStream(1024)
        private val stderrPipe = PipedInputStream(1024)
        private val exited = CountDownLatch(1)
        private var code = 0

        val stdout = PipedOutputStream(stdoutPipe)
        val stderr = PipedOutputStream(stderrPipe)

        override fun getOutputStream() = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = stdoutPipe
        override fun getErrorStream(): InputStream = stderrPipe

        override fun waitFor(): Int {
            exited.await()
            return code
        }

        override fun waitFor(timeout: Long, unit: TimeUnit) = exited.await(timeout, unit)

        override fun exitValue(): Int {
            if (exited.count != 0L) throw IllegalThreadStateException("Process still running")
            return code
        }

        override fun isAlive() = exited.count != 0L

        override fun destroy() {
            finish(137)
        }

        fun finish(exitCode: Int) {
            stdout.close()
            stderr.close()
            code = exitCode
            exited.countDown()
        }
    }
}
