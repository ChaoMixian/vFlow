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
    fun `blank relative directory paths resolve to a generated file name`() {
        val workDir = temp.newFolder("work")

        val blank = DeviceMediaSupport.resolveSaveTarget("", workDir, defaultName)
        assertTrue(blank is DeviceMediaSupport.SaveTarget.FileTarget)
        assertEquals(File(workDir, defaultName), (blank as DeviceMediaSupport.SaveTarget.FileTarget).file)

        val outputDir = temp.newFolder("output")
        val existing = DeviceMediaSupport.resolveSaveTarget(outputDir.absolutePath, temp.root, defaultName)
        assertTrue(existing is DeviceMediaSupport.SaveTarget.FileTarget)
        assertEquals(File(outputDir, defaultName), (existing as DeviceMediaSupport.SaveTarget.FileTarget).file)

        val trailingDir = File(temp.root, "created-by-trailing-slash")
        val trailing = DeviceMediaSupport.resolveSaveTarget(trailingDir.absolutePath + "/", temp.root, defaultName)
        assertTrue(trailingDir.isDirectory)
        assertTrue(trailing is DeviceMediaSupport.SaveTarget.FileTarget)
        assertEquals(File(trailingDir, defaultName), (trailing as DeviceMediaSupport.SaveTarget.FileTarget).file)
    }

    @Test
    fun `explicit file paths and file uris are used unchanged`() {
        val output = File(temp.root, "custom-name.jpg")
        val explicit = DeviceMediaSupport.resolveSaveTarget(output.absolutePath, temp.root, defaultName)
        assertTrue(explicit is DeviceMediaSupport.SaveTarget.FileTarget)
        assertEquals(output, (explicit as DeviceMediaSupport.SaveTarget.FileTarget).file)

        val uriFile = File(temp.root, "from-uri.jpg")
        val uri = DeviceMediaSupport.resolveSaveTarget("file://${uriFile.absolutePath}", temp.root, defaultName)
        assertTrue(uri is DeviceMediaSupport.SaveTarget.FileTarget)
        assertEquals(uriFile, (uri as DeviceMediaSupport.SaveTarget.FileTarget).file)
    }

    @Test
    fun `relative and content uris are rejected explicitly`() {
        val relative = DeviceMediaSupport.resolveSaveTarget("photo.jpg", temp.root, defaultName)
        assertTrue(relative is DeviceMediaSupport.SaveTarget.Invalid)
        assertTrue((relative as DeviceMediaSupport.SaveTarget.Invalid).reason.contains("绝对路径"))

        val content = DeviceMediaSupport.resolveSaveTarget("content://media/external/images/1", temp.root, defaultName)
        assertTrue(content is DeviceMediaSupport.SaveTarget.Invalid)
        assertTrue((content as DeviceMediaSupport.SaveTarget.Invalid).reason.contains("content://"))
    }

    @Test
    fun `invalid parent paths and nul characters are rejected explicitly`() {
        val blocker = temp.newFile("blocker.txt")
        val parent = DeviceMediaSupport.resolveSaveTarget(File(blocker, "photo.jpg").absolutePath, temp.root, defaultName)
        assertTrue(parent is DeviceMediaSupport.SaveTarget.Invalid)
        assertTrue((parent as DeviceMediaSupport.SaveTarget.Invalid).reason.contains("不是目录"))

        val nul = DeviceMediaSupport.resolveSaveTarget("/tmp/bad\u0000name.jpg", temp.root, defaultName)
        assertTrue(nul is DeviceMediaSupport.SaveTarget.Invalid)
        assertTrue((nul as DeviceMediaSupport.SaveTarget.Invalid).reason.contains("非法字符"))
    }

    // ---- MediaScanner 收录策略 ----

    @Test
    fun `media scan skips excluded private roots and allows siblings`() {
        val privateRoot = temp.newFolder("app-private")
        val inside = File(privateRoot, "files/photo.jpg").apply {
            parentFile?.mkdirs()
            writeText("x")
        }
        assertFalse(DeviceMediaSupport.shouldRequestMediaScan(inside, listOf(privateRoot)))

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
    fun `camera selection honors requested facing without silent fallback`() {
        val cameras = listOf(
            DeviceMediaSupport.CameraFacing("front-id", 0),
            DeviceMediaSupport.CameraFacing("back-id", 1)
        )

        assertEquals("front-id", DeviceMediaSupport.findCameraIdForFacing(cameras, 0))
        assertEquals("back-id", DeviceMediaSupport.findCameraIdForFacing(cameras, 1))
        assertNull(DeviceMediaSupport.findCameraIdForFacing(listOf(DeviceMediaSupport.CameraFacing("back-id", 1)), 0))

        val withUnknown = listOf(
            DeviceMediaSupport.CameraFacing("external-id", null),
            DeviceMediaSupport.CameraFacing("back-id", 1)
        )

        assertEquals("back-id", DeviceMediaSupport.findCameraIdForFacing(withUnknown, 1))
        assertNull(DeviceMediaSupport.findCameraIdForFacing(withUnknown, 0))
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
    fun `device failure messages carry actionable context`() {
        val securityMessage = DeviceCaptureMessages.cameraFailure(
            DeviceAccessErrorKind.SECURITY,
            "前置",
            "Permission Denial: camera"
        )

        assertTrue(securityMessage.contains("相机权限"))
        assertTrue(securityMessage.contains("Android 9+"))
        assertTrue(securityMessage.contains("前台服务"))
        assertTrue(securityMessage.contains("Permission Denial: camera"))

        val accessMessage = DeviceCaptureMessages.cameraFailure(
            DeviceAccessErrorKind.CAMERA_ACCESS,
            "后置",
            "CAMERA_DISABLED (2)"
        )

        assertTrue(accessMessage.contains("后置"))
        assertTrue(accessMessage.contains("前台"))
        assertTrue(accessMessage.contains("CAMERA_DISABLED (2)"))

        val micMessage = DeviceCaptureMessages.microphoneFailure(
            DeviceAccessErrorKind.SECURITY,
            "start failed"
        )

        assertTrue(micMessage.contains("麦克风权限"))
        assertTrue(micMessage.contains("Android 9+"))
        assertTrue(micMessage.contains("前台"))
        assertTrue(micMessage.contains("start failed"))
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
