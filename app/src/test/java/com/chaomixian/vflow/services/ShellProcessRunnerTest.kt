package com.chaomixian.vflow.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ShellProcessRunnerTest {
    private val runner = androidShellProcessRunner()

    @Test
    fun drainsBothPipesWhenTheProducerCannotCloseEitherPipeUntilBothHaveBeenWritten() {
        val process = PipedProcess()
        val stdout = "stdout\n".repeat(20_000)
        val stderr = "stderr\n".repeat(20_000)
        thread(isDaemon = true) {
            val errorWriter = thread(isDaemon = true) { process.stderr.write(stderr.toByteArray()) }
            process.stdout.write(stdout.toByteArray())
            errorWriter.join()
            process.finish(0)
        }

        val result = runner.run({ process })

        assertEquals(stdout, result.stdout)
        assertEquals(stderr, result.stderr)
        assertEquals(0, result.exitCode)
        assertNull(result.failure)
    }

    @Test
    fun continuesReadingStdoutWhenStderrClosesFirstAndPreservesTheExitCode() {
        val process = PipedProcess()
        val stdout = "  ready\n".repeat(20_000)
        thread(isDaemon = true) {
            process.stderr.write("\nproblem\r\n\r\ndetail\n".toByteArray())
            process.stderr.close()
            process.stdout.write(stdout.toByteArray())
            process.finish(23)
        }

        val result = runner.run({ process })

        assertEquals(stdout, result.stdout)
        assertEquals("\nproblem\r\n\r\ndetail\n", result.stderr)
        assertEquals(23, result.exitCode)
        assertNull(result.failure)
        assertEquals("Error: problem\r\n\r\ndetail", result.asRootResult().output)
        assertEquals("Error (code 23): problem\n\ndetail", result.asShizukuResult().output)
    }

    @Test
    fun timeoutRetainsPartialOutputAndReapsTheProcess() {
        val process = PipedProcess()
        process.stdout.write("partial output".toByteArray())
        process.stderr.write("partial error".toByteArray())

        val result = ShellProcessRunner(timeoutMillis = 300, maxOutputBytes = 1024).run({ process })

        assertEquals("partial output", result.stdout)
        assertEquals("partial error", result.stderr)
        assertEquals(-1, result.exitCode)
        assertTrue(result.failure.orEmpty().contains("timed out"))
        assertTrue(process.terminated)
        assertFalse(process.isAlive)
    }

    @Test
    fun timesOutEvenWhenBothPipesHaveClosed() {
        val process = PipedProcess()
        process.stdout.close()
        process.stderr.close()

        val result = ShellProcessRunner(timeoutMillis = 100, maxOutputBytes = 1024).run({ process })

        assertEquals(-1, result.exitCode)
        assertTrue(result.failure.orEmpty().contains("timed out"))
        assertTrue(process.terminated)
        assertFalse(process.isAlive)
    }

    @Test
    fun retainsTheLimitAndDrainsTheRemainderToPreserveNaturalExitCode() {
        val process = PipedProcess()
        thread(isDaemon = true) {
            process.stdout.write(ByteArray(256 * 1024) { 'a'.code.toByte() })
            process.finish(19)
        }

        val result = ShellProcessRunner(timeoutMillis = 2_000, maxOutputBytes = 1024).run({ process })

        assertEquals("a".repeat(1024), result.stdout)
        assertEquals(19, result.exitCode)
        assertTrue(result.failure.orEmpty().contains("1024 bytes"))
        assertFalse(result.asRootResult().success)
        assertFalse(result.asShizukuResult().success)
        assertTrue(result.asRootResult().output.endsWith("\nstdout:\n${result.stdout}"))
        assertFalse(process.terminated)
    }

    @Test
    fun appliesTheOutputLimitAcrossBothStreamsAndKeepsAnExitCodeOfZero() {
        val process = PipedProcess()
        process.stdout.write("first".toByteArray())
        process.stderr.write("second".toByteArray())
        process.finish(0)

        val result = ShellProcessRunner(timeoutMillis = 2_000, maxOutputBytes = 8).run({ process })

        assertEquals(8, result.stdout.length + result.stderr.length)
        assertTrue("first".startsWith(result.stdout))
        assertTrue("second".startsWith(result.stderr))
        assertEquals(0, result.exitCode)
        assertFalse(result.asRootResult().success)
        assertFalse(result.asShizukuResult().success)
    }

    @Test
    fun countsRawBytesAndAllowsOutputExactlyAtTheLimit() {
        val process = PipedProcess()
        val binary = byteArrayOf(0, 0xff.toByte(), 'a'.code.toByte())
        process.stdout.write(binary)
        process.stderr.write("é".toByteArray())
        process.finish(0)

        val result = ShellProcessRunner(timeoutMillis = 2_000, maxOutputBytes = 5).run({ process })

        assertEquals(binary.toString(Charsets.UTF_8), result.stdout)
        assertEquals("é", result.stderr)
        assertNull(result.failure)
    }

    @Test
    fun usesTheSameDeadlineWhenTheStdinWriterIsBlocked() {
        val process = PipedProcess()
        val writing = CountDownLatch(1)
        val writerDone = CountDownLatch(1)

        val result = ShellProcessRunner(timeoutMillis = 300, maxOutputBytes = 1024).run({ process }) {
            writing.countDown()
            try {
                CountDownLatch(1).await()
            } finally {
                writerDone.countDown()
            }
        }

        assertEquals(0L, writing.count)
        assertTrue(writerDone.await(1, TimeUnit.SECONDS))
        assertTrue(result.failure.orEmpty().contains("timed out"))
        assertFalse(process.isAlive)
    }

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
    fun carriesBase64FileContentAndLargeFileDigestWithoutChangingTheText() {
        val binary = ByteArray(2 * 1024 * 1024) { (it * 17).toByte() }
        val encoder = Base64.getMimeEncoder(76, byteArrayOf('\n'.code.toByte()))
        val base64 = encoder.encodeToString(binary)
        val digest = MessageDigest.getInstance("SHA-256").digest(binary).joinToString("") { "%02x".format(it) }
        val process = PipedProcess()
        thread(isDaemon = true) {
            process.stdout.write("$base64\n".toByteArray())
            process.stderr.write("$digest  large-file\n".toByteArray())
            process.finish(0)
        }

        val result = runner.run({ process })

        assertEquals(base64, result.asRootResult().output)
        assertEquals(base64, result.asShizukuResult().output)
        assertTrue(binary.contentEquals(Base64.getMimeDecoder().decode(result.asShizukuResult().output)))
        assertEquals("$digest  large-file\n", result.stderr)
        assertNull(result.failure)
    }

    @Test
    fun reportsOutputAboveTheSharedLimitAndRetainsItsPrefix() {
        val process = PipedProcess()
        val prefix = "a".repeat(4 * 1024 * 1024)
        thread(isDaemon = true) {
            process.stdout.write(prefix.toByteArray())
            process.stdout.write('b'.code)
            process.finish(7)
        }

        val result = runner.run({ process })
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
        private val stdin = ByteArrayOutputStream()
        private var code = 0

        val stdout = PipedOutputStream(stdoutPipe)
        val stderr = PipedOutputStream(stderrPipe)
        var terminated = false
            private set

        override fun getOutputStream() = stdin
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
            terminated = true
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
