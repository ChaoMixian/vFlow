package com.chaomixian.vflow.api.server

import com.chaomixian.vflow.api.model.ExecutionLogsResponse
import com.chaomixian.vflow.api.model.LogEntry
import com.chaomixian.vflow.api.model.LogLevel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 把执行器写入的非结构化日志文本投影为 API 日志条目。
 *
 * 执行器每行格式为 `[HH:mm:ss.SSS] D/Tag: message`；时间只有时分秒，因此以执行
 * 开始时间（startedAt）所在日期为锚点补齐日期，并按日志顺序在跨零点时进位到次日。
 * 不依赖运行当天。堆栈、分隔行等没有级别前缀的行仍保留，
 * 级别按 [LogLevel.INFO] 返回，但内部保留“未知级别”，过滤时不会丢弃。
 */
internal object ExecutionLogProjection {
    private const val MAX_ENTRIES = 5_000
    private const val MAX_LIMIT = 1_000
    private const val TRUNCATION_MARKER = "……（内容过长，仅显示末尾部分）"
    private const val HALF_DAY_MILLIS = 12L * 60 * 60 * 1000

    private val structuredLine = Regex(
        """^\[(\d{2}):(\d{2}):(\d{2})\.(\d{3})]\s+([VDIWEF])/([^:]+):\s?(.*)$"""
    )

    private data class ParsedLine(
        val timestamp: Long,
        val level: LogLevel?,
        val stepIndex: Int?,
        val moduleId: String?,
        val message: String
    )

    fun project(
        text: String,
        startedAt: Long,
        level: LogLevel?,
        stepIndex: Int?,
        limit: Int,
        offset: Int
    ): ExecutionLogsResponse {
        val safeLimit = limit.coerceIn(0, MAX_LIMIT)
        val safeOffset = offset.coerceAtLeast(0)
        val entries = parse(text, startedAt)
            .filter { entry ->
                (level == null || entry.level == null || entry.level == level) &&
                    (stepIndex == null || entry.stepIndex == null || entry.stepIndex == stepIndex)
            }
        val page = entries.drop(safeOffset).take(safeLimit).map {
            LogEntry(
                timestamp = it.timestamp,
                level = it.level ?: LogLevel.INFO,
                stepIndex = it.stepIndex,
                moduleId = it.moduleId,
                message = it.message
            )
        }
        return ExecutionLogsResponse(
            logs = page,
            total = entries.size,
            limit = safeLimit,
            offset = safeOffset
        )
    }

    private fun parse(text: String, startedAt: Long): List<ParsedLine> {
        if (text.isEmpty()) return emptyList()

        val resolver = TimestampResolver(startedAt)
        var lastTimestamp = startedAt
        return text.lineSequence()
            .take(MAX_ENTRIES)
            .filterNot { it.isBlank() || it == TRUNCATION_MARKER }
            .map { line ->
                val match = structuredLine.matchEntire(line)
                if (match == null) {
                    ParsedLine(
                        timestamp = lastTimestamp,
                        level = null,
                        stepIndex = null,
                        moduleId = null,
                        message = line
                    )
                } else {
                    val timestamp = resolver.resolve(
                        hour = match.groupValues[1].toInt(),
                        minute = match.groupValues[2].toInt(),
                        second = match.groupValues[3].toInt(),
                        millis = match.groupValues[4].toInt()
                    )
                    lastTimestamp = timestamp
                    ParsedLine(
                        timestamp = timestamp,
                        level = parseLevel(match.groupValues[5]),
                        stepIndex = null,
                        moduleId = null,
                        message = match.groupValues[7]
                    )
                }
            }
            .toList()
    }

    private fun parseLevel(letter: String): LogLevel? = when (letter) {
        "V", "D", "I" -> LogLevel.INFO
        "W" -> LogLevel.WARNING
        "E", "F" -> LogLevel.ERROR
        else -> null
    }

    /**
     * 以执行开始时间所在日期为锚点，把只有时分秒的日志时间补全为绝对时间戳。
     *
     * 同一次执行内的结构化日志按时间顺序递增；当补全结果落在上一次时间之前超过
     * 半天时，视为跨过零点，进位到次日。这样既不会依赖运行当天，也不会因执行
     * 超过半天而把当天日志误判为前一天。
     */
    private class TimestampResolver(
        startedAt: Long,
        private val zone: ZoneId = ZoneId.systemDefault()
    ) {
        private var lastTimestamp = startedAt

        fun resolve(hour: Int, minute: Int, second: Int, millis: Int): Long {
            var date = Instant.ofEpochMilli(lastTimestamp).atZone(zone).toLocalDate()
            var candidate = timestampAt(date, hour, minute, second, millis)
            while (lastTimestamp - candidate > HALF_DAY_MILLIS) {
                date = date.plusDays(1)
                candidate = timestampAt(date, hour, minute, second, millis)
            }
            lastTimestamp = candidate
            return candidate
        }

        private fun timestampAt(
            date: LocalDate,
            hour: Int,
            minute: Int,
            second: Int,
            millis: Int
        ): Long = date.atTime(hour, minute, second, millis * 1_000_000)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
    }
}
