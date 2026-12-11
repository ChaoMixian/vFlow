// 文件: main/java/com/chaomixian/vflow/core/utils/VirtualDisplayManager.kt
package com.chaomixian.vflow.core.utils

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.chaomixian.vflow.core.logging.DebugLogger
import com.chaomixian.vflow.core.utils.VirtualDisplayManager.VirtualDisplaySession
import com.chaomixian.vflow.services.ShellManager
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 虚拟屏幕管理器 (Headless 模式)。
 * 使用 ImageReader 作为 Surface 接收端，配合 Shizuku 创建后台虚拟屏幕。
 */
object VirtualDisplayManager {
    data class VirtualDisplaySession(
        val displayId: Int,
        val width: Int,
        val height: Int,
        val imageReader: ImageReader
    )

    private val resources = HeadlessDisplayResources(
        createDisplay = { surface, width, height, dpi ->
            ShellManager.createVirtualDisplay(surface, width, height, dpi)
        },
        destroyDisplay = { displayId -> ShellManager.destroyVirtualDisplay(displayId) }
    )

    /** 启动无头虚拟屏幕。成功返回 displayId，失败返回 -1。 */
    suspend fun startHeadlessSession(width: Int = 1080, height: Int = 2400, densityDpi: Int = 400): Int =
        resources.startHeadlessSession(width, height, densityDpi)

    suspend fun release() = resources.release()

    fun getCurrentDisplayId(): Int = resources.getCurrentDisplayId()

    fun getCurrentSessionSize(): Pair<Int, Int>? = resources.getCurrentSessionSize()

    /** 直接从 ImageReader 获取最新一帧的 Bitmap。 */
    fun captureCurrentFrame(): Bitmap? = resources.captureCurrentFrame()
}

internal class HeadlessDisplayResources(
    private val createDisplay: suspend (Surface, Int, Int, Int) -> Int,
    private val destroyDisplay: suspend (Int) -> Unit
) {
    private companion object {
        const val TAG = "VirtualDisplayManager"
    }

    @Volatile
    private var currentSession: VirtualDisplaySession? = null
    private val mutex = Mutex()
    private var backgroundHandler: Handler? = null
    private var handlerThread: HandlerThread? = null

    /**
     * 启动一个无头虚拟屏幕会话。
     * @return 成功返回 displayId，失败返回 -1。
     */
    suspend fun startHeadlessSession(width: Int, height: Int, densityDpi: Int): Int {
        mutex.withLock {
            releaseLocked()

            var imageReader: ImageReader? = null
            var started = false
            var startFailure: Throwable? = null
            try {
                currentCoroutineContext().ensureActive()
                DebugLogger.i(TAG, "正在创建 ImageReader Surface ($width x $height)...")
                val thread = HandlerThread("VirtualDisplayReader")
                handlerThread = thread
                thread.start()
                backgroundHandler = Handler(thread.looper)

                imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
                val displayId = createDisplay(imageReader.surface, width, height, densityDpi)
                if (displayId <= 0) {
                    currentCoroutineContext().ensureActive()
                    DebugLogger.e(TAG, "虚拟屏幕创建失败 (Shell 返回 $displayId)")
                    return -1
                }

                currentSession = VirtualDisplaySession(displayId, width, height, imageReader)
                DebugLogger.i(TAG, "虚拟屏幕创建成功: ID $displayId")
                waitForFirstFrameLocked()
                currentCoroutineContext().ensureActive()
                started = true
                return displayId
            } catch (failure: Throwable) {
                startFailure = failure
                throw failure
            } finally {
                if (!started) {
                    try {
                        releaseLocked(imageReader)
                    } catch (cleanupFailure: Throwable) {
                        if (startFailure == null) throw cleanupFailure
                        if (startFailure !== cleanupFailure) startFailure.addSuppressed(cleanupFailure)
                        DebugLogger.e(TAG, "清理启动失败的虚拟屏幕时出错", cleanupFailure)
                    }
                }
            }
        }
    }

    private suspend fun waitForFirstFrameLocked(timeoutMs: Long = 1500L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val bitmap = captureCurrentFrame()
            if (bitmap != null) {
                bitmap.recycle()
                return
            }
            delay(100)
        }
        DebugLogger.w(TAG, "等待虚拟屏幕首帧超时，后续截图将继续重试")
    }

    /**
     * 释放当前会话。
     */
    suspend fun release() {
        mutex.withLock {
            releaseLocked()
        }
    }

    private suspend fun releaseLocked(imageReader: ImageReader? = currentSession?.imageReader) {
        val session = currentSession
        val thread = handlerThread
        currentSession = null
        handlerThread = null
        backgroundHandler = null

        try {
            if (session != null) {
                DebugLogger.i(TAG, "正在销毁虚拟屏幕 ID: ${session.displayId}")
                withContext(NonCancellable) { destroyDisplay(session.displayId) }
            }
        } finally {
            try {
                imageReader?.close()
            } catch (e: Exception) {
                DebugLogger.e(TAG, "关闭虚拟屏幕 ImageReader 失败", e)
            } finally {
                try {
                    thread?.quitSafely()
                } catch (e: Exception) {
                    DebugLogger.e(TAG, "停止虚拟屏幕读取线程失败", e)
                }
            }
        }
    }

    /**
     * 获取当前的 Display ID。
     */
    fun getCurrentDisplayId(): Int {
        return currentSession?.displayId ?: -1
    }

    fun getCurrentSessionSize(): Pair<Int, Int>? {
        val session = currentSession ?: return null
        return session.width to session.height
    }

    /**
     * 直接从 ImageReader 获取最新一帧的 Bitmap。
     * 这比 'screencap' 命令快得多，且不需要 root。
     */
    fun captureCurrentFrame(): Bitmap? {
        val session = currentSession ?: return null
        var bitmapToRecycle: Bitmap? = null

        try {
            val image = session.imageReader.acquireLatestImage() ?: return null
            val rowPadding: Int
            val bitmap = image.use {
                val plane = it.planes[0]
                val pixelStride = plane.pixelStride
                rowPadding = plane.rowStride - pixelStride * session.width
                val source = Bitmap.createBitmap(
                    session.width + rowPadding / pixelStride,
                    session.height,
                    Bitmap.Config.ARGB_8888
                )
                bitmapToRecycle = source
                source.copyPixelsFromBuffer(plane.buffer)
                source
            }

            val result = if (rowPadding == 0) {
                bitmap
            } else {
                Bitmap.createBitmap(bitmap, 0, 0, session.width, session.height)
            }
            if (result === bitmap) bitmapToRecycle = null
            return result
        } catch (e: Exception) {
            DebugLogger.e(TAG, "抓取屏幕帧失败", e)
            return null
        } finally {
            bitmapToRecycle?.recycle()
        }
    }
}
