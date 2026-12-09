package com.chaomixian.vflow.services

import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.Parcelable
import android.os.RemoteException
import android.os.TransactionTooLargeException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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

    @Test
    fun fallsBackWhenTheGeneratedProxyReceivesAnUnknownTransaction() {
        val binder = legacyBinder { false }
        val result = IShizukuUserService.Stub.asInterface(binder).execShizukuShellCommand("printf legacy")

        assertEquals(ShellManager.ShellCommandResult("legacy", 0, true), result)
    }

    @Test
    fun fallsBackWhenTheBinderReportsTheNewMethodIsUnimplemented() {
        val binder = legacyBinder { throw RemoteException("Method execWithLargeResult is unimplemented.") }
        val result = IShizukuUserService.Stub.asInterface(binder)
            .execShizukuShellCommand("printf failed >&2; exit 23")

        assertEquals(ShellManager.ShellCommandResult("Error (code 23): failed", 23, false), result)
    }

    @Test
    fun fallsBackWhenTheBinderThrowsAnUnknownTransactionException() {
        val binder = legacyBinder { throw IllegalStateException("Unknown transaction code") }
        val result = IShizukuUserService.Stub.asInterface(binder).execShizukuShellCommand("printf legacy")

        assertEquals(ShellManager.ShellCommandResult("legacy", 0, true), result)
    }

    @Test
    fun fallsBackWhenTheLocalServiceLacksTheNewMethod() {
        val service = object : IShizukuUserService.Default() {
            override fun execWithLargeResult(command: String?): ShizukuShellResult {
                throw NoSuchMethodError("execWithLargeResult")
            }

            override fun execWithResult(command: String?) = newService().execWithResult(command)
        }

        assertEquals(ShellManager.ShellCommandResult("legacy", 0, true), service.execShizukuShellCommand("printf legacy"))
    }

    @Test
    fun reportsWhenTheLegacyServiceCannotFitTheOutputInItsReply() {
        val service = IShizukuUserService.Stub.asInterface(legacyBinder { false })
        val result = service.execShizukuShellCommand("head -c ${2 * mib} /dev/zero | tr '\\000' x; exit 0")

        assertEquals("Error: Shell output exceeded the legacy Binder reply limit", result.output)
        assertEquals(0, result.exitCode)
        assertFalse(result.success)
    }

    @Test
    fun reportsAnOversizedLegacyTransactionWithoutRetryingIt() {
        var legacyCalls = 0
        val service = object : IShizukuUserService.Default() {
            override fun execWithLargeResult(command: String?): ShizukuShellResult? = null

            override fun execWithResult(command: String?): Bundle {
                legacyCalls++
                throw TransactionTooLargeException("Legacy transaction exceeded Binder limits")
            }
        }
        val result = service.execShizukuShellCommand("printf once")

        assertEquals("Error: Shell command or output exceeded the legacy Binder transaction limit", result.output)
        assertEquals(-1, result.exitCode)
        assertFalse(result.success)
        assertEquals(1, legacyCalls)
    }

    @Test
    fun doesNotRetryWhenTheNewMethodMayAlreadyHaveExecuted() {
        val service = object : IShizukuUserService.Default() {
            override fun execWithLargeResult(command: String?): ShizukuShellResult {
                throw TransactionTooLargeException("The large-result transaction failed")
            }

            override fun execWithResult(command: String?) = error("The command must not run twice")
        }

        assertThrows(TransactionTooLargeException::class.java) { service.execShizukuShellCommand("printf once") }
    }

    private fun assertSuccessfulAidlRoundTrip(bytes: Int) {
        val result = executeThroughAidl(bytes)

        assertTrue(result.output.take(160), result.success)
        assertEquals(0, result.exitCode)
        assertEquals(bytes, result.output.length)
        assertTrue(result.output.all { it == 'x' })
    }

    private fun executeThroughAidl(bytes: Int, exitCode: Int = 0): ShellManager.ShellCommandResult {
        val service = newService()
        // A Binder without an attached interface forces the generated proxy to parcel the reply.
        val binder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
                service.onTransact(code, data, reply, flags)
        }
        val command = "head -c $bytes /dev/zero | tr '\\000' x; exit $exitCode"
        return IShizukuUserService.Stub.asInterface(binder).execShizukuShellCommand(command)
    }

    private fun newService() = ShizukuUserService(InstrumentationRegistry.getInstrumentation().targetContext)

    private fun legacyBinder(onLargeResult: () -> Boolean): IBinder {
        val service = newService()
        return object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
                if (code == IBinder.FIRST_CALL_TRANSACTION + 8) onLargeResult()
                else service.onTransact(code, data, reply, flags)
        }
    }
}
