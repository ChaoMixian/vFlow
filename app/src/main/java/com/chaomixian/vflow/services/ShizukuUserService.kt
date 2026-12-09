// 文件: main/java/com/chaomixian/vflow/services/ShizukuUserService.kt
package com.chaomixian.vflow.services

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.view.Surface
import com.chaomixian.vflow.core.logging.DebugLogger
import kotlinx.coroutines.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Shizuku 用户服务。
 * 负责执行 Shell 命令和管理虚拟屏幕。
 */
class ShizukuUserService(private val context: Context) : IShizukuUserService.Stub() {

    // 为服务本身创建一个独立的协程作用域
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var watcherJob: Job? = null // 用于持有守护任务的引用
    private val virtualDisplays = ConcurrentHashMap<Int, VirtualDisplay>()

    companion object {
        private const val TAG = "vFlowShellService"
        private const val RESULT_OUTPUT = "output"
        private const val RESULT_EXIT_CODE = "exitCode"
        private const val RESULT_SUCCESS = "success"
        private const val SHELL_PACKAGE_NAME = "com.android.shell"
        // Legacy transactions still return the output as a String inside the Binder reply.
        private const val LEGACY_REPLY_MAX_CHARS = 384 * 1024
        private val shellRunner = androidShellProcessRunner()
    }

    init {
        DebugLogger.d(TAG, "ShellService 实例被创建")
    }

    override fun destroy() {
        DebugLogger.d(TAG, "收到 destroy 请求")
        virtualDisplays.values.forEach {
            try { it.release() } catch (e: Exception) {}
        }
        virtualDisplays.clear()
        serviceScope.cancel() // 销毁时取消所有协程
        System.exit(0)
    }

    override fun exec(command: String?): String {
        return execForLegacyReply(command).output
    }

    override fun execWithResult(command: String?): Bundle {
        val result = execForLegacyReply(command)
        return Bundle().apply {
            putString(RESULT_OUTPUT, result.output)
            putInt(RESULT_EXIT_CODE, result.exitCode)
            putBoolean(RESULT_SUCCESS, result.success)
        }
    }

    override fun execWithLargeResult(command: String?): ShizukuShellResult =
        ShizukuShellResult(execWithStructuredResult(command))

    private fun execForLegacyReply(command: String?): ShellManager.ShellCommandResult {
        val result = execWithStructuredResult(command)
        if (result.output.length <= LEGACY_REPLY_MAX_CHARS) return result
        return result.copy(
            output = "Error: Shell output exceeded the legacy Binder reply limit",
            success = false
        )
    }

    private fun execWithStructuredResult(command: String?): ShellManager.ShellCommandResult {
        DebugLogger.d(TAG, "收到命令执行请求: $command")

        if (command.isNullOrBlank()) {
            DebugLogger.w(TAG, "命令为空")
            return ShellManager.ShellCommandResult(
                output = "Error: Empty command",
                exitCode = -1,
                success = false
            )
        }

        return try {
            DebugLogger.d(TAG, "开始执行命令: $command")

            val result = shellRunner.run(start = {
                ProcessBuilder(supervisedShellCommand("sh", "-c", command)).start()
            })
            DebugLogger.d(TAG, "命令执行完成: exitCode=${result.exitCode}, stdout长度=${result.stdout.length}, stderr长度=${result.stderr.length}")
            result.asShizukuResult()
        } catch (e: SecurityException) {
            val errorMsg = "Permission denied: ${e.message}"
            DebugLogger.e(TAG, errorMsg, e)
            ShellManager.ShellCommandResult(
                output = errorMsg,
                exitCode = -1,
                success = false
            )
        } catch (e: Exception) {
            val errorMsg = "Exception: ${e.message}"
            DebugLogger.e(TAG, errorMsg, e)
            ShellManager.ShellCommandResult(
                output = errorMsg,
                exitCode = -1,
                success = false
            )
        }
    }

