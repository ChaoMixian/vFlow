package com.chaomixian.vflow.core.workflow

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.chaomixian.vflow.core.workflow.model.Workflow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class WorkflowImportCommitTest {
    private val existingWorkflows = """[{"id":"x","name":"Existing","modifiedAt":123}]"""
    private val existingFolders = """[{"id":"unrelated","name":"Parent"}]"""
    private val preferences = mutableMapOf("workflow_list" to existingWorkflows, "folder_list" to existingFolders)
    private val writes = mutableListOf<String>()
    private val context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = testPreferences()
    }
    private val workflows = WorkflowManager(context)
    private val folders = FolderManager(context)
    private val parsed = WorkflowJsonImportParser().parse(
        """{
            "folders":[{"id":"parent","name":"Parent"},{"id":"child","name":"Child","parentId":"parent"}],
            "workflows":[{"id":"new","name":"New","folderId":"parent"},{"id":"x","name":"Imported","folderId":"child"}]
        }""".trimIndent()
    )

    @Test
    fun `cancellation while deciding a conflict leaves both stores untouched`() = runBlocking {
        val job = launch {
            val plan = resolve {
                assertTrue(writes.isEmpty())
                cancel()
                ImportConflictDecision(ImportConflictChoice.REPLACE)
            }
            commit(plan)
        }
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(mapOf("workflow_list" to existingWorkflows, "folder_list" to existingFolders), preferences)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `cancellation at the commit boundary publishes neither snapshot`() = runBlocking {
        val plan = resolve { ImportConflictDecision(ImportConflictChoice.REPLACE) }

        assertThrows(CancellationException::class.java) {
            commit(plan) {
                if (checkingBeforePublication()) throw CancellationException()
            }
        }
        assertEquals(mapOf("workflow_list" to existingWorkflows, "folder_list" to existingFolders), preferences)
        assertTrue(writes.isEmpty())
    }

    private var checks = 0

    private fun checkingBeforePublication(): Boolean = ++checks == parsed.workflows.size + 2

    @Test
    fun `rejects stale Replace decision before writing either store`() = runBlocking {
        val plan = resolve { ImportConflictDecision(ImportConflictChoice.REPLACE) }
        preferences["workflow_list"] = existingWorkflows.replace("Existing", "Edited during conflict")

        assertFalse(commit(plan))
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `validates and replaces a legacy record while remapping nested folders`() = runBlocking {
        val plan = resolve { ImportConflictDecision(ImportConflictChoice.REPLACE) }

        assertTrue(commit(plan))

        assertEquals(listOf("folder_list", "workflow_list"), writes)
        val parent = folders.getAllFolders().single { it.name == "Parent (imported 1)" }
        val child = folders.getAllFolders().single { it.name == "Child" }
        assertNotEquals("parent", parent.id)
        assertNotEquals("child", child.id)
        assertEquals(parent.id, child.parentId)
        assertEquals(parent.id, workflows.getWorkflow("new")?.folderId)
        assertEquals(child.id, workflows.getWorkflow("x")?.folderId)
        assertEquals("Imported", workflows.getWorkflow("x")?.name)
    }

    @Test
    fun `Keep Both with remember applies to later conflicts including duplicate input IDs`() = runBlocking {
        val snapshot = workflows.readImportSnapshot()
        val incoming = parsed.workflows.last()
        var prompts = 0
        val plan = WorkflowImportPlan.resolve(listOf(incoming, incoming), snapshot, { "$it (copy)" }) { _, _ ->
            prompts++
            ImportConflictDecision(ImportConflictChoice.KEEP_BOTH, remember = true)
        }

        assertTrue(commit(plan))

        assertEquals(1, prompts)
        assertEquals("Existing", workflows.getWorkflow("x")?.name)
        val copies = workflows.getAllWorkflows().filter { it.name == "Imported (copy)" }
        assertEquals(2, copies.map(Workflow::id).distinct().size)
    }

    @Test
    fun `Skip preserves existing workflow and still imports the rest of the backup`() = runBlocking {
        val plan = resolve { ImportConflictDecision(ImportConflictChoice.SKIP) }

        assertTrue(commit(plan))

        assertEquals("Existing", workflows.getWorkflow("x")?.name)
        assertEquals("New", workflows.getWorkflow("new")?.name)
        assertEquals(3, folders.getAllFolders().size)
    }

    private suspend fun resolve(choose: suspend () -> ImportConflictDecision): WorkflowImportPlan =
        WorkflowImportPlan.resolve(parsed.workflows, workflows.readImportSnapshot(), { "$it (copy)" }) { _, _ -> choose() }

    private fun commit(plan: WorkflowImportPlan, checkActive: () -> Unit = {}): Boolean =
        workflows.saveImport(
            plan, parsed.folders, folders, { name, index -> "$name (imported $index)" }, checkActive,
            notifyChanged = { _, _ -> }
        )

    private fun testPreferences(): SharedPreferences {
        val editor = proxy(SharedPreferences.Editor::class.java) { receiver, method, args ->
            when (method) {
                "putString" -> {
                    val key = args[0] as String
                    preferences[key] = args[1] as String
                    writes += key
                    receiver
                }
                "apply" -> null
                else -> error("Unexpected method $method")
            }
        }
        return proxy(SharedPreferences::class.java) { _, method, args ->
            when (method) {
                "getString" -> preferences[args[0]] ?: args[1]
                "edit" -> editor
                else -> error("Unexpected method $method")
            }
        }
    }

    private fun <T> proxy(type: Class<T>, call: (Any, String, Array<out Any?>) -> Any?): T =
        type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { receiver, method, args ->
            call(receiver, method.name, args.orEmpty())
        })!!
}
