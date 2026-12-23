package com.robinworld.runtracker.service

import android.media.AudioAttributes
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidVoiceClipPlayerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeClipMediaPlayer(
        override val audioSessionId: Int = 77,
    ) : ClipMediaPlayer {
        var lastLeftVolume: Float? = null
        var lastRightVolume: Float? = null
        var started = AtomicBoolean(false)
        var stopped = AtomicBoolean(false)
        var released = AtomicBoolean(false)
        val startedLatch = CountDownLatch(1)
        val releasedLatch = CountDownLatch(1)
        @Volatile var completionListener: ((ClipMediaPlayer) -> Unit)? = null
        @Volatile var errorListener: ((ClipMediaPlayer, Int, Int) -> Boolean)? = null

        override fun setAudioAttributes(attributes: AudioAttributes) = Unit
        override fun setDataSource(path: String) = Unit
        override fun setVolume(leftVolume: Float, rightVolume: Float) {
            lastLeftVolume = leftVolume
            lastRightVolume = rightVolume
        }
        override fun setOnCompletionListener(listener: ((ClipMediaPlayer) -> Unit)?) {
            completionListener = listener
        }
        override fun setOnErrorListener(listener: ((ClipMediaPlayer, Int, Int) -> Boolean)?) {
            errorListener = listener
        }
        override fun prepare() = Unit
        override fun start() {
            started.set(true)
            startedLatch.countDown()
        }
        override fun stop() {
            stopped.set(true)
        }
        override fun release() {
            released.set(true)
            releasedLatch.countDown()
        }
    }

    private class FakeLoudnessBoost(
        private val throwOnSetGain: Boolean = false,
    ) : CueLoudnessBoost {
        var lastGainMb: Int? = null
        override var enabled: Boolean = false
        val released = AtomicBoolean(false)
        val releasedLatch = CountDownLatch(1)

        override fun setTargetGain(gainMb: Int) {
            if (throwOnSetGain) throw RuntimeException("Simulated LoudnessEnhancer failure")
            lastGainMb = gainMb
        }

        override fun release() {
            released.set(true)
            releasedLatch.countDown()
        }
    }

    private class RecordingUtteranceListener : UtteranceListener {
        val doneLatch = CountDownLatch(1)
        val errorLatch = CountDownLatch(1)
        @Volatile var doneId: String? = null
        @Volatile var errorId: String? = null

        override fun onStart(utteranceId: String) = Unit
        override fun onDone(utteranceId: String) {
            doneId = utteranceId
            doneLatch.countDown()
        }
        override fun onError(utteranceId: String) {
            errorId = utteranceId
            errorLatch.countDown()
        }
    }

    private fun createClipFile(): File = tempFolder.newFile("clip_${System.nanoTime()}.wav").apply {
        writeBytes(byteArrayOf(0x52, 0x49, 0x46, 0x46))
    }

    @Test
    fun `attenuated volume sets MediaPlayer volume without creating LoudnessEnhancer and releases on completion`() {
        val fakePlayer = FakeClipMediaPlayer()
        val enhancerCalls = AtomicInteger(0)
        val player = AndroidVoiceClipPlayer().apply {
            mediaPlayerFactory = { fakePlayer }
            loudnessBoostFactory = {
                enhancerCalls.incrementAndGet()
                FakeLoudnessBoost()
            }
        }
        try {
            val listener = RecordingUtteranceListener()
            assertTrue(
                player.playSteps(
                    steps = listOf(ClipPlaybackFileStep(file = createClipFile())),
                    utteranceId = "u_attenuated",
                    listener = listener,
                    cueVolume = 0.8f,
                ),
            )
            assertTrue(fakePlayer.startedLatch.await(3, TimeUnit.SECONDS))
            assertEquals(0.8f, fakePlayer.lastLeftVolume!!, 0.0f)
            assertEquals(0.8f, fakePlayer.lastRightVolume!!, 0.0f)
            assertEquals(0, enhancerCalls.get())

            fakePlayer.completionListener!!.invoke(fakePlayer)
            assertTrue(fakePlayer.releasedLatch.await(3, TimeUnit.SECONDS))
            assertTrue(listener.doneLatch.await(3, TimeUnit.SECONDS))
            assertEquals("u_attenuated", listener.doneId)
        } finally {
            player.shutdown()
        }
    }

    @Test
    fun `boosted volume attaches LoudnessEnhancer with exact mB gain and releases on completion`() {
        val fakePlayer = FakeClipMediaPlayer(audioSessionId = 88)
        val fakeEnhancer = FakeLoudnessBoost()
        val capturedSessionId = AtomicInteger(-1)
        val player = AndroidVoiceClipPlayer().apply {
            mediaPlayerFactory = { fakePlayer }
            loudnessBoostFactory = { sessionId ->
                capturedSessionId.set(sessionId)
                fakeEnhancer
            }
        }
        try {
            val listener = RecordingUtteranceListener()
            assertTrue(
                player.playSteps(
                    steps = listOf(ClipPlaybackFileStep(file = createClipFile())),
                    utteranceId = "u_boosted",
                    listener = listener,
                    cueVolume = 1.5f,
                ),
            )
            assertTrue(fakePlayer.startedLatch.await(3, TimeUnit.SECONDS))
            assertEquals(1.0f, fakePlayer.lastLeftVolume!!, 0.0f)
            assertEquals(1.0f, fakePlayer.lastRightVolume!!, 0.0f)
            assertEquals(88, capturedSessionId.get())
            assertEquals(600, fakeEnhancer.lastGainMb)
            assertTrue(fakeEnhancer.enabled)

            fakePlayer.completionListener!!.invoke(fakePlayer)
            assertTrue(fakeEnhancer.releasedLatch.await(3, TimeUnit.SECONDS))
            assertTrue(fakePlayer.releasedLatch.await(3, TimeUnit.SECONDS))
            assertFalse(fakeEnhancer.enabled)
            assertTrue(listener.doneLatch.await(3, TimeUnit.SECONDS))
            assertEquals("u_boosted", listener.doneId)
        } finally {
            player.shutdown()
        }
    }

    @Test
    fun `LoudnessEnhancer constructor or setTargetGain throw releases broken enhancer and still plays clip`() {
        // Case 1: factory throws
        val player1 = FakeClipMediaPlayer()
        val clipPlayer1 = AndroidVoiceClipPlayer().apply {
            mediaPlayerFactory = { player1 }
            loudnessBoostFactory = { throw UnsupportedOperationException("No enhancer") }
        }
        try {
            val listener = RecordingUtteranceListener()
            assertTrue(
                clipPlayer1.playSteps(
                    steps = listOf(ClipPlaybackFileStep(file = createClipFile())),
                    utteranceId = "u_ctor_throw",
                    listener = listener,
                    cueVolume = 2.0f,
                ),
            )
            assertTrue(player1.startedLatch.await(3, TimeUnit.SECONDS))
            assertEquals(1.0f, player1.lastLeftVolume!!, 0.0f)
            player1.completionListener!!.invoke(player1)
            assertTrue(listener.doneLatch.await(3, TimeUnit.SECONDS))
        } finally {
            clipPlayer1.shutdown()
        }

        // Case 2: setTargetGain throws -> broken enhancer released cleanly, playback still succeeds
        val player2 = FakeClipMediaPlayer()
        val brokenEnhancer = FakeLoudnessBoost(throwOnSetGain = true)
        val clipPlayer2 = AndroidVoiceClipPlayer().apply {
            mediaPlayerFactory = { player2 }
            loudnessBoostFactory = { brokenEnhancer }
        }
        try {
            val listener = RecordingUtteranceListener()
            assertTrue(
                clipPlayer2.playSteps(
                    steps = listOf(ClipPlaybackFileStep(file = createClipFile())),
                    utteranceId = "u_gain_throw",
                    listener = listener,
                    cueVolume = 1.8f,
                ),
            )
            assertTrue(player2.startedLatch.await(3, TimeUnit.SECONDS))
            assertTrue(brokenEnhancer.released.get())
            assertFalse(brokenEnhancer.enabled)
            player2.completionListener!!.invoke(player2)
            assertTrue(listener.doneLatch.await(3, TimeUnit.SECONDS))
        } finally {
            clipPlayer2.shutdown()
        }
    }

    @Test
    fun `error stop and shutdown release both LoudnessEnhancer and MediaPlayer cleanly`() {
        // Error callback
        val errPlayer = FakeClipMediaPlayer()
        val errEnhancer = FakeLoudnessBoost()
        val clipPlayerErr = AndroidVoiceClipPlayer().apply {
            mediaPlayerFactory = { errPlayer }
            loudnessBoostFactory = { errEnhancer }
        }
        try {
            val listener = RecordingUtteranceListener()
            assertTrue(
                clipPlayerErr.playSteps(
                    steps = listOf(ClipPlaybackFileStep(file = createClipFile())),
                    utteranceId = "u_err",
                    listener = listener,
                    cueVolume = 1.5f,
                ),
            )
            assertTrue(errPlayer.startedLatch.await(3, TimeUnit.SECONDS))
            errPlayer.errorListener!!.invoke(errPlayer, 1, 0)
            assertTrue(errEnhancer.releasedLatch.await(3, TimeUnit.SECONDS))
            assertTrue(errPlayer.releasedLatch.await(3, TimeUnit.SECONDS))
            assertTrue(listener.errorLatch.await(3, TimeUnit.SECONDS))
            assertEquals("u_err", listener.errorId)
        } finally {
            clipPlayerErr.shutdown()
        }

        // stop() mid-playback
        val stopPlayer = FakeClipMediaPlayer()
        val stopEnhancer = FakeLoudnessBoost()
        val clipPlayerStop = AndroidVoiceClipPlayer().apply {
            mediaPlayerFactory = { stopPlayer }
            loudnessBoostFactory = { stopEnhancer }
        }
        try {
            assertTrue(
                clipPlayerStop.playSteps(
                    steps = listOf(ClipPlaybackFileStep(file = createClipFile())),
                    utteranceId = "u_stop",
                    listener = RecordingUtteranceListener(),
                    cueVolume = 1.5f,
                ),
            )
            assertTrue(stopPlayer.startedLatch.await(3, TimeUnit.SECONDS))
            clipPlayerStop.stop()
            assertTrue(stopEnhancer.released.get())
            assertFalse(stopEnhancer.enabled)
            assertTrue(stopPlayer.stopped.get())
            assertTrue(stopPlayer.released.get())
        } finally {
            clipPlayerStop.shutdown()
        }

        // shutdown() mid-playback
        val shutPlayer = FakeClipMediaPlayer()
        val shutEnhancer = FakeLoudnessBoost()
        val clipPlayerShut = AndroidVoiceClipPlayer().apply {
            mediaPlayerFactory = { shutPlayer }
            loudnessBoostFactory = { shutEnhancer }
        }
        assertTrue(
            clipPlayerShut.playSteps(
                steps = listOf(ClipPlaybackFileStep(file = createClipFile())),
                utteranceId = "u_shut",
                listener = RecordingUtteranceListener(),
                cueVolume = 2.0f,
            ),
        )
        assertTrue(shutPlayer.startedLatch.await(3, TimeUnit.SECONDS))
        clipPlayerShut.shutdown()
        assertTrue(shutEnhancer.released.get())
        assertFalse(shutEnhancer.enabled)
        assertTrue(shutPlayer.stopped.get())
        assertTrue(shutPlayer.released.get())
    }
}
