package com.robinworld.runtracker.service

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.os.Handler
import android.os.HandlerThread
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.audio.CueVolumePolicy
import com.robinworld.runtracker.domain.audio.ResolvedCueAudioGain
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
        cueVolume: Float = UserSettings.DEFAULT_CUE_VOLUME,
    ): Boolean

    fun stop()
    fun shutdown()
}

object NoOpVoiceClipPlayer : VoiceClipPlayer {
    override fun playSteps(
        steps: List<ClipPlaybackFileStep>,
        utteranceId: String,
        listener: UtteranceListener,
        cueVolume: Float,
    ): Boolean = false

    override fun stop() = Unit
    override fun shutdown() = Unit
}

internal interface CueLoudnessBoost {
    fun setTargetGain(gainMb: Int)
    var enabled: Boolean
    fun release()
}

internal class AndroidCueLoudnessBoost(sessionId: Int) : CueLoudnessBoost {
    private val delegate = LoudnessEnhancer(sessionId)

    override fun setTargetGain(gainMb: Int) {
        delegate.setTargetGain(gainMb)
    }

    override var enabled: Boolean
        get() = delegate.enabled
        set(value) {
            delegate.enabled = value
        }

    override fun release() {
        delegate.release()
    }
}

internal interface ClipMediaPlayer {
    val audioSessionId: Int
    fun setAudioAttributes(attributes: AudioAttributes)
    fun setDataSource(path: String)
    fun setVolume(leftVolume: Float, rightVolume: Float)
    fun setOnCompletionListener(listener: ((ClipMediaPlayer) -> Unit)?)
    fun setOnErrorListener(listener: ((ClipMediaPlayer, Int, Int) -> Boolean)?)
    fun prepare()
    fun start()
    fun stop()
    fun release()
}

internal class AndroidClipMediaPlayer : ClipMediaPlayer {
    private val delegate = MediaPlayer()

    override val audioSessionId: Int
        get() = delegate.audioSessionId

    override fun setAudioAttributes(attributes: AudioAttributes) {
        delegate.setAudioAttributes(attributes)
    }

    override fun setDataSource(path: String) {
        delegate.setDataSource(path)
    }

    override fun setVolume(leftVolume: Float, rightVolume: Float) {
        delegate.setVolume(leftVolume, rightVolume)
    }

    override fun setOnCompletionListener(listener: ((ClipMediaPlayer) -> Unit)?) {
        if (listener == null) {
            delegate.setOnCompletionListener(null)
        } else {
            delegate.setOnCompletionListener { listener(this) }
        }
    }

    override fun setOnErrorListener(listener: ((ClipMediaPlayer, Int, Int) -> Boolean)?) {
        if (listener == null) {
            delegate.setOnErrorListener(null)
        } else {
            delegate.setOnErrorListener { _, what, extra -> listener(this, what, extra) }
        }
    }

    override fun prepare() {
        delegate.prepare()
    }

    override fun start() {
        delegate.start()
    }

    override fun stop() {
        delegate.stop()
    }

    override fun release() {
        delegate.release()
    }
}

/**
 * Plays pre-synthesized offline audio clip sequences and pauses sequentially using
 * Android [MediaPlayer] on a dedicated background [HandlerThread], guarded by a
 * monotonic [playGen] counter so stop()/shutdown()/superseding cues abort immediately.
 */
@Singleton
class AndroidVoiceClipPlayer @Inject constructor() : VoiceClipPlayer {
    internal var mediaPlayerFactory: () -> ClipMediaPlayer = { AndroidClipMediaPlayer() }
    internal var loudnessBoostFactory: (Int) -> CueLoudnessBoost = { sessionId ->
        AndroidCueLoudnessBoost(sessionId)
    }

    private val lock = Any()
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null
    private var activePlayer: ClipMediaPlayer? = null
    private var activeEnhancer: CueLoudnessBoost? = null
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
        cueVolume: Float,
    ): Boolean {
        val validSteps = steps.filter {
            (it.file != null && it.file.isFile && it.file.length() > 0L) || it.pauseMs > 0L
        }
        if (validSteps.none { it.file != null }) return false
        val gain = CueVolumePolicy.resolve(cueVolume)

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
            playNextStep(
                bgHandler = bgHandler,
                steps = validSteps,
                index = 0,
                myGen = myGen,
                utteranceId = utteranceId,
                listener = listener,
                gain = gain,
            )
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
        gain: ResolvedCueAudioGain,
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
                playNextStep(bgHandler, steps, index + 1, myGen, utteranceId, listener, gain)
            }
            synchronized(lock) {
                if (isShutdown || playGen != myGen) return
                pendingPauseRunnable = runnable
            }
            bgHandler.postDelayed(runnable, step.pauseMs.coerceAtLeast(0L))
            return
        }

        var createdPlayer: ClipMediaPlayer? = null
        val player = runCatching {
            mediaPlayerFactory().also { mp ->
                createdPlayer = mp
                mp.setAudioAttributes(audioAttributes)
                mp.setDataSource(file.absolutePath)
                mp.setVolume(gain.normalizedVolume, gain.normalizedVolume)
                mp.setOnCompletionListener { completed ->
                    releaseIfCurrent(completed, myGen)
                    playNextStep(bgHandler, steps, index + 1, myGen, utteranceId, listener, gain)
                }
                mp.setOnErrorListener { errored, _, _ ->
                    releaseIfCurrent(errored, myGen)
                    listener.onError(utteranceId)
                    true
                }
                mp.prepare()
            }
        }.onFailure {
            createdPlayer?.let { runCatching { it.release() } }
        }.getOrNull()

        if (player == null) {
            listener.onError(utteranceId)
            return
        }

        var enhancer: CueLoudnessBoost? = null
        if (gain.loudnessBoostMb > 0) {
            val sessionId = runCatching { player.audioSessionId }.getOrDefault(0)
            if (sessionId > 0) {
                runCatching {
                    val created = loudnessBoostFactory(sessionId)
                    enhancer = created
                    created.setTargetGain(gain.loudnessBoostMb)
                    created.enabled = true
                }.onFailure {
                    enhancer?.let {
                        runCatching { it.enabled = false }
                        runCatching { it.release() }
                    }
                    enhancer = null
                }
            }
        }

        val shouldStart = synchronized(lock) {
            if (isShutdown || playGen != myGen) {
                false
            } else {
                activePlayer = player
                activeEnhancer = enhancer
                true
            }
        }
        if (!shouldStart) {
            enhancer?.let {
                runCatching { it.enabled = false }
                runCatching { it.release() }
            }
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

    private fun releaseIfCurrent(mp: ClipMediaPlayer, myGen: Long) {
        val enhancerToRelease = synchronized(lock) {
            if (playGen == myGen && activePlayer === mp) {
                activePlayer = null
                val enh = activeEnhancer
                activeEnhancer = null
                enh
            } else {
                null
            }
        }
        enhancerToRelease?.let {
            runCatching { it.enabled = false }
            runCatching { it.release() }
        }
        runCatching { mp.release() }
    }

    private fun cancelActiveLocked(bgHandler: Handler?) {
        pendingPauseRunnable?.let { runnable ->
            bgHandler?.removeCallbacks(runnable)
        }
        pendingPauseRunnable = null
        val enhancer = activeEnhancer
        activeEnhancer = null
        if (enhancer != null) {
            runCatching { enhancer.enabled = false }
            runCatching { enhancer.release() }
        }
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
