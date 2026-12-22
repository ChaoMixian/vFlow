// 文件: main/java/com/chaomixian/vflow/services/BootReceiver.kt
// 描述: 在设备启动完成或应用升级后恢复 TriggerService、权限守护与 Core。
package com.chaomixian.vflow.services

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.chaomixian.vflow.core.logging.DebugLogger
import com.chaomixian.vflow.data.settings.AppSettings

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> Unit
            else -> return
        }

        val appSettings = AppSettings.from(context)
        val actions = bootActions(
            BootStartupSettings(
                accessibilityGuardEnabled = appSettings.accessibilityGuardEnabled(),
                coreAutoStartEnabled = appSettings.coreAutoStartEnabled(),
            )
        )

        DebugLogger.i(
            TAG,
            "startup action=${intent.action} trigger=${actions.startTriggerService} " +
                "guardian=${actions.startPermissionGuardian} core=${actions.startCore}"
        )

        if (actions.startTriggerService) {
            startTriggerService(context)
        }
        if (actions.startPermissionGuardian) {
            startPermissionGuardian(context)
        }
        if (actions.startCore) {
            startCore(context)
        }
    }

    private fun startTriggerService(context: Context) {
        runCatching {
            val serviceIntent = Intent(context, TriggerService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        }.onSuccess {
            DebugLogger.i(TAG, "startup component=TriggerService result=start_requested")
        }.onFailure { error ->
            DebugLogger.e(
                TAG,
                "startup component=TriggerService result=failure error=${error.javaClass.simpleName}",
                error
            )
        }
    }

    private fun startPermissionGuardian(context: Context) {
        // Android 只保留一个 Service 实例；重复调用只会触发 onStartCommand，onCreate 的守护任务也会复用。
        runCatching {
            PermissionGuardianService.start(context)
        }.onSuccess {
            DebugLogger.i(TAG, "startup component=PermissionGuardianService result=start_requested")
        }.onFailure { error ->
            DebugLogger.e(
                TAG,
                "startup component=PermissionGuardianService result=failure error=${error.javaClass.simpleName}",
                error
            )
        }
    }

    private fun startCore(context: Context) {
        runCatching {
            val coreIntent = Intent(context, CoreManagementService::class.java).apply {
                action = CoreManagementService.ACTION_START_CORE
                putExtra(CoreManagementService.EXTRA_AUTO_START, true)
            }
            context.startService(coreIntent)
        }.onSuccess {
            DebugLogger.i(TAG, "startup component=CoreManagementService result=start_requested")
        }.onFailure { error ->
            DebugLogger.e(
                TAG,
                "startup component=CoreManagementService result=failure error=${error.javaClass.simpleName}",
                error
            )
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
