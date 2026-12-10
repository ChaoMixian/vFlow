package com.chaomixian.vflow.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.logging.DebugLogger

internal object CoreLaunchNotifications {
    private const val TAG = "CoreLaunchNotifications"
    private const val CHANNEL_ID = "core_status_channel"
    private const val FAILURE_NOTIFICATION_ID = 3002
    private const val LOG_FALLBACK_NOTIFICATION_ID = 3003

    fun failureMessage(context: Context, failure: CoreLaunchFailure, detail: String?): String {
        if (!failure.usesDetail()) {
            return context.getString(failure.messageRes())
        }
        val safeDetail = detail?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.core_launch_failed_unknown)
        return context.getString(failure.messageRes(), safeDetail)
    }

    fun showFailure(context: Context, failure: CoreLaunchFailure, detail: String?) {
        runCatching {
            ensureChannel(context)
            notify(
                context = context,
                id = FAILURE_NOTIFICATION_ID,
                title = context.getString(R.string.core_launch_failed_title),
                message = failureMessage(context, failure, detail)
            )
        }.onFailure {
            DebugLogger.w(TAG, "无法显示 Core 启动失败通知", it)
        }
    }

    fun showLogFallback(context: Context) {
        runCatching {
            ensureChannel(context)
            notify(
                context = context,
                id = LOG_FALLBACK_NOTIFICATION_ID,
                title = context.getString(R.string.core_log_fallback_title),
                message = context.getString(R.string.core_log_fallback_message)
            )
        }.onFailure {
            DebugLogger.w(TAG, "无法显示 Core 日志回退通知", it)
        }
    }

    private fun notify(context: Context, id: Int, title: String, message: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        manager.notify(id, notification)
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.core_status_notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.core_status_notification_channel_description)
        }
        manager.createNotificationChannel(channel)
    }
}
