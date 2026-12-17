package com.robinworld.runtracker

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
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
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.PolylineEncoder
import com.robinworld.runtracker.service.RunTrackingController
import com.robinworld.runtracker.ui.navigation.TopLevelDestination
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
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
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [35])
class MainActivityHiltTest {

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

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun `hilt graph wires repositories navigation HistoryRoute and RunDetailRoute end to end`() {
        assertNotNull(runRepository)
        assertNotNull(shoeRepository)
        assertNotNull(userSettingsRepository)
        assertNotNull(runTrackingController)

        composeRule.onNodeWithTag(TopLevelDestination.HOME.screenTestTag).assertIsDisplayed()

        // Seed completed run with trackpoints, shoe, and PR directly in Hilt-injected repositories
        val seededRunId = runBlocking {
            val shoeId = shoeRepository.insertShoe(
                ShoeEntity(name = "Pegasus 41", createdAtMs = 1_000L),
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
                    startedAtMs = 1_700_000_000_000L,
                    endedAtMs = 1_700_000_250_000L,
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
                        timestampMs = 1_700_000_000_000L,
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
                        timestampMs = 1_700_000_250_000L,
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
                    achievedAtMs = 1_700_000_250_000L,
                    startPointIndex = 0,
                    endPointIndex = 1,
                    isCurrentBest = true,
                ),
            )
            runId
        }

        // Runs tab -> Hilt-wired HistoryRoute shows seeded card + PR badge -> tap opens RunDetailRoute
        composeRule.onNodeWithTag(TopLevelDestination.RUNS.tabTestTag).performClick()
        composeRule.onNodeWithTag(TopLevelDestination.RUNS.screenTestTag).assertIsDisplayed()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag("history_run_card_$seededRunId").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("history_pr_badge_${seededRunId}_1K", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("history_run_card_$seededRunId").performClick()

        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag("detail_content").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("detail_metric_distance").performScrollTo().assertTextContains("1.00 km")
        composeRule.onNodeWithTag("detail_pr_chip_1K").performScrollTo().performClick()

        // Edit title in Hilt-wired RunDetailRoute
        composeRule.onNodeWithTag("detail_edit_btn").performClick()
        composeRule.onNodeWithTag("detail_edit_title_input").performTextReplacement("Edited Park 1K")
        composeRule.onNodeWithTag("detail_edit_save_btn").performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithText("Edited Park 1K").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Delete run -> navigates cleanly back to empty HistoryRoute
        composeRule.onNodeWithTag("detail_delete_btn").performClick()
        composeRule.onNodeWithTag("detail_delete_confirm_btn").performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag("history_empty_no_runs").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Track tab renders Hilt-wired RecordScreen
        composeRule.onNodeWithTag(TopLevelDestination.TRACK.tabTestTag).performClick()
        composeRule.onNodeWithTag(TopLevelDestination.TRACK.screenTestTag).assertIsDisplayed()
        composeRule.onNodeWithTag("record_pre_run_view").assertIsDisplayed()

        // More tab -> Audio Cue Settings -> Back
        composeRule.onNodeWithTag(TopLevelDestination.MORE.tabTestTag).performClick()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.screenTestTag).assertIsDisplayed()
        composeRule.onNodeWithTag("more_audio_cues_item").performClick()
        composeRule.onNodeWithTag("screen_audio_cue_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_cue_back_btn").performClick()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.screenTestTag).assertIsDisplayed()
    }
}
