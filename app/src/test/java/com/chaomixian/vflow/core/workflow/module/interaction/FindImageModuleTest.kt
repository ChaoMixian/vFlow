package com.chaomixian.vflow.core.workflow.module.interaction

import android.content.Context
import android.content.ContextWrapper
import com.chaomixian.vflow.core.execution.ExecutionContext
import com.chaomixian.vflow.core.execution.ExecutionServices
import com.chaomixian.vflow.core.module.ExecutionResult
import com.chaomixian.vflow.core.types.VObject
import com.chaomixian.vflow.core.types.basic.VNull
import com.chaomixian.vflow.core.types.basic.VNumber
import com.chaomixian.vflow.core.types.basic.VString
import com.chaomixian.vflow.core.types.complex.VCoordinate
import com.chaomixian.vflow.core.types.complex.VImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Stack
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class FindImageModuleTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val backend = FakeBackend()
    private val module = FindImageModule(backend)

    @Test
    fun `template decode failure returns failure without allocating resources`() = runBlocking {
        backend.decodeTemplate = false

        assertEquals(
            ExecutionResult.Failure("加载失败", "无法加载模板图片。"),
            module.execute(context()) {}
        )
        assertTrue(backend.images.isEmpty())
        assertTrue(backend.captures.isEmpty())
    }

    @Test
    fun `progress failures before screen load recycle the template and keep no artifacts`() = runBlocking {
        val failure = IllegalStateException("progress failed")

        val captureContext = context()
        val captureFailure = runCatching {
            module.execute(captureContext) {
                if (it.message == "正在截取屏幕...") throw failure
            }
        }.exceptionOrNull()
        assertSame(failure, captureFailure)
        assertEquals(listOf(1), backend.images.map { it.recycles })
        assertTrue(backend.captures.isEmpty())

        val externalContext = context("external-screenshot")
        val externalFailure = runCatching {
            module.execute(externalContext) {
                if (it.message == "正在使用外部截图...") throw failure
            }
        }.exceptionOrNull()
        assertSame(failure, externalFailure)
        assertEquals(listOf(1, 1), backend.images.map { it.recycles })
    }

    @Test
    fun `capture exception deletes the temporary file and recycles the template`() = runBlocking {
        val failure = IllegalStateException("capture failed")
        backend.onCapture = { throw failure }

        val thrown = runCatching { module.execute(context()) {} }.exceptionOrNull()
        assertSame(failure, thrown)
        assertEquals(1, backend.images.single().recycles)
        assertFalse(backend.captures.single().exists())

        backend.onCapture = {}
        assertSuccessfulMatch(context())
    }

    @Test
    fun `external screenshot decode failure releases template and preserves caller file`() = runBlocking {
        val screenshot = temp.newFile()
        val context = context(screenshot.toURI().toString())
        backend.decodeScreenshot = false

        assertEquals(
            ExecutionResult.Failure("加载失败", "无法加载外部截图。"),
            module.execute(context) {}
        )
        assertEquals(1, backend.images.single().recycles)
        assertTrue(screenshot.exists())

        backend.decodeScreenshot = true
        assertSuccessfulMatch(context)
        assertTrue(screenshot.exists())
    }

    @Test
    fun `capture and captured screenshot decode failures delete their temporary files`() = runBlocking {
        val context = context()

        backend.captureResult = false
        assertEquals(
            ExecutionResult.Failure("截图失败", "无法截取屏幕，请检查 Shizuku 或 Root 权限。"),
            module.execute(context) {}
        )
        assertFalse(backend.captures.single().exists())

        backend.captureResult = true
        backend.decodeScreenshot = false
        assertEquals(
            ExecutionResult.Failure("加载失败", "无法加载截图。"),
            module.execute(context) {}
        )
        assertFalse(backend.captures.last().exists())

        backend.decodeScreenshot = true
        assertSuccessfulMatch(context)
        assertTrue(backend.captures.none(File::exists))
    }

    @Test
    fun `cancellation inside screen capture cleans up a partially written screenshot`() = runBlocking {
        withTimeout(5_000) {
            val context = context()
            val capturing = CompletableDeferred<Unit>()
            backend.onCapture = {
                capturing.complete(Unit)
                awaitCancellation()
            }

            val execution = launch { module.execute(context) {} }
            capturing.await()
            assertTrue(backend.captures.single().exists())
            execution.cancelAndJoin()

            assertEquals(1, backend.images.single().recycles)
            assertFalse(backend.captures.single().exists())
            backend.onCapture = {}
            assertSuccessfulMatch(context)
        }
    }

    @Test
    fun `cancellation during matching progress recycles both bitmaps before retry`() = runBlocking {
        withTimeout(5_000) {
            val context = context("external-screenshot")
            val matchingProgress = CompletableDeferred<Unit>()
            val execution = launch {
                module.execute(context) {
                    if (it.message.startsWith("正在进行图片匹配")) {
                        matchingProgress.complete(Unit)
                        awaitCancellation()
                    }
                }
            }
            matchingProgress.await()
            assertEquals(listOf(0, 0), backend.images.map { it.recycles })
            execution.cancelAndJoin()

            assertEquals(listOf(1, 1), backend.images.map { it.recycles })
            assertSuccessfulMatch(context)
        }
    }

    @Test
    fun `cancellation keeps bitmaps alive until the running matcher is finished`() = runBlocking {
        withTimeout(5_000) {
            val context = context("external-screenshot")
            val matching = CompletableDeferred<Unit>()
            val finishMatching = CountDownLatch(1)
            backend.onMatch = {
                matching.complete(Unit)
                check(finishMatching.await(5, TimeUnit.SECONDS))
                assertEquals(listOf(0, 0), backend.images.map { it.recycles })
                MATCHES
            }

            val execution = launch { module.execute(context) {} }
            try {
                matching.await()
                execution.cancel()
            } finally {
                finishMatching.countDown()
            }
            execution.join()

            assertTrue(execution.isCancelled)
            assertEquals(listOf(1, 1), backend.images.map { it.recycles })
            backend.onMatch = { MATCHES }
            assertSuccessfulMatch(context)
        }
    }

    @Test
    fun `progress and matcher exceptions propagate and both bitmaps are recycled`() = runBlocking {
        val context = context("external-screenshot")
        val failure = IllegalStateException("Injected failure")

        val progressFailure = runCatching {
            module.execute(context) {
                if (it.message.startsWith("正在进行图片匹配")) throw failure
            }
        }.exceptionOrNull()
        assertSame(failure, progressFailure)
        assertEquals(listOf(1, 1), backend.images.map { it.recycles })

        backend.onMatch = { throw failure }
        val matchFailure = runCatching { module.execute(context) {} }.exceptionOrNull()
        assertEquals(failure::class.java, matchFailure?.javaClass)
        assertEquals(failure.message, matchFailure?.message)
        assertEquals(listOf(1, 1, 1, 1), backend.images.map { it.recycles })

        backend.onMatch = { MATCHES }
        assertSuccessfulMatch(context)
    }

    @Test
    fun `no matches preserve partial outputs and recycle both bitmaps`() = runBlocking {
        backend.onMatch = { emptyList() }

        assertEquals(
            ExecutionResult.Failure(
                "未找到图片",
                "在屏幕上未找到与模板图片匹配的区域。相似度要求: 70%。请检查模板图片是否正确，或降低相似度要求。",
                mapOf("count" to VNumber(0.0), "all_results" to emptyList<Any>(), "first_result" to VNull)
            ),
            module.execute(context("external-screenshot")) {}
        )
        assertEquals(listOf(1, 1), backend.images.map { it.recycles })
    }

    @Test
    fun `progress failure after a successful match propagates after both bitmaps are released`() = runBlocking {
        val failure = IllegalStateException("final progress failed")

        val thrown = runCatching {
            module.execute(context("external-screenshot")) {
                if (it.message.startsWith("找到 ")) throw failure
            }
        }.exceptionOrNull()

        assertSame(failure, thrown)
        assertEquals(listOf(1, 1), backend.images.map { it.recycles })
    }

    private suspend fun assertSuccessfulMatch(context: ExecutionContext) {
        val progress = mutableListOf<String>()
        val result = module.execute(context) { progress.add(it.message) }

        assertEquals(
            ExecutionResult.Success(
                mapOf(
                    "count" to VNumber(2.0),
                    "all_results" to listOf(VCoordinate(13, 24), VCoordinate(33, 44)),
                    "first_result" to VCoordinate(13, 24)
                )
            ),
            result
        )
        assertEquals(
            listOf(
                "正在加载模板图片...",
                if (context.getVariableAsImage("screenshot_uri") != null) "正在使用外部截图..." else "正在截取屏幕...",
                "正在进行图片匹配 (模板: 6x8)...",
                "找到 2 个匹配，最相似坐标: (13, 24)，相似度: 87%"
            ),
            progress
        )
        assertEquals(0.30, backend.lastThreshold, 0.0)
        assertTrue(backend.images.all { it.recycles == 1 })
    }

    private fun context(screenshot: String? = null) = ExecutionContext(
        applicationContext = ContextWrapper(null),
        variables = mutableMapOf("template_uri" to VString("template"), "threshold" to VString("70% (宽松)")),
        magicVariables = mutableMapOf(),
        services = ExecutionServices(),
        allSteps = emptyList(),
        currentStepIndex = 0,
        stepOutputs = mutableMapOf(),
        loopStack = Stack(),
        namedVariables = mutableMapOf<String, VObject>().apply {
            if (screenshot != null) put("screenshot_uri", VImage(screenshot))
        },
        workDir = temp.newFolder()
    )

    private class FakeBackend : FindImageModule.ImageBackend {
        val images = mutableListOf<FakeBitmap>()
        val captures = mutableListOf<File>()
        var decodeTemplate = true
        var decodeScreenshot = true
        var captureResult = true
        var onCapture: suspend () -> Unit = {}
        var onMatch: () -> List<MatchResult> = { MATCHES }
        var lastThreshold = Double.NaN

        override fun loadBitmap(context: Context, dataString: String): FakeBitmap? {
            if (dataString == "template") {
                if (!decodeTemplate) return null
                return FakeBitmap(width = 6, height = 8).also(images::add)
            }
            if (!decodeScreenshot) return null
            return FakeBitmap(width = 100, height = 100).also(images::add)
        }

        override suspend fun captureScreen(context: Context, file: File): Boolean {
            captures.add(file)
            file.writeText("screenshot")
            onCapture()
            return captureResult
        }

        override fun findAll(
            source: FindImageModule.MatchBitmap,
            template: FindImageModule.MatchBitmap,
            maxDiffPercent: Double
        ): List<MatchResult> {
            assertEquals(0, (source as FakeBitmap).recycles)
            assertEquals(0, (template as FakeBitmap).recycles)
            lastThreshold = maxDiffPercent
            return onMatch()
        }
    }

    private class FakeBitmap(override val width: Int, override val height: Int) : FindImageModule.MatchBitmap {
        var recycles = 0

        override fun close() {
            recycles++
        }
    }

    companion object {
        private val MATCHES = listOf(MatchResult(30, 40, 6, 8, 0.25), MatchResult(10, 20, 6, 8, 0.125))
    }
}
