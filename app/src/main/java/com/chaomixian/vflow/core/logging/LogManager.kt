// 文件: main/java/com/chaomixian/vflow/core/logging/LogManager.kt
package com.chaomixian.vflow.core.logging

import android.content.Context
import android.os.Parcelable
import com.chaomixian.vflow.core.utils.StorageManager
import com.chaomixian.vflow.ui.main.MainActivity
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.parcelize.Parcelize
import androidx.core.content.edit
import java.io.File
import java.io.RandomAccessFile

// 定义日志条目的数据结构
@Parcelize
data class LogEntry(
    val workflowId: String,
    val workflowName: String,
    val timestamp: Long,
    val status: LogStatus,
    val message: String? = null,
    // 遗留字段：旧版本将完整详细日志整串存在这里，会把 SharedPreferences 撑到数十 MB 并在
    // 全量 Gson 序列化时 OOM。新数据只写 logFile 指向的磁盘文件，此字段仅为读取旧数据保留。
    val detailedLog: String? = null,
    val messageKey: LogMessageKey? = null,
    val messageArgs: List<String> = emptyList(),
    val logFile: String? = null
) : Parcelable {
    fun resolveMessage(context: Context): String? {
        return LogMessageFormatter.resolve(this) { resId, formatArgs ->
            if (formatArgs.isEmpty()) {
                context.getString(resId)
            } else {
                context.getString(resId, *formatArgs)
            }
        }
    }
}

// 定义日志状态的枚举
enum class LogStatus {
    SUCCESS,
    CANCELLED,
    FAILURE
}

enum class LogMessageKey {
    EXECUTION_COMPLETED,
    EXECUTION_CANCELLED,
    EXECUTION_FAILED_AT_STEP,
    TRIGGER_SKIPPED_MISSING_PERMISSIONS,
    REENTRY_BLOCKED_NEW_EXECUTION,
    REENTRY_STOPPED_RUNNING_EXECUTION
}

/**
 * 日志管理器，负责持久化存储和检索工作流执行日志。
 * 同时作为全局 ApplicationContext 的持有者供模块使用。
 *
 * 详细日志（detailedLog）以独立文件形式存放于外部或应用内部的日志目录，
 * 由 WorkflowExecutor 在执行期间流式写入；SharedPreferences 中只保存
 * 文件引用等轻量元数据，确保任何内存分配都与日志总量无关。
 */
object LogManager {
    private const val PREFS_NAME = MainActivity.LOG_PREFS_NAME
    private const val LOGS_KEY = "execution_logs"
    private const val MAX_LOGS = 50 // 最多保存50条日志
    // 查看详情时从文件尾部最多读取的字节数，防止超大日志一次性载入内存
    private const val MAX_READ_TAIL_BYTES = 256 * 1024

    // 公开 applicationContext 供其他模块（如动态权限检查）使用
    lateinit var applicationContext: Context
        private set

    private val gson = Gson()

    fun initialize(appContext: Context) {
        applicationContext = appContext
        migrateLegacyDetailedLogs()
    }

    /**
     * 添加一条新的日志记录。
     */
    @Synchronized
    fun addLog(entry: LogEntry) {
        val logs = getLogs().toMutableList()
        logs.add(0, entry) // 添加到列表顶部
        // 保持列表大小不超过 MAX_LOGS，被裁剪条目的日志文件一并删除
        if (logs.size > MAX_LOGS) {
            logs.subList(MAX_LOGS, logs.size).forEach(::deleteLogFile)
            logs.subList(MAX_LOGS, logs.size).clear()
        }
        saveLogs(logs)
    }

    /**
     * 获取最近的日志记录。
     * @param limit 要获取的日志数量。
     * @return 日志条目列表。
     */
    @Synchronized
    fun getRecentLogs(limit: Int): List<LogEntry> {
        return getLogs().take(limit)
    }

    @Synchronized
    fun getAllLogs(): List<LogEntry> {
        return getLogs()
    }

    @Synchronized
    fun deleteLog(entry: LogEntry) {
        val logs = getLogs().toMutableList()
        if (logs.remove(entry)) {
            deleteLogFile(entry)
            saveLogs(logs)
        }
    }

