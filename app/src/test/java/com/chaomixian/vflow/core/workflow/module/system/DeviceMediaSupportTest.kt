package com.chaomixian.vflow.core.workflow.module.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DeviceMediaSupportTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val defaultName = "photo_test.jpg"

    // ---- 保存路径策略 ----

    @Test
    fun `blank path resolves to default directory with generated name`() {
        val workDir = temp.newFolder("work")

        val target = DeviceMediaSupport.resolveSaveTarget("", workDir, defaultName)

        assertTrue(target is DeviceMediaSupport.SaveTarget.FileTarget)
        assertEquals(File(workDir, defaultName), (target as DeviceMediaSupport.SaveTarget.FileTarget).file)
    }

    @Test
    fun `existing directory resolves to generated file inside it`() {
        val outputDir = temp.newFolder("output")

        val target = DeviceMediaSupport.resolveSaveTarget(outputDir.absolutePath, temp.root, defaultName)

        assertTrue(target is DeviceMediaSupport.SaveTarget.FileTarget)
        assertEquals(File(outputDir, defaultName), (target as DeviceMediaSupport.SaveTarget.FileTarget).file)
    }

    @Test
    fun `trailing separator creates directory and generates file name`() {
        val outputDir = File(temp.root, "created-by-trailing-slash")

        val target = DeviceMediaSupport.resolveSaveTarget(outputDir.absolutePath + "/", temp.root, defaultName)

        assertTrue(outputDir.isDirectory)
        assertTrue(target is DeviceMediaSupport.SaveTarget.FileTarget)
        assertEquals(File(outputDir, defaultName), (target as DeviceMediaSupport.SaveTarget.FileTarget).file)
    }

    @Test
    fun `explicit file path is used unchanged`() {
        val output = File(temp.root, "custom-name.jpg")

        val target = DeviceMediaSupport.resolveSaveTarget(output.absolutePath, temp.root, defaultName)

        assertTrue(target is DeviceMediaSupport.SaveTarget.FileTarget)
        assertEquals(output, (target as DeviceMediaSupport.SaveTarget.FileTarget).file)
    }

    @Test
    fun `file uri is converted to local path`() {
        val output = File(temp.root, "from-uri.jpg")

        val target = DeviceMediaSupport.resolveSaveTarget("file://${output.absolutePath}", temp.root, defaultName)

        assertTrue(target is DeviceMediaSupport.SaveTarget.FileTarget)
        assertEquals(output, (target as DeviceMediaSupport.SaveTarget.FileTarget).file)
    }

    @Test
    fun `relative path is rejected explicitly`() {
        val target = DeviceMediaSupport.resolveSaveTarget("photo.jpg", temp.root, defaultName)

        assertTrue(target is DeviceMediaSupport.SaveTarget.Invalid)
        assertTrue((target as DeviceMediaSupport.SaveTarget.Invalid).reason.contains("绝对路径"))
    }

    @Test
    fun `content uri is rejected explicitly`() {
        val target = DeviceMediaSupport.resolveSaveTarget("content://media/external/images/1", temp.root, defaultName)

        assertTrue(target is DeviceMediaSupport.SaveTarget.Invalid)
        assertTrue((target as DeviceMediaSupport.SaveTarget.Invalid).reason.contains("content://"))
    }

    @Test
    fun `parent path that is a regular file is rejected explicitly`() {
        val blocker = temp.newFile("blocker.txt")

        val target = DeviceMediaSupport.resolveSaveTarget(File(blocker, "photo.jpg").absolutePath, temp.root, defaultName)

        assertTrue(target is DeviceMediaSupport.SaveTarget.Invalid)
        assertTrue((target as DeviceMediaSupport.SaveTarget.Invalid).reason.contains("不是目录"))
    }

    @Test
    fun `path containing nul is rejected explicitly`() {
        val target = DeviceMediaSupport.resolveSaveTarget("/tmp/bad\u0000name.jpg", temp.root, defaultName)

        assertTrue(target is DeviceMediaSupport.SaveTarget.Invalid)
        assertTrue((target as DeviceMediaSupport.SaveTarget.Invalid).reason.contains("非法字符"))
    }

    // ---- MediaScanner 收录策略 ----

    @Test
    fun `media scan skips files under excluded private roots`() {
        val privateRoot = temp.newFolder("app-private")
        val inside = File(privateRoot, "files/photo.jpg").apply {
            parentFile?.mkdirs()
            writeText("x")
        }

        assertFalse(DeviceMediaSupport.shouldRequestMediaScan(inside, listOf(privateRoot)))
    }

    @Test
    fun `media scan allows files outside excluded roots and sibling prefix`() {
        val privateRoot = temp.newFolder("app-private")
        val outside = temp.newFile("dcim-photo.jpg")
        val sibling = File(temp.root, "app-private-2/photo.jpg").apply {
            parentFile?.mkdirs()
            writeText("x")
        }

        assertTrue(DeviceMediaSupport.shouldRequestMediaScan(outside, listOf(privateRoot)))
        assertTrue(DeviceMediaSupport.shouldRequestMediaScan(sibling, listOf(privateRoot)))
    }

    // ---- 摄像头选择与对焦 ----

    @Test
    fun `camera selection returns requested facing`() {
        val cameras = listOf(
            DeviceMediaSupport.CameraFacing("front-id", 0),
            DeviceMediaSupport.CameraFacing("back-id", 1)
        )

        assertEquals("front-id", DeviceMediaSupport.findCameraIdForFacing(cameras, 0))
        assertEquals("back-id", DeviceMediaSupport.findCameraIdForFacing(cameras, 1))
    }

    @Test
    fun `camera selection does not fall back to another facing`() {
        val cameras = listOf(DeviceMediaSupport.CameraFacing("back-id", 1))

        assertNull(DeviceMediaSupport.findCameraIdForFacing(cameras, 0))
    }

    @Test
    fun `camera selection tolerates unknown facing`() {
        val cameras = listOf(
            DeviceMediaSupport.CameraFacing("external-id", null),
            DeviceMediaSupport.CameraFacing("back-id", 1)
        )

        assertEquals("back-id", DeviceMediaSupport.findCameraIdForFacing(cameras, 1))
        assertNull(DeviceMediaSupport.findCameraIdForFacing(cameras, 0))
    }

    @Test
    fun `autofocus uses continuous picture only when advertised`() {
        assertEquals(
            DeviceMediaSupport.AF_MODE_CONTINUOUS_PICTURE,
            DeviceMediaSupport.selectAutoFocusMode(intArrayOf(0, 1, 4))
        )
        assertEquals(
            DeviceMediaSupport.AF_MODE_OFF,
            DeviceMediaSupport.selectAutoFocusMode(intArrayOf(0, 1))
        )
        assertEquals(DeviceMediaSupport.AF_MODE_OFF, DeviceMediaSupport.selectAutoFocusMode(null))
        assertEquals(DeviceMediaSupport.AF_MODE_OFF, DeviceMediaSupport.selectAutoFocusMode(intArrayOf()))
    }

    // ---- 失败信息 ----

    @Test
    fun `security errors are classified`() {
        assertEquals(
            DeviceAccessErrorKind.SECURITY,
            classifyDeviceAccessError(SecurityException("Permission Denial: camera"))
        )
        assertEquals(DeviceAccessErrorKind.UNKNOWN, classifyDeviceAccessError(IllegalStateException("boom")))
    }

    @Test
    fun `camera failure message mentions permission and background limits`() {
        val message = DeviceCaptureMessages.cameraFailure(
            DeviceAccessErrorKind.SECURITY,
            "前置",
            "Permission Denial: camera"
        )

        assertTrue(message.contains("相机权限"))
        assertTrue(message.contains("Android 9+"))
        assertTrue(message.contains("前台服务"))
        assertTrue(message.contains("Permission Denial: camera"))
    }

    @Test
    fun `camera access failure message is actionable`() {
        val message = DeviceCaptureMessages.cameraFailure(
            DeviceAccessErrorKind.CAMERA_ACCESS,
            "后置",
            "CAMERA_DISABLED (2)"
        )

        assertTrue(message.contains("后置"))
        assertTrue(message.contains("前台"))
        assertTrue(message.contains("CAMERA_DISABLED (2)"))
    }

    @Test
    fun `microphone failure message mentions permission and background limits`() {
        val message = DeviceCaptureMessages.microphoneFailure(
            DeviceAccessErrorKind.SECURITY,
            "start failed"
        )

        assertTrue(message.contains("麦克风权限"))
        assertTrue(message.contains("Android 9+"))
        assertTrue(message.contains("前台"))
        assertTrue(message.contains("start failed"))
    }

    // ---- 清理路径 ----

    @Test
    fun `timeout cleanup runs each action exactly once and swallows errors`() {
        var first = 0
        var second = 0
        val cleanup = OneShotCleanup(
            listOf(
                { first++ },
                { throw IllegalStateException("close failed") },
                { second++ }
            )
        )

        cleanup.close()
        cleanup.close()

        assertEquals(1, first)
        assertEquals(1, second)
        assertTrue(cleanup.isClosed)
    }

    @Test
    fun `recorder shutdown stops resets and releases exactly once`() {
        val calls = mutableListOf<String>()
        val shutdown = OneShotRecorderShutdown(
            stop = {
                calls += "stop"
                throw RuntimeException("stop failed")
            },
            reset = { calls += "reset" },
            release = { calls += "release" }
        )

        shutdown.shutdown()
        shutdown.shutdown()

        assertEquals(listOf("stop", "reset", "release"), calls)
    }
}
