package com.chaomixian.vflow.api.server

import com.chaomixian.vflow.api.model.ExecutionLogsResponse
import com.chaomixian.vflow.api.model.LogEntry
import com.chaomixian.vflow.api.model.LogLevel
import java.util.Calendar

/**
 * 把执行器写入的非结构化日志文本投影为 API 日志条目。
 *
 * 执行器每行格式为 `[HH:mm:ss.SSS] D/Tag: message`；时间只有时分秒，因此以执行
 * 开始时间所在日期为锚点补齐日期。堆栈、分隔行等没有级别前缀的行仍保留，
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
                    val timestamp = resolveTimestamp(
                        startedAt = startedAt,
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

    private fun resolveTimestamp(
        startedAt: Long,
        hour: Int,
        minute: Int,
        second: Int,
        millis: Int
    ): Long {
        val calendar = Calendar.getInstance().apply {
            timeInMillis = startedAt
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, second)
            set(Calendar.MILLISECOND, millis)
        }
        val candidate = calendar.timeInMillis
        return when {
            candidate - startedAt > HALF_DAY_MILLIS -> candidate - 24L * 60 * 60 * 1000
            startedAt - candidate > HALF_DAY_MILLIS -> candidate + 24L * 60 * 60 * 1000
            else -> candidate
        }
    }
}
