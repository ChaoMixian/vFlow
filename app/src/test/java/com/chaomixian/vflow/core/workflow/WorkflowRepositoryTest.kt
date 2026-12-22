package com.chaomixian.vflow.core.workflow

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.chaomixian.vflow.core.workflow.model.Workflow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WorkflowRepositoryTest {
    private val workflowPreferences = TestPreferences()
    private val folderPreferences = TestPreferences()
    private val context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            return when (name) {
                "vflow_workflows" -> workflowPreferences.asSharedPreferences()
                "vflow_folders" -> folderPreferences.asSharedPreferences()
                else -> error("Unexpected preferences: $name")
            }
        }
    }

    @Test
    fun `save is immediately visible to facades and fresh repository instances`() {
        val repository = WorkflowRepository(context)

        assertNotNull(repository.saveWorkflow(Workflow(id = "saved", name = "Saved")))

        assertEquals("Saved", repository.getWorkflow("saved")?.name)
        assertEquals("Saved", WorkflowManager(context).getWorkflow("saved")?.name)
        assertEquals("Saved", WorkflowRepository(context).getWorkflow("saved")?.name)
    }

    @Test
    fun `concurrent saves do not lose updates`() {
        val repository = WorkflowRepository(context)
        val workers = 24
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(workers)
        try {
            val futures = (0 until workers).map { index ->
                executor.submit {
                    start.await()
                    assertNotNull(
                        repository.saveWorkflow(
                            Workflow(id = "workflow-$index", name = "Workflow $index")
                        )
                    )
                }
            }
            start.countDown()
            futures.forEach { it.get(20, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }

        val ids = repository.getAllWorkflows().map(Workflow::id).toSet()
        assertEquals((0 until workers).map { "workflow-$it" }.toSet(), ids)
    }

    @Test
    fun `concurrent save delete and import all commit`() {
        val repository = WorkflowRepository(context)
        assertNotNull(repository.saveWorkflow(Workflow(id = "old", name = "Old")))
        val imported = Workflow(id = "imported", name = "Imported")
        val plan = runBlocking {
            WorkflowImportPlan.resolve(
                listOf(imported),
                repository.readImportSnapshot(),
                copyName = { "$it (copy)" }
            ) { _, _ -> error("Unexpected import conflict") }
        }
        val folderManager = FolderManager(context)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(3)
        try {
            val tasks = listOf(
                executor.submit {
                    start.await()
                    assertNotNull(repository.saveWorkflow(Workflow(id = "saved", name = "Saved")))
                },
                executor.submit {
                    start.await()
                    assertNotNull(repository.deleteWorkflow("old"))
                },
                executor.submit {
                    start.await()
                    assertTrue(
                        repository.saveImport(
                            plan,
                            folders = emptyList(),
                            folderManager = folderManager,
                            folderNameWithSuffix = { name, _ -> name },
                            checkActive = {},
                            notifyChanged = { _, _ -> }
                        )
                    )
                }
            )
            start.countDown()
            tasks.forEach { it.get(20, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }

        val workflows = repository.getAllWorkflows()
        assertEquals(setOf("saved", "imported"), workflows.map(Workflow::id).toSet())
    }

    @Test
    fun `corrupt storage is diagnosed and never overwritten`() {
        val corruptJson = """{"not":"an array"}"""
        workflowPreferences.putRaw("workflow_list", corruptJson)
        val repository = WorkflowRepository(context)

        assertTrue(repository.getAllWorkflows().isEmpty())
        val diagnostic = repository.lastDiagnostic()
        assertNotNull(diagnostic)
        assertEquals(corruptJson.toByteArray().size, diagnostic?.rawBytes)

        assertNull(repository.saveWorkflow(Workflow(id = "new", name = "New")))
        assertNull(repository.deleteWorkflow("missing"))
        assertEquals(corruptJson, workflowPreferences.raw("workflow_list"))
    }

    @Test
    fun `corruption after a good load keeps the cached snapshot`() {
        workflowPreferences.putRaw(
            "workflow_list",
            """[{"id":"cached","name":"Cached","modifiedAt":1}]"""
        )
        val repository = WorkflowRepository(context)
        assertEquals("Cached", repository.getAllWorkflows().single().name)

        workflowPreferences.putRaw("workflow_list", "{broken")

        assertEquals("Cached", repository.getAllWorkflows().single().name)
        assertTrue(repository.lastDiagnostic()?.retainedCachedData == true)
        assertNull(repository.saveWorkflow(Workflow(id = "new", name = "New")))
        assertEquals("{broken", workflowPreferences.raw("workflow_list"))
    }

    private class TestPreferences {
        private val guard = Any()
        private val values = ConcurrentHashMap<String, String>()

        fun raw(key: String): String? = synchronized(guard) { values[key] }

        fun putRaw(key: String, value: String) {
            synchronized(guard) { values[key] = value }
        }

        fun asSharedPreferences(): SharedPreferences {
            return Proxy.newProxyInstance(
                SharedPreferences::class.java.classLoader,
                arrayOf(SharedPreferences::class.java)
            ) { _, method, args ->
                when (method.name) {
                    "getString" -> synchronized(guard) {
                        values[args[0] as String] ?: args[1]
                    }
                    "edit" -> newEditor()
                    else -> error("Unexpected SharedPreferences method: ${method.name}")
                }
            } as SharedPreferences
        }

        private fun newEditor(): SharedPreferences.Editor {
            val pending = linkedMapOf<String, String?>()
            return Proxy.newProxyInstance(
                SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java)
            ) { proxy, method, args ->
                when (method.name) {
                    "putString" -> {
                        pending[args[0] as String] = args[1] as String
                        proxy
                    }
                    "remove" -> {
                        pending[args[0] as String] = null
                        proxy
                    }
                    "clear" -> {
                        pending.clear()
                        synchronized(guard) { values.clear() }
                        proxy
                    }
                    "apply" -> {
                        publish(pending)
                        null
                    }
                    "commit" -> {
                        publish(pending)
                        true
                    }
                    else -> error("Unexpected SharedPreferences.Editor method: ${method.name}")
                }
            } as SharedPreferences.Editor
        }

        private fun publish(pending: Map<String, String?>) {
            synchronized(guard) {
                pending.forEach { (key, value) ->
                    if (value == null) {
                        values.remove(key)
                    } else {
                        values[key] = value
                    }
                }
            }
        }
    }
}
