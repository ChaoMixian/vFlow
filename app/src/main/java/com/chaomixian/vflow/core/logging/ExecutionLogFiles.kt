package com.chaomixian.vflow.core.logging

import com.chaomixian.vflow.core.utils.StorageManager
import java.io.File
import java.io.IOException
import java.io.PrintWriter
import java.io.Writer

internal class ExecutionLogFiles(private val externalDir: File, private val internalDir: () -> File?) {

    class OpenLog(
        val file: File,
        val reference: String,
        val writer: PrintWriter,
        private val boundedWriter: BoundedLogWriter
    ) {
        fun appendLine(line: String) {
            boundedWriter.appendLine(line)
        }
    }

    fun open(fileName: String): OpenLog? =
        openIn(externalDir, fileName, fileName)
            ?: getInternalDirectory()?.let { openIn(it, fileName, "$INTERNAL_PREFIX$fileName") }

    fun resolve(reference: String): File? {
        val isInternal = reference.startsWith(INTERNAL_PREFIX)
        val fileName = reference.removePrefix(INTERNAL_PREFIX)
        if (!fileName.startsWith(LOG_FILE_PREFIX) || '/' in fileName || '\\' in fileName) return null
        val directory = if (isInternal) getInternalDirectory() ?: return null else externalDir
        return File(directory, fileName)
    }

    private fun getInternalDirectory(): File? = try {
        internalDir()
    } catch (_: SecurityException) {
        null
    }

    private fun openIn(directory: File, fileName: String, reference: String): OpenLog? {
        val dir = StorageManager.getOrCreateDirectory(directory) ?: return null
        val file = File(dir, fileName)
        return try {
            val bounded = BoundedLogWriter(file)
            OpenLog(file, reference, PrintWriter(bounded, true), bounded)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    companion object {
        const val LOG_FILE_PREFIX = "exec_"
        const val MAX_LOG_BYTES = 1024 * 1024
        const val TRUNCATION_MARKER = "……（日志超过 1 MiB，后续内容已截断）"
        private const val INTERNAL_PREFIX = "internal/"
    }
}

/**
 * 将单次执行日志限制在 [maxBytes] 个 UTF-8 字节内。
 * 超出后写入一次截断标记，并丢弃后续所有内容。
 */
internal class BoundedLogWriter(
    file: File,
    private val maxBytes: Int = ExecutionLogFiles.MAX_LOG_BYTES,
    private val marker: String = ExecutionLogFiles.TRUNCATION_MARKER
) : Writer() {
    private val out = file.bufferedWriter(Charsets.UTF_8)
    private var bytesWritten = 0L
    private var lastCharWritten = '\u0000'
    private var truncated = false

    fun appendLine(line: String) {
        try {
            synchronized(lock) {
                if (truncated) return
                val needed = utf8Length(line, 0, line.length) + 1
                if (bytesWritten + needed > maxBytes) {
                    appendMarker()
                    return
                }
                out.write(line)
                out.write('\n'.code)
                bytesWritten += needed
                lastCharWritten = '\n'
                out.flush()
            }
        } catch (_: IOException) {
        }
    }

    override fun write(cbuf: CharArray, off: Int, len: Int) {
        if (len <= 0) return
        writeBounded(String(cbuf, off, len))
    }

    override fun write(str: String, off: Int, len: Int) {
        if (len <= 0) return
        writeBounded(str.substring(off, off + len))
    }

    override fun flush() {
        synchronized(lock) { out.flush() }
    }

    override fun close() {
        synchronized(lock) { out.close() }
    }

    private fun writeBounded(text: String) {
        synchronized(lock) {
            if (truncated || text.isEmpty()) return

            val remaining = maxBytes - bytesWritten
            if (remaining <= 0L) {
                appendMarker()
                return
            }

            val needed = utf8Length(text, 0, text.length)
            if (needed <= remaining) {
                out.write(text)
                bytesWritten += needed
                lastCharWritten = text[text.length - 1]
                return
            }

            var fitEnd = fitEnd(text, 0, text.length, remaining)
            val lastNewline = text.lastIndexOf('\n', startIndex = fitEnd - 1)
            if (lastNewline >= 0) fitEnd = lastNewline + 1
            if (fitEnd > 0) {
                val prefix = text.substring(0, fitEnd)
                out.write(prefix)
                bytesWritten += utf8Length(prefix, 0, prefix.length)
                lastCharWritten = prefix[prefix.length - 1]
            }
            appendMarker()
        }
    }

    private fun appendMarker() {
        if (lastCharWritten != '\n') out.write('\n'.code)
        out.write(marker)
        out.write('\n'.code)
        out.flush()
        truncated = true
    }

    private fun fitEnd(text: String, start: Int, end: Int, maxBytes: Long): Int {
        var bytes = 0L
        var index = start
        while (index < end) {
            val codePoint = Character.codePointAt(text, index)
            val charCount = Character.charCount(codePoint)
            val charBytes = when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            if (bytes + charBytes > maxBytes) break
            bytes += charBytes
            index += charCount
        }
        return index
    }

    private fun utf8Length(text: String, start: Int, end: Int): Long {
        var bytes = 0L
        var index = start
        while (index < end) {
            val codePoint = Character.codePointAt(text, index)
            bytes += when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            index += Character.charCount(codePoint)
        }
        return bytes
    }
}
