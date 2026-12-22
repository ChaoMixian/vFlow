package com.chaomixian.vflow.core.workflow

import android.content.Context
import com.chaomixian.vflow.core.workflow.model.Workflow
import com.chaomixian.vflow.core.workflow.model.WorkflowFolder
import com.chaomixian.vflow.core.workflow.module.triggers.AppStartTriggerModule
import com.chaomixian.vflow.core.workflow.module.triggers.KeyEventTriggerModule
import com.chaomixian.vflow.core.workflow.module.triggers.ReceiveShareTriggerModule
import com.chaomixian.vflow.services.TriggerServiceProxy
import java.util.UUID

class WorkflowManager(val context: Context) {
    private val repository = WorkflowRepository.get(context)

    fun saveWorkflow(workflow: Workflow) {
        val result = repository.saveWorkflow(workflow) ?: return
        TriggerServiceProxy.notifyWorkflowChanged(context, result.workflow, result.previous)
    }

    internal fun readImportSnapshot(): WorkflowImportSnapshot = repository.readImportSnapshot()

    internal fun saveImport(
        plan: WorkflowImportPlan,
        folders: List<WorkflowFolder>,
        folderManager: FolderManager,
        folderNameWithSuffix: (String, Int) -> String,
        checkActive: () -> Unit,
        notifyChanged: (Workflow, Workflow?) -> Unit = { workflow, old ->
            TriggerServiceProxy.notifyWorkflowChanged(context, workflow, old)
        }
    ): Boolean = repository.saveImport(
        plan,
        folders,
        folderManager,
        folderNameWithSuffix,
        checkActive,
        notifyChanged
    )

    fun findShareableWorkflows(): List<Workflow> {
        return getAllWorkflows().filter {
            it.isEnabled && it.hasTriggerType(ReceiveShareTriggerModule().id)
        }
    }

    fun findAppStartTriggerWorkflows(): List<Workflow> {
        return getAllWorkflows().filter {
            it.isEnabled && it.hasTriggerType(AppStartTriggerModule().id)
        }
    }

    fun findKeyEventTriggerWorkflows(): List<Workflow> {
        return getAllWorkflows().filter {
            it.isEnabled && it.hasTriggerType(KeyEventTriggerModule().id)
        }
    }

    fun deleteWorkflow(id: String) {
        val removed = repository.deleteWorkflow(id) ?: return
        TriggerServiceProxy.notifyWorkflowRemoved(context, removed)
    }

    fun getWorkflow(id: String): Workflow? = repository.getWorkflow(id)

    fun getAllWorkflows(): List<Workflow> = repository.getAllWorkflows()

    fun clearAllWorkflows() = repository.clearAllWorkflows()

    fun duplicateWorkflow(id: String) {
        val original = getWorkflow(id) ?: return
        val newWorkflow = original.copy(
            id = UUID.randomUUID().toString(),
            name = "${original.name} (副本)",
            isEnabled = false
        )
        saveWorkflow(newWorkflow)
    }

    fun saveAllWorkflows(newWorkflows: List<Workflow>) {
        repository.saveAllWorkflows(newWorkflows)
    }

    fun storageUsedBytes(): Long = repository.storageUsedBytes().toLong()

    internal fun storageDiagnostic(): WorkflowRepository.StorageDiagnostic? = repository.lastDiagnostic()
}
