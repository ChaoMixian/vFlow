package com.chaomixian.vflow.ui.common

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.execution.WorkflowExecutor
import com.chaomixian.vflow.core.types.basic.VString
import com.chaomixian.vflow.core.types.complex.VImage
import com.chaomixian.vflow.core.utils.StorageManager
import com.chaomixian.vflow.core.workflow.FolderManager
import com.chaomixian.vflow.core.workflow.WorkflowManager
import com.chaomixian.vflow.core.workflow.model.Workflow
import com.chaomixian.vflow.core.workflow.module.triggers.ReceiveShareTriggerModule
import com.chaomixian.vflow.services.ExecutionUIService
import com.chaomixian.vflow.ui.workflow_list.WorkflowImportHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.*

/**
 * 一个透明的 Activity，用于接收来自其他应用的分享意图 (ACTION_SEND) 或查看 JSON 文件 (ACTION_VIEW)。
 * - 对于普通分享内容：找到配置了相应分享别名的工作流，并带上分享的数据来执行它。
 * - 对于 JSON 文件：解析并导入工作流到 vFlow。
 */
class ShareReceiverActivity : AppCompatActivity() {
    companion object {
        private const val SHARE_TYPE_ANY = "any"
        private const val SHARE_TYPE_TEXT = "text"
        private const val SHARE_TYPE_LINK = "link"
        private const val SHARE_TYPE_IMAGE = "image"
        private const val SHARE_TYPE_FILE = "file"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState != null) {
            finish()
            return
        }

        val workflowManager = WorkflowManager(applicationContext)
        val importHelper = WorkflowImportHelper(this, workflowManager, FolderManager(applicationContext)) {}

        lifecycleScope.launch {
            when (intent.action) {
                Intent.ACTION_SEND -> {
                    val uri = sharedUri(intent)
                    if (uri != null && (intent.type == "application/json" || isJsonFilename(uri))) {
                        handleJsonFile(uri, importHelper)
                    } else {
                        handleRegularShare(workflowManager)
                    }
                }
                Intent.ACTION_VIEW -> handleJsonFile(intent.data, importHelper)
            }
            finish()
        }
    }

    private suspend fun handleRegularShare(workflowManager: WorkflowManager) {
        val (matchingWorkflows, triggerData) = withContext(Dispatchers.IO) {
            val shareableWorkflows = workflowManager.findShareableWorkflows()
            val data = handleIncomingIntent(intent)
            val sharedType = resolveSharedType(intent)
            shareableWorkflows.filter { resolveMatchingShareTriggerId(it, sharedType) != null } to data
        }
        when (matchingWorkflows.size) {
            0 -> Toast.makeText(applicationContext, R.string.share_no_matching_workflow, Toast.LENGTH_SHORT).show()
            1 -> executeWorkflow(matchingWorkflows.single(), triggerData)
            else -> {
                val workflow = withContext(Dispatchers.IO) {
                    val uiService = ExecutionUIService(applicationContext)
                    uiService.showWorkflowChooser(matchingWorkflows)?.let(workflowManager::getWorkflow)
                }
                if (workflow != null) executeWorkflow(workflow, triggerData)
            }
        }
    }

    private fun sharedUri(intent: Intent): Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
    } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
    }

    private fun isJsonFilename(uri: Uri): Boolean = uri.toString().endsWith(".json", ignoreCase = true)

    private suspend fun executeWorkflow(workflow: Workflow, triggerData: Parcelable?) {
        val triggerId = resolveMatchingShareTriggerId(workflow, resolveSharedType(intent))
        withContext(Dispatchers.IO) {
            WorkflowExecutor.execute(
                workflow = workflow,
                context = applicationContext,
                triggerData = triggerData,
                triggerStepId = triggerId
            )
        }
        Toast.makeText(applicationContext, getString(R.string.share_workflow_started, workflow.name), Toast.LENGTH_SHORT).show()
    }

    private fun resolveSharedType(intent: Intent): String {
        return when {
            intent.type?.startsWith("image/") == true -> SHARE_TYPE_IMAGE
            intent.type?.startsWith("text/") == true -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                if (text.startsWith("http://") || text.startsWith("https://")) SHARE_TYPE_LINK else SHARE_TYPE_TEXT
            }
            else -> SHARE_TYPE_FILE
        }
    }

    private fun resolveMatchingShareTriggerId(workflow: Workflow, sharedType: String): String? {
        val acceptedTypeInput = ReceiveShareTriggerModule().getInputs().first { it.id == "acceptedType" }
        return workflow.triggerStepsByType("vflow.trigger.share")
            .firstOrNull { step ->
                when (acceptedTypeInput.normalizeEnumValue(step.parameters["acceptedType"] as? String, SHARE_TYPE_ANY)) {
                    SHARE_TYPE_ANY -> true
                    else -> acceptedTypeInput.normalizeEnumValue(step.parameters["acceptedType"] as? String, SHARE_TYPE_ANY) == sharedType
                }
            }
            ?.id
    }

    /**
     * 解析传入的 ACTION_SEND Intent，提取分享内容并包装成 Parcelable。
     */
    private fun handleIncomingIntent(intent: Intent): Parcelable? {
        return when {
            // 分享的是纯文本
            intent.type?.startsWith("text/") == true -> {
                intent.getStringExtra(Intent.EXTRA_TEXT)?.let { VString(it) }
            }
            // 分享的是图片
            intent.type?.startsWith("image/") == true -> {
                sharedUri(intent)?.let { uri ->
                    // 为了持久化访问，将分享的图片复制到应用的缓存目录中
                    val tempFile = File(StorageManager.tempDir, "shared_${UUID.randomUUID()}.tmp")
                    try {
                        contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(tempFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                        VImage(Uri.fromFile(tempFile).toString()) as Parcelable?
                    } catch (e: Exception) {
                        android.util.Log.w("ShareReceiverActivity", "无法复制分享的图片", e)
                        null
                    }
                }
            }
            // 其他文件类型（暂未完全支持，作为文本处理其URI）
            else -> {
                sharedUri(intent)?.toString()?.let { VString(it) }
            }
        }
    }

    /**
     * 处理 JSON 文件，导入工作流到 vFlow。
     * 支持两种方式：
     * 1. ACTION_VIEW + application/json (直接打开 JSON 文件)
     * 2. ACTION_SEND + application/json (分享 JSON 文件)
     */
    private suspend fun handleJsonFile(
        uri: Uri?,
        importHelper: WorkflowImportHelper
    ) {
        if (uri == null) {
            showImportFailure(getString(R.string.import_error_cannot_get_file))
            return
        }

        try {
            val isJson = withContext(Dispatchers.IO) {
                if (contentResolver.getType(uri) == "application/json" || isJsonFilename(uri)) {
                    true
                } else {
                    handleIncomingIntent(intent)
                    false
                }
            }
            if (isJson) importHelper.importFromUri(uri, R.string.import_error_cannot_read_file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            showImportFailure(e.message.orEmpty())
        }
    }

    private fun showImportFailure(reason: String) {
        Toast.makeText(applicationContext, getString(R.string.toast_import_failed, reason), Toast.LENGTH_LONG).show()
    }
}
