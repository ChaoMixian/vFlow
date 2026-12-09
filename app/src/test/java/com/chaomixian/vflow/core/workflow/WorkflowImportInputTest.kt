package com.chaomixian.vflow.core.workflow

import com.google.gson.JsonSyntaxException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

class WorkflowImportInputTest {
    private val parser = WorkflowJsonImportParser()

    @Test
    fun `short reads with no declared length accept exactly the byte limit`() {
        val bytes = """{"name":"测试😀"}""".encodeToByteArray()
        val input = UnknownLengthStream(bytes)

        val result = parser.parseImportStream(input, bytes.size)

        assertEquals("测试😀", result.workflows.single().name)
        assertEquals(bytes.size, input.bytesRead)
        assertTrue(input.closed)
    }

    @Test
    fun `limits unknown length input to one byte beyond the limit even for valid JSON prefix`() {
        val valid = """{"name":"测试😀"}"""
        val limit = valid.encodeToByteArray().size
        for (suffix in listOf(" ", " followed by additional bytes")) {
            val input = UnknownLengthStream((valid + suffix).encodeToByteArray())

            assertThrows(WorkflowImportTooLarge::class.java) { parser.parseImportStream(input, limit) }

            assertEquals(limit + 1, input.bytesRead)
            assertTrue(input.closed)
        }
    }

    @Test
    fun `rejects truncated and corrupt JSON and invalid UTF-8`() {
        for (json in listOf("""{"workflows":[{"id":"one"}""", """{"name" "bad"}""", "{} {}")) {
            val input = UnknownLengthStream(json.encodeToByteArray())
            assertThrows(JsonSyntaxException::class.java) { parser.parseImportStream(input) }
            assertTrue(input.closed)
        }
        val invalidUtf8 = UnknownLengthStream(byteArrayOf(0xC3.toByte(), 0x28))
        assertThrows(JsonSyntaxException::class.java) { parser.parseImportStream(invalidUtf8) }
        assertTrue(invalidUtf8.closed)
    }

    @Test
    fun `cancellation during reading closes the stream and stops before reading again`() {
        val input = UnknownLengthStream("""{"id":"one"}""".encodeToByteArray())
        assertThrows(CancellationException::class.java) {
            parser.parseImportStream(input) {
                if (input.bytesRead > 0) throw CancellationException()
            }
        }
        assertEquals(2, input.bytesRead)
        assertTrue(input.closed)
    }

    @Test
    fun `bounded preparation preserves all four legacy formats`() {
        val rootWorkflow = """{"id":"flow","_meta":{"name":"旧工作流","version":"2.0"}}"""
        val nestedWorkflow = """{"id":"flow","name":"旧工作流","version":"2.0","folderId":"child"}"""
        val folder = """{"id":"child","name":"子目录","parentId":"parent"}"""
        val backup = """{"folders":[{"id":"parent","name":"父目录"},$folder],"workflows":[$nestedWorkflow]}"""
        val formats = listOf(rootWorkflow, "[$rootWorkflow]", """{"folder":$folder,"workflows":[$nestedWorkflow]}""", backup)

        val parsed = formats.map { parser.parseImportStream(UnknownLengthStream(it.encodeToByteArray())) }

        parsed.forEach {
            val workflow = it.workflows.single()
            assertEquals("flow", workflow.id)
            assertEquals("旧工作流", workflow.name)
            assertEquals("2.0", workflow.version)
        }
        assertNull(parsed[0].workflows.single().folderId)
        assertTrue(parsed[1].folders.isEmpty())
        assertEquals("child", parsed[2].folders.single().id)
        assertEquals("parent", parsed[3].folders.last().parentId)
        assertEquals("child", parsed[3].workflows.single().folderId)
    }

    private class UnknownLengthStream(private val bytes: ByteArray) : InputStream() {
        var bytesRead = 0
            private set
        var closed = false
            private set

        override fun read(): Int = if (bytesRead == bytes.size) -1 else bytes[bytesRead++].toInt() and 0xff

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (bytesRead == bytes.size) return -1
            val count = minOf(length, 2, bytes.size - bytesRead)
            bytes.copyInto(buffer, offset, bytesRead, bytesRead + count)
            bytesRead += count
            return count
        }

        override fun close() {
            closed = true
        }
    }
}
