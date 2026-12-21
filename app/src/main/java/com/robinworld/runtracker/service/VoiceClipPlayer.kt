package com.robinworld.runtracker.service

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.HandlerThread
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class ClipPlaybackFileStep(
    val file: File? = null,
    val pauseMs: Long = 0L,
)

interface VoiceClipPlayer {
    fun playSteps(
        steps: List<ClipPlaybackFileStep>,
        utteranceId: String,
        listener: UtteranceListener,
    ): Boolean

    fun stop()
    fun shutdown()
}

object NoOpVoiceClipPlayer : VoiceClipPlayer {
    override fun playSteps(
        steps: List<ClipPlaybackFileStep>,
        utteranceId: String,
        listener: UtteranceListener,
    ): Boolean = false

    override fun stop() = Unit
    override fun shutdown() = Unit
}

/**
 * Plays pre-synthesized offline audio clip sequences and pauses sequentially using
 * Android [MediaPlayer] on a dedicated background [HandlerThread], guarded by a
 * monotonic [playGen] counter so stop()/shutdown()/superseding cues abort immediately.
 */
@Singleton
class AndroidVoiceClipPlayer @Inject constructor() : VoiceClipPlayer {
    private val lock = Any()
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null
    private var activePlayer: MediaPlayer? = null
    private var pendingPauseRunnable: Runnable? = null
    private var playGen: Long = 0L
    private var isShutdown: Boolean = false

    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private fun ensureHandler(): Handler? {
        synchronized(lock) {
            if (isShutdown) return null
            handler?.let { return it }
            val thread = HandlerThread("VoiceClipPlayer").apply { start() }
            val created = Handler(thread.looper)
            handlerThread = thread
            handler = created
            return created
        }
    }

    override fun playSteps(
        steps: List<ClipPlaybackFileStep>,
        utteranceId: String,
        listener: UtteranceListener,
    ): Boolean {
        val validSteps = steps.filter {
            (it.file != null && it.file.isFile && it.file.length() > 0L) || it.pauseMs > 0L
        }
        if (validSteps.none { it.file != null }) return false

        val bgHandler = ensureHandler() ?: return false
        val myGen: Long
        synchronized(lock) {
            if (isShutdown) return false
            playGen += 1L
            myGen = playGen
            cancelActiveLocked(bgHandler)
        }

        val posted = bgHandler.post {
            listener.onStart(utteranceId)
            playNextStep(bgHandler, validSteps, index = 0, myGen = myGen, utteranceId = utteranceId, listener = listener)
        }
        return posted
    }

    override fun stop() {
        val bgHandler: Handler?
        synchronized(lock) {
            playGen += 1L
            bgHandler = handler
            cancelActiveLocked(bgHandler)
        }
    }

    override fun shutdown() {
        val threadToQuit: HandlerThread?
        synchronized(lock) {
            if (isShutdown) return
            isShutdown = true
            playGen += 1L
            cancelActiveLocked(handler)
            threadToQuit = handlerThread
            handlerThread = null
            handler = null
        }
        threadToQuit?.quitSafely()
    }

    private fun playNextStep(
        bgHandler: Handler,
        steps: List<ClipPlaybackFileStep>,
        index: Int,
        myGen: Long,
        utteranceId: String,
        listener: UtteranceListener,
    ) {
        synchronized(lock) {
            if (isShutdown || playGen != myGen) return
        }

        if (index >= steps.size) {
            listener.onDone(utteranceId)
            return
        }

        val step = steps[index]
        val file = step.file
        if (file == null) {
            val runnable = Runnable {
                synchronized(lock) {
                    if (isShutdown || playGen != myGen) return@Runnable
                    pendingPauseRunnable = null
                }
                playNextStep(bgHandler, steps, index + 1, myGen, utteranceId, listener)
            }
            synchronized(lock) {
                if (isShutdown || playGen != myGen) return
                pendingPauseRunnable = runnable
            }
            bgHandler.postDelayed(runnable, step.pauseMs.coerceAtLeast(0L))
            return
        }

        val player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(audioAttributes)
                setDataSource(file.absolutePath)
                setOnCompletionListener { mp ->
                    releaseIfCurrent(mp, myGen)
                    playNextStep(bgHandler, steps, index + 1, myGen, utteranceId, listener)
                }
                setOnErrorListener { mp, _, _ ->
                    releaseIfCurrent(mp, myGen)
                    listener.onError(utteranceId)
                    true
                }
                prepare()
            }
        }.getOrNull()

        if (player == null) {
            listener.onError(utteranceId)
            return
        }

        val shouldStart = synchronized(lock) {
            if (isShutdown || playGen != myGen) {
                false
            } else {
                activePlayer = player
                true
            }
        }
        if (!shouldStart) {
            runCatching { player.release() }
            return
        }

        val started = runCatching {
            player.start()
            true
        }.getOrDefault(false)
        if (!started) {
            releaseIfCurrent(player, myGen)
            listener.onError(utteranceId)
        }
    }

    private fun releaseIfCurrent(mp: MediaPlayer, myGen: Long) {
        val toRelease = synchronized(lock) {
            if (playGen == myGen && activePlayer === mp) {
                activePlayer = null
            }
            mp
        }
        runCatching { toRelease.release() }
    }

    private fun cancelActiveLocked(bgHandler: Handler?) {
        pendingPauseRunnable?.let { runnable ->
            bgHandler?.removeCallbacks(runnable)
        }
        pendingPauseRunnable = null
        val player = activePlayer
        activePlayer = null
        if (player != null) {
            runCatching { player.setOnCompletionListener(null) }
            runCatching { player.setOnErrorListener(null) }
            runCatching { player.stop() }
            runCatching { player.release() }
        }
    }
}
