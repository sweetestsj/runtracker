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
}
