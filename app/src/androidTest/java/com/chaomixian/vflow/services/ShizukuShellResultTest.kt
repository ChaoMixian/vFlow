package com.chaomixian.vflow.services

import android.os.Binder
import android.os.Parcel
import android.os.Parcelable
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShizukuShellResultTest {
    private val mib = 1024 * 1024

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

    @Test
    fun roundTripsTwoMiBThroughAidl() {
        assertSuccessfulAidlRoundTrip(2 * mib)
    }

    @Test
    fun roundTripsFourMiBThroughAidl() {
        assertSuccessfulAidlRoundTrip(4 * mib)
    }

    @Test
    fun roundTripsOutputLimitFailureThroughAidl() {
        val result = executeThroughAidl(4 * mib + 1, exitCode = 23)
        val prefix = "Error: Shell output exceeded 4194304 bytes\nstdout:\n"

        assertFalse(result.success)
        assertEquals(23, result.exitCode)
        assertTrue(result.output.take(160), result.output.startsWith(prefix))
        assertEquals(prefix.length + 4 * mib, result.output.length)
        assertTrue(result.output.drop(prefix.length).all { it == 'x' })
    }

    private fun assertSuccessfulAidlRoundTrip(bytes: Int) {
        val result = executeThroughAidl(bytes)

        assertTrue(result.output.take(160), result.success)
        assertEquals(0, result.exitCode)
        assertEquals(bytes, result.output.length)
        assertTrue(result.output.all { it == 'x' })
    }

    private fun executeThroughAidl(bytes: Int, exitCode: Int = 0): ShellManager.ShellCommandResult {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val service = ShizukuUserService(context)
        // A Binder without an attached interface forces the generated proxy to parcel the reply.
        val binder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
                service.onTransact(code, data, reply, flags)
        }
        val command = "head -c $bytes /dev/zero | tr '\\000' x; exit $exitCode"
        return IShizukuUserService.Stub.asInterface(binder).execWithLargeResult(command).result
    }
}
