package com.chaomixian.vflow.core.module

import com.chaomixian.vflow.core.workflow.module.scripted.ModuleManifest
import com.chaomixian.vflow.core.workflow.module.scripted.ScriptedModule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ModuleRegistryTest {
    @Before
    fun setUp() {
        ModuleRegistry.reset()
    }

    @After
    fun tearDown() {
        setInitializing(false)
        ModuleRegistry.reset()
    }

    @Test
    fun `new id is registered`() {
        val module = module("test.registry.new")

        val outcome = ModuleRegistry.register(module)

        assertEquals(ModuleRegistry.RegistrationOutcome.REGISTERED, outcome)
        assertSame(module, ModuleRegistry.getModule(module.id))
    }

    @Test
    fun `runtime duplicate is rejected and keeps the original instance`() {
        val original = module("test.registry.duplicate", "original")
        val duplicate = module("test.registry.duplicate", "duplicate")
        assertEquals(ModuleRegistry.RegistrationOutcome.REGISTERED, ModuleRegistry.register(original))

        val outcome = ModuleRegistry.register(duplicate)

        assertEquals(ModuleRegistry.RegistrationOutcome.DUPLICATE, outcome)
        assertSame(original, ModuleRegistry.getModule(original.id))
    }

    @Test
    fun `built-in initialization duplicate throws`() {
        val moduleId = "test.registry.initialization"
        ModuleRegistry.register(module(moduleId))
        setInitializing(true)

        val error = assertThrows(IllegalStateException::class.java) {
            ModuleRegistry.register(module(moduleId, "duplicate during initialization"))
        }

        assertTrue(error.message.orEmpty().contains(moduleId))
    }

    private fun module(id: String, name: String = id): ScriptedModule =
        ScriptedModule(
            manifest = ModuleManifest(
                id = id,
                name = name,
                description = "Module registry test fixture"
            ),
            scriptContent = ""
        )

    private fun setInitializing(value: Boolean) {
        val field = ModuleRegistry::class.java.getDeclaredField("isInitializing")
        field.isAccessible = true
        field.setBoolean(ModuleRegistry, value)
    }
}
