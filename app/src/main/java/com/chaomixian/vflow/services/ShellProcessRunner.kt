package com.chaomixian.vflow.services

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

internal class ShellProcessRunner(
    private val maxOutputBytes: Int,
    private val timeoutMillis: Long = SHELL_TIMEOUT_SECONDS * 1000,
    private val terminationGraceMillis: Long = 0
) {
    fun run(
        start: () -> Process,
        writeInput: ((OutputStream) -> Unit)? = null
    ): ShellProcessResult {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val process = start()
        val capture = OutputCapture(maxOutputBytes)
        val stdout = process.inputStream
        val stderr = process.errorStream
        val stdin = process.outputStream
        val completion = ExecutorCompletionService<Unit>(ioExecutor)
        val tasks = mutableListOf<Future<Unit>>()
        var exitCode: Int? = null
        var timedOut = false
        try {
            tasks += completion.submit(Callable { stdout.use { capture.drain(it, capture.stdout) } })
            tasks += completion.submit(Callable { stderr.use { capture.drain(it, capture.stderr) } })
            if (writeInput != null) tasks += completion.submit(Callable { writeInput(stdin) })
            for (ignored in tasks.indices) {
                val remaining = deadline - System.nanoTime()
                val finished = completion.poll(remaining.coerceAtLeast(0), TimeUnit.NANOSECONDS)
                if (finished == null) {
                    timedOut = true
                    break
                }
                finished.get()
            }
            if (!timedOut) {
                val remaining = deadline - System.nanoTime()
                timedOut = !process.waitFor(remaining.coerceAtLeast(0), TimeUnit.NANOSECONDS)
            }
            if (!process.isAlive) exitCode = process.exitValue()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } finally {
            if (timedOut || exitCode == null) {
                try {
                    terminate(process, if (timedOut) terminationGraceMillis else 0)
                } finally {
                    tasks.forEach { it.cancel(true) }
                }
            } else {
                runCatching { stdin.close() }
            }
        }
        val failure = if (timedOut) "Shell command timed out after $timeoutMillis ms" else null
        return capture.result(exitCode ?: -1, failure)
    }

    private fun terminate(process: Process, graceMillis: Long) {
        // Process destruction can close streams synchronously. Keep blocked pipe closes off the caller.
        ioExecutor.execute {
            try {
                if (graceMillis > 0) process.waitFor(graceMillis, TimeUnit.MILLISECONDS)
            } finally {
                process.destroyForcibly()
            }
        }
        process.waitFor(graceMillis + 1_000, TimeUnit.MILLISECONDS)
    }

    private class OutputCapture(private val maxOutputBytes: Int) {
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        private var remaining = maxOutputBytes
        private var limitExceeded = false

        fun drain(input: InputStream, output: ByteArrayOutputStream) {
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (!Thread.currentThread().isInterrupted) {
                val count = input.read(buffer)
                if (count < 0) return
                append(output, buffer, count)
            }
        }

        @Synchronized
        private fun append(output: ByteArrayOutputStream, buffer: ByteArray, count: Int) {
            val captured = minOf(count, remaining)
            output.write(buffer, 0, captured)
            remaining -= captured
            if (captured < count) limitExceeded = true
        }

        @Synchronized
        fun result(exitCode: Int, failure: String?): ShellProcessResult {
            val outputFailure = if (limitExceeded) "Shell output exceeded $maxOutputBytes bytes" else null
            return ShellProcessResult(
                stdout.toString(Charsets.UTF_8.name()),
                stderr.toString(Charsets.UTF_8.name()),
                exitCode,
                listOfNotNull(failure, outputFailure).joinToString(". ").ifEmpty { null }
            )
        }
    }

    private companion object {
        val ioExecutor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "vFlow shell I/O").apply { isDaemon = true }
        }
    }
}

private const val SHELL_TIMEOUT_SECONDS = 60L

internal fun androidShellProcessRunner(maxOutputBytes: Int) = ShellProcessRunner(
    maxOutputBytes = maxOutputBytes,
    terminationGraceMillis = 3_000
)

// Android's Process.destroyForcibly() can send SIGTERM only, and the su client can have
// a different UID from the command. Run the watchdog with the command's privileges.
internal fun supervisedShellCommand(vararg command: String): List<String> = listOf(
    "/system/bin/toybox", "timeout", "--foreground", "--preserve-status", "-k", "1",
    (SHELL_TIMEOUT_SECONDS + 1).toString(), "/system/bin/toybox", "setsid", "sh", "-c",
    SHELL_SUPERVISOR, "sh"
) + command

private val SHELL_SUPERVISOR = """
    trap 'kill -KILL -- -${'$'}${'$'}' TERM
    exec 3<&0
    "${'$'}@" <&3 3<&- &
    exec 3<&-
    wait "${'$'}!"
""".trimIndent()

internal data class ShellProcessResult(
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val failure: String? = null
) {
    fun asRootResult(): ShellManager.ShellCommandResult {
        if (failure != null) return failedResult("Error: $failure")
        if (exitCode == 0) {
            return ShellManager.ShellCommandResult(if (stdout.isEmpty()) "Success" else stdout.trim(), exitCode, true)
        }
        val message = stderr.ifBlank { stdout.ifBlank { "Exit code $exitCode" } }
        return ShellManager.ShellCommandResult("Error: ${message.trim()}", exitCode, false)
    }

    fun asShizukuResult(): ShellManager.ShellCommandResult {
        if (failure != null) return failedResult("Error: $failure")
        val output = stdout.toShizukuOutput()
        val error = stderr.toShizukuOutput()
        return if (exitCode == 0) {
            ShellManager.ShellCommandResult(output.ifEmpty { "Command executed successfully" }, exitCode, true)
        } else {
            val message = error.ifEmpty { "Command failed with no error message" }
            ShellManager.ShellCommandResult("Error (code $exitCode): $message", exitCode, false)
        }
    }

    private fun failedResult(message: String): ShellManager.ShellCommandResult {
        val output = buildString {
            append(message)
            if (stdout.isNotEmpty()) append("\nstdout:\n").append(stdout)
            if (stderr.isNotEmpty()) append("\nstderr:\n").append(stderr)
        }
        return ShellManager.ShellCommandResult(output, exitCode, false)
    }

    private fun String.toShizukuOutput(): String = reader().buffered().useLines { lines ->
        lines.dropWhile { it.isEmpty() }.joinToString("\n")
    }
}
