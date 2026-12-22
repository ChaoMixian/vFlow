package com.chaomixian.vflow.data.settings

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap

class AppSettingsTest {

    private val preferences = TestPreferences()

    private fun settings(): AppSettings = AppSettings(preferences.asSharedPreferences())

    @Test
    fun `defaults are shizuku launch shizuku shell and keep alive enabled`() {
        val settings = settings()

        assertEquals(CoreLaunchMode.SHIZUKU, settings.coreLaunchMode())
        assertEquals(ShellPreferenceMode.SHIZUKU, settings.shellMode())
        assertTrue(settings.mutualKeepAliveEnabled())
    }

    @Test
    fun `core launch mode maps every legal value`() {
        val settings = settings()

        CoreLaunchMode.entries.forEach { mode ->
            settings.setCoreLaunchMode(mode)

            assertEquals(mode, settings.coreLaunchMode())
            assertEquals(mode, settings.coreLaunchModeOrNull())
        }
    }

    @Test
    fun `shell mode maps every legal value`() {
        val settings = settings()

        ShellPreferenceMode.entries.forEach { mode ->
            settings.setShellMode(mode)

            assertEquals(mode, settings.shellMode())
        }
    }

    @Test
    fun `unknown and empty values fall back to shizuku`() {
        preferences.putRaw("preferred_core_launch_mode", "unsupported")
        preferences.putRaw("default_shell_mode", "")

        val settings = settings()
        assertEquals(CoreLaunchMode.SHIZUKU, settings.coreLaunchMode())
        assertNull(settings.coreLaunchModeOrNull())
        assertEquals(ShellPreferenceMode.SHIZUKU, settings.shellMode())
    }

    @Test
    fun `core launch mode is null only when the key is absent`() {
        assertNull(settings().coreLaunchModeOrNull())

        preferences.putRaw("preferred_core_launch_mode", CoreLaunchMode.ROOT.preferenceValue)
        assertEquals(CoreLaunchMode.ROOT, settings().coreLaunchModeOrNull())
    }

    @Test
    fun `written values read back consistently through fresh instances`() {
        settings().apply {
            setCoreLaunchMode(CoreLaunchMode.ROOT)
            setShellMode(ShellPreferenceMode.CORE_ROOT)
            setMutualKeepAliveEnabled(false)
        }

        val reloaded = settings()
        assertEquals(CoreLaunchMode.ROOT, reloaded.coreLaunchMode())
        assertEquals(ShellPreferenceMode.CORE_ROOT, reloaded.shellMode())
        assertFalse(reloaded.mutualKeepAliveEnabled())
    }

    @Test
    fun `core root shell preference carries root semantics`() {
        preferences.putRaw("default_shell_mode", ShellPreferenceMode.CORE_ROOT.preferenceValue)

        val shellMode = settings().shellMode()
        assertEquals(ShellPreferenceMode.CORE_ROOT, shellMode)
        assertTrue(shellMode == ShellPreferenceMode.ROOT || shellMode == ShellPreferenceMode.CORE_ROOT)
    }

    @Test
    fun `boolean settings default to false`() {
        val settings = settings()

        assertFalse(settings.accessibilityDisguiseEnabled())
        assertFalse(settings.permissionGuardianEnabled())
        assertFalse(settings.accessibilityOverlayKeepAliveEnabled())
        assertFalse(settings.autoEnableAccessibility())
        assertFalse(settings.coreAutoStartEnabled())
        assertFalse(settings.forceKeepAliveEnabled())
    }

