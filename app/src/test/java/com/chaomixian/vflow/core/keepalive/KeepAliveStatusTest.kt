package com.chaomixian.vflow.core.keepalive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveStatusTest {

    private fun healthySignals() = KeepAliveSignals(
        triggerServiceRunning = true,
        accessibilityEnabled = true,
        accessibilityConnected = true,
        batteryOptimizationIgnored = true,
        notificationsEnabled = true,
        coreConnected = true,
        corePrivilege = CorePrivilege.ROOT,
        mutualKeepAliveEnabled = true
    )

    @Test
    fun `trigger service maps running and stopped`() {
        assertEquals(
            TriggerServiceState.RUNNING,
            KeepAliveStatus.from(healthySignals()).triggerService
        )
        assertEquals(
            TriggerServiceState.NOT_RUNNING,
            KeepAliveStatus.from(healthySignals().copy(triggerServiceRunning = false)).triggerService
        )
    }

    @Test
    fun `accessibility maps connected unauthorized and not running`() {
        assertEquals(
            AccessibilityState.CONNECTED,
            KeepAliveStatus.from(healthySignals()).accessibility
        )
        assertEquals(
            AccessibilityState.NOT_AUTHORIZED,
            KeepAliveStatus.from(
                healthySignals().copy(accessibilityEnabled = false, accessibilityConnected = false)
            ).accessibility
        )
        assertEquals(
            AccessibilityState.NOT_AUTHORIZED,
            KeepAliveStatus.from(
                healthySignals().copy(accessibilityEnabled = false, accessibilityConnected = true)
            ).accessibility
        )
        assertEquals(
            AccessibilityState.NOT_RUNNING,
            KeepAliveStatus.from(
                healthySignals().copy(accessibilityEnabled = true, accessibilityConnected = false)
            ).accessibility
        )
    }

    @Test
    fun `battery optimization maps allowlisted and not allowlisted`() {
        assertEquals(
            BatteryOptimizationState.ALLOWLISTED,
            KeepAliveStatus.from(healthySignals()).batteryOptimization
        )
        assertEquals(
            BatteryOptimizationState.NOT_ALLOWLISTED,
            KeepAliveStatus.from(
                healthySignals().copy(batteryOptimizationIgnored = false)
            ).batteryOptimization
        )
    }

    @Test
    fun `notification permission maps allowed and denied`() {
        assertEquals(
            NotificationPermissionState.ALLOWED,
            KeepAliveStatus.from(healthySignals()).notifications
        )
        assertEquals(
            NotificationPermissionState.DENIED,
            KeepAliveStatus.from(healthySignals().copy(notificationsEnabled = false)).notifications
        )
    }

    @Test
    fun `core maps root shizuku and stopped`() {
        assertEquals(
            CoreState.RUNNING_ROOT,
            KeepAliveStatus.from(healthySignals()).core
        )
        assertEquals(
            CoreState.RUNNING_SHIZUKU,
            KeepAliveStatus.from(
                healthySignals().copy(corePrivilege = CorePrivilege.SHIZUKU)
            ).core
        )
        assertEquals(
            CoreState.NOT_RUNNING,
            KeepAliveStatus.from(
                healthySignals().copy(coreConnected = false, corePrivilege = CorePrivilege.ROOT)
            ).core
        )
        assertEquals(
            CoreState.NOT_RUNNING,
            KeepAliveStatus.from(
                healthySignals().copy(coreConnected = true, corePrivilege = CorePrivilege.NONE)
            ).core
        )
    }

    @Test
    fun `mutual keep alive maps switch state`() {
        assertEquals(
            MutualKeepAliveState.ENABLED,
            KeepAliveStatus.from(healthySignals()).mutualKeepAlive
        )
        assertEquals(
            MutualKeepAliveState.DISABLED,
            KeepAliveStatus.from(
                healthySignals().copy(mutualKeepAliveEnabled = false)
            ).mutualKeepAlive
        )
    }

    @Test
    fun `rows cover every status item and mark unhealthy states`() {
        val healthy = KeepAliveStatus.from(healthySignals())
        assertEquals(KeepAliveItem.entries, healthy.rows().map { it.item })
        assertTrue(healthy.rows().all { it.healthy })

        val unhealthy = KeepAliveStatus.from(
            healthySignals().copy(
                triggerServiceRunning = false,
                accessibilityEnabled = false,
                batteryOptimizationIgnored = false,
                notificationsEnabled = false,
                coreConnected = false,
                mutualKeepAliveEnabled = false
            )
        )
        assertFalse(unhealthy.rows().any { it.healthy })
    }
}
