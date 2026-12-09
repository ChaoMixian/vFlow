package com.chaomixian.vflow.core.workflow.module.system

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AudioPlaybackTest {
    @Test
    fun `cancellation during preparation releases the player without starting it`() = runBlocking {
        withTimeout(5_000) {
            val preparing = CompletableDeferred<Unit>()
            val player = FakeAudioPlayer(prepareBlock = {
                preparing.complete(Unit)
                awaitCancellation()
            })

            val workflow = launch { playback(player).play(awaitComplete = true) {} }
            preparing.await()
            workflow.cancelAndJoin()

            assertFalse(player.started.isCompleted)
            assertEquals(1, player.releases.get())
        }
    }

    @Test
    fun `cancellation after starting and before waiting releases the player`() = runBlocking {
        withTimeout(5_000) {
            val reportingProgress = CompletableDeferred<Unit>()
            val player = FakeAudioPlayer()
            val workflow = launch {
                playback(player).play(awaitComplete = true) {
                    reportingProgress.complete(Unit)
                    awaitCancellation()
                }
            }
            reportingProgress.await()
            workflow.cancelAndJoin()

            assertTrue(player.started.isCompleted)
            assertEquals(1, player.releases.get())
        }
    }

    @Test
    fun `cancellation while awaiting playback releases the player`() = runBlocking {
        withTimeout(5_000) {
            val player = FakeAudioPlayer()
            val workflow = launch { playback(player).play(awaitComplete = true) {} }
            player.started.await()
            assertFalse(workflow.isCompleted)

            workflow.cancelAndJoin()
            player.complete()

            assertEquals(1, player.releases.get())
        }
    }

    @Test
    fun `waiting playback finishes after completion and releases once`() = runBlocking {
        withTimeout(5_000) {
            val player = FakeAudioPlayer()
            val workflow = launch { playback(player).play(awaitComplete = true) {} }
            player.started.await()
            assertFalse(workflow.isCompleted)
            assertEquals(0, player.releases.get())

            player.complete()
            workflow.join()

            assertFalse(workflow.isCancelled)
            assertEquals(1, player.releases.get())
        }
    }

    @Test
    fun `completion during start is retained for the wait`() = runBlocking {
        withTimeout(5_000) {
            val player = FakeAudioPlayer(startBlock = { it.complete() })

            playback(player).play(awaitComplete = true) {}

            assertEquals(1, player.releases.get())
        }
    }

    @Test
    fun `waiting playback ends on a runtime error and ignores a later completion`() = runBlocking {
        withTimeout(5_000) {
            val player = FakeAudioPlayer()
            val workflow = launch { playback(player).play(awaitComplete = true) {} }
            player.started.await()

            player.fail()
            player.complete()
            workflow.join()

            assertFalse(workflow.isCancelled)
            assertEquals(1, player.releases.get())
        }
    }

    @Test
    fun `non-waiting playback survives cancellation after handoff`() = runBlocking {
        withTimeout(5_000) {
            val reportingProgress = CompletableDeferred<Unit>()
            val player = FakeAudioPlayer()
            val workflow = launch {
                playback(player).play(awaitComplete = false) {
                    reportingProgress.complete(Unit)
                    awaitCancellation()
                }
            }
            reportingProgress.await()
            workflow.cancelAndJoin()

            assertEquals(0, player.releases.get())
            player.complete()
            assertEquals(1, player.releases.get())
        }
    }

    @Test
    fun `non-waiting playback releases only once when error and completion race`() = runBlocking {
        withTimeout(5_000) {
            val player = FakeAudioPlayer()
            playback(player).play(awaitComplete = false) {}
            assertEquals(0, player.releases.get())

            val barrier = CyclicBarrier(2)
            val error = async(Dispatchers.Default) {
                barrier.await(3, TimeUnit.SECONDS)
                player.fail()
            }
            val completion = async(Dispatchers.Default) {
                barrier.await(3, TimeUnit.SECONDS)
                player.complete()
            }
            error.await()
            completion.await()

            assertEquals(1, player.releases.get())
        }
    }

    @Test
    fun `failed start releases a non-waiting player even if an error callback already ran`() = runBlocking {
        val failure = IllegalStateException("start failed")
        val player = FakeAudioPlayer(startBlock = {
            it.fail()
            throw failure
        })

        val result = runCatching { playback(player).play(awaitComplete = false) {} }

        assertEquals(failure, result.exceptionOrNull())
        assertEquals(1, player.releases.get())
    }

    @Test
    fun `failed progress update aborts non-waiting playback`() = runBlocking {
        val failure = IllegalStateException("progress update failed")
        val player = FakeAudioPlayer()

        val result = runCatching {
            playback(player).play(awaitComplete = false) { throw failure }
        }
        player.complete()

        assertEquals(failure, result.exceptionOrNull())
        assertEquals(1, player.releases.get())
    }

    @Test
    fun `releasing a playback twice releases the underlying player once`() {
        val player = FakeAudioPlayer()
        val playback = playback(player)

        playback.release()
        playback.release()

        assertEquals(1, player.releases.get())
    }

    private fun playback(player: AudioPlayer) = AudioPlayback(player, Dispatchers.Unconfined, BackgroundAudioOwner())

    private class FakeAudioPlayer(
        private val prepareBlock: suspend () -> Unit = {},
        private val startBlock: (FakeAudioPlayer) -> Unit = {}
    ) : AudioPlayer {
        val started = CompletableDeferred<Unit>()
        val releases = AtomicInteger()
        private lateinit var onCompletion: () -> Unit
        private lateinit var onError: () -> Unit

        override suspend fun prepare() = prepareBlock()

        override fun start(onCompletion: () -> Unit, onError: () -> Unit) {
            this.onCompletion = onCompletion
            this.onError = onError
            startBlock(this)
            started.complete(Unit)
        }

        override fun release() {
            releases.incrementAndGet()
        }

        fun complete() = onCompletion()

        fun fail() = onError()
    }
}
