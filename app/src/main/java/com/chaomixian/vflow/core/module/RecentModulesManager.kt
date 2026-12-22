// 文件：RecentModulesManager.kt
// 描述：管理最近使用的模块记录

package com.chaomixian.vflow.core.module

import android.content.Context
import com.chaomixian.vflow.data.storage.JsonPrefsListStore
import com.chaomixian.vflow.data.storage.jsonPrefsListStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 最近使用的模块管理器
 * 负责保存和读取用户最近使用的模块列表
 */
object RecentModulesManager {
    private const val PREFS_NAME = "recent_modules_prefs"
    private const val KEY_RECENT_MODULES = "recent_modules"
    private const val MAX_RECENT_COUNT = 8
    private const val LOG_TAG = "RecentModulesManager"

    /**
     * 最近使用记录的数据结构
     */
    internal data class RecentModuleRecord(
        val moduleId: String,
        val timestamp: Long
    )

    /**
     * 获取最近使用的模块列表（按时间倒序）
     * @param context Android上下文
     * @return 最近使用的模块ID列表，最多返回8个
     */
    suspend fun getRecentModules(context: Context): List<ActionModule> = withContext(Dispatchers.IO) {
        val records = getStore(context).read()
        val allModules = ModuleRegistry.getAllModules()

        // 按记录顺序（时间倒序）获取模块实例
        records.mapNotNull { record ->
            allModules.find { it.id == record.moduleId }
        }
    }

    /**
     * 添加模块到最近使用记录
     * @param context Android上下文
     * @param moduleId 模块ID
     */
    suspend fun addRecentModule(context: Context, moduleId: String) = withContext(Dispatchers.IO) {
        getStore(context).update { records ->
            // 移除该模块的旧记录（如果存在），再置顶
            records.removeAll { it.moduleId == moduleId }
            records.add(0, RecentModuleRecord(moduleId, System.currentTimeMillis()))

            // 限制数量
            while (records.size > MAX_RECENT_COUNT) {
                records.removeAt(records.lastIndex)
            }
        }
    }

    /**
     * 清除所有最近使用记录
     * @param context Android上下文
     */
    suspend fun clearRecentModules(context: Context) = withContext(Dispatchers.IO) {
        getStore(context).write(emptyList())
    }

    private fun getStore(context: Context): JsonPrefsListStore<RecentModuleRecord> {
        return jsonPrefsListStore<RecentModuleRecord>(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            KEY_RECENT_MODULES,
            LOG_TAG
        )
    }
}
