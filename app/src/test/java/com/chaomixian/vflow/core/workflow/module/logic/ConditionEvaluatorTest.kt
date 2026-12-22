// 文件: test/java/com/chaomixian/vflow/core/workflow/module/logic/ConditionEvaluatorTest.kt
package com.chaomixian.vflow.core.workflow.module.logic

import com.chaomixian.vflow.core.types.VObject
import com.chaomixian.vflow.core.types.basic.*
import org.junit.Assert.*
import org.junit.Test

/**
 * ConditionEvaluator 单元测试
 *
 * 按操作符分组覆盖：弱类型/严格等于、数字比较、空值、文本、布尔、存在性，
 * 以及 NaN、无穷、浮点精度、VObject 包装类型等边界行为。
 */
class ConditionEvaluatorTest {

    @Test
    fun `equals coerces numbers from native and VObject inputs`() {
        assertTrue(ConditionEvaluator.evaluateCondition(42.0, OP_EQUALS, "42", null))
        assertTrue(ConditionEvaluator.evaluateCondition(VNumber(42.0), OP_EQUALS, "42", null))
        assertTrue(ConditionEvaluator.evaluateCondition("123", OP_EQUALS, 123.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VString("123"), OP_EQUALS, 123.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(3.14, OP_EQUALS, "3.14", null))
        assertTrue(ConditionEvaluator.evaluateCondition("3.14", OP_EQUALS, 3.14, null))
        assertTrue(ConditionEvaluator.evaluateCondition(-5.0, OP_EQUALS, "-5", null))
        assertTrue(ConditionEvaluator.evaluateCondition("-5", OP_EQUALS, -5.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(1e10, OP_EQUALS, "10000000000", null))
        assertTrue(ConditionEvaluator.evaluateCondition(3.14, OP_EQUALS, "03.14", null))
        assertTrue(ConditionEvaluator.evaluateCondition("", OP_EQUALS, 0.0, null))
    }

    @Test
    fun `equals coerces booleans from strings and numbers`() {
        assertTrue(ConditionEvaluator.evaluateCondition(true, OP_EQUALS, "true", null))
        assertTrue(ConditionEvaluator.evaluateCondition(false, OP_EQUALS, "false", null))
        assertTrue(ConditionEvaluator.evaluateCondition(true, OP_EQUALS, "1", null))
        assertTrue(ConditionEvaluator.evaluateCondition(false, OP_EQUALS, "0", null))
        assertTrue(ConditionEvaluator.evaluateCondition(true, OP_EQUALS, 1.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(false, OP_EQUALS, 0.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(true, OP_EQUALS, "yes", null))
        assertTrue(ConditionEvaluator.evaluateCondition(true, OP_EQUALS, "on", null))
        assertTrue(ConditionEvaluator.evaluateCondition(false, OP_EQUALS, "no", null))
        assertTrue(ConditionEvaluator.evaluateCondition(false, OP_EQUALS, "off", null))
        assertTrue(ConditionEvaluator.evaluateCondition(VNumber(0.0), OP_EQUALS, false, null))
        assertTrue(ConditionEvaluator.evaluateCondition(0.0, OP_EQUALS, VBoolean(false), null))
    }

    @Test
    fun `equals compares text case insensitively including unicode`() {
        assertTrue(ConditionEvaluator.evaluateCondition("hello", OP_EQUALS, "HELLO", null))
        assertTrue(ConditionEvaluator.evaluateCondition("Hello World", OP_EQUALS, "hello world", null))
        assertFalse(ConditionEvaluator.evaluateCondition("hello", OP_EQUALS, "world", null))
        assertTrue(ConditionEvaluator.evaluateCondition("你好", OP_EQUALS, "你好", null))
        assertTrue(ConditionEvaluator.evaluateCondition("HELLO", OP_EQUALS, "hello", null))
    }

    @Test
    fun `equals handles null unparseable strings and empty collections`() {
        assertTrue(ConditionEvaluator.evaluateCondition(VNull, OP_EQUALS, VNull, null))
        assertFalse(ConditionEvaluator.evaluateCondition(VNull, OP_EQUALS, 42.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition(42.0, OP_EQUALS, VNull, null))
        assertFalse(ConditionEvaluator.evaluateCondition("hello", OP_EQUALS, 0.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(emptyList<Any>(), OP_EQUALS, null, null))
    }

    @Test
    fun `equals compares lists and dictionaries`() {
        val list1 = listOf(1.0, 2.0, 3.0)
        val list2 = listOf(1.0, 2.0, 3.0)
        val list3 = listOf(1.0, 2.0)
        assertTrue(ConditionEvaluator.evaluateCondition(list1, OP_EQUALS, list2, null))
        assertFalse(ConditionEvaluator.evaluateCondition(list3, OP_EQUALS, list1, null))

        val map1 = mapOf("a" to 1.0, "b" to 2.0)
        val map2 = mapOf("a" to 1.0, "b" to 2.0)
        assertTrue(ConditionEvaluator.evaluateCondition(map1, OP_EQUALS, map2, null))
    }

    @Test
    fun `equals compares mixed VObject and native types`() {
        assertTrue(ConditionEvaluator.evaluateCondition(VNumber(42.0), OP_EQUALS, 42.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VBoolean(true), OP_EQUALS, true, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VString("test"), OP_EQUALS, "test", null))
    }

    @Test
    fun `equals never treats NaN as equal and compares infinities`() {
        val nan = Double.NaN
        assertFalse(ConditionEvaluator.evaluateCondition(nan, OP_EQUALS, nan, null))
        assertFalse(ConditionEvaluator.evaluateCondition(nan, OP_EQUALS, 0.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition(0.0, OP_EQUALS, nan, null))

        val infinity = Double.POSITIVE_INFINITY
        val negInfinity = Double.NEGATIVE_INFINITY
        assertTrue(ConditionEvaluator.evaluateCondition(infinity, OP_EQUALS, "Infinity", null))
        assertTrue(ConditionEvaluator.evaluateCondition(infinity, OP_NUM_GT, 1e308, null))
        assertTrue(ConditionEvaluator.evaluateCondition(negInfinity, OP_NUM_LT, -1e308, null))
    }

    @Test
    fun `equals does not hide floating point precision differences`() {
        val sum = 0.1 + 0.2
        assertFalse(ConditionEvaluator.evaluateCondition(sum.toString(), OP_EQUALS, "0.3", null))
        assertTrue(ConditionEvaluator.evaluateCondition(sum.toString(), OP_EQUALS, "0.30000000000000004", null))
    }

    @Test
    fun `not equals - loose type`() {
        assertFalse(ConditionEvaluator.evaluateCondition(42.0, OP_EQUALS, 43.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition(42.0, OP_EQUALS, "43", null))
        assertFalse(ConditionEvaluator.evaluateCondition("hello", OP_EQUALS, "world", null))
    }

    @Test
    fun `strict equals preserves number types`() {
        assertTrue(ConditionEvaluator.evaluateCondition(42.0, OP_STRICT_EQUALS, 42.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition(42, OP_STRICT_EQUALS, 42.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition(42.0, OP_STRICT_EQUALS, 42, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VNumber(42.0), OP_STRICT_EQUALS, 42.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(42.0, OP_STRICT_EQUALS, VNumber(42.0), null))
        assertFalse(ConditionEvaluator.evaluateCondition(VNumber(42.0), OP_STRICT_EQUALS, 42, null))
    }

    @Test
    fun `strict equals preserves string and boolean types`() {
        assertTrue(ConditionEvaluator.evaluateCondition("hello", OP_STRICT_EQUALS, "hello", null))
        assertTrue(ConditionEvaluator.evaluateCondition(VString("hello"), OP_STRICT_EQUALS, "hello", null))
        assertTrue(ConditionEvaluator.evaluateCondition("hello", OP_STRICT_EQUALS, VString("hello"), null))
        assertFalse(ConditionEvaluator.evaluateCondition("hello", OP_STRICT_EQUALS, "HELLO", null))
        assertTrue(ConditionEvaluator.evaluateCondition(true, OP_STRICT_EQUALS, true, null))
        assertTrue(ConditionEvaluator.evaluateCondition(false, OP_STRICT_EQUALS, false, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VBoolean(true), OP_STRICT_EQUALS, true, null))
        assertFalse(ConditionEvaluator.evaluateCondition(true, OP_STRICT_EQUALS, 1.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition(VString("42"), OP_STRICT_EQUALS, VNumber(42.0), null))
    }

    @Test
    fun `strict equals keeps number and string types apart`() {
        assertFalse(ConditionEvaluator.evaluateCondition(42.0, OP_STRICT_EQUALS, "42", null))
        assertFalse(ConditionEvaluator.evaluateCondition("42", OP_STRICT_EQUALS, 42.0, null))
    }

    @Test
    fun `strict equals compares lists and null`() {
        val list1 = VList(listOf(VNumber(1.0), VNumber(2.0), VNumber(3.0)))
        val list2 = VList(listOf(VNumber(1.0), VNumber(2.0), VNumber(3.0)))
        val list3 = VList(listOf(VNumber(1.0), VNumber(2.0)))
        assertTrue(ConditionEvaluator.evaluateCondition(list1, OP_STRICT_EQUALS, list2, null))
        assertTrue(ConditionEvaluator.evaluateCondition(list1, OP_STRICT_EQUALS, list1.raw, null))
        assertFalse(ConditionEvaluator.evaluateCondition(list1, OP_STRICT_EQUALS, list3, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VNull, OP_STRICT_EQUALS, VNull, null))
        assertFalse(ConditionEvaluator.evaluateCondition(VNull, OP_STRICT_EQUALS, 42.0, null))
    }

    @Test
    fun `greater than`() {
        assertTrue(ConditionEvaluator.evaluateCondition(10.0, OP_NUM_GT, 5.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(10.5, OP_NUM_GT, 10.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition(5.0, OP_NUM_GT, 10.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition(10.0, OP_NUM_GT, 10.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition("hello", OP_NUM_GT, 10.0, null))
    }

    @Test
    fun `greater than or equal`() {
        assertTrue(ConditionEvaluator.evaluateCondition(10.0, OP_NUM_GTE, 10.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(10.0, OP_NUM_GTE, 5.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition(5.0, OP_NUM_GTE, 10.0, null))
    }

    @Test
    fun `less than and less than or equal`() {
        assertTrue(ConditionEvaluator.evaluateCondition(5.0, OP_NUM_LT, 10.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition(10.0, OP_NUM_LT, 5.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(10.0, OP_NUM_LTE, 10.0, null))
        assertTrue(ConditionEvaluator.evaluateCondition(5.0, OP_NUM_LTE, 10.0, null))
        assertFalse(ConditionEvaluator.evaluateCondition(10.0, OP_NUM_LTE, 5.0, null))
    }

    @Test
    fun `between is inclusive and accepts reverse ranges`() {
        assertTrue(ConditionEvaluator.evaluateCondition(5.0, OP_NUM_BETWEEN, 1.0, 10.0))
        assertTrue(ConditionEvaluator.evaluateCondition(1.0, OP_NUM_BETWEEN, 1.0, 10.0))
        assertTrue(ConditionEvaluator.evaluateCondition(10.0, OP_NUM_BETWEEN, 1.0, 10.0))
        assertFalse(ConditionEvaluator.evaluateCondition(0.0, OP_NUM_BETWEEN, 1.0, 10.0))
        assertFalse(ConditionEvaluator.evaluateCondition(11.0, OP_NUM_BETWEEN, 1.0, 10.0))
        assertTrue(ConditionEvaluator.evaluateCondition(5.0, OP_NUM_BETWEEN, 10.0, 1.0))
    }

    @Test
    fun `between supports floats and rejects non numeric input`() {
        assertTrue(ConditionEvaluator.evaluateCondition(3.14, OP_NUM_BETWEEN, 3.0, 4.0))
        assertFalse(ConditionEvaluator.evaluateCondition("hello", OP_NUM_BETWEEN, 1.0, 10.0))
    }

    @Test
    fun `is empty covers strings and whitespace`() {
        assertTrue(ConditionEvaluator.evaluateCondition("", OP_IS_EMPTY, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VString(""), OP_IS_EMPTY, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(" ", OP_IS_EMPTY, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition("hello", OP_IS_EMPTY, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(VString("world"), OP_IS_EMPTY, null, null))
    }

    @Test
    fun `is empty covers lists and dictionaries`() {
        val emptyVList = VList(emptyList<VObject>())
        assertTrue(ConditionEvaluator.evaluateCondition(emptyList<Double>(), OP_IS_EMPTY, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(emptyVList, OP_IS_EMPTY, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(VList(listOf(VNumber(1.0), VNumber(2.0))), OP_IS_EMPTY, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(emptyMap<String, Any>(), OP_IS_EMPTY, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VDictionary(emptyMap()), OP_IS_EMPTY, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(mapOf("a" to 1), OP_IS_EMPTY, null, null))
    }

    @Test
    fun `is not empty reverses empty checks`() {
        assertFalse(ConditionEvaluator.evaluateCondition("", OP_IS_NOT_EMPTY, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition("hello", OP_IS_NOT_EMPTY, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(listOf(1.0), OP_IS_NOT_EMPTY, null, null))
    }

    @Test
    fun `zero tab and newline are not empty`() {
        assertFalse(ConditionEvaluator.evaluateCondition(0.0, OP_IS_EMPTY, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition("\t", OP_IS_EMPTY, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition("\n", OP_IS_EMPTY, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(" ", OP_IS_NOT_EMPTY, null, null))
    }

    @Test
    fun `contains and not contains`() {
        assertTrue(ConditionEvaluator.evaluateCondition("hello world", OP_CONTAINS, "world", null))
        assertTrue(ConditionEvaluator.evaluateCondition("Hello World", OP_CONTAINS, "world", null))
        assertFalse(ConditionEvaluator.evaluateCondition("hello", OP_CONTAINS, "xyz", null))
        assertTrue(ConditionEvaluator.evaluateCondition("hello", OP_NOT_CONTAINS, "xyz", null))
        assertFalse(ConditionEvaluator.evaluateCondition("hello world", OP_NOT_CONTAINS, "world", null))
    }

    @Test
    fun `starts with and ends with`() {
        assertTrue(ConditionEvaluator.evaluateCondition("Hello World", OP_STARTS_WITH, "hello", null))
        assertTrue(ConditionEvaluator.evaluateCondition("Hello", OP_STARTS_WITH, "He", null))
        assertFalse(ConditionEvaluator.evaluateCondition("World", OP_STARTS_WITH, "He", null))
        assertTrue(ConditionEvaluator.evaluateCondition("Hello World", OP_ENDS_WITH, "World", null))
        assertTrue(ConditionEvaluator.evaluateCondition("test.txt", OP_ENDS_WITH, ".txt", null))
        assertFalse(ConditionEvaluator.evaluateCondition("test.txt", OP_ENDS_WITH, ".png", null))
    }

    @Test
    fun `matches regex covers normal invalid empty and escaped patterns`() {
        assertTrue(ConditionEvaluator.evaluateCondition("hello123", OP_MATCHES_REGEX, "\\d+", null))
        assertTrue(ConditionEvaluator.evaluateCondition("abc@email.com", OP_MATCHES_REGEX, "[a-z]+@[a-z]+\\.[a-z]+", null))
        assertFalse(ConditionEvaluator.evaluateCondition("hello", OP_MATCHES_REGEX, "\\d+", null))
        assertFalse(ConditionEvaluator.evaluateCondition("test", OP_MATCHES_REGEX, "[invalid(", null))
        assertFalse(ConditionEvaluator.evaluateCondition("", OP_MATCHES_REGEX, ".+", null))
        assertTrue(ConditionEvaluator.evaluateCondition("hello.world", OP_MATCHES_REGEX, "\\.", null))
    }

    @Test
    fun `is true covers booleans and truthy strings`() {
        assertTrue(ConditionEvaluator.evaluateCondition(true, OP_IS_TRUE, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VBoolean(true), OP_IS_TRUE, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(false, OP_IS_TRUE, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition("true", OP_IS_TRUE, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition("TRUE", OP_IS_TRUE, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition("1", OP_IS_TRUE, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition("yes", OP_IS_TRUE, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition("false", OP_IS_TRUE, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition("hello", OP_IS_TRUE, null, null))
    }

    @Test
    fun `is false covers booleans and numbers`() {
        assertTrue(ConditionEvaluator.evaluateCondition(false, OP_IS_FALSE, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VBoolean(false), OP_IS_FALSE, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(true, OP_IS_FALSE, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(0.0, OP_IS_FALSE, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(1.0, OP_IS_FALSE, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(-1.0, OP_IS_FALSE, null, null))
    }

    @Test
    fun `exists and not exists distinguish null and VNull`() {
        assertTrue(ConditionEvaluator.evaluateCondition(42.0, OP_EXISTS, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition("hello", OP_EXISTS, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VString("test"), OP_EXISTS, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(null, OP_EXISTS, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(VNull, OP_EXISTS, null, null))
        assertTrue(ConditionEvaluator.evaluateCondition(null, OP_NOT_EXISTS, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(VNull, OP_NOT_EXISTS, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(42.0, OP_NOT_EXISTS, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition("", OP_NOT_EXISTS, null, null))
    }

    @Test
    fun `VNull follows existence and numeric operator rules`() {
        assertTrue(ConditionEvaluator.evaluateCondition(VNull, OP_EXISTS, null, null))
        assertFalse(ConditionEvaluator.evaluateCondition(VNull, OP_EQUALS, "test", null))
        assertFalse(ConditionEvaluator.evaluateCondition(VNull, OP_NUM_GT, 0.0, null))
    }
}
