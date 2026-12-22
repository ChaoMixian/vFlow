package com.chaomixian.vflow.data.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 静态门禁：关键设置的键名字面量只允许出现在 AppSettings.kt，
 * 且 AUTO 执行分支必须把 core_root 视为 root。
 */
class AppSettingsSourceGateTest {

    private val settingsKeys = listOf(
        "preferred_core_launch_mode",
        "default_shell_mode",
        "mutual_keep_alive_enabled",
    )

    @Test
    fun `settings keys only appear in AppSettings`() {
        val mainSources = File(projectRoot(), "app/src/main/java")
        assertTrue("Missing app sources: $mainSources", mainSources.isDirectory)

        val offenders = mainSources.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.name != "AppSettings.kt" }
            .flatMap { file ->
                val text = file.readText()
                settingsKeys.filter { key -> text.contains("\"$key\"") }
                    .map { key -> "${file.relativeTo(mainSources)} -> $key" }
            }
            .toList()

        assertTrue("Settings key literals leaked outside AppSettings.kt: $offenders", offenders.isEmpty())
    }

    @Test
    fun `auto execution treats core root as root`() {
        val bridge = readMainSource("com/chaomixian/vflow/services/VFlowCoreBridge.kt")
        assertTrue(
            "VFlowCoreBridge AUTO must treat CORE_ROOT as root",
            bridge.contains("ShellPreferenceMode.CORE_ROOT")
        )

        val module = readMainSource(
            "com/chaomixian/vflow/core/workflow/module/core/CoreShellCommandModule.kt"
        )
        assertTrue(
            "CoreShellCommandModule AUTO must treat CORE_ROOT as root",
            module.contains("ShellPreferenceMode.CORE_ROOT")
        )
        assertTrue(
            "CoreShellCommandModule AUTO must request CORE_ROOT permission",
            module.contains("PermissionManager.CORE_ROOT")
        )
    }

    @Test
    fun `no production source parses the settings keys directly`() {
        val mainSources = File(projectRoot(), "app/src/main/java")
        val directAccess = listOf(
            "getString(\"default_shell_mode\"",
            "getString(\"preferred_core_launch_mode\"",
            "getBoolean(\"mutual_keep_alive_enabled\"",
        )

        val offenders = mainSources.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.name != "AppSettings.kt" }
            .filter { file ->
                val text = file.readText()
                directAccess.any { text.contains(it) }
            }
            .map { it.relativeTo(mainSources).path }
            .toList()

        assertFalse("Direct settings parsing remains: $offenders", offenders.isNotEmpty())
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
