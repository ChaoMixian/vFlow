// 文件: main/java/com/chaomixian/vflow/services/CoreLauncher.kt
package com.chaomixian.vflow.services

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.chaomixian.vflow.core.logging.DebugLogger
import com.chaomixian.vflow.core.utils.StorageManager
import com.chaomixian.vflow.data.settings.AppSettings
import com.chaomixian.vflow.data.settings.CoreLaunchMode
import com.chaomixian.vflow.data.settings.CoreLaunchPolicy
import com.chaomixian.vflow.permissions.PermissionManager
import com.chaomixian.vflow.services.core.CoreTransportSelector
import kotlinx.coroutines.delay
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * vFlow Core 启动器。
 *
 * 职责：
 * - 仅负责启动 vFlowCore 进程
 * - 不负责生命周期管理（由 CoreManager 负责）
 * - 不负责健康检查（由 CoreManager 负责）
 */
object CoreLauncher {
    private const val TAG = "CoreLauncher"
    private const val CORE_CLASS = "com.chaomixian.vflow.server.VFlowCore"
    private const val NOTICE_INTERVAL_MS = 30_000L
    private val lastFailureNoticeAt = AtomicLong(0L)
    private val lastLogFallbackNoticeAt = AtomicLong(0L)
    private val mainUiDispatcher by lazy {
        MainThreadUiDispatcher(
            post = { action -> Handler(Looper.getMainLooper()).post(action) },
            onError = { DebugLogger.w(TAG, "显示 Core 状态提示失败", it) }
        )
    }

    data class ForceStopResult(
        val success: Boolean,
        val killedPids: List<Int> = emptyList(),
        val error: String? = null
    )

    /**
     * 启动模式
     */
    enum class LaunchMode {
        AUTO,    // 自动根据偏好选择
        SHIZUKU, // 强制使用 Shizuku
        ROOT     // 强制使用 Root
    }

    /**
     * 启动结果
     */
    data class LaunchResult(
        val success: Boolean,
        val mode: LaunchMode,
        val privilegeMode: VFlowCoreBridge.PrivilegeMode = VFlowCoreBridge.PrivilegeMode.NONE,
        val error: String? = null,
        val failure: CoreLaunchFailure? = null,
        val logFallback: Boolean = false
    )

    private data class DexDeployResult(
        val file: File? = null,
        val failure: CoreLaunchFailure? = null,
        val detail: String? = null
    )

    /**
     * 启动 vFlowCore 进程。
     *
     * @param context 上下文
     * @param mode 启动模式
     * @param forceRestart 是否强制重启（如果已运行）
     * @return 启动结果
     */
    suspend fun launch(
        context: Context,
        mode: LaunchMode = LaunchMode.AUTO,
        forceRestart: Boolean = false
    ): LaunchResult {
        val result = launchInternal(context, mode, forceRestart)
        if (!result.success) {
            notifyFailure(context, result)
        }
        if (result.logFallback) {
            notifyLogFallback(context)
        }
        return result
    }

