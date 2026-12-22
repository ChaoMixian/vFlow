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

    fun mutualKeepAliveEnabled(): Boolean =
        prefs.getBoolean(KEY_MUTUAL_KEEP_ALIVE_ENABLED, true)

    fun setMutualKeepAliveEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_MUTUAL_KEEP_ALIVE_ENABLED, enabled).apply()
    }

    companion object {
        const val PREFS_NAME = "vFlowPrefs"

        internal const val KEY_PREFERRED_CORE_LAUNCH_MODE = "preferred_core_launch_mode"
        internal const val KEY_DEFAULT_SHELL_MODE = "default_shell_mode"
        internal const val KEY_MUTUAL_KEEP_ALIVE_ENABLED = "mutual_keep_alive_enabled"

        fun from(context: Context): AppSettings =
            AppSettings(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

        internal fun shellModeFromPreference(value: String?): ShellPreferenceMode =
            ShellPreferenceMode.entries.firstOrNull { it.preferenceValue == value }
                ?: ShellPreferenceMode.SHIZUKU
    }
}
