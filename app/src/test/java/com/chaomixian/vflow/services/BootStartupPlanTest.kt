package com.chaomixian.vflow.services

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootStartupPlanTest {

    @Test
    fun `trigger service starts for every switch combination`() {
        booleanCombinations().forEach { (guardian, core) ->
            val actions = bootActions(
                BootStartupSettings(
                    accessibilityGuardEnabled = guardian,
                    coreAutoStartEnabled = core,
                )
            )
            assertTrue(actions.startTriggerService)
        }
    }

    @Test
    fun `permission guardian follows accessibility guard switch`() {
        assertFalse(guardianStarted(accessibilityGuardEnabled = false))
        assertTrue(guardianStarted(accessibilityGuardEnabled = true))
    }

    @Test
    fun `core follows core auto start switch`() {
        assertFalse(coreStarted(coreAutoStartEnabled = false))
        assertTrue(coreStarted(coreAutoStartEnabled = true))
    }

    @Test
    fun `disabled switches start only the trigger service`() {
        val actions = bootActions(
            BootStartupSettings(
                accessibilityGuardEnabled = false,
                coreAutoStartEnabled = false,
            )
        )

        assertTrue(actions.startTriggerService)
        assertFalse(actions.startPermissionGuardian)
        assertFalse(actions.startCore)
    }

    @Test
    fun `enabled switches start all components`() {
        val actions = bootActions(
            BootStartupSettings(
                accessibilityGuardEnabled = true,
                coreAutoStartEnabled = true,
            )
        )

        assertTrue(actions.startTriggerService)
        assertTrue(actions.startPermissionGuardian)
        assertTrue(actions.startCore)
    }

    private fun guardianStarted(accessibilityGuardEnabled: Boolean): Boolean =
        bootActions(
            BootStartupSettings(
                accessibilityGuardEnabled = accessibilityGuardEnabled,
                coreAutoStartEnabled = false,
            )
        ).startPermissionGuardian

    private fun coreStarted(coreAutoStartEnabled: Boolean): Boolean =
        bootActions(
            BootStartupSettings(
                accessibilityGuardEnabled = false,
                coreAutoStartEnabled = coreAutoStartEnabled,
            )
        ).startCore

    private fun booleanCombinations(): List<Pair<Boolean, Boolean>> =
        listOf(
            false to false,
            false to true,
            true to false,
            true to true,
        )
}
