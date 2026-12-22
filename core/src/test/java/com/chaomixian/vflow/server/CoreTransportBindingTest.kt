package com.chaomixian.vflow.server

import com.chaomixian.vflow.server.common.Config
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CoreTransportBindingTest {
    @Test
    fun `master tcp binding uses ipv4 loopback`() {
        assertEquals("127.0.0.1", Config.LOCALHOST)
        assertEquals(Config.LOCALHOST, Config.BIND_ADDRESS)
    }

    @Test
    fun `production kotlin sources do not contain wildcard bind literals`() {
        val repoRoot = findRepoRoot()
        val sourceRoots = listOf(
            File(repoRoot, "core/src/main"),
            File(repoRoot, "app/src/main")
        )
        assertTrue(
            "Expected production source roots to exist: $sourceRoots",
            sourceRoots.all { it.isDirectory }
        )

        val offenders = sourceRoots.asSequence()
            .flatMap { it.walkTopDown() }
            .filter { it.isFile && it.extension == "kt" }
            .filter { file ->
                file.readText().let { text ->
                    text.contains("\"0.0.0.0\"") || text.contains("'0.0.0.0'")
                }
            }
            .map { it.relativeTo(repoRoot).invariantSeparatorsPath }
            .toList()

        assertTrue(
            "Production Kotlin sources must not contain 0.0.0.0 literals: $offenders",
            offenders.isEmpty()
        )
    }

    private fun findRepoRoot(): File {
        var directory: File? = File(".").absoluteFile
        while (directory != null) {
            if (File(directory, "settings.gradle.kts").isFile &&
                File(directory, "core/src/main").isDirectory &&
                File(directory, "app/src/main").isDirectory
            ) {
                return directory
            }
            directory = directory.parentFile
        }
        error("Unable to locate repository root from ${File(".").absolutePath}")
    }
}
