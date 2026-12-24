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
import com.robinworld.runtracker.data.prefs.VoiceGender
import com.robinworld.runtracker.data.prefs.VoiceTone
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.data.weather.WeatherClient
import com.robinworld.runtracker.domain.audio.CueSpeechSegment
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.gps.PolylineEncoder
import com.robinworld.runtracker.domain.gps.RawGpsFix
import com.robinworld.runtracker.domain.tracking.RunSessionState
import com.robinworld.runtracker.domain.weather.WeatherLoadState
import com.robinworld.runtracker.domain.weather.WeatherSnapshot
import com.robinworld.runtracker.ui.record.RecordViewModel
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import org.robolectric.Shadows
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
        val spokenSegments = ArrayList<List<CueSpeechSegment>>()
        var lastVoiceGender: VoiceGender? = null
        var lastVoiceTone: VoiceTone? = null

        override fun setOnUtteranceCompletedListener(listener: UtteranceListener) {
            this.listener = listener
        }

        override fun setSpeechRate(rate: Float) = Unit
        override fun applyVoiceProfile(
            gender: VoiceGender,
            tone: VoiceTone,
            baseSpeechRate: Float,
        ) {
            lastVoiceGender = gender
            lastVoiceTone = tone
        }
        override fun setLanguage(locale: Locale): Boolean = true
        override fun speak(text: String, utteranceId: String): Boolean {
            return speakSegments(listOf(CueSpeechSegment(text)), utteranceId)
        }
        override fun speakSegments(segments: List<CueSpeechSegment>, utteranceId: String): Boolean {
            spokenSegments.add(segments)
            spokenTexts.add(segments.joinToString(" ") { it.text })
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

    private class EmptyLocationClient : LocationClient {
        override fun locationUpdates(
            intervalMs: Long,
            minUpdateDistanceMeters: Float,
            includeLastKnownIfFresh: Boolean,
        ): Flow<RawGpsFix> = emptyFlow()
    }

    private class FakeWeatherClient : WeatherClient {
        var handler: suspend (Double, Double) -> WeatherSnapshot? = { _, _ -> null }
        var callCount: Int = 0

        override suspend fun fetchCurrentWeather(latitude: Double, longitude: Double): WeatherSnapshot? {
            callCount++
            return handler(latitude, longitude)
        }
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
    private lateinit var fakeWeatherClient: FakeWeatherClient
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
        fakeWeatherClient = FakeWeatherClient()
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
            weatherClient = fakeWeatherClient,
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
    fun `IN_PROGRESS crash recovery across 1 hour gap does not inflate movingTimeMs on Resume or FinishAndSave and enforces segment break`() =
        runTest {
            val shoeId = shoeRepository.insertShoe(
                ShoeEntity(name = "Recovered Shoe", createdAtMs = 1_000L),
            )
            val run1 = runRepository.insertRun(
                RunEntity(
                    status = RunStatus.IN_PROGRESS,
                    startedAtMs = 1_000L,
                    elapsedTimeMs = 60_000L,
                    movingTimeMs = 60_000L,
                    distanceMeters = 240.0,
                    shoeId = shoeId,
                ),
            )
            runRepository.insertTrackPoints(
                listOf(
                    TrackPointEntity(
                        runId = run1,
                        sequenceIndex = 0,
                        segmentIndex = 0,
                        timestampMs = 1_000L,
                        latitude = latAtNorth(0.0),
                        longitude = baseLon,
                        accuracyMeters = 4f,
                        cumulativeDistanceMeters = 0.0,
                    ),
                    TrackPointEntity(
                        runId = run1,
                        sequenceIndex = 1,
                        segmentIndex = 0,
                        timestampMs = 61_000L,
                        latitude = latAtNorth(240.0),
                        longitude = baseLon,
                        accuracyMeters = 4f,
                        cumulativeDistanceMeters = 240.0,
                    ),
                ),
            )

            // Advance clock by +1 hour across crash
            clock.currentMs = 61_000L + 3_600_000L
            controller.resumeRecoveredRun(run1)
            assertEquals(RunSessionState.RECORDING, controller.liveState.value.sessionState)
            assertEquals(60_000L, controller.liveState.value.snapshot.movingTimeMs)

            // 1s tick must advance movingTimeMs by 1s only (never +1 hour!)
            clock.currentMs += 1_000L
            controller.onTick()
            assertEquals(61_000L, controller.liveState.value.snapshot.movingTimeMs)

            // Next fix 500m north starts segment 1 without IMPOSSIBLE_SPEED or teleport distance
            clock.currentMs += 1_000L
            controller.onLocationFix(
                RawGpsFix(
                    timestampMs = clock.currentMs,
                    latitude = latAtNorth(740.0),
                    longitude = baseLon,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            )
            assertEquals(1, controller.liveState.value.snapshot.lastPoint?.segmentIndex)
            assertEquals(240.0, controller.liveState.value.snapshot.distanceMeters, 1.0)
            controller.discardCurrentRun()

            // Second IN_PROGRESS run recovered via Finish & Save across +1 hour gap
            val run2 = runRepository.insertRun(
                RunEntity(
                    status = RunStatus.IN_PROGRESS,
                    startedAtMs = 1_000L,
                    elapsedTimeMs = 60_000L,
                    movingTimeMs = 60_000L,
                    distanceMeters = 240.0,
                    shoeId = shoeId,
                ),
            )
            runRepository.insertTrackPoints(
                listOf(
                    TrackPointEntity(runId = run2, sequenceIndex = 0, segmentIndex = 0, timestampMs = 1_000L, latitude = latAtNorth(0.0), longitude = baseLon, accuracyMeters = 4f, cumulativeDistanceMeters = 0.0),
                    TrackPointEntity(runId = run2, sequenceIndex = 1, segmentIndex = 0, timestampMs = 61_000L, latitude = latAtNorth(240.0), longitude = baseLon, accuracyMeters = 4f, cumulativeDistanceMeters = 240.0),
                ),
            )
            clock.currentMs = 61_000L + 3_600_000L
            controller.finishRecoveredRun(run2)
            val summary = controller.liveState.value.postRunSummary!!
            assertEquals(60_000L, summary.movingTimeMs)
            assertEquals(60_000L, summary.elapsedTimeMs)
            assertEquals(RunStatus.PAUSED, runRepository.getRunById(run2)?.status)
            assertEquals(shoeId, runRepository.getRunById(run2)?.shoeId)
            controller.discardCurrentRun()
        }

    @Test
    fun `rapid Start Finish Discard Start rejects stale GPS fix from discarded run`() = runTest {
        clock.currentMs = 1_700_000_000_000L
        controller.startNewRun()
        clock.currentMs = 1_700_000_001_000L
        controller.onLocationFix(
            RawGpsFix(1_700_000_001_000L, latAtNorth(0.0), baseLon, accuracyMeters = 4f),
        )
        clock.currentMs = 1_700_000_005_000L
        controller.finishRun()
        controller.discardCurrentRun()

        // Start Run 2
        clock.currentMs = 1_700_000_010_000L
        controller.startNewRun()
        val run2Id = controller.liveState.value.activeRunId!!

        // Stale fix from Run 1 arrives during Run 2 -> must be ignored cleanly
        controller.onLocationFix(
            RawGpsFix(1_700_000_001_000L, latAtNorth(5_000.0), baseLon, accuracyMeters = 4f),
        )
        assertEquals(0, controller.liveState.value.snapshot.trackPointCount)
        assertEquals(0.0, controller.liveState.value.snapshot.distanceMeters, 0.0)

        // Fresh fix for Run 2 accepted cleanly
        clock.currentMs = 1_700_000_012_000L
        controller.onLocationFix(
            RawGpsFix(1_700_000_012_000L, latAtNorth(100.0), baseLon, accuracyMeters = 4f),
        )
        assertEquals(1, controller.liveState.value.snapshot.trackPointCount)
        assertEquals(0.0, controller.liveState.value.snapshot.distanceMeters, 0.0)
        assertEquals(run2Id, controller.liveState.value.activeRunId)
        controller.discardCurrentRun()
    }

    @Test
    fun `Room flush failure keeps controller and loops alive and retries idempotently without duplicates`() =
        runTest {
            controller.startNewRun()
            val runId = controller.liveState.value.activeRunId!!

            // Inject SQLite failure on runs UPDATE
            val sqliteDb = db.openHelper.writableDatabase
            sqliteDb.execSQL(
                "CREATE TRIGGER fail_controller_flush BEFORE UPDATE ON runs " +
                    "BEGIN SELECT RAISE(ABORT, 'sqlite write failed'); END;",
            )

            // Deliver 5 points -> triggers 5-point batch flush that fails inside transaction
            for (i in 0..4) {
                clock.currentMs += 1_000L
                controller.onLocationFix(
                    RawGpsFix(
                        timestampMs = clock.currentMs,
                        latitude = latAtNorth(i * 4.0),
                        longitude = baseLon,
                        accuracyMeters = 4f,
                        reportedSpeedMps = 4.0f,
                    ),
                )
            }

            // Session must stay active, errorMessage surfaced, 0 partial rows persisted
            assertEquals(RunSessionState.RECORDING, controller.liveState.value.sessionState)
            assertNotNull(controller.liveState.value.errorMessage)
            assertEquals(0, runRepository.countTrackPoints(runId))

            // Recover DB and deliver 6th fix -> retries flush of all 6 points cleanly with zero duplicates
            sqliteDb.execSQL("DROP TRIGGER fail_controller_flush;")
            clock.currentMs += 1_000L
            controller.onLocationFix(
                RawGpsFix(
                    timestampMs = clock.currentMs,
                    latitude = latAtNorth(20.0),
                    longitude = baseLon,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            )

            assertNull(controller.liveState.value.errorMessage)
            val savedPoints = runRepository.getTrackPoints(runId)
            assertEquals(listOf(0, 1, 2, 3, 4, 5), savedPoints.map { it.sequenceIndex })
            controller.discardCurrentRun()
        }

    private suspend fun awaitOnMain(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (!predicate()) {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    Thread.sleep(10L)
                }
            }
        }
        assertTrue("Timed out waiting for main looper / background condition", predicate())
    }

    @Test
    fun `live DataStore settings updates sync into RunTrackingController and explicit No shoe overrides default`() =
        runTest {
            val shoeId = shoeRepository.insertShoe(
                ShoeEntity(name = "Default Shoe", isDefault = true, createdAtMs = 1_000L),
            )

            // Recreating RecordViewModel while IDLE must preserve explicit "No shoe" selection
            val store1 = androidx.lifecycle.ViewModelStore()
            val factory = object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                    return RecordViewModel(controller, shoeRepository, userSettingsRepository, EmptyLocationClient()) as T
                }
            }
            val vm1 = androidx.lifecycle.ViewModelProvider(store1, factory)[RecordViewModel::class.java]
            awaitOnMain { controller.liveState.value.selectedShoeId == shoeId }

            vm1.selectPreRunShoe(null)
            awaitOnMain {
                controller.liveState.value.selectedShoeId == null &&
                    controller.liveState.value.hasExplicitShoeSelection
            }
            store1.clear()

            val store2 = androidx.lifecycle.ViewModelStore()
            val vm2 = androidx.lifecycle.ViewModelProvider(store2, factory)[RecordViewModel::class.java]
            val collectJob = kotlinx.coroutines.CoroutineScope(Dispatchers.Main.immediate).launch {
                vm2.uiState.collect {}
            }
            awaitOnMain { vm2.uiState.value.activeShoes.isNotEmpty() }
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertNull(controller.liveState.value.selectedShoeId)
            collectJob.cancel()
            store2.clear()

            controller.startNewRun()
            assertNull(controller.liveState.value.selectedShoeId)
            assertFalse(shoeId == controller.liveState.value.selectedShoeId)

            // Live DataStore update propagates to controller settings and voice cues
            userSettingsRepository.setCueTriggerMode(CueTriggerMode.TIME)
            userSettingsRepository.setCueTimeIntervalSeconds(45)
            userSettingsRepository.setDistanceUnit(DistanceUnit.MILE)
            userSettingsRepository.setCueVoiceGender(VoiceGender.MALE)
            userSettingsRepository.setCueVoiceTone(VoiceTone.CRISP)
            awaitOnMain {
                controller.liveState.value.settings.cueTriggerMode == CueTriggerMode.TIME &&
                    controller.liveState.value.settings.cueTimeIntervalSeconds == 45 &&
                    controller.liveState.value.settings.distanceUnit == DistanceUnit.MILE &&
                    controller.liveState.value.settings.cueVoiceGender == VoiceGender.MALE &&
                    controller.liveState.value.settings.cueVoiceTone == VoiceTone.CRISP
            }

            // Advance moving GPS track >= 45s so TIME cue speaks in miles
            controller.onLocationFix(
                RawGpsFix(
                    timestampMs = clock.currentMs,
                    latitude = latAtNorth(0.0),
                    longitude = baseLon,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            )
            clock.currentMs += 46_000L
            controller.onLocationFix(
                RawGpsFix(
                    timestampMs = clock.currentMs,
                    latitude = latAtNorth(184.0),
                    longitude = baseLon,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            )
            assertTrue(
                "Expected spoken cue to use miles/per mile, got: ${fakeTts.spokenTexts}",
                fakeTts.spokenTexts.any { it.contains("mile") && it.contains("in.") },
            )
            assertEquals(VoiceGender.MALE, fakeTts.lastVoiceGender)
            assertEquals(VoiceTone.CRISP, fakeTts.lastVoiceTone)
            assertEquals(350L, fakeTts.spokenSegments.last().first().pauseAfterMs)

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

    @Test
    fun `finishRun delivers instant 500m splits and Loading weather then persists Loaded weather into Room`() =
        runTest {
            val gate = CompletableDeferred<WeatherSnapshot?>()
            fakeWeatherClient.handler = { _, _ -> gate.await() }

            controller.startNewRun()
            val runId = controller.liveState.value.activeRunId!!
            controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(0.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4f))
            clock.currentMs += 125_000L
            controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(500.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4f))
            clock.currentMs += 125_000L
            controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(1_000.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4f))

            // Instant deterministic baseline returns immediately with 500m splits and Loading weather
            controller.finishRun()
            val initialSummary = controller.liveState.value.postRunSummary!!
            assertEquals(2, initialSummary.intervalSplits500m.size)
            assertEquals(WeatherLoadState.Loading, initialSummary.weatherState)
            assertEquals(0.0, initialSummary.runBearingDeg!!, 0.5)

            // Resolve async weather fetch -> state updates to Loaded and persists on Save
            val fetched = WeatherSnapshot(
                temperatureC = 17.5,
                feelsLikeC = 16.0,
                humidityPct = 60,
                windSpeedKmh = 18.0,
                windGustsKmh = 26.0,
                windDirectionDeg = 0.0,
                weatherCode = 2,
            )
            gate.complete(fetched)
            awaitOnMain {
                controller.liveState.value.postRunSummary?.weatherState is WeatherLoadState.Loaded
            }

            controller.saveCompletedRun("Windy Run", RunType.EASY, null, "Headwind out")
            val saved = runRepository.getRunById(runId)!!
            assertEquals(17.5, saved.weatherTempC!!, 1e-9)
            assertEquals(16.0, saved.weatherFeelsLikeC!!, 1e-9)
            assertEquals(60, saved.weatherHumidityPct)
            assertEquals(18.0, saved.weatherWindSpeedKmh!!, 1e-9)
            assertEquals(26.0, saved.weatherWindGustsKmh!!, 1e-9)
            assertEquals(0.0, saved.weatherWindDirectionDeg!!, 1e-9)
            assertEquals(2, saved.weatherCode)
        }

    @Test
    fun `weatherGen guard prevents stale fetch from discarded run overwriting newer run and offline throws degrade to Unavailable`() =
        runTest {
            val staleGate = CompletableDeferred<WeatherSnapshot?>()
            val freshWeather = WeatherSnapshot(
                temperatureC = 22.0,
                windSpeedKmh = 9.0,
                windDirectionDeg = 180.0,
                weatherCode = 0,
            )
            val staleWeather = WeatherSnapshot(
                temperatureC = 1.0,
                windSpeedKmh = 40.0,
                windDirectionDeg = 90.0,
                weatherCode = 95,
            )

            // Run 1 weather hangs
            fakeWeatherClient.handler = { _, _ -> staleGate.await() }
            controller.startNewRun()
            controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(0.0), baseLon, accuracyMeters = 4f))
            clock.currentMs += 10_000L
            controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(40.0), baseLon, accuracyMeters = 4f))
            controller.finishRun()
            assertEquals(WeatherLoadState.Loading, controller.liveState.value.postRunSummary?.weatherState)
            controller.discardCurrentRun()

            // Run 2 finishes with fresh weather
            fakeWeatherClient.handler = { _, _ -> freshWeather }
            controller.startNewRun()
            clock.currentMs += 10_000L
            controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(0.0), baseLon, accuracyMeters = 4f))
            clock.currentMs += 10_000L
            controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(40.0), baseLon, accuracyMeters = 4f))
            controller.finishRun()
            awaitOnMain {
                controller.liveState.value.postRunSummary?.weatherState == WeatherLoadState.Loaded(freshWeather)
            }

            // Now release stale Run 1 response -> MUST NOT overwrite Run 2's weather!
            staleGate.complete(staleWeather)
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(
                WeatherLoadState.Loaded(freshWeather),
                controller.liveState.value.postRunSummary?.weatherState,
            )
            controller.discardCurrentRun()

            // Offline exception degrades cleanly to Unavailable and saves with null weather
            fakeWeatherClient.handler = { _, _ -> throw IOException("offline") }
            controller.startNewRun()
            val run3Id = controller.liveState.value.activeRunId!!
            clock.currentMs += 10_000L
            controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(0.0), baseLon, accuracyMeters = 4f))
            clock.currentMs += 10_000L
            controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(40.0), baseLon, accuracyMeters = 4f))
            controller.finishRun()
            awaitOnMain {
                controller.liveState.value.postRunSummary?.weatherState == WeatherLoadState.Unavailable
            }
            controller.saveCompletedRun("Offline Run", RunType.EASY, null, "")
            val savedOffline = runRepository.getRunById(run3Id)!!
            assertNull(savedOffline.weatherTempC)
            assertNull(savedOffline.weatherCode)
        }

    @Test
    fun `overlapping Finish Discard Start Finish on concurrent dispatcher never cancels or overwrites Run 2 weather`() =
        runTest {
            val concurrentScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val concurrentWeatherClient = FakeWeatherClient()
            val concurrentController = RunTrackingController(
                runRepository = runRepository,
                shoeRepository = shoeRepository,
                userSettingsRepository = userSettingsRepository,
                voiceCueSpeaker = voiceCueSpeaker,
                runServiceBridge = serviceBridge,
                clock = clock,
                weatherClient = concurrentWeatherClient,
                scope = concurrentScope,
            )
            try {
                val run1Started = CompletableDeferred<Unit>()
                val run1Release = CompletableDeferred<Unit>()
                val run2Started = CompletableDeferred<Unit>()
                val run2Release = CompletableDeferred<Unit>()
                val run1Weather = WeatherSnapshot(temperatureC = 2.0, windSpeedKmh = 35.0, windDirectionDeg = 90.0, weatherCode = 95)
                val run2Weather = WeatherSnapshot(temperatureC = 20.0, windSpeedKmh = 10.0, windDirectionDeg = 180.0, weatherCode = 1)
                val fetchIndex = java.util.concurrent.atomic.AtomicInteger(0)
                val run2Cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
                val run1Cancelled = CompletableDeferred<Unit>()

                concurrentWeatherClient.handler = { _, _ ->
                    val current = fetchIndex.incrementAndGet()
                    if (current == 1) {
                        run1Started.complete(Unit)
                        try {
                            run1Release.await()
                            run1Weather
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            run1Cancelled.complete(Unit)
                            throw ce
                        }
                    } else {
                        run2Started.complete(Unit)
                        try {
                            run2Release.await()
                            run2Weather
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            run2Cancelled.set(true)
                            throw ce
                        }
                    }
                }

                // Finish Run 1 -> weather job 1 starts and blocks
                concurrentController.startNewRun()
                concurrentController.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(0.0), baseLon, accuracyMeters = 4f))
                clock.currentMs += 10_000L
                concurrentController.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(40.0), baseLon, accuracyMeters = 4f))
                concurrentController.finishRun()
                run1Started.await()

                // Discard Run 1 (must cancel job 1), start & finish Run 2 (must register & start job 2)
                concurrentController.discardCurrentRun()
                run1Cancelled.await()
                concurrentController.startNewRun()
                val run2Id = concurrentController.liveState.value.activeRunId!!
                clock.currentMs += 10_000L
                concurrentController.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(0.0), baseLon, accuracyMeters = 4f))
                clock.currentMs += 10_000L
                concurrentController.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(40.0), baseLon, accuracyMeters = 4f))
                concurrentController.finishRun()
                run2Started.await()

                // Release Run 1 first, then Run 2: Run 2 MUST NOT be cancelled or overwritten
                run1Release.complete(Unit)
                assertFalse("Expected Run 2 fetch to remain active", run2Cancelled.get())
                run2Release.complete(Unit)

                awaitOnMain {
                    concurrentController.liveState.value.postRunSummary?.weatherState == WeatherLoadState.Loaded(run2Weather)
                }
                concurrentController.saveCompletedRun("Run 2 Sunny", RunType.EASY, null, "")
                val savedRun2 = runRepository.getRunById(run2Id)!!
                assertEquals(20.0, savedRun2.weatherTempC!!, 1e-9)
                assertEquals(1, savedRun2.weatherCode)
            } finally {
                concurrentScope.cancel()
            }
        }

    @Test
    fun `finishRun drops ghost trailing 500m split and reconciles final Total to movingTimeMs`() = runTest {
        controller.startNewRun()
        controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(0.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4f))
        clock.currentMs += 125_000L
        controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(500.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4f))
        clock.currentMs += 125_000L
        controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(1_000.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4f))
        clock.currentMs += 125_000L
        controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(1_500.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4f))
        // Small 2m trailing fix right past 1500m + 2s moving tick before pressing Finish
        clock.currentMs += 500L
        controller.onLocationFix(RawGpsFix(clock.currentMs, latAtNorth(1_502.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4f))
        clock.currentMs += 2_000L
        controller.onTick()

        controller.finishRun()
        val summary = controller.liveState.value.postRunSummary!!
        assertEquals(3, summary.intervalSplits500m.size)
        val last = summary.intervalSplits500m.last()
        assertEquals(1_500.0, last.endDistanceMeters, 1e-6)
        assertEquals(false, last.isPartial)
        assertEquals(summary.movingTimeMs, last.cumulativeDurationMs)
        assertTrue(last.durationMs > 125_000L)
        assertEquals(summary.movingTimeMs, summary.intervalSplits500m.sumOf { it.durationMs })

        controller.discardCurrentRun()
    }
}
