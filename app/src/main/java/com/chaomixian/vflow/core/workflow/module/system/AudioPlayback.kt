package com.chaomixian.vflow.core.workflow.module.system

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal interface AudioPlayer {
    suspend fun prepare()
    fun start(onCompletion: () -> Unit, onError: () -> Unit)
    fun release()
}

internal class AudioPlayback(
    private val player: AudioPlayer,
    private val playbackDispatcher: CoroutineDispatcher,
    private val backgroundOwner: BackgroundAudioOwner
) {
    private val released = AtomicBoolean()

    suspend fun play(awaitComplete: Boolean, onStarted: suspend () -> Unit) {
        var transferred = false
        try {
            player.prepare()

            val completion = if (awaitComplete) CompletableDeferred<Unit>() else null
            withContext(playbackDispatcher) {
                if (completion != null) {
                    start { completion.complete(Unit) }
                } else {
                    backgroundOwner.start(this@AudioPlayback)
                    transferred = true
                }
            }
            onStarted()
            currentCoroutineContext().ensureActive()
            completion?.await()
        } catch (e: Exception) {
            // A failed progress update still aborts playback. Workflow cancellation leaves it detached.
            if (transferred && e !is CancellationException) {
                withContext(NonCancellable + playbackDispatcher) {
                    backgroundOwner.release(this@AudioPlayback)
                }
            }
            throw e
        } finally {
            if (!transferred) {
                withContext(NonCancellable + playbackDispatcher) { release() }
            }
        }
    }

    fun start(onFinished: () -> Unit) = player.start(onFinished, onFinished)

    fun release() {
        if (released.compareAndSet(false, true)) player.release()
    }
}

/** Keeps detached playbacks alive until their terminal callback, independently of workflow jobs. */
internal class BackgroundAudioOwner {
    private val activePlaybacks = ConcurrentHashMap.newKeySet<AudioPlayback>()

    fun start(playback: AudioPlayback) {
        activePlaybacks.add(playback)
        try {
            playback.start { release(playback) }
        } catch (e: Throwable) {
            activePlaybacks.remove(playback)
            throw e
        }
    }

    fun release(playback: AudioPlayback) {
        if (activePlaybacks.remove(playback)) playback.release()
    }
}
