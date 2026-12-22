package com.chaomixian.vflow.core.workflow.module.system

import android.os.BatteryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GetBatteryStatusModuleTest {

    private val module = GetBatteryStatusModule()

    @Test
    fun `readBatteryLevelPercent returns percentage only for a valid scale`() {
        assertEquals(45, module.readBatteryLevelPercent(45, 100))
        assertNull(module.readBatteryLevelPercent(45, 0))
    }

    @Test
    fun `readChargingState recognizes charging full and discharging statuses`() {
        assertTrue(module.readChargingState(BatteryManager.BATTERY_STATUS_CHARGING))
        assertTrue(module.readChargingState(BatteryManager.BATTERY_STATUS_FULL))
        assertFalse(module.readChargingState(BatteryManager.BATTERY_STATUS_DISCHARGING))
    }

    @Test
    fun `readTemperatureCelsius converts valid values and rejects invalid ones`() {
        assertEquals(31.5f, module.readTemperatureCelsius(315))
        assertNull(module.readTemperatureCelsius(-1))
    }
}
