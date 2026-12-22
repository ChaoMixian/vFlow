// 文件: test/java/com/chaomixian/vflow/core/types/VObjectPropertyTest.kt
package com.chaomixian.vflow.core.types

import com.chaomixian.vflow.core.types.basic.*
import com.chaomixian.vflow.core.types.complex.VFile
import com.chaomixian.vflow.core.types.complex.VImage
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Base64

/**
 * VObject 属性系统测试
 * 验证新架构的魔法变量功能
 */
class VObjectPropertyTest {

    @Test
    fun `test VString length property and aliases`() {
        val str = VString("Hello")
        listOf("length", "长度", "len").forEach { alias ->
            val length = str.getProperty(alias)
            assertNotNull(length)
            assertTrue(length is VNumber)
            assertEquals(5.0, (length as VNumber).raw.toDouble(), 0.01)
        }
    }

    @Test
    fun `test VString uppercase property and alias`() {
        val str = VString("hello")
        val upper = str.getProperty("uppercase")
        assertNotNull(upper)
        assertTrue(upper is VString)
        assertEquals("HELLO", (upper as VString).raw)

        val chineseUpper = str.getProperty("大写")
        assertNotNull(chineseUpper)
        assertEquals("HELLO", (chineseUpper as VString).raw)
    }

    @Test
    fun `test VString case sensitive property access`() {
        val str = VString("Hello")
        // 大小写敏感：小写可以匹配
        assertEquals(5.0, str.getProperty("length")?.asNumber() ?: 0.0, 0.01)
        // 大写无法匹配（大小写敏感）
        assertNull(str.getProperty("LENGTH"))
        assertNull(str.getProperty("Length"))
        assertNull(str.getProperty("LeNgTh"))
    }

    @Test
    fun `test VNumber int property and alias`() {
        val num = VNumber(3.14)
        val intVal = num.getProperty("int")
        assertNotNull(intVal)
        assertTrue(intVal is VNumber)
        assertEquals(3.0, (intVal as VNumber).raw.toDouble(), 0.01)

        val chineseInt = num.getProperty("整数")
        assertNotNull(chineseInt)
        assertEquals(3.0, (chineseInt as VNumber).raw.toDouble(), 0.01)
    }

    @Test
    fun `test VNumber round property`() {
        val num = VNumber(3.7)
        val rounded = num.getProperty("round")
        assertNotNull(rounded)
        assertEquals(4.0, (rounded as VNumber).raw.toDouble(), 0.01)
    }

    @Test
    fun `test VNumber abs property handles negative values`() {
        val num = VNumber(-5.5)
        val absVal = num.getProperty("abs")
        assertNotNull(absVal)
        assertEquals(5.5, (absVal as VNumber).raw.toDouble(), 0.01)

        val negative = VNumber(-10.0)
        assertEquals(10.0, (negative.getProperty("abs") as VNumber).raw.toDouble(), 0.01)
    }

    @Test
    fun `test VBoolean not property alias and double negation`() {
        val bool = VBoolean(true)
        val notVal = bool.getProperty("not")
        assertNotNull(notVal)
        assertTrue(notVal is VBoolean)
        assertFalse((notVal as VBoolean).raw)

        val chineseNot = bool.getProperty("非")
        assertNotNull(chineseNot)
        assertFalse((chineseNot as VBoolean).raw)

        val doubleNot = bool.getProperty("not")?.getProperty("not")
        assertTrue((doubleNot as VBoolean).raw)
    }

    @Test
    fun `test VNull safe navigation`() {
        val nullObj = VNull
        val prop1 = nullObj.getProperty("anyProperty")
        val prop2 = prop1?.getProperty("anotherProperty")

        // VNull 的任何属性都返回 VNull 自身
        assertSame(VNull, prop1)
        assertSame(VNull, prop2)
    }

    @Test
    fun `test property doesn't exist returns null`() {
        val str = VString("Hello")
        val nonExistent = str.getProperty("nonExistentProperty")
        assertNull(nonExistent)
    }

