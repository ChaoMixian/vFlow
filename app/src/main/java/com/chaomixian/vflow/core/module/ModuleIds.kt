package com.chaomixian.vflow.core.module

object ModuleIds {
    const val CREATE_VARIABLE = "vflow.variable.create"
    const val VOICE_TRIGGER = "vflow.trigger.voice_template"
}

/**
 * 返回输入列表中重复出现的 ID，保持首次重复出现的顺序。
 */
internal fun duplicateIds(ids: List<String>): List<String> {
    val seen = mutableSetOf<String>()
    val duplicates = linkedSetOf<String>()
    for (id in ids) {
        if (!seen.add(id)) {
            duplicates.add(id)
        }
    }
    return duplicates.toList()
}
