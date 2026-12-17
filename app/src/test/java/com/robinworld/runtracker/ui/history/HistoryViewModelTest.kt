package com.robinworld.runtracker.ui.history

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
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.PolylineEncoder
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
class HistoryViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: RunTrackerDatabase
    private lateinit var runRepository: RunRepository
    private lateinit var shoeRepository: ShoeRepository
    private lateinit var userSettingsRepository: UserSettingsRepository
    private lateinit var dataStoreScope: CoroutineScope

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
        shoeRepository = ShoeRepository(
            database = db,
            shoeDao = db.shoeDao(),
        )
        val prefsFile = File(tempFolder.newFolder(), "history_prefs.preferences_pb")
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
            if (!predicate()) {
                Thread.sleep(10L)
            }
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Timed out waiting for HistoryViewModel state", predicate())
    }

    @Test
    fun `filters completed runs chronologically attaches PR badges and reacts to unit changes`() = runBlocking {
        val shoeA = shoeRepository.insertShoe(ShoeEntity(name = "Pegasus 41", createdAtMs = 100L))
        val shoeB = shoeRepository.insertShoe(ShoeEntity(name = "Vaporfly 3", createdAtMs = 200L))

        val validPolyline = PolylineEncoder.encode(
            listOf(LatLon(37.7749, -122.4194), LatLon(37.7790, -122.4150)),
        )

        val run1 = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "River Easy",
                notes = "Relaxed cadence",
                runType = RunType.EASY,
                startedAtMs = 1_000_000L,
                movingTimeMs = 1_800_000L,
                distanceMeters = 5_000.0,
                avgPaceSecPerKm = 360.0,
                elevationGainMeters = 25.0,
                shoeId = shoeA,
                encodedPolyline = validPolyline,
            ),
        )
        val run2 = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Track Speed",
                notes = "Fast 5K effort",
                runType = RunType.RACE,
                startedAtMs = 2_000_000L,
                movingTimeMs = 1_200_000L,
                distanceMeters = 5_000.0,
                avgPaceSecPerKm = 240.0,
                elevationGainMeters = 10.0,
                shoeId = shoeB,
                encodedPolyline = "corrupt_polyline_!@#",
            ),
        )
        // Active run must NEVER appear in completed history feed
        runRepository.insertRun(
            RunEntity(
                status = RunStatus.IN_PROGRESS,
                title = "Active Unfinished",
                startedAtMs = 3_000_000L,
            ),
        )

        runRepository.recordPersonalRecord(
            PersonalRecordEntity(
                distanceKey = PersonalRecordDistance.DIST_5K.key,
                targetDistanceMeters = 5_000.0,
                runId = run2,
                durationMs = 1_200_000L,
                achievedAtMs = 2_000_000L,
                startPointIndex = 0,
                endPointIndex = 10,
                isCurrentBest = true,
            ),
        )
        // Superseded PR on run1 must NOT show as current-best badge
        runRepository.recordPersonalRecord(
            PersonalRecordEntity(
                distanceKey = PersonalRecordDistance.DIST_5K.key,
                targetDistanceMeters = 5_000.0,
                runId = run1,
                durationMs = 1_800_000L,
                achievedAtMs = 1_000_000L,
                startPointIndex = 0,
                endPointIndex = 10,
                isCurrentBest = false,
            ),
        )

        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return HistoryViewModel(
                    runRepository = runRepository,
                    shoeRepository = shoeRepository,
                    userSettingsRepository = userSettingsRepository,
                ) as T
            }
        }
        val vm = ViewModelProvider(store, factory)[HistoryViewModel::class.java]
        val collectScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collector = collectScope.launch { vm.uiState.collect {} }

        try {
            awaitOnMain {
                vm.uiState.value.settingsState is UserSettingsLoadState.Ready &&
                    vm.uiState.value.runs.size == 2
            }
            val readyState = vm.uiState.value
            assertEquals(DistanceUnit.KM, readyState.activeUnit)
            assertEquals(2, readyState.totalCompletedRunsCount)
            assertEquals(listOf(run2, run1), readyState.runs.map { it.id })

            // Verify PR badges & fail-closed polyline decode
            val run2Card = readyState.runs.first { it.id == run2 }
            val run1Card = readyState.runs.first { it.id == run1 }
            assertEquals(listOf("5K PR"), run2Card.prBadges.map { it.label })
            assertTrue(run1Card.prBadges.isEmpty())
            assertEquals(2, run1Card.routePoints.size)
            assertTrue(run2Card.routePoints.isEmpty())
            assertEquals("Vaporfly 3", run2Card.shoeName)

            // Search by notes
            vm.onSearchQueryChanged("cadence")
            awaitOnMain { vm.uiState.value.runs.map { it.id } == listOf(run1) }

            // Clear and filter by PRs + RunType + Shoe
            vm.onClearFilters()
            vm.onOnlyWithPrsToggled()
            awaitOnMain { vm.uiState.value.runs.map { it.id } == listOf(run2) }

            vm.onClearFilters()
            vm.onShoeFilterToggled(shoeA)
            vm.onRunTypeFilterToggled(RunType.EASY)
            awaitOnMain { vm.uiState.value.runs.map { it.id } == listOf(run1) }

            // Deleting run2 promotes run1's 5K PR badge automatically
            vm.onClearFilters()
            runRepository.deleteRunById(run2)
            awaitOnMain {
                vm.uiState.value.runs.size == 1 &&
                    vm.uiState.value.runs.single().prBadges.map { it.label } == listOf("5K PR")
            }

            // Unit switch KM -> MILE propagates cleanly
            userSettingsRepository.setDistanceUnit(DistanceUnit.MILE)
            awaitOnMain { vm.uiState.value.activeUnit == DistanceUnit.MILE }
        } finally {
            collector.cancel()
            collectScope.cancel()
            store.clear()
        }
    }

    @Test
    fun `deleting currently selected shoe clears shoe filter and restores runs`() = runBlocking {
        val shoeA = shoeRepository.insertShoe(ShoeEntity(name = "Pegasus 41", createdAtMs = 100L))
        val shoeB = shoeRepository.insertShoe(ShoeEntity(name = "Vaporfly 3", createdAtMs = 200L))

        val run1 = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Morning Run",
                runType = RunType.EASY,
                startedAtMs = 1_000_000L,
                movingTimeMs = 1_800_000L,
                distanceMeters = 5_000.0,
                shoeId = shoeA,
            ),
        )
        val run2 = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Tempo Run",
                runType = RunType.TEMPO,
                startedAtMs = 2_000_000L,
                movingTimeMs = 1_200_000L,
                distanceMeters = 5_000.0,
                shoeId = shoeB,
            ),
        )

        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return HistoryViewModel(
                    runRepository = runRepository,
                    shoeRepository = shoeRepository,
                    userSettingsRepository = userSettingsRepository,
                ) as T
            }
        }
        val vm = ViewModelProvider(store, factory)[HistoryViewModel::class.java]
        val collectScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collector = collectScope.launch { vm.uiState.collect {} }

        try {
            awaitOnMain {
                vm.uiState.value.settingsState is UserSettingsLoadState.Ready &&
                    vm.uiState.value.runs.size == 2
            }

            vm.onShoeFilterToggled(shoeA)
            awaitOnMain {
                vm.uiState.value.filterCriteria.shoeId == shoeA &&
                    vm.uiState.value.runs.map { it.id } == listOf(run1)
            }

            shoeRepository.deleteShoeById(shoeA)
            awaitOnMain {
                vm.uiState.value.filterCriteria.shoeId == null &&
                    vm.uiState.value.runs.map { it.id } == listOf(run2, run1) &&
                    vm.uiState.value.runs.firstOrNull { it.id == run1 }?.shoeName == null &&
                    vm.uiState.value.availableShoes.none { it.id == shoeA }
            }
            assertEquals(null, vm.uiState.value.runs.first { it.id == run1 }.shoeName)
        } finally {
            collector.cancel()
            collectScope.cancel()
            store.clear()
        }
    }
}
