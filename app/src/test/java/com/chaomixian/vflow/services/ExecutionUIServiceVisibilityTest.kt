package com.chaomixian.vflow.services

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExecutionUIServiceVisibilityTest {

    @Test
    fun visibleMarkerIsScopedToTheLatestLaunchToken() {
        val first = ExecutionUIService.nextLaunchToken()
        val second = ExecutionUIService.nextLaunchToken()

        ExecutionUIService.markOverlayVisible(first)

        assertTrue(ExecutionUIService.isOverlayVisible(first))
        assertFalse(ExecutionUIService.isOverlayVisible(second))

        ExecutionUIService.markOverlayVisible(second)

        assertTrue(ExecutionUIService.isOverlayVisible(second))
        assertFalse(ExecutionUIService.isOverlayVisible(first))
    }

    @Test
    fun missingTokenIsNeverVisible() {
        ExecutionUIService.markOverlayVisible(-1L)

        assertFalse(ExecutionUIService.isOverlayVisible(-1L))
        assertFalse(ExecutionUIService.isOverlayVisible(0L))
    }
}
