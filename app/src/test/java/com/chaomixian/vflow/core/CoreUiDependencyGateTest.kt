package com.chaomixian.vflow.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 静态门禁：核心日志与遥测层不得反向依赖 UI 层。
 */
class CoreUiDependencyGateTest {

    private val guardedPackages = listOf(
        "core/logging",
        "core/telemetry",
    )

    @Test
    fun `core logging and telemetry do not import ui packages`() {
        val mainSources = File(projectRoot(), "app/src/main/java")
        assertTrue("Missing app sources: $mainSources", mainSources.isDirectory)

        val offenders = guardedPackages.flatMap { relativeDir ->
            val dir = File(mainSources, "com/chaomixian/vflow/$relativeDir")
            assertTrue("Missing guarded sources: $dir", dir.isDirectory)
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .filter { file ->
                    file.readLines().any { line ->
                        line.trimStart().startsWith("import com.chaomixian.vflow.ui.")
                    }
                }
                .map { it.relativeTo(mainSources).invariantSeparatorsPath }
                .toList()
        }

        assertTrue(
            "core/logging and core/telemetry must not import the ui layer: $offenders",
            offenders.isEmpty()
        )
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
