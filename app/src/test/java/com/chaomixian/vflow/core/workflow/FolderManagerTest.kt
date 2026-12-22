package com.chaomixian.vflow.core.workflow

import android.content.Context
import com.chaomixian.vflow.core.workflow.model.WorkflowFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FolderManagerTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private val prefs
        get() = context.getSharedPreferences("vflow_folders", Context.MODE_PRIVATE)

    @Before
    fun clearPreferences() {
        prefs.edit().clear().commit()
    }

    @Test
    fun `saveFolder adds and updates by id`() {
        val manager = FolderManager(context)

        manager.saveFolder(WorkflowFolder(id = "folder", name = "First"))
        manager.saveFolder(WorkflowFolder(id = "folder", name = "Updated"))

        assertEquals(listOf("Updated"), manager.getAllFolders().map(WorkflowFolder::name))
    }

    @Test
    fun `deleteFolder removes only the matching folder`() {
        val manager = FolderManager(context)
        manager.saveFolder(WorkflowFolder(id = "keep", name = "Keep"))
        manager.saveFolder(WorkflowFolder(id = "remove", name = "Remove"))

        manager.deleteFolder("remove")

        assertEquals(listOf("keep"), manager.getAllFolders().map(WorkflowFolder::id))
    }

    @Test
    fun `corrupt storage is backed up and still accepts a new folder`() {
        val raw = "{broken"
        prefs.edit().putString("folder_list", raw).commit()
        val manager = FolderManager(context)

        assertTrue(manager.getAllFolders().isEmpty())
        val backups = prefs.all.keys.filter { it.startsWith("folder_list_corrupt_") }
        assertEquals(1, backups.size)
        assertEquals(raw, prefs.getString(backups.single(), null))

        manager.saveFolder(WorkflowFolder(id = "new", name = "New"))

        assertEquals(listOf("New"), manager.getAllFolders().map(WorkflowFolder::name))
    }

    @Test
    fun `empty import still calls save and leaves folders unchanged`() {
        val manager = FolderManager(context)
        manager.saveFolder(WorkflowFolder(id = "existing", name = "Existing"))
        val before = prefs.getString("folder_list", null)
        var saveCalled = false

        manager.withImportedFolders(
            imported = emptyList(),
            nameWithSuffix = { name, index -> "$name ($index)" }
        ) { folderIds, publishFolders ->
            saveCalled = true
            assertTrue(folderIds.isEmpty())
            publishFolders()
        }

        assertTrue(saveCalled)
        assertEquals(before, prefs.getString("folder_list", null))
        assertEquals(listOf("Existing"), manager.getAllFolders().map(WorkflowFolder::name))
    }

    @Test
    fun `named import remaps ids and parent ids with collision suffixes`() {
        val manager = FolderManager(context)
        manager.saveFolder(WorkflowFolder(id = "existing", name = "Parent"))
        val importedParent = WorkflowFolder(id = "import-parent", name = "Parent")
        val importedChild = WorkflowFolder(
            id = "import-child",
            name = "Child",
            parentId = importedParent.id
        )
        var folderIds: Map<String, String> = emptyMap()

        manager.withImportedFolders(
            imported = listOf(importedParent, importedChild),
            nameWithSuffix = { name, index -> "$name ($index)" }
        ) { ids, publishFolders ->
            folderIds = ids
            publishFolders()
        }

        val folders = manager.getAllFolders()
        assertEquals(3, folders.size)
        val parent = folders.single { it.id == folderIds.getValue(importedParent.id) }
        val child = folders.single { it.id == folderIds.getValue(importedChild.id) }
        assertEquals("Parent (1)", parent.name)
        assertEquals("Child", child.name)
        assertNotEquals(importedParent.id, parent.id)
        assertNotEquals(importedChild.id, child.id)
        assertEquals(parent.id, child.parentId)
        assertEquals("existing", folders.single { it.name == "Parent" }.id)
    }
}
