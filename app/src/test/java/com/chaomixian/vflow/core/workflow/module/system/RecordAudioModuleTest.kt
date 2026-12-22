package com.chaomixian.vflow.core.workflow.module.system

import com.chaomixian.vflow.permissions.PermissionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordAudioModuleTest {

    private val module = RecordAudioModule()

    @Test
    fun `module metadata declares the documented id category permission and label`() {
        assertEquals("vflow.device.record_audio", module.id)
        assertEquals("应用与系统", module.metadata.category)
        assertEquals("device", module.metadata.categoryId)
        val permissions = module.getRequiredPermissions(null)
        assertEquals(listOf(PermissionManager.MICROPHONE), permissions)
        assertEquals("录音", module.metadata.name)
        assertTrue(module.metadata.description.isNotEmpty())
    }

    @Test
    fun `module exposes expected inputs and outputs in order`() {
        assertEquals(
            listOf("duration", "save_path", "audio_source", "audio_format"),
            module.getInputs().map { it.id }
        )
        assertEquals(
            listOf("success", "file", "path", "duration"),
            module.getOutputs(null).map { it.id }
        )
    }

    @Test
    fun `audio source and format inputs expose canonical options and defaults`() {
        val sourceInput = module.getInputs().first { it.id == "audio_source" }
        assertEquals(listOf("mic", "camcorder", "voice_recognition"), sourceInput.options)
        assertEquals("mic", sourceInput.defaultValue)

        val formatInput = module.getInputs().first { it.id == "audio_format" }
        assertEquals(listOf("m4a", "3gp"), formatInput.options)
        assertEquals("m4a", formatInput.defaultValue)
    }

    @Test
    fun `legacy audio source values normalize to canonical options`() {
        val sourceInput = module.getInputs().first { it.id == "audio_source" }

        assertEquals("mic", sourceInput.normalizeEnumValueOrNull("麦克风"))
        assertEquals("camcorder", sourceInput.normalizeEnumValueOrNull("摄像机"))
        assertEquals("camcorder", sourceInput.normalizeEnumValueOrNull("摄像机麦克风"))
        assertEquals("voice_recognition", sourceInput.normalizeEnumValueOrNull("语音识别"))
        assertEquals("voice_recognition", sourceInput.normalizeEnumValueOrNull("语音识别源"))
        assertNull(sourceInput.normalizeEnumValueOrNull("bluetooth"))
    }

    @Test
    fun `legacy audio format values normalize to canonical options`() {
        val formatInput = module.getInputs().first { it.id == "audio_format" }

        assertEquals("m4a", formatInput.normalizeEnumValueOrNull("M4A"))
        assertEquals("m4a", formatInput.normalizeEnumValueOrNull("M4A (AAC)"))
        assertEquals("3gp", formatInput.normalizeEnumValueOrNull("3GP"))
        assertEquals("3gp", formatInput.normalizeEnumValueOrNull("3GP (AMR)"))
        assertNull(formatInput.normalizeEnumValueOrNull("wav"))
    }
}
