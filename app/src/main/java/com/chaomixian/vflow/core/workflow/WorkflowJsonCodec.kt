package com.chaomixian.vflow.core.workflow

import com.chaomixian.vflow.core.types.VObject
import com.chaomixian.vflow.core.types.serialization.VObjectGsonAdapter
import com.chaomixian.vflow.core.workflow.model.ActionStep
import com.chaomixian.vflow.core.workflow.model.Workflow
import com.chaomixian.vflow.core.workflow.model.WorkflowFolder
import com.chaomixian.vflow.core.workflow.model.WorkflowReentryBehavior
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.UUID

internal fun normalizeJsonElementValue(element: JsonElement?): Any? {
    if (element == null || element.isJsonNull) return null

    return when {
        element.isJsonObject -> {
            LinkedHashMap<String, Any?>().apply {
                element.asJsonObject.entrySet().forEach { (key, value) ->
                    put(key, normalizeJsonElementValue(value))
                }
            }
        }
        element.isJsonArray -> element.asJsonArray.map { item ->
            normalizeJsonElementValue(item)
        }
        element.isJsonPrimitive -> {
            val primitive = element.asJsonPrimitive
            when {
                primitive.isBoolean -> primitive.asBoolean
                primitive.isNumber -> primitive.asNumber
                primitive.isString -> primitive.asString
                else -> null
            }
        }
        else -> null
    }
}

internal fun normalizedObjectMap(value: Any?): Map<String, Any?>? {
    val map = value as? Map<*, *> ?: return null
    return LinkedHashMap<String, Any?>().apply {
        map.forEach { (key, nestedValue) ->
            key?.toString()?.let { put(it, nestedValue) }
        }
    }
}

internal fun normalizedObjectMapList(value: Any?): List<Map<String, Any?>>? {
    val list = value as? List<*> ?: return null
    return list.mapNotNull(::normalizedObjectMap)
}

internal class WorkflowJsonCodec {
    data class DecodedWorkflowList(
        val workflows: List<Workflow>,
        val records: Map<String, JsonElement>,
        val errors: List<String>
    )

    private val gson = GsonBuilder()
        .registerTypeHierarchyAdapter(VObject::class.java, VObjectGsonAdapter())
        .create()

    fun encode(workflows: List<Workflow>): String = gson.toJson(workflows)

    fun parseJson(json: String): JsonElement = JsonParser.parseString(json)

    fun decodeStoredList(json: String): DecodedWorkflowList {
        val root = parseJson(json)
        check(root.isJsonArray) { "workflow_list is not a JSON array" }

        val records = linkedMapOf<String, JsonElement>()
        val errors = mutableListOf<String>()
        val workflows = root.asJsonArray.mapIndexedNotNull { index, element ->
            try {
                parseStoredWorkflow(element).also { workflow ->
                    records.putIfAbsent(workflow.id, element)
                }
            } catch (e: Exception) {
                errors += "record $index: ${e.javaClass.simpleName}"
                null
            }
        }
        return DecodedWorkflowList(workflows, records, errors)
    }

    fun parseStoredWorkflow(element: JsonElement): Workflow {
        val record = element.asJsonObjectOrNull()
            ?: throw IllegalStateException("Workflow record is not a JSON object")
        return decodeWorkflow(record)
    }

    fun parseImportWorkflow(element: JsonElement): Workflow? {
        val record = element.asJsonObjectOrNull() ?: return null
        return decodeWorkflow(record, honorMeta = true, sanitize = true)
    }

    fun parseImportFolder(element: JsonElement): WorkflowFolder? {
        val record = element.asJsonObjectOrNull() ?: return null
        return WorkflowFolder(
            id = record.getString("id")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            name = record.getString("name") ?: "",
            parentId = record.getString("parentId"),
            order = record.getInt("order") ?: 0,
            createdAt = record.getLong("createdAt")?.takeIf { it > 0 } ?: System.currentTimeMillis(),
            modifiedAt = record.getLong("modifiedAt")?.takeIf { it > 0 } ?: System.currentTimeMillis()
        )
    }

