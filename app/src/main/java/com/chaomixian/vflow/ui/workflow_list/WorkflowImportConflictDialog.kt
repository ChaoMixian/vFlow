package com.chaomixian.vflow.ui.workflow_list

import android.content.Context
import android.view.LayoutInflater
import android.widget.CheckBox
import androidx.appcompat.app.AlertDialog
import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.workflow.ImportConflictChoice
import com.chaomixian.vflow.core.workflow.ImportConflictDecision
import com.chaomixian.vflow.core.workflow.model.Workflow
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal class WorkflowImportConflictDialog(private val context: Context) {
    suspend fun showConflictDialog(toImport: Workflow, existing: Workflow): ImportConflictDecision {
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_import_conflict, null)
        val rememberChoice = dialogView.findViewById<CheckBox>(R.id.checkbox_remember_choice)
        var dialog: AlertDialog? = null
        try {
            return suspendCancellableCoroutine { continuation ->
                dialog = MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.dialog_import_conflict_title)
                    .setMessage(context.getString(R.string.dialog_import_conflict_message, existing.name, existing.id.take(8), toImport.name))
                    .setView(dialogView)
                    .setPositiveButton(R.string.dialog_button_keep_both) { _, _ ->
                        continuation.resume(ImportConflictDecision(ImportConflictChoice.KEEP_BOTH, rememberChoice.isChecked))
                    }
                    .setNegativeButton(R.string.dialog_button_replace) { _, _ ->
                        continuation.resume(ImportConflictDecision(ImportConflictChoice.REPLACE, rememberChoice.isChecked))
                    }
                    .setNeutralButton(R.string.dialog_button_skip) { _, _ ->
                        continuation.resume(ImportConflictDecision(ImportConflictChoice.SKIP))
                    }
                    .setCancelable(false)
                    .create().also { alert ->
                        alert.setOnDismissListener { continuation.cancel() }
                        alert.show()
                    }
            }
        } finally {
            dialog?.setOnDismissListener(null)
            dialog?.dismiss()
        }
    }
}
