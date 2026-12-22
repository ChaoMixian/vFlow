package com.chaomixian.vflow.data.storage

import android.content.Context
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
class JsonPrefsListStoreTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private val prefs
        get() = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Before
    fun clearPreferences() {
        prefs.edit().clear().commit()
    }

    @Test
    fun `write and read round trip`() {
        val store = jsonPrefsListStore<Item>(prefs, KEY, "JsonPrefsListStoreTest")

        store.write(listOf(Item("a", 1), Item("b", 2)))

        assertEquals(listOf(Item("a", 1), Item("b", 2)), store.read())
    }

    @Test
    fun `missing key reads as empty list`() {
        val store = jsonPrefsListStore<Item>(prefs, KEY, "JsonPrefsListStoreTest")

        assertTrue(store.read().isEmpty())
    }

    @Test
    fun `corrupt json reads as empty list and preserves the raw value`() {
        val raw = """{"not":"a list"}"""
        prefs.edit().putString(KEY, raw).commit()
        val store = jsonPrefsListStore<Item>(prefs, KEY, "JsonPrefsListStoreTest")

        assertTrue(store.read().isEmpty())

        val backups = corruptBackups()
        assertEquals(1, backups.size)
        assertEquals(raw, prefs.getString(backups.single(), null))
    }

    @Test
    fun `repeated corruption does not duplicate an identical backup`() {
        val raw = "{broken"
        prefs.edit().putString(KEY, raw).commit()
        val store = jsonPrefsListStore<Item>(prefs, KEY, "JsonPrefsListStoreTest")

        store.read()
        store.read()

        val backups = corruptBackups()
        assertEquals(1, backups.size)
        assertEquals(raw, prefs.getString(backups.single(), null))
    }

    @Test
    fun `corrupt backups keep only the newest three`() {
        val store = jsonPrefsListStore<Item>(prefs, KEY, "JsonPrefsListStoreTest")

        (1..4).forEach { index ->
            prefs.edit().putString(KEY, "{broken$index").commit()
            store.read()
        }

        val backups = corruptBackups()
        assertEquals(3, backups.size)
        val values = backups.mapNotNull { prefs.getString(it, null) }.toSet()
        assertFalse("{broken1" in values)
        assertEquals(setOf("{broken2", "{broken3", "{broken4"), values)
    }

    @Test
    fun `concurrent updates do not lose writes`() {
        val store = jsonPrefsListStore<Item>(prefs, KEY, "JsonPrefsListStoreTest")
        val workerCount = 8
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(workerCount)
        try {
            val tasks = (0 until workerCount).map { index ->
                executor.submit {
                    start.await()
                    store.update { items -> items.add(Item("item-$index", index)) }
                }
            }
            start.countDown()
            tasks.forEach { it.get(20, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }

        assertEquals(
            (0 until workerCount).map { "item-$it" }.toSet(),
            store.read().map(Item::id).toSet()
        )
        assertEquals(workerCount, store.read().size)
    }

    private fun corruptBackups(): List<String> =
        prefs.all.keys.filter { it.startsWith("${KEY}_corrupt_") }

    private data class Item(
        val id: String = "",
        val count: Int = 0
    )

    private companion object {
        const val PREFERENCES_NAME = "json_prefs_list_store_test"
        const val KEY = "item_list"
    }
}
