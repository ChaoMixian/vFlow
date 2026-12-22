package com.chaomixian.vflow.core.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ExecutionLogFilesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val fileName = "exec_42_123456.log"

    @Test
    fun prefersExternalStorageAndKeepsLegacyFileName() {
        val external = File(temp.root, "external/logs")
        val internal = File(temp.root, "internal/logs")
        val files = ExecutionLogFiles(external) { internal }

        val log = checkNotNull(files.open(fileName))
        log.writer.use { log.appendLine("external log") }

        assertEquals(fileName, log.reference)
        assertEquals(File(external, fileName), files.resolve(fileName))
        assertEquals(listOf("external log"), log.file.readLines())
        assertFalse(internal.exists())
    }

    @Test
    fun fallsBackWhenOpeningExternalFileFails() {
        val external = temp.newFolder("external")
        val internal = File(temp.root, "internal/logs")
        // A directory at the target path makes the open fail even when tests run as root.
        assertTrue(File(external, fileName).mkdir())
        val files = ExecutionLogFiles(external) { internal }

        val log = checkNotNull(files.open(fileName))
        log.writer.use { log.appendLine("internal log") }

        assertEquals(File(internal, fileName), log.file)
        assertEquals(log.file, files.resolve(log.reference))
        assertEquals(listOf("internal log"), log.file.readLines())

        val legacy = File(external, "exec_42_123455.log").apply { writeText("legacy log") }
        assertEquals("legacy log", files.resolve(legacy.name)?.readText())
    }

    @Test
    fun unavailableDirectoriesLetExecutionContinueWithoutDetailedLogs() {
        val external = temp.newFolder("external")
        val internal = temp.newFolder("internal")
        assertTrue(File(external, fileName).mkdir())
        assertTrue(File(internal, fileName).mkdir())
        val files = ExecutionLogFiles(external) { internal }

        val log = files.open(fileName)
        log?.appendLine("workflow starting")
        val stepOutput = temp.newFile("step-output").apply { writeText("workflow completed") }
        log?.writer?.close()

        assertNull(log)
        assertEquals("workflow completed", stepOutput.readText())
    }

    @Test
    fun directoryCreationFailureIsTreatedAsUnavailableStorage() {
        val external = temp.newFile("external")
        val internal = temp.newFile("internal")
        val files = ExecutionLogFiles(external) { internal }

        assertNull(files.open(fileName))
    }

    @Test
    fun rejectsReferencesOutsideTheLogDirectories() {
        val files = ExecutionLogFiles(temp.root) { temp.root }

        assertNull(files.resolve("internal/exec_42/../../private-file"))
        assertNull(files.resolve("/sdcard/vFlow/logs/$fileName"))
        assertNotNull(files.resolve(fileName))
    }

    @Test
    fun keepsSmallLogsUnchanged() {
        val files = ExecutionLogFiles(temp.root) { null }
        val log = checkNotNull(files.open(fileName))

        log.writer.use {
            log.appendLine("第一行")
            log.appendLine("second line")
        }

        assertEquals(listOf("第一行", "second line"), log.file.readLines())
        assertFalse(log.file.readText().contains(ExecutionLogFiles.TRUNCATION_MARKER))
    }

    @Test
    fun capsUtf8BytesAndDropsEveryLineAfterTheMarker() {
        val files = ExecutionLogFiles(temp.root) { null }
        val log = checkNotNull(files.open(fileName))

        repeat(6_000) { index ->
            log.appendLine("日志-$index-" + "中".repeat(100))
        }
        val sizeAtTruncation = log.file.length()
        repeat(1_000) { index ->
            log.appendLine("after-truncation-$index")
        }
        log.writer.close()

        val text = log.file.readText()
        val markerBytes = ExecutionLogFiles.TRUNCATION_MARKER.toByteArray(Charsets.UTF_8).size
        assertEquals(sizeAtTruncation, log.file.length())
        assertTrue(log.file.length() <= ExecutionLogFiles.MAX_LOG_BYTES + markerBytes + 2)
        assertEquals(1, text.split(ExecutionLogFiles.TRUNCATION_MARKER).size - 1)
        assertTrue(text.trimEnd().endsWith(ExecutionLogFiles.TRUNCATION_MARKER))
        assertTrue(text.trimEnd().lines().dropLast(1).last().matches(Regex("日志-\\d+-中{100}")))
        assertFalse(text.contains("after-truncation-0"))
        assertFalse(text.contains("after-truncation-999"))
    }

    @Test
    fun capsSingleLargePrintUsedByLegacyMigration() {
        val files = ExecutionLogFiles(temp.root) { null }
        val log = checkNotNull(files.open(fileName))
        val detail = buildString {
            repeat(150_000) { append("legacy line $it\n") }
        }

        log.writer.use { writer ->
            writer.print(detail)
            assertFalse(writer.checkError())
        }

        val text = log.file.readText()
        val markerBytes = ExecutionLogFiles.TRUNCATION_MARKER.toByteArray(Charsets.UTF_8).size
        assertTrue(log.file.length() <= ExecutionLogFiles.MAX_LOG_BYTES + markerBytes + 2)
        assertTrue(text.startsWith("legacy line 0\n"))
        assertEquals(1, text.split(ExecutionLogFiles.TRUNCATION_MARKER).size - 1)
        assertTrue(text.trimEnd().endsWith(ExecutionLogFiles.TRUNCATION_MARKER))
        assertTrue(text.trimEnd().lines().dropLast(1).last().matches(Regex("legacy line \\d+")))
    }
}
