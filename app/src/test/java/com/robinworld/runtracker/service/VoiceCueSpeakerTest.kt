package com.robinworld.runtracker.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import com.robinworld.runtracker.data.audio.InstalledVoicePack
import com.robinworld.runtracker.data.audio.VoicePackLookup
import com.robinworld.runtracker.data.prefs.CueMusicBehavior
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.VoiceGender
import com.robinworld.runtracker.data.prefs.VoiceTone
import com.robinworld.runtracker.domain.audio.CueVolumePolicy
import com.robinworld.runtracker.domain.audio.CanonicalVoiceClipKeys
import com.robinworld.runtracker.domain.audio.CueAnnouncement
import com.robinworld.runtracker.domain.audio.CueSpeechSegment
import com.robinworld.runtracker.domain.audio.RunEventType
import com.robinworld.runtracker.domain.audio.VoicePackManifest
import com.robinworld.runtracker.domain.audio.VoiceProfileSelector
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceCueSpeakerTest {

    private class FakeTtsEngine : TtsEngine {
        var listener: UtteranceListener? = null
        var lastSpeechRate: Float? = null
        var lastPitch: Float? = null
        var lastCueVolume: Float? = null
        var lastVoiceGender: VoiceGender? = null
        var lastVoiceTone: VoiceTone? = null
        var lastBaseSpeechRate: Float? = null
        val spokenItems = ArrayList<Pair<String, String>>() // utteranceId to text
        val spokenSegmentsHistory = ArrayList<Pair<String, List<CueSpeechSegment>>>()
        var stopCalls = 0
        var shutdownCalls = 0
        var shouldFailSpeak = false
        var isStoppedOrShutdown = false

        override fun setOnUtteranceCompletedListener(listener: UtteranceListener) {
            this.listener = listener
        }

        override fun setSpeechRate(rate: Float) {
            lastSpeechRate = rate
        }

        override fun setPitch(pitch: Float) {
            lastPitch = pitch
        }

        override fun setVolume(cueVolume: Float) {
            lastCueVolume = cueVolume
        }

        override fun applyVoiceProfile(
            gender: VoiceGender,
            tone: VoiceTone,
            baseSpeechRate: Float,
        ) {
            lastVoiceGender = gender
            lastVoiceTone = tone
            lastBaseSpeechRate = baseSpeechRate
            val profile = VoiceProfileSelector.resolve(emptyList(), gender, tone, baseSpeechRate)
            lastPitch = profile.pitch
            lastSpeechRate = profile.speechRate
        }

        override fun setLanguage(locale: Locale): Boolean = true

        override fun speak(text: String, utteranceId: String): Boolean {
            return speakSegments(listOf(CueSpeechSegment(text)), utteranceId)
        }

        override fun speakSegments(segments: List<CueSpeechSegment>, utteranceId: String): Boolean {
            if (shouldFailSpeak || isStoppedOrShutdown) return false
            spokenSegmentsHistory.add(utteranceId to segments)
            spokenItems.add(utteranceId to segments.joinToString(" ") { it.text })
            return true
        }

        override fun stop() {
            stopCalls++
        }

        override fun shutdown() {
            isStoppedOrShutdown = true
            shutdownCalls++
        }
    }

    private class CountingAudioFocusController(
        var grantFocus: Boolean = true,
    ) : AudioFocusController {
        var requestCount = 0
        var abandonCount = 0
        var active = false
        val requestedBehaviors = ArrayList<CueMusicBehavior>()

        override fun requestTransientDuckFocus(): Boolean = requestFocus(CueMusicBehavior.DUCK_MUSIC)

        override fun requestFocus(behavior: CueMusicBehavior): Boolean {
            if (behavior == CueMusicBehavior.MIX) {
                abandonFocus()
                return true
            }
            requestCount++
            requestedBehaviors.add(behavior)
            return if (grantFocus) {
                active = true
                true
            } else {
                active = false
                false
            }
        }

        override fun abandonFocus() {
            abandonCount++
            active = false
        }
    }

    @Test
    fun `real AndroidAudioFocusController requests transient pause focus by default with guidance speech attributes and abandons on done`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioManager = context.getSystemService(AudioManager::class.java)
        val shadowAudio = Shadows.shadowOf(audioManager)

        val focusController = AndroidAudioFocusController(context)
        val fakeTts = FakeTtsEngine()
        val speaker = VoiceCueSpeaker(fakeTts, focusController)

        speaker.speak("Distance 1 kilometer.", speechRate = 1.25f)

        val shadowRequest = shadowAudio.lastAudioFocusRequest
        assertNotNull(shadowRequest)
        val focusRequest = shadowRequest.audioFocusRequest
        assertNotNull(focusRequest)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, focusRequest.focusGain)
        assertTrue(focusRequest.willPauseWhenDucked())
        assertEquals(
            AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
            focusRequest.audioAttributes.usage,
        )
        assertEquals(
            AudioAttributes.CONTENT_TYPE_SPEECH,
            focusRequest.audioAttributes.contentType,
        )
        assertEquals(1.25f, fakeTts.lastSpeechRate!!, 0.0f)
        assertEquals(1.5f, fakeTts.lastCueVolume!!, 0.0f)
        assertEquals(1, fakeTts.spokenItems.size)
        assertNull(shadowAudio.lastAbandonedAudioFocusRequest)

        val firstId = fakeTts.spokenItems.single().first
        fakeTts.listener!!.onDone(firstId)
        assertNotNull(shadowAudio.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `AndroidAudioFocusController switches cleanly between PAUSE_MUSIC DUCK_MUSIC and MIX`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioManager = context.getSystemService(AudioManager::class.java)
        val shadowAudio = Shadows.shadowOf(audioManager)
        val controller = AndroidAudioFocusController(context)

        // 1. MIX returns true without requesting focus
        assertTrue(controller.requestFocus(CueMusicBehavior.MIX))
        assertNull(shadowAudio.lastAudioFocusRequest)
        assertNull(shadowAudio.lastAbandonedAudioFocusRequest)

        // 2. PAUSE_MUSIC acquires AUDIOFOCUS_GAIN_TRANSIENT with willPauseWhenDucked
        assertTrue(controller.requestFocus(CueMusicBehavior.PAUSE_MUSIC))
        val pauseReq = shadowAudio.lastAudioFocusRequest.audioFocusRequest
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, pauseReq.focusGain)
        assertTrue(pauseReq.willPauseWhenDucked())
        assertNull(shadowAudio.lastAbandonedAudioFocusRequest)

        // 3. Switching to DUCK_MUSIC abandons PAUSE_MUSIC and acquires AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        assertTrue(controller.requestFocus(CueMusicBehavior.DUCK_MUSIC))
        assertEquals(pauseReq, shadowAudio.lastAbandonedAudioFocusRequest)
        val duckReq = shadowAudio.lastAudioFocusRequest.audioFocusRequest
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, duckReq.focusGain)

        // 4. Switching to MIX abandons DUCK_MUSIC without acquiring a new request
        assertTrue(controller.requestFocus(CueMusicBehavior.MIX))
        assertEquals(duckReq, shadowAudio.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `AndroidTtsEngine emits KEY_PARAM_SESSION_ID and KEY_PARAM_VOLUME enforces enhancerInitFailed no-retry and releases on shutdown`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Direct buildSpeakParams checks
        val paramEngine = AndroidTtsEngine(context)
        val attenuatedParams = paramEngine.buildSpeakParams(CueVolumePolicy.resolve(0.7f), sessionId = 42)
        assertEquals(0.7f, attenuatedParams.getFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME), 0.0f)
        assertEquals(42, attenuatedParams.getInt(TextToSpeech.Engine.KEY_PARAM_SESSION_ID, -1))
        val boostedNoSession = paramEngine.buildSpeakParams(CueVolumePolicy.resolve(1.8f), sessionId = 0)
        assertEquals(1.0f, boostedNoSession.getFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME), 0.0f)
        assertFalse(boostedNoSession.containsKey(TextToSpeech.Engine.KEY_PARAM_SESSION_ID))

        // 2. Working enhancer: emits sessionId & volume in Bundle, applies 600 mB, disables at 0.8f, releases on shutdown
        var fakeEnhancerGain: Int? = null
        var fakeEnhancerEnabled = false
        var fakeEnhancerReleased = false
        var factoryCalls = 0
        val engine = AndroidTtsEngine(context).apply {
            sessionIdProvider = { 42 }
            loudnessBoostFactory = {
                factoryCalls++
                object : CueLoudnessBoost {
                    override fun setTargetGain(gainMb: Int) {
                        fakeEnhancerGain = gainMb
                    }
                    override var enabled: Boolean
                        get() = fakeEnhancerEnabled
                        set(value) {
                            fakeEnhancerEnabled = value
                        }
                    override fun release() {
                        fakeEnhancerReleased = true
                    }
                }
            }
        }
        val dummyTts = TextToSpeech(context) {}
        val capturedBundles = ArrayList<android.os.Bundle>()
        engine.setVolume(1.5f)
        assertTrue(
            engine.speakSegmentsInternal(
                instance = dummyTts,
                segments = listOf(CueSpeechSegment("Half kilometer in.")),
                utteranceId = "cue_boost",
                speakCall = { _, _, _, params, _ ->
                    capturedBundles.add(params)
                    TextToSpeech.SUCCESS
                },
            ),
        )
        assertEquals(1, factoryCalls)
        assertEquals(600, fakeEnhancerGain)
        assertTrue(fakeEnhancerEnabled)
        assertEquals(1.0f, capturedBundles.last().getFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME), 0.0f)
        assertEquals(42, capturedBundles.last().getInt(TextToSpeech.Engine.KEY_PARAM_SESSION_ID, -1))

        // Lowering to 0.8f disables boost and emits attenuated volume
        engine.setVolume(0.8f)
        assertTrue(
            engine.speakSegmentsInternal(
                instance = dummyTts,
                segments = listOf(CueSpeechSegment("Lowered cue.")),
                utteranceId = "cue_low",
                speakCall = { _, _, _, params, _ ->
                    capturedBundles.add(params)
                    TextToSpeech.SUCCESS
                },
            ),
        )
        assertEquals(0, fakeEnhancerGain)
        assertFalse(fakeEnhancerEnabled)
        assertEquals(0.8f, capturedBundles.last().getFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME), 0.0f)
        assertEquals(42, capturedBundles.last().getInt(TextToSpeech.Engine.KEY_PARAM_SESSION_ID, -1))

        engine.shutdown()
        assertTrue(fakeEnhancerReleased)

        // 3. Factory throw sets enhancerInitFailed -> MUST NOT retry on subsequent calls
        var throwFactoryCalls = 0
        val failingEngine = AndroidTtsEngine(context).apply {
            sessionIdProvider = { 99 }
            loudnessBoostFactory = {
                throwFactoryCalls++
                throw UnsupportedOperationException("Device lacks LoudnessEnhancer")
            }
        }
        failingEngine.setVolume(1.8f)
        assertTrue(
            failingEngine.speakSegmentsInternal(
                instance = dummyTts,
                segments = listOf(CueSpeechSegment("First cue.")),
                utteranceId = "cue_f1",
                speakCall = { _, _, _, _, _ -> TextToSpeech.SUCCESS },
            ),
        )
        assertTrue(
            failingEngine.speakSegmentsInternal(
                instance = dummyTts,
                segments = listOf(CueSpeechSegment("Second cue.")),
                utteranceId = "cue_f2",
                speakCall = { _, _, _, _, _ -> TextToSpeech.SUCCESS },
            ),
        )
        assertEquals("enhancerInitFailed must prevent retrying factory", 1, throwFactoryCalls)
        failingEngine.shutdown()

        // 4. setTargetGain throw releases broken enhancer and sets enhancerInitFailed (no retry)
        var gainThrowCalls = 0
        var brokenReleased = false
        val gainThrowEngine = AndroidTtsEngine(context).apply {
            sessionIdProvider = { 101 }
            loudnessBoostFactory = {
                gainThrowCalls++
                object : CueLoudnessBoost {
                    override fun setTargetGain(gainMb: Int) {
                        throw RuntimeException("DSP error")
                    }
                    override var enabled: Boolean = false
                    override fun release() {
                        brokenReleased = true
                    }
                }
            }
        }
        gainThrowEngine.setVolume(1.8f)
        assertTrue(
            gainThrowEngine.speakSegmentsInternal(
                instance = dummyTts,
                segments = listOf(CueSpeechSegment("First gain fail.")),
                utteranceId = "cue_g1",
                speakCall = { _, _, _, _, _ -> TextToSpeech.SUCCESS },
            ),
        )
        assertTrue(brokenReleased)
        assertTrue(
            gainThrowEngine.speakSegmentsInternal(
                instance = dummyTts,
                segments = listOf(CueSpeechSegment("Second gain fail.")),
                utteranceId = "cue_g2",
                speakCall = { _, _, _, _, _ -> TextToSpeech.SUCCESS },
            ),
        )
        assertEquals("setTargetGain throw must prevent retrying factory", 1, gainThrowCalls)
        gainThrowEngine.shutdown()

        // 5. Concurrent setVolume(1.5f) / setVolume(0.8f) + syncLoudnessEnhancer() convergence: final 0.8f leaves enhancer disabled
        val finalEnabled = java.util.concurrent.atomic.AtomicBoolean(false)
        val raceEngine = AndroidTtsEngine(context).apply {
            sessionIdProvider = { 202 }
            loudnessBoostFactory = {
                object : CueLoudnessBoost {
                    override fun setTargetGain(gainMb: Int) = Unit
                    override var enabled: Boolean
                        get() = finalEnabled.get()
                        set(value) {
                            finalEnabled.set(value)
                        }
                    override fun release() {
                        finalEnabled.set(false)
                    }
                }
            }
        }
        val pool = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(2)
        pool.submit {
            repeat(50) { i ->
                raceEngine.setVolume(1.5f)
                raceEngine.speakSegmentsInternal(
                    instance = dummyTts,
                    segments = listOf(CueSpeechSegment("High $i")),
                    utteranceId = "cue_h_$i",
                    speakCall = { _, _, _, _, _ -> TextToSpeech.SUCCESS },
                )
            }
            latch.countDown()
        }
        pool.submit {
            repeat(50) { i ->
                raceEngine.setVolume(0.8f)
                raceEngine.speakSegmentsInternal(
                    instance = dummyTts,
                    segments = listOf(CueSpeechSegment("Low $i")),
                    utteranceId = "cue_l_$i",
                    speakCall = { _, _, _, _, _ -> TextToSpeech.SUCCESS },
                )
            }
            latch.countDown()
        }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        pool.shutdownNow()
        raceEngine.setVolume(0.8f)
        assertTrue(
            raceEngine.speakSegmentsInternal(
                instance = dummyTts,
                segments = listOf(CueSpeechSegment("Converged.")),
                utteranceId = "cue_conv",
                speakCall = { _, _, _, _, _ -> TextToSpeech.SUCCESS },
            ),
        )
        assertFalse("Boost must remain disabled when final cueVolume <= 1.0f", finalEnabled.get())
        raceEngine.shutdown()
        dummyTts.shutdown()
    }

    @Test
    fun `switching from PAUSE_MUSIC to denied DUCK_MUSIC and throwing requestFocus fail closed cleanly`() {
        val focus = CountingAudioFocusController(grantFocus = true)
        val fakeTts = FakeTtsEngine()
        val speaker = VoiceCueSpeaker(fakeTts, focus)

        // Start PAUSE_MUSIC (granted)
        speaker.speak("First pause cue", musicBehavior = CueMusicBehavior.PAUSE_MUSIC)
        assertTrue(focus.active)
        assertEquals(1, focus.requestCount)
        assertEquals(0, focus.abandonCount)

        // Switch to DUCK_MUSIC when denied -> abandons PAUSE_MUSIC, tries DUCK_MUSIC, still speaks, never double-abandons
        focus.grantFocus = false
        speaker.speak("Denied duck cue", musicBehavior = CueMusicBehavior.DUCK_MUSIC)
        assertFalse(focus.active)
        assertEquals(2, focus.requestCount)
        assertEquals(1, focus.abandonCount)
        assertEquals(2, fakeTts.spokenItems.size)
        fakeTts.listener!!.onDone(fakeTts.spokenItems.last().first)
        assertEquals(1, focus.abandonCount)

        // Throwing requestFocus (e.g., OEM SecurityException) fails closed without leaking activeUtteranceId or crashing
        val throwingFocus = object : AudioFocusController {
            var abandonCalls = 0
            override fun requestTransientDuckFocus(): Boolean = throw SecurityException("Denied by OEM")
            override fun requestFocus(behavior: CueMusicBehavior): Boolean = throw SecurityException("Denied by OEM")
            override fun abandonFocus() {
                abandonCalls++
            }
        }
        val safeTts = FakeTtsEngine()
        val safeSpeaker = VoiceCueSpeaker(safeTts, throwingFocus)
        assertTrue(safeSpeaker.speakSegments(listOf(CueSpeechSegment("Cue despite focus exception"))))
        assertEquals(1, safeTts.spokenItems.size)
        assertEquals(0, throwingFocus.abandonCalls)
        safeTts.listener!!.onDone(safeTts.spokenItems.single().first)
        assertEquals(0, throwingFocus.abandonCalls)

        // Throwing requestFocus + speak failure cleans up cleanly
        safeTts.shouldFailSpeak = true
        assertFalse(safeSpeaker.speakSegments(listOf(CueSpeechSegment("Will fail speak"))))
        assertEquals(0, throwingFocus.abandonCalls)
    }

    @Test
    fun `monotonic utteranceGen guard prevents stale onDone or onError from abandoning newer utterance focus`() {
        val focus = CountingAudioFocusController()
        val fakeTts = FakeTtsEngine()
        val speaker = VoiceCueSpeaker(fakeTts, focus)

        // Utterance 1 starts
        speaker.speak("First cue")
        assertTrue(focus.active)
        assertEquals(1, focus.requestCount)
        val id1 = fakeTts.spokenItems[0].first

        // Utterance 2 supersedes Utterance 1 before Utterance 1 finishes
        speaker.speak("Second cue")
        assertEquals(1, focus.requestCount) // Focus still held seamlessly
        assertEquals(0, focus.abandonCount)
        val id2 = fakeTts.spokenItems[1].first

        // Stale callbacks for Utterance 1 MUST NOT abandon focus!
        fakeTts.listener!!.onDone(id1)
        assertTrue(focus.active)
        assertEquals(0, focus.abandonCount)

        fakeTts.listener!!.onError(id1)
        assertTrue(focus.active)
        assertEquals(0, focus.abandonCount)

        // Active callback for Utterance 2 DOES abandon focus
        fakeTts.listener!!.onDone(id2)
        assertFalse(focus.active)
        assertEquals(1, focus.abandonCount)
    }

    @Test
    fun `mute speech rate clamping onError abandon speakTestCue and shutdown behave cleanly`() {
        val focus = CountingAudioFocusController()
        val fakeTts = FakeTtsEngine()
        val speaker = VoiceCueSpeaker(fakeTts, focus)

        // Clamps out-of-range speech rate to [0.75, 1.5]
        speaker.speak("Fast cue", speechRate = 3.0f)
        assertEquals(1.5f, fakeTts.lastSpeechRate!!, 0.0f)
        val fastId = fakeTts.spokenItems.last().first

        // onError on active utterance stops TTS and abandons audio focus
        fakeTts.listener!!.onError(fastId)
        assertFalse(focus.active)
        assertEquals(1, fakeTts.stopCalls)
        assertEquals(1, focus.abandonCount)

        // speakTestCue previews formatted 250m phrase at user's speech rate, gender, and tone
        val settings = UserSettings(
            distanceUnit = DistanceUnit.KM,
            cueSpeechRate = 0.85f,
            cueSpeakDistance = true,
            cueSpeakDuration = false,
            cueSpeakIntervalPace = true,
            cueSpeakAvgPace = true,
            cueVoiceGender = VoiceGender.FEMALE,
            cueVoiceTone = VoiceTone.CALM,
        )
        val phrase = speaker.speakTestCue(settings)
        assertEquals(
            "Point 25 kilometers in. Split pace: 4 minutes 58 seconds per kilometer. Average pace: 5 minutes 1 second per kilometer.",
            phrase,
        )
        assertEquals(VoiceGender.FEMALE, fakeTts.lastVoiceGender)
        assertEquals(VoiceTone.CALM, fakeTts.lastVoiceTone)
        assertEquals(0.85f, fakeTts.lastBaseSpeechRate!!, 0.0f)
        assertEquals(0.85f * 0.92f, fakeTts.lastSpeechRate!!, 1e-5f)
        assertEquals(0.92f + 0.14f, fakeTts.lastPitch!!, 1e-5f)
        assertEquals(
            listOf(
                CueSpeechSegment("Point 25 kilometers in.", pauseAfterMs = 350L),
                CueSpeechSegment("Split pace: 4 minutes 58 seconds per kilometer.", pauseAfterMs = 0L),
                CueSpeechSegment("Average pace: 5 minutes 1 second per kilometer.", pauseAfterMs = 0L),
            ),
            fakeTts.spokenSegmentsHistory.last().second,
        )
        assertTrue(focus.active)

        // Mute immediately stops TTS, abandons focus, and suppresses subsequent cues
        speaker.setMuted(true)
        assertTrue(speaker.isMuted.value)
        assertFalse(focus.active)
        assertEquals(2, fakeTts.stopCalls)
        assertEquals(2, focus.abandonCount)

        val countBeforeMutedSpeak = fakeTts.spokenItems.size
        speaker.speak("Should be ignored while muted")
        assertEquals(countBeforeMutedSpeak, fakeTts.spokenItems.size)

        // Unmute and verify speakFailure abandons focus cleanly
        speaker.setMuted(false)
        fakeTts.shouldFailSpeak = true
        speaker.speak("Will fail to queue")
        assertFalse(focus.active)

        // Shutdown cleans up and blocks future speech
        fakeTts.shouldFailSpeak = false
        speaker.shutdown()
        assertEquals(1, fakeTts.shutdownCalls)
        val countBeforeShutdownSpeak = fakeTts.spokenItems.size
        speaker.speak("After shutdown")
        assertEquals(countBeforeShutdownSpeak, fakeTts.spokenItems.size)
    }

    @Test
    fun `requestTransientDuckFocus failure does not prevent speech or call abandonFocus`() {
        val focus = CountingAudioFocusController(grantFocus = false)
        val fakeTts = FakeTtsEngine()
        val speaker = VoiceCueSpeaker(fakeTts, focus)

        speaker.speak("Cue without audio focus")
        assertEquals(1, focus.requestCount)
        assertFalse(focus.active)
        assertEquals(1, fakeTts.spokenItems.size)
        assertEquals(0, focus.abandonCount)

        val id = fakeTts.spokenItems.single().first
        fakeTts.listener!!.onDone(id)
        assertEquals(0, focus.abandonCount)

        speaker.setMuted(true)
        speaker.shutdown()
        assertEquals(0, focus.abandonCount)
    }

    @Test
    fun `shutdown mid-utterance abandons focus once and ignores late onDone or onError callbacks`() {
        val focus = CountingAudioFocusController()
        val fakeTts = FakeTtsEngine()
        val speaker = VoiceCueSpeaker(fakeTts, focus)

        speaker.speak("Mid-utterance cue")
        val id = fakeTts.spokenItems.single().first
        assertTrue(focus.active)

        speaker.shutdown()
        assertFalse(focus.active)
        assertEquals(1, focus.abandonCount)
        assertEquals(1, fakeTts.stopCalls)
        assertEquals(1, fakeTts.shutdownCalls)

        // Late completion/error callbacks after shutdown must NOT double-abandon focus
        fakeTts.listener!!.onDone(id)
        fakeTts.listener!!.onError(id)
        assertEquals(1, focus.abandonCount)

        // Repeated shutdown is idempotent
        speaker.shutdown()
        assertEquals(1, fakeTts.shutdownCalls)
    }

    @Test
    fun `AndroidTtsEngine init failure cleans up tts and prevents subsequent speak calls from leaking audio focus`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = AndroidTtsEngine(context)
        val focus = CountingAudioFocusController()
        val speaker = VoiceCueSpeaker(engine, focus)

        // First speak creates TextToSpeech instance (pending init) and requests focus
        speaker.speak("First cue before init failure")
        assertTrue(focus.active)
        val lastTts = ShadowTextToSpeech.getLastTextToSpeechInstance()
        assertNotNull(lastTts)

        // Simulate TextToSpeech.OnInitListener receiving ERROR -> must abandon focus immediately & null out tts
        Shadows.shadowOf(lastTts).onInitListener.onInit(TextToSpeech.ERROR)
        assertFalse("Pending utterance focus must be abandoned on init failure", focus.active)
        assertEquals(1, focus.abandonCount)

        // Subsequent speak() calls must immediately return false from AndroidTtsEngine and never leak focus!
        speaker.speak("Second cue after init failure")
        assertFalse("Focus must not leak after TTS init failure", focus.active)
        assertEquals(2, focus.abandonCount)
        assertTrue(Shadows.shadowOf(lastTts).isShutdown)
    }

    @Test
    fun `concurrent speak setMuted and shutdown never speak after shutdown or leave dangling audio focus`() {
        val focus = CountingAudioFocusController()
        val fakeTts = FakeTtsEngine()
        val speaker = VoiceCueSpeaker(fakeTts, focus)

        val executor = Executors.newFixedThreadPool(4)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(3)

        executor.submit {
            startLatch.await()
            repeat(50) { i ->
                speaker.speak("Cue $i")
            }
            doneLatch.countDown()
        }
        executor.submit {
            startLatch.await()
            repeat(50) { i ->
                speaker.setMuted(i % 2 == 0)
            }
            doneLatch.countDown()
        }
        executor.submit {
            startLatch.await()
            Thread.sleep(2)
            speaker.shutdown()
            doneLatch.countDown()
        }

        startLatch.countDown()
        assertTrue(doneLatch.await(5, TimeUnit.SECONDS))
        executor.shutdownNow()

        // After shutdown completes, no speech is active and focus is NOT held
        assertFalse(focus.active)
        val countAtShutdown = fakeTts.spokenItems.size
        speaker.speak("Post shutdown")
        assertEquals(countAtShutdown, fakeTts.spokenItems.size)
        assertFalse(focus.active)
    }

    @Test
    fun `speakAnnouncement holds audio focus across intermediate segment and pause callbacks until final utteranceId completes`() {
        val focus = CountingAudioFocusController()
        val fakeTts = FakeTtsEngine()
        val speaker = VoiceCueSpeaker(fakeTts, focus)

        val settings = UserSettings(
            distanceUnit = DistanceUnit.KM,
            cueSpeakDistance = true,
            cueSpeakDuration = false,
            cueSpeakIntervalPace = true,
            cueSpeakAvgPace = true,
            cueVoiceGender = VoiceGender.MALE,
            cueVoiceTone = VoiceTone.DEEP_COACH,
            cueSpeechRate = 1.0f,
        )
        val announcement = CueAnnouncement(
            triggerMode = CueTriggerMode.DISTANCE,
            distanceMeters = 250.0,
            durationMs = 75_000L,
            intervalPaceSecPerKm = 298.0,
            avgPaceSecPerKm = 301.0,
            currentPaceSecPerKm = null,
            elevationGainMeters = 0.0,
        )

        val segments = speaker.speakAnnouncement(announcement, settings)
        assertEquals(3, segments.size)
        assertEquals(350L, segments[0].pauseAfterMs)
        assertEquals(VoiceGender.MALE, fakeTts.lastVoiceGender)
        assertEquals(VoiceTone.DEEP_COACH, fakeTts.lastVoiceTone)
        assertTrue(focus.active)

        val finalId = fakeTts.spokenSegmentsHistory.single().first
        // Intermediate segment & pause utterance callbacks must NOT abandon focus early
        fakeTts.listener!!.onDone("${finalId}_seg_0")
        fakeTts.listener!!.onDone("${finalId}_pause_0")
        fakeTts.listener!!.onDone("${finalId}_seg_1")
        assertTrue("Focus must remain held across 350ms pause", focus.active)
        assertEquals(0, focus.abandonCount)

        // Final utteranceId releases focus exactly once
        fakeTts.listener!!.onDone(finalId)
        assertFalse(focus.active)
        assertEquals(1, focus.abandonCount)

        // Mute mid-pause immediately abandons focus and ignores late final onDone
        speaker.speakAnnouncement(announcement, settings)
        val secondFinalId = fakeTts.spokenSegmentsHistory.last().first
        assertTrue(focus.active)
        fakeTts.listener!!.onDone("${secondFinalId}_pause_0")
        assertTrue(focus.active)
        speaker.setMuted(true)
        assertFalse(focus.active)
        assertEquals(2, focus.abandonCount)
        fakeTts.listener!!.onDone(secondFinalId)
        assertEquals(2, focus.abandonCount)
    }

    @Test
    fun `AndroidTtsEngine queues multi-segment pause with real utteranceId on final segment and applies voice profile`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = AndroidTtsEngine(context)
        val focus = CountingAudioFocusController()
        val speaker = VoiceCueSpeaker(engine, focus)

        val settings = UserSettings(
            distanceUnit = DistanceUnit.KM,
            cueSpeakDistance = true,
            cueSpeakDuration = false,
            cueSpeakIntervalPace = true,
            cueSpeakAvgPace = true,
            cueVoiceGender = VoiceGender.FEMALE,
            cueVoiceTone = VoiceTone.ENERGETIC,
            cueSpeechRate = 1.0f,
        )

        speaker.speakTestCue(settings)
        val lastTts = ShadowTextToSpeech.getLastTextToSpeechInstance()
        assertNotNull(lastTts)
        val shadowTts = Shadows.shadowOf(lastTts)
        assertTrue(focus.active)

        // Trigger async init SUCCESS -> configures voice/pitch/rate and queues 3 segments + 350ms pause
        shadowTts.onInitListener.onInit(TextToSpeech.SUCCESS)
        assertEquals(
            "Point 25 kilometers in. Split pace: 4 minutes 58 seconds per kilometer. Average pace: 5 minutes 1 second per kilometer.",
            shadowTts.spokenTextList.joinToString(" "),
        )
        assertEquals(
            listOf(
                "Point 25 kilometers in.",
                "Split pace: 4 minutes 58 seconds per kilometer.",
                "Average pace: 5 minutes 1 second per kilometer.",
            ),
            shadowTts.spokenTextList,
        )
        assertEquals(1, shadowTts.queueMode.let { if (it == TextToSpeech.QUEUE_ADD) 1 else 0 })

        // Switch back to DEFAULT gender + NEUTRAL tone cleanly without crashing on Robolectric voices
        speaker.speak("Reset voice.", speechRate = 1.0f, voiceGender = VoiceGender.DEFAULT, voiceTone = VoiceTone.NEUTRAL)
        assertTrue(focus.active)
        speaker.shutdown()
        assertFalse(focus.active)
    }

    @Test
    fun `intermediate segment or pause onError stops TTS and abandons focus while stale errors and intermediate onDone do not`() {
        val focus = CountingAudioFocusController()
        val fakeTts = FakeTtsEngine()
        val speaker = VoiceCueSpeaker(fakeTts, focus)

        val segments = listOf(
            CueSpeechSegment("Point 25 kilometers in.", pauseAfterMs = 350L),
            CueSpeechSegment("Split pace: 4 minutes 58 seconds per kilometer."),
        )

        // 1. Intermediate onDone keeps focus held; stale segment error is ignored; active _seg_0 onError stops & abandons
        assertTrue(speaker.speakSegments(segments))
        val id1 = fakeTts.spokenSegmentsHistory.last().first
        assertTrue(focus.active)

        fakeTts.listener!!.onDone("${id1}_seg_0")
        assertTrue("Intermediate onDone must keep focus held", focus.active)
        assertEquals(0, focus.abandonCount)

        fakeTts.listener!!.onError("cue_0_seg_0")
        assertTrue("Stale segment onError must be ignored", focus.active)
        assertEquals(0, fakeTts.stopCalls)
        assertEquals(0, focus.abandonCount)

        fakeTts.listener!!.onError("${id1}_seg_0")
        assertFalse("Active _seg_0 onError must abandon focus", focus.active)
        assertEquals(1, fakeTts.stopCalls)
        assertEquals(1, focus.abandonCount)

        // Late final onDone after aborted sequence is ignored
        fakeTts.listener!!.onDone(id1)
        assertEquals(1, focus.abandonCount)

        // 2. Active _pause_0 onError also stops TTS and abandons focus
        assertTrue(speaker.speakSegments(segments))
        val id2 = fakeTts.spokenSegmentsHistory.last().first
        assertTrue(focus.active)
        fakeTts.listener!!.onError("${id2}_pause_0")
        assertFalse("Active _pause_0 onError must abandon focus", focus.active)
        assertEquals(2, fakeTts.stopCalls)
        assertEquals(2, focus.abandonCount)

        // 3. Stale _seg_0 error from previous sequence & prefix-similar id do NOT disturb newer sequence
        assertTrue(speaker.speakSegments(segments))
        val id3 = fakeTts.spokenSegmentsHistory.last().first
        fakeTts.listener!!.onError("${id2}_seg_0")
        fakeTts.listener!!.onError("${id3}0_seg_0")
        assertTrue(focus.active)
        assertEquals(2, fakeTts.stopCalls)
        assertEquals(2, focus.abandonCount)

        fakeTts.listener!!.onDone(id3)
        assertFalse(focus.active)
        assertEquals(3, focus.abandonCount)
    }

    @Test
    fun `segment-0 and segment-1 ERROR returns and throwing IPC speak abandon focus without crashing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = AndroidTtsEngine(context)
        val dummyTts = android.speech.tts.TextToSpeech(context) {}
        val segments = listOf(
            CueSpeechSegment("Point 25 kilometers in.", pauseAfterMs = 350L),
            CueSpeechSegment("Split pace: 5 minutes per kilometer."),
        )

        // Segment 0 returns ERROR -> returns false without calling stop()
        var stopCount0 = 0
        val res0 = engine.speakSegmentsInternal(
            instance = dummyTts,
            segments = segments,
            utteranceId = "cue_1",
            speakCall = { _, _, _, _, _ -> TextToSpeech.ERROR },
            stopCall = { stopCount0++ },
        )
        assertFalse(res0)
        assertEquals(0, stopCount0)

        // Segment 1 returns ERROR -> aborts partial queue via stop() and returns false
        var calls1 = 0
        var stopCount1 = 0
        val res1 = engine.speakSegmentsInternal(
            instance = dummyTts,
            segments = segments,
            utteranceId = "cue_2",
            speakCall = { _, _, _, _, _ ->
                calls1++
                if (calls1 == 1) TextToSpeech.SUCCESS else TextToSpeech.ERROR
            },
            stopCall = { stopCount1++ },
        )
        assertFalse(res1)
        assertEquals(2, calls1)
        assertEquals(1, stopCount1)

        // instance.speak throwing RuntimeException -> caught cleanly, stops partial queue, returns false
        var callsThrow = 0
        var stopCountThrow = 0
        val resThrow = engine.speakSegmentsInternal(
            instance = dummyTts,
            segments = segments,
            utteranceId = "cue_3",
            speakCall = { _, _, _, _, _ ->
                callsThrow++
                if (callsThrow == 1) TextToSpeech.SUCCESS else throw RuntimeException("Simulated TTS IPC failure")
            },
            stopCall = { stopCountThrow++ },
        )
        assertFalse(resThrow)
        assertEquals(1, stopCountThrow)

        // VoiceCueSpeaker abandons focus when TtsEngine.speakSegments or applyVoiceProfile throws
        val focus = CountingAudioFocusController()
        val throwingEngine = object : TtsEngine {
            var stopCalls = 0
            var failProfile = false
            var failSpeak = true

            override fun setOnUtteranceCompletedListener(listener: UtteranceListener) = Unit
            override fun setSpeechRate(rate: Float) = Unit
            override fun applyVoiceProfile(gender: VoiceGender, tone: VoiceTone, baseSpeechRate: Float) {
                if (failProfile) throw RuntimeException("Profile IPC dead")
            }
            override fun setLanguage(locale: Locale): Boolean = true
            override fun speak(text: String, utteranceId: String): Boolean = false
            override fun speakSegments(segments: List<CueSpeechSegment>, utteranceId: String): Boolean {
                if (failSpeak) throw IllegalStateException("Speak IPC dead")
                return true
            }
            override fun stop() {
                stopCalls++
            }
            override fun shutdown() = Unit
        }
        val speaker = VoiceCueSpeaker(throwingEngine, focus)

        assertFalse(speaker.speakSegments(segments))
        assertFalse("Throwing speakSegments must abandon focus", focus.active)
        assertEquals(1, throwingEngine.stopCalls)
        assertEquals(1, focus.abandonCount)

        throwingEngine.failProfile = true
        throwingEngine.failSpeak = false
        assertFalse(speaker.speakSegments(segments))
        assertFalse("Throwing applyVoiceProfile must abandon focus", focus.active)
        assertEquals(2, throwingEngine.stopCalls)
        assertEquals(2, focus.abandonCount)

        // Recovers cleanly once IPC succeeds again
        throwingEngine.failProfile = false
        assertTrue(speaker.speakSegments(segments))
        assertTrue(focus.active)
        dummyTts.shutdown()
    }

    @Test
    fun `async onInit SUCCESS after setMuted stop or shutdown never replays stale queued speech`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settings = UserSettings(
            distanceUnit = DistanceUnit.KM,
            cueSpeakDistance = true,
            cueSpeakDuration = false,
            cueSpeakIntervalPace = true,
            cueSpeakAvgPace = true,
        )

        // Case 1: setMuted(true) before async onInit(SUCCESS)
        val engine1 = AndroidTtsEngine(context)
        val focus1 = CountingAudioFocusController()
        val speaker1 = VoiceCueSpeaker(engine1, focus1)
        speaker1.speakTestCue(settings)
        val tts1 = ShadowTextToSpeech.getLastTextToSpeechInstance()
        val shadow1 = Shadows.shadowOf(tts1)
        assertTrue(focus1.active)

        speaker1.setMuted(true)
        assertFalse(focus1.active)
        shadow1.onInitListener.onInit(TextToSpeech.SUCCESS)
        assertTrue("Muted pending cue must never replay on async onInit", shadow1.spokenTextList.isEmpty())
        assertFalse(focus1.active)
        speaker1.shutdown()

        // Case 2: direct engine.stop() before async onInit(SUCCESS)
        val engine2 = AndroidTtsEngine(context)
        engine2.speakSegments(listOf(CueSpeechSegment("Should be cancelled.")), "cue_stop")
        val tts2 = ShadowTextToSpeech.getLastTextToSpeechInstance()
        val shadow2 = Shadows.shadowOf(tts2)
        engine2.stop()
        shadow2.onInitListener.onInit(TextToSpeech.SUCCESS)
        assertTrue("Stopped pending cue must never replay on async onInit", shadow2.spokenTextList.isEmpty())
        engine2.shutdown()

        // Case 3: shutdown() before async onInit(SUCCESS)
        val engine3 = AndroidTtsEngine(context)
        val focus3 = CountingAudioFocusController()
        val speaker3 = VoiceCueSpeaker(engine3, focus3)
        speaker3.speakTestCue(settings)
        val tts3 = ShadowTextToSpeech.getLastTextToSpeechInstance()
        val shadow3 = Shadows.shadowOf(tts3)
        speaker3.shutdown()
        assertFalse(focus3.active)
        shadow3.onInitListener.onInit(TextToSpeech.SUCCESS)
        assertTrue("Shutdown pending cue must never replay on async onInit", shadow3.spokenTextList.isEmpty())
        assertFalse(focus3.active)
    }

    @Test
    fun `custom voice pack plays clips with focus ducking falls back to TTS on missing or duration or failure and stops on mute`() {
        val packDir = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "test_voice_pack_${System.nanoTime()}")
        packDir.mkdirs()
        try {
            val clipsMap = LinkedHashMap<String, String>()
            for (key in CanonicalVoiceClipKeys.ALL_KEYS) {
                val filename = "$key.wav"
                File(packDir, filename).writeBytes(byteArrayOf(0x52, 0x49, 0x46, 0x46))
                clipsMap[key] = filename
            }
            val pack = InstalledVoicePack(
                manifest = VoicePackManifest(1, "alex-coach", "Coach Alex", "alex-kim", "Alex Kim", "2026-12-20T00:00:00Z", clipsMap),
                directory = packDir,
                availableClipKeys = CanonicalVoiceClipKeys.ALL_KEYS,
            )
            val lookup = object : VoicePackLookup {
                var activePack: InstalledVoicePack? = pack
                override fun getPack(packId: String): InstalledVoicePack? =
                    activePack?.takeIf { it.manifest.packId == packId }
            }
            val fakeClipPlayer = object : VoiceClipPlayer {
                var lastSteps: List<ClipPlaybackFileStep>? = null
                var lastId: String? = null
                var lastListener: UtteranceListener? = null
                var lastCueVolume: Float? = null
                var playCalls = 0
                var stopCalls = 0
                var shutdownCalls = 0
                var shouldFail = false

                override fun playSteps(
                    steps: List<ClipPlaybackFileStep>,
                    utteranceId: String,
                    listener: UtteranceListener,
                    cueVolume: Float,
                ): Boolean {
                    if (shouldFail) return false
                    playCalls++
                    lastSteps = steps
                    lastId = utteranceId
                    lastListener = listener
                    lastCueVolume = cueVolume
                    return true
                }

                override fun stop() {
                    stopCalls++
                }

                override fun shutdown() {
                    shutdownCalls++
                }
            }
            val fakeTts = FakeTtsEngine()
            val focus = CountingAudioFocusController()
            val speaker = VoiceCueSpeaker(fakeTts, focus, lookup, fakeClipPlayer)

            val packSettings = UserSettings(
                distanceUnit = DistanceUnit.KM,
                cueSpeakDistance = true,
                cueSpeakDuration = false,
                cueSpeakIntervalPace = true,
                cueSpeakAvgPace = true,
                cueSpeakElevationGain = false,
                cueVoicePackId = "alex-coach",
                cueVolume = 1.7f,
                cueMusicBehavior = CueMusicBehavior.DUCK_MUSIC,
            )
            val announcement = CueAnnouncement(
                triggerMode = CueTriggerMode.DISTANCE,
                distanceMeters = 250.0,
                durationMs = 75_000L,
                intervalPaceSecPerKm = 298.0,
                avgPaceSecPerKm = 301.0,
                currentPaceSecPerKm = null,
                elevationGainMeters = 0.0,
            )

            // 1. Plays custom pack clips (no TTS call), forwards cueVolume and DUCK_MUSIC, holds focus until onDone
            speaker.speakAnnouncement(announcement, packSettings)
            assertEquals(1, fakeClipPlayer.playCalls)
            assertEquals(1.7f, fakeClipPlayer.lastCueVolume!!, 0.0f)
            assertEquals(listOf(CueMusicBehavior.DUCK_MUSIC), focus.requestedBehaviors)
            assertEquals(0, fakeTts.spokenItems.size)
            assertTrue(fakeClipPlayer.lastSteps!!.any { it.pauseMs == 350L })
            assertTrue(focus.active)
            fakeClipPlayer.lastListener!!.onDone(fakeClipPlayer.lastId!!)
            assertFalse(focus.active)

            // 2. Run event uses custom voice pack with MIX (never requests or abandons focus)
            val reqBeforeMix = focus.requestCount
            val abandonBeforeMix = focus.abandonCount
            speaker.speakRunEvent(
                RunEventType.START,
                packSettings.copy(cueVolume = 0.9f, cueMusicBehavior = CueMusicBehavior.MIX),
            )
            assertEquals(2, fakeClipPlayer.playCalls)
            assertEquals(0.9f, fakeClipPlayer.lastCueVolume!!, 0.0f)
            assertEquals(reqBeforeMix, focus.requestCount)
            assertEquals(abandonBeforeMix, focus.abandonCount)
            assertFalse(focus.active)
            assertEquals("run_started.wav", fakeClipPlayer.lastSteps!!.single().file!!.name)
            fakeClipPlayer.lastListener!!.onDone(fakeClipPlayer.lastId!!)
            assertEquals(abandonBeforeMix, focus.abandonCount)

            // Re-acquire PAUSE_MUSIC focus before testing mute
            speaker.speakAnnouncement(
                announcement,
                packSettings.copy(cueMusicBehavior = CueMusicBehavior.PAUSE_MUSIC),
            )
            assertTrue(focus.active)
            assertEquals(CueMusicBehavior.PAUSE_MUSIC, focus.requestedBehaviors.last())

            // 3. Mute stops clip player and abandons focus cleanly
            speaker.setMuted(true)
            assertFalse(focus.active)
            assertTrue(fakeClipPlayer.stopCalls >= 1)
            speaker.setMuted(false)

            // 4. Duration enabled -> seamless TTS fallback
            val playCallsBeforeFallback = fakeClipPlayer.playCalls
            assertEquals(3, playCallsBeforeFallback)
            speaker.speakAnnouncement(announcement, packSettings.copy(cueSpeakDuration = true))
            assertEquals(playCallsBeforeFallback, fakeClipPlayer.playCalls)
            assertEquals(1, fakeTts.spokenItems.size)
            fakeTts.listener!!.onDone(fakeTts.spokenItems.last().first)

            // 5. Clip player returns false -> seamless TTS fallback
            fakeClipPlayer.shouldFail = true
            speaker.speakAnnouncement(announcement, packSettings)
            assertEquals(playCallsBeforeFallback, fakeClipPlayer.playCalls)
            assertEquals(2, fakeTts.spokenItems.size)
            fakeTts.listener!!.onDone(fakeTts.spokenItems.last().first)

            // 6. Missing pack -> seamless TTS fallback
            fakeClipPlayer.shouldFail = false
            lookup.activePack = null
            speaker.speakAnnouncement(announcement, packSettings)
            assertEquals(3, fakeTts.spokenItems.size)
            fakeTts.listener!!.onDone(fakeTts.spokenItems.last().first)
            assertFalse(focus.active)

            // 7. Switching active focus behavior mid-cue abandons old focus and requests new behavior; MIX abandons without re-requesting
            fakeClipPlayer.shouldFail = false
            lookup.activePack = pack
            val reqBeforeSwitch = focus.requestCount
            val abandonBeforeSwitch = focus.abandonCount
            speaker.speakAnnouncement(announcement, packSettings.copy(cueMusicBehavior = CueMusicBehavior.PAUSE_MUSIC))
            assertEquals(reqBeforeSwitch + 1, focus.requestCount)
            assertEquals(abandonBeforeSwitch, focus.abandonCount)
            assertTrue(focus.active)
            speaker.speakAnnouncement(announcement, packSettings.copy(cueMusicBehavior = CueMusicBehavior.DUCK_MUSIC))
            assertEquals(abandonBeforeSwitch + 1, focus.abandonCount)
            assertEquals(reqBeforeSwitch + 2, focus.requestCount)
            assertEquals(CueMusicBehavior.DUCK_MUSIC, focus.requestedBehaviors.last())
            speaker.speakAnnouncement(announcement, packSettings.copy(cueMusicBehavior = CueMusicBehavior.MIX))
            assertEquals(abandonBeforeSwitch + 2, focus.abandonCount)
            assertEquals(reqBeforeSwitch + 2, focus.requestCount)
            assertFalse(focus.active)

            // 8. Shutdown shuts down both clip player and TTS
            speaker.shutdown()
            assertEquals(1, fakeClipPlayer.shutdownCalls)
            assertEquals(1, fakeTts.shutdownCalls)
            assertFalse(focus.active)
        } finally {
            packDir.deleteRecursively()
        }
    }
}
