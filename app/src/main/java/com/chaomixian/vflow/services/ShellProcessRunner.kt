package com.chaomixian.vflow.services

import com.chaomixian.vflow.shell.ShellProcessResult
import com.chaomixian.vflow.shell.ShellProcessRunner

private const val SHELL_TIMEOUT_SECONDS = 60L

internal fun androidShellProcessRunner() = ShellProcessRunner(
    maxOutputBytes = 4 * 1024 * 1024,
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

internal fun ShellProcessResult.asRootResult(): ShellManager.ShellCommandResult {
    if (failure != null) return failedResult("Error: $failure")
    if (exitCode == 0) {
        return ShellManager.ShellCommandResult(if (stdout.isEmpty()) "Success" else stdout.trim(), exitCode, true)
    }
    val message = stderr.ifBlank { stdout.ifBlank { "Exit code $exitCode" } }
    return ShellManager.ShellCommandResult("Error: ${message.trim()}", exitCode, false)
}

internal fun ShellProcessResult.asShizukuResult(): ShellManager.ShellCommandResult {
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

private fun ShellProcessResult.failedResult(message: String): ShellManager.ShellCommandResult {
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