    private suspend fun launchInternal(
        context: Context,
        mode: LaunchMode,
        forceRestart: Boolean
    ): LaunchResult {
        DebugLogger.i(TAG, "准备启动 vFlowCore (模式: $mode, 强制重启: $forceRestart)...")
        val finalMode = resolveLaunchMode(context, mode)

        // 如果 Core 已经在运行且不是强制重启模式，直接返回
        if (!forceRestart && VFlowCoreBridge.ping()) {
            DebugLogger.d(TAG, "vFlowCore 已在运行，无需启动")
            return LaunchResult(
                success = true,
                mode = finalMode,
                privilegeMode = VFlowCoreBridge.privilegeMode
            )
        }

        if (forceRestart) {
            if (VFlowCoreBridge.ping()) {
                DebugLogger.d(TAG, "强制重启模式：检测到旧的 vFlowCore 正在运行，先停止...")
                stop(context)
                delay(1500)

                if (VFlowCoreBridge.ping()) {
                    DebugLogger.w(TAG, "进程仍未退出，强制等待...")
                    delay(1000)
                }
            }
        }

        return try {
            // 1. 部署 Dex 到公共目录
            val deployResult = deployDex(context)
            val dexFile = deployResult.file
            if (dexFile == null) {
                val detail = deployResult.detail ?: "部署 vFlowCore.dex 失败"
                DebugLogger.e(TAG, detail)
                return LaunchResult(
                    success = false,
                    mode = finalMode,
                    error = detail,
                    failure = deployResult.failure ?: CoreLaunchFailure.DEX_DEPLOY_FAILED
                )
            }

            // 2. 准备日志文件
            val logLocation = CoreLogFiles.resolveLocation(context) ?: return LaunchResult(
                success = false,
                mode = finalMode,
                error = "无法创建 vFlowCore 日志目录",
                failure = CoreLaunchFailure.LOG_DIRECTORY_UNAVAILABLE
            )
            val logFile = File(logLocation.directory, CoreLogFiles.SERVER_LOG_FILE_NAME)
            val logFallback = logLocation.isFallback
            if (logFallback) {
                DebugLogger.w(TAG, "公共日志目录不可写，Core 日志已改存到应用专属目录: ${logFile.absolutePath}")
            }

            // 3. 构建启动命令
            val command = buildLaunchCommand(dexFile, logFile, finalMode, context)

            // 4. 执行启动命令
            DebugLogger.d(TAG, "执行启动命令: $command (ShellMode: $finalMode)")
            val shellMode = finalMode.toShellMode()

            val result = ShellManager.execShellCommand(context, command, shellMode)

            if (result.startsWith("Error")) {
                DebugLogger.e(TAG, "vFlowCore 启动命令执行失败: $result")
                LaunchResult(
                    success = false,
                    mode = finalMode,
                    error = result,
                    failure = CoreLaunchFailure.SHELL_EXECUTION_FAILED,
                    logFallback = logFallback
                )
            } else {
                DebugLogger.i(TAG, "vFlowCore 启动命令已发送，正在等待响应...")
                // 给一点时间让进程启动
                delay(500)

                // 验证启动（带重试机制，最多等待5秒）
                var success = false
                for (i in 1..10) {
                    if (VFlowCoreBridge.ping()) {
                        DebugLogger.i(TAG, "vFlowCore 启动验证成功！(尝试 $i/10) 权限: ${VFlowCoreBridge.privilegeMode}")
                        success = true
                        break
                    }
                    if (i < 10) {
                        DebugLogger.d(TAG, "vFlowCore 未响应，继续等待... ($i/10)")
                        delay(500) // 每次等待500ms，总共最多5秒
                    }
                }

                if (success) {
                    LaunchResult(
                        success = true,
                        mode = finalMode,
                        privilegeMode = VFlowCoreBridge.privilegeMode,
                        logFallback = logFallback
                    )
                } else {
                    DebugLogger.w(TAG, "vFlowCore 启动后未响应 Ping (尝试10次后仍失败)，请检查日志: ${logFile.absolutePath}")
                    LaunchResult(
                        success = false,
                        mode = finalMode,
                        error = "启动后未响应 Ping (等待5秒后超时)",
                        failure = CoreLaunchFailure.CORE_NOT_RESPONDING,
                        logFallback = logFallback
                    )
                }
            }
        } catch (e: Exception) {
            DebugLogger.e(TAG, "启动过程发生异常", e)
            LaunchResult(
                success = false,
                mode = finalMode,
                error = e.message ?: e.javaClass.simpleName,
                failure = CoreLaunchFailure.UNEXPECTED
            )
        }
    }

