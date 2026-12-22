package com.chaomixian.vflow.core.module

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModuleIdUniquenessTest {
    private val sourceRoot = listOf(
        File("src/main/java"),
        File("../app/src/main/java")
    ).firstOrNull { it.isDirectory }
        ?: error("Unable to locate app main sources from ${File(".").absolutePath}")

    private val moduleIdPattern =
        Regex("override\\s+val\\s+id(?:\\s*:\\s*String)?\\s*=\\s*\"([^\"]+)\"")

    @Test
    fun `module ids declared in source are unique`() {
        val declaredIds = kotlinSourceFiles()
            .flatMap { file ->
                moduleIdPattern.findAll(file.readText()).map { match ->
                    file.relativeTo(sourceRoot).invariantSeparatorsPath to match.groupValues[1]
                }
            }
            .toList()

        assertTrue("Expected to discover module IDs in source", declaredIds.size > 100)

        val duplicates = duplicateIds(declaredIds.map { it.second })
        val duplicateDeclarations = declaredIds.filter { it.second in duplicates }
        assertTrue(
            "Module IDs must be unique, duplicated: $duplicateDeclarations",
            duplicates.isEmpty()
        )
    }

    @Test
    fun `canonical module id literals only live in ModuleIds`() {
        val canonicalIds = listOf(ModuleIds.CREATE_VARIABLE, ModuleIds.VOICE_TRIGGER)
        val offenders = kotlinSourceFiles()
            .filter { it.name != "ModuleIds.kt" }
            .flatMap { file ->
                val text = file.readText()
                canonicalIds
                    .filter { id -> text.contains("\"$id\"") || text.contains("'$id'") }
                    .map { "${file.relativeTo(sourceRoot).invariantSeparatorsPath}: $it" }
            }
            .toList()

        assertTrue(
            "Canonical module ID literals must only appear in ModuleIds.kt: $offenders",
            offenders.isEmpty()
        )
    }

    private fun kotlinSourceFiles(): Sequence<File> =
        sourceRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }
}