    @Synchronized
    fun clearLogs() {
        getLogs().forEach(::deleteLogFile)
        saveLogs(emptyList())
    }

    /**
     * 为一次执行生成新的日志文件名。
     */
    fun newLogFileName(workflowId: String, timestamp: Long): String =
        "${ExecutionLogFiles.LOG_FILE_PREFIX}${Integer.toUnsignedString(workflowId.hashCode())}_$timestamp.log"

    internal fun executionLogFiles(context: Context): ExecutionLogFiles =
        ExecutionLogFiles(StorageManager.logsDir) { context.filesDir?.let { File(it, "logs") } }

    /**
     * 读取一条日志的详细内容（按需从文件尾部加载，内存占用有上界）。
     * 无文件或内容为空时返回 null。
     */
    fun getDetailedLog(entry: LogEntry): String? {
        return readLogTail(entry.logFile).takeIf { it.isNotEmpty() }
            ?: entry.detailedLog?.takeLast(MAX_READ_TAIL_BYTES)?.takeIf { it.isNotEmpty() }
    }

    /**
     * 读取执行日志文件的尾部内容；文件引用为空或文件缺失时返回空串。
     */
    fun readLogTail(reference: String?): String {
        if (reference == null) return ""
        return try {
            val file = executionLogFiles(applicationContext).resolve(reference) ?: return ""
            readTail(file)
        } catch (e: Exception) {
            ""
        }
    }

    private fun readTail(file: File): String {
        if (file.length() <= MAX_READ_TAIL_BYTES) return file.readText()
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(file.length() - MAX_READ_TAIL_BYTES)
            val bytes = ByteArray(MAX_READ_TAIL_BYTES)
            raf.readFully(bytes)
            return "……（内容过长，仅显示末尾部分）\n" + String(bytes, Charsets.UTF_8)
        }
    }

    private fun deleteLogFile(entry: LogEntry) {
        val reference = entry.logFile ?: return
        runCatching { executionLogFiles(applicationContext).resolve(reference)?.delete() }
    }

    /**
     * 旧版本的详细日志整串内嵌在 SharedPreferences 中，首次初始化时导出为独立文件，
     * 避免遗留的大字符串继续参与每次的全量序列化。
     */
    private fun migrateLegacyDetailedLogs() {
        runCatching {
            val logs = getLogs()
            if (logs.none { !it.detailedLog.isNullOrEmpty() }) return
            val migrated = logs.map { entry ->
                val detail = entry.detailedLog
                if (detail.isNullOrEmpty()) {
                    entry
                } else {
                    val name = newLogFileName(entry.workflowId, entry.timestamp)
                    val log = executionLogFiles(applicationContext).open(name) ?: return@map entry
                    val saved = log.writer.use { writer ->
                        writer.print(detail)
                        !writer.checkError()
                    }
                    if (saved) entry.copy(detailedLog = null, logFile = log.reference) else entry
                }
            }
            saveLogs(migrated)
        }
    }

    private fun saveLogs(logs: List<LogEntry>) {
        val json = gson.toJson(logs)
        applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putString(LOGS_KEY, json)
            }
    }

    private fun getLogs(): List<LogEntry> {
        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val json = prefs.getString(LOGS_KEY, null)
        return if (json != null) {
            val type = object : TypeToken<List<LogEntry>>() {}.type
            try {
                // Gson 可能反序列化出字段为 null 的脏数据，这里统一过滤掉。
                val logs: List<LogEntry?>? = gson.fromJson(json, type)
                logs?.mapNotNull(::sanitizeLogEntry) ?: emptyList()
            } catch (e: Exception) {
                // 如果解析失败，返回空列表以避免崩溃
                emptyList()
            }
        } else {
            emptyList()
        }
    }

    private fun sanitizeLogEntry(entry: LogEntry?): LogEntry? {
        if (entry == null) return null
        return runCatching {
            LogEntry(
                workflowId = entry.workflowId,
                workflowName = entry.workflowName,
                timestamp = entry.timestamp,
                status = entry.status,
                message = entry.message,
                detailedLog = entry.detailedLog,
                messageKey = entry.messageKey,
                messageArgs = entry.messageArgs,
                logFile = entry.logFile
            )
        }.getOrNull()
    }
}
