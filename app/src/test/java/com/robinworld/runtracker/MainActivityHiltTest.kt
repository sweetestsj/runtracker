package com.robinworld.runtracker

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.data.db.PersonalRecordEntity
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.db.TrackPointEntity
import com.robinworld.runtracker.data.map.MapTileLoader
import com.robinworld.runtracker.data.map.NoOpMapTileLoader
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.di.MapModule
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.PolylineEncoder
import com.robinworld.runtracker.service.Clock
import com.robinworld.runtracker.service.RunTrackingController
import com.robinworld.runtracker.ui.navigation.TopLevelDestination
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@HiltAndroidTest
@UninstallModules(MapModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [35])
class MainActivityHiltTest {

    @BindValue
    val mapTileLoader: MapTileLoader = NoOpMapTileLoader

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject
    lateinit var runRepository: RunRepository

    @Inject
    lateinit var shoeRepository: ShoeRepository

    @Inject
    lateinit var userSettingsRepository: UserSettingsRepository

    @Inject
    lateinit var runTrackingController: RunTrackingController

    @Inject
    lateinit var clock: Clock

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun `hilt graph wires Track Runs Analytics Shoes RunDetail and Settings end to end`() {
        assertNotNull(runRepository)
        assertNotNull(shoeRepository)
        assertNotNull(userSettingsRepository)
        assertNotNull(runTrackingController)

        composeRule.onNodeWithTag(TopLevelDestination.TRACK.screenTestTag).assertIsDisplayed()
        composeRule.onNodeWithTag("record_pre_run_view").assertIsDisplayed()

        // Seed completed run with trackpoints, shoe, and PR within the current local day
        // so running just after Monday 00:00 never drops the run into the previous ISO week.
        val nowMs = clock.nowMs()
        val zone = java.time.ZoneId.systemDefault()
        val startOfDayMs = java.time.Instant.ofEpochMilli(nowMs)
            .atZone(zone)
            .toLocalDate()
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
        val runStartedAtMs = maxOf(startOfDayMs, nowMs - 300_000L)
        val runEndedAtMs = maxOf(runStartedAtMs + 250_000L, nowMs - 50_000L)
        val seededRunId = runBlocking {
            val shoeId = shoeRepository.insertShoe(
                ShoeEntity(name = "Pegasus 41", isDefault = true, createdAtMs = runStartedAtMs - 10_000L),
            )
            val polyline = PolylineEncoder.encode(
                listOf(LatLon(37.770, -122.420), LatLon(37.779, -122.420)),
            )
            val runId = runRepository.insertRun(
                RunEntity(
                    status = RunStatus.COMPLETED,
                    title = "Park 1K Repeat",
                    notes = "Felt strong",
                    runType = RunType.INTERVALS,
                    startedAtMs = runStartedAtMs,
                    endedAtMs = runEndedAtMs,
                    elapsedTimeMs = 250_000L,
                    movingTimeMs = 250_000L,
                    distanceMeters = 1_000.0,
                    elevationGainMeters = 12.0,
                    elevationLossMeters = 8.0,
                    avgPaceSecPerKm = 250.0,
                    ngpSecPerKm = 246.0,
                    rtss = 16.0,
                    shoeId = shoeId,
                    encodedPolyline = polyline,
                ),
            )
            runRepository.insertTrackPoints(
                listOf(
                    TrackPointEntity(
                        runId = runId,
                        sequenceIndex = 0,
                        segmentIndex = 0,
                        timestampMs = runStartedAtMs,
                        latitude = 37.770,
                        longitude = -122.420,
                        altitudeMeters = 10.0,
                        speedMps = 4.0f,
                        cumulativeDistanceMeters = 0.0,
                        isMoving = true,
                    ),
                    TrackPointEntity(
                        runId = runId,
                        sequenceIndex = 1,
                        segmentIndex = 0,
                        timestampMs = runEndedAtMs,
                        latitude = 37.779,
                        longitude = -122.420,
                        altitudeMeters = 22.0,
                        speedMps = 4.0f,
                        cumulativeDistanceMeters = 1_000.0,
                        isMoving = true,
                    ),
                ),
            )
            runRepository.recordPersonalRecord(
                PersonalRecordEntity(
                    distanceKey = PersonalRecordDistance.DIST_1K.key,
                    targetDistanceMeters = 1_000.0,
                    runId = runId,
                    durationMs = 250_000L,
                    achievedAtMs = runEndedAtMs,
                    startPointIndex = 0,
                    endPointIndex = 1,
                    isCurrentBest = true,
                ),
            )
            runId
        }

        // Merged Runs tab (DashboardRoute + HistoryViewModel)
        composeRule.onNodeWithTag(TopLevelDestination.RUNS.tabTestTag).performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag("dashboard_content").assertIsDisplayed()
                composeRule.onNodeWithTag("history_run_card_$seededRunId").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("dashboard_weekly_distance").performScrollTo().assertTextContains("1.00 km")

        // PMC card on Runs tab navigates directly to Analytics tab
        composeRule.onNodeWithTag("dashboard_pmc_card").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag(TopLevelDestination.ANALYTICS.screenTestTag).assertIsDisplayed()
                composeRule.onNodeWithTag("analytics_content").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNode(hasText("Analytics") and hasParent(hasTestTag("analytics_content"))).assertIsDisplayed()
        composeRule.onNodeWithTag("analytics_pmc_chart").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("analytics_pr_card_1K").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag("detail_content").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("detail_back_btn").performClick()

        // More -> Shoes (ShoesRoute): shows Pegasus 41, View Runs -> opens RunDetailRoute, Add Shoe
        composeRule.onNodeWithTag(TopLevelDestination.MORE.tabTestTag).performClick()
        composeRule.onNodeWithTag("more_shoes_item").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag("shoes_content").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("Pegasus 41").assertIsDisplayed()
        composeRule.onNodeWithTag("shoes_add_btn").performClick()
        composeRule.onNodeWithTag("shoe_add_name_input").performTextReplacement("Alphafly 3")
        composeRule.onNodeWithTag("shoe_add_confirm_btn").performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithText("Alphafly 3").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("shoes_back_btn").performClick()

        // More -> General Settings -> toggle Miles -> Back -> Runs shows mi
        composeRule.onNodeWithTag("more_general_settings_item").performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag("general_settings_content").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("general_unit_mile").performScrollTo().performClick()
        composeRule.onNodeWithTag("general_settings_back_btn").performClick()

        composeRule.onNodeWithTag(TopLevelDestination.RUNS.tabTestTag).performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag("dashboard_weekly_distance").performScrollTo().assertTextContains("0.62 mi")
                true
            }.getOrDefault(false)
        }

        // Open seeded run from merged Runs tab -> RunDetailRoute -> Delete -> empty state
        composeRule.onNodeWithTag("history_run_card_$seededRunId").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag("detail_content").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("detail_metric_distance").performScrollTo().assertTextContains("0.62 mi")
        composeRule.onNodeWithTag("detail_delete_btn").performClick()
        composeRule.onNodeWithTag("detail_delete_confirm_btn").performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag("dashboard_empty_state").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Track tab renders Hilt-wired RecordScreen
        composeRule.onNodeWithTag(TopLevelDestination.TRACK.tabTestTag).performClick()
        composeRule.onNodeWithTag("record_pre_run_view").assertIsDisplayed()

        // More tab -> Audio Cue Settings -> Back
        composeRule.onNodeWithTag(TopLevelDestination.MORE.tabTestTag).performClick()
        composeRule.onNodeWithTag("more_audio_cues_item").performClick()
        composeRule.onNodeWithTag("screen_audio_cue_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_cue_back_btn").performClick()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.screenTestTag).assertIsDisplayed()

        // More tab -> Data & Backup -> Back
        composeRule.onNodeWithTag("more_data_backup_item").performScrollTo().performClick()
        composeRule.onNodeWithTag("screen_data_backup").assertIsDisplayed()
        composeRule.onNodeWithTag("data_backup_summary_card").assertIsDisplayed()
        composeRule.onNodeWithTag("data_backup_back_btn").performClick()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.screenTestTag).assertIsDisplayed()
    }
}
