package com.chaomixian.vflow.core.workflow

import android.content.Context
import android.content.SharedPreferences
import com.chaomixian.vflow.core.logging.DebugLogger
import com.chaomixian.vflow.core.workflow.model.ActionStep
import com.chaomixian.vflow.core.workflow.model.Workflow
import com.chaomixian.vflow.core.workflow.model.WorkflowFolder
import com.google.gson.JsonElement
import java.util.WeakHashMap

class WorkflowRepository internal constructor(
    private val prefs: SharedPreferences,
    private val codec: WorkflowJsonCodec
) {
    constructor(context: Context) : this(
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
        WorkflowJsonCodec()
    )

    internal data class SaveResult(
        val workflow: Workflow,
        val previous: Workflow?
    )

    internal data class StorageDiagnostic(
        val reason: String,
        val rawBytes: Int,
        val retainedCachedData: Boolean
    )

    private data class Snapshot(
        val workflows: List<Workflow>,
        val records: Map<String, JsonElement>,
        val writable: Boolean
    )

    private var snapshot: Snapshot? = null
    private var observed = false
    private var observedJson: String? = null
    private var diagnostic: StorageDiagnostic? = null

    fun getAllWorkflows(): List<Workflow> = synchronized(storageLock) {
        loadLocked().workflows.map { it.copyForCaller() }
    }

    fun getWorkflow(id: String): Workflow? = synchronized(storageLock) {
        loadLocked().workflows.firstOrNull { it.id == id }?.copyForCaller()
    }

    internal fun saveWorkflow(workflow: Workflow): SaveResult? = synchronized(storageLock) {
        val current = loadForWriteLocked() ?: return@synchronized null
        val workflows = current.workflows.toMutableList()
        val index = workflows.indexOfFirst { it.id == workflow.id }
        val previous = workflows.getOrNull(index)
        val workflowToSave = prepareWorkflowForSave(workflow)

        if (index == -1) {
            workflows.add(workflowToSave)
        } else {
            workflows[index] = workflowToSave
        }

        persistLocked(workflows)
        SaveResult(workflowToSave.copyForCaller(), previous?.copyForCaller())
    }

    internal fun deleteWorkflow(id: String): Workflow? = synchronized(storageLock) {
        val current = loadForWriteLocked() ?: return@synchronized null
        val workflows = current.workflows.toMutableList()
        val workflowToRemove = workflows.firstOrNull { it.id == id } ?: return@synchronized null
        workflows.remove(workflowToRemove)
        persistLocked(workflows)
        workflowToRemove.copyForCaller()
    }

    fun clearAllWorkflows() = synchronized(storageLock) {
        prefs.edit().remove(WORKFLOW_LIST_KEY).apply()
        observed = true
        observedJson = null
        diagnostic = null
        snapshot = Snapshot(emptyList(), emptyMap(), writable = true)
    }

    internal fun saveAllWorkflows(newWorkflows: List<Workflow>): Boolean = synchronized(storageLock) {
        val current = loadForWriteLocked() ?: return@synchronized false
        val existingWorkflows = current.workflows.associateBy { it.id }
        val normalizedNewWorkflows = newWorkflows.map(::normalizeWorkflow)
        val newWorkflowIds = normalizedNewWorkflows.map { it.id }.toSet()

        val mergedWorkflows = normalizedNewWorkflows.map { newWorkflow ->
            val existing = existingWorkflows[newWorkflow.id]
            if (existing != null) {
                newWorkflow.copy(folderId = existing.folderId)
            } else {
                newWorkflow
            }
        } + current.workflows.filter { it.id !in newWorkflowIds }

        persistLocked(mergedWorkflows)
        true
    }

    internal fun readImportSnapshot(): WorkflowImportSnapshot = synchronized(storageLock) {
        val current = loadLocked()
        val workflows = current.workflows
            .distinctBy(Workflow::id)
            .associate { it.id to it.copyForCaller() }
        WorkflowImportSnapshot(workflows, current.records)
    }

    internal fun saveImport(
        plan: WorkflowImportPlan,
        folders: List<WorkflowFolder>,
        folderManager: FolderManager,
        folderNameWithSuffix: (String, Int) -> String,
        checkActive: () -> Unit,
        notifyChanged: (Workflow, Workflow?) -> Unit
    ): Boolean = synchronized(storageLock) {
        checkActive()
        val current = loadForWriteLocked() ?: return@synchronized false
        if (!plan.matches(current.records)) return@synchronized false

        val workflows = current.workflows.toMutableList()
        val indices = mutableMapOf<String, Int>()
        workflows.forEachIndexed { index, workflow -> indices.putIfAbsent(workflow.id, index) }
        val replaced = mutableMapOf<String, Workflow>()

        folderManager.withImportedFolders(folders, folderNameWithSuffix) { folderIds, publishFolders ->
            val imported = plan.workflows.map { workflow ->
                checkActive()
                prepareWorkflowForSave(workflow.copy(folderId = workflow.folderId?.let(folderIds::get)))
            }
            imported.forEach { workflow ->
                val index = indices[workflow.id]
                if (index == null) {
                    workflows.add(workflow)
                } else {
                    replaced[workflow.id] = workflows.set(index, workflow)
                }
            }

            checkActive()
            publishFolders()
            if (imported.isNotEmpty()) {
                persistLocked(workflows)
            }
            imported.forEach { workflow ->
                notifyChanged(workflow.copyForCaller(), replaced[workflow.id]?.copyForCaller())
            }
        }
        true
    }

    fun storageUsedBytes(): Int = synchronized(storageLock) {
        loadLocked()
        runCatching { prefs.getString(WORKFLOW_LIST_KEY, null) }
            .getOrNull()
            ?.toByteArray()
            ?.size
            ?: 0
    }

    internal fun lastDiagnostic(): StorageDiagnostic? = synchronized(storageLock) {
        loadLocked()
        diagnostic
    }

    private fun loadForWriteLocked(): Snapshot? {
        val current = loadLocked()
        if (!current.writable) {
            DebugLogger.w(
                "WorkflowRepository",
                "Refusing to overwrite unreadable $WORKFLOW_LIST_KEY; existing data was left unchanged"
            )
            return null
        }
        return current
    }

    private fun loadLocked(): Snapshot {
        val raw = prefs.getString(WORKFLOW_LIST_KEY, null)
        if (observed && raw == observedJson) {
            return snapshot ?: emptySnapshot(writable = false)
        }

        observed = true
        observedJson = raw
        if (raw == null) {
            diagnostic = null
            return Snapshot(emptyList(), emptyMap(), writable = true).also { snapshot = it }
        }

        return try {
            val decoded = codec.decodeStoredList(raw)
            if (decoded.errors.isEmpty()) {
                diagnostic = null
                Snapshot(decoded.workflows, decoded.records, writable = true).also { snapshot = it }
            } else {
                retainOrUseDecoded(raw, decoded, reason = "${decoded.errors.size} invalid workflow record(s)")
            }
        } catch (e: Exception) {
            retainOnCorruption(raw, e.javaClass.simpleName)
        }
    }

    private fun retainOrUseDecoded(
        raw: String,
        decoded: WorkflowJsonCodec.DecodedWorkflowList,
        reason: String
    ): Snapshot {
        val retained = snapshot
        diagnostic = StorageDiagnostic(
            reason = reason,
            rawBytes = raw.toByteArray().size,
            retainedCachedData = retained != null
        )
        DebugLogger.e(
            "WorkflowRepository",
            "Unreadable $WORKFLOW_LIST_KEY ($reason, ${raw.toByteArray().size} bytes); " +
                if (retained != null) "keeping last good snapshot" else "keeping raw data untouched"
        )
        if (retained != null) {
            return retained.copy(writable = false).also { snapshot = it }
        }

        return Snapshot(decoded.workflows, decoded.records, writable = false).also { snapshot = it }
    }

    private fun retainOnCorruption(raw: String, errorType: String): Snapshot {
        val retained = snapshot
        diagnostic = StorageDiagnostic(
            reason = "parse failure: $errorType",
            rawBytes = raw.toByteArray().size,
            retainedCachedData = retained != null
        )
        DebugLogger.e(
            "WorkflowRepository",
            "Failed to parse $WORKFLOW_LIST_KEY (${raw.toByteArray().size} bytes, $errorType); " +
                if (retained != null) "keeping last good snapshot" else "keeping raw data untouched"
        )
        return retained?.copy(writable = false)?.also { snapshot = it }
            ?: emptySnapshot(writable = false).also { snapshot = it }
    }

    private fun persistLocked(workflows: List<Workflow>) {
        val json = codec.encode(workflows)
        prefs.edit().putString(WORKFLOW_LIST_KEY, json).apply()

        val decoded = codec.decodeStoredList(json)
        observed = true
        observedJson = json
        if (decoded.errors.isEmpty()) {
            diagnostic = null
            snapshot = Snapshot(decoded.workflows, decoded.records, writable = true)
        } else {
            snapshot = Snapshot(decoded.workflows, decoded.records, writable = false)
            diagnostic = StorageDiagnostic(
                reason = "${decoded.errors.size} workflow record(s) became unreadable after save",
                rawBytes = json.toByteArray().size,
                retainedCachedData = false
            )
        }
    }

    private fun prepareWorkflowForSave(workflow: Workflow): Workflow {
        val normalizedWorkflow = normalizeWorkflow(workflow)
        val normalizedVisualWorkflow = normalizedWorkflow.copy(
            cardIconRes = WorkflowVisuals.normalizeIconResName(normalizedWorkflow.cardIconRes),
            cardThemeColor = WorkflowVisuals.normalizeThemeColorHex(normalizedWorkflow.cardThemeColor)
        )

        return normalizedVisualWorkflow.copy(
            modifiedAt = System.currentTimeMillis(),
            version = normalizedVisualWorkflow.version.ifBlank { "1.0.0" },
            vFlowLevel = normalizedVisualWorkflow.vFlowLevel.takeIf { it > 0 } ?: 1,
            description = normalizedVisualWorkflow.description,
            author = normalizedVisualWorkflow.author,
            homepage = normalizedVisualWorkflow.homepage,
            tags = normalizedVisualWorkflow.tags,
            triggers = normalizedVisualWorkflow.triggers,
            steps = normalizedVisualWorkflow.steps,
            maxExecutionTime = normalizedVisualWorkflow.maxExecutionTime,
            reentryBehavior = normalizedVisualWorkflow.reentryBehavior
        )
    }

    private fun normalizeWorkflow(workflow: Workflow): Workflow {
        val normalizedContent = WorkflowNormalizer.normalize(
            triggers = workflow.triggers,
            steps = workflow.steps
        )

        return workflow.copy(
            triggers = normalizedContent.triggers,
            steps = normalizedContent.steps
        )
    }

    private fun emptySnapshot(writable: Boolean) =
        Snapshot(emptyList(), emptyMap(), writable)

    private fun Workflow.copyForCaller(): Workflow = copy(
        triggers = triggers.map { it.copyForCaller() },
        steps = steps.map { it.copyForCaller() },
        tags = tags.toList()
    )

    @Suppress("UNCHECKED_CAST")
    private fun ActionStep.copyForCaller(): ActionStep = copy(
        parameters = deepCopyValue(parameters) as Map<String, Any?>
    )

    private fun deepCopyValue(value: Any?): Any? = when (value) {
        is Map<*, *> -> LinkedHashMap<Any?, Any?>().apply {
            value.forEach { (key, nestedValue) -> put(key, deepCopyValue(nestedValue)) }
        }
        is List<*> -> value.map(::deepCopyValue)
        else -> value
    }

    companion object {
        private const val PREFERENCES_NAME = "vflow_workflows"
        private const val WORKFLOW_LIST_KEY = "workflow_list"
        private val storageLock = Any()
        private val repositories = WeakHashMap<Context, WorkflowRepository>()

        fun get(context: Context): WorkflowRepository {
            val appContext = runCatching { context.applicationContext }.getOrNull() ?: context
            return synchronized(repositories) {
                repositories.getOrPut(appContext) {
                    WorkflowRepository(
                        appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
                        WorkflowJsonCodec()
                    )
                }
            }
        }
    }
}
