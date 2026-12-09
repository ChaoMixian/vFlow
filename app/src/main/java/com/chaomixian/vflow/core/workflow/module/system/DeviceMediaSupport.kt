package com.chaomixian.vflow.core.workflow.module.system

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 拍照/录音模块共享的纯 JVM 逻辑，便于单元测试。
 */
internal object DeviceMediaSupport {

    // CaptureRequest.CONTROL_AF_MODE_* 的数值，抽成常量以便 JVM 单测直接使用。
    const val AF_MODE_OFF = 0
    const val AF_MODE_CONTINUOUS_PICTURE = 4

    data class CameraFacing(val id: String, val lensFacing: Int?)

    sealed class SaveTarget {
        data class FileTarget(val file: File) : SaveTarget()
        data class Invalid(val reason: String) : SaveTarget()
    }

    /**
     * 统一的保存路径策略：
     * - 空路径 -> 默认目录 + 生成文件名
     * - 目录（以 / 结尾或已存在目录）-> 目录内生成文件名
     * - 文件路径 -> 直接使用
     * - 相对路径、content://、非法字符、无法创建的父目录 -> 明确失败
     */
    fun resolveSaveTarget(rawPath: String, defaultDir: File, defaultFileName: String): SaveTarget {
        val raw = rawPath.trim()
        if (raw.isEmpty()) {
            return resolveDirectoryTarget(defaultDir, defaultFileName, "默认保存目录")
        }
        if (raw.contains('\u0000')) {
            return SaveTarget.Invalid("保存路径包含非法字符（NUL）。")
        }
        if (raw.startsWith("content://", ignoreCase = true)) {
            return SaveTarget.Invalid("保存路径仅支持本地文件系统路径，不支持 content:// URI：$raw")
        }

        val localPath = if (raw.startsWith("file://", ignoreCase = true)) raw.substring(7) else raw
        val path = localPath.trim()
        if (path.isEmpty()) {
            return SaveTarget.Invalid("保存路径为空。")
        }

        val file = File(path)
        if (!file.isAbsolute) {
            return SaveTarget.Invalid("保存路径必须是绝对路径：$raw")
        }

        val directoryLike = path.endsWith("/") || path.endsWith(File.separator) || file.isDirectory
        if (directoryLike) {
            return resolveDirectoryTarget(file, defaultFileName, "保存目录")
        }

        val name = file.name
        if (name.isBlank() || name == "." || name == "..") {
            return SaveTarget.Invalid("保存路径缺少有效的文件名：$raw")
        }
        val parent = file.parentFile
            ?: return SaveTarget.Invalid("保存路径必须包含目录：$raw")
        if (!ensureDirectory(parent)) {
            return SaveTarget.Invalid("无法创建保存目录或该路径不是目录：${parent.absolutePath}")
        }
        return SaveTarget.FileTarget(file)
    }

    private fun resolveDirectoryTarget(dir: File, fileName: String, label: String): SaveTarget {
        if (!ensureDirectory(dir)) {
            return SaveTarget.Invalid("无法创建${label}或该路径不是目录：${dir.absolutePath}")
        }
        return SaveTarget.FileTarget(File(dir, fileName))
    }

    private fun ensureDirectory(dir: File): Boolean {
        if (dir.exists()) return dir.isDirectory
        return dir.mkdirs() && dir.isDirectory
    }

    /**
     * 只按镜头朝向匹配，找不到时返回 null，绝不回退到其它镜头。
     */
    fun findCameraIdForFacing(cameras: List<CameraFacing>, desiredLensFacing: Int): String? =
        cameras.firstOrNull { it.lensFacing == desiredLensFacing }?.id

    /**
     * 仅当设备声明支持连续自动对焦时才启用，否则使用 OFF。
     */
    fun selectAutoFocusMode(availableModes: IntArray?): Int =
        if (availableModes != null && AF_MODE_CONTINUOUS_PICTURE in availableModes) {
            AF_MODE_CONTINUOUS_PICTURE
        } else {
            AF_MODE_OFF
        }

