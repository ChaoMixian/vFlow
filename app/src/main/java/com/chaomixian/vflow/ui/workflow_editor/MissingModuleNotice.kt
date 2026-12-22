package com.chaomixian.vflow.ui.workflow_editor

import com.chaomixian.vflow.extension.RejectedModule
import com.chaomixian.vflow.extension.RejectedModuleDisplay
import com.chaomixian.vflow.extension.RejectedModuleFormatter

enum class MissingModuleReason {
    REJECTED,
    NOT_INSTALLED
}

data class MissingModuleNotice(
    val moduleId: String,
    val reason: MissingModuleReason,
    val rejectedModule: RejectedModuleDisplay? = null
)

/**
 * 工作流步骤引用了未注册模块时的提示模型。纯 Kotlin，便于 JVM 单测。
 */
object MissingModuleNoticeFormatter {
    fun forModule(
        moduleId: String,
        rejectedModules: List<RejectedModule>
    ): MissingModuleNotice {
        val rejected = RejectedModuleFormatter.find(moduleId, rejectedModules)
        return MissingModuleNotice(
            moduleId = moduleId,
            reason = if (rejected != null) MissingModuleReason.REJECTED else MissingModuleReason.NOT_INSTALLED,
            rejectedModule = rejected
        )
    }

    fun collectMissing(
        moduleIds: List<String>,
        isRegistered: (String) -> Boolean,
        rejectedModules: List<RejectedModule>
    ): List<MissingModuleNotice> =
        moduleIds
            .asSequence()
            .filterNot(isRegistered)
            .map { forModule(it, rejectedModules) }
            .toList()
}
