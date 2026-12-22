package com.chaomixian.vflow.data.settings

import android.content.Context
import android.content.SharedPreferences

/**
 * vFlow Core 的启动方式。
 */
enum class CoreLaunchMode(val preferenceValue: String) {
    ROOT("root"),
    SHIZUKU("shizuku"),
}

/**
 * 默认 Shell 偏好模式。
 */
enum class ShellPreferenceMode(val preferenceValue: String) {
    SHIZUKU("shizuku"),
    ROOT("root"),
    CORE("core"),
    CORE_ROOT("core_root"),
}

/**
 * vFlowPrefs 中关键设置的单一权威读取入口。
 *
 * 键名与合法字符串的映射只允许存在于本文件，避免各调用点自行解析造成语义漂移。
 */
class AppSettings(private val prefs: SharedPreferences) {

    fun coreLaunchMode(): CoreLaunchMode = coreLaunchModeOrNull() ?: CoreLaunchMode.SHIZUKU

    fun coreLaunchModeOrNull(): CoreLaunchMode? {
        val raw = prefs.getString(KEY_PREFERRED_CORE_LAUNCH_MODE, null)
        return CoreLaunchMode.entries.firstOrNull { it.preferenceValue == raw }
    }

    fun setCoreLaunchMode(mode: CoreLaunchMode) {
        prefs.edit().putString(KEY_PREFERRED_CORE_LAUNCH_MODE, mode.preferenceValue).apply()
    }

    fun shellMode(): ShellPreferenceMode = shellModeFromPreference(
        prefs.getString(KEY_DEFAULT_SHELL_MODE, null)
    )

    fun setShellMode(mode: ShellPreferenceMode) {
        prefs.edit().putString(KEY_DEFAULT_SHELL_MODE, mode.preferenceValue).apply()
    }

    /**
     * App→Core 自动拉起开关。
     *
     * Core→App 方向的唤醒仍由 Core 侧 App Watcher 常开执行；本批不改变该语义。
     */
    fun mutualKeepAliveEnabled(): Boolean =
        prefs.getBoolean(KEY_MUTUAL_KEEP_ALIVE_ENABLED, true)

    fun setMutualKeepAliveEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_MUTUAL_KEEP_ALIVE_ENABLED, enabled).apply()
    }

    fun accessibilityDisguiseEnabled(): Boolean =
        prefs.getBoolean(KEY_ACCESSIBILITY_DISGUISE_ENABLED, false)

    fun setAccessibilityDisguiseEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ACCESSIBILITY_DISGUISE_ENABLED, enabled).apply()
    }

    fun accessibilityGuardEnabled(): Boolean =
        prefs.getBoolean(KEY_ACCESSIBILITY_GUARD_ENABLED, false)

    fun setAccessibilityGuardEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ACCESSIBILITY_GUARD_ENABLED, enabled).apply()
    }

    fun autoEnableAccessibility(): Boolean =
        prefs.getBoolean(KEY_AUTO_ENABLE_ACCESSIBILITY, false)

    fun setAutoEnableAccessibility(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_ENABLE_ACCESSIBILITY, enabled).apply()
    }

    fun coreAutoStartEnabled(): Boolean =
        prefs.getBoolean(KEY_CORE_AUTO_START_ENABLED, false)

    fun setCoreAutoStartEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CORE_AUTO_START_ENABLED, enabled).apply()
    }

    fun forceKeepAliveEnabled(): Boolean =
        prefs.getBoolean(KEY_FORCE_KEEP_ALIVE_ENABLED, false)

    fun setForceKeepAliveEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FORCE_KEEP_ALIVE_ENABLED, enabled).apply()
    }

    fun isOemSurvivalItemGuided(family: OemFamily, item: OemSurvivalItemType): Boolean =
        prefs.getBoolean(KEY_OEM_SURVIVAL_GUIDED_PREFIX + family.name + "_" + item.name, false)

    fun setOemSurvivalItemGuided(
        family: OemFamily,
        item: OemSurvivalItemType,
        guided: Boolean
    ) {
        prefs.edit()
            .putBoolean(KEY_OEM_SURVIVAL_GUIDED_PREFIX + family.name + "_" + item.name, guided)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "vFlowPrefs"

        internal const val KEY_PREFERRED_CORE_LAUNCH_MODE = "preferred_core_launch_mode"
        internal const val KEY_DEFAULT_SHELL_MODE = "default_shell_mode"
        internal const val KEY_MUTUAL_KEEP_ALIVE_ENABLED = "mutual_keep_alive_enabled"
        internal const val KEY_ACCESSIBILITY_DISGUISE_ENABLED = "accessibilityDisguiseEnabled"
        internal const val KEY_ACCESSIBILITY_GUARD_ENABLED = "accessibilityGuardEnabled"
        internal const val KEY_AUTO_ENABLE_ACCESSIBILITY = "autoEnableAccessibility"
        internal const val KEY_CORE_AUTO_START_ENABLED = "core_auto_start_enabled"
        internal const val KEY_FORCE_KEEP_ALIVE_ENABLED = "forceKeepAliveEnabled"
        internal const val KEY_OEM_SURVIVAL_GUIDED_PREFIX = "oem_survival_guided_"

        fun from(context: Context): AppSettings =
            AppSettings(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

        internal fun shellModeFromPreference(value: String?): ShellPreferenceMode =
            ShellPreferenceMode.entries.firstOrNull { it.preferenceValue == value }
                ?: ShellPreferenceMode.SHIZUKU
    }
}
