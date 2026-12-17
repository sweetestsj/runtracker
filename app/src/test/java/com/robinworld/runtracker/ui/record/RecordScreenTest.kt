package com.robinworld.runtracker.ui.record

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.domain.tracking.RunSessionSnapshot
import com.robinworld.runtracker.domain.tracking.RunSessionState
import com.robinworld.runtracker.domain.tracking.RunSessionSummary
import com.robinworld.runtracker.service.GpsLockStatus
import com.robinworld.runtracker.service.LiveRunUiState
import com.robinworld.runtracker.service.NewPrUiModel
import com.robinworld.runtracker.service.PostRunSummaryUiState
import com.robinworld.runtracker.service.RecoverableRunPrompt
import com.robinworld.runtracker.ui.theme.RunTrackerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecordScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `pre-run view renders permissions battery card GPS status quick cue picker and Start button`() {
        var started = false
        var permissionRequested = false
        var batteryOpened = false
        var quickCueApplied: Triple<CueTriggerMode, Int?, Int?>? = null
        var fullSettingsOpened = false

        val uiState = RecordUiState(
            live = LiveRunUiState(
                sessionState = RunSessionState.IDLE,
                gpsLockStatus = GpsLockStatus.READY,
                preRunAccuracyMeters = 4.2f,
                preRunLocation = LatLon(37.7749, -122.4194),
                settings = UserSettings(
                    audioCuesEnabled = true,
                    cueTriggerMode = CueTriggerMode.DISTANCE,
                    cueDistanceIntervalMeters = 500,
                ),
            ),
            activeShoes = listOf(ShoeEntity(id = 1L, name = "Pegasus 41", isDefault = true, createdAtMs = 1L)),
            hasLocationPermission = false,
            hasNotificationPermission = false,
            isIgnoringBatteryOptimizations = false,
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RecordScreen(
                    uiState = uiState,
                    callbacks = RecordScreenCallbacks(
                        onStartRun = { started = true },
                        onRequestPermissions = { permissionRequested = true },
                        onOpenBatterySettings = { batteryOpened = true },
                        onApplyQuickCueConfig = { m, d, t -> quickCueApplied = Triple(m, d, t) },
                        onOpenFullAudioSettings = { fullSettingsOpened = true },
                    ),
                )
            }
        }

        composeRule.onNodeWithTag("record_pre_run_view").assertIsDisplayed()
        composeRule.onNodeWithTag("permission_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("grant_permissions_btn").performClick()
        assertTrue(permissionRequested)

        composeRule.onNodeWithTag("battery_optimization_card").assertIsDisplayed()
        composeRule.onNodeWithTag("battery_opt_btn").performClick()
        assertTrue(batteryOpened)

        composeRule.onNodeWithTag("gps_status_badge").assertTextContains("GPS Ready (±4m)")
        composeRule.onNodeWithTag("route_map_canvas").assertIsDisplayed()

        // Open Audio Cue quick-picker dialog, reject 0, apply 1000m
        composeRule.onNodeWithTag("audio_cue_summary_chip").performScrollTo().performClick()
        composeRule.onNodeWithTag("quick_cue_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_cue_custom_input").performTextReplacement("0")
        composeRule.onNodeWithTag("quick_cue_apply_btn").performClick()
        composeRule.onNodeWithText("Enter an integer >= 1").assertIsDisplayed()

        composeRule.onNodeWithTag("quick_cue_custom_input").performTextReplacement("800")
        composeRule.onNodeWithTag("quick_cue_apply_btn").performClick()
        assertEquals(Triple(CueTriggerMode.DISTANCE, 800, null), quickCueApplied)

        // Open again and tap Full Audio Cue Settings
        composeRule.onNodeWithTag("audio_cue_summary_chip").performScrollTo().performClick()
        composeRule.onNodeWithTag("quick_cue_full_settings_btn").performClick()
        assertTrue(fullSettingsOpened)

        composeRule.onNodeWithTag("start_run_btn").performScrollTo().performClick()
        assertTrue(started)
    }

    @Test
    fun `active recording view displays outdoor metrics auto-paused badge mute toggle pause and finish`() {
        var muteToggled = false
        var pausedClicked = false
        var finishedClicked = false

        val uiState = RecordUiState(
            live = LiveRunUiState(
                sessionState = RunSessionState.AUTO_PAUSED,
                isAudioMuted = false,
                settings = UserSettings(distanceUnit = DistanceUnit.MILE),
                snapshot = RunSessionSnapshot(
                    runId = 10L,
                    state = RunSessionState.AUTO_PAUSED,
                    movingTimeMs = 1_500_000L, // 25:00
                    distanceMeters = 4_828.032, // 3.00 mi
                    avgPaceSecPerKm = 310.7, // ~8:20 /mi
                    currentPaceSecPerKm = null,
                    elevationGainMeters = 30.0, // ~98 ft
                    routePoints = listOf(RoutePoint(37.77, -122.41, 0), RoutePoint(37.78, -122.41, 0)),
                ),
            ),
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RecordScreen(
                    uiState = uiState,
                    callbacks = RecordScreenCallbacks(
                        onToggleMuteAudioCues = { muteToggled = true },
                        onPauseRun = { pausedClicked = true },
                        onFinishRun = { finishedClicked = true },
                    ),
                )
            }
        }

        composeRule.onNodeWithTag("record_active_view").assertIsDisplayed()
        composeRule.onNodeWithTag("auto_paused_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("active_distance_value").assertTextContains("3.00")
        composeRule.onNodeWithTag("active_moving_time_value").assertTextContains("25:00")
        composeRule.onNodeWithTag("active_elevation_gain_value").assertTextContains("+98 ft")
        composeRule.onNodeWithTag("route_map_canvas").assertIsDisplayed()

        composeRule.onNodeWithTag("mute_cues_btn").performClick()
        assertTrue(muteToggled)

        composeRule.onNodeWithTag("pause_resume_btn").performScrollTo().performClick()
        assertTrue(pausedClicked)

        composeRule.onNodeWithTag("finish_run_btn").performScrollTo().performClick()
        assertTrue(finishedClicked)
    }

    @Test
    fun `crash recovery dialog dispatches Resume FinishAndSave and Discard`() {
        var resumedId: Long? = null
        var finishedId: Long? = null
        var discardedId: Long? = null

        val uiState = RecordUiState(
            live = LiveRunUiState(
                sessionState = RunSessionState.IDLE,
                recoverableRun = RecoverableRunPrompt(
                    runId = 77L,
                    startedAtMs = 1_000L,
                    elapsedTimeMs = 600_000L,
                    movingTimeMs = 540_000L,
                    distanceMeters = 2_000.0,
                    wasPaused = true,
                    pointCount = 120,
                ),
            ),
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RecordScreen(
                    uiState = uiState,
                    callbacks = RecordScreenCallbacks(
                        onResumeRecoveredRun = { resumedId = it },
                        onFinishRecoveredRun = { finishedId = it },
                        onDiscardRecoveredRun = { discardedId = it },
                    ),
                )
            }
        }

        composeRule.onNodeWithTag("crash_recovery_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("crash_resume_btn").performClick()
        assertEquals(77L, resumedId)

        composeRule.onNodeWithTag("crash_finish_save_btn").performClick()
        assertEquals(77L, finishedId)

        composeRule.onNodeWithTag("crash_discard_btn").performClick()
        assertEquals(77L, discardedId)
    }

    @Test
    fun `post-run save view renders New PRs banner editable title type notes Save and Discard`() {
        var saved = false
        var discarded = false
        var selectedType: RunType? = null
        var titleEdited = ""

        val summary = RunSessionSummary(
            runId = 55L,
            startedAtMs = 1_000L,
            endedAtMs = 301_000L,
            elapsedTimeMs = 300_000L,
            movingTimeMs = 300_000L,
            distanceMeters = 1_200.0,
            elevationGainMeters = 18.0,
            elevationLossMeters = 12.0,
            avgPaceSecPerKm = 250.0,
            ngpSpeedMps = 4.1,
            ngpSecPerKm = 243.9,
            rtss = 14.0,
            encodedPolyline = "_p~iF~ps|U",
            splitsKm = emptyList(),
            splitsMile = emptyList(),
            personalRecords = emptyList(),
            trackPoints = emptyList(),
        )
        val uiState = RecordUiState(
            live = LiveRunUiState(
                sessionState = RunSessionState.FINISHED,
                postRunSummary = PostRunSummaryUiState(
                    runId = 55L,
                    startedAtMs = 1_000L,
                    endedAtMs = 301_000L,
                    elapsedTimeMs = 300_000L,
                    movingTimeMs = 300_000L,
                    distanceMeters = 1_200.0,
                    elevationGainMeters = 18.0,
                    elevationLossMeters = 12.0,
                    avgPaceSecPerKm = 250.0,
                    ngpSecPerKm = 243.9,
                    rtss = 14.0,
                    encodedPolyline = "_p~iF~ps|U",
                    routePoints = listOf(RoutePoint(37.77, -122.41, 0), RoutePoint(37.78, -122.41, 0)),
                    defaultTitle = "Morning Run",
                    selectedShoeId = null,
                    newPrs = listOf(NewPrUiModel("1K", 250_000L)),
                    summary = summary,
                ),
            ),
            draftTitle = "Morning Run",
            draftRunType = RunType.EASY,
            draftNotes = "",
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RecordScreen(
                    uiState = uiState,
                    callbacks = RecordScreenCallbacks(
                        onPostRunTitleChanged = { titleEdited = it },
                        onPostRunTypeSelected = { selectedType = it },
                        onSaveRun = { saved = true },
                        onDiscardRun = { discarded = true },
                    ),
                )
            }
        }

        composeRule.onNodeWithTag("record_post_run_view").assertIsDisplayed()
        composeRule.onNodeWithTag("post_run_new_prs_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("post_run_title_input").performScrollTo().performTextReplacement("Speed Workout")
        assertEquals("Speed Workout", titleEdited)

        composeRule.onNodeWithTag("post_run_type_TEMPO").performScrollTo().performClick()
        assertEquals(RunType.TEMPO, selectedType)

        composeRule.onNodeWithTag("post_run_save_btn").performScrollTo().performClick()
        assertTrue(saved)

        composeRule.onNodeWithTag("post_run_discard_btn").performScrollTo().performClick()
        assertTrue(discarded)
    }

    @Test
    fun `quick cue picker validates negative empty overflow inputs in DISTANCE and TIME modes and clears stale errors on mode or settings change`() {
        var applied: Triple<CueTriggerMode, Int?, Int?>? = null
        var currentSettings by mutableStateOf(
            UserSettings(
                audioCuesEnabled = true,
                cueTriggerMode = CueTriggerMode.DISTANCE,
                cueDistanceIntervalMeters = 500,
                cueTimeIntervalSeconds = 120,
            ),
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RecordScreen(
                    uiState = RecordUiState(
                        live = LiveRunUiState(
                            sessionState = RunSessionState.IDLE,
                            settings = currentSettings,
                        ),
                    ),
                    callbacks = RecordScreenCallbacks(
                        onApplyQuickCueConfig = { m, d, t -> applied = Triple(m, d, t) },
                    ),
                )
            }
        }

        composeRule.onNodeWithTag("audio_cue_summary_chip").performScrollTo().performClick()
        composeRule.onNodeWithTag("quick_cue_picker_dialog").assertIsDisplayed()

        // Negative, empty, and overflow in DISTANCE mode show error
        listOf("-5", "", "999999999999").forEach { bad ->
            composeRule.onNodeWithTag("quick_cue_custom_input").performTextReplacement(bad)
            composeRule.onNodeWithTag("quick_cue_apply_btn").performClick()
            composeRule.onNodeWithText("Enter an integer >= 1").assertIsDisplayed()
        }

        // Settings emission while dialog is open resets stale error cleanly
        currentSettings = currentSettings.copy(cueDistanceIntervalMeters = 1_000)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Enter an integer >= 1").assertDoesNotExist()

        // Switch to TIME mode, test invalid inputs ("0", "-5", "", "999999999999"), mode switch reset, and valid apply ("90")
        composeRule.onNodeWithTag("quick_cue_mode_time").performClick()
        listOf("0", "-5", "", "999999999999").forEach { bad ->
            composeRule.onNodeWithTag("quick_cue_custom_input").performTextReplacement(bad)
            composeRule.onNodeWithTag("quick_cue_apply_btn").performClick()
            composeRule.onNodeWithText("Enter an integer >= 1").assertIsDisplayed()
        }

        // Switching mode clears stale error
        composeRule.onNodeWithTag("quick_cue_mode_distance").performClick()
        composeRule.onNodeWithText("Enter an integer >= 1").assertDoesNotExist()

        // Switch back to TIME and apply 90s
        composeRule.onNodeWithTag("quick_cue_mode_time").performClick()
        composeRule.onNodeWithTag("quick_cue_custom_input").performTextReplacement("90")
        composeRule.onNodeWithTag("quick_cue_apply_btn").performClick()
        assertEquals(Triple(CueTriggerMode.TIME, null, 90), applied)
    }
}