    @Test
    fun `test VImage base64 property`() {
        val file = File.createTempFile("vflow-image-property", ".png")
        file.writeBytes(byteArrayOf(0x01, 0x23, 0x45, 0x67))
        try {
            val image = VImage(file.toURI().toString())
            val base64 = image.getProperty("base64")

            assertNotNull(base64)
            assertTrue(base64 is VString)
            assertEquals(
                Base64.getEncoder().encodeToString(byteArrayOf(0x01, 0x23, 0x45, 0x67)),
                (base64 as VString).raw
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun `test VImage base64 property metadata`() {
        assertTrue(VTypeRegistry.IMAGE.properties.any { it.name == "base64" })
        assertEquals(VTypeRegistry.STRING, VTypeRegistry.getPropertyType(VTypeRegistry.IMAGE.id, "base64"))
    }

    @Test
    fun `test VFile properties from uri and absolute path`() {
        val file = File.createTempFile("vflow-file-property", ".txt")
        file.writeText("hello")
        try {
            val vFile = VFile(file.toURI().toString(), "text/plain")

            assertEquals(file.path, vFile.getProperty("path")?.asString())
            assertEquals(file.name, vFile.getProperty("name")?.asString())
            assertEquals("txt", vFile.getProperty("extension")?.asString())
            assertEquals("text/plain", vFile.getProperty("mimeType")?.asString())
            assertEquals(5.0, vFile.getProperty("size")?.asNumber() ?: 0.0, 0.01)
            assertEquals(Base64.getEncoder().encodeToString("hello".toByteArray()), vFile.getProperty("base64")?.asString())
            assertEquals("hello", vFile.getProperty("content")?.asString())
            assertEquals("hello", vFile.getProperty("文件内容")?.asString())

            val fromPath = VFile(file.absolutePath)
            assertEquals(file.absolutePath, fromPath.asString())
            assertEquals(file.absolutePath, fromPath.getProperty("path")?.asString())
            assertEquals(file.name, fromPath.getProperty("name")?.asString())
            assertEquals("txt", fromPath.getProperty("extension")?.asString())
            assertEquals("text/plain", fromPath.getProperty("mimeType")?.asString())
            assertEquals(5.0, fromPath.getProperty("size")?.asNumber() ?: 0.0, 0.01)
            assertEquals(Base64.getEncoder().encodeToString("hello".toByteArray()), fromPath.getProperty("base64")?.asString())
            assertEquals("hello", fromPath.getProperty("content")?.asString())
        } finally {
            file.delete()
        }
    }

    @Test
    fun `test VFile property metadata`() {
        assertTrue(VTypeRegistry.FILE.properties.any { it.name == "base64" })
        assertEquals(VTypeRegistry.STRING, VTypeRegistry.getPropertyType(VTypeRegistry.FILE.id, "base64"))
        assertEquals(VTypeRegistry.STRING, VTypeRegistry.getPropertyType(VTypeRegistry.FILE.id, "content"))
        assertEquals(VTypeRegistry.NUMBER, VTypeRegistry.getPropertyType(VTypeRegistry.FILE.id, "size"))
    }

    @Test
    fun `test VString chained property access`() {
        val str = VString("hello")
        // hello -> uppercase -> "HELLO" -> lowercase -> "hello"
        val upper = str.getProperty("uppercase")
        assertNotNull(upper)
        val lower = upper?.getProperty("lowercase")
        assertNotNull(lower)
        assertEquals("hello", (lower as VString).raw)
    }

    @Test
    fun `test VString isempty property`() {
        val emptyStr = VString("")
        assertTrue((emptyStr.getProperty("isempty") as VBoolean).raw)

        val nonEmptyStr = VString("hello")
        assertFalse((nonEmptyStr.getProperty("isempty") as VBoolean).raw)
    }

    @Test
    fun `test VString trim property aliases parser and edge cases`() {
        val str1 = VString("  hello  ")
        val trimmed1 = str1.getProperty("trim")
        assertNotNull(trimmed1)
        assertEquals("hello", (trimmed1 as VString).raw)

        val str2 = VString("　hello　")
        val trimmed2 = str2.getProperty("trim")
        assertNotNull(trimmed2)
        assertEquals("hello", (trimmed2 as VString).raw)

        val str3 = VString("  world  ")
        val trimmed3 = str3.getProperty("去除首尾空格")
        assertNotNull(trimmed3)
        assertEquals("world", (trimmed3 as VString).raw)

        val spacesOnly = VString("     ").getProperty("trim")
        assertNotNull(spacesOnly)
        assertEquals("", (spacesOnly as VString).raw)

        val middle = VString("  hello world  ").getProperty("trim")
        assertNotNull(middle)
        assertEquals("hello world", (middle as VString).raw)

        val parser = com.chaomixian.vflow.core.types.parser.TemplateParser("{{result.trim}}")
        val segments = parser.parse()
        assertEquals(1, segments.size)
        val variable = segments[0] as com.chaomixian.vflow.core.types.parser.TemplateSegment.Variable
        assertEquals(listOf("result", "trim"), variable.path)

        val chineseParser = com.chaomixian.vflow.core.types.parser.TemplateParser("{{result.去除首尾空格}}")
        val chineseSegments = chineseParser.parse()
        assertEquals(1, chineseSegments.size)
        val chineseVariable = chineseSegments[0] as com.chaomixian.vflow.core.types.parser.TemplateSegment.Variable
        assertEquals(listOf("result", "去除首尾空格"), chineseVariable.path)
    }

    @Test
    fun `test VString removeSpaces property and English alias`() {
        // 测试去除所有空格
        val str = VString("  hello world  ")
        val result = str.getProperty("removeSpaces")
        assertNotNull(result)
        assertEquals("helloworld", (result as VString).raw)

        // 测试保留中间的多个空格
        val str2 = VString("a   b")
        val result2 = str2.getProperty("removeSpaces")
        assertNotNull(result2)
        assertEquals("ab", (result2 as VString).raw)
        val aliasResult = VString("hello world").getProperty("remove_space")
        assertNotNull(aliasResult)
        assertEquals("helloworld", (aliasResult as VString).raw)
    }

    @Test
    fun `test VNumber length property aliases and chained access`() {
        val num1 = VNumber(3.14)
        val length1 = num1.getProperty("length")
        assertNotNull(length1)
        assertTrue(length1 is VNumber)
        assertEquals(1.0, (length1 as VNumber).raw.toDouble(), 0.01) // 3.14.toLong() = 3, "3".length = 1

        val num2 = VNumber(100.0)
        val length2 = num2.getProperty("length")
        assertEquals(3.0, (length2 as VNumber).raw.toDouble(), 0.01) // 100.toLong() = 100, "100".length = 3

        val num3 = VNumber(-5.5)
        val length3 = num3.getProperty("length")
        assertEquals(2.0, (length3 as VNumber).raw.toDouble(), 0.01) // -5.5.toLong() = -5, "-5".length = 2

        val chineseLength = VNumber(123.45).getProperty("长度")
        assertNotNull(chineseLength)
        assertEquals(3.0, (chineseLength as VNumber).raw.toDouble(), 0.01)

        val abbreviatedLength = VNumber(42.0).getProperty("len")
        assertNotNull(abbreviatedLength)
        assertEquals(2.0, (abbreviatedLength as VNumber).raw.toDouble(), 0.01)

        val text = VString("Hello")
        val lengthOfText = text.getProperty("length")
        assertNotNull(lengthOfText)
        val lengthOfLength = lengthOfText?.getProperty("length")
        assertNotNull(lengthOfLength)
        assertEquals(1.0, (lengthOfLength as VNumber).raw.toDouble(), 0.01) // "5"的长度是1
    }
}
