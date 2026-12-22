package com.chaomixian.vflow.services

/**
 * BootReceiver 需要的开关快照，保持为纯数据，便于 JVM 单测覆盖组合。
 */
data class BootStartupSettings(
    val permissionGuardianEnabled: Boolean,
    val coreAutoStartEnabled: Boolean,
)

data class BootStartupActions(
    val startTriggerService: Boolean,
    val startPermissionGuardian: Boolean,
    val startCore: Boolean,
)

/**
 * TriggerService 是触发器的宿主，开机/升级后始终恢复；
 * 权限守护与 Core 自动启动分别受各自开关控制。
 */
fun bootActions(settings: BootStartupSettings): BootStartupActions =
    BootStartupActions(
        startTriggerService = true,
        startPermissionGuardian = settings.permissionGuardianEnabled,
        startCore = settings.coreAutoStartEnabled,
    )
