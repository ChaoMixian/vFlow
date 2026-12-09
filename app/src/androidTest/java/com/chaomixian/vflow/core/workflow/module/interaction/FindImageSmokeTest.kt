package com.chaomixian.vflow.core.workflow.module.interaction

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaomixian.vflow.core.execution.ExecutionContext
import com.chaomixian.vflow.core.execution.ExecutionServices
import com.chaomixian.vflow.core.module.ExecutionResult
import com.chaomixian.vflow.core.opencv.OpenCVManager
import com.chaomixian.vflow.core.types.basic.VNumber
import com.chaomixian.vflow.core.types.basic.VString
import com.chaomixian.vflow.core.types.complex.VCoordinate
import com.chaomixian.vflow.core.types.complex.VImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.Stack

/**
 * On-device smoke test for the real FindImage module and matcher.
 *
 * JVM tests inject a fake backend, so this is the only coverage for the native
 * OpenCV path and the legacy fallback with real Bitmaps.
 */
@RunWith(AndroidJUnit4::class)
class FindImageSmokeTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun findImageSucceedsAndFailsWithRealBackend() = runBlocking {
        val openCvReady = OpenCVManager.initialize(context)
        Log.i(TAG, "OpenCV initialized: $openCvReady")

        assertSuccessAndFailure()
    }

    @Test
    fun legacyFallbackSucceedsWithRealBitmaps() = runBlocking {
        val field = OpenCVManager::class.java.getDeclaredField("isInitialized")
        field.isAccessible = true
        val previous = field.getBoolean(null)
        try {
            field.setBoolean(null, false)
            Log.i(TAG, "Forced legacy matcher: OpenCV disabled")
            assertSuccessAndFailure()
        } finally {
            field.setBoolean(null, previous)
        }
    }

    private suspend fun assertSuccessAndFailure() {
        val template = patternBitmap(TEMPLATE_WIDTH, TEMPLATE_HEIGHT)
        val screenshot = Bitmap.createBitmap(SOURCE_WIDTH, SOURCE_HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            Canvas(screenshot).apply {
                drawColor(Color.WHITE)
                drawBitmap(template, TEMPLATE_X.toFloat(), TEMPLATE_Y.toFloat(), null)
            }

            val success = moduleExecute(template, screenshot).asSuccess()
            val first = success.outputs["first_result"] as VCoordinate
            assertEquals(TEMPLATE_X + TEMPLATE_WIDTH / 2, first.x)
            assertEquals(TEMPLATE_Y + TEMPLATE_HEIGHT / 2, first.y)
            assertTrue((success.outputs["count"] as VNumber).raw.toDouble() > 0.0)
            Log.i(TAG, "Matched at (${first.x}, ${first.y})")

            val absent = patternBitmap(TEMPLATE_WIDTH, TEMPLATE_HEIGHT, invert = true)
            try {
                val failure = moduleExecute(absent, screenshot)
                assertTrue("Expected no-match failure, got $failure", failure is ExecutionResult.Failure)
                assertEquals("未找到图片", (failure as ExecutionResult.Failure).errorTitle)
                Log.i(TAG, "No-match failure confirmed")
            } finally {
                absent.recycle()
            }
        } finally {
            template.recycle()
            screenshot.recycle()
        }
    }

    private suspend fun moduleExecute(template: Bitmap, screenshot: Bitmap): ExecutionResult {
        val progress = mutableListOf<String>()
        val result = FindImageModule().execute(executionContext(template, screenshot)) {
            progress.add(it.message)
            Log.i(TAG, "progress: ${it.message}")
        }
        Log.i(TAG, "result: $result")
        return result
    }

    private fun executionContext(template: Bitmap, screenshot: Bitmap) = ExecutionContext(
        applicationContext = context,
        variables = mutableMapOf(
            "template_uri" to VString(encode(template)),
            "threshold" to VString("threshold_90")
        ),
        magicVariables = mutableMapOf(),
        services = ExecutionServices(),
        allSteps = emptyList(),
        currentStepIndex = 0,
        stepOutputs = mutableMapOf(),
        loopStack = Stack(),
        namedVariables = mutableMapOf("screenshot_uri" to VImage(encode(screenshot))),
        workDir = context.cacheDir
    )

    private fun encode(bitmap: Bitmap): String {
        val bytes = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
        return "data:image/png;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
    }

    private fun patternBitmap(width: Int, height: Int, invert: Boolean = false): Bitmap {
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = (x * 37 + y * 11) % 256
                val g = (x * 17 + y * 31) % 256
                val b = (x * 7 + y * 53) % 256
                pixels[y * width + x] =
                    if (invert) Color.rgb(255 - r, 255 - g, 255 - b) else Color.rgb(r, g, b)
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun ExecutionResult.asSuccess(): ExecutionResult.Success =
        this as? ExecutionResult.Success ?: throw AssertionError("Expected success, got $this")

    companion object {
        private const val TAG = "FindImageSmoke"
        private const val SOURCE_WIDTH = 240
        private const val SOURCE_HEIGHT = 180
        private const val TEMPLATE_WIDTH = 32
        private const val TEMPLATE_HEIGHT = 24
        private const val TEMPLATE_X = 60
        // The legacy matcher only refines candidates found on its step grid.
        private const val TEMPLATE_Y = 42
    }
}
