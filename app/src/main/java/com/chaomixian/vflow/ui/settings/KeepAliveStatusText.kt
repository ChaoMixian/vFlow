package com.chaomixian.vflow.ui.settings

import androidx.annotation.StringRes
import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.keepalive.AccessibilityState
import com.chaomixian.vflow.core.keepalive.BatteryOptimizationState
import com.chaomixian.vflow.core.keepalive.CoreState
import com.chaomixian.vflow.core.keepalive.KeepAliveItem
import com.chaomixian.vflow.core.keepalive.KeepAliveStatus
import com.chaomixian.vflow.core.keepalive.KeepAliveStatusRow
import com.chaomixian.vflow.core.keepalive.MutualKeepAliveState
import com.chaomixian.vflow.core.keepalive.NotificationPermissionState
import com.chaomixian.vflow.core.keepalive.TriggerServiceState

@StringRes
internal fun KeepAliveItem.titleRes(): Int = when (this) {
    KeepAliveItem.TRIGGER_SERVICE -> R.string.keepalive_status_item_trigger
    KeepAliveItem.ACCESSIBILITY -> R.string.keepalive_status_item_accessibility
    KeepAliveItem.BATTERY_OPTIMIZATION -> R.string.keepalive_status_item_battery
    KeepAliveItem.NOTIFICATIONS -> R.string.keepalive_status_item_notification
    KeepAliveItem.CORE -> R.string.keepalive_status_item_core
    KeepAliveItem.MUTUAL_KEEP_ALIVE -> R.string.keepalive_status_item_mutual
}

@StringRes
internal fun KeepAliveStatusRow.valueRes(status: KeepAliveStatus): Int = when (item) {
    KeepAliveItem.TRIGGER_SERVICE -> status.triggerService.valueRes()
    KeepAliveItem.ACCESSIBILITY -> status.accessibility.valueRes()
    KeepAliveItem.BATTERY_OPTIMIZATION -> status.batteryOptimization.valueRes()
    KeepAliveItem.NOTIFICATIONS -> status.notifications.valueRes()
    KeepAliveItem.CORE -> status.core.valueRes()
    KeepAliveItem.MUTUAL_KEEP_ALIVE -> status.mutualKeepAlive.valueRes()
}

@StringRes
internal fun KeepAliveStatusRow.hintRes(): Int? = if (healthy) {
    null
} else {
    when (item) {
        KeepAliveItem.TRIGGER_SERVICE -> R.string.keepalive_status_hint_trigger
        KeepAliveItem.ACCESSIBILITY -> R.string.keepalive_status_hint_accessibility
        KeepAliveItem.BATTERY_OPTIMIZATION -> R.string.keepalive_status_hint_battery
        KeepAliveItem.NOTIFICATIONS -> R.string.keepalive_status_hint_notification
        KeepAliveItem.CORE -> R.string.keepalive_status_hint_core
        KeepAliveItem.MUTUAL_KEEP_ALIVE -> R.string.keepalive_status_hint_mutual
    }
}

@StringRes
internal fun TriggerServiceState.valueRes(): Int = when (this) {
    TriggerServiceState.RUNNING -> R.string.keepalive_status_running
    TriggerServiceState.NOT_RUNNING -> R.string.keepalive_status_not_running
}

@StringRes
internal fun AccessibilityState.valueRes(): Int = when (this) {
    AccessibilityState.CONNECTED -> R.string.keepalive_status_accessibility_connected
    AccessibilityState.NOT_AUTHORIZED -> R.string.keepalive_status_accessibility_unauthorized
    AccessibilityState.NOT_RUNNING -> R.string.keepalive_status_accessibility_not_running
}

@StringRes
internal fun BatteryOptimizationState.valueRes(): Int = when (this) {
    BatteryOptimizationState.ALLOWLISTED -> R.string.keepalive_status_battery_allowlisted
    BatteryOptimizationState.NOT_ALLOWLISTED -> R.string.keepalive_status_battery_not_allowlisted
}

@StringRes
internal fun NotificationPermissionState.valueRes(): Int = when (this) {
    NotificationPermissionState.ALLOWED -> R.string.keepalive_status_notification_allowed
    NotificationPermissionState.DENIED -> R.string.keepalive_status_notification_denied
}

@StringRes
internal fun CoreState.valueRes(): Int = when (this) {
    CoreState.RUNNING_ROOT -> R.string.keepalive_status_core_root
    CoreState.RUNNING_SHIZUKU -> R.string.keepalive_status_core_shizuku
    CoreState.NOT_RUNNING -> R.string.keepalive_status_core_not_running
}

@StringRes
internal fun MutualKeepAliveState.valueRes(): Int = when (this) {
    MutualKeepAliveState.ENABLED -> R.string.keepalive_status_mutual_on
    MutualKeepAliveState.DISABLED -> R.string.keepalive_status_mutual_off
}
