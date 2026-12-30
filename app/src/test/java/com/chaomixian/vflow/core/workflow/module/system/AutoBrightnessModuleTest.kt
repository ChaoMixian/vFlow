package com.chaomixian.vflow.core.workflow.module.system

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoBrightnessModuleTest {
    private val module = AutoBrightnessModule()
    private val automatic = Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    private val manual = Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL

    @Test
    fun `toggle reverses both brightness modes`() {
        assertEquals("toggle", module.getInputs().single().defaultValue)
        assertEquals(automatic, module.targetMode("toggle") { manual })
        assertEquals(manual, module.targetMode("toggle") { automatic })
    }

    @Test
    fun `explicit modes do not read the current setting`() {
        assertEquals(automatic, module.targetMode("on") { error("unexpected read") })
        assertEquals(manual, module.targetMode("off") { error("unexpected read") })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `unknown actions do not toggle the setting`() {
        module.targetMode("invalid") { manual }
    }
}
