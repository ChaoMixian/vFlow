package com.chaomixian.vflow.ui.workflow_list

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.widget.Toast
import androidx.annotation.MainThread
import androidx.annotation.StringRes
import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.workflow.FolderManager
import com.chaomixian.vflow.core.workflow.MAX_WORKFLOW_IMPORT_BYTES
import com.chaomixian.vflow.core.workflow.WorkflowImportPlan
import com.chaomixian.vflow.core.workflow.WorkflowImportTooLarge
import com.chaomixian.vflow.core.workflow.WorkflowJsonImportParser
import com.chaomixian.vflow.core.workflow.WorkflowManager
import com.chaomixian.vflow.core.workflow.parseImportStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference

class WorkflowImportHelper(
    private val context: Context,
    private val workflowManager: WorkflowManager,
    private val folderManager: FolderManager,
    private val onImportCompleted: () -> Unit
) {
    private val parser = WorkflowJsonImportParser()
    private val importMutex = Mutex()

    @MainThread
    suspend fun importFromUri(uri: Uri, @StringRes cannotReadFile: Int) = importWorkflow {
        withContext(Dispatchers.IO) {
            val importContext = currentCoroutineContext()
            val signal = CancellationSignal()
            val openStream = AtomicReference<InputStream>()
            // Android pipe reads can remain blocked after a thread interrupt.
            val closeOnCancellation = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    runCatching { openStream.getAndSet(null)?.close() }
                    runCatching { signal.cancel() }
                }
            }
            try {
                runInterruptible {
                    val asset = context.contentResolver.openAssetFileDescriptor(uri, "r", signal)
                        ?: throw IOException(context.getString(cannotReadFile))
                    asset.use {
                        val input = asset.createInputStream()
                        openStream.set(input)
                        try {
                            parser.parseImportStream(input) { importContext.ensureActive() }
                        } finally {
                            openStream.compareAndSet(input, null)
                        }
                    }
                }
            } finally {
                closeOnCancellation.cancel()
            }
        }
    }

    @MainThread
    suspend fun importFromJson(jsonString: String) = importWorkflow {
        withContext(Dispatchers.Default) { parser.parse(jsonString) }
    }

    private suspend fun importWorkflow(prepare: suspend () -> WorkflowJsonImportParser.ParsedImport) {
        importMutex.withLock {
            try {
                val parsed = prepare()
                if (parsed.workflows.isEmpty()) {
                    Toast.makeText(context, R.string.toast_no_workflow_in_file, Toast.LENGTH_SHORT).show()
                    return
                }
                val existing = withContext(Dispatchers.IO) { workflowManager.readImportSnapshot() }
                val conflictDialog = WorkflowImportConflictDialog(context)
                val plan = withContext(Dispatchers.Default) {
                    WorkflowImportPlan.resolve(
                        parsed.workflows,
                        existing,
                        copyName = { context.getString(R.string.workflow_copy_name, it) },
                        ask = { incoming, current ->
                            withContext(Dispatchers.Main.immediate) { conflictDialog.showConflictDialog(incoming, current) }
                        }
                    )
                }
                val saved = withContext(Dispatchers.IO) {
                    val commitContext = currentCoroutineContext()
                    workflowManager.saveImport(
                        plan, parsed.folders, folderManager, ::folderName, checkActive = { commitContext.ensureActive() }
                    )
                }
                if (!saved) {
                    showFailure(context.getString(R.string.import_error_workflow_changed))
                    return
                }
                Toast.makeText(context, R.string.toast_import_completed, Toast.LENGTH_SHORT).show()
                onImportCompleted()
            } catch (e: CancellationException) {
                throw e
            } catch (_: WorkflowImportTooLarge) {
                currentCoroutineContext().ensureActive()
                showFailure(context.getString(R.string.import_error_file_too_large, MAX_WORKFLOW_IMPORT_BYTES / (1024 * 1024)))
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                showFailure(e.message.orEmpty())
            }
        }
    }

    private fun folderName(name: String, index: Int): String =
        if (index == 1) context.getString(R.string.workflow_import_name, name)
        else context.getString(R.string.workflow_import_name_indexed, name, index)

    private fun showFailure(reason: String) {
        Toast.makeText(context, context.getString(R.string.toast_import_failed, reason), Toast.LENGTH_LONG).show()
    }
}
