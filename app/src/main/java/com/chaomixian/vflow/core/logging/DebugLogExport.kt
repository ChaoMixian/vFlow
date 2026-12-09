package com.chaomixian.vflow.core.logging

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.Writer

internal suspend fun <Destination : Any> exportDebugLogs(
    destination: Destination?,
    openOutputStream: (Destination) -> OutputStream?,
    writeLogs: suspend (Writer) -> Unit
): Result<Unit>? {
    if (destination == null) return null
    return withContext(Dispatchers.IO) {
        try {
            ensureActive()
            val output = openOutputStream(destination) ?: throw IOException("Failed to open output stream")
            output.bufferedWriter(Charsets.UTF_8).use { writer ->
                ensureActive()
                writeLogs(writer)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

internal suspend fun writeDebugLogs(writer: Writer, deviceInfo: String, appLogs: List<String>, shellFile: File) {
    val context = currentCoroutineContext()
    writer.write(deviceInfo)
    appLogs.forEachIndexed { index, entry ->
        context.ensureActive()
        if (index > 0) writer.write("\n")
        writer.write(entry)
    }

    val shellReader = try {
        if (shellFile.exists()) shellFile.reader(Charsets.UTF_8) else null
    } catch (e: Exception) {
        writer.write("\n[Error reading shell logs: ${e.message}]")
        return
    }

    if (shellReader == null) {
        writer.write("\n\n[Shell logs not found at ${shellFile.absolutePath}]\n")
        return
    }

    shellReader.use { reader ->
        writer.write("\n\n========== Shell Script Logs ==========\n")
        val buffer = CharArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            context.ensureActive()
            val count = reader.read(buffer)
            if (count == -1) break
            writer.write(buffer, 0, count)
        }
    }
}
