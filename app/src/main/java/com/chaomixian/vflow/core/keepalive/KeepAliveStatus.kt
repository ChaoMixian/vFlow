package com.chaomixian.vflow.core.keepalive

/**
 * 保活状态页的纯数据模型。
 *
 * 状态采集由 [KeepAliveStatusSource] 完成，本文件只负责把原始信号映射成
 * 页面可直接展示的只读状态，不依赖 Android API，便于 JVM 单测。
 */
data class KeepAliveSignals(
    val triggerServiceRunning: Boolean,
    val accessibilityEnabled: Boolean,
    val accessibilityConnected: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val notificationsEnabled: Boolean,
    val coreConnected: Boolean,
    val corePrivilege: CorePrivilege,
    val mutualKeepAliveEnabled: Boolean
)

enum class CorePrivilege {
    NONE,
    ROOT,
    SHIZUKU
}

enum class TriggerServiceState {
    RUNNING,
    NOT_RUNNING
}

enum class AccessibilityState {
    CONNECTED,
    NOT_AUTHORIZED,
    NOT_RUNNING
}

enum class BatteryOptimizationState {
    ALLOWLISTED,
    NOT_ALLOWLISTED
}

enum class NotificationPermissionState {
    ALLOWED,
    DENIED
}

enum class CoreState {
    RUNNING_ROOT,
    RUNNING_SHIZUKU,
    NOT_RUNNING
}

enum class MutualKeepAliveState {
    ENABLED,
    DISABLED
}

enum class KeepAliveItem {
    TRIGGER_SERVICE,
    ACCESSIBILITY,
    BATTERY_OPTIMIZATION,
    NOTIFICATIONS,
    CORE,
    MUTUAL_KEEP_ALIVE
}

data class KeepAliveStatusRow(
    val item: KeepAliveItem,
    val healthy: Boolean
)

data class KeepAliveStatus(
    val triggerService: TriggerServiceState,
    val accessibility: AccessibilityState,
    val batteryOptimization: BatteryOptimizationState,
    val notifications: NotificationPermissionState,
    val core: CoreState,
    val mutualKeepAlive: MutualKeepAliveState
) {
    fun rows(): List<KeepAliveStatusRow> = listOf(
        KeepAliveStatusRow(
            item = KeepAliveItem.TRIGGER_SERVICE,
            healthy = triggerService == TriggerServiceState.RUNNING
        ),
        KeepAliveStatusRow(
            item = KeepAliveItem.ACCESSIBILITY,
            healthy = accessibility == AccessibilityState.CONNECTED
        ),
        KeepAliveStatusRow(
            item = KeepAliveItem.BATTERY_OPTIMIZATION,
            healthy = batteryOptimization == BatteryOptimizationState.ALLOWLISTED
        ),
        KeepAliveStatusRow(
            item = KeepAliveItem.NOTIFICATIONS,
            healthy = notifications == NotificationPermissionState.ALLOWED
        ),
        KeepAliveStatusRow(
            item = KeepAliveItem.CORE,
            healthy = core != CoreState.NOT_RUNNING
        ),
        KeepAliveStatusRow(
            item = KeepAliveItem.MUTUAL_KEEP_ALIVE,
            healthy = mutualKeepAlive == MutualKeepAliveState.ENABLED
        )
    )

    companion object {
        fun from(signals: KeepAliveSignals): KeepAliveStatus = KeepAliveStatus(
            triggerService = if (signals.triggerServiceRunning) {
                TriggerServiceState.RUNNING
            } else {
                TriggerServiceState.NOT_RUNNING
            },
            accessibility = when {
                !signals.accessibilityEnabled -> AccessibilityState.NOT_AUTHORIZED
                signals.accessibilityConnected -> AccessibilityState.CONNECTED
                else -> AccessibilityState.NOT_RUNNING
            },
            batteryOptimization = if (signals.batteryOptimizationIgnored) {
                BatteryOptimizationState.ALLOWLISTED
            } else {
                BatteryOptimizationState.NOT_ALLOWLISTED
            },
            notifications = if (signals.notificationsEnabled) {
                NotificationPermissionState.ALLOWED
            } else {
                NotificationPermissionState.DENIED
            },
            core = when {
                !signals.coreConnected -> CoreState.NOT_RUNNING
                signals.corePrivilege == CorePrivilege.ROOT -> CoreState.RUNNING_ROOT
                signals.corePrivilege == CorePrivilege.SHIZUKU -> CoreState.RUNNING_SHIZUKU
                else -> CoreState.NOT_RUNNING
            },
            mutualKeepAlive = if (signals.mutualKeepAliveEnabled) {
                MutualKeepAliveState.ENABLED
            } else {
                MutualKeepAliveState.DISABLED
            }
        )
    }
}

/**
 * 可注入的只读状态采集入口。实现方只在页面 onResume 时采样一次。
 */
interface KeepAliveStatusSource {
    suspend fun sample(): KeepAliveStatus
}
