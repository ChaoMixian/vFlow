package com.chaomixian.vflow.services

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 静态门禁：AUTO 启动策略必须走纯策略与 AppSettings，不得在启动器中直接读偏好。
 */
class CoreLauncherSourceGateTest {

    @Test
    fun `core launcher does not parse preferences directly`() {
        val source = readMainSource("com/chaomixian/vflow/services/CoreLauncher.kt")

        assertFalse(
            "CoreLauncher must not contain the raw preference key",
            source.contains("preferred_core_launch_mode")
        )
        assertFalse(
            "CoreLauncher must not open SharedPreferences directly",
            source.contains("getSharedPreferences(")
        )
        assertTrue(
            "CoreLauncher AUTO must use CoreLaunchPolicy",
            source.contains("CoreLaunchPolicy.decide")
        )
    }

    @Test
    fun `core launch policy has no android dependency`() {
        val source = readMainSource(
            "com/chaomixian/vflow/data/settings/CoreLaunchPolicy.kt"
        )

        assertFalse(
            "CoreLaunchPolicy must stay pure JVM code",
            Regex("(?m)^\\s*import\\s+android\\.").containsMatchIn(source)
        )
    }

    private fun readMainSource(relativePath: String): String {
        val file = File(projectRoot(), "app/src/main/java/$relativePath")
        assertTrue("Missing source: $file", file.isFile)
        return file.readText()
    }

    private fun projectRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "app").isDirectory) {
                return current
            }
            current = current.parentFile
        }
        error("Cannot locate project root from ${System.getProperty("user.dir")}")
    }
}
