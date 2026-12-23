package com.robinworld.runtracker.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.robinworld.runtracker.data.audio.NoOpVoicePackLookup
import com.robinworld.runtracker.data.audio.VoicePackLookup
import com.robinworld.runtracker.data.prefs.CueMusicBehavior
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.data.prefs.VoiceGender
import com.robinworld.runtracker.data.prefs.VoiceTone
import com.robinworld.runtracker.domain.audio.CueAnnouncement
import com.robinworld.runtracker.domain.audio.CuePhraseFormatter
import com.robinworld.runtracker.domain.audio.CueSpeechSegment
import com.robinworld.runtracker.domain.audio.CueVolumePolicy
import com.robinworld.runtracker.domain.audio.ResolvedCueAudioGain
import com.robinworld.runtracker.domain.audio.RunEventType
import com.robinworld.runtracker.domain.audio.TtsVoiceDescriptor
import com.robinworld.runtracker.domain.audio.VoiceClipSequencePlanner
import com.robinworld.runtracker.domain.audio.VoicePlaybackStep
import com.robinworld.runtracker.domain.audio.VoiceProfileSelector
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
    fun setPitch(pitch: Float) = Unit
    fun setVolume(cueVolume: Float) = Unit
    fun applyVoiceProfile(
        gender: VoiceGender,
        tone: VoiceTone,
        baseSpeechRate: Float,
    ) {
        val profile = VoiceProfileSelector.resolve(
            availableVoices = emptyList(),
            gender = gender,
            tone = tone,
            baseSpeechRate = baseSpeechRate,
        )
        setPitch(profile.pitch)
        setSpeechRate(profile.speechRate)
    }
    fun setLanguage(locale: Locale): Boolean
    fun speak(text: String, utteranceId: String): Boolean
    fun speakSegments(segments: List<CueSpeechSegment>, utteranceId: String): Boolean {
        val combined = segments.map { it.text }.filter { it.isNotBlank() }.joinToString(" ")
        if (combined.isBlank()) return false
        return speak(combined, utteranceId)
    }
    fun stop()
    fun shutdown()
}

interface AudioFocusController {
    fun requestTransientDuckFocus(): Boolean
    fun requestFocus(behavior: CueMusicBehavior): Boolean = when (behavior) {
        CueMusicBehavior.MIX -> true
        CueMusicBehavior.PAUSE_MUSIC,
        CueMusicBehavior.DUCK_MUSIC,
        -> requestTransientDuckFocus()
    }
    fun abandonFocus()
}

