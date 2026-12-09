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
}
