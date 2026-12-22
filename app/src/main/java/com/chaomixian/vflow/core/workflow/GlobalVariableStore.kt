package com.chaomixian.vflow.core.workflow

import android.content.Context
import com.chaomixian.vflow.data.storage.JsonPrefsListStore
import com.chaomixian.vflow.data.storage.jsonPrefsListStore
import com.chaomixian.vflow.core.types.VObject
import com.chaomixian.vflow.core.types.VObjectFactory
import com.chaomixian.vflow.core.types.basic.VBoolean
import com.chaomixian.vflow.core.types.basic.VNumber
import com.chaomixian.vflow.core.types.basic.VString

object GlobalVariableStore {
    private const val PREFS_NAME = "global_variable_store"
    private const val KEY_VARIABLES_JSON = "variables_json"
    private const val LOG_TAG = "GlobalVariableStore"

    private data class StoredVariable(
        val name: String,
        val type: String,
        val value: Any?
    )

    fun getAll(context: Context): Map<String, VObject> {
        return store(context).read().associate { entry -> entry.name to deserialize(entry) }
    }

    fun get(context: Context, key: String): VObject {
        return getAll(context)[key] ?: VObjectFactory.from(null)
    }

    fun put(context: Context, key: String, value: Any?) {
        val stored = serialize(key, VObjectFactory.from(value))
        store(context).update { items ->
            val index = items.indexOfFirst { it.name == key }
            if (index >= 0) {
                items[index] = stored
            } else {
                items.add(stored)
            }
        }
    }

    fun remove(context: Context, key: String) {
        store(context).update { items ->
            items.removeAll { it.name == key }
        }
    }

    fun replaceAll(context: Context, values: Map<String, VObject>) {
        store(context).write(values.entries.map { (name, value) -> serialize(name, value) })
    }

    private fun serialize(name: String, value: VObject): StoredVariable {
        return when (value) {
            is VString -> StoredVariable(name, "string", value.raw)
            is VNumber -> StoredVariable(name, "number", value.raw.toString())
            is VBoolean -> StoredVariable(name, "boolean", value.raw)
            else -> StoredVariable(name, "string", value.asString())
        }
    }

    private fun deserialize(item: StoredVariable): VObject {
        return when (item.type) {
            "string" -> VString(item.value?.toString() ?: "")
            "number" -> (item.value as? Number)?.let { VNumber(it) }
                ?: item.value?.toString()?.toDoubleOrNull()?.let { VNumber(it) }
                ?: VNumber(0)
            "boolean" -> when (item.value) {
                is Boolean -> VBoolean(item.value)
                else -> VBoolean(item.value?.toString()?.toBoolean() ?: false)
            }
            else -> VString(item.value?.toString() ?: "")
        }
    }

    private fun store(context: Context): JsonPrefsListStore<StoredVariable> {
        return jsonPrefsListStore(
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            KEY_VARIABLES_JSON,
            LOG_TAG
        )
    }
}
