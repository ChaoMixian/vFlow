package com.chaomixian.vflow.core.logging

import android.app.Application
import android.content.Context
import com.chaomixian.vflow.data.settings.PreferenceNames
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, manifest = Config.NONE)
class LogManagerTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private val prefs
        get() = context.getSharedPreferences(PreferenceNames.LOG_PREFS, Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        LogManager.initialize(context)
    }

    @Test
    fun `keeps only the twenty newest entries and deletes the oldest file`() {
        val files = LogManager.executionLogFiles(context)
        val references = (0 until 21).map { index ->
            val name = LogManager.newLogFileName("rolling-207", 1_000L + index)
            val log = checkNotNull(files.open(name))
            log.writer.use { log.appendLine("entry $index") }
            name
        }

        references.forEachIndexed { index, reference ->
            LogManager.addLog(
                LogEntry(
                    workflowId = "rolling-207",
                    workflowName = "Rolling",
                    timestamp = 1_000L + index,
                    status = LogStatus.SUCCESS,
                    logFile = reference
                )
            )
        }

        val logs = LogManager.getAllLogs()
        assertEquals(20, logs.size)
        assertEquals(references.last(), logs.first().logFile)
        assertEquals(references.drop(1).reversed(), logs.map { it.logFile })
        assertFalse(files.resolve(references.first())!!.exists())
        assertTrue(files.resolve(references[1])!!.exists())
    }

    @Test
    fun `legacy detailed log migration respects the one MiB cap`() {
        val detail = buildString {
            repeat(150_000) { append("legacy line $it\n") }
        }
        val legacy = LogEntry(
            workflowId = "legacy-207",
            workflowName = "Legacy",
            timestamp = 2_000L,
            status = LogStatus.SUCCESS,
            detailedLog = detail
        )
        prefs.edit().putString("execution_logs", Gson().toJson(listOf(legacy))).commit()

        LogManager.initialize(context)

        val migrated = LogManager.getAllLogs().single()
        assertNull(migrated.detailedLog)
        val file = checkNotNull(LogManager.executionLogFiles(context).resolve(checkNotNull(migrated.logFile)))
        val markerBytes = ExecutionLogFiles.TRUNCATION_MARKER.toByteArray(Charsets.UTF_8).size
        val text = file.readText()
        assertTrue(file.length() <= ExecutionLogFiles.MAX_LOG_BYTES + markerBytes + 2)
        assertTrue(text.startsWith("legacy line 0\n"))
        assertEquals(1, text.split(ExecutionLogFiles.TRUNCATION_MARKER).size - 1)
        assertTrue(text.trimEnd().endsWith(ExecutionLogFiles.TRUNCATION_MARKER))
        assertNotNull(migrated.logFile)
    }
}
