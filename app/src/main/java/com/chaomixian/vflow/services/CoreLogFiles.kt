package com.chaomixian.vflow.services

import android.content.Context
import com.chaomixian.vflow.core.utils.StorageManager
import java.io.File

internal object CoreLogFiles {
    const val SERVER_LOG_FILE_NAME = "server_process.log"

    fun resolveLocation(context: Context): CoreLogLocation? = resolveCoreLogLocation(
        externalDir = StorageManager.logsDir,
        appExternalDir = runCatching { context.getExternalFilesDir("logs") }.getOrNull(),
        isUsable = ::isDirectoryUsable
    )

    fun serverLogFile(context: Context): File? =
        resolveLocation(context)?.let { File(it.directory, SERVER_LOG_FILE_NAME) }

    internal fun isDirectoryUsable(directory: File): Boolean = try {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            false
        } else {
            File.createTempFile(".vflow-write-probe-", ".tmp", directory).delete()
        }
    } catch (_: Exception) {
        false
    }
}
