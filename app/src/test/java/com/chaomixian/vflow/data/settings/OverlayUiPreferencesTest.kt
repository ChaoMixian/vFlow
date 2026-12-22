package com.chaomixian.vflow.data.settings

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class OverlayUiPreferencesTest {

    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearPreferences() {
        context.getSharedPreferences(OverlayUiPreferences.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `overlay preferences default to disabled`() {
        assertFalse(OverlayUiPreferences.isShowOnLockScreenAllowed(context))
        assertFalse(OverlayUiPreferences.isPopupKeepScreenOnAllowed(context))
        assertFalse(OverlayUiPreferences.isKeepDeviceAwakeDuringWorkflowEnabled(context))
    }

    @Test
    fun `written overlay preferences read back as enabled`() {
        context.getSharedPreferences(OverlayUiPreferences.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(OverlayUiPreferences.KEY_ALLOW_SHOW_ON_LOCK_SCREEN, true)
            .putBoolean(OverlayUiPreferences.KEY_ALLOW_POPUP_KEEP_SCREEN_ON, true)
            .putBoolean(OverlayUiPreferences.KEY_KEEP_DEVICE_AWAKE_DURING_WORKFLOW, true)
            .apply()

        assertTrue(OverlayUiPreferences.isShowOnLockScreenAllowed(context))
        assertTrue(OverlayUiPreferences.isPopupKeepScreenOnAllowed(context))
        assertTrue(OverlayUiPreferences.isKeepDeviceAwakeDuringWorkflowEnabled(context))
    }
}
