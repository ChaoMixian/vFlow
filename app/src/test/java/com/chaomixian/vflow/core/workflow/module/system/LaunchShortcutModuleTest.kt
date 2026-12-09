package com.chaomixian.vflow.core.workflow.module.system

import com.chaomixian.vflow.core.workflow.model.ActionStep
import com.chaomixian.vflow.permissions.PermissionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaunchShortcutModuleTest {

    private val module = LaunchShortcutModule()

    @Test
    fun `explicit shizuku and root modes keep their original permissions`() {
        assertEquals(
            PermissionManager.SHIZUKU,
            LaunchShortcutModule.explicitPermissionForMode("shizuku")
        )
        assertEquals(
            PermissionManager.ROOT,
            LaunchShortcutModule.explicitPermissionForMode("root")
        )
    }

    @Test
    fun `explicit core modes keep their original permissions`() {
        assertEquals(
            PermissionManager.CORE,
            LaunchShortcutModule.explicitPermissionForMode("core")
        )
        assertEquals(
            PermissionManager.CORE_ROOT,
            LaunchShortcutModule.explicitPermissionForMode("core_root")
        )
    }

    @Test
    fun `auto mode falls back to configured shell permission`() {
        assertNull(LaunchShortcutModule.explicitPermissionForMode("auto"))
    }

    @Test
    fun `explicit modes expose exactly one privileged permission`() {
        mapOf(
            "shizuku" to PermissionManager.SHIZUKU,
            "root" to PermissionManager.ROOT,
            "core" to PermissionManager.CORE,
            "core_root" to PermissionManager.CORE_ROOT
        ).forEach { (mode, permission) ->
            val step = ActionStep(
                moduleId = module.id,
                parameters = mapOf("mode" to mode)
            )

            assertEquals("mode=$mode", listOf(permission), module.getRequiredPermissions(step))
        }
    }
}
