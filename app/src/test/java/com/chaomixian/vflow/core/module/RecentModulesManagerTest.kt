package com.chaomixian.vflow.core.module

import android.content.Context
import com.chaomixian.vflow.core.workflow.module.scripted.ModuleManifest
import com.chaomixian.vflow.core.workflow.module.scripted.ScriptedModule
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RecentModulesManagerTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private val prefs
        get() = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        ModuleRegistry.reset()
        (1..9).forEach { index ->
            val id = "test.recent.$index"
            ModuleRegistry.register(
                ScriptedModule(
                    manifest = ModuleManifest(
                        id = id,
                        name = "Recent $index",
                        description = "Recent modules manager test fixture"
                    ),
                    scriptContent = ""
                )
            )
        }
    }

    @After
    fun tearDown() {
        ModuleRegistry.reset()
        prefs.edit().clear().commit()
    }

    @Test
    fun `empty storage returns empty list`() = runBlocking {
        assertTrue(RecentModulesManager.getRecentModules(context).isEmpty())
    }

    @Test
    fun `added module can be read back`() = runBlocking {
        RecentModulesManager.addRecentModule(context, moduleId(1))

        assertEquals(listOf(moduleId(1)), recentIds())
    }

    @Test
    fun `repeated module is deduplicated and moved to the top`() = runBlocking {
        listOf(1, 2, 3).forEach { RecentModulesManager.addRecentModule(context, moduleId(it)) }
        RecentModulesManager.addRecentModule(context, moduleId(2))

        assertEquals(listOf(moduleId(2), moduleId(3), moduleId(1)), recentIds())
    }

    @Test
    fun `more than eight modules keeps only the newest eight`() = runBlocking {
        (1..9).forEach { RecentModulesManager.addRecentModule(context, moduleId(it)) }

        assertEquals((9 downTo 2).map(::moduleId), recentIds())
    }

    @Test
    fun `corrupt json returns empty and keeps a backup`() = runBlocking {
        val raw = """{"not":"a list"}"""
        prefs.edit().putString(KEY_RECENT_MODULES, raw).commit()

        assertTrue(RecentModulesManager.getRecentModules(context).isEmpty())

        val backups = prefs.all.keys.filter { it.startsWith("${KEY_RECENT_MODULES}_corrupt_") }
        assertEquals(1, backups.size)
        assertEquals(raw, prefs.getString(backups.single(), null))
    }

    @Test
    fun `clear removes all recent modules`() = runBlocking {
        RecentModulesManager.addRecentModule(context, moduleId(1))
        RecentModulesManager.addRecentModule(context, moduleId(2))

        RecentModulesManager.clearRecentModules(context)

        assertTrue(RecentModulesManager.getRecentModules(context).isEmpty())
    }

    private suspend fun recentIds(): List<String> =
        RecentModulesManager.getRecentModules(context).map { it.id }

    private fun moduleId(index: Int): String = "test.recent.$index"

    private companion object {
        const val PREFERENCES_NAME = "recent_modules_prefs"
        const val KEY_RECENT_MODULES = "recent_modules"
    }
}
