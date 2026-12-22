package com.chaomixian.vflow.core.workflow.module.data

import android.content.ContextWrapper
import com.chaomixian.vflow.core.execution.ExecutionContext
import com.chaomixian.vflow.core.execution.ExecutionServices
import com.chaomixian.vflow.core.module.ExecutionResult
import com.chaomixian.vflow.core.types.VObjectFactory
import com.chaomixian.vflow.core.types.basic.VList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Stack

class TextProcessingModuleTest {

    @Test
    fun executeRegex_returnsFullMatchOrSelectedCapturingGroup() = runBlocking {
        val module = TextProcessingModule()
        val fullMatch = module.execute(createContext(
            sourceText = "A123B",
            pattern = "A(.*?)B",
            group = 0
        )) { }
        assertTrue(fullMatch is ExecutionResult.Success)
        assertEquals(
            listOf("A123B"),
            ((fullMatch as ExecutionResult.Success).outputs["result_list"] as VList).raw.map { it.asString() }
        )

        val firstGroup = module.execute(createContext(
            sourceText = "A123B",
            pattern = "A(.*?)B",
            group = 1
        )) { }
        assertTrue(firstGroup is ExecutionResult.Success)
        assertEquals(
            listOf("123"),
            ((firstGroup as ExecutionResult.Success).outputs["result_list"] as VList).raw.map { it.asString() }
        )
    }

    @Test
    fun executeRegex_returnsAllExtractedGroups() = runBlocking {
        val module = TextProcessingModule()
        val context = createContext(
            sourceText = "A123B C45D",
            pattern = "([A-Z])(\\d+)([A-Z])",
            group = 2
        )

        val result = module.execute(context) { }

        assertTrue(result is ExecutionResult.Success)
        val outputs = (result as ExecutionResult.Success).outputs
        val selectedGroupOutput = outputs["result_list"] as VList
        val allGroupsOutput = outputs["all_groups"] as VList
        assertEquals(listOf("123", "45"), selectedGroupOutput.raw.map { it.asString() })
        assertEquals(
            listOf("A123B", "A", "123", "B", "C45D", "C", "45", "D"),
            allGroupsOutput.raw.map { it.asString() }
        )
    }

    @Test
    fun regexOperation_exposesAllGroupsOutputDefinition() {
        val module = TextProcessingModule()
        val step = com.chaomixian.vflow.core.workflow.model.ActionStep(
            moduleId = TextProcessingModule().id,
            parameters = mapOf("operation" to TextProcessingModule.OP_REGEX)
        )

        val outputs = module.getDynamicOutputs(step, emptyList())

        assertTrue(outputs.any { it.id == "result_list" })
        assertTrue(outputs.any { it.id == "all_groups" })
    }

    private fun createContext(
        sourceText: String,
        pattern: String,
        group: Int
    ): ExecutionContext {
        return ExecutionContext(
            applicationContext = ContextWrapper(null),
            variables = mutableMapOf(
                "operation" to VObjectFactory.from(TextProcessingModule.OP_REGEX),
                "source_text" to VObjectFactory.from(sourceText),
                "regex_pattern" to VObjectFactory.from(pattern),
                "regex_group" to VObjectFactory.from(group)
            ),
            magicVariables = mutableMapOf(),
            services = ExecutionServices(),
            allSteps = emptyList(),
            currentStepIndex = 0,
            stepOutputs = mutableMapOf(),
            loopStack = Stack(),
            namedVariables = mutableMapOf(),
            workDir = File("build/test-workdir")
        )
    }
}
