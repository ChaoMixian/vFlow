// 文件: main/java/com/chaomixian/vflow/core/workflow/module/system/PlayAudioModule.kt
// 描述: 播放音频模块，支持播放系统自带音频和本地音频文件。
package com.chaomixian.vflow.core.workflow.module.system

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.execution.ExecutionContext
import com.chaomixian.vflow.core.module.*
import com.chaomixian.vflow.core.types.VTypeRegistry
import com.chaomixian.vflow.core.types.basic.VBoolean
import com.chaomixian.vflow.core.workflow.model.ActionStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class PlayAudioModule : BaseModule() {

    private companion object {
        val backgroundAudioOwner = BackgroundAudioOwner()
    }

    override val id = "vflow.device.play_audio"

    override val metadata = ActionMetadata(
        name = "播放音频",
        nameStringRes = R.string.module_vflow_device_play_audio_name,
        description = "播放系统自带的音频或本地音频文件，支持设置音量。",
        descriptionStringRes = R.string.module_vflow_device_play_audio_desc,
        iconRes = R.drawable.rounded_volume_up_24,
        category = "应用与系统",
        categoryId = "device"
    )

    override val aiMetadata = directToolMetadata(
        riskLevel = AiModuleRiskLevel.STANDARD,
        directToolDescription = "Play a system sound or a local audio file, optionally waiting for playback to finish.",
        workflowStepDescription = "Play a system sound or a local audio file, optionally waiting for playback to finish.",
        inputHints = mapOf(
            "audioType" to "Use system to play a built-in sound or local to play a file path.",
            "systemSound" to "For system audio, choose a canonical built-in sound id like notification or alarm.",
            "localFile" to "For local audio, provide a readable file path.",
            "volume" to "Optional volume percentage from 0 to 100.",
            "await" to "Set true if later steps should wait for playback to finish."
        ),
        requiredInputIds = setOf("audioType")
    )

    override val uiProvider: ModuleUIProvider = PlayAudioUIProvider()

    override fun getInputs(): List<InputDefinition> = listOf(
        InputDefinition(
            id = "audioType",
            name = "音频类型",
            staticType = ParameterType.ENUM,
            defaultValue = "system",
            options = listOf("system", "local"),
            acceptsMagicVariable = false,
            nameStringRes = R.string.param_vflow_device_play_audio_type_name
        ),
        InputDefinition(
            id = "systemSound",
            name = "系统音频",
            staticType = ParameterType.ENUM,
            defaultValue = "notification",
            options = listOf(
                "notification", "alarm", "ringtone",
                "notification_2", "notification_3", "notification_4",
                "notification_5"
            ),
            acceptsMagicVariable = false,
            isHidden = true,
            nameStringRes = R.string.param_vflow_device_play_audio_system_sound_name
        ),
        InputDefinition(
            id = "localFile",
            name = "本地文件路径",
            staticType = ParameterType.STRING,
            defaultValue = "",
            acceptsMagicVariable = true,
            acceptsNamedVariable = true,
            acceptedMagicVariableTypes = setOf(VTypeRegistry.STRING.id),
            isHidden = true,
            nameStringRes = R.string.param_vflow_device_play_audio_local_file_name
        ),
        InputDefinition(
            id = "volume",
            name = "音量 (%)",
            staticType = ParameterType.NUMBER,
            defaultValue = 100,
            acceptsMagicVariable = false,
            acceptsNamedVariable = false,
            nameStringRes = R.string.param_vflow_device_play_audio_volume_name
        ),
        InputDefinition(
            id = "await",
            name = "等待播放完成",
            staticType = ParameterType.BOOLEAN,
            defaultValue = true,
            acceptsMagicVariable = false,
            nameStringRes = R.string.param_vflow_device_play_audio_await_name
        )
    )

    override fun getDynamicInputs(step: ActionStep?, allSteps: List<ActionStep>?): List<InputDefinition> {
        val audioType = step?.parameters?.get("audioType") as? String ?: "system"
        val isSystemAudio = audioType == "system"

        return getInputs().map { input ->
            when (input.id) {
                "systemSound" -> input.copy(isHidden = !isSystemAudio)
                "localFile" -> input.copy(isHidden = isSystemAudio)
                else -> input
            }
        }
    }

    override fun getOutputs(step: ActionStep?): List<OutputDefinition> = listOf(
        OutputDefinition(
            id = "success",
            name = "是否成功",
            typeName = VTypeRegistry.BOOLEAN.id,
            nameStringRes = R.string.output_vflow_device_play_audio_success_name
        )
    )

    override fun getSummary(context: Context, step: ActionStep): CharSequence {
        val audioType = step.parameters["audioType"] as? String ?: "system"
        val volume = step.parameters["volume"] as? Number ?: 100

        val audioSourceText = when (audioType) {
            "local" -> {
                val filePath = step.parameters["localFile"] as? String ?: ""
                if (filePath.isNotBlank()) {
                    val fileName = File(filePath).name
                    fileName
                } else {
                    context.getString(R.string.text_not_selected)
                }
            }
            else -> {
                val soundType = step.parameters["systemSound"] as? String ?: "notification"
                getSystemSoundDisplayName(context, soundType)
            }
        }

        val volumeText = if (volume.toInt() != 100) "音量：${volume}%" else ""

        val result = StringBuilder()
        result.append(context.getString(R.string.module_vflow_device_play_audio_name))
        result.append(": ")
        result.append(audioSourceText)

        if (volumeText.isNotEmpty()) {
            result.append(" ")
            result.append(volumeText)
        }

        return result.toString()
    }

    private fun getSystemSoundDisplayName(context: Context, soundType: String): CharSequence {
        val soundNames = mapOf(
            "notification" to context.getString(R.string.sound_notification),
            "alarm" to context.getString(R.string.sound_alarm),
            "ringtone" to context.getString(R.string.sound_ringtone),
            "notification_2" to context.getString(R.string.sound_notification_2),
            "notification_3" to context.getString(R.string.sound_notification_3),
            "notification_4" to context.getString(R.string.sound_notification_4),
            "notification_5" to context.getString(R.string.sound_notification_5)
        )
        return soundNames[soundType] ?: soundType
    }

    override suspend fun execute(
        context: ExecutionContext,
        onProgress: suspend (ProgressUpdate) -> Unit
    ): ExecutionResult {
        val audioType = context.getVariableAsString("audioType", "system")
        val volumePercent = context.getVariableAsNumber("volume") ?: 100.0
        val awaitComplete = context.getVariableAsBoolean("await") ?: true

        return try {
            val audioUri: Uri? = when (audioType) {
                "local" -> {
                    val filePath = context.getVariableAsString("localFile", "")
                    if (filePath.isBlank()) {
                        return ExecutionResult.Failure(
                            appContext.getString(R.string.error_vflow_device_play_audio_no_file),
                            appContext.getString(R.string.error_vflow_device_play_audio_file_required)
                        )
                    }
                    val file = File(filePath)
                    if (!file.exists()) {
                        return ExecutionResult.Failure(
                            appContext.getString(R.string.error_vflow_device_play_audio_file_not_found),
                            appContext.getString(R.string.error_vflow_device_play_audio_file_missing, filePath)
                        )
                    }
                    Uri.fromFile(file)
                }
                else -> getSystemSoundUri(audioType, context.getVariableAsString("systemSound", "notification"))
            }

            if (audioUri == null) {
                return ExecutionResult.Failure(
                    appContext.getString(R.string.error_vflow_device_play_audio_invalid_source),
                    appContext.getString(R.string.error_vflow_device_play_audio_source_error)
                )
            }

            onProgress(ProgressUpdate(appContext.getString(R.string.msg_vflow_device_play_audio_preparing)))

            val playback = AudioPlayback(
                MediaAudioPlayer(appContext, audioUri, volumePercent.toFloat() / 100f),
                Dispatchers.Main.immediate,
                backgroundAudioOwner
            )
            playback.play(awaitComplete) {
                onProgress(ProgressUpdate(appContext.getString(R.string.msg_vflow_device_play_audio_playing)))
            }

            ExecutionResult.Success(mapOf("success" to VBoolean(true)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ExecutionResult.Failure(
                appContext.getString(R.string.error_vflow_device_play_audio_failed),
                e.localizedMessage ?: appContext.getString(R.string.error_vflow_device_play_audio_unknown)
            )
        }
    }

    private fun getSystemSoundUri(type: String, soundType: String): Uri? {
        val soundTypeCode = when (soundType) {
            "alarm" -> RingtoneManager.TYPE_ALARM
            "ringtone" -> RingtoneManager.TYPE_RINGTONE
            "notification" -> RingtoneManager.TYPE_NOTIFICATION
            "notification_2" -> RingtoneManager.TYPE_NOTIFICATION
            "notification_3" -> RingtoneManager.TYPE_NOTIFICATION
            "notification_4" -> RingtoneManager.TYPE_NOTIFICATION
            "notification_5" -> RingtoneManager.TYPE_NOTIFICATION
            else -> RingtoneManager.TYPE_NOTIFICATION
        }

        val ringtoneManager = RingtoneManager(appContext)
        ringtoneManager.setType(soundTypeCode)

        return try {
            val cursor = ringtoneManager.cursor
            val total = cursor.count

            if (total == 0) {
                // 如果没有找到，直接获取默认铃声
                when (soundTypeCode) {
                    RingtoneManager.TYPE_ALARM -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    RingtoneManager.TYPE_RINGTONE -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    else -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                }
            } else {
                // 根据 soundType 选择不同的通知音
                val index = when (soundType) {
                    "notification" -> 0
                    "notification_2" -> 1
                    "notification_3" -> 2
                    "notification_4" -> 3
                    "notification_5" -> 4.coerceAtMost(total - 1)
                    else -> 0
                }

                if (index < total) {
                    cursor.moveToPosition(index)
                    ringtoneManager.getRingtoneUri(index)
                } else {
                    ringtoneManager.getRingtoneUri(0)
                }
            }
        } catch (e: Exception) {
            // 发生异常时返回默认铃声
            when (soundTypeCode) {
                RingtoneManager.TYPE_ALARM -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                RingtoneManager.TYPE_RINGTONE -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                else -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            }
        }
    }
}

private class MediaAudioPlayer(
    private val context: Context,
    private val uri: Uri,
    private val volume: Float
) : AudioPlayer {
    private var mediaPlayer: MediaPlayer? = null

    override suspend fun prepare() {
        // Construct on Main so Android delivers both terminal callbacks on Main as well.
        withContext(Dispatchers.Main.immediate) {
            mediaPlayer = MediaPlayer()
        }
        withContext(Dispatchers.IO) {
            val player = checkNotNull(mediaPlayer)
            player.setDataSource(context, uri)
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            player.prepare()
            player.setVolume(volume, volume)
        }
    }

    override fun start(onCompletion: () -> Unit, onError: () -> Unit) {
        val player = checkNotNull(mediaPlayer)
        player.setOnCompletionListener { onCompletion() }
        player.setOnErrorListener { _, _, _ ->
            // The previous isPlaying wait also ended when a runtime error stopped playback.
            onError()
            true
        }
        player.start()
    }

    override fun release() {
        mediaPlayer?.release()
    }
}
