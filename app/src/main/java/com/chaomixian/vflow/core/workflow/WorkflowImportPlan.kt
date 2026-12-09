package com.chaomixian.vflow.core.workflow

import com.chaomixian.vflow.core.workflow.model.Workflow
import com.google.gson.JsonElement
import kotlinx.coroutines.ensureActive
import java.util.UUID
import kotlin.coroutines.coroutineContext

internal enum class ImportConflictChoice { KEEP_BOTH, REPLACE, SKIP }

internal data class ImportConflictDecision(
    val choice: ImportConflictChoice,
    val remember: Boolean = false
)

internal class WorkflowImportPlan private constructor(
    val workflows: List<Workflow>,
    private val expectedRecords: Map<String, JsonElement?>
) {
    fun matches(current: Map<String, JsonElement>): Boolean =
        expectedRecords.all { (id, expected) -> current[id] == expected }

    companion object {
        suspend fun resolve(
            imports: List<Workflow>,
            existing: WorkflowImportSnapshot,
            copyName: (String) -> String,
            ask: suspend (incoming: Workflow, existing: Workflow) -> ImportConflictDecision
        ): WorkflowImportPlan {
            val pending = linkedMapOf<String, Workflow>()
            var rememberedChoice: ImportConflictChoice? = null
            for (incoming in imports) {
                coroutineContext.ensureActive()
                val conflict = pending[incoming.id] ?: existing.workflows[incoming.id]
                if (conflict == null) {
                    pending[incoming.id] = incoming
                    continue
                }
                val choice = rememberedChoice ?: ask(incoming, conflict).let { decision ->
                    if (decision.remember) rememberedChoice = decision.choice
                    decision.choice
                }
                when (choice) {
                    ImportConflictChoice.REPLACE -> pending[incoming.id] = incoming
                    ImportConflictChoice.KEEP_BOTH -> {
                        val copy = incoming.copy(id = UUID.randomUUID().toString(), name = copyName(incoming.name))
                        pending[copy.id] = copy
                    }
                    ImportConflictChoice.SKIP -> Unit
                }
            }
            coroutineContext.ensureActive()
            return WorkflowImportPlan(pending.values.toList(), pending.keys.associateWith(existing.records::get))
        }
    }
}

internal data class WorkflowImportSnapshot(
    val workflows: Map<String, Workflow>,
    // A legacy record can generate missing IDs and timestamps on every read.
    val records: Map<String, JsonElement>
)