    /**
     * 停止 vFlowCore 进程。
     * 发送 shutdown 请求让 Core 自己退出，不使用 pkill。
     */
    suspend fun stop(context: Context): Boolean {
        DebugLogger.i(TAG, "正在停止 vFlowCore...")

        // 1. 发送优雅退出请求
        val shutdownSent = VFlowCoreBridge.shutdown()

        if (!shutdownSent) {
            DebugLogger.w(TAG, "发送 shutdown 请求失败，可能 Core 已停止")
        } else {
            DebugLogger.i(TAG, "shutdown 请求已成功发送")
        }

        // 2. 主动断开 Bridge 连接（避免 ping() 重连）
        VFlowCoreBridge.disconnect()

        // 3. 等待 Core 进程退出（不给时间让Core退出，直接返回）
        // Core 进程会在后台自行退出
        DebugLogger.i(TAG, "vFlowCore 停止请求已完成")

        return true
    }

    /**
     * 重启 vFlowCore 进程。
     */
    suspend fun restart(context: Context, mode: LaunchMode = LaunchMode.AUTO): LaunchResult {
        DebugLogger.i(TAG, "正在重启 vFlowCore...")
        stop(context)
        delay(500)
        return launch(context, mode, forceRestart = true)
    }

    /**
     * 强制结束残留的 vFlowCore 进程。
     * 通过 shell 搜索包含 Core 主类名的 app_process 命令行，并执行 kill -9。
     */
    suspend fun forceStop(context: Context, mode: LaunchMode = LaunchMode.AUTO): ForceStopResult {
        val finalMode = resolveLaunchMode(context, mode)
        val shellMode = finalMode.toShellMode()
        val findCommand = buildFindCorePidCommand()

        return try {
            val findResult = ShellManager.execShellCommandWithResult(context, findCommand, shellMode)
            if (!findResult.success) {
                DebugLogger.e(TAG, "搜索 vFlowCore 进程失败: ${findResult.output}")
                return ForceStopResult(success = false, error = findResult.output)
            }

            val pids = findResult.output
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapNotNull { it.toIntOrNull() }
                .distinct()
                .toList()

            if (pids.isEmpty()) {
                VFlowCoreBridge.disconnect()
                DebugLogger.i(TAG, "未找到存活的 vFlowCore 进程")
                return ForceStopResult(success = true)
            }

            val killCommand = "kill -9 ${pids.joinToString(" ")}"
            val killResult = ShellManager.execShellCommandWithResult(context, killCommand, shellMode)
            if (!killResult.success) {
                DebugLogger.e(TAG, "强制结束 vFlowCore 进程失败: ${killResult.output}")
                return ForceStopResult(success = false, killedPids = pids, error = killResult.output)
            }

            VFlowCoreBridge.disconnect()
            DebugLogger.w(TAG, "已强制结束 vFlowCore 进程: ${pids.joinToString(", ")}")
            ForceStopResult(success = true, killedPids = pids)
        } catch (e: Exception) {
            DebugLogger.e(TAG, "强制结束 vFlowCore 进程时发生异常", e)
            ForceStopResult(success = false, error = e.message)
        }
    }

    private fun resolveLaunchMode(context: Context, mode: LaunchMode): LaunchMode {
        if (mode != LaunchMode.AUTO) {
            return mode
        }

        val preference = AppSettings.from(context).coreLaunchModeOrNull()
        val rootAvailable = ShellManager.isRootAvailable()
        val shizukuAvailable = ShellManager.isShizukuActive(context)
        val decision = CoreLaunchPolicy.decide(
            preference = preference,
            rootAvailable = rootAvailable,
            shizukuAvailable = shizukuAvailable
        )

        DebugLogger.i(
            TAG,
            "AUTO 启动模式: preference=${preference?.name ?: "none"}, " +
                "root=$rootAvailable, shizuku=$shizukuAvailable, " +
                "chosen=${decision.mode.name}, reason=${decision.reason}"
        )

        return when (decision.mode) {
            CoreLaunchMode.ROOT -> LaunchMode.ROOT
            CoreLaunchMode.SHIZUKU -> LaunchMode.SHIZUKU
        }
    }

