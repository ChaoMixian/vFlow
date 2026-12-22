package com.chaomixian.vflow.data.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class AppearanceManagerTest {

    @Test
    fun `app scale below minimum is clamped to default lower bound`() {
        assertEquals(0.75f, AppearanceManager.clampAppScale(0.5f), 0.0f)
    }

    @Test
    fun `app scale above maximum is clamped to default upper bound`() {
        assertEquals(1.25f, AppearanceManager.clampAppScale(2.0f), 0.0f)
    }

    @Test
    fun `app scale within bounds is unchanged`() {
        assertEquals(1.0f, AppearanceManager.clampAppScale(1.0f), 0.0f)
    }
}