    @Test
    fun `boolean settings round trip through fresh instances`() {
        settings().apply {
            setAccessibilityDisguiseEnabled(true)
            setPermissionGuardianEnabled(true)
            setAccessibilityOverlayKeepAliveEnabled(true)
            setAutoEnableAccessibility(true)
            setCoreAutoStartEnabled(true)
            setForceKeepAliveEnabled(true)
        }

        val reloaded = settings()
        assertTrue(reloaded.accessibilityDisguiseEnabled())
        assertTrue(reloaded.permissionGuardianEnabled())
        assertTrue(reloaded.accessibilityOverlayKeepAliveEnabled())
        assertTrue(reloaded.autoEnableAccessibility())
        assertTrue(reloaded.coreAutoStartEnabled())
        assertTrue(reloaded.forceKeepAliveEnabled())

        reloaded.apply {
            setAccessibilityDisguiseEnabled(false)
            setPermissionGuardianEnabled(false)
            setAccessibilityOverlayKeepAliveEnabled(false)
            setAutoEnableAccessibility(false)
            setCoreAutoStartEnabled(false)
            setForceKeepAliveEnabled(false)
        }

        val cleared = settings()
        assertFalse(cleared.accessibilityDisguiseEnabled())
        assertFalse(cleared.permissionGuardianEnabled())
        assertFalse(cleared.accessibilityOverlayKeepAliveEnabled())
        assertFalse(cleared.autoEnableAccessibility())
        assertFalse(cleared.coreAutoStartEnabled())
        assertFalse(cleared.forceKeepAliveEnabled())
    }

    @Test
    fun `split guard switches write only the new preference keys`() {
        settings().apply {
            setAccessibilityDisguiseEnabled(true)
            setPermissionGuardianEnabled(true)
            setAccessibilityOverlayKeepAliveEnabled(true)
            setAutoEnableAccessibility(true)
            setCoreAutoStartEnabled(true)
            setForceKeepAliveEnabled(true)
        }

        assertEquals(true, preferences.raw("accessibilityDisguiseEnabled"))
        assertEquals(true, preferences.raw("permission_guardian_enabled"))
        assertEquals(true, preferences.raw("accessibility_overlay_keep_alive_enabled"))
        assertNull(preferences.raw("accessibilityGuardEnabled"))
        assertEquals(true, preferences.raw("autoEnableAccessibility"))
        assertEquals(true, preferences.raw("core_auto_start_enabled"))
        assertEquals(true, preferences.raw("forceKeepAliveEnabled"))
    }

    @Test
    fun `migration matrix legacy only writes both new keys`() {
        listOf(true, false).forEach { legacyValue ->
            val legacyPreferences = TestPreferences().apply {
                putRaw("accessibilityGuardEnabled", legacyValue)
            }
            val settings = AppSettings(legacyPreferences.asSharedPreferences())

            assertEquals(legacyValue, settings.permissionGuardianEnabled())
            assertEquals(legacyValue, legacyPreferences.raw("permission_guardian_enabled"))
            assertEquals(
                legacyValue,
                legacyPreferences.raw("accessibility_overlay_keep_alive_enabled")
            )
            assertEquals(legacyValue, settings.accessibilityOverlayKeepAliveEnabled())
        }
    }

    @Test
    fun `migration matrix new keys only reads them as-is`() {
        preferences.putRaw("permission_guardian_enabled", true)
        preferences.putRaw("accessibility_overlay_keep_alive_enabled", false)

        val settings = settings()

        assertTrue(settings.permissionGuardianEnabled())
        assertFalse(settings.accessibilityOverlayKeepAliveEnabled())
        assertNull(preferences.raw("accessibilityGuardEnabled"))
    }

    @Test
    fun `migration matrix neither key defaults to false without writing`() {
        val settings = settings()

        assertFalse(settings.permissionGuardianEnabled())
        assertFalse(settings.accessibilityOverlayKeepAliveEnabled())
        assertNull(preferences.raw("permission_guardian_enabled"))
        assertNull(preferences.raw("accessibility_overlay_keep_alive_enabled"))
        assertNull(preferences.raw("accessibilityGuardEnabled"))
    }

