package com.chaomixian.vflow.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PackageDirectoryConsistencyTest {
    private val appRoot = listOf(
        File("."),
        File("app"),
        File("../app")
    ).firstOrNull { File(it, "src/main/java").isDirectory }
        ?: error("Unable to locate app sources from ${File(".").absolutePath}")

    private val sourceRoots = listOf("src/main/java", "src/test/java")
        .map { File(appRoot, it) }
        .filter { it.isDirectory }

    private val packagePattern = Regex(
        """^[\t ]*package[\t ]+([A-Za-z0-9_.`]+)""",
        RegexOption.MULTILINE
    )

    @Test
    fun `source files live in directories matching their package`() {
        assertTrue(
            "Unable to locate app source roots from ${File(".").absolutePath}",
            sourceRoots.isNotEmpty()
        )

        val scannedFiles = sourceRoots.flatMap { root -> kotlinSourceFiles(root).toList() }
        assertTrue("Expected to discover Kotlin source files", scannedFiles.isNotEmpty())

        val violations = scannedFiles.mapNotNull { file ->
            val root = sourceRoots.first { file.startsWith(it) }
            val relativePath = file.relativeTo(appRoot).invariantSeparatorsPath
            val expectedPackage = file.parentFile.relativeTo(root)
                .invariantSeparatorsPath
                .replace('/', '.')
            val actualPackage = packagePattern.find(file.readText())
                ?.groupValues
                ?.get(1)
                ?: "<missing>"

            if (actualPackage == expectedPackage) {
                null
            } else {
                "$relativePath: expected package '$expectedPackage', actual '$actualPackage'"
            }
        }

        assertTrue(
            "Package declarations must match source directories:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    private fun kotlinSourceFiles(root: File): Sequence<File> =
        root.walkTopDown()
            .onEnter { it.name != "build" }
            .filter { it.isFile && it.extension == "kt" }
}
