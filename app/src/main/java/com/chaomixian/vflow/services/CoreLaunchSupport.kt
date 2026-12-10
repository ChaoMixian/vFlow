package com.chaomixian.vflow.services

import androidx.annotation.StringRes
import com.chaomixian.vflow.R
import java.io.File

/**
 * 可测试的 Core 启动失败分类。
 */
enum class CoreLaunchFailure {
    STORAGE_PERMISSION_MISSING,
    DEX_DEPLOY_FAILED,
    LOG_DIRECTORY_UNAVAILABLE,
    SHELL_EXECUTION_FAILED,
    CORE_NOT_RESPONDING,
    UNEXPECTED
}

@StringRes
internal fun CoreLaunchFailure.messageRes(): Int = when (this) {
    CoreLaunchFailure.STORAGE_PERMISSION_MISSING -> R.string.core_launch_failed_storage
    CoreLaunchFailure.LOG_DIRECTORY_UNAVAILABLE -> R.string.core_launch_failed_log_directory
    CoreLaunchFailure.DEX_DEPLOY_FAILED,
    CoreLaunchFailure.SHELL_EXECUTION_FAILED,
    CoreLaunchFailure.CORE_NOT_RESPONDING,
    CoreLaunchFailure.UNEXPECTED -> R.string.core_launch_failed_detail
}

internal fun CoreLaunchFailure.usesDetail(): Boolean = when (this) {
    CoreLaunchFailure.STORAGE_PERMISSION_MISSING,
    CoreLaunchFailure.LOG_DIRECTORY_UNAVAILABLE -> false
    CoreLaunchFailure.DEX_DEPLOY_FAILED,
    CoreLaunchFailure.SHELL_EXECUTION_FAILED,
    CoreLaunchFailure.CORE_NOT_RESPONDING,
    CoreLaunchFailure.UNEXPECTED -> true
}

/**
 * 将 Dex 部署结果归类为可读的失败原因，供启动流程和 JVM 回归测试共用。
 */
internal fun classifyDexDeployFailure(
    storageGranted: Boolean,
    error: Throwable?,
    deployedSize: Long?
): CoreLaunchFailure? = when {
    !storageGranted -> CoreLaunchFailure.STORAGE_PERMISSION_MISSING
    error != null -> CoreLaunchFailure.DEX_DEPLOY_FAILED
    deployedSize != null && deployedSize == 0L -> CoreLaunchFailure.DEX_DEPLOY_FAILED
    else -> null
}

internal data class CoreLogLocation(
    val directory: File,
    val isFallback: Boolean
)

/**
 * 优先使用公共日志目录；旧版本 UID 遗留导致不可写时，回退到应用专属外部目录。
 */
internal fun resolveCoreLogLocation(
    externalDir: File,
    appExternalDir: File?,
    isUsable: (File) -> Boolean
): CoreLogLocation? {
    if (isUsable(externalDir)) {
        return CoreLogLocation(externalDir, isFallback = false)
    }
    if (appExternalDir != null && appExternalDir != externalDir && isUsable(appExternalDir)) {
        return CoreLogLocation(appExternalDir, isFallback = true)
    }
    return null
}

/**
 * 把 UI 操作调度到主线程，并兜住提示本身抛出的异常，避免后台线程出现未捕获异常。
 */
internal class MainThreadUiDispatcher(
    private val post: (() -> Unit) -> Unit,
    private val onError: (Throwable) -> Unit = {}
) {
    fun dispatch(action: () -> Unit) {
        try {
            post {
                try {
                    action()
                } catch (t: Throwable) {
                    onError(t)
                }
            }
        } catch (t: Throwable) {
            onError(t)
        }
    }
}