    private fun LaunchMode.toShellMode(): ShellManager.ShellMode {
        return when (this) {
            LaunchMode.ROOT -> ShellManager.ShellMode.ROOT
            LaunchMode.SHIZUKU -> ShellManager.ShellMode.SHIZUKU
            LaunchMode.AUTO -> ShellManager.ShellMode.AUTO
        }
    }

    private fun buildFindCorePidCommand(): String {
        val classPattern = shellQuote(CORE_CLASS)
        return "ps -A -o PID=,ARGS= | grep -F $classPattern | grep app_process | grep -v grep | awk '{print \$1}'"
    }

    /**
     * 部署 vFlowCore.dex 到公共目录。
     */
    private fun deployDex(context: Context): DexDeployResult {
        // 检查存储权限
        val storageGranted = try {
            PermissionManager.isGranted(context, PermissionManager.STORAGE)
        } catch (_: Exception) {
            false
        }
        classifyDexDeployFailure(storageGranted, null, null)?.let { failure ->
            val detail = "存储权限未授予，无法部署 vFlowCore.dex"
            DebugLogger.w(TAG, detail)
            return DexDeployResult(failure = failure, detail = detail)
        }

        val dexFile = File(StorageManager.tempDir, "vFlowCore.dex")

        return try {
            // StorageManager.tempDir 已经会创建目录，不需要额外检查
            context.assets.open("vFlowCore.dex").use { input ->
                dexFile.outputStream().use { output ->
                    val bytesCopied = input.copyTo(output)
                    DebugLogger.d(TAG, "Dex 已部署到公共目录: ${dexFile.absolutePath} ($bytesCopied bytes)")
                }
            }

            // 验证文件大小
            classifyDexDeployFailure(true, null, dexFile.length())?.let { failure ->
                val detail = "部署的文件大小为0"
                DebugLogger.e(TAG, detail)
                return DexDeployResult(failure = failure, detail = detail)
            }

            // 设置文件可读
            dexFile.setReadable(true, false)

            DexDeployResult(file = dexFile)
        } catch (e: Exception) {
            DebugLogger.e(TAG, "部署 vFlowCore.dex 失败", e)
            DexDeployResult(
                failure = classifyDexDeployFailure(true, e, null),
                detail = "部署 vFlowCore.dex 失败: ${e.message ?: e.javaClass.simpleName}"
            )
        }
    }

    private fun notifyFailure(context: Context, result: LaunchResult) {
        val now = System.currentTimeMillis()
        val last = lastFailureNoticeAt.get()
        if (now - last < NOTICE_INTERVAL_MS || !lastFailureNoticeAt.compareAndSet(last, now)) {
            return
        }

        val failure = result.failure ?: CoreLaunchFailure.UNEXPECTED
        mainUiDispatcher.dispatch {
            runCatching {
                val message = CoreLaunchNotifications.failureMessage(context, failure, result.error)
                Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
            }.onFailure {
                DebugLogger.w(TAG, "显示 Core 启动失败 Toast 失败", it)
            }
            CoreLaunchNotifications.showFailure(context, failure, result.error)
        }
    }

    private fun notifyLogFallback(context: Context) {
        val now = System.currentTimeMillis()
        val last = lastLogFallbackNoticeAt.get()
        if (now - last < NOTICE_INTERVAL_MS || !lastLogFallbackNoticeAt.compareAndSet(last, now)) {
            return
        }
        mainUiDispatcher.dispatch {
            CoreLaunchNotifications.showLogFallback(context)
        }
    }

