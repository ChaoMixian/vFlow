package com.chaomixian.vflow.services

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import com.chaomixian.vflow.core.keepalive.CorePrivilege
import com.chaomixian.vflow.core.keepalive.KeepAliveSignals
import com.chaomixian.vflow.core.keepalive.KeepAliveStatus
import com.chaomixian.vflow.core.keepalive.KeepAliveStatusSource
import com.chaomixian.vflow.data.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 使用既有系统能力采集保活状态，不做轮询，也不启动或修改任何服务。
 */
class AndroidKeepAliveStatusSource(context: Context) : KeepAliveStatusSource {

    private val appContext = context.applicationContext

    override suspend fun sample(): KeepAliveStatus = withContext(Dispatchers.IO) {
        val settings = AppSettings.from(appContext)
        val coreConnected = VFlowCoreBridge.ping() && VFlowCoreBridge.isConnected
        val corePrivilege = if (coreConnected) {
            when (VFlowCoreBridge.privilegeMode) {
                VFlowCoreBridge.PrivilegeMode.ROOT -> CorePrivilege.ROOT
                VFlowCoreBridge.PrivilegeMode.SHELL -> CorePrivilege.SHIZUKU
                VFlowCoreBridge.PrivilegeMode.NONE -> CorePrivilege.NONE
            }
        } else {
            CorePrivilege.NONE
        }
        val powerManager = appContext.getSystemService(PowerManager::class.java)

        KeepAliveStatus.from(
            KeepAliveSignals(
                triggerServiceRunning = isTriggerServiceRunning(),
                accessibilityEnabled = AccessibilityServiceStatus.isEnabledInSettings(appContext),
                accessibilityConnected = AccessibilityServiceStatus.isRunning(appContext),
                batteryOptimizationIgnored = powerManager?.isIgnoringBatteryOptimizations(
                    appContext.packageName
                ) == true,
                notificationsEnabled = NotificationManagerCompat.from(appContext)
                    .areNotificationsEnabled(),
                coreConnected = coreConnected,
                corePrivilege = corePrivilege,
                mutualKeepAliveEnabled = settings.mutualKeepAliveEnabled()
            )
        )
    }

    @Suppress("DEPRECATION")
    private fun isTriggerServiceRunning(): Boolean {
        val activityManager = appContext.getSystemService(ActivityManager::class.java)
            ?: return false
        return try {
            activityManager.getRunningServices(Int.MAX_VALUE).any { serviceInfo ->
                serviceInfo.service.packageName == appContext.packageName &&
                    serviceInfo.service.className == TriggerService::class.java.name
            }
        } catch (_: Exception) {
            false
        }
    }
}
