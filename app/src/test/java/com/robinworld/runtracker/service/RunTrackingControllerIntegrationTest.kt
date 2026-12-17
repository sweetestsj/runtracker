package com.robinworld.runtracker.service

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunTrackerDatabase
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.db.TrackPointEntity
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.gps.PolylineEncoder
import com.robinworld.runtracker.domain.gps.RawGpsFix
import com.robinworld.runtracker.domain.tracking.RunSessionState
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RunTrackingControllerIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeClock(var currentMs: Long = 1_700_000_000_000L) : Clock {
        override fun nowMs(): Long = currentMs
    }

    private class FakeRunServiceBridge : RunServiceBridge {
        var startCount = 0
        var stopCount = 0

        override fun startTrackingService() {
            startCount++
        }

        override fun stopTrackingService() {
            stopCount++
        }
    }

    private class RecordingTtsEngine : TtsEngine {
        var listener: UtteranceListener? = null
        val spokenTexts = ArrayList<String>()

        override fun setOnUtteranceCompletedListener(listener: UtteranceListener) {
            this.listener = listener
        }

        override fun setSpeechRate(rate: Float) = Unit
        override fun setLanguage(locale: Locale): Boolean = true
        override fun speak(text: String, utteranceId: String): Boolean {
            spokenTexts.add(text)
            listener?.onDone(utteranceId)
            return true
        }

        override fun stop() = Unit
        override fun shutdown() = Unit
    }

    private class NoopAudioFocusController : AudioFocusController {
        override fun requestTransientDuckFocus(): Boolean = true
        override fun abandonFocus() = Unit
    }

    private lateinit var db: RunTrackerDatabase
    private lateinit var runRepository: RunRepository
    private lateinit var shoeRepository: ShoeRepository
    private lateinit var userSettingsRepository: UserSettingsRepository
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var controllerScope: CoroutineScope
    private lateinit var clock: FakeClock
    private lateinit var serviceBridge: FakeRunServiceBridge
    private lateinit var fakeTts: RecordingTtsEngine
    private lateinit var voiceCueSpeaker: VoiceCueSpeaker
    private lateinit var controller: RunTrackingController

    private val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
    private val baseLat = 37.7749
    private val baseLon = -122.4194

    private fun latAtNorth(meters: Double): Double = baseLat + meters / metersPerDegLat

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, RunTrackerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runRepository = RunRepository(
            database = db,
            runDao = db.runDao(),
            trackPointDao = db.trackPointDao(),
            splitDao = db.splitDao(),
            personalRecordDao = db.personalRecordDao(),
        )
        shoeRepository = ShoeRepository(db, db.shoeDao())

        val dsFile = File(tempFolder.newFolder(), "settings.preferences_pb")
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = dataStoreScope,
            produceFile = { dsFile },
        )
        userSettingsRepository = UserSettingsRepository(dataStore)

        clock = FakeClock()
        serviceBridge = FakeRunServiceBridge()
        fakeTts = RecordingTtsEngine()
        voiceCueSpeaker = VoiceCueSpeaker(fakeTts, NoopAudioFocusController())
        controllerScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        controller = createController()
    }

    private fun createController(): RunTrackingController {
        return RunTrackingController(
            runRepository = runRepository,
            shoeRepository = shoeRepository,
            userSettingsRepository = userSettingsRepository,
            voiceCueSpeaker = voiceCueSpeaker,
            runServiceBridge = serviceBridge,
            clock = clock,
            scope = controllerScope,
        )
    }

    @After
    fun tearDown() {
        controllerScope.cancel()
        dataStoreScope.cancel()
        db.close()
    }

    @Test
    fun `full lifecycle flushes at 5 points and 5 seconds then saves splits PRs and polyline atomically`() =
        runTest {
            val shoeId = shoeRepository.insertShoe(
                ShoeEntity(name = "Pegasus 41", isDefault = true, createdAtMs = 1_000L),
            )

            controller.startNewRun()
            val runId = controller.liveState.value.activeRunId!!
            assertEquals(RunSessionState.RECORDING, controller.liveState.value.sessionState)
            assertEquals(shoeId, controller.liveState.value.selectedShoeId)
            assertEquals(1, serviceBridge.startCount)

            // 4 points at 4 m/s -> buffered in memory, not flushed yet (< 5 points and < 5s)
            for (i in 0..3) {
                clock.currentMs += 1_000L
                controller.onLocationFix(
                    RawGpsFix(
                        timestampMs = clock.currentMs,
                        latitude = latAtNorth(i * 4.0),
                        longitude = baseLon,
                        altitudeMeters = 50.0,
                        accuracyMeters = 4f,
                        reportedSpeedMps = 4.0f,
                    ),
                )
            }
            assertEquals(0, runRepository.countTrackPoints(runId))

            // 5th point -> triggers 5-point batch flush!
            clock.currentMs += 50_000L
            controller.onLocationFix(
                RawGpsFix(
                    timestampMs = clock.currentMs,
                    latitude = latAtNorth(212.0), // +200m in 50s = 4.0 m/s
                    longitude = baseLon,
                    altitudeMeters = 52.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            )
            assertEquals(5, runRepository.countTrackPoints(runId))

            // Add 2 more points (< 5) reaching 1212m with >5s spacing -> triggers time-based flush!
            for (step in 1..2) {
                clock.currentMs += 125_000L
                controller.onLocationFix(
                    RawGpsFix(
                        timestampMs = clock.currentMs,
                        latitude = latAtNorth(212.0 + step * 500.0), // +500m in 125s = 4.0 m/s
                        longitude = baseLon,
                        altitudeMeters = 55.0,
                        accuracyMeters = 4f,
                        reportedSpeedMps = 4.0f,
                    ),
                )
            }
            assertEquals(7, runRepository.countTrackPoints(runId))

            // Pause, verify status persisted as PAUSED, then Resume
            clock.currentMs += 1_000L
            controller.pauseRun()
            assertEquals(RunSessionState.PAUSED, controller.liveState.value.sessionState)
            assertEquals(RunStatus.PAUSED, runRepository.getRunById(runId)?.status)

            clock.currentMs += 10_000L
            controller.resumeRun()
            assertEquals(RunSessionState.RECORDING, controller.liveState.value.sessionState)
            assertEquals(RunStatus.IN_PROGRESS, runRepository.getRunById(runId)?.status)

            // Finish and verify Post-Run summary & New PR flags
            clock.currentMs += 1_000L
            controller.finishRun()
            assertEquals(1, serviceBridge.stopCount)
            val postRun = controller.liveState.value.postRunSummary
            assertNotNull(postRun)
            assertEquals(listOf("400M", "1K"), postRun!!.newPrs.map { it.distanceKey })

            // Save completed run
            controller.saveCompletedRun(
                title = "Evening Threshold",
                runType = RunType.TEMPO,
                shoeId = shoeId,
                notes = "Felt strong",
            )
            assertEquals(RunSessionState.IDLE, controller.liveState.value.sessionState)
            assertNull(controller.liveState.value.postRunSummary)

            val savedRun = runRepository.getRunById(runId)!!
            assertEquals(RunStatus.COMPLETED, savedRun.status)
            assertEquals("Evening Threshold", savedRun.title)
            assertEquals(RunType.TEMPO, savedRun.runType)
            assertEquals("Felt strong", savedRun.notes)
            assertTrue(PolylineEncoder.decode(savedRun.encodedPolyline!!).size >= 5)
            assertTrue(runRepository.observeSplits(runId, DistanceUnit.KM).first().isNotEmpty())
            assertTrue(runRepository.observeSplits(runId, DistanceUnit.MILE).first().isNotEmpty())
            assertNotNull(runRepository.getCurrentBestPr("1K"))
            assertEquals(runId, runRepository.getCurrentBestPr("1K")!!.runId)
        }

    @Test
    fun `crash recovery supports Resume FinishAndSave and Discard across fresh controller instances`() =
        runTest {
            // Seed an interrupted PAUSED run with 2 trackpoints in Room
            val runId = runRepository.insertRun(
                RunEntity(
                    status = RunStatus.PAUSED,
                    startedAtMs = 1_000L,
                    elapsedTimeMs = 150_000L,
                    movingTimeMs = 120_000L,
                    distanceMeters = 500.0,
                ),
            )
            runRepository.insertTrackPoints(
                listOf(
                    TrackPointEntity(
                        runId = runId,
                        sequenceIndex = 0,
                        segmentIndex = 0,
                        timestampMs = 1_000L,
                        latitude = latAtNorth(0.0),
                        longitude = baseLon,
                        accuracyMeters = 4f,
                        speedMps = 4.0f,
                        cumulativeDistanceMeters = 0.0,
                        isMoving = true,
                    ),
                    TrackPointEntity(
                        runId = runId,
                        sequenceIndex = 1,
                        segmentIndex = 0,
                        timestampMs = 121_000L,
                        latitude = latAtNorth(500.0),
                        longitude = baseLon,
                        accuracyMeters = 4f,
                        speedMps = 4.0f,
                        cumulativeDistanceMeters = 500.0,
                        isMoving = true,
                    ),
                ),
            )

            // 1. Fresh controller detects recoverable run
            controller.checkForRecoverableRun()
            val prompt = controller.liveState.value.recoverableRun
            assertNotNull(prompt)
            assertEquals(runId, prompt!!.runId)
            assertTrue(prompt.wasPaused)
            assertEquals(2, prompt.pointCount)

            // 2. Resume recovered run and record up to 1100m
            clock.currentMs = 160_000L
            controller.resumeRecoveredRun(runId)
            assertNull(controller.liveState.value.recoverableRun)
            assertEquals(RunSessionState.RECORDING, controller.liveState.value.sessionState)
            assertEquals(500.0, controller.liveState.value.snapshot.distanceMeters, 1.0)

            clock.currentMs = 161_000L
            controller.onLocationFix(
                RawGpsFix(161_000L, latAtNorth(500.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            )
            clock.currentMs = 311_000L
            controller.onLocationFix(
                RawGpsFix(311_000L, latAtNorth(1_100.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            )
            controller.finishRun()
            controller.saveCompletedRun("Recovered Run", RunType.EASY, null, "")
            assertEquals(RunStatus.COMPLETED, runRepository.getRunById(runId)?.status)
            assertEquals(1_100.0, runRepository.getRunById(runId)!!.distanceMeters, 3.0)

            // 3. Test Finish & Save directly from crash prompt
            val runId2 = runRepository.insertRun(
                RunEntity(
                    status = RunStatus.IN_PROGRESS,
                    startedAtMs = 500_000L,
                    elapsedTimeMs = 100_000L,
                    movingTimeMs = 100_000L,
                    distanceMeters = 450.0,
                ),
            )
            runRepository.insertTrackPoints(
                listOf(
                    TrackPointEntity(runId = runId2, sequenceIndex = 0, timestampMs = 500_000L, latitude = latAtNorth(0.0), longitude = baseLon, accuracyMeters = 4f, cumulativeDistanceMeters = 0.0),
                    TrackPointEntity(runId = runId2, sequenceIndex = 1, timestampMs = 600_000L, latitude = latAtNorth(450.0), longitude = baseLon, accuracyMeters = 4f, cumulativeDistanceMeters = 450.0),
                ),
            )
            controller.checkForRecoverableRun()
            assertEquals(runId2, controller.liveState.value.recoverableRun?.runId)
            clock.currentMs = 605_000L
            controller.finishRecoveredRun(runId2)
            assertNotNull(controller.liveState.value.postRunSummary)

            // Discard from post-run screen deletes run + track points cleanly
            controller.discardCurrentRun()
            assertNull(runRepository.getRunById(runId2))
            assertEquals(0, runRepository.countTrackPoints(runId2))
        }

    @Test
    fun `live DataStore settings updates sync into RunTrackingController and explicit No shoe overrides default`() =
        runTest {
            val shoeId = shoeRepository.insertShoe(
                ShoeEntity(name = "Default Shoe", isDefault = true, createdAtMs = 1_000L),
            )

            // Explicit No shoe selection must survive startNewRun without falling back to default shoe
            controller.setSelectedShoe(null)
            controller.startNewRun()
            assertNull(controller.liveState.value.selectedShoeId)
            assertFalse(shoeId == controller.liveState.value.selectedShoeId)

            // Live DataStore update propagates to controller settings
            userSettingsRepository.setCueTriggerMode(CueTriggerMode.TIME)
            userSettingsRepository.setCueTimeIntervalSeconds(45)
            // Poll briefly on deterministic unconfined/IO DataStore write completion
            var synced = false
            for (attempt in 1..40) {
                if (controller.liveState.value.settings.cueTriggerMode == CueTriggerMode.TIME &&
                    controller.liveState.value.settings.cueTimeIntervalSeconds == 45
                ) {
                    synced = true
                    break
                }
                kotlinx.coroutines.delay(25L)
            }
            assertTrue("Expected DataStore changes to sync live to RunTrackingController", synced)

            controller.discardCurrentRun()
        }

    @Test
    fun `sessionGen guard prevents stale recovery check or double start from overwriting active run`() =
        runTest {
            val staleRunId = runRepository.insertRun(
                RunEntity(status = RunStatus.IN_PROGRESS, startedAtMs = 500L, distanceMeters = 300.0),
            )

            controller.startNewRun()
            val activeRunId = controller.liveState.value.activeRunId!!
            assertTrue(activeRunId != staleRunId)

            // Calling startNewRun again while RECORDING is a safe no-op
            controller.startNewRun()
            assertEquals(activeRunId, controller.liveState.value.activeRunId)

            // Calling checkForRecoverableRun while active MUST NOT surface stale recovery dialog
            controller.checkForRecoverableRun()
            assertNull(controller.liveState.value.recoverableRun)
            assertEquals(RunSessionState.RECORDING, controller.liveState.value.sessionState)

            controller.discardCurrentRun()
            runRepository.deleteRunById(staleRunId)
        }
}
