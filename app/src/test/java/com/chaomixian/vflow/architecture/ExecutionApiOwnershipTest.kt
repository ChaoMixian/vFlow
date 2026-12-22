package com.chaomixian.vflow.architecture

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 静态门禁：执行 API 只能投影 [com.chaomixian.vflow.core.execution.WorkflowExecutor]
 * 的实例句柄，不得恢复阶段 A/B 已删除的影子实现。
 */
class ExecutionApiOwnershipTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val appRoot = listOf(
        File("."),
        File("app"),
        File("../app")
    ).firstOrNull { File(it, "src/main/java").isDirectory }
        ?: error("Unable to locate app sources from ${File(".").absolutePath}")

    private val apiRoot = File(appRoot, "src/main/java/com/chaomixian/vflow/api")

    @Test
    fun `api sources do not retain legacy execution implementation`() {
        val violations = scanForbiddenLegacyCode(kotlinSources(apiRoot), appRoot)

        assertTrue(
            "Execution API must not call WorkflowExecutor.execute, rebuild execution state, " +
                "or generate exec- ids:\n" + violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun `completed status is only assigned by terminal state mapping`() {
        val violations = scanCompletedAssignments(kotlinSources(apiRoot), appRoot)

        assertTrue(
            "execution status may only become COMPLETED through terminal state mapping:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun `gate detects violations in temporary sources`() {
        val root = temp.newFolder("api")
        File(root, "LegacyExecution.kt").writeText(
            """
            package com.chaomixian.vflow.api.server

            class LegacyExecution {
                fun start() {
                    WorkflowExecutor.execute(workflow, context, null)
                    val id = "exec-" + java.util.UUID.randomUUID()
                    executionLogs[id] = emptyList()
                    handleExecutionError()
                    status = ExecutionStatus.COMPLETED
                }
            }
            """.trimIndent()
        )

        val violations = scanForbiddenLegacyCode(kotlinSources(root), root)
        val completedViolations = scanCompletedAssignments(kotlinSources(root), root)

        assertTrue(violations.any { it.contains("WorkflowExecutor") })
        assertTrue(violations.any { it.contains("exec-") })
        assertTrue(violations.any { it.contains("executionLogs") })
        assertTrue(violations.any { it.contains("handleExecutionError") })
        assertTrue(completedViolations.any { it.contains("COMPLETED") })
    }

    private fun scanForbiddenLegacyCode(files: Sequence<File>, base: File): List<String> =
        files.flatMap { file ->
            val text = file.readText()
            forbiddenPatterns.flatMap { pattern ->
                pattern.findAll(text).map { match ->
                    "${displayPath(file, base)}:${lineNumber(text, match.range.first)}: " +
                        "forbidden '${pattern.pattern}'"
                }.toList()
            }
        }.toList()

    private fun scanCompletedAssignments(files: Sequence<File>, base: File): List<String> =
        files.flatMap { file ->
            val text = file.readText()
            val terminalFunctions = functionRanges(text)
                .filter { (name, _) -> name in TERMINAL_MAPPING_FUNCTIONS }

            completedAssignmentPattern.findAll(text).mapNotNull { match ->
                val offset = match.range.first
                if (terminalFunctions.any { offset in it.second }) {
                    null
                } else {
                    "${displayPath(file, base)}:${lineNumber(text, offset)}: " +
                        "unconditional COMPLETED assignment outside a terminal mapping function"
                }
            }.toList()
        }.toList()

    private fun displayPath(file: File, base: File): String =
        runCatching { file.relativeTo(base).invariantSeparatorsPath }.getOrDefault(file.path)

    private fun kotlinSources(root: File): Sequence<File> =
        root.walkTopDown()
            .onEnter { it.name != "build" }
            .filter { it.isFile && it.extension == "kt" }

    private fun lineNumber(text: String, offset: Int): Int =
        text.take(offset).count { it == '\n' } + 1

    /**
     * 返回源码中顶层/成员函数的 `(名称, 函数体区间)`；用于限制 COMPLETED 赋值位置。
     */
    private fun functionRanges(text: String): List<Pair<String, IntRange>> =
        functionPattern.findAll(text).mapNotNull { match ->
            val bodyStart = text.indexOf('{', match.range.first)
            if (bodyStart < 0) return@mapNotNull null
            var depth = 0
            var bodyEnd = -1
            for (index in bodyStart until text.length) {
                when (text[index]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            bodyEnd = index
                            break
                        }
                    }
                }
            }
            if (bodyEnd < 0) null else match.groupValues[1] to (bodyStart..bodyEnd)
        }.toList()

    private companion object {
        val forbiddenPatterns = listOf(
            Regex("""WorkflowExecutor\s*\.\s*execute\s*\("""),
            Regex("""handleExecutionError"""),
            Regex("""executionLogs"""),
            Regex("""["']exec-"""),
            Regex("\\bexec-\\$")
        )

        val completedAssignmentPattern = Regex(
            """(?m)^[\t ]*status[\t ]*=[\t ]*ExecutionStatus\.COMPLETED\b"""
        )

        val functionPattern = Regex(
            """(?m)^[\t ]*(?:(?:private|internal|protected|public|override|suspend)[\t ]+)*fun[\t ]+""" +
                """(?:[A-Za-z_][A-Za-z0-9_.<>]*\.)?([A-Za-z_][A-Za-z0-9_]*)"""
        )

        val TERMINAL_MAPPING_FUNCTIONS = setOf("toTerminal", "applyState")
    }
}
