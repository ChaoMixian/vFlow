package com.chaomixian.vflow.data.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class AppearanceManagerTest {

    @Test
    fun `app scale is clamped to the documented bounds`() {
        assertEquals(0.75f, AppearanceManager.clampAppScale(0.5f), 0.0f)
        assertEquals(1.25f, AppearanceManager.clampAppScale(2.0f), 0.0f)
        assertEquals(1.0f, AppearanceManager.clampAppScale(1.0f), 0.0f)
    }
}
