package com.chaomixian.vflow.ui.settings

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.keepalive.KeepAliveStatus
import com.chaomixian.vflow.core.keepalive.KeepAliveStatusSource
import com.chaomixian.vflow.core.locale.LocaleManager
import com.chaomixian.vflow.core.locale.toast
import com.chaomixian.vflow.data.settings.AppSettings
import com.chaomixian.vflow.data.settings.AppearanceManager
import com.chaomixian.vflow.data.settings.OemFamily
import com.chaomixian.vflow.data.settings.OemSurvivalGuide
import com.chaomixian.vflow.data.settings.OemSurvivalItem
import com.chaomixian.vflow.data.settings.OemSurvivalItemType
import com.chaomixian.vflow.services.AndroidKeepAliveStatusSource
import com.chaomixian.vflow.ui.common.VFlowTheme

class OemSurvivalGuideActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        val languageCode = LocaleManager.getLanguage(newBase)
        val localizedContext = LocaleManager.applyLanguage(newBase, languageCode)
        val context = AppearanceManager.applyDisplayScale(localizedContext)
        super.attachBaseContext(context)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            VFlowTheme {
                OemSurvivalGuideScreen(onBack = { finish() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OemSurvivalGuideScreen(
    onBack: () -> Unit,
    guide: OemSurvivalGuide = OemSurvivalGuide.forManufacturer(
        Build.MANUFACTURER,
        Build.BRAND
    ),
    keepAliveStatusSource: KeepAliveStatusSource? = null
) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val settings = remember(appContext) { AppSettings.from(appContext) }
    val statusSource = remember(keepAliveStatusSource, appContext) {
        keepAliveStatusSource ?: AndroidKeepAliveStatusSource(appContext)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    var batteryOptimizationIgnored by remember {
        mutableStateOf(isBatteryOptimizationIgnored(appContext))
    }
    var guidedItems by remember {
        mutableStateOf(loadGuidedItems(settings, guide))
    }
    var keepAliveStatus by remember { mutableStateOf<KeepAliveStatus?>(null) }
    var resumeCount by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner, guide) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryOptimizationIgnored = isBatteryOptimizationIgnored(appContext)
                guidedItems = loadGuidedItems(settings, guide)
                resumeCount += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            resumeCount += 1
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(resumeCount, statusSource) {
        if (resumeCount > 0) {
            keepAliveStatus = statusSource.sample()
        }
    }

    val vendorLabel = if (guide.family == OemFamily.GENERIC) {
        stringResource(R.string.oem_survival_vendor_generic)
    } else {
        guide.vendorName
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.oem_survival_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            KeepAliveStatusCard(status = keepAliveStatus)

            GuideIntroCard(vendorLabel = vendorLabel)

            BatteryOptimizationCard(
                ignored = batteryOptimizationIgnored,
                onOpenSettings = {
                    if (!OemSurvivalIntentLauncher.openBatteryOptimizationSettings(context)) {
                        context.toast(R.string.oem_survival_open_failed)
                    }
                }
            )

            Text(
                text = stringResource(R.string.oem_survival_section_items),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp)
            )

            guide.items.forEach { item ->
                SurvivalItemCard(
                    item = item,
                    family = guide.family,
                    guided = item.type in guidedItems,
                    onOpenSettings = {
                        if (OemSurvivalIntentLauncher.openItem(context, guide, item.type)) {
                            settings.setOemSurvivalItemGuided(guide.family, item.type, true)
                            guidedItems = guidedItems + item.type
                        } else {
                            context.toast(R.string.oem_survival_open_failed)
                        }
                    },
                    onMarkGuided = {
                        settings.setOemSurvivalItemGuided(guide.family, item.type, true)
                        guidedItems = guidedItems + item.type
                    }
                )
            }

            Text(
                text = stringResource(R.string.oem_survival_footnote),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun GuideIntroCard(vendorLabel: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = stringResource(R.string.oem_survival_intro),
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                text = stringResource(R.string.oem_survival_vendor_label, vendorLabel),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun BatteryOptimizationCard(
    ignored: Boolean,
    onOpenSettings: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.BatterySaver,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(R.string.oem_survival_battery_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    text = stringResource(
                        if (ignored) {
                            R.string.oem_survival_battery_ignored
                        } else {
                            R.string.oem_survival_battery_not_ignored
                        }
                    ),
                    positive = ignored
                )
            }
            Text(
                text = stringResource(R.string.oem_survival_battery_desc),
                style = MaterialTheme.typography.bodyMedium
            )
            TextButton(
                onClick = onOpenSettings,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(stringResource(R.string.oem_survival_open_settings))
            }
        }
    }
}

@Composable
private fun SurvivalItemCard(
    item: OemSurvivalItem,
    family: OemFamily,
    guided: Boolean,
    onOpenSettings: () -> Unit,
    onMarkGuided: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(itemTitleRes(item.type)),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    text = stringResource(
                        if (guided) {
                            R.string.oem_survival_status_guided
                        } else {
                            R.string.oem_survival_status_unconfirmed
                        }
                    ),
                    positive = guided
                )
            }
            Text(
                text = stringResource(itemDescriptionRes(item.type)),
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = stringResource(
                    R.string.oem_survival_manual_path,
                    stringResource(manualPathRes(family, item.type))
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                if (!guided) {
                    TextButton(onClick = onMarkGuided) {
                        Text(stringResource(R.string.oem_survival_mark_guided))
                    }
                }
                TextButton(onClick = onOpenSettings) {
                    Text(stringResource(R.string.oem_survival_open_settings))
                }
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, positive: Boolean) {
    val containerColor = if (positive) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (positive) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = containerColor,
        contentColor = contentColor
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

private fun isBatteryOptimizationIgnored(context: Context): Boolean {
    val powerManager = context.getSystemService(PowerManager::class.java) ?: return false
    return powerManager.isIgnoringBatteryOptimizations(context.packageName)
}

private fun loadGuidedItems(
    settings: AppSettings,
    guide: OemSurvivalGuide
): Set<OemSurvivalItemType> = OemSurvivalItemType.entries
    .filter { settings.isOemSurvivalItemGuided(guide.family, it) }
    .toSet()

private fun itemTitleRes(type: OemSurvivalItemType): Int = when (type) {
    OemSurvivalItemType.AUTOSTART -> R.string.oem_survival_item_autostart
    OemSurvivalItemType.ASSOCIATED_START -> R.string.oem_survival_item_associated_start
    OemSurvivalItemType.BACKGROUND_POPUP -> R.string.oem_survival_item_background_popup
    OemSurvivalItemType.POWER_SAVING -> R.string.oem_survival_item_power_saving
    OemSurvivalItemType.LOCK_BACKGROUND -> R.string.oem_survival_item_lock_background
}

private fun itemDescriptionRes(type: OemSurvivalItemType): Int = when (type) {
    OemSurvivalItemType.AUTOSTART -> R.string.oem_survival_item_autostart_desc
    OemSurvivalItemType.ASSOCIATED_START -> R.string.oem_survival_item_associated_start_desc
    OemSurvivalItemType.BACKGROUND_POPUP -> R.string.oem_survival_item_background_popup_desc
    OemSurvivalItemType.POWER_SAVING -> R.string.oem_survival_item_power_saving_desc
    OemSurvivalItemType.LOCK_BACKGROUND -> R.string.oem_survival_item_lock_background_desc
}

private fun manualPathRes(family: OemFamily, type: OemSurvivalItemType): Int = when (family) {
    OemFamily.XIAOMI -> when (type) {
        OemSurvivalItemType.AUTOSTART -> R.string.oem_survival_manual_xiaomi_autostart
        OemSurvivalItemType.ASSOCIATED_START -> R.string.oem_survival_manual_xiaomi_associated_start
        OemSurvivalItemType.BACKGROUND_POPUP -> R.string.oem_survival_manual_xiaomi_background_popup
        OemSurvivalItemType.POWER_SAVING -> R.string.oem_survival_manual_xiaomi_power_saving
        OemSurvivalItemType.LOCK_BACKGROUND -> R.string.oem_survival_manual_xiaomi_lock_background
    }
    OemFamily.COLOR_OS -> when (type) {
        OemSurvivalItemType.AUTOSTART -> R.string.oem_survival_manual_coloros_autostart
        OemSurvivalItemType.ASSOCIATED_START -> R.string.oem_survival_manual_coloros_associated_start
        OemSurvivalItemType.BACKGROUND_POPUP -> R.string.oem_survival_manual_coloros_background_popup
        OemSurvivalItemType.POWER_SAVING -> R.string.oem_survival_manual_coloros_power_saving
        OemSurvivalItemType.LOCK_BACKGROUND -> R.string.oem_survival_manual_coloros_lock_background
    }
    OemFamily.VIVO -> when (type) {
        OemSurvivalItemType.AUTOSTART -> R.string.oem_survival_manual_vivo_autostart
        OemSurvivalItemType.ASSOCIATED_START -> R.string.oem_survival_manual_vivo_associated_start
        OemSurvivalItemType.BACKGROUND_POPUP -> R.string.oem_survival_manual_vivo_background_popup
        OemSurvivalItemType.POWER_SAVING -> R.string.oem_survival_manual_vivo_power_saving
        OemSurvivalItemType.LOCK_BACKGROUND -> R.string.oem_survival_manual_vivo_lock_background
    }
    OemFamily.HUAWEI -> when (type) {
        OemSurvivalItemType.AUTOSTART -> R.string.oem_survival_manual_huawei_autostart
        OemSurvivalItemType.ASSOCIATED_START -> R.string.oem_survival_manual_huawei_associated_start
        OemSurvivalItemType.BACKGROUND_POPUP -> R.string.oem_survival_manual_generic_background_popup
        OemSurvivalItemType.POWER_SAVING -> R.string.oem_survival_manual_huawei_power_saving
        OemSurvivalItemType.LOCK_BACKGROUND -> R.string.oem_survival_manual_huawei_lock_background
    }
    OemFamily.GENERIC -> when (type) {
        OemSurvivalItemType.AUTOSTART -> R.string.oem_survival_manual_generic_autostart
        OemSurvivalItemType.ASSOCIATED_START -> R.string.oem_survival_manual_generic_associated_start
        OemSurvivalItemType.BACKGROUND_POPUP -> R.string.oem_survival_manual_generic_background_popup
        OemSurvivalItemType.POWER_SAVING -> R.string.oem_survival_manual_generic_power_saving
        OemSurvivalItemType.LOCK_BACKGROUND -> R.string.oem_survival_manual_generic_lock_background
    }
}
