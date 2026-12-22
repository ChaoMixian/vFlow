package com.chaomixian.vflow.extension

/**
 * 已发现的外部模块候选。provider 排序键与 manifest 内容保持纯 Kotlin，便于单元测试。
 */
data class DiscoveredExternalModule(
    val providerPackage: String,
    val providerClassName: String,
    val manifest: ProviderManifest,
    val spec: ExternalModuleSpec
)

/**
 * 注册表中已存在的模块来源。provider 字段仅对外部模块可用。
 */
data class ExistingRegistration(
    val source: String,
    val providerPackage: String? = null,
    val providerClassName: String? = null
)

data class RejectedModule(
    val moduleId: String,
    val providerPackage: String,
    val providerClassName: String,
    val reason: String,
    val existingModuleSource: String? = null,
    val existingProviderPackage: String? = null,
    val existingProviderClassName: String? = null
)

data class ExternalRegistrationPlan(
    val accepted: List<DiscoveredExternalModule>,
    val rejected: List<RejectedModule>
)

/**
 * 按 `(providerPackage, providerClassName)` 排序后先到先得；同一 provider 内保持 manifest 顺序。
 * [lookupExisting] 返回 null 表示 ID 未被占用。
 */
fun planExternalRegistrations(
    discovered: List<DiscoveredExternalModule>,
    lookupExisting: (String) -> ExistingRegistration?
): ExternalRegistrationPlan {
    val claimed = mutableMapOf<String, DiscoveredExternalModule>()
    val accepted = mutableListOf<DiscoveredExternalModule>()
    val rejected = mutableListOf<RejectedModule>()

    discovered
        .sortedWith(compareBy({ it.providerPackage }, { it.providerClassName }))
        .forEach { candidate ->
            val moduleId = candidate.spec.moduleId
            val claimedBy = claimed[moduleId]
            val existing = lookupExisting(moduleId)

            when {
                claimedBy != null -> rejected += candidate.rejected(
                    reason = "模块 ID '$moduleId' 已被排序靠前的 provider " +
                        "${claimedBy.providerPackage}/${claimedBy.providerClassName} 占用",
                    existingModuleSource = "external provider " +
                        "${claimedBy.providerPackage}/${claimedBy.providerClassName}",
                    existingProviderPackage = claimedBy.providerPackage,
                    existingProviderClassName = claimedBy.providerClassName
                )

                existing != null -> rejected += candidate.rejected(
                    reason = "模块 ID '$moduleId' 已被 ${existing.source} 占用",
                    existingModuleSource = existing.source,
                    existingProviderPackage = existing.providerPackage,
                    existingProviderClassName = existing.providerClassName
                )

                else -> {
                    claimed[moduleId] = candidate
                    accepted += candidate
                }
            }
        }

    return ExternalRegistrationPlan(accepted = accepted, rejected = rejected)
}

private fun DiscoveredExternalModule.rejected(
    reason: String,
    existingModuleSource: String?,
    existingProviderPackage: String?,
    existingProviderClassName: String?
): RejectedModule = RejectedModule(
    moduleId = spec.moduleId,
    providerPackage = providerPackage,
    providerClassName = providerClassName,
    reason = reason,
    existingModuleSource = existingModuleSource,
    existingProviderPackage = existingProviderPackage,
    existingProviderClassName = existingProviderClassName
)
