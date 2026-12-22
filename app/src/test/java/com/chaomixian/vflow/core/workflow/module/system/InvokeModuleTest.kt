package com.chaomixian.vflow.core.workflow.module.system

import com.chaomixian.vflow.core.types.basic.VBoolean
import com.chaomixian.vflow.core.types.basic.VNull
import com.chaomixian.vflow.core.types.basic.VNumber
import com.chaomixian.vflow.core.types.basic.VString
import com.chaomixian.vflow.core.workflow.model.ActionStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InvokeModuleTest {

    @Test
    fun `coerce intent extra keeps VObject raw values and number types`() {
        assertEquals("Boss", coerceIntentExtraValue(VString("Boss")))
        assertEquals(true, coerceIntentExtraValue(VBoolean(true)))

        val integer = coerceIntentExtraValue(VNumber(10))
        assertTrue(integer is Int)
        assertEquals(10, integer)

        val decimal = coerceIntentExtraValue(VNumber(3.14))
        assertTrue(decimal is Double)
        assertEquals(3.14, decimal)
    }

    @Test
    fun `coerce intent extra preserves string smart inference and maps VNull to null`() {
        assertEquals(10, coerceIntentExtraValue("10"))
        assertEquals(true, coerceIntentExtraValue("true"))
        assertEquals("Boss", coerceIntentExtraValue("Boss"))
        assertNull(coerceIntentExtraValue(VNull))
    }

    @Test
    fun `invoke modes stay on app uid without shell privileges`() {
        val module = InvokeModule()

        listOf("uri", "activity", "broadcast", "service").forEach { mode ->
            val step = ActionStep(
                moduleId = module.id,
                parameters = mapOf("mode" to mode)
            )
            assertTrue("mode=$mode", module.getRequiredPermissions(step).isEmpty())
        }

        assertTrue(module.getRequiredPermissions(null).isEmpty())
    }
}
