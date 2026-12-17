package com.robinworld.runtracker.ui.dashboard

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
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunTrackerDatabase
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.domain.analytics.VolumeRange
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.PolylineEncoder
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class DashboardViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: RunTrackerDatabase
    private lateinit var runRepository: RunRepository
    private lateinit var userSettingsRepository: UserSettingsRepository
    private lateinit var dataStoreScope: CoroutineScope

    private val fixedToday = LocalDate.of(2025, 3, 12) // Wednesday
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
        val prefsFile = File(tempFolder.newFolder(), "dashboard_prefs.preferences_pb")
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
        assertTrue("Timed out waiting for DashboardViewModel state", predicate())
    }

    @Test
    fun `computes weekly goal streak volume ranges heatmap PMC recent runs and live unit updates`() = runBlocking {
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return DashboardViewModel(
                    runRepository = runRepository,
                    userSettingsRepository = userSettingsRepository,
                    clock = fixedClock,
                    zoneId = ZoneOffset.UTC,
                ) as T
            }
        }
        val vm = ViewModelProvider(store, factory)[DashboardViewModel::class.java]
        val collectScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collector = collectScope.launch { vm.uiState.collect {} }

        try {
            awaitOnMain { vm.uiState.value.settingsState is UserSettingsLoadState.Ready }
            assertFalse(vm.uiState.value.hasAnyCompletedRuns)

            val poly = PolylineEncoder.encode(listOf(LatLon(37.77, -122.42), LatLon(37.78, -122.41)))
            // Active IN_PROGRESS run must be ignored
            runRepository.insertRun(
                RunEntity(
                    status = RunStatus.IN_PROGRESS,
                    title = "Active",
                    startedAtMs = fixedToday.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli(),
                    distanceMeters = 50_000.0,
                ),
            )
            // 2 completed runs this week (Mon + Tue)
            val monId = runRepository.insertRun(
                RunEntity(
                    status = RunStatus.COMPLETED,
                    title = "Monday Easy",
                    runType = RunType.EASY,
                    startedAtMs = fixedToday.minusDays(2).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli(),
                    movingTimeMs = 2_400_000L,
                    distanceMeters = 8_000.0,
                    avgPaceSecPerKm = 300.0,
                    rtss = 45.0,
                    encodedPolyline = poly,
                ),
            )
            val tueId = runRepository.insertRun(
                RunEntity(
                    status = RunStatus.COMPLETED,
                    title = "Tuesday Tempo",
                    runType = RunType.TEMPO,
                    startedAtMs = fixedToday.minusDays(1).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli(),
                    movingTimeMs = 3_000_000L,
                    distanceMeters = 12_000.0,
                    avgPaceSecPerKm = 250.0,
                    rtss = 85.0,
                    encodedPolyline = poly,
                ),
            )

            awaitOnMain {
                vm.uiState.value.hasAnyCompletedRuns && vm.uiState.value.recentRuns.size == 2
            }

            val snap = vm.uiState.value.snapshot
            assertNotNull(snap)
            assertEquals(20_000.0, snap!!.weeklySummary.weeklyDistanceMeters, 0.001)
            assertEquals(2, snap.streak.currentStreakDays)
            assertEquals(112, snap.heatmapDays.size)
            assertTrue(snap.pmcSummary.hasData)
            assertEquals(listOf(tueId, monId), vm.uiState.value.recentRuns.map { it.id })
            assertEquals(2, vm.uiState.value.recentRuns.first().routePoints.size)

            // Switch volume range to 12W and 1Y and select a bar
            vm.onVolumeRangeSelected(VolumeRange.W12)
            awaitOnMain { vm.uiState.value.snapshot?.volumeBuckets?.size == 12 }
            vm.onVolumeBucketSelected(11)
            awaitOnMain { vm.uiState.value.selectedVolumeBucketIndex == 11 }
            vm.onVolumeRangeSelected(VolumeRange.Y1)
            awaitOnMain {
                vm.uiState.value.selectedRange == VolumeRange.Y1 &&
                    vm.uiState.value.selectedVolumeBucketIndex == null
            }

            // Live settings updates (unit & weekly goal) recalculate immediately
            userSettingsRepository.setWeeklyDistanceGoalMeters(40_000.0)
            userSettingsRepository.setDistanceUnit(DistanceUnit.MILE)
            awaitOnMain {
                vm.uiState.value.activeUnit == DistanceUnit.MILE &&
                    vm.uiState.value.snapshot?.weeklySummary?.goalProgressPercent == 50
            }
        } finally {
            collector.cancel()
            collectScope.cancel()
            store.clear()
        }
    }
}
