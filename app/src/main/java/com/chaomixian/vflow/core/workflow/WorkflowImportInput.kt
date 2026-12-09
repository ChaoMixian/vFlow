package com.chaomixian.vflow.core.workflow

import com.google.gson.JsonSyntaxException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

internal const val MAX_WORKFLOW_IMPORT_BYTES = 16 * 1024 * 1024

internal class WorkflowImportTooLarge : IOException()

/** Owns the stream and checks its actual byte count, including when the provider reports no size. */
internal fun WorkflowJsonImportParser.parseImportStream(
    input: InputStream,
    maxBytes: Int = MAX_WORKFLOW_IMPORT_BYTES,
    checkActive: () -> Unit = {}
): WorkflowJsonImportParser.ParsedImport {
    val output = ByteArrayOutputStream()
    input.use { stream ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (output.size() < maxBytes) {
            checkActive()
            val count = stream.read(buffer, 0, minOf(buffer.size, maxBytes - output.size()))
            if (count == -1) break
            output.write(buffer, 0, count)
        }
        checkActive()
        if (output.size() == maxBytes && stream.read() != -1) throw WorkflowImportTooLarge()
    }
    checkActive()
    val json = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(output.toByteArray())).toString()
    } catch (e: CharacterCodingException) {
        throw JsonSyntaxException("Invalid UTF-8", e)
    }
    return parse(json)
}
