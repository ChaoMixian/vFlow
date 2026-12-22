package com.chaomixian.vflow.data.settings

/**
 * 国产 ROM 后台存活检查的纯数据模型。
 *
 * 这里不依赖 Android API，便于在 JVM 单测中验证厂商识别、清单条目与 Intent 候选。
 */
data class OemSurvivalGuide(
    val family: OemFamily,
    val vendorName: String,
    val items: List<OemSurvivalItem>
) {
    companion object {
        fun forManufacturer(manufacturer: String?, brand: String?): OemSurvivalGuide {
            val identity = listOfNotNull(manufacturer, brand)
                .joinToString(" ")
                .trim()
                .lowercase()

            return when {
                identity.containsAny("xiaomi", "redmi", "poco") -> xiaomiGuide()
                identity.containsAny("oppo", "realme", "oneplus") -> colorOsGuide()
                identity.containsAny("vivo", "iqoo") -> vivoGuide()
                identity.containsAny("huawei", "honor") -> huaweiGuide()
                else -> genericGuide()
            }
        }
    }
}

enum class OemFamily {
    XIAOMI,
    COLOR_OS,
    VIVO,
    HUAWEI,
    GENERIC
}

enum class OemSurvivalItemType {
    AUTOSTART,
    ASSOCIATED_START,
    BACKGROUND_POPUP,
    POWER_SAVING,
    LOCK_BACKGROUND
}

data class OemSurvivalItem(
    val type: OemSurvivalItemType,
    val intentCandidates: List<OemIntentCandidate> = emptyList()
)

/**
 * OEM 设置页的 Intent 候选。优先使用组件名，失败后再尝试 action，最后由调用方回退到应用详情页。
 */
data class OemIntentCandidate(
    val action: String? = null,
    val componentPackage: String? = null,
    val componentClass: String? = null,
    val data: String? = null,
    val packageNameExtraKey: String? = null
)

private fun String.containsAny(vararg values: String): Boolean =
    values.any { contains(it) }

private fun xiaomiGuide() = OemSurvivalGuide(
    family = OemFamily.XIAOMI,
    vendorName = "Xiaomi / Redmi",
    items = listOf(
        OemSurvivalItem(
            type = OemSurvivalItemType.AUTOSTART,
            intentCandidates = listOf(
                OemIntentCandidate(
                    action = "miui.intent.action.OP_AUTO_START",
                    componentPackage = "com.miui.securitycenter",
                    componentClass = "com.miui.permcenter.autostart.AutoStartManagementActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.miui.securitycenter",
                    componentClass = "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            )
        ),
        OemSurvivalItem(
            type = OemSurvivalItemType.ASSOCIATED_START,
            intentCandidates = listOf(
                OemIntentCandidate(
                    action = "miui.intent.action.APP_PERM_EDITOR",
                    componentPackage = "com.miui.securitycenter",
                    componentClass = "com.miui.permcenter.permissions.PermissionsEditorActivity",
                    packageNameExtraKey = "extra_pkgname"
                ),
                OemIntentCandidate(
                    componentPackage = "com.miui.securitycenter",
                    componentClass = "com.miui.permcenter.permissions.PermissionsEditorActivity",
                    packageNameExtraKey = "extra_pkgname"
                )
            )
        ),
        OemSurvivalItem(
            type = OemSurvivalItemType.BACKGROUND_POPUP,
            intentCandidates = listOf(
                OemIntentCandidate(
                    action = "miui.intent.action.APP_PERM_EDITOR",
                    componentPackage = "com.miui.securitycenter",
                    componentClass = "com.miui.permcenter.permissions.PermissionsEditorActivity",
                    packageNameExtraKey = "extra_pkgname"
                )
            )
        ),
        OemSurvivalItem(
            type = OemSurvivalItemType.POWER_SAVING,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.miui.powerkeeper",
                    componentClass = "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                    packageNameExtraKey = "package_name"
                ),
                OemIntentCandidate(
                    componentPackage = "com.miui.securitycenter",
                    componentClass = "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            )
        ),
        OemSurvivalItem(type = OemSurvivalItemType.LOCK_BACKGROUND)
    )
)

private fun colorOsGuide() = OemSurvivalGuide(
    family = OemFamily.COLOR_OS,
    vendorName = "OPPO / realme / OnePlus",
    items = listOf(
        OemSurvivalItem(
            type = OemSurvivalItemType.AUTOSTART,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.coloros.safecenter",
                    componentClass = "com.coloros.safecenter.permission.startup.StartupAppListActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.oppo.safe",
                    componentClass = "com.oppo.safe.permission.startup.StartupAppListActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.coloros.safecenter",
                    componentClass = "com.coloros.safecenter.startupapp.StartupAppListActivity"
                )
            )
        ),
        OemSurvivalItem(
            type = OemSurvivalItemType.ASSOCIATED_START,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.coloros.safecenter",
                    componentClass = "com.coloros.safecenter.permission.startup.StartupAppListActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.oppo.safe",
                    componentClass = "com.oppo.safe.permission.startup.StartupAppListActivity"
                )
            )
        ),
        OemSurvivalItem(
            type = OemSurvivalItemType.BACKGROUND_POPUP,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.coloros.safecenter",
                    componentClass = "com.coloros.safecenter.permission.startup.StartupAppListActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.coloros.safecenter",
                    componentClass = "com.coloros.safecenter.startupapp.StartupAppListActivity"
                )
            )
        ),
        OemSurvivalItem(
            type = OemSurvivalItemType.POWER_SAVING,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.coloros.oppoguardelf",
                    componentClass = "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.coloros.oppoguardelf",
                    componentClass = "com.coloros.powermanager.fuelgaue.PowerControlActivity"
                )
            )
        ),
        OemSurvivalItem(type = OemSurvivalItemType.LOCK_BACKGROUND)
    )
)

