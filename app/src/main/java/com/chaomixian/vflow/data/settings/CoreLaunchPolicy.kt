package com.chaomixian.vflow.data.settings

/**
 * Core 启动方式的纯策略。
 *
 * 不依赖 Android，输入只有保存的偏好与当前能力探测结果，便于 JVM 单测覆盖全矩阵。
 */
object CoreLaunchPolicy {

    data class Decision(
        val mode: CoreLaunchMode,
        val reason: String
    )

    const val REASON_NO_PREFERENCE_ROOT_AVAILABLE = "no_preference_root_available"
    const val REASON_NO_PREFERENCE_SHIZUKU_DEFAULT = "no_preference_shizuku_default"
    const val REASON_NO_PREFERENCE_NEITHER_AVAILABLE =
        "no_preference_neither_available_default_shizuku"
    const val REASON_PREFERENCE_ROOT_AVAILABLE = "preference_root_available"
    const val REASON_PREFERENCE_ROOT_FALLBACK_SHIZUKU =
        "preference_root_unavailable_fallback_shizuku"
    const val REASON_PREFERENCE_ROOT_NEITHER_AVAILABLE =
        "preference_root_neither_available"
    const val REASON_PREFERENCE_SHIZUKU_AVAILABLE = "preference_shizuku_available"
    const val REASON_PREFERENCE_SHIZUKU_FALLBACK_ROOT =
        "preference_shizuku_unavailable_fallback_root"
    const val REASON_PREFERENCE_SHIZUKU_NEITHER_AVAILABLE =
        "preference_shizuku_neither_available"

    fun decide(
        preference: CoreLaunchMode?,
        rootAvailable: Boolean,
        shizukuAvailable: Boolean
    ): Decision {
        if (preference == null) {
            return when {
                rootAvailable -> Decision(
                    CoreLaunchMode.ROOT,
                    REASON_NO_PREFERENCE_ROOT_AVAILABLE
                )
                shizukuAvailable -> Decision(
                    CoreLaunchMode.SHIZUKU,
                    REASON_NO_PREFERENCE_SHIZUKU_DEFAULT
                )
                else -> Decision(
                    CoreLaunchMode.SHIZUKU,
                    REASON_NO_PREFERENCE_NEITHER_AVAILABLE
                )
            }
        }

        return when (preference) {
            CoreLaunchMode.ROOT -> when {
                rootAvailable -> Decision(
                    CoreLaunchMode.ROOT,
                    REASON_PREFERENCE_ROOT_AVAILABLE
                )
                shizukuAvailable -> Decision(
                    CoreLaunchMode.SHIZUKU,
                    REASON_PREFERENCE_ROOT_FALLBACK_SHIZUKU
                )
                else -> Decision(
                    CoreLaunchMode.ROOT,
                    REASON_PREFERENCE_ROOT_NEITHER_AVAILABLE
                )
            }
            CoreLaunchMode.SHIZUKU -> when {
                shizukuAvailable -> Decision(
                    CoreLaunchMode.SHIZUKU,
                    REASON_PREFERENCE_SHIZUKU_AVAILABLE
                )
                rootAvailable -> Decision(
                    CoreLaunchMode.ROOT,
                    REASON_PREFERENCE_SHIZUKU_FALLBACK_ROOT
                )
                else -> Decision(
                    CoreLaunchMode.SHIZUKU,
                    REASON_PREFERENCE_SHIZUKU_NEITHER_AVAILABLE
                )
            }
        }
    }
}
