package com.chaomixian.vflow.extension

/**
 * 被拒绝外部模块的冲突类型。展示层据此选择本地化文案。
 */
enum class RejectedModuleConflict {
    BUILT_IN,
    EXTERNAL_PROVIDER,
    UNKNOWN
}

data class RejectedModuleDisplay(
    val moduleId: String,
    val providerPackage: String,
    val providerClassName: String,
    val providerLabel: String,
    val conflict: RejectedModuleConflict,
    val existingSource: String? = null,
    val existingProviderPackage: String? = null,
    val existingProviderClassName: String? = null,
    val existingProviderLabel: String? = null
)

/**
 * 把 [RejectedModule] 转成只读展示模型。这里不依赖 Android，便于 JVM 单测覆盖冲突分类。
 */
object RejectedModuleFormatter {
    fun format(module: RejectedModule): RejectedModuleDisplay {
        val existingProviderLabel = module.existingProviderPackage?.let { packageName ->
            module.existingProviderClassName?.let { className ->
                "$packageName/$className"
            } ?: packageName
        }
        val conflict = when {
            existingProviderLabel != null ||
                module.existingModuleSource?.startsWith("external provider ") == true ->
                RejectedModuleConflict.EXTERNAL_PROVIDER

            !module.existingModuleSource.isNullOrBlank() -> RejectedModuleConflict.BUILT_IN
            else -> RejectedModuleConflict.UNKNOWN
        }
        return RejectedModuleDisplay(
            moduleId = module.moduleId,
            providerPackage = module.providerPackage,
            providerClassName = module.providerClassName,
            providerLabel = "${module.providerPackage}/${module.providerClassName}",
            conflict = conflict,
            existingSource = module.existingModuleSource,
            existingProviderPackage = module.existingProviderPackage,
            existingProviderClassName = module.existingProviderClassName,
            existingProviderLabel = existingProviderLabel
        )
    }

    fun formatAll(modules: List<RejectedModule>): List<RejectedModuleDisplay> =
        modules.map(::format)

    fun find(moduleId: String, modules: List<RejectedModule>): RejectedModuleDisplay? =
        modules.firstOrNull { it.moduleId == moduleId }?.let(::format)
}
