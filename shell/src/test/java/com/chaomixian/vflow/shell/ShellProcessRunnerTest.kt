package com.chaomixian.vflow.shell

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

        val result = ShellProcessRunner(maxOutputBytes = 4 * 1024 * 1024).run({ process })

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

        val result = ShellProcessRunner(maxOutputBytes = 4 * 1024 * 1024).run({ process })

        assertEquals(stdout, result.stdout)
        assertEquals("\nproblem\r\n\r\ndetail\n", result.stderr)
        assertEquals(23, result.exitCode)
        assertNull(result.failure)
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
        assertTrue(result.failure.orEmpty().contains("8 bytes"))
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
    fun writesInputToProcessStdin() {
        val process = PipedProcess()
        process.stdout.close()
        process.stderr.close()

        val result = ShellProcessRunner(timeoutMillis = 2_000, maxOutputBytes = 1024).run({ process }) { stdin ->
            stdin.write("echo hello\n".toByteArray())
            stdin.flush()
            process.finish(0)
        }

        assertEquals("echo hello\n", process.stdin.toString(Charsets.UTF_8.name()))
        assertEquals(0, result.exitCode)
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

        val result = ShellProcessRunner(maxOutputBytes = 4 * 1024 * 1024).run({ process })

        assertEquals("$base64\n", result.stdout)
        assertEquals("$digest  large-file\n", result.stderr)
        assertTrue(binary.contentEquals(Base64.getMimeDecoder().decode(result.stdout)))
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

        val result = ShellProcessRunner(maxOutputBytes = 4 * 1024 * 1024).run({ process })

        assertEquals(prefix, result.stdout)
        assertEquals(7, result.exitCode)
        assertEquals(
            "Shell output exceeded 4194304 bytes",
            result.failure
        )
    }

    private class PipedProcess : Process() {
        private val stdoutPipe = PipedInputStream(1024)
        private val stderrPipe = PipedInputStream(1024)
        private val exited = CountDownLatch(1)
        private var code = 0

        val stdin = ByteArrayOutputStream()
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