    override fun exit() {
        DebugLogger.d(TAG, "收到退出请求")
        serviceScope.cancel() // 退出时取消所有协程
        try {
            // 给一点时间让响应返回
            Thread.sleep(100)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        System.exit(0)
    }

    /**
     * 启动守护任务
     */
    override fun startWatcher(packageName: String?, serviceName: String?) {
        if (packageName.isNullOrBlank() || serviceName.isNullOrBlank()) {
            DebugLogger.w(TAG, "Watcher 启动失败：包名或服务名为空。")
            return
        }
        // 先停止旧的守护任务，确保只有一个在运行
        stopWatcher()
        DebugLogger.i(TAG, "启动服务守护任务: $packageName/$serviceName")
        watcherJob = serviceScope.launch {
            while (isActive) {
                try {
                    // 每 5 分钟检查并尝试启动一次服务
                    delay(5 * 60 * 1000)
                    val command = "am start-service -n $packageName/$serviceName"
                    DebugLogger.d(TAG, "[Watcher] 执行保活命令: $command")
                    // 直接执行启动命令，如果服务已在运行，此命令无害
                    exec(command)
                } catch (e: CancellationException) {
                    DebugLogger.d(TAG, "[Watcher] 守护任务被正常取消。")
                    break
                } catch (e: Exception) {
                    DebugLogger.e(TAG, "[Watcher] 守护任务执行时发生异常。", e)
                    // 发生异常后，等待一段时间再重试
                    delay(60 * 1000)
                }
            }
        }
    }

    /**
     * 停止守护任务
     */
    override fun stopWatcher() {
        if (watcherJob?.isActive == true) {
            DebugLogger.i(TAG, "正在停止服务守护任务...")
            watcherJob?.cancel()
        }
        watcherJob = null
    }

    /**
     * 创建虚拟屏幕
     * 调整 Flags 以解决后台应用跳回主屏的问题。
     */
    override fun createVirtualDisplay(surface: Surface?, width: Int, height: Int, dpi: Int): Int {
        if (surface == null) {
            DebugLogger.e(TAG, "创建虚拟屏幕失败: Surface 为空")
            return -1
        }

        return try {
            val displayContext = createShellDisplayContext()
            val displayManager = displayContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

            // Flag 组合优化：
            // VIRTUAL_DISPLAY_FLAG_PUBLIC (1): 允许其他应用显示。
            // VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL (64): 屏幕销毁时，关闭上面的应用（防止跳回主屏）。
            // VIRTUAL_DISPLAY_FLAG_TRUSTED (1024): 标记为受信任屏幕，允许处理触摸和窗口焦点（防止应用因环境检测跳回主屏）。

            // 注意：FLAG_TRUSTED (1024) 是隐藏 API，但在 Shell 权限下传值通常有效。
            // 如果 1024 导致崩溃（极少见），可以尝试只用 1 | 64。
            val flags = 1 or 64 or 1024

            val virtualDisplay = displayManager.createVirtualDisplay(
                "vFlow-Headless",
                width,
                height,
                dpi,
                surface,
                flags
            )

            if (virtualDisplay != null) {
                val displayId = virtualDisplay.display.displayId
                virtualDisplays[displayId] = virtualDisplay
                DebugLogger.i(TAG, "已创建虚拟屏幕 ID: $displayId (Flags: $flags)")
                displayId
            } else {
                DebugLogger.e(TAG, "虚拟屏幕创建返回 null")
                -1
            }
        } catch (e: Exception) {
            DebugLogger.e(TAG, "创建虚拟屏幕异常", e)
            -1
        }
    }

    private fun createShellDisplayContext(): Context {
        val base = try {
            context.createPackageContext(SHELL_PACKAGE_NAME, Context.CONTEXT_IGNORE_SECURITY)
        } catch (e: Exception) {
            DebugLogger.w(TAG, "创建 shell package context 失败，回退到包装 app context: ${e.message}")
            context
        }
        return ShellDisplayContext(base)
    }

    private class ShellDisplayContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName(): String = SHELL_PACKAGE_NAME

        override fun getOpPackageName(): String = SHELL_PACKAGE_NAME

        @TargetApi(Build.VERSION_CODES.S)
        override fun getAttributionSource(): AttributionSource {
            return AttributionSource.Builder(Process.SHELL_UID)
                .setPackageName(SHELL_PACKAGE_NAME)
                .build()
        }

        @SuppressLint("SoonBlockedPrivateApi")
        override fun getSystemService(name: String): Any? {
            val service = super.getSystemService(name) ?: return null
            if (name == DISPLAY_SERVICE) {
                try {
                    val field = service.javaClass.getDeclaredField("mContext")
                    field.isAccessible = true
                    field.set(service, this)
                } catch (e: ReflectiveOperationException) {
                    DebugLogger.w(TAG, "替换 DisplayManager context 失败，继续使用 shell wrapper: ${e.message}")
                }
            }
            return service
        }
    }

    override fun destroyVirtualDisplay(displayId: Int) {
        val display = virtualDisplays.remove(displayId)
        if (display != null) {
            try {
                display.release()
                DebugLogger.i(TAG, "已销毁虚拟屏幕 ID: $displayId")
            } catch (e: Exception) {
                DebugLogger.e(TAG, "销毁虚拟屏幕异常", e)
            }
        }
    }

    override fun asBinder(): IBinder {
        DebugLogger.d(TAG, "asBinder() 被调用")
        return super.asBinder()
    }
}
