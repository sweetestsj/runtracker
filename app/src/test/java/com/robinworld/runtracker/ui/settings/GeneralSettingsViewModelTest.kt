package com.robinworld.runtracker.ui.settings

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
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GeneralSettingsViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: RunTrackerDatabase
    private lateinit var runRepository: RunRepository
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
        val prefsFile = File(tempFolder.newFolder(), "general_prefs.preferences_pb")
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
        assertTrue("Timed out waiting for GeneralSettingsViewModel state", predicate())
    }

    @Test
    fun `persists units threshold pace PR estimation weekly goal auto-pause keep-screen-on and guards rapid typing`() = runBlocking {
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return GeneralSettingsViewModel(
                    userSettingsRepository = userSettingsRepository,
                    runRepository = runRepository,
                ) as T
            }
        }
        val vm = ViewModelProvider(store, factory)[GeneralSettingsViewModel::class.java]
        val collectScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collector = collectScope.launch { vm.uiState.collect {} }

        try {
            awaitOnMain { vm.uiState.value.loadState is UserSettingsLoadState.Ready }
            assertEquals("5:00", vm.uiState.value.thresholdPaceInput)
            assertEquals("30", vm.uiState.value.weeklyGoalInput)

            // Estimating before any PR shows clear message without overwriting threshold pace
            vm.estimateThresholdFromPrs()
            awaitOnMain {
                vm.uiState.value.thresholdEstimateMessage?.contains("No qualifying PRs") == true
            }
            assertEquals(300.0, userSettingsRepository.settings.first().thresholdPaceSecPerKm, 0.01)

            // Seed a 5K PR (20:00) -> Estimate from PRs computes 4:12 /km (252.0 sec/km) and persists
            val runId = runRepository.insertRun(
                RunEntity(status = RunStatus.COMPLETED, startedAtMs = 1_000_000L, distanceMeters = 5_000.0),
            )
            runRepository.recordPersonalRecord(
                PersonalRecordEntity(
                    distanceKey = PersonalRecordDistance.DIST_5K.key,
                    targetDistanceMeters = 5_000.0,
                    runId = runId,
                    durationMs = 1_200_000L,
                    achievedAtMs = 1_000_000L,
                    startPointIndex = 0,
                    endPointIndex = 10,
                    isCurrentBest = true,
                ),
            )
            awaitOnMain { vm.uiState.value.thresholdEstimate != null }
            vm.estimateThresholdFromPrs()
            awaitOnMain {
                vm.uiState.value.thresholdPaceInput == "4:12" &&
                    vm.uiState.value.thresholdEstimateMessage?.contains("5K") == true &&
                    kotlin.math.abs((vm.uiState.value.settingsOrNull?.thresholdPaceSecPerKm ?: 0.0) - 252.0) < 0.01
            }
            assertEquals(252.0, userSettingsRepository.settings.first().thresholdPaceSecPerKm, 0.01)

            // Invalid threshold pace inputs (including +sign, 60s, negative, overflow) do NOT overwrite DataStore
            listOf("4:3", "4:60", "4:+5", "0:00", "-5:00", "999:99", "1:00", "abc", "").forEach { bad ->
                vm.onThresholdPaceInputChanged(bad)
                awaitOnMain { vm.uiState.value.thresholdPaceError != null }
                assertNotNull(vm.uiState.value.thresholdPaceError)
                assertEquals(252.0, userSettingsRepository.settings.first().thresholdPaceSecPerKm, 0.01)
            }

            // Rapid typing valid pace "4:45" -> persists 285.0
            vm.onThresholdPaceInputChanged("4:")
            vm.onThresholdPaceInputChanged("4:4")
            vm.onThresholdPaceInputChanged("4:45")
            awaitOnMain {
                vm.uiState.value.thresholdPaceError == null &&
                    vm.uiState.value.thresholdPaceInput == "4:45" &&
                    kotlin.math.abs((vm.uiState.value.settingsOrNull?.thresholdPaceSecPerKm ?: 0.0) - 285.0) < 0.01
            }
            assertEquals(285.0, userSettingsRepository.settings.first().thresholdPaceSecPerKm, 0.01)

            // Rapid weekly goal typing "4" -> "45" -> "45.5" never overwritten by DataStore mid-typing
            vm.onWeeklyGoalInputChanged("4")
            vm.onWeeklyGoalInputChanged("45")
            vm.onWeeklyGoalInputChanged("45.5")
            awaitOnMain {
                vm.uiState.value.weeklyGoalError == null &&
                    vm.uiState.value.weeklyGoalInput == "45.5" &&
                    kotlin.math.abs((vm.uiState.value.settingsOrNull?.weeklyDistanceGoalMeters ?: 0.0) - 45_500.0) < 1.0
            }
            assertEquals(45_500.0, userSettingsRepository.settings.first().weeklyDistanceGoalMeters, 1.0)

            // Invalid weekly goal (negative, NaN, Infinity, 1e309, overflow) does NOT overwrite 45.5 km
            listOf("-10", "-5", "", "NaN", "Infinity", "1e309", "2000", "abc").forEach { bad ->
                vm.onWeeklyGoalInputChanged(bad)
                awaitOnMain { vm.uiState.value.weeklyGoalError != null }
                assertNotNull(vm.uiState.value.weeklyGoalError)
                assertEquals(45_500.0, userSettingsRepository.settings.first().weeklyDistanceGoalMeters, 1.0)
            }
            vm.selectWeeklyGoalPreset(50.0)
            awaitOnMain {
                vm.uiState.value.weeklyGoalInput == "50" &&
                    vm.uiState.value.weeklyGoalError == null &&
                    kotlin.math.abs((vm.uiState.value.settingsOrNull?.weeklyDistanceGoalMeters ?: 0.0) - 50_000.0) < 1.0
            }
            assertEquals(50_000.0, userSettingsRepository.settings.first().weeklyDistanceGoalMeters, 1.0)

            // KM -> MILE -> KM round-trip preserves exact canonical values with zero rounding drift
            vm.setDistanceUnit(DistanceUnit.MILE)
            awaitOnMain {
                vm.uiState.value.settingsOrNull?.distanceUnit == DistanceUnit.MILE &&
                    vm.uiState.value.thresholdPaceInput == "7:39" &&
                    vm.uiState.value.weeklyGoalInput == "31.1"
            }
            vm.setDistanceUnit(DistanceUnit.KM)
            awaitOnMain {
                vm.uiState.value.settingsOrNull?.distanceUnit == DistanceUnit.KM &&
                    vm.uiState.value.thresholdPaceInput == "4:45" &&
                    vm.uiState.value.weeklyGoalInput == "50"
            }
            assertEquals(285.0, userSettingsRepository.settings.first().thresholdPaceSecPerKm, 0.001)
            assertEquals(50_000.0, userSettingsRepository.settings.first().weeklyDistanceGoalMeters, 0.001)

            // Switching to MILE and IMMEDIATELY typing "8:00" converts using MILE (~298.26 sec/km), not stale KM
            vm.setDistanceUnit(DistanceUnit.MILE)
            vm.onThresholdPaceInputChanged("8:00")
            awaitOnMain {
                val s = vm.uiState.value.settingsOrNull
                s?.distanceUnit == DistanceUnit.MILE &&
                    kotlin.math.abs(s.thresholdPaceSecPerKm - 298.26) < 0.2
            }
            assertEquals(DistanceUnit.MILE, userSettingsRepository.settings.first().distanceUnit)
            assertEquals(298.26, userSettingsRepository.settings.first().thresholdPaceSecPerKm, 0.2)
            assertEquals("8:00", vm.uiState.value.thresholdPaceInput)

            // Auto-Pause, speed threshold, keep-screen-on, and battery status
            vm.setAutoPauseEnabled(false)
            vm.setAutoPauseSpeedThresholdMps(1.2f)
            vm.setKeepScreenOnWhileRecording(true)
            vm.refreshBatteryOptimizationStatus(false)
            awaitOnMain {
                val s = vm.uiState.value.settingsOrNull
                s != null && !s.autoPauseEnabled &&
                    s.autoPauseSpeedThresholdMps == 1.2f &&
                    s.keepScreenOnWhileRecording &&
                    !vm.uiState.value.isIgnoringBatteryOptimizations
            }
            assertNull(vm.uiState.value.thresholdPaceError)
            assertFalse(vm.uiState.value.isIgnoringBatteryOptimizations)
        } finally {
            collector.cancel()
            collectScope.cancel()
            store.clear()
        }
    }
}
