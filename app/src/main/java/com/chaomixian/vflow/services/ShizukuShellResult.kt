package com.chaomixian.vflow.services

import android.os.Parcel
import android.os.Parcelable
import android.os.SharedMemory
import android.system.OsConstants.PROT_READ
import java.io.IOException

class ShizukuShellResult(val result: ShellManager.ShellCommandResult) : Parcelable {
    override fun describeContents(): Int =
        if (result.output.length > INLINE_MAX_CHARS) Parcelable.CONTENTS_FILE_DESCRIPTOR else 0

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        var reply = result
        val memory = if (result.output.length <= INLINE_MAX_CHARS) null else try {
            createOutputMemory(result.output)
        } catch (e: Exception) {
            reply = result.copy(output = "Error: Could not share shell output (${e.message})", success = false)
            null
        }
        memory.use {
            parcel.writeInt(reply.exitCode)
            parcel.writeBoolean(reply.success)
            // The parcel duplicates the descriptor. Close the service's copy after writing it.
            parcel.writeTypedObject(memory, flags)
            if (memory == null) parcel.writeString(reply.output)
        }
    }

    private fun createOutputMemory(output: String): SharedMemory {
        val memory = SharedMemory.create("vFlow Shell output", output.length * Char.SIZE_BYTES)
        try {
            val buffer = memory.mapReadWrite()
            try {
                buffer.asCharBuffer().put(output)
            } finally {
                SharedMemory.unmap(buffer)
            }
            if (!memory.setProtect(PROT_READ)) throw IOException("Could not protect shell output memory")
            return memory
        } catch (e: Exception) {
            memory.close()
            throw e
        }
    }

    companion object CREATOR : Parcelable.Creator<ShizukuShellResult> {
        private const val INLINE_MAX_CHARS = 16 * 1024

        override fun createFromParcel(parcel: Parcel): ShizukuShellResult {
            val exitCode = parcel.readInt()
            val success = parcel.readBoolean()
            val memory = parcel.readTypedObject(SharedMemory.CREATOR)
            val output = if (memory == null) {
                checkNotNull(parcel.readString())
            } else {
                memory.use {
                    val buffer = it.mapReadOnly()
                    try {
                        buffer.asCharBuffer().toString()
                    } finally {
                        SharedMemory.unmap(buffer)
                    }
                }
            }
            return ShizukuShellResult(ShellManager.ShellCommandResult(output, exitCode, success))
        }

        override fun newArray(size: Int): Array<ShizukuShellResult?> = arrayOfNulls(size)
    }
}
