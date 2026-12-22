package com.chaomixian.vflow.core.workflow

import com.chaomixian.vflow.core.workflow.model.Workflow
import com.chaomixian.vflow.core.workflow.model.WorkflowFolder
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject

class WorkflowJsonImportParser(
    @Suppress("UNUSED_PARAMETER") gson: Gson = Gson()
) {
    data class ParsedImport(
        val workflows: List<Workflow>,
        val folders: List<WorkflowFolder> = emptyList()
    )

    private val codec = WorkflowJsonCodec()

    fun parse(jsonString: String): ParsedImport {
        val root = codec.parseJson(jsonString)
        return when {
            root.isJsonArray -> ParsedImport(
                workflows = parseWorkflowList(root)
            )
            root.isJsonObject -> parseObject(root.asJsonObject)
            else -> ParsedImport(emptyList())
        }
    }

    private fun parseObject(data: JsonObject): ParsedImport {
        return when {
            data.has("folders") && data.has("workflows") -> ParsedImport(
                workflows = parseWorkflowList(data.get("workflows")),
                folders = parseFolderList(data.get("folders"))
            )
            data.has("folder") && data.has("workflows") -> ParsedImport(
                workflows = parseWorkflowList(data.get("workflows")),
                folders = listOf(parseFolder(data.get("folder")))
            )
            data.has("workflows") -> ParsedImport(
                workflows = parseWorkflowList(data.get("workflows"))
            )
            else -> ParsedImport(
                workflows = listOf(parseWorkflow(data))
            )
        }
    }

    private fun parseWorkflowList(rawValue: JsonElement?): List<Workflow> {
        if (rawValue == null || !rawValue.isJsonArray) {
            return emptyList()
        }
        return rawValue.asJsonArray.mapNotNull { codec.parseImportWorkflow(it) }
    }

    private fun parseFolderList(rawValue: JsonElement?): List<WorkflowFolder> {
        if (rawValue == null || !rawValue.isJsonArray) {
            return emptyList()
        }
        return rawValue.asJsonArray.mapNotNull { codec.parseImportFolder(it) }
    }

    private fun parseWorkflow(rawValue: JsonElement): Workflow {
        return codec.parseImportWorkflow(rawValue)
            ?: codec.parseImportWorkflow(JsonObject())!!
    }

    private fun parseFolder(rawValue: JsonElement): WorkflowFolder {
        return codec.parseImportFolder(rawValue) ?: WorkflowFolder(name = "")
    }
}
