package com.chaomixian.vflow.core.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.RandomAccessFile

class LogTailTest {
    @get:Rule val files = TemporaryFolder()

    @Test
    fun `keeps an empty file and a file at the byte limit intact`() {
        val file = files.newFile()
        assertEquals(LogTail("", truncated = false), file.readLogTail())

        val text = "a".repeat(256 * 1024 - 4) + "🚀"
        file.writeText(text)
        assertEquals(text, file.readLogTail().text)
        assertFalse(file.readLogTail().truncated)
    }

    @Test
    fun `skips only the incomplete UTF-8 character at the start of the tail`() {
        val file = files.newFile()
        for (cut in 1..3) {
            val suffix = "中🚀\n" + "a".repeat(256 * 1024 - 8 - (4 - cut))
            file.writeText("old\n🚀$suffix")

            val tail = file.readLogTail()

            assertTrue(tail.truncated)
            assertEquals(suffix, tail.text)
        }
    }

    @Test
    fun `reads only the last 256 KiB even when the file exceeds integer size`() {
        val file = files.newFile()
        val suffix = "x".repeat(256 * 1024 - 4) + "终\n"
        RandomAccessFile(file, "rw").use { output ->
            output.seek(Int.MAX_VALUE.toLong())
            output.write("old\n$suffix".toByteArray())
        }

        assertEquals(LogTail(suffix, truncated = true), file.readLogTail())
    }
}
