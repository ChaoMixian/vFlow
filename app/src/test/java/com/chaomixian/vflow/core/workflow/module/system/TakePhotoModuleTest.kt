package com.chaomixian.vflow.core.workflow.module.system

import com.chaomixian.vflow.permissions.PermissionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TakePhotoModuleTest {

    private val module = TakePhotoModule()

    @Test
    fun `module metadata declares the documented id category permission and label`() {
        assertEquals("vflow.device.take_photo", module.id)
        assertEquals("应用与系统", module.metadata.category)
        assertEquals("device", module.metadata.categoryId)
        val permissions = module.getRequiredPermissions(null)
        assertEquals(listOf(PermissionManager.CAMERA), permissions)
        assertEquals("拍照", module.metadata.name)
        assertTrue(module.metadata.description.isNotEmpty())
    }

    @Test
    fun `module exposes expected inputs and outputs in order`() {
        assertEquals(
            listOf("camera", "flash", "quality", "save_path"),
            module.getInputs().map { it.id }
        )
        assertEquals(
            listOf("success", "image", "file", "path"),
            module.getOutputs(null).map { it.id }
        )
    }

    @Test
    fun `camera and flash inputs expose canonical options and defaults`() {
        val cameraInput = module.getInputs().first { it.id == "camera" }
        assertEquals(listOf("back", "front"), cameraInput.options)
        assertEquals("back", cameraInput.defaultValue)

        val flashInput = module.getInputs().first { it.id == "flash" }
        assertEquals(listOf("off", "auto", "on", "torch"), flashInput.options)
        assertEquals("off", flashInput.defaultValue)
    }

    @Test
    fun `legacy camera values normalize to canonical options`() {
        val cameraInput = module.getInputs().first { it.id == "camera" }

        assertEquals("front", cameraInput.normalizeEnumValueOrNull("前置"))
        assertEquals("front", cameraInput.normalizeEnumValueOrNull("前置摄像头"))
        assertEquals("back", cameraInput.normalizeEnumValueOrNull("后置"))
        assertEquals("back", cameraInput.normalizeEnumValueOrNull("后置摄像头"))
        assertEquals("front", cameraInput.normalizeEnumValueOrNull("front"))
    }

    @Test
    fun `unknown camera value is rejected instead of silently defaulting`() {
        val cameraInput = module.getInputs().first { it.id == "camera" }

        assertNull(cameraInput.normalizeEnumValueOrNull("side"))
        assertNull(cameraInput.normalizeEnumValueOrNull(""))
    }

    @Test
    fun `legacy flash values normalize and unknown values are rejected`() {
        val flashInput = module.getInputs().first { it.id == "flash" }

        assertEquals("off", flashInput.normalizeEnumValueOrNull("关闭"))
        assertEquals("auto", flashInput.normalizeEnumValueOrNull("自动"))
        assertEquals("on", flashInput.normalizeEnumValueOrNull("开启"))
        assertEquals("torch", flashInput.normalizeEnumValueOrNull("常亮"))
        assertNull(flashInput.normalizeEnumValueOrNull("闪光"))
    }
}
