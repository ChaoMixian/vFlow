package com.chaomixian.vflow.core.workflow

import android.content.Context
import com.chaomixian.vflow.core.types.basic.VBoolean
import com.chaomixian.vflow.core.types.basic.VNull
import com.chaomixian.vflow.core.types.basic.VNumber
import com.chaomixian.vflow.core.types.basic.VString
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class GlobalVariableStoreTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private val prefs
        get() = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Before
    fun clearPreferences() {
        prefs.edit().clear().commit()
    }

    @Test
    fun `concurrent puts from two threads keep every variable`() {
        val workerCount = 2
        val putsPerWorker = 100
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(workerCount)
        try {
            val tasks = (0 until workerCount).map { worker ->
                executor.submit {
                    start.await()
                    repeat(putsPerWorker) { index ->
                        GlobalVariableStore.put(context, "worker-$worker-$index", index)
                    }
                }
            }
            start.countDown()
            tasks.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }

        val variables = GlobalVariableStore.getAll(context)
        assertEquals(workerCount * putsPerWorker, variables.size)
        (0 until workerCount).forEach { worker ->
            repeat(putsPerWorker) { index ->
                val value = variables["worker-$worker-$index"]
                assertTrue("missing worker-$worker-$index", value is VNumber)
                assertEquals(index.toDouble(), (value as VNumber).asNumber(), 0.0)
            }
        }
    }

    @Test
    fun `put remove and replaceAll update the stored map`() {
        GlobalVariableStore.put(context, "text", "hello")
        GlobalVariableStore.put(context, "number", 42)
        GlobalVariableStore.put(context, "flag", true)

        val initial = GlobalVariableStore.getAll(context)
        assertEquals(setOf("text", "number", "flag"), initial.keys)
        assertEquals("hello", (initial["text"] as VString).raw)
        assertEquals(42.0, (initial["number"] as VNumber).asNumber(), 0.0)
        assertTrue((initial["flag"] as VBoolean).raw)

        GlobalVariableStore.put(context, "text", "updated")
        assertEquals(3, GlobalVariableStore.getAll(context).size)
        assertEquals("updated", (GlobalVariableStore.get(context, "text") as VString).raw)

        GlobalVariableStore.remove(context, "number")
        assertEquals(setOf("text", "flag"), GlobalVariableStore.getAll(context).keys)
        assertEquals(VNull, GlobalVariableStore.get(context, "number"))

        GlobalVariableStore.replaceAll(
            context,
            mapOf(
                "only-text" to VString("a"),
                "only-number" to VNumber(3.5)
            )
        )

        val replaced = GlobalVariableStore.getAll(context)
        assertEquals(setOf("only-text", "only-number"), replaced.keys)
        assertEquals("a", (replaced["only-text"] as VString).raw)
        assertEquals(3.5, (replaced["only-number"] as VNumber).asNumber(), 0.0)
    }

    @Test
    fun `legacy json array remains readable`() {
        val legacy = """
            [
              {"name":"legacyText","type":"string","value":"hello"},
              {"name":"legacyNumber","type":"number","value":"42.5"},
              {"name":"legacyBoolean","type":"boolean","value":true}
            ]
        """.trimIndent()
        prefs.edit().putString(KEY_VARIABLES_JSON, legacy).commit()

        val variables = GlobalVariableStore.getAll(context)

        assertEquals(setOf("legacyText", "legacyNumber", "legacyBoolean"), variables.keys)
        assertEquals("hello", (variables["legacyText"] as VString).raw)
        assertEquals(42.5, (variables["legacyNumber"] as VNumber).asNumber(), 0.0)
        assertTrue((variables["legacyBoolean"] as VBoolean).raw)
    }

    @Test
    fun `corrupt json reads as empty map and creates one backup`() {
        val raw = "{broken"
        prefs.edit().putString(KEY_VARIABLES_JSON, raw).commit()

        assertTrue(GlobalVariableStore.getAll(context).isEmpty())

        val backups = corruptBackups()
        assertEquals(1, backups.size)
        assertEquals(raw, prefs.getString(backups.single(), null))
    }

    @Test
    fun `persisted entries keep the legacy name type value shape`() {
        GlobalVariableStore.put(context, "text", "hello")
        GlobalVariableStore.put(context, "number", 42.5)

        val stored = JsonParser.parseString(prefs.getString(KEY_VARIABLES_JSON, null)).asJsonArray
        assertEquals(2, stored.size())
        stored.forEach { element ->
            val entry = element.asJsonObject
            assertTrue(entry.has("name"))
            assertTrue(entry.has("type"))
            assertTrue(entry.has("value"))
            assertFalse(entry.get("name").asString.isBlank())
        }
        val number = stored.first { it.asJsonObject.get("name").asString == "number" }.asJsonObject
        assertEquals("number", number.get("type").asString)
        assertEquals("42.5", number.get("value").asString)
    }

    private fun corruptBackups(): List<String> =
        prefs.all.keys.filter { it.startsWith("${KEY_VARIABLES_JSON}_corrupt_") }

    private companion object {
        const val PREFERENCES_NAME = "global_variable_store"
        const val KEY_VARIABLES_JSON = "variables_json"
    }
}