@Singleton
class AndroidTtsEngine @Inject constructor(
    @ApplicationContext context: Context,
) : TtsEngine {
    private val appContext = context.applicationContext
    private val audioManager: AudioManager? =
        appContext.getSystemService(AudioManager::class.java)
    private val lock = Any()

    private var tts: TextToSpeech? = null
    private var isInitialized = false
    private var hasInitFailed = false
    private var isShutdown = false
    private var listener: UtteranceListener? = null
    private var speechRate: Float = UserSettings.DEFAULT_CUE_SPEECH_RATE
    private var cueVolume: Float = UserSettings.DEFAULT_CUE_VOLUME
    private var voiceGender: VoiceGender = VoiceGender.DEFAULT
    private var voiceTone: VoiceTone = VoiceTone.NEUTRAL
    private var explicitPitch: Float? = null
    private var preferredLocale: Locale = Locale.US
    private var audioSessionId: Int = 0
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var enhancerInitFailed: Boolean = false

    private var pendingGen: Long = 0L
    private var pendingSegments: List<CueSpeechSegment>? = null
    private var pendingUtteranceId: String? = null

    private fun configureTtsInstance(instance: TextToSpeech) {
        val locale: Locale
        val gender: VoiceGender
        val tone: VoiceTone
        val baseRate: Float
        val pitchOverride: Float?
        val volume: Float
        synchronized(lock) {
            locale = preferredLocale
            gender = voiceGender
            tone = voiceTone
            baseRate = speechRate
            pitchOverride = explicitPitch
            volume = cueVolume
        }
        instance.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        instance.setLanguage(locale)
        if (pitchOverride != null) {
            runCatching { instance.setPitch(pitchOverride) }
            runCatching { instance.setSpeechRate(baseRate) }
        } else {
            applyVoiceProfileInternal(instance, gender, tone, baseRate)
        }
        val gain = CueVolumePolicy.resolve(volume)
        val sessionId = ensureAudioSessionId()
        applyLoudnessEnhancer(gain.loudnessBoostMb, sessionId)
    }

    private fun ensureTts(): TextToSpeech? {
        var failedInstanceToClose: TextToSpeech? = null
        val createdOrExisting = synchronized(lock) {
            if (isShutdown || hasInitFailed) return null
            tts?.let { return it }

            var syncInitStatus: Int? = null
            val created = runCatching {
                TextToSpeech(appContext) { status ->
                    val toSpeakSegments: List<CueSpeechSegment>?
                    val toSpeakId: String?
                    val capturedPendingGen: Long
                    val activeListener: UtteranceListener?
                    val instance: TextToSpeech?
                    var failedAsyncInstance: TextToSpeech? = null
                    synchronized(lock) {
                        if (isShutdown) {
                            pendingGen += 1L
                            pendingSegments = null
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
                            capturedPendingGen = pendingGen
                            toSpeakSegments = pendingSegments
                            toSpeakId = pendingUtteranceId
                            pendingSegments = null
                            pendingUtteranceId = null
                        } else {
                            isInitialized = false
                            hasInitFailed = true
                            failedAsyncInstance = current
                            tts = null
                            pendingGen += 1L
                            capturedPendingGen = pendingGen
                            toSpeakSegments = null
                            toSpeakId = pendingUtteranceId
                            pendingSegments = null
                            pendingUtteranceId = null
                        }
                    }
                    if (failedAsyncInstance != null) {
                        runCatching { failedAsyncInstance.stop() }
                        runCatching { failedAsyncInstance.shutdown() }
                        if (toSpeakId != null) {
                            activeListener?.onError(toSpeakId)
                        }
                    } else if (status == TextToSpeech.SUCCESS && instance != null) {
                        configureTtsInstance(instance)
                        if (toSpeakSegments != null && toSpeakId != null) {
                            val stillValid = synchronized(lock) {
                                pendingGen == capturedPendingGen &&
                                    !isShutdown &&
                                    !hasInitFailed &&
                                    tts === instance
                            }
                            if (stillValid) {
                                val result = speakSegmentsInternal(instance, toSpeakSegments, toSpeakId)
                                if (!result) {
                                    activeListener?.onError(toSpeakId)
                                }
                            }
                        }
                    }
                }
            }.getOrNull()

            if (created == null) {
                hasInitFailed = true
                isInitialized = false
                pendingGen += 1L
                pendingSegments = null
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
                    tts = created
                    created
                }
                else -> {
                    isInitialized = false
                    hasInitFailed = true
                    tts = null
                    pendingGen += 1L
                    pendingSegments = null
                    pendingUtteranceId = null
                    failedInstanceToClose = created
                    null
                }
            }
        }
        if (failedInstanceToClose != null) {
            runCatching { failedInstanceToClose?.stop() }
            runCatching { failedInstanceToClose?.shutdown() }
        } else if (createdOrExisting != null && synchronized(lock) { isInitialized }) {
            // Configure outside lock when onInit fired synchronously
            configureTtsInstance(createdOrExisting)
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
        instance?.let { runCatching { it.setSpeechRate(clean) } }
    }

    override fun setPitch(pitch: Float) {
        val clean = VoiceProfileSelector.sanitizePitch(pitch)
        val instance = synchronized(lock) {
            explicitPitch = clean
            if (isInitialized) tts else null
        }
        instance?.let { runCatching { it.setPitch(clean) } }
    }

    override fun setVolume(cueVolume: Float) {
        val clean = UserSettingsMapper.sanitizeCueVolume(cueVolume)
        val shouldApply = synchronized(lock) {
            this.cueVolume = clean
            isInitialized && !isShutdown
        }
        if (shouldApply) {
            val gain = CueVolumePolicy.resolve(clean)
            val sessionId = ensureAudioSessionId()
            applyLoudnessEnhancer(gain.loudnessBoostMb, sessionId)
        }
    }

    override fun applyVoiceProfile(
        gender: VoiceGender,
        tone: VoiceTone,
        baseSpeechRate: Float,
    ) {
        val cleanBaseRate = UserSettingsMapper.sanitizeCueSpeechRate(baseSpeechRate)
        val instance = synchronized(lock) {
            voiceGender = gender
            voiceTone = tone
            speechRate = cleanBaseRate
            explicitPitch = null
            if (isInitialized) tts else null
        }
        if (instance != null) {
            applyVoiceProfileInternal(instance, gender, tone, cleanBaseRate)
        }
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
        if (text.isBlank()) return false
        return speakSegments(listOf(CueSpeechSegment(text = text)), utteranceId)
    }

    override fun speakSegments(segments: List<CueSpeechSegment>, utteranceId: String): Boolean {
        val validSegments = segments.filter { it.text.isNotBlank() }
        if (validSegments.isEmpty()) return false
        val instance = ensureTts() ?: return false
        val ready = synchronized(lock) {
            if (isShutdown || hasInitFailed || tts !== instance) return false
            pendingGen += 1L
            if (!isInitialized) {
                pendingSegments = validSegments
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
        return speakSegmentsInternal(instance, validSegments, utteranceId)
    }

    override fun stop() {
        val instance = synchronized(lock) {
            pendingGen += 1L
            pendingSegments = null
            pendingUtteranceId = null
            tts
        }
        instance?.let { runCatching { it.stop() } }
    }

    override fun shutdown() {
        val (instance, enhancer) = synchronized(lock) {
            isShutdown = true
            isInitialized = false
            pendingGen += 1L
            pendingSegments = null
            pendingUtteranceId = null
            val current = tts
            tts = null
            val currentEnhancer = loudnessEnhancer
            loudnessEnhancer = null
            current to currentEnhancer
        }
        enhancer?.let {
            runCatching { it.enabled = false }
            runCatching { it.release() }
        }
        instance?.let { runCatching { it.stop() } }
        instance?.let { runCatching { it.shutdown() } }
    }

    private fun ensureAudioSessionId(): Int {
        synchronized(lock) {
            if (audioSessionId > 0) return audioSessionId
            if (isShutdown) return 0
        }
        val generated = runCatching { audioManager?.generateAudioSessionId() ?: 0 }
            .getOrDefault(0)
        val cleanId = if (generated > 0) generated else 0
        synchronized(lock) {
            if (audioSessionId <= 0 && !isShutdown && cleanId > 0) {
                audioSessionId = cleanId
            }
            return audioSessionId
        }
    }

    private fun applyLoudnessEnhancer(boostMb: Int, sessionId: Int) {
        if (sessionId <= 0) return
        val targetMb = boostMb.coerceIn(0, CueVolumePolicy.MAX_BOOST_MB)
        var enhancerToRelease: LoudnessEnhancer? = null
        var activeEnhancer: LoudnessEnhancer? = synchronized(lock) {
            if (isShutdown) {
                enhancerToRelease = loudnessEnhancer
                loudnessEnhancer = null
                null
            } else if (targetMb <= 0) {
                loudnessEnhancer
            } else {
                loudnessEnhancer ?: run {
                    if (enhancerInitFailed) return@synchronized null
                    null
                }
            }
        }
        if (enhancerToRelease != null) {
            runCatching { enhancerToRelease?.enabled = false }
            runCatching { enhancerToRelease?.release() }
            return
        }
        if (activeEnhancer == null && targetMb > 0) {
            val created = runCatching { LoudnessEnhancer(sessionId) }.getOrNull()
            if (created == null) {
                synchronized(lock) { enhancerInitFailed = true }
                return
            }
            val installed = synchronized(lock) {
                if (isShutdown || loudnessEnhancer != null) {
                    false
                } else {
                    loudnessEnhancer = created
                    true
                }
            }
            if (!installed) {
                runCatching { created.enabled = false }
                runCatching { created.release() }
                activeEnhancer = synchronized(lock) { if (isShutdown) null else loudnessEnhancer }
            } else {
                activeEnhancer = created
            }
        }
        val enhancer = activeEnhancer
        if (enhancer != null) {
            val ok = runCatching {
                if (targetMb > 0) {
                    enhancer.setTargetGain(targetMb)
                    enhancer.enabled = true
                } else {
                    enhancer.setTargetGain(0)
                    enhancer.enabled = false
                }
            }.isSuccess
            if (!ok) {
                val broken = synchronized(lock) {
                    if (loudnessEnhancer === enhancer) {
                        loudnessEnhancer = null
                        enhancerInitFailed = true
                        enhancer
                    } else {
                        null
                    }
                }
                broken?.let {
                    runCatching { it.enabled = false }
                    runCatching { it.release() }
                }
            }
        }
    }

    internal fun buildSpeakParams(gain: ResolvedCueAudioGain, sessionId: Int): Bundle {
        return Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, gain.normalizedVolume)
            if (sessionId > 0) {
                putInt(TextToSpeech.Engine.KEY_PARAM_SESSION_ID, sessionId)
            }
        }
    }

    private fun applyVoiceProfileInternal(
        instance: TextToSpeech,
        gender: VoiceGender,
        tone: VoiceTone,
        baseSpeechRate: Float,
    ) {
        val availableVoices = runCatching { instance.voices }.getOrNull().orEmpty()
        val descriptors = availableVoices.mapNotNull { voice ->
            val name = runCatching { voice.name }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val tag = runCatching { voice.locale?.toLanguageTag() }.getOrNull().orEmpty()
            val network = runCatching { voice.isNetworkConnectionRequired }.getOrDefault(true)
            val quality = runCatching { voice.quality }.getOrDefault(300)
            TtsVoiceDescriptor(
                name = name,
                languageTag = tag,
                isNetworkConnectionRequired = network,
                quality = quality,
            )
        }
        val profile = VoiceProfileSelector.resolve(
            availableVoices = descriptors,
            gender = gender,
            tone = tone,
            baseSpeechRate = baseSpeechRate,
        )
        runCatching {
            val targetVoice = if (profile.selectedVoiceName != null) {
                availableVoices.firstOrNull {
                    runCatching { it.name }.getOrNull() == profile.selectedVoiceName
                }
            } else {
                instance.defaultVoice
            }
            if (targetVoice != null) {
                instance.voice = targetVoice
            }
        }
        runCatching { instance.setPitch(profile.pitch) }
        runCatching { instance.setSpeechRate(profile.speechRate) }
    }

    internal fun speakSegmentsInternal(
        instance: TextToSpeech,
        segments: List<CueSpeechSegment>,
        utteranceId: String,
        speakCall: (TextToSpeech, String, Int, Bundle, String) -> Int = { tts, text, mode, params, id ->
            tts.speak(text, mode, params, id)
        },
        stopCall: (TextToSpeech) -> Unit = { tts -> tts.stop() },
    ): Boolean {
        val validSegments = segments.filter { it.text.isNotBlank() }
        if (validSegments.isEmpty()) return false
        val volume = synchronized(lock) { cueVolume }
        val gain = CueVolumePolicy.resolve(volume)
        val sessionId = ensureAudioSessionId()
        applyLoudnessEnhancer(gain.loudnessBoostMb, sessionId)
        for (i in validSegments.indices) {
            val segment = validSegments[i]
            val isFirst = i == 0
            val isLast = i == validSegments.lastIndex
            val queueMode = if (isFirst) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            // Assign the real utteranceId to the FINAL segment so audio focus holds across pauses.
            val segId = if (isLast) utteranceId else "${utteranceId}_seg_$i"
            val params = buildSpeakParams(gain, sessionId)
            val status = runCatching {
                speakCall(instance, segment.text, queueMode, params, segId)
            }.getOrElse { TextToSpeech.ERROR }
            if (status != TextToSpeech.SUCCESS) {
                if (!isFirst) {
                    runCatching { stopCall(instance) }
                }
                return false
            }
            if (!isLast && segment.pauseAfterMs > 0L) {
                runCatching {
                    instance.playSilentUtterance(
                        segment.pauseAfterMs,
                        TextToSpeech.QUEUE_ADD,
                        "${utteranceId}_pause_$i",
                    )
                }
            }
        }
        return true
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
    private var activeBehavior: CueMusicBehavior? = null

    private val focusAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    override fun requestTransientDuckFocus(): Boolean = requestFocus(CueMusicBehavior.DUCK_MUSIC)

    override fun requestFocus(behavior: CueMusicBehavior): Boolean {
        if (behavior == CueMusicBehavior.MIX) {
            abandonFocus()
            return true
        }
        val manager = audioManager ?: return false
        synchronized(lock) {
            val currentRequest = activeFocusRequest
            if (currentRequest != null && activeBehavior == behavior) {
                return true
            }
            if (currentRequest != null) {
                activeFocusRequest = null
                activeBehavior = null
                runCatching { manager.abandonAudioFocusRequest(currentRequest) }
            }
            val builder = when (behavior) {
                CueMusicBehavior.PAUSE_MUSIC -> AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setWillPauseWhenDucked(true)
                CueMusicBehavior.DUCK_MUSIC -> AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                CueMusicBehavior.MIX -> return true
            }
            val request = builder
                .setAudioAttributes(focusAttributes)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { /* Focus transitions handled by system mixer */ }
                .build()
            val result = manager.requestAudioFocus(request)
            return if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                activeFocusRequest = request
                activeBehavior = behavior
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
            activeBehavior = null
            current
        } ?: return
        runCatching { manager.abandonAudioFocusRequest(requestToAbandon) }
    }
}

/**
 * Coordinates Android TTS playback with transient audio focus ducking, multi-segment pauses,
 * voice gender/tone profiles, and monotonic utterance generation guards so stale completion
 * callbacks never abandon focus for a newer active utterance.
 */
@Singleton
class VoiceCueSpeaker @Inject constructor(
    private val ttsEngine: TtsEngine,
    private val audioFocusController: AudioFocusController,
    private val voicePackLookup: VoicePackLookup,
    private val voiceClipPlayer: VoiceClipPlayer,
) {
    constructor(
        ttsEngine: TtsEngine,
        audioFocusController: AudioFocusController,
    ) : this(
        ttsEngine = ttsEngine,
        audioFocusController = audioFocusController,
        voicePackLookup = NoOpVoicePackLookup,
        voiceClipPlayer = NoOpVoiceClipPlayer,
    )

    private val lock = Any()
    private var utteranceGen: Long = 0L
    private var activeUtteranceId: String? = null
    private var hasAudioFocus: Boolean = false
    private var activeFocusBehavior: CueMusicBehavior? = null
    private var isShutdown: Boolean = false

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val utteranceListener = object : UtteranceListener {
        override fun onStart(utteranceId: String) = Unit

        override fun onDone(utteranceId: String) {
            handleUtteranceDone(utteranceId)
        }

        override fun onError(utteranceId: String) {
            handleUtteranceError(utteranceId)
        }
    }

    init {
        ttsEngine.setOnUtteranceCompletedListener(utteranceListener)
    }

    fun setMuted(muted: Boolean) {
        synchronized(lock) {
            _isMuted.value = muted
            if (muted) {
                utteranceGen += 1L
                activeUtteranceId = null
                runCatching { voiceClipPlayer.stop() }
                runCatching { ttsEngine.stop() }
                releaseFocusLocked()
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
        voiceGender: VoiceGender = VoiceGender.DEFAULT,
        voiceTone: VoiceTone = VoiceTone.NEUTRAL,
        cueVolume: Float = UserSettings.DEFAULT_CUE_VOLUME,
        musicBehavior: CueMusicBehavior = CueMusicBehavior.PAUSE_MUSIC,
    ) {
        if (text.isBlank()) return
        speakSegments(
            segments = listOf(CueSpeechSegment(text = text)),
            speechRate = speechRate,
            voiceGender = voiceGender,
            voiceTone = voiceTone,
            cueVolume = cueVolume,
            musicBehavior = musicBehavior,
        )
    }

    fun speakSegments(
        segments: List<CueSpeechSegment>,
        speechRate: Float = UserSettings.DEFAULT_CUE_SPEECH_RATE,
        voiceGender: VoiceGender = VoiceGender.DEFAULT,
        voiceTone: VoiceTone = VoiceTone.NEUTRAL,
        cueVolume: Float = UserSettings.DEFAULT_CUE_VOLUME,
        musicBehavior: CueMusicBehavior = CueMusicBehavior.PAUSE_MUSIC,
    ): Boolean {
        val validSegments = segments.filter { it.text.isNotBlank() }
        if (validSegments.isEmpty()) return false
        val cleanRate = UserSettingsMapper.sanitizeCueSpeechRate(speechRate)
        val cleanVolume = UserSettingsMapper.sanitizeCueVolume(cueVolume)

        synchronized(lock) {
            if (isShutdown || _isMuted.value) return false
            utteranceGen += 1L
            val gen = utteranceGen
            val utteranceId = "$UTTERANCE_PREFIX$gen"
            activeUtteranceId = utteranceId
            runCatching { voiceClipPlayer.stop() }
            acquireFocusForBehaviorLocked(musicBehavior)

            val queued = try {
                ttsEngine.applyVoiceProfile(
                    gender = voiceGender,
                    tone = voiceTone,
                    baseSpeechRate = cleanRate,
                )
                ttsEngine.setVolume(cleanVolume)
                ttsEngine.speakSegments(validSegments, utteranceId)
            } catch (_: Exception) {
                if (utteranceGen == gen && activeUtteranceId == utteranceId) {
                    runCatching { ttsEngine.stop() }
                }
                false
            }
            if (!queued && utteranceGen == gen && activeUtteranceId == utteranceId) {
                activeUtteranceId = null
                releaseFocusLocked()
            }
            return queued
        }
    }

    private fun tryPlayVoicePackSteps(
        steps: List<VoicePlaybackStep>,
        packId: String,
        cueVolume: Float = UserSettings.DEFAULT_CUE_VOLUME,
        musicBehavior: CueMusicBehavior = CueMusicBehavior.PAUSE_MUSIC,
    ): Boolean {
        val pack = voicePackLookup.getPack(packId) ?: return false
        val fileSteps = ArrayList<ClipPlaybackFileStep>(steps.size)
        for (step in steps) {
            when (step) {
                is VoicePlaybackStep.PlayClip -> {
                    val file = pack.clipFile(step.clipKey) ?: return false
                    fileSteps.add(ClipPlaybackFileStep(file = file))
                }
                is VoicePlaybackStep.Pause -> {
                    if (step.durationMs > 0L) {
                        fileSteps.add(ClipPlaybackFileStep(pauseMs = step.durationMs))
                    }
                }
            }
        }
        if (fileSteps.none { it.file != null }) return false
        val cleanVolume = UserSettingsMapper.sanitizeCueVolume(cueVolume)

        synchronized(lock) {
            if (isShutdown || _isMuted.value) return true // muted/shutdown suppresses fallback too
            utteranceGen += 1L
            val gen = utteranceGen
            val utteranceId = "$UTTERANCE_PREFIX$gen"
            activeUtteranceId = utteranceId
            runCatching { ttsEngine.stop() }
            acquireFocusForBehaviorLocked(musicBehavior)

            val started = try {
                voiceClipPlayer.playSteps(fileSteps, utteranceId, utteranceListener, cleanVolume)
            } catch (_: Exception) {
                if (utteranceGen == gen && activeUtteranceId == utteranceId) {
                    runCatching { voiceClipPlayer.stop() }
                }
                false
            }
            if (!started && utteranceGen == gen && activeUtteranceId == utteranceId) {
                activeUtteranceId = null
                releaseFocusLocked()
            }
            return started
        }
    }

    fun speakAnnouncement(
        announcement: CueAnnouncement,
        settings: UserSettings,
    ): List<CueSpeechSegment> {
        val clean = UserSettingsMapper.sanitize(settings)
        val segments = CuePhraseFormatter.formatSegments(announcement, clean)
        if (segments.isEmpty()) return segments

        val packId = clean.cueVoicePackId
        if (packId != null) {
            val pack = voicePackLookup.getPack(packId)
            val planned = pack?.let {
                VoiceClipSequencePlanner.planAnnouncement(announcement, clean, it.availableClipKeys)
            }
            if (planned != null && tryPlayVoicePackSteps(
                    steps = planned,
                    packId = packId,
                    cueVolume = clean.cueVolume,
                    musicBehavior = clean.cueMusicBehavior,
                )
            ) {
                return segments
            }
        }

        speakSegments(
            segments = segments,
            speechRate = clean.cueSpeechRate,
            voiceGender = clean.cueVoiceGender,
            voiceTone = clean.cueVoiceTone,
            cueVolume = clean.cueVolume,
            musicBehavior = clean.cueMusicBehavior,
        )
        return segments
    }

    fun speakRunEvent(
        event: RunEventType,
        settings: UserSettings,
    ): String {
        val clean = UserSettingsMapper.sanitize(settings)
        val phrase = CuePhraseFormatter.formatRunEvent(event, clean)
        if (phrase.isBlank()) return ""

        val packId = clean.cueVoicePackId
        if (packId != null) {
            val pack = voicePackLookup.getPack(packId)
            val planned = pack?.let {
                VoiceClipSequencePlanner.planRunEvent(event, clean, it.availableClipKeys)
            }
            if (planned != null && tryPlayVoicePackSteps(
                    steps = planned,
                    packId = packId,
                    cueVolume = clean.cueVolume,
                    musicBehavior = clean.cueMusicBehavior,
                )
            ) {
                return phrase
            }
        }

        speak(
            text = phrase,
            speechRate = clean.cueSpeechRate,
            voiceGender = clean.cueVoiceGender,
            voiceTone = clean.cueVoiceTone,
            cueVolume = clean.cueVolume,
            musicBehavior = clean.cueMusicBehavior,
        )
        return phrase
    }

    fun speakTestCue(settings: UserSettings): String {
        val clean = UserSettingsMapper.sanitize(settings)
        val sampleAnnouncement = sampleCueAnnouncement(clean)
        val segments = CuePhraseFormatter.formatSegments(sampleAnnouncement, clean)
        if (segments.isNotEmpty()) {
            speakAnnouncement(sampleAnnouncement, clean)
            return segments.joinToString(" ") { it.text }
        }
        if (clean.cueSpeakRunEvents) {
            val spoken = speakRunEvent(RunEventType.START, clean.copy(audioCuesEnabled = true))
            if (spoken.isNotBlank()) return spoken
        }
        val fallback = "Audio cue preview."
        speak(
            text = fallback,
            speechRate = clean.cueSpeechRate,
            voiceGender = clean.cueVoiceGender,
            voiceTone = clean.cueVoiceTone,
            cueVolume = clean.cueVolume,
            musicBehavior = clean.cueMusicBehavior,
        )
        return fallback
    }

    fun formatTestCuePhrase(settings: UserSettings): String {
        return formatTestCueSegments(settings).joinToString(" ") { it.text }
    }

    fun formatTestCueSegments(settings: UserSettings): List<CueSpeechSegment> {
        val clean = UserSettingsMapper.sanitize(settings)
        val sampleAnnouncement = sampleCueAnnouncement(clean)
        val formatted = CuePhraseFormatter.formatSegments(sampleAnnouncement, clean)
        if (formatted.isNotEmpty()) return formatted
        if (clean.cueSpeakRunEvents) {
            val event = CuePhraseFormatter.formatRunEvent(
                event = RunEventType.START,
                settings = clean.copy(audioCuesEnabled = true),
            )
            if (event.isNotBlank()) return listOf(CueSpeechSegment(text = event))
        }
        return listOf(CueSpeechSegment(text = "Audio cue preview."))
    }

    fun shutdown() {
        synchronized(lock) {
            if (isShutdown) return
            isShutdown = true
            utteranceGen += 1L
            activeUtteranceId = null
            runCatching { voiceClipPlayer.stop() }
            runCatching { voiceClipPlayer.shutdown() }
            runCatching { ttsEngine.stop() }
            runCatching { ttsEngine.shutdown() }
            releaseFocusLocked()
        }
    }

    private fun acquireFocusForBehaviorLocked(behavior: CueMusicBehavior) {
        if (behavior == CueMusicBehavior.MIX) {
            releaseFocusLocked()
            return
        }
        if (hasAudioFocus && activeFocusBehavior == behavior) {
            return
        }
        if (hasAudioFocus) {
            releaseFocusLocked()
        }
        val granted = audioFocusController.requestFocus(behavior)
        hasAudioFocus = granted
        activeFocusBehavior = if (granted) behavior else null
    }

    private fun releaseFocusLocked() {
        if (hasAudioFocus) {
            hasAudioFocus = false
            activeFocusBehavior = null
            audioFocusController.abandonFocus()
        }
    }

    private fun handleUtteranceDone(utteranceId: String) {
        synchronized(lock) {
            if (utteranceId != activeUtteranceId) {
                // Intermediate segment/pause completion or stale callback; keep focus held
                return
            }
            activeUtteranceId = null
            releaseFocusLocked()
        }
    }

    private fun handleUtteranceError(utteranceId: String) {
        synchronized(lock) {
            val active = activeUtteranceId ?: return
            val matchesActive = utteranceId == active ||
                utteranceId.startsWith("${active}_seg_") ||
                utteranceId.startsWith("${active}_pause_")
            if (!matchesActive) {
                // Stale error callback from superseded utterance; ignore safely
                return
            }
            utteranceGen += 1L
            activeUtteranceId = null
            runCatching { voiceClipPlayer.stop() }
            runCatching { ttsEngine.stop() }
            releaseFocusLocked()
        }
    }

    companion object {
        private const val UTTERANCE_PREFIX = "cue_"

        fun sampleCueAnnouncement(settings: UserSettings): CueAnnouncement = CueAnnouncement(
            triggerMode = settings.cueTriggerMode,
            distanceMeters = 250.0,
            durationMs = 75_000L,
            intervalPaceSecPerKm = 298.0,
            avgPaceSecPerKm = 301.0,
            currentPaceSecPerKm = 295.0,
            elevationGainMeters = 24.0,
        )
    }
}
