package com.chaomixian.vflow.core.workflow.module.system

import com.chaomixian.vflow.core.workflow.model.ActionStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchAppModuleTest {

    private val module = LaunchAppModule()

    @Test
    fun `default app launch keeps intent path without shell privileges`() {
        val step = ActionStep(
            moduleId = module.id,
            parameters = mapOf(
                "packageName" to "com.example.app",
                "activityName" to "LAUNCH",
                "useAdb" to false
            )
        )

        assertFalse(usesShellLaunch(step))
        assertTrue(module.getRequiredPermissions(step).isEmpty())
    }

    @Test
    fun `missing or non boolean useAdb defaults to intent path`() {
        val missing = ActionStep(
            moduleId = module.id,
            parameters = mapOf("packageName" to "com.example.app")
        )
        val malformed = ActionStep(
            moduleId = module.id,
            parameters = mapOf("packageName" to "com.example.app", "useAdb" to "true")
        )

        assertFalse(usesShellLaunch(missing))
        assertFalse(usesShellLaunch(malformed))
        assertFalse(usesShellLaunch(null))
        assertTrue(module.getRequiredPermissions(missing).isEmpty())
        assertTrue(module.getRequiredPermissions(null).isEmpty())
    }

    @Test
    fun `explicit shell launch keeps shell path`() {
        val step = ActionStep(
            moduleId = module.id,
            parameters = mapOf(
                "packageName" to "com.example.app",
                "useAdb" to true
            )
        )

        assertTrue(usesShellLaunch(step))
    }

    @Test
    fun `cross user launch prefers launcher apps when profile is visible`() {
        assertEquals(
            CrossUserLaunchRoute.LAUNCHER_APPS,
            resolveCrossUserLaunchRoute(hasUserHandle = true, shellAvailable = false)
        )
        assertEquals(
            CrossUserLaunchRoute.LAUNCHER_APPS,
            resolveCrossUserLaunchRoute(hasUserHandle = true, shellAvailable = true)
        )
    }

    @Test
    fun `cross user launch falls back to shell only when profile is not visible`() {
        assertEquals(
            CrossUserLaunchRoute.SHELL,
            resolveCrossUserLaunchRoute(hasUserHandle = false, shellAvailable = true)
        )
    }

    @Test
    fun `cross user launch reports unavailable without profile or shell`() {
        assertEquals(
            CrossUserLaunchRoute.UNAVAILABLE,
            resolveCrossUserLaunchRoute(hasUserHandle = false, shellAvailable = false)
        )
    }
}
