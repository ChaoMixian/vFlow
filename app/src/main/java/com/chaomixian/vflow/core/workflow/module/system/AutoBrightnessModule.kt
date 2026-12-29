package com.chaomixian.vflow.core.workflow.module.system

import android.content.Context
import android.provider.Settings
import com.chaomixian.vflow.R
import com.chaomixian.vflow.core.execution.ExecutionContext
import com.chaomixian.vflow.core.module.*
import com.chaomixian.vflow.core.types.VTypeRegistry
import com.chaomixian.vflow.core.types.basic.VBoolean
import com.chaomixian.vflow.core.workflow.model.ActionStep
import com.chaomixian.vflow.permissions.PermissionManager
import com.chaomixian.vflow.ui.workflow_editor.PillUtil

class AutoBrightnessModule : BaseModule() {
    override val id = "vflow.system.auto_brightness"
    override val metadata = ActionMetadata(
        name = "自动亮度",
        nameStringRes = R.string.module_vflow_system_auto_brightness_name,
        description = "开启、关闭或切换自动亮度",
        descriptionStringRes = R.string.module_vflow_system_auto_brightness_desc,
        iconRes = R.drawable.rounded_brightness_5_24,
        category = "应用与系统",
        categoryId = "device"
    )

    override val requiredPermissions = listOf(PermissionManager.WRITE_SETTINGS)

    private val state = InputDefinition(
        id = "state",
        name = "状态",
        nameStringRes = R.string.param_vflow_system_auto_brightness_state,
        staticType = ParameterType.ENUM,
        defaultValue = "toggle",
        options = listOf("toggle", "on", "off"),
        optionsStringRes = listOf(
            R.string.option_vflow_system_auto_brightness_toggle,
            R.string.option_vflow_system_auto_brightness_on,
            R.string.option_vflow_system_auto_brightness_off
        ),
        inputStyle = InputStyle.CHIP_GROUP
    )

    override fun getInputs() = listOf(state)

    override fun getOutputs(step: ActionStep?) = listOf(
        OutputDefinition(
            id = "success",
            name = "是否成功",
            typeName = VTypeRegistry.BOOLEAN.id,
            nameStringRes = R.string.output_vflow_system_brightness_success_name
        )
    )

    override fun getSummary(context: Context, step: ActionStep): CharSequence {
        val value = step.parameters[state.id] as? String ?: "toggle"
        val label = state.getLocalizedOptions(context).getOrNull(state.options.indexOf(value)) ?: value
        val pill = PillUtil.Pill(label, state.id, isModuleOption = true)
        return PillUtil.buildSpannable(context, "${metadata.getLocalizedName(context)}: ", pill)
    }

    internal fun targetMode(action: String, current: () -> Int): Int = when (action) {
        "on" -> Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        "off" -> Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        "toggle" -> if (current() == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) {
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        } else {
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        }
        else -> throw IllegalArgumentException(action)
    }

    override suspend fun execute(
        context: ExecutionContext,
        onProgress: suspend (ProgressUpdate) -> Unit
    ): ExecutionResult {
        val resolver = context.applicationContext.contentResolver
        val key = Settings.System.SCREEN_BRIGHTNESS_MODE
        val failure = appContext.getString(R.string.error_vflow_system_brightness_set_failed)
        val detail = appContext.getString(R.string.error_vflow_system_auto_brightness_write)
        return try {
            val mode = targetMode(context.getVariableAsString(state.id, "toggle")) {
                Settings.System.getInt(resolver, key)
            }
            if (Settings.System.putInt(resolver, key, mode)) {
                ExecutionResult.Success(mapOf("success" to VBoolean(true)))
            } else {
                ExecutionResult.Failure(failure, detail)
            }
        } catch (e: Exception) {
            ExecutionResult.Failure(failure, e.localizedMessage ?: detail)
        }
    }
}