    /**
     * 构建启动命令。
     */
    private fun buildLaunchCommand(
        dexFile: File,
        logFile: File,
        mode: LaunchMode,
        context: Context
    ): String {
        val classpath = dexFile.absolutePath
        val logPath = logFile.absolutePath
        val packageName = context.packageName
        val transportArgs = buildTransportArgs(context)

        return if (mode == LaunchMode.ROOT) {
            // ROOT 模式：需要部署 vflow_shell_exec 来降权启动 shell worker
            val shellLauncher = deployShellLauncher(context)
            if (shellLauncher != null) {
                // 创建临时 shell 脚本来正确处理参数
                val tempScript = File(StorageManager.tempDir, "start_vflowcore_${System.currentTimeMillis()}.sh")
                tempScript.writeText("""
                    #!/system/bin/sh
                    export CLASSPATH="$classpath"
                    exec app_process /system/bin $CORE_CLASS --shell-launcher "${shellLauncher.absolutePath}" --app-package "$packageName" $transportArgs
                """.trimIndent())
                tempScript.setExecutable(true)

                DebugLogger.d(TAG, "ROOT 模式：使用 vflow_shell_exec 降权，path: ${shellLauncher.absolutePath}")
                "sh ${tempScript.absolutePath} > \"$logPath\" 2>&1 & rm -f ${tempScript.absolutePath}"
            } else {
                DebugLogger.w(TAG, "ROOT 模式但 vflow_shell_exec 部署失败，回退到直接启动（可能有权限问题）")
                "sh -c 'export CLASSPATH=\"$classpath\"; exec app_process /system/bin $CORE_CLASS --app-package \"$packageName\" $transportArgs' > \"$logPath\" 2>&1 &"
            }
        } else {
            // Shizuku 或 AUTO 模式：Master 以 shell 权限运行，无需降权，直接启动
            DebugLogger.d(TAG, "Shell 模式：直接启动（无需降权）")
            "sh -c 'export CLASSPATH=\"$classpath\"; exec app_process /system/bin $CORE_CLASS --app-package \"$packageName\" $transportArgs' > \"$logPath\" 2>&1 &"
        }
    }

    private fun buildTransportArgs(context: Context): String {
        return if (CoreTransportSelector.isUnixExplicitlyDisabled(context)) {
            DebugLogger.d(TAG, "UNIX 套接字已被显式禁用，使用 TCP loopback")
            "--ipc-transport tcp"
        } else {
            val socketName = CoreTransportSelector.unixSocketName(context)
            DebugLogger.d(TAG, "使用 UNIX + loopback TCP 双监听: @$socketName")
            "--ipc-transport both --unix-socket-name \"$socketName\""
        }
    }

    /**
     * 部署 vflow_shell_exec 到应用私有目录。
     */
    private fun deployShellLauncher(context: Context): File? {
        val deviceAbi = detectDeviceAbi()
        DebugLogger.d(TAG, "Device ABI: $deviceAbi")

        val execDir = File(context.filesDir, "bin")
        if (!execDir.exists()) {
            execDir.mkdirs()
        }

        val execFile = File(execDir, "vflow_shell_exec")
        val assetPath = "vflow_shell_exec/$deviceAbi/vflow_shell_exec"

        return try {
            context.assets.open(assetPath).use { input ->
                execFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }

            // 设置可执行权限 (755: rwxr-xr-x)
            execFile.setExecutable(true, false)
            execFile.setReadable(true, false)
            execFile.setWritable(true, true) // 仅所有者可写

            DebugLogger.d(TAG, "vflow_shell_exec deployed: ${execFile.absolutePath}")
            execFile
        } catch (e: Exception) {
            DebugLogger.e(TAG, "Failed to deploy vflow_shell_exec", e)
            null
        }
    }

    /**
     * 检测设备架构。
     */
    private fun detectDeviceAbi(): String {
        val primaryAbi = android.os.Build.SUPPORTED_ABIS[0]
        return when {
            primaryAbi.startsWith("arm64") -> "arm64-v8a"
            primaryAbi.startsWith("armeabi-v7a") -> "armeabi-v7a"
            primaryAbi.startsWith("x86_64") -> "x86_64"
            primaryAbi.startsWith("x86") -> "x86"
            else -> "arm64-v8a" // 默认
        }
    }
}
