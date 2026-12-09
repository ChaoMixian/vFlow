package com.chaomixian.vflow.core.logging

import com.chaomixian.vflow.core.utils.StorageManager
import java.io.File
import java.io.IOException
import java.io.PrintWriter

internal class ExecutionLogFiles(private val externalDir: File, private val internalDir: () -> File?) {

    class OpenLog(val file: File, val reference: String, val writer: PrintWriter) {
        fun appendLine(line: String) {
            writer.println(line)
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
            OpenLog(file, reference, PrintWriter(file.bufferedWriter(), true))
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    companion object {
        const val LOG_FILE_PREFIX = "exec_"
        private const val INTERNAL_PREFIX = "internal/"
    }
}
