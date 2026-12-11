package com.chaomixian.vflow.core.utils

import android.graphics.Bitmap
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.MockedConstruction
import org.mockito.MockedStatic
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockConstruction
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class VirtualDisplayManagerTest {
    @Test
    fun copyFailureClosesImageAndNextCaptureSucceeds() = withDisplay { display ->
        val failed = frame()
        val recovery = frame()
        `when`(reader.acquireLatestImage()).thenReturn(failed, recovery)
        doThrow(IllegalStateException("copy failed")).doNothing()
            .`when`(source).copyPixelsFromBuffer(any())

        assertNull(display.captureCurrentFrame())
        verify(failed).close()
        verify(source).recycle()
        assertSame(cropped, display.captureCurrentFrame())
        verify(recovery).close()
        verify(source, times(2)).recycle()
    }

    @Test
    fun cropFailureClosesImageAndNextCaptureSucceeds() = withDisplay { display ->
        val failed = frame()
        val recovery = frame()
        `when`(reader.acquireLatestImage()).thenReturn(failed, recovery)
        bitmaps.`when`<Bitmap> { Bitmap.createBitmap(source, 0, 0, WIDTH, HEIGHT) }
            .thenThrow(IllegalArgumentException("crop failed")).thenReturn(cropped)

        assertNull(display.captureCurrentFrame())
        verify(failed).close()
        verify(source).recycle()
        assertSame(cropped, display.captureCurrentFrame())
        verify(recovery).close()
    }

    @Test
    fun cropsPaddedRowsToSessionSize() = withDisplay { display ->
        val image = frame()
        `when`(reader.acquireLatestImage()).thenReturn(image)

        val result = checkNotNull(display.captureCurrentFrame())

        assertEquals(WIDTH, result.width)
        assertEquals(HEIGHT, result.height)
        bitmaps.verify { Bitmap.createBitmap(WIDTH + 1, HEIGHT, Bitmap.Config.ARGB_8888) }
        bitmaps.verify { Bitmap.createBitmap(source, 0, 0, WIDTH, HEIGHT) }
        val buffer = image.planes[0].buffer
        verify(source).copyPixelsFromBuffer(buffer)
        verify(source).recycle()
        verify(image).close()
    }

    @Test
    fun shellCreationFailureClosesReaderAndStopsThread() = withBackend {
        val display = HeadlessDisplayResources({ _, _, _, _ -> -1 }, { error("no display to destroy") })

        assertEquals(-1, runBlocking { display.startHeadlessSession(WIDTH, HEIGHT, DPI) })

        verify(reader).close()
        verify(threads.constructed().single()).quitSafely()
        assertEquals(-1, display.getCurrentDisplayId())
    }

    @Test
    fun shellCreationExceptionRetainsCauseAndClosesResources() = withBackend {
        val failure = IllegalStateException("create failed")
        val display = HeadlessDisplayResources({ _, _, _, _ -> throw failure }, {})

        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            runBlocking { display.startHeadlessSession(WIDTH, HEIGHT, DPI) }
        })

        verify(reader).close()
        verify(threads.constructed().single()).quitSafely()
        assertEquals(-1, display.getCurrentDisplayId())
    }

    @Test
    fun destroyExceptionClosesResourcesAndAllowsRestart() {
        val failure = IllegalStateException("destroy failed")
        val destroyed = mutableListOf<Int>()
        withDisplay(destroyDisplay = { id ->
            destroyed.add(id)
            if (destroyed.size == 1) throw failure
        }) { display ->
            val thrown = assertThrows(IllegalStateException::class.java) {
                runBlocking { display.release() }
            }
            assertEquals(failure.message, thrown.message)
            assertSame(failure, thrown.cause ?: thrown)

            verify(reader).close()
            verify(threads.constructed().single()).quitSafely()
            assertEquals(-1, display.getCurrentDisplayId())
            assertNull(display.getCurrentSessionSize())
            assertNull(display.captureCurrentFrame())
            display.release()
            assertEquals(listOf(DISPLAY_ID), destroyed)

            val nextReader = mock(ImageReader::class.java)
            `when`(nextReader.surface).thenReturn(surface)
            val nextFrame = frame()
            `when`(nextReader.acquireLatestImage()).thenReturn(nextFrame)
            readers.`when`<ImageReader> { ImageReader.newInstance(WIDTH, HEIGHT, FORMAT, 2) }
                .thenReturn(nextReader)
            assertEquals(DISPLAY_ID, display.startHeadlessSession(WIDTH, HEIGHT, DPI))
            display.release()
            verify(nextReader).close()
            verify(threads.constructed()[1]).quitSafely()
            assertEquals(listOf(DISPLAY_ID, DISPLAY_ID), destroyed)
        }
    }

    @Test
    fun cancellationDuringShellCreationClosesResources() = withBackend {
        val creating = CompletableDeferred<Unit>()
        val display = HeadlessDisplayResources({ _, _, _, _ ->
            creating.complete(Unit)
            awaitCancellation()
        }, { error("no display to destroy") })

        runBlocking {
            val start = launch { display.startHeadlessSession(WIDTH, HEIGHT, DPI) }
            creating.await()
            start.cancelAndJoin()
        }

        verify(reader).close()
        verify(threads.constructed().single()).quitSafely()
        assertEquals(-1, display.getCurrentDisplayId())
    }

    @Test
    fun cancellationWhileWaitingForFirstFrameDestroysDisplayAndClosesResources() = withBackend {
        val acquiring = CompletableDeferred<Unit>()
        `when`(reader.acquireLatestImage()).thenAnswer {
            acquiring.complete(Unit)
            null
        }
        val destroyed = mutableListOf<Int>()
        val display = HeadlessDisplayResources({ _, _, _, _ -> DISPLAY_ID }, { id ->
            // The destroy operation may suspend while reconnecting to Shell.
            yield()
            destroyed.add(id)
        })

        runBlocking {
            val start = launch { display.startHeadlessSession(WIDTH, HEIGHT, DPI) }
            acquiring.await()
            start.cancelAndJoin()
        }

        assertEquals(listOf(DISPLAY_ID), destroyed)
        verify(reader).close()
        verify(threads.constructed().single()).quitSafely()
        assertEquals(-1, display.getCurrentDisplayId())
    }

    private fun withDisplay(
        destroyDisplay: suspend (Int) -> Unit = {},
        test: suspend Fixture.(HeadlessDisplayResources) -> Unit
    ) = withBackend {
        val display = HeadlessDisplayResources({ _, _, _, _ -> DISPLAY_ID }, destroyDisplay)
        runBlocking {
            assertEquals(DISPLAY_ID, display.startHeadlessSession(WIDTH, HEIGHT, DPI))
            test(display)
        }
    }

    private fun withBackend(test: Fixture.() -> Unit) {
        mockStatic(ImageReader::class.java).use { readers ->
            mockConstruction(HandlerThread::class.java).use { threads ->
                mockConstruction(Handler::class.java).use {
                    mockStatic(Bitmap::class.java).use { bitmaps ->
                        Fixture(readers, threads, bitmaps).test()
                    }
                }
            }
        }
    }

    private class Fixture(
        val readers: MockedStatic<ImageReader>,
        val threads: MockedConstruction<HandlerThread>,
        val bitmaps: MockedStatic<Bitmap>
    ) {
        val reader: ImageReader = mock(ImageReader::class.java)
        val surface: Surface = mock(Surface::class.java)
        val source: Bitmap = mock(Bitmap::class.java)
        val cropped: Bitmap = mock(Bitmap::class.java)
        private val firstFrame: Bitmap = mock(Bitmap::class.java)

        init {
            readers.`when`<ImageReader> { ImageReader.newInstance(WIDTH, HEIGHT, FORMAT, 2) }
                .thenReturn(reader)
            `when`(reader.surface).thenReturn(surface)
            val image = frame(padding = 0)
            `when`(reader.acquireLatestImage()).thenReturn(image)
            bitmaps.`when`<Bitmap> { Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888) }
                .thenReturn(firstFrame)
            bitmaps.`when`<Bitmap> { Bitmap.createBitmap(WIDTH + 1, HEIGHT, Bitmap.Config.ARGB_8888) }
                .thenReturn(source)
            bitmaps.`when`<Bitmap> { Bitmap.createBitmap(source, 0, 0, WIDTH, HEIGHT) }
                .thenReturn(cropped)
            `when`(cropped.width).thenReturn(WIDTH)
            `when`(cropped.height).thenReturn(HEIGHT)
        }
    }

    private companion object {
        const val WIDTH = 17
        const val HEIGHT = 23
        const val DPI = 120
        const val DISPLAY_ID = 42
        const val FORMAT = android.graphics.PixelFormat.RGBA_8888

        fun frame(padding: Int = 4): Image {
            val plane = mock(Image.Plane::class.java)
            `when`(plane.pixelStride).thenReturn(4)
            `when`(plane.rowStride).thenReturn(WIDTH * 4 + padding)
            `when`(plane.buffer).thenReturn(ByteBuffer.allocate((WIDTH * 4 + padding) * HEIGHT))
            val image = mock(Image::class.java)
            `when`(image.planes).thenReturn(arrayOf(plane))
            return image
        }
    }
}
