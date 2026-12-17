package com.robinworld.runtracker.ui.analytics

import android.content.Context
import android.os.Looper
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.data.db.PersonalRecordEntity
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunTrackerDatabase
import com.robinworld.runtracker.data.db.TrackPointEntity
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.AnalyticsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.domain.analytics.PmcRange
import com.robinworld.runtracker.domain.metrics.PaceZone
import com.robinworld.runtracker.service.Clock
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AnalyticsViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: RunTrackerDatabase
    private lateinit var runRepository: RunRepository
    private lateinit var analyticsRepository: AnalyticsRepository
    private lateinit var userSettingsRepository: UserSettingsRepository
    private lateinit var dataStoreScope: CoroutineScope

    private val fixedToday = LocalDate.of(2025, 4, 9)
    private val fixedClock = object : Clock {
        override fun nowMs(): Long = fixedToday.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    }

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
        analyticsRepository = AnalyticsRepository(
            runDao = db.runDao(),
            personalRecordDao = db.personalRecordDao(),
            shoeDao = db.shoeDao(),
            trackPointDao = db.trackPointDao(),
        )
        val prefsFile = File(tempFolder.newFolder(), "analytics_prefs.preferences_pb")
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = dataStoreScope,
            produceFile = { prefsFile },
        )
        userSettingsRepository = UserSettingsRepository(dataStore)
    }

    @After
    fun tearDown() {
        dataStoreScope.cancel()
        db.close()
    }

    private fun awaitOnMain(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (!predicate()) Thread.sleep(10L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Timed out waiting for AnalyticsViewModel state", predicate())
    }

    @Test
    fun `computes PMC ranges weekly pace zones PR wall history and reacts to unit changes`() = runBlocking {
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return AnalyticsViewModel(
                    analyticsRepository = analyticsRepository,
                    userSettingsRepository = userSettingsRepository,
                    clock = fixedClock,
                    zoneId = ZoneOffset.UTC,
                ) as T
            }
        }
        val vm = ViewModelProvider(store, factory)[AnalyticsViewModel::class.java]
        val collectScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collector = collectScope.launch { vm.uiState.collect {} }

        try {
            awaitOnMain { vm.uiState.value.settingsState is UserSettingsLoadState.Ready }

            val oldMs = fixedToday.minusDays(100).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
            val recentMs = fixedToday.minusDays(1).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

            val oldRun = runRepository.insertRun(
                RunEntity(
                    status = RunStatus.COMPLETED,
                    title = "Winter 5K",
                    startedAtMs = oldMs,
                    movingTimeMs = 1_500_000L,
                    distanceMeters = 5_000.0,
                    avgPaceSecPerKm = 300.0,
                    rtss = 75.0,
                ),
            )
            val recentRun = runRepository.insertRun(
                RunEntity(
                    status = RunStatus.COMPLETED,
                    title = "Spring 5K PR",
                    startedAtMs = recentMs,
                    movingTimeMs = 1_200_000L,
                    distanceMeters = 5_000.0,
                    avgPaceSecPerKm = 240.0,
                    rtss = 110.0,
                ),
            )
            // Trackpoints for recentRun (all Z5_INTERVAL at 4.0 m/s vs 300 sec/km threshold)
            runRepository.insertTrackPoints(
                listOf(
                    TrackPointEntity(runId = recentRun, sequenceIndex = 0, segmentIndex = 0, timestampMs = recentMs, latitude = 37.77, longitude = -122.42, speedMps = 4.0f, cumulativeDistanceMeters = 0.0, isMoving = true),
                    TrackPointEntity(runId = recentRun, sequenceIndex = 1, segmentIndex = 0, timestampMs = recentMs + 1_200_000L, latitude = 37.79, longitude = -122.40, speedMps = 4.0f, cumulativeDistanceMeters = 4_800.0, isMoving = true),
                ),
            )

            runRepository.recordPersonalRecord(
                PersonalRecordEntity(
                    distanceKey = PersonalRecordDistance.DIST_5K.key,
                    targetDistanceMeters = 5_000.0,
                    runId = oldRun,
                    durationMs = 1_500_000L,
                    achievedAtMs = oldMs,
                    startPointIndex = 0,
                    endPointIndex = 5,
                    isCurrentBest = false,
                ),
            )
            runRepository.recordPersonalRecord(
                PersonalRecordEntity(
                    distanceKey = PersonalRecordDistance.DIST_5K.key,
                    targetDistanceMeters = 5_000.0,
                    runId = recentRun,
                    durationMs = 1_200_000L,
                    achievedAtMs = recentMs,
                    startPointIndex = 0,
                    endPointIndex = 1,
                    isCurrentBest = true,
                ),
            )

            awaitOnMain {
                val s = vm.uiState.value.snapshot
                s != null && s.pmcSummary.hasData &&
                    s.prWall.first { it.distance == PersonalRecordDistance.DIST_5K }.history.size == 2
            }

            val snap30 = vm.uiState.value.snapshot!!
            assertEquals(30, snap30.pmcPoints.size)
            assertEquals(100, snap30.weeklyPaceZones.last().slices.first { it.zone == PaceZone.Z5_INTERVAL }.percentage)

            val fiveKWall = snap30.prWall.first { it.distance == PersonalRecordDistance.DIST_5K }
            assertEquals(recentRun, fiveKWall.currentBest?.runId)
            assertEquals("Spring 5K PR", fiveKWall.currentBest?.runTitle)
            assertEquals(listOf(oldRun, recentRun), fiveKWall.history.map { it.runId })

            // PMC range switches cleanly between D30, D90, Y1
            vm.onPmcRangeSelected(PmcRange.D90)
            awaitOnMain { vm.uiState.value.snapshot?.pmcPoints?.size == 90 }
            vm.onPmcRangeSelected(PmcRange.Y1)
            awaitOnMain { vm.uiState.value.snapshot?.pmcPoints?.size == 101 }

            // Open & close PR History dialog state
            vm.onOpenPrHistory(PersonalRecordDistance.DIST_5K)
            awaitOnMain { vm.uiState.value.selectedHistoryItem != null }
            assertNotNull(vm.uiState.value.selectedHistoryItem)
            vm.onClosePrHistory()
            awaitOnMain { vm.uiState.value.selectedHistoryItem == null }
            assertNull(vm.uiState.value.selectedHistoryItem)

            // Live unit switch KM -> MILE propagates
            userSettingsRepository.setDistanceUnit(DistanceUnit.MILE)
            awaitOnMain { vm.uiState.value.activeUnit == DistanceUnit.MILE }
        } finally {
            collector.cancel()
            collectScope.cancel()
            store.clear()
        }
    }

    @Test
    fun `negative and positive UTC offsets near 8-week lookback boundary preserve trackpoints and future filtering`() = runBlocking {
        // Test UTC-10 and UTC+12 at the 8-week Monday boundary (2025-02-17 for today = 2025-04-09)
        val monday8WeeksAgo = LocalDate.of(2025, 2, 17)
        val utcMinus10 = ZoneOffset.ofHours(-10)
        val utcPlus12 = ZoneOffset.ofHours(12)

        // Run starting 00:30 local UTC-10 on 2025-02-17 (which is 10:30 UTC)
        val minus10RunMs = monday8WeeksAgo.atTime(0, 30).toInstant(utcMinus10).toEpochMilli()
        val minus10RunId = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "UTC-10 Boundary",
                startedAtMs = minus10RunMs,
                movingTimeMs = 600_000L,
                distanceMeters = 2_400.0,
                avgPaceSecPerKm = 250.0,
                rtss = 30.0,
            ),
        )
        runRepository.insertTrackPoints(
            listOf(
                TrackPointEntity(runId = minus10RunId, sequenceIndex = 0, segmentIndex = 0, timestampMs = minus10RunMs, latitude = 37.77, longitude = -122.42, speedMps = 4.0f, cumulativeDistanceMeters = 0.0, isMoving = true),
                TrackPointEntity(runId = minus10RunId, sequenceIndex = 1, segmentIndex = 0, timestampMs = minus10RunMs + 600_000L, latitude = 37.78, longitude = -122.41, speedMps = 4.0f, cumulativeDistanceMeters = 2_400.0, isMoving = true),
            ),
        )

        // Run starting 01:00 local UTC+12 on 2025-02-17 (which is 2025-02-16 13:00 UTC)
        val plus12RunMs = monday8WeeksAgo.atTime(1, 0).toInstant(utcPlus12).toEpochMilli()
        val plus12RunId = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "UTC+12 Boundary",
                startedAtMs = plus12RunMs,
                movingTimeMs = 300_000L,
                distanceMeters = 810.0,
                avgPaceSecPerKm = 370.0,
                rtss = 12.0,
            ),
        )
        runRepository.insertTrackPoints(
            listOf(
                TrackPointEntity(runId = plus12RunId, sequenceIndex = 0, segmentIndex = 0, timestampMs = plus12RunMs, latitude = 37.77, longitude = -122.42, speedMps = 2.7f, cumulativeDistanceMeters = 0.0, isMoving = true),
                TrackPointEntity(runId = plus12RunId, sequenceIndex = 1, segmentIndex = 0, timestampMs = plus12RunMs + 300_000L, latitude = 37.78, longitude = -122.41, speedMps = 2.7f, cumulativeDistanceMeters = 810.0, isMoving = true),
            ),
        )

        // Run starting 2025-04-10 11:00 UTC -> 2025-04-10 01:00 UTC-10 (tomorrow/future -> excluded!)
        // vs 2025-04-10 23:00 UTC+12 (today -> included in current week!)
        val tzTodayBoundaryMs = LocalDate.of(2025, 4, 10).atTime(11, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val tzTodayRunId = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "TZ Today/Future Boundary",
                startedAtMs = tzTodayBoundaryMs,
                movingTimeMs = 450_000L,
                distanceMeters = 1_500.0,
                avgPaceSecPerKm = 300.0,
                rtss = 40.0,
            ),
        )
        runRepository.insertTrackPoints(
            listOf(
                TrackPointEntity(runId = tzTodayRunId, sequenceIndex = 0, segmentIndex = 0, timestampMs = tzTodayBoundaryMs, latitude = 37.77, longitude = -122.42, speedMps = 3.333f, cumulativeDistanceMeters = 0.0, isMoving = true),
                TrackPointEntity(runId = tzTodayRunId, sequenceIndex = 1, segmentIndex = 0, timestampMs = tzTodayBoundaryMs + 450_000L, latitude = 37.78, longitude = -122.41, speedMps = 3.333f, cumulativeDistanceMeters = 1_500.0, isMoving = true),
            ),
        )

        // Verify in UTC-10 (plus12RunMs at 2025-02-16 13:00 UTC is 2025-02-16 03:00 UTC-10 -> prior week, outside 8w!)
        val storeMinus10 = ViewModelStore()
        val vmMinus10 = ViewModelProvider(
            storeMinus10,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    AnalyticsViewModel(analyticsRepository, userSettingsRepository, fixedClock, utcMinus10) as T
            },
        )[AnalyticsViewModel::class.java]
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val job1 = scope1.launch { vmMinus10.uiState.collect {} }

        // Verify in UTC+12 (both runs fall into 2025-02-17 week 0!)
        val storePlus12 = ViewModelStore()
        val vmPlus12 = ViewModelProvider(
            storePlus12,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    AnalyticsViewModel(analyticsRepository, userSettingsRepository, fixedClock, utcPlus12) as T
            },
        )[AnalyticsViewModel::class.java]
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val job2 = scope2.launch { vmPlus12.uiState.collect {} }

        try {
            awaitOnMain {
                vmMinus10.uiState.value.snapshot != null && vmPlus12.uiState.value.snapshot != null
            }
            val snapMinus10 = vmMinus10.uiState.value.snapshot!!
            val snapPlus12 = vmPlus12.uiState.value.snapshot!!

            // In UTC-10, only minus10RunId (600_000ms in Z5) sits in week 0 (oldest 8-week bucket)
            assertEquals(600_000L, snapMinus10.weeklyPaceZones.first().totalMovingMs)
            assertEquals(100, snapMinus10.weeklyPaceZones.first().slices.first { it.zone == PaceZone.Z5_INTERVAL }.percentage)
            // In UTC-10, tzTodayRunId is future (2025-04-10 > today 2025-04-09), so current week stays 0ms
            assertEquals(0L, snapMinus10.weeklyPaceZones.last().totalMovingMs)

            // In UTC+12, BOTH minus10RunId (600_000ms Z5) and plus12RunId (300_000ms Z2) sit in week 0 (total 900_000ms)
            assertEquals(900_000L, snapPlus12.weeklyPaceZones.first().totalMovingMs)
            assertEquals(600_000L, snapPlus12.weeklyPaceZones.first().slices.first { it.zone == PaceZone.Z5_INTERVAL }.durationMs)
            assertEquals(300_000L, snapPlus12.weeklyPaceZones.first().slices.first { it.zone == PaceZone.Z2_EASY }.durationMs)
            // In UTC+12, tzTodayRunId is today (2025-04-10 == today 2025-04-10), so current week includes 450_000ms in Z4
            assertEquals(450_000L, snapPlus12.weeklyPaceZones.last().totalMovingMs)
            assertEquals(100, snapPlus12.weeklyPaceZones.last().slices.first { it.zone == PaceZone.Z4_THRESHOLD }.percentage)
        } finally {
            job1.cancel()
            job2.cancel()
            scope1.cancel()
            scope2.cancel()
            storeMinus10.clear()
            storePlus12.clear()
        }
    }
}
