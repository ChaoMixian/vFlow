package com.chaomixian.vflow.services

/**
 * 一次交互 UI 启动最终落到哪一层。
 */
internal enum class LaunchDecision {
    DIRECT_VISIBLE,
    SHIZUKU_VISIBLE,
    NOTIFICATION_FALLBACK
}

internal data class LaunchOutcome(
    val decision: LaunchDecision,
    val directStartFailed: Boolean,
    val shizukuAttempted: Boolean,
    val shizukuSucceeded: Boolean,
    val notificationPosted: Boolean
)

/**
 * 只描述“是否继续回退”的纯判定，便于在没有 Android 环境时单测。
 */
internal object LaunchFallbackPolicy {
    fun shouldFallbackAfterDirect(visible: Boolean, startFailed: Boolean): Boolean {
        return startFailed || !visible
    }

    fun shouldPostNotification(visible: Boolean): Boolean {
        return !visible
    }
}

/**
 * 验证式的三层启动序列：直接启动 -> Shizuku -> 通知。
 *
 * 直接启动返回后不会立刻结束，而是等待 [visibleProbe] 报告目标 UI 已可见。
 * 只有可见信号超时或启动抛异常时才允许进入下一层；每层回退前都会再次探测，
 * 避免后台静默失败被误判为成功，也避免已经在显示时重复弹 UI。
 *
 * 该类不依赖 Android API，[visibleProbe]、时钟与 sleep 均可注入，测试无需真实 Activity。
 */
internal class UiLaunchCoordinator(
    private val visibleProbe: (Long) -> Boolean,
    private val nowMs: () -> Long,
    private val sleepMs: suspend (Long) -> Unit,
    private val directVisibleTimeoutMs: Long = 1_800L,
    private val fallbackVisibleTimeoutMs: Long = 1_800L,
    private val pollIntervalMs: Long = 50L,
    private val log: (String) -> Unit = {}
) {
    suspend fun launch(
        token: Long,
        directStart: () -> Unit,
        shizukuStart: suspend () -> Boolean,
        postNotification: () -> Unit
    ): LaunchOutcome {
        val startedAtMs = nowMs()
        var directStartFailed = false

        log("attempt=direct")
        try {
            directStart()
        } catch (e: Exception) {
            directStartFailed = true
            log("attempt=direct result=exception error=${e.javaClass.simpleName}")
        }

        val directVisible = !directStartFailed && awaitVisible(token, directVisibleTimeoutMs)
        if (!LaunchFallbackPolicy.shouldFallbackAfterDirect(directVisible, directStartFailed)) {
            log("attempt=direct visible=true elapsedMs=${nowMs() - startedAtMs} fallback=none")
            return LaunchOutcome(
                decision = LaunchDecision.DIRECT_VISIBLE,
                directStartFailed = false,
                shizukuAttempted = false,
                shizukuSucceeded = false,
                notificationPosted = false
            )
        }

        log(
            "attempt=direct visible=false startFailed=$directStartFailed " +
                "elapsedMs=${nowMs() - startedAtMs} fallback=shizuku"
        )
        if (visibleProbe(token)) {
            log("attempt=direct visible=true source=boundary fallback=cancelled")
            return LaunchOutcome(
                decision = LaunchDecision.DIRECT_VISIBLE,
                directStartFailed = directStartFailed,
                shizukuAttempted = false,
                shizukuSucceeded = false,
                notificationPosted = false
            )
        }

        log("attempt=shizuku")
        val shizukuSucceeded = try {
            shizukuStart()
        } catch (e: Exception) {
            log("attempt=shizuku result=exception error=${e.javaClass.simpleName}")
            false
        }

        if (shizukuSucceeded) {
            val shizukuVisible = awaitVisible(token, fallbackVisibleTimeoutMs)
            if (shizukuVisible) {
                log("attempt=shizuku visible=true elapsedMs=${nowMs() - startedAtMs} fallback=none")
                return LaunchOutcome(
                    decision = LaunchDecision.SHIZUKU_VISIBLE,
                    directStartFailed = directStartFailed,
                    shizukuAttempted = true,
                    shizukuSucceeded = true,
                    notificationPosted = false
                )
            }
            log("attempt=shizuku visible=false elapsedMs=${nowMs() - startedAtMs} fallback=notification")
        } else {
            log("attempt=shizuku result=failure visible=false fallback=notification")
        }

        if (!LaunchFallbackPolicy.shouldPostNotification(visible = visibleProbe(token))) {
            log("attempt=shizuku visible=true source=boundary fallback=cancelled")
            return LaunchOutcome(
                decision = LaunchDecision.SHIZUKU_VISIBLE,
                directStartFailed = directStartFailed,
                shizukuAttempted = true,
                shizukuSucceeded = shizukuSucceeded,
                notificationPosted = false
            )
        }

        postNotification()
        log("attempt=notification posted=true")
        return LaunchOutcome(
            decision = LaunchDecision.NOTIFICATION_FALLBACK,
            directStartFailed = directStartFailed,
            shizukuAttempted = true,
            shizukuSucceeded = shizukuSucceeded,
            notificationPosted = true
        )
    }

    private suspend fun awaitVisible(token: Long, timeoutMs: Long): Boolean {
        val deadlineMs = nowMs() + timeoutMs
        val intervalMs = pollIntervalMs.coerceAtLeast(1L)
        while (true) {
            if (visibleProbe(token)) return true
            val remainingMs = deadlineMs - nowMs()
            if (remainingMs <= 0L) return visibleProbe(token)
            sleepMs(remainingMs.coerceAtMost(intervalMs))
        }
    }
}
