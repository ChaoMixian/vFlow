package com.chaomixian.vflow.extension

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalModuleRegistrationPlanTest {
    @Test
    fun `same module id across providers keeps the first provider after sorting`() {
        val plan = planExternalRegistrations(
            discovered = listOf(
                candidate("com.example.z", "ZProvider", "shared.module"),
                candidate("com.example.a", "AProvider", "shared.module")
            ),
            lookupExisting = { null }
        )

        assertEquals(1, plan.accepted.size)
        assertEquals("com.example.a", plan.accepted.single().providerPackage)
        assertEquals("AProvider", plan.accepted.single().providerClassName)

        val rejected = plan.rejected.single()
        assertEquals("shared.module", rejected.moduleId)
        assertEquals("com.example.z", rejected.providerPackage)
        assertEquals("ZProvider", rejected.providerClassName)
        assertEquals("com.example.a", rejected.existingProviderPackage)
        assertEquals("AProvider", rejected.existingProviderClassName)
        assertTrue(rejected.reason.contains("shared.module"))
        assertTrue(rejected.reason.contains("com.example.a/AProvider"))
    }

    @Test
    fun `same package sorts by provider class name`() {
        val plan = planExternalRegistrations(
            discovered = listOf(
                candidate("com.example.provider", "ZProvider", "shared.module"),
                candidate("com.example.provider", "AProvider", "shared.module")
            ),
            lookupExisting = { null }
        )

        assertEquals("AProvider", plan.accepted.single().providerClassName)
        assertEquals("ZProvider", plan.rejected.single().providerClassName)
    }

    @Test
    fun `built-in conflict produces no registration and reports the existing source`() {
        val plan = planExternalRegistrations(
            discovered = listOf(
                candidate("com.example.provider", "Provider", "builtin.click")
            ),
            lookupExisting = { moduleId ->
                if (moduleId == "builtin.click") {
                    ExistingRegistration(source = "built-in ClickModule")
                } else {
                    null
                }
            }
        )

        assertTrue(plan.accepted.isEmpty())
        val rejected = plan.rejected.single()
        assertEquals("builtin.click", rejected.moduleId)
        assertEquals("com.example.provider", rejected.providerPackage)
        assertEquals("Provider", rejected.providerClassName)
        assertEquals("built-in ClickModule", rejected.existingModuleSource)
        assertNull(rejected.existingProviderPackage)
        assertTrue(rejected.reason.contains("builtin.click"))
        assertTrue(rejected.reason.contains("built-in ClickModule"))
    }

    private fun candidate(
        providerPackage: String,
        providerClassName: String,
        moduleId: String
    ): DiscoveredExternalModule {
        val spec = ExternalModuleSpec(
            moduleId = moduleId,
            moduleVersion = "1.0",
            name = moduleId,
            description = "Test module"
        )
        return DiscoveredExternalModule(
            providerPackage = providerPackage,
            providerClassName = providerClassName,
            manifest = ProviderManifest(
                providerPackage = providerPackage,
                providerName = providerClassName,
                providerVersion = "1.0",
                modules = listOf(spec)
            ),
            spec = spec
        )
    }
}
