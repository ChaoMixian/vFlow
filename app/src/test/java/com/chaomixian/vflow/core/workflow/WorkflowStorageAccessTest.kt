package com.chaomixian.vflow.core.workflow

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WorkflowStorageAccessTest {
    @Test
    fun `production workflow storage is only accessed by the repository`() {
        val sourceRoot = listOf(
            File("src/main/java"),
            File("../app/src/main/java")
        ).firstOrNull { it.isDirectory }
            ?: error("Unable to locate app main sources from ${File(".").absolutePath}")

        val offenders = sourceRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "WorkflowRepository.kt" }
            .filter { file ->
                file.readText().let {
                    it.contains("\"vflow_workflows\"") || it.contains("'vflow_workflows'")
                }
            }
            .map { it.relativeTo(sourceRoot).invariantSeparatorsPath }
            .toList()

        assertTrue(
            "Direct workflow storage access must go through WorkflowRepository: $offenders",
            offenders.isEmpty()
        )
    }
}