    private fun decodeWorkflow(
        data: JsonObject,
        honorMeta: Boolean = false,
        sanitize: Boolean = false
    ): Workflow {
        val meta = if (honorMeta) data.getObject("_meta") else null
        val legacyTriggerConfigs = buildList {
            data.getMapList("triggerConfigs")?.let { addAll(it) }
            data.getMap("triggerConfig")?.let { add(it) }
        }
        val normalizedContent = WorkflowNormalizer.normalize(
            triggers = data.getActionSteps("triggers"),
            steps = data.getActionSteps("steps"),
            legacyTriggerConfigs = legacyTriggerConfigs
        )

        val workflow = Workflow(
            id = data.getString("id")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            name = data.getString("name")
                ?.takeIf { it.isNotBlank() }
                ?: meta?.getString("name")
                ?.takeIf { it.isNotBlank() }
                ?: "未命名工作流",
            triggers = normalizedContent.triggers,
            steps = normalizedContent.steps,
            isEnabled = data.getBoolean("isEnabled") ?: true,
            isFavorite = data.getBoolean("isFavorite") ?: false,
            wasEnabledBeforePermissionsLost = data.getBoolean("wasEnabledBeforePermissionsLost") ?: false,
            folderId = data.getString("folderId"),
            order = data.getInt("order") ?: 0,
            shortcutName = data.getString("shortcutName"),
            shortcutIconRes = data.getString("shortcutIconRes"),
            cardIconRes = WorkflowVisuals.normalizeIconResName(data.getString("cardIconRes")),
            cardThemeColor = WorkflowVisuals.normalizeThemeColorHex(data.getString("cardThemeColor")),
            modifiedAt = data.getLong("modifiedAt")?.takeIf { it > 0 } ?: System.currentTimeMillis(),
            version = data.getString("version")
                ?.takeIf { it.isNotBlank() }
                ?: meta?.getString("version")
                ?.takeIf { it.isNotBlank() }
                ?: "1.0.0",
            vFlowLevel = data.getInt("vFlowLevel")
                ?.takeIf { it > 0 }
                ?: meta?.getInt("vFlowLevel")
                ?.takeIf { it > 0 }
                ?: 1,
            description = data.getString("description") ?: meta?.getString("description") ?: "",
            author = data.getString("author") ?: meta?.getString("author") ?: "",
            homepage = data.getString("homepage") ?: meta?.getString("homepage") ?: "",
            tags = data.getStringList("tags") ?: meta?.getStringList("tags") ?: emptyList(),
            maxExecutionTime = data.getInt("maxExecutionTime"),
            reentryBehavior = WorkflowReentryBehavior.fromStoredValue(data.getString("reentryBehavior"))
        )
        return if (sanitize) sanitizeWorkflow(workflow) else workflow
    }

    private fun sanitizeWorkflow(workflow: Workflow): Workflow {
        val description: String? = workflow.description
        val author: String? = workflow.author
        val homepage: String? = workflow.homepage
        val tags: List<String>? = workflow.tags
        val triggers: List<ActionStep>? = workflow.triggers
        val steps: List<ActionStep>? = workflow.steps
        val reentryBehavior: WorkflowReentryBehavior? = workflow.reentryBehavior

        return workflow.copy(
            id = workflow.id.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            name = workflow.name.takeIf { it.isNotBlank() } ?: "未命名工作流",
            triggers = triggers ?: emptyList(),
            steps = steps ?: emptyList(),
            folderId = workflow.folderId?.takeIf { it.isNotBlank() },
            cardIconRes = WorkflowVisuals.normalizeIconResName(workflow.cardIconRes),
            cardThemeColor = WorkflowVisuals.normalizeThemeColorHex(workflow.cardThemeColor),
            modifiedAt = workflow.modifiedAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
            version = workflow.version.takeIf { it.isNotBlank() } ?: "1.0.0",
            vFlowLevel = workflow.vFlowLevel.takeIf { it > 0 } ?: 1,
            description = description?.takeIf { it.isNotBlank() } ?: "",
            author = author?.takeIf { it.isNotBlank() } ?: "",
            homepage = homepage?.takeIf { it.isNotBlank() } ?: "",
            tags = tags ?: emptyList(),
            reentryBehavior = WorkflowReentryBehavior.fromStoredValue(
                reentryBehavior?.storedValue
            )
        )
    }

    private fun JsonElement.asJsonObjectOrNull(): JsonObject? {
        return if (isJsonObject) asJsonObject else null
    }

    private fun JsonObject.getObject(name: String): JsonObject? {
        val element = get(name) ?: return null
        return if (element.isJsonObject) element.asJsonObject else null
    }

    private fun JsonObject.getString(name: String): String? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return null
        return element.asString
    }

    private fun JsonObject.getBoolean(name: String): Boolean? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive) return null
        return runCatching { element.asBoolean }.getOrNull()
    }

    private fun JsonObject.getInt(name: String): Int? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive) return null
        return runCatching { element.asInt }.getOrNull()
    }

    private fun JsonObject.getLong(name: String): Long? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive) return null
        return runCatching { element.asLong }.getOrNull()
    }

    private fun JsonObject.getStringList(name: String): List<String>? {
        val element = get(name) ?: return null
        if (!element.isJsonArray) return null
        return element.asJsonArray.mapNotNull { item ->
            if (item.isJsonPrimitive && item.asJsonPrimitive.isString) item.asString else null
        }
    }

    private fun JsonObject.getActionSteps(name: String): List<ActionStep>? {
        val element = get(name) ?: return null
        if (!element.isJsonArray) return null
        return element.asJsonArray.mapNotNull { item ->
            val obj = item.asJsonObjectOrNull() ?: return@mapNotNull null
            val moduleId = obj.getString("moduleId") ?: return@mapNotNull null
            val parameters = obj.getMap("parameters") ?: emptyMap()
            ActionStep(
                moduleId = moduleId,
                parameters = parameters,
                isDisabled = obj.getBoolean("isDisabled") ?: false,
                indentationLevel = obj.getInt("indentationLevel") ?: 0,
                id = obj.getString("id")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            )
        }
    }

    private fun JsonObject.getMap(name: String): Map<String, Any?>? {
        val element = get(name) ?: return null
        if (!element.isJsonObject) return null
        return normalizedObjectMap(normalizeJsonElementValue(element))
    }

    private fun JsonObject.getMapList(name: String): List<Map<String, Any?>>? {
        val element = get(name) ?: return null
        if (!element.isJsonArray) return null
        return normalizedObjectMapList(normalizeJsonElementValue(element))
    }
}
