package com.robinworld.runtracker.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.domain.audio.CueAnnouncement
import com.robinworld.runtracker.domain.audio.CuePhraseFormatter
import com.robinworld.runtracker.domain.audio.RunEventType
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface UtteranceListener {
    fun onStart(utteranceId: String)
    fun onDone(utteranceId: String)
    fun onError(utteranceId: String)
}

interface TtsEngine {
    fun setOnUtteranceCompletedListener(listener: UtteranceListener)
    fun setSpeechRate(rate: Float)
    fun setLanguage(locale: Locale): Boolean
    fun speak(text: String, utteranceId: String): Boolean
    fun stop()
    fun shutdown()
}

interface AudioFocusController {
    fun requestTransientDuckFocus(): Boolean
    fun abandonFocus()
}

@Singleton
class AndroidTtsEngine @Inject constructor(
    @ApplicationContext context: Context,
) : TtsEngine {
    private val appContext = context.applicationContext
    private val lock = Any()

    private var tts: TextToSpeech? = null
    private var isInitialized = false
    private var hasInitFailed = false
    private var isShutdown = false
    private var listener: UtteranceListener? = null
    private var speechRate: Float = UserSettings.DEFAULT_CUE_SPEECH_RATE
    private var preferredLocale: Locale = Locale.US

    private var pendingText: String? = null
    private var pendingUtteranceId: String? = null

    private fun configureTtsInstance(instance: TextToSpeech) {
        instance.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        instance.setLanguage(preferredLocale)
        instance.setSpeechRate(speechRate)
    }

    private fun ensureTts(): TextToSpeech? {
        var failedInstanceToClose: TextToSpeech? = null
        val createdOrExisting = synchronized(lock) {
            if (isShutdown || hasInitFailed) return null
            tts?.let { return it }

            var syncInitStatus: Int? = null
            val created = runCatching {
                TextToSpeech(appContext) { status ->
                    val toSpeakText: String?
                    val toSpeakId: String?
                    val activeListener: UtteranceListener?
                    val instance: TextToSpeech?
                    var failedAsyncInstance: TextToSpeech? = null
                    synchronized(lock) {
                        if (isShutdown) {
                            pendingText = null
                            pendingUtteranceId = null
                            return@TextToSpeech
                        }
                        val current = tts
                        if (current == null) {
                            syncInitStatus = status
                            return@TextToSpeech
                        }
                        instance = current
                        activeListener = listener
                        if (status == TextToSpeech.SUCCESS) {
                            isInitialized = true
                            hasInitFailed = false
                            configureTtsInstance(current)
                            toSpeakText = pendingText
                            toSpeakId = pendingUtteranceId
                            pendingText = null
                            pendingUtteranceId = null
                        } else {
                            isInitialized = false
                            hasInitFailed = true
                            failedAsyncInstance = current
                            tts = null
                            toSpeakText = null
                            toSpeakId = pendingUtteranceId
                            pendingText = null
                            pendingUtteranceId = null
                        }
                    }
                    if (failedAsyncInstance != null) {
                        runCatching { failedAsyncInstance.stop() }
                        runCatching { failedAsyncInstance.shutdown() }
                        if (toSpeakId != null) {
                            activeListener?.onError(toSpeakId)
                        }
                    } else if (status == TextToSpeech.SUCCESS && toSpeakText != null && toSpeakId != null && instance != null) {
                        val result = speakInternal(instance, toSpeakText, toSpeakId)
                        if (!result) {
                            activeListener?.onError(toSpeakId)
                        }
                    }
                }
            }.getOrNull()

            if (created == null) {
                hasInitFailed = true
                isInitialized = false
                pendingText = null
                pendingUtteranceId = null
                return null
            }

            created.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (utteranceId != null) {
                            listener?.onStart(utteranceId)
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId != null) {
                            listener?.onDone(utteranceId)
                        }
                    }

                    @Deprecated("Deprecated in API 21")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId != null) {
                            listener?.onError(utteranceId)
                        }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (utteranceId != null) {
                            listener?.onError(utteranceId)
                        }
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        if (utteranceId != null) {
                            listener?.onDone(utteranceId)
                        }
                    }
                },
            )

            when (syncInitStatus) {
                null -> {
                    tts = created
                    created
                }
                TextToSpeech.SUCCESS -> {
                    isInitialized = true
                    hasInitFailed = false
                    configureTtsInstance(created)
                    tts = created
                    created
                }
                else -> {
                    isInitialized = false
                    hasInitFailed = true
                    tts = null
                    pendingText = null
                    pendingUtteranceId = null
                    failedInstanceToClose = created
                    null
                }
            }
        }
        if (failedInstanceToClose != null) {
            runCatching { failedInstanceToClose?.stop() }
            runCatching { failedInstanceToClose?.shutdown() }
        }
        return createdOrExisting
    }

    override fun setOnUtteranceCompletedListener(listener: UtteranceListener) {
        synchronized(lock) {
            this.listener = listener
        }
    }

    override fun setSpeechRate(rate: Float) {
        val clean = UserSettingsMapper.sanitizeCueSpeechRate(rate)
        val instance = synchronized(lock) {
            speechRate = clean
            if (isInitialized) tts else null
        }
        instance?.setSpeechRate(clean)
    }

    override fun setLanguage(locale: Locale): Boolean {
        val instance = synchronized(lock) {
            preferredLocale = locale
            if (isInitialized) tts else null
        } ?: return true
        val res = instance.setLanguage(locale)
        return res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
    }

    override fun speak(text: String, utteranceId: String): Boolean {
        val instance = ensureTts() ?: return false
        val ready = synchronized(lock) {
            if (isShutdown || hasInitFailed || tts !== instance) return false
            if (!isInitialized) {
                pendingText = text
                pendingUtteranceId = utteranceId
                false
            } else {
                true
            }
        }
        if (!ready) {
            // Queued until onInit completes
            return true
        }
        return speakInternal(instance, text, utteranceId)
    }

    override fun stop() {
        val instance = synchronized(lock) {
            pendingText = null
            pendingUtteranceId = null
            tts
        }
        instance?.stop()
    }

    override fun shutdown() {
        val instance = synchronized(lock) {
            isShutdown = true
            isInitialized = false
            pendingText = null
            pendingUtteranceId = null
            val current = tts
            tts = null
            current
        }
        instance?.stop()
        instance?.shutdown()
    }

    private fun speakInternal(
        instance: TextToSpeech,
        text: String,
        utteranceId: String,
    ): Boolean {
        val params = Bundle()
        val status = instance.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        return status == TextToSpeech.SUCCESS
    }
}

