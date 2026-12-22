package com.chaomixian.vflow.keepalive

/**
 * App↔Core 双向保活共用的重试节奏策略。
 *
 * [attempt] 表示已经连续失败的次数（从 0 开始）。前 10 次失败保持快速重试，
 * 之后进入低频重试；策略没有“放弃”分支，避免瞬时故障把保活永久关闭。
 */
object KeepAliveRetryPolicy {
    const val FAST_RETRY_ATTEMPTS = 10
    const val FAST_RETRY_INTERVAL_MS = 30_000L
    const val SLOW_RETRY_INTERVAL_MS = 300_000L

    fun nextDelay(attempt: Int): Long {
        val normalizedAttempt = attempt.coerceAtLeast(0)
        return if (normalizedAttempt < FAST_RETRY_ATTEMPTS) {
            FAST_RETRY_INTERVAL_MS
        } else {
            SLOW_RETRY_INTERVAL_MS
        }
    }
}
