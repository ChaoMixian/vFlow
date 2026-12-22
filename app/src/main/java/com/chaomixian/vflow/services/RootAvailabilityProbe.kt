package com.chaomixian.vflow.services

import com.chaomixian.vflow.shell.ShellProcessResult
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Root 可用性探测失败的粗略分类，仅用于限频日志和测试，不参与权限判断。
 */
internal enum class RootFailureKind {
    SU_NOT_EXECUTABLE,
    SU_NOT_FOUND,
    TIMED_OUT,
    NON_ZERO_EXIT,
    UNKNOWN
}

internal data class RootProbeResult(
    val available: Boolean,
    val failure: RootFailureKind? = null,
    val exitCode: Int? = null,
    val detail: String? = null
)

/**
 * 将 shell 执行结果转换为 root 可用性结果。
 */
internal fun classifyRootProbeResult(result: ShellProcessResult): RootProbeResult {
    if (result.failure != null) {
        return RootProbeResult(
            available = false,
            failure = RootFailureKind.TIMED_OUT,
            exitCode = result.exitCode,
            detail = result.failure
        )
    }
    if (result.exitCode != 0) {
        return RootProbeResult(
            available = false,
            failure = RootFailureKind.NON_ZERO_EXIT,
            exitCode = result.exitCode,
            detail = result.stderr.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() }
        )
    }
    return RootProbeResult(available = true)
}

/**
 * 将启动 root shell 时抛出的异常归类，避免把完整调用栈写进日志。
 */
internal fun classifyRootProbeError(error: Throwable): RootProbeResult {
    val kind = when {
        error is FileNotFoundException -> RootFailureKind.SU_NOT_FOUND
        error is IOException -> {
            val message = error.chainMessages()
            when {
                message.contains("error=13", ignoreCase = true) ||
                    message.contains("Permission denied", ignoreCase = true) ->
                    RootFailureKind.SU_NOT_EXECUTABLE
                message.contains("No such file", ignoreCase = true) ||
                    message.contains("ENOENT", ignoreCase = true) ->
                    RootFailureKind.SU_NOT_FOUND
                else -> RootFailureKind.UNKNOWN
            }
        }
        else -> RootFailureKind.UNKNOWN
    }
    return RootProbeResult(
        available = false,
        failure = kind,
        detail = conciseErrorDetail(error)
    )
}

internal fun describeRootProbeFailure(result: RootProbeResult): String {
    return when (result.failure) {
        RootFailureKind.SU_NOT_EXECUTABLE -> "su is not executable by this app (error=13, Permission denied)"
        RootFailureKind.SU_NOT_FOUND -> "su binary not found"
        RootFailureKind.TIMED_OUT -> "probe timed out${result.detail?.let { ": $it" }.orEmpty()}"
        RootFailureKind.NON_ZERO_EXIT -> "su exited with code ${result.exitCode ?: -1}"
        RootFailureKind.UNKNOWN, null -> result.detail ?: "unknown failure"
    }
}

private fun Throwable.chainMessages(): String {
    val messages = mutableListOf<String>()
    var current: Throwable? = this
    while (current != null && messages.size < 8) {
        current.message?.let(messages::add)
        if (current.cause === current) break
        current = current.cause
    }
    return messages.joinToString(" | ")
}

private fun conciseErrorDetail(error: Throwable): String {
    var current: Throwable = error
    while (current.cause != null && current.cause !== current) {
        current = current.cause!!
    }
    return (current.message ?: current.javaClass.simpleName)
        .lineSequence()
        .firstOrNull()
        .orEmpty()
        .take(200)
}

/**
 * 缓存 root 可用性结果并决定失败日志是否需要输出。
 *
 * 线程安全；时钟以纳秒为单位注入，便于 JVM 回归测试。
 */
internal class RootAvailabilityCache(
    private val ttlNanos: Long,
    private val clockNanos: () -> Long = System::nanoTime
) {
    private var available: Boolean? = null
    private var recordedAtNanos: Long = 0L
    private var lastLoggedFailure: RootFailureKind? = null

    @Synchronized
    fun cachedValue(): Boolean? = available

    @Synchronized
    fun cachedFreshValue(): Boolean? {
        val value = available ?: return null
        return if (isFreshLocked()) value else null
    }

    /**
     * 记录一次探测结果。
     * @return true 表示这次失败需要写入日志；同一失败原因重复出现时返回 false。
     */
    @Synchronized
    fun record(result: RootProbeResult): Boolean {
        available = result.available
        recordedAtNanos = clockNanos()
        if (result.available) {
            lastLoggedFailure = null
            return false
        }
        val kind = result.failure ?: RootFailureKind.UNKNOWN
        val shouldLog = kind != lastLoggedFailure
        lastLoggedFailure = kind
        return shouldLog
    }

    @Synchronized
    fun isFresh(): Boolean = available != null && isFreshLocked()

    private fun isFreshLocked(): Boolean {
        return clockNanos() - recordedAtNanos < ttlNanos
    }
}
