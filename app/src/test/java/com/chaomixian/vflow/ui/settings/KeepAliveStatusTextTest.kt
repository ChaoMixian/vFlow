package com.chaomixian.vflow.ui.settings

import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.keepalive.AccessibilityState
import com.chaomixian.vflow.core.keepalive.BatteryOptimizationState
import com.chaomixian.vflow.core.keepalive.CoreState
import com.chaomixian.vflow.core.keepalive.KeepAliveItem
import com.chaomixian.vflow.core.keepalive.KeepAliveStatus
import com.chaomixian.vflow.core.keepalive.MutualKeepAliveState
import com.chaomixian.vflow.core.keepalive.NotificationPermissionState
import com.chaomixian.vflow.core.keepalive.TriggerServiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KeepAliveStatusTextTest {

    private val appRoot = listOf(
        File("."),
        File("app"),
        File("../app")
    ).firstOrNull { File(it, "src/main/java").isDirectory }
        ?: error("Unable to locate app sources from ${File(".").absolutePath}")

    @Test
    fun `state values map to explicit string resources`() {
        assertEquals(R.string.keepalive_status_running, TriggerServiceState.RUNNING.valueRes())
        assertEquals(R.string.keepalive_status_not_running, TriggerServiceState.NOT_RUNNING.valueRes())

        assertEquals(
            R.string.keepalive_status_accessibility_connected,
            AccessibilityState.CONNECTED.valueRes()
        )
        assertEquals(
            R.string.keepalive_status_accessibility_unauthorized,
            AccessibilityState.NOT_AUTHORIZED.valueRes()
        )
        assertEquals(
            R.string.keepalive_status_accessibility_not_running,
            AccessibilityState.NOT_RUNNING.valueRes()
        )

        assertEquals(
            R.string.keepalive_status_battery_allowlisted,
            BatteryOptimizationState.ALLOWLISTED.valueRes()
        )
        assertEquals(
            R.string.keepalive_status_battery_not_allowlisted,
            BatteryOptimizationState.NOT_ALLOWLISTED.valueRes()
        )

        assertEquals(
            R.string.keepalive_status_notification_allowed,
            NotificationPermissionState.ALLOWED.valueRes()
        )
        assertEquals(
            R.string.keepalive_status_notification_denied,
            NotificationPermissionState.DENIED.valueRes()
        )

        assertEquals(R.string.keepalive_status_core_root, CoreState.RUNNING_ROOT.valueRes())
        assertEquals(R.string.keepalive_status_core_shizuku, CoreState.RUNNING_SHIZUKU.valueRes())
        assertEquals(R.string.keepalive_status_core_not_running, CoreState.NOT_RUNNING.valueRes())

        assertEquals(R.string.keepalive_status_mutual_on, MutualKeepAliveState.ENABLED.valueRes())
        assertEquals(R.string.keepalive_status_mutual_off, MutualKeepAliveState.DISABLED.valueRes())
    }

    @Test
    fun `only unhealthy rows carry a what to do hint`() {
        val healthy = status(
            trigger = TriggerServiceState.RUNNING,
            accessibility = AccessibilityState.CONNECTED,
            battery = BatteryOptimizationState.ALLOWLISTED,
            notifications = NotificationPermissionState.ALLOWED,
            core = CoreState.RUNNING_ROOT,
            mutual = MutualKeepAliveState.ENABLED
        )
        assertTrue(healthy.rows().all { it.hintRes() == null })

        val unhealthy = status(
            trigger = TriggerServiceState.NOT_RUNNING,
            accessibility = AccessibilityState.NOT_AUTHORIZED,
            battery = BatteryOptimizationState.NOT_ALLOWLISTED,
            notifications = NotificationPermissionState.DENIED,
            core = CoreState.NOT_RUNNING,
            mutual = MutualKeepAliveState.DISABLED
        )
        unhealthy.rows().forEach { row ->
            assertNotNull(row.hintRes())
        }
        assertNull(healthy.rows().first { it.item == KeepAliveItem.TRIGGER_SERVICE }.hintRes())
    }

    @Test
    fun `every keepalive string used by the page exists in zh en and ja`() {
        val sourceFiles = listOf(
            "src/main/java/com/chaomixian/vflow/ui/settings/KeepAliveStatusText.kt",
            "src/main/java/com/chaomixian/vflow/ui/settings/KeepAliveStatusCard.kt"
        ).map { File(appRoot, it) }
        val usedKeys = sourceFiles
            .flatMap { file ->
                Regex("R\\.string\\.(keepalive_status_[a-z0-9_]+)")
                    .findAll(file.readText())
                    .map { it.groupValues[1] }
                    .toList()
            }
            .toSet()

        assertTrue("Expected keepalive_status_* resources", usedKeys.size >= 29)

        listOf("values", "values-en", "values-ja").forEach { locale ->
            val stringsFile = File(appRoot, "src/main/res/$locale/strings.xml")
            val definedKeys = Regex("<string\\s+name=\"([^\"]+)\"")
                .findAll(stringsFile.readText())
                .map { it.groupValues[1] }
                .toSet()
            val missing = usedKeys - definedKeys
            assertTrue(
                "$locale is missing keepalive strings: ${missing.joinToString()}",
                missing.isEmpty()
            )
        }
    }

    private fun status(
        trigger: TriggerServiceState,
        accessibility: AccessibilityState,
        battery: BatteryOptimizationState,
        notifications: NotificationPermissionState,
        core: CoreState,
        mutual: MutualKeepAliveState
    ) = KeepAliveStatus(
        triggerService = trigger,
        accessibility = accessibility,
        batteryOptimization = battery,
        notifications = notifications,
        core = core,
        mutualKeepAlive = mutual
    )
}
