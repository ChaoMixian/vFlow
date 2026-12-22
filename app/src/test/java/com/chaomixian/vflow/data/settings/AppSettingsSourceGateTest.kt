package com.chaomixian.vflow.data.settings

import org.junit.Assert.assertEquals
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

    private val booleanSettingsKeys = listOf(
        "accessibilityDisguiseEnabled",
        "accessibilityGuardEnabled",
        "permission_guardian_enabled",
        "accessibility_overlay_keep_alive_enabled",
        "autoEnableAccessibility",
        "core_auto_start_enabled",
        "forceKeepAliveEnabled",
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
    fun `boolean settings keys only appear in AppSettings per key`() {
        val mainSources = File(projectRoot(), "app/src/main/java")
        assertTrue("Missing app sources: $mainSources", mainSources.isDirectory)

        booleanSettingsKeys.forEach { key ->
            val offenders = mainSources.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .filter { it.name != "AppSettings.kt" }
                .filter { file -> file.readText().contains("\"$key\"") }
                .map { it.relativeTo(mainSources).path }
                .toList()

            assertTrue(
                "Boolean settings key literal \"$key\" leaked outside AppSettings.kt: $offenders",
                offenders.isEmpty()
            )
        }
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
            "getBoolean(\"accessibilityDisguiseEnabled\"",
            "getBoolean(\"accessibilityGuardEnabled\"",
            "getBoolean(\"permission_guardian_enabled\"",
            "getBoolean(\"accessibility_overlay_keep_alive_enabled\"",
            "getBoolean(\"autoEnableAccessibility\"",
            "getBoolean(\"core_auto_start_enabled\"",
            "getBoolean(\"forceKeepAliveEnabled\"",
            "putBoolean(\"accessibilityDisguiseEnabled\"",
            "putBoolean(\"accessibilityGuardEnabled\"",
            "putBoolean(\"permission_guardian_enabled\"",
            "putBoolean(\"accessibility_overlay_keep_alive_enabled\"",
            "putBoolean(\"autoEnableAccessibility\"",
            "putBoolean(\"core_auto_start_enabled\"",
            "putBoolean(\"forceKeepAliveEnabled\"",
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

    @Test
    fun `legacy guard key constant is confined to the migration read`() {
        val source = readMainSource("com/chaomixian/vflow/data/settings/AppSettings.kt")
        val migrationBody = functionBody(source, "private fun migrateLegacyGuardSettingIfNeeded()")
        val nonDeclarationUsages = source.lines()
            .filter { it.contains("KEY_ACCESSIBILITY_GUARD_ENABLED") }
            .filterNot { it.contains("internal const val") }

        assertEquals(2, nonDeclarationUsages.size)
        nonDeclarationUsages.forEach { line ->
            assertTrue(
                "Legacy guard key usage outside migration helper: ${line.trim()}",
                migrationBody.contains(line.trim())
            )
        }
    }

    @Test
    fun `services do not import ui viewmodel`() {
        val servicesSources = File(
            projectRoot(),
            "app/src/main/java/com/chaomixian/vflow/services"
        )
        assertTrue("Missing services sources: $servicesSources", servicesSources.isDirectory)

        val offenders = servicesSources.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.readText().contains("import com.chaomixian.vflow.ui.viewmodel") }
            .map { it.name }
            .toList()

        assertTrue("services must not depend on ui.viewmodel: $offenders", offenders.isEmpty())
    }

    private fun readMainSource(relativePath: String): String {
        val file = File(projectRoot(), "app/src/main/java/$relativePath")
        assertTrue("Missing source: $file", file.isFile)
        return file.readText()
    }

    private fun functionBody(source: String, signature: String): String {
        val signatureStart = source.indexOf(signature)
        assertTrue("Missing function signature: $signature", signatureStart >= 0)
        val bodyStart = source.indexOf('{', signatureStart)
        assertTrue("Missing function body: $signature", bodyStart >= 0)
        var depth = 0
        for (index in bodyStart until source.length) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(bodyStart, index + 1)
                }
            }
        }
        error("Unbalanced function body for $signature")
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
