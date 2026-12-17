package com.robinworld.runtracker.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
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
        val spokenItems = ArrayList<Pair<String, String>>() // utteranceId to text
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

        override fun setLanguage(locale: Locale): Boolean = true

        override fun speak(text: String, utteranceId: String): Boolean {
            if (shouldFailSpeak || isStoppedOrShutdown) return false
            spokenItems.add(utteranceId to text)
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

        override fun requestTransientDuckFocus(): Boolean {
            requestCount++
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
    fun `real AndroidAudioFocusController requests transient duck focus with guidance speech attributes and abandons on done`() {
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
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, focusRequest.focusGain)
        assertEquals(
            AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
            focusRequest.audioAttributes.usage,
        )
        assertEquals(
            AudioAttributes.CONTENT_TYPE_SPEECH,
            focusRequest.audioAttributes.contentType,
        )
        assertEquals(1.25f, fakeTts.lastSpeechRate!!, 0.0f)
        assertEquals(1, fakeTts.spokenItems.size)
        assertNull(shadowAudio.lastAbandonedAudioFocusRequest)

        val firstId = fakeTts.spokenItems.single().first
        fakeTts.listener!!.onDone(firstId)
        assertNotNull(shadowAudio.lastAbandonedAudioFocusRequest)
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

        // onError on active utterance abandons audio focus
        fakeTts.listener!!.onError(fastId)
        assertFalse(focus.active)
        assertEquals(1, focus.abandonCount)

        // speakTestCue previews formatted phrase at user's speech rate
        val settings = UserSettings(
            distanceUnit = DistanceUnit.KM,
            cueSpeechRate = 0.85f,
            cueSpeakDistance = true,
            cueSpeakDuration = true,
            cueSpeakIntervalPace = false,
            cueSpeakAvgPace = false,
        )
        val phrase = speaker.speakTestCue(settings)
        assertEquals("Distance 1.5 kilometers. Time 7 minutes 32 seconds.", phrase)
        assertEquals(0.85f, fakeTts.lastSpeechRate!!, 0.0f)
        assertTrue(focus.active)

        // Mute immediately stops TTS, abandons focus, and suppresses subsequent cues
        speaker.setMuted(true)
        assertTrue(speaker.isMuted.value)
        assertFalse(focus.active)
        assertEquals(1, fakeTts.stopCalls)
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
}
