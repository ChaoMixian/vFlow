package com.chaomixian.vflow.core.logging

import java.io.File
import java.io.RandomAccessFile

private const val MAX_LOG_TAIL_BYTES = 256 * 1024

internal data class LogTail(val text: String, val truncated: Boolean)

internal fun File.readLogTail(): LogTail = RandomAccessFile(this, "r").use { input ->
    val length = input.length()
    val start = (length - MAX_LOG_TAIL_BYTES).coerceAtLeast(0L)
    val bytes = ByteArray((length - start).toInt())
    input.seek(start)
    input.readFully(bytes)

    val truncated = start > 0L
    var first = 0
    // At most three bytes can belong to a UTF-8 character that starts before the tail.
    while (truncated && first < 3 && (bytes[first].toInt() and 0xC0) == 0x80) {
        first++
    }
    LogTail(String(bytes, first, bytes.size - first, Charsets.UTF_8), truncated)
}
