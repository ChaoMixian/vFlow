package com.chaomixian.vflow.data.storage

import android.content.SharedPreferences
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.lang.reflect.Type
import java.util.concurrent.ConcurrentHashMap

class JsonPrefsListStore<T> @PublishedApi internal constructor(
    private val prefs: SharedPreferences,
    private val key: String,
    private val type: Type,
    private val logTag: String
) {
    private val gson = Gson()
    private val lock = lockFor(prefs, key)
    private var writeGeneration = 0L

    fun read(): List<T> = synchronized(lock) {
        readLocked()
    }

    fun update(transform: (MutableList<T>) -> Unit) {
        synchronized(lock) {
            val items = readLocked().toMutableList()
            val generation = writeGeneration
            transform(items)
            if (writeGeneration == generation) {
                writeLocked(items)
            }
        }
    }

    fun write(items: List<T>) {
        synchronized(lock) {
            writeLocked(items)
        }
    }

    private fun readLocked(): List<T> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return try {
            gson.fromJson<List<T>>(raw, type) ?: emptyList()
        } catch (e: Exception) {
            backupCorruptValueLocked(raw, e)
            emptyList()
        }
    }

    private fun writeLocked(items: List<T>) {
        val json = gson.toJson(items, type)
        prefs.edit().putString(key, json).apply()
        writeGeneration++
    }

    private fun backupCorruptValueLocked(raw: String, error: Exception) {
        val rawBytes = raw.toByteArray(Charsets.UTF_8).size
        val backups = corruptBackupKeys()
        val alreadyBackedUp = backups.any { prefs.getString(it, null) == raw }
        if (!alreadyBackedUp) {
            removeOldBackupsLocked(backups)
            val backupKey = nextBackupKeyLocked()
            prefs.edit().putString(backupKey, raw).apply()
        }
        Log.w(
            logTag,
            "无法解析 $key（${rawBytes} 字节，${error.javaClass.simpleName}）" +
                if (alreadyBackedUp) "；相同损坏数据已有备份" else "；已保留损坏数据备份",
            error
        )
    }

    private fun corruptBackupKeys(): List<String> {
        val prefix = "${key}_corrupt_"
        return prefs.all.keys.filter { it.startsWith(prefix) }
    }

    private fun removeOldBackupsLocked(backups: List<String>) {
        val excess = backups.size - (MAX_CORRUPT_BACKUPS - 1)
        if (excess <= 0) return

        val prefix = "${key}_corrupt_"
        val editor = prefs.edit()
        backups
            .sortedBy { it.removePrefix(prefix).toLongOrNull() ?: Long.MIN_VALUE }
            .take(excess)
            .forEach { editor.remove(it) }
        editor.apply()
    }

    private fun nextBackupKeyLocked(): String {
        val prefix = "${key}_corrupt_"
        var timestamp = System.currentTimeMillis()
        while (prefs.contains(prefix + timestamp)) {
            timestamp++
        }
        return prefix + timestamp
    }

    companion object {
        private const val MAX_CORRUPT_BACKUPS = 3
        private val locks = ConcurrentHashMap<String, Any>()

        private fun lockFor(prefs: SharedPreferences, key: String): Any {
            val preferencesId = System.identityHashCode(prefs)
            return locks.getOrPut("$preferencesId:$key") { Any() }
        }
    }
}

inline fun <reified T> jsonPrefsListStore(
    prefs: SharedPreferences,
    key: String,
    logTag: String
): JsonPrefsListStore<T> = JsonPrefsListStore(
    prefs = prefs,
    key = key,
    type = object : TypeToken<List<T>>() {}.type,
    logTag = logTag
)
