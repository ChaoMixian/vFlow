package com.chaomixian.vflow.ui.common

import android.content.Context
import com.chaomixian.vflow.R
import com.chaomixian.vflow.extension.RejectedModuleConflict
import com.chaomixian.vflow.extension.RejectedModuleDisplay
import com.chaomixian.vflow.ui.workflow_editor.MissingModuleNotice

fun rejectedModuleReasonText(context: Context, module: RejectedModuleDisplay): String =
    context.getString(
        when (module.conflict) {
            RejectedModuleConflict.BUILT_IN -> R.string.rejected_module_reason_builtin
            RejectedModuleConflict.EXTERNAL_PROVIDER -> R.string.rejected_module_reason_provider
            RejectedModuleConflict.UNKNOWN -> R.string.rejected_module_reason_unknown
        }
    )

fun rejectedModuleExistingSourceText(context: Context, module: RejectedModuleDisplay): String? {
    module.existingProviderLabel?.let {
        return context.getString(R.string.rejected_module_existing_provider, it)
    }
    module.existingSource?.takeIf { it.isNotBlank() }?.let {
        return context.getString(R.string.rejected_module_existing_source, it)
    }
    return null
}

fun missingModuleDetailText(context: Context, notice: MissingModuleNotice): String {
    val rejected = notice.rejectedModule
    return if (rejected != null) {
        context.getString(
            R.string.editor_missing_module_rejected,
            rejectedModuleReasonText(context, rejected)
        )
    } else {
        context.getString(R.string.editor_missing_module_not_installed)
    }
}
