package com.chaomixian.vflow.ui.settings

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.chaomixian.vflow.data.settings.OemIntentCandidate
import com.chaomixian.vflow.data.settings.OemSurvivalGuide
import com.chaomixian.vflow.data.settings.OemSurvivalItemType

object OemSurvivalIntentLauncher {

    fun openItem(
        context: Context,
        guide: OemSurvivalGuide,
        itemType: OemSurvivalItemType
    ): Boolean {
        val item = guide.items.firstOrNull { it.type == itemType } ?: return false
        for (candidate in item.intentCandidates) {
            if (tryStart(context, candidate.toIntent(context))) {
                return true
            }
        }
        return tryStart(context, applicationDetailsIntent(context))
    }

    fun openBatteryOptimizationSettings(context: Context): Boolean {
        val packageUri = Uri.fromParts("package", context.packageName, null)
        val candidates = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        )
        for (intent in candidates) {
            if (tryStart(context, intent)) {
                return true
            }
        }
        return tryStart(context, applicationDetailsIntent(context))
    }

    private fun OemIntentCandidate.toIntent(context: Context): Intent {
        val intent = Intent()
        action?.let { intent.action = it }
        data?.let { intent.data = Uri.parse(it) }
        if (!componentPackage.isNullOrBlank() && !componentClass.isNullOrBlank()) {
            intent.component = ComponentName(componentPackage, componentClass)
        }
        packageNameExtraKey?.let { intent.putExtra(it, context.packageName) }
        return intent
    }

    private fun applicationDetailsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )

    private fun tryStart(context: Context, intent: Intent): Boolean {
        return try {
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