    /**
     * 是否请求 MediaScanner 收录：排除应用私有目录与 Android/data，避免无效扫描。
     */
    fun shouldRequestMediaScan(file: File, excludedRoots: List<File>): Boolean {
        val target = file.absoluteFile.toPath().normalize().toFile()
        return excludedRoots.none { root ->
            val normalizedRoot = root.absoluteFile.toPath().normalize().toFile()
            target == normalizedRoot ||
                target.path.startsWith(normalizedRoot.path.trimEnd(File.separatorChar) + File.separator)
        }
    }
}

internal enum class DeviceAccessErrorKind {
    SECURITY,
    CAMERA_ACCESS,
    UNKNOWN
}

internal fun classifyDeviceAccessError(error: Throwable): DeviceAccessErrorKind = when {
    error is SecurityException -> DeviceAccessErrorKind.SECURITY
    error.javaClass.name == "android.hardware.camera2.CameraAccessException" -> DeviceAccessErrorKind.CAMERA_ACCESS
    else -> DeviceAccessErrorKind.UNKNOWN
}

internal object DeviceCaptureMessages {
    const val BACKGROUND_HINT =
        "Android 9+ 禁止后台应用访问相机/麦克风；请保持 vFlow 在前台，或通过前台服务执行该工作流。"

    fun cameraFailure(
        kind: DeviceAccessErrorKind,
        lensLabel: String,
        detail: String?
    ): String {
        val suffix = detailSuffix(detail)
        return when (kind) {
            DeviceAccessErrorKind.SECURITY ->
                "相机权限被拒绝或系统禁止访问相机，请检查相机权限。$BACKGROUND_HINT$suffix"
            DeviceAccessErrorKind.CAMERA_ACCESS ->
                "无法访问${lensLabel}摄像头，请确认相机权限、相机未被其他应用占用，并且应用在前台。$BACKGROUND_HINT$suffix"
            DeviceAccessErrorKind.UNKNOWN ->
                "${lensLabel}摄像头拍照失败，请确认相机权限已授予且应用在前台。$BACKGROUND_HINT$suffix"
        }
    }

    fun microphoneFailure(kind: DeviceAccessErrorKind, detail: String?): String {
        val suffix = detailSuffix(detail)
        return when (kind) {
            DeviceAccessErrorKind.SECURITY ->
                "麦克风权限被拒绝或系统禁止录音，请检查录音权限。$BACKGROUND_HINT$suffix"
            DeviceAccessErrorKind.CAMERA_ACCESS ->
                "系统限制了音频采集访问，请检查录音权限。$BACKGROUND_HINT$suffix"
            DeviceAccessErrorKind.UNKNOWN ->
                "启动录音失败，请确认录音权限已授予且麦克风未被其他应用占用。$BACKGROUND_HINT$suffix"
        }
    }

    private fun detailSuffix(detail: String?): String {
        val text = detail?.trim().orEmpty()
        return if (text.isEmpty()) "" else "（$text）"
    }
}

/**
 * 保证清理动作只执行一次，且任何一个清理动作抛异常都不影响后续清理。
 */
internal class OneShotCleanup(private val actions: List<() -> Unit>) {
    private val closed = AtomicBoolean(false)

    val isClosed: Boolean
        get() = closed.get()

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        for (action in actions) {
            try {
                action()
            } catch (_: Throwable) {
                // 清理阶段必须吞掉所有异常，避免覆盖原始结果或取消信号。
            }
        }
    }
}

/**
 * MediaRecorder 的 stop/reset/release 只执行一次，取消或异常路径都安全。
 */
internal class OneShotRecorderShutdown(
    stop: () -> Unit,
    reset: () -> Unit,
    release: () -> Unit
) {
    private val cleanup = OneShotCleanup(listOf(stop, reset, release))

    fun shutdown() = cleanup.close()
}
