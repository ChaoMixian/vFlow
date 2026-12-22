package com.chaomixian.vflow.core.workflow

import android.content.Context
import com.chaomixian.vflow.data.storage.WorkflowListPrefs
import com.chaomixian.vflow.data.storage.jsonPrefsListStore
import com.chaomixian.vflow.core.workflow.model.WorkflowFolder
import java.util.UUID

class FolderManager(val context: Context) {
    private val store = jsonPrefsListStore<WorkflowFolder>(
        context.getSharedPreferences(WorkflowListPrefs.FOLDERS_PREFERENCES, Context.MODE_PRIVATE),
        WorkflowListPrefs.FOLDER_LIST_KEY,
        "FolderManager"
    )

    /**
     * 保存或更新文件夹
     */
    fun saveFolder(folder: WorkflowFolder) {
        store.update { folders ->
            val index = folders.indexOfFirst { it.id == folder.id }
            if (index != -1) {
                folders[index] = folder
            } else {
                folders.add(folder)
            }
        }
    }

    /**
     * 获取所有文件夹
     */
    fun getAllFolders(): List<WorkflowFolder> = store.read()

    /**
     * 根据 ID 获取文件夹
     */
    fun getFolder(id: String): WorkflowFolder? {
        return getAllFolders().find { it.id == id }
    }

    /**
     * 删除文件夹
     */
    fun deleteFolder(id: String) {
        store.update { folders ->
            folders.removeAll { it.id == id }
        }
    }

    internal fun withImportedFolders(
        imported: List<WorkflowFolder>,
        nameWithSuffix: (String, Int) -> String,
        save: (folderIds: Map<String, String>, publishFolders: () -> Unit) -> Unit
    ) {
        if (imported.isEmpty()) {
            save(emptyMap()) {}
            return
        }
        store.update { folders ->
            val names = folders.mapTo(mutableSetOf()) { it.name }
            val ids = mutableMapOf<String, String>()
            val added = imported.map { folder ->
                var name = folder.name
                var index = 1
                while (!names.add(name)) {
                    name = nameWithSuffix(folder.name, index++)
                }
                val newFolder = folder.copy(id = UUID.randomUUID().toString(), name = name)
                ids[folder.id] = newFolder.id
                newFolder
            }.map { folder -> folder.copy(parentId = folder.parentId?.let(ids::get)) }
            folders.addAll(added)
            save(ids) {
                store.write(folders)
            }
        }
    }

    /**
     * 获取文件夹内的工作流数量
     */
    fun getWorkflowCountInFolder(folderId: String, workflowManager: WorkflowManager): Int {
        return workflowManager.getAllWorkflows().count { it.folderId == folderId }
    }
}