@Singleton
class AndroidAudioFocusController @Inject constructor(
    @ApplicationContext context: Context,
) : AudioFocusController {
    private val audioManager: AudioManager? =
        context.applicationContext.getSystemService(AudioManager::class.java)
    private val lock = Any()
    private var activeFocusRequest: AudioFocusRequest? = null

    private val focusAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    override fun requestTransientDuckFocus(): Boolean {
        val manager = audioManager ?: return false
        synchronized(lock) {
            activeFocusRequest?.let { return true }
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(focusAttributes)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { /* Ducking handled by system mixer */ }
                .build()
            val result = manager.requestAudioFocus(request)
            return if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                activeFocusRequest = request
                true
            } else {
                false
            }
        }
    }

    override fun abandonFocus() {
        val manager = audioManager ?: return
        val requestToAbandon = synchronized(lock) {
            val current = activeFocusRequest
            activeFocusRequest = null
            current
        } ?: return
        manager.abandonAudioFocusRequest(requestToAbandon)
    }
}

/**
 * Coordinates Android TTS playback with transient audio focus ducking and monotonic
 * utterance generation guards so stale completion callbacks never abandon focus for
 * a newer active utterance.
 */
@Singleton
class VoiceCueSpeaker @Inject constructor(
    private val ttsEngine: TtsEngine,
    private val audioFocusController: AudioFocusController,
) {
    private val lock = Any()
    private var utteranceGen: Long = 0L
    private var activeUtteranceId: String? = null
    private var hasAudioFocus: Boolean = false
    private var isShutdown: Boolean = false

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    init {
        ttsEngine.setOnUtteranceCompletedListener(
            object : UtteranceListener {
                override fun onStart(utteranceId: String) = Unit

                override fun onDone(utteranceId: String) {
                    handleUtteranceTerminal(utteranceId)
                }

                override fun onError(utteranceId: String) {
                    handleUtteranceTerminal(utteranceId)
                }
            },
        )
    }

    fun setMuted(muted: Boolean) {
        synchronized(lock) {
            _isMuted.value = muted
            if (muted) {
                utteranceGen += 1L
                activeUtteranceId = null
                ttsEngine.stop()
                if (hasAudioFocus) {
                    hasAudioFocus = false
                    audioFocusController.abandonFocus()
                }
            }
        }
    }

    fun toggleMuted(): Boolean = synchronized(lock) {
        val next = !_isMuted.value
        setMuted(next)
        next
    }

    fun speak(
        text: String,
        speechRate: Float = UserSettings.DEFAULT_CUE_SPEECH_RATE,
    ) {
        if (text.isBlank()) return
        val cleanRate = UserSettingsMapper.sanitizeCueSpeechRate(speechRate)

        synchronized(lock) {
            if (isShutdown || _isMuted.value) return
            utteranceGen += 1L
            val gen = utteranceGen
            val utteranceId = "$UTTERANCE_PREFIX$gen"
            activeUtteranceId = utteranceId
            if (!hasAudioFocus) {
                hasAudioFocus = audioFocusController.requestTransientDuckFocus()
            }

            ttsEngine.setSpeechRate(cleanRate)
            val queued = ttsEngine.speak(text, utteranceId)
            if (!queued && utteranceGen == gen && activeUtteranceId == utteranceId) {
                activeUtteranceId = null
                if (hasAudioFocus) {
                    hasAudioFocus = false
                    audioFocusController.abandonFocus()
                }
            }
        }
    }

    fun speakTestCue(settings: UserSettings): String {
        val clean = UserSettingsMapper.sanitize(settings)
        val phrase = formatTestCuePhrase(clean)
        speak(phrase, clean.cueSpeechRate)
        return phrase
    }

    fun formatTestCuePhrase(settings: UserSettings): String {
        val clean = UserSettingsMapper.sanitize(settings)
        val sampleAnnouncement = CueAnnouncement(
            triggerMode = clean.cueTriggerMode,
            distanceMeters = 1_500.0,
            durationMs = 452_000L,
            intervalPaceSecPerKm = 298.0,
            avgPaceSecPerKm = 301.0,
            currentPaceSecPerKm = 295.0,
            elevationGainMeters = 24.0,
        )
        val formatted = CuePhraseFormatter.format(sampleAnnouncement, clean)
        if (formatted.isNotBlank()) return formatted
        if (clean.cueSpeakRunEvents) {
            return CuePhraseFormatter.formatRunEvent(
                event = RunEventType.START,
                settings = clean.copy(audioCuesEnabled = true),
            )
        }
        return "Audio cue preview."
    }

    fun shutdown() {
        synchronized(lock) {
            if (isShutdown) return
            isShutdown = true
            utteranceGen += 1L
            activeUtteranceId = null
            ttsEngine.stop()
            ttsEngine.shutdown()
            if (hasAudioFocus) {
                hasAudioFocus = false
                audioFocusController.abandonFocus()
            }
        }
    }

    private fun handleUtteranceTerminal(utteranceId: String) {
        synchronized(lock) {
            if (utteranceId != activeUtteranceId) {
                // Stale callback from superseded utterance; ignore safely
                return
            }
            activeUtteranceId = null
            if (hasAudioFocus) {
                hasAudioFocus = false
                audioFocusController.abandonFocus()
            }
        }
    }

    companion object {
        private const val UTTERANCE_PREFIX = "cue_"
    }
}