    @Test
    fun `new keys take priority over legacy value`() {
        preferences.putRaw("accessibilityGuardEnabled", true)
        preferences.putRaw("permission_guardian_enabled", false)
        preferences.putRaw("accessibility_overlay_keep_alive_enabled", true)

        val settings = settings()

        assertFalse(settings.permissionGuardianEnabled())
        assertTrue(settings.accessibilityOverlayKeepAliveEnabled())
        assertEquals(true, preferences.raw("accessibilityGuardEnabled"))
        assertEquals(false, preferences.raw("permission_guardian_enabled"))
    }

    @Test
    fun `partial new keys fall back to legacy without migrating`() {
        preferences.putRaw("accessibilityGuardEnabled", true)
        preferences.putRaw("permission_guardian_enabled", false)

        val settings = settings()

        assertFalse(settings.permissionGuardianEnabled())
        assertTrue(settings.accessibilityOverlayKeepAliveEnabled())
        assertNull(preferences.raw("accessibility_overlay_keep_alive_enabled"))
    }

    @Test
    fun `oem survival guided state is scoped by vendor and item`() {
        settings().apply {
            setOemSurvivalItemGuided(
                OemFamily.XIAOMI,
                OemSurvivalItemType.AUTOSTART,
                true
            )
        }

        val reloaded = settings()
        assertTrue(
            reloaded.isOemSurvivalItemGuided(
                OemFamily.XIAOMI,
                OemSurvivalItemType.AUTOSTART
            )
        )
        assertFalse(
            reloaded.isOemSurvivalItemGuided(
                OemFamily.XIAOMI,
                OemSurvivalItemType.ASSOCIATED_START
            )
        )
        assertFalse(
            reloaded.isOemSurvivalItemGuided(
                OemFamily.COLOR_OS,
                OemSurvivalItemType.AUTOSTART
            )
        )
    }

    private class TestPreferences {
        private val guard = Any()
        private val values = ConcurrentHashMap<String, Any>()

        fun putRaw(key: String, value: Any) {
            synchronized(guard) { values[key] = value }
        }

        fun raw(key: String): Any? = synchronized(guard) { values[key] }

        fun asSharedPreferences(): SharedPreferences {
            return Proxy.newProxyInstance(
                SharedPreferences::class.java.classLoader,
                arrayOf(SharedPreferences::class.java)
            ) { _, method, args ->
                when (method.name) {
                    "getString" -> synchronized(guard) {
                        values[args[0] as String] as? String ?: args[1]
                    }
                    "getBoolean" -> synchronized(guard) {
                        values[args[0] as String] as? Boolean ?: args[1]
                    }
                    "contains" -> synchronized(guard) {
                        values.containsKey(args[0] as String)
                    }
                    "edit" -> newEditor()
                    else -> error("Unexpected SharedPreferences method: ${method.name}")
                }
            } as SharedPreferences
        }

        private fun newEditor(): SharedPreferences.Editor {
            val pending = linkedMapOf<String, Any?>()
            return Proxy.newProxyInstance(
                SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java)
            ) { proxy, method, args ->
                when (method.name) {
                    "putString" -> {
                        pending[args[0] as String] = args[1] as String
                        proxy
                    }
                    "putBoolean" -> {
                        pending[args[0] as String] = args[1] as Boolean
                        proxy
                    }
                    "remove" -> {
                        pending[args[0] as String] = null
                        proxy
                    }
                    "clear" -> {
                        pending.clear()
                        synchronized(guard) { values.clear() }
                        proxy
                    }
                    "apply" -> {
                        publish(pending)
                        null
                    }
                    "commit" -> {
                        publish(pending)
                        true
                    }
                    else -> error("Unexpected SharedPreferences.Editor method: ${method.name}")
                }
            } as SharedPreferences.Editor
        }

        private fun publish(pending: Map<String, Any?>) {
            synchronized(guard) {
                pending.forEach { (key, value) ->
                    if (value == null) {
                        values.remove(key)
                    } else {
                        values[key] = value
                    }
                }
            }
        }
    }
}
