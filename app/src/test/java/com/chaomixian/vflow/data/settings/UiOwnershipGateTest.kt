package com.chaomixian.vflow.data.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 静态门禁：外观与 Overlay 偏好对象属于 data.settings，
 * 生产服务和 UI 代码不得再引用旧的 ui.common 位置。
 */
class UiOwnershipGateTest {

    @Test
    fun `appearance and overlay preferences no longer live in ui common`() {
        val uiCommon = File(mainSources(), "com/chaomixian/vflow/ui/common")

        assertFalse(
            "AppearanceManager must not remain in ui/common",
            File(uiCommon, "AppearanceManager.kt").exists()
        )
        assertFalse(
            "OverlayUiPreferences must not remain in ui/common",
            File(uiCommon, "OverlayUiPreferences.kt").exists()
        )
    }

    @Test
    fun `services do not import preference objects from the ui layer`() {
        val services = File(mainSources(), "com/chaomixian/vflow/services")
        assertTrue("Missing services sources: $services", services.isDirectory)

        val forbiddenImports = listOf(
            "import com.chaomixian.vflow.ui.common.AppearanceManager",
            "import com.chaomixian.vflow.ui.common.OverlayUiPreferences",
        )
        val offenders = services.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { file ->
                val text = file.readText()
                forbiddenImports.any { text.contains(it) }
            }
            .map { it.relativeTo(services).invariantSeparatorsPath }
            .toList()

        assertTrue(
            "Services must import preferences from data.settings: $offenders",
            offenders.isEmpty()
        )
    }

    private fun mainSources(): File {
        val candidates = listOf(
            File(projectRoot(), "app/src/main/java"),
            File("src/main/java"),
            File("../app/src/main/java"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Unable to locate app main sources from ${File(".").absolutePath}")
    }

    private fun projectRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "app").isDirectory) {
                return current
            }
            current = current.parentFile
        }
        return File(".").absoluteFile
    }
}
