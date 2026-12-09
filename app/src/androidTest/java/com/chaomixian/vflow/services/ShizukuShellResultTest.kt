package com.chaomixian.vflow.services

import android.os.Parcel
import android.os.Parcelable
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShizukuShellResultTest {
    @Test
    fun roundTripsOutputLargerThanTheBinderBuffer() {
        val output = "abé😀\u0000\n".repeat(300_000)
        val expected = ShellManager.ShellCommandResult(output, 23, false)
        val parcel = Parcel.obtain()
        try {
            ShizukuShellResult(expected).writeToParcel(parcel, Parcelable.PARCELABLE_WRITE_RETURN_VALUE)
            assertTrue(parcel.hasFileDescriptors())
            assertTrue(parcel.dataSize() < 1024)

            parcel.setDataPosition(0)
            assertEquals(expected, ShizukuShellResult.createFromParcel(parcel).result)
        } finally {
            parcel.recycle()
        }
    }
}