private fun vivoGuide() = OemSurvivalGuide(
    family = OemFamily.VIVO,
    vendorName = "vivo / iQOO",
    items = listOf(
        OemSurvivalItem(
            type = OemSurvivalItemType.AUTOSTART,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.vivo.permissionmanager",
                    componentClass = "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.iqoo.secure",
                    componentClass = "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"
                )
            )
        ),
        OemSurvivalItem(
            type = OemSurvivalItemType.ASSOCIATED_START,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.vivo.permissionmanager",
                    componentClass = "com.vivo.permissionmanager.activity.PurviewTabActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.vivo.permissionmanager",
                    componentClass = "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity",
                    packageNameExtraKey = "packagename"
                )
            )
        ),
        OemSurvivalItem(
            type = OemSurvivalItemType.BACKGROUND_POPUP,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.vivo.permissionmanager",
                    componentClass = "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity",
                    packageNameExtraKey = "packagename"
                ),
                OemIntentCandidate(
                    componentPackage = "com.vivo.permissionmanager",
                    componentClass = "com.vivo.permissionmanager.activity.PurviewTabActivity"
                )
            )
        ),
        OemSurvivalItem(
            type = OemSurvivalItemType.POWER_SAVING,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.iqoo.powersaving",
                    componentClass = "com.iqoo.powersaving.PowerSavingManagerActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.vivo.permissionmanager",
                    componentClass = "com.vivo.permissionmanager.activity.PurviewTabActivity"
                )
            )
        ),
        OemSurvivalItem(type = OemSurvivalItemType.LOCK_BACKGROUND)
    )
)

private fun huaweiGuide() = OemSurvivalGuide(
    family = OemFamily.HUAWEI,
    vendorName = "Huawei / Honor",
    items = listOf(
        OemSurvivalItem(
            type = OemSurvivalItemType.AUTOSTART,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.huawei.systemmanager",
                    componentClass = "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.huawei.systemmanager",
                    componentClass = "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.huawei.systemmanager",
                    componentClass = "com.huawei.systemmanager.optimize.process.ProtectActivity"
                )
            )
        ),
        OemSurvivalItem(
            type = OemSurvivalItemType.ASSOCIATED_START,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.huawei.systemmanager",
                    componentClass = "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.huawei.systemmanager",
                    componentClass = "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"
                )
            )
        ),
        OemSurvivalItem(
            type = OemSurvivalItemType.POWER_SAVING,
            intentCandidates = listOf(
                OemIntentCandidate(
                    componentPackage = "com.huawei.systemmanager",
                    componentClass = "com.huawei.systemmanager.optimize.process.ProtectActivity"
                ),
                OemIntentCandidate(
                    componentPackage = "com.huawei.systemmanager",
                    componentClass = "com.huawei.systemmanager.power.ui.HwPowerManagerActivity"
                )
            )
        ),
        OemSurvivalItem(type = OemSurvivalItemType.LOCK_BACKGROUND)
    )
)

private fun genericGuide() = OemSurvivalGuide(
    family = OemFamily.GENERIC,
    vendorName = "Unknown",
    items = listOf(
        OemSurvivalItem(type = OemSurvivalItemType.POWER_SAVING)
    )
)
