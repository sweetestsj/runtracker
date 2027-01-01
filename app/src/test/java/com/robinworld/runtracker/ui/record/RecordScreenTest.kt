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
import com.robinworld.runtracker.domain.metrics.IntervalSplit
import com.robinworld.runtracker.domain.tracking.RunSessionSnapshot
import com.robinworld.runtracker.domain.tracking.RunSessionState
import com.robinworld.runtracker.domain.tracking.RunSessionSummary
import com.robinworld.runtracker.domain.weather.WeatherLoadState
import com.robinworld.runtracker.domain.weather.WeatherSnapshot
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

        val cueChipTop = composeRule.onNodeWithTag("audio_cue_summary_chip").fetchSemanticsNode().positionInRoot.y
        val startBtnTop = composeRule.onNodeWithTag("start_run_btn").fetchSemanticsNode().positionInRoot.y
        val autoPauseCardTop = composeRule.onNodeWithTag("pre_run_auto_pause_card").fetchSemanticsNode().positionInRoot.y
        assertTrue("Expected cue chip above Start Run ($cueChipTop < $startBtnTop)", cueChipTop < startBtnTop)
        assertTrue("Expected Start Run above Auto-Pause ($startBtnTop < $autoPauseCardTop)", startBtnTop < autoPauseCardTop)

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

        // Save Run button must be immediately visible before any scroll and strictly above summary panel
        composeRule.onNodeWithTag("post_run_save_btn").assertIsDisplayed()
        val saveBtnBoundsBeforeScroll = composeRule.onNodeWithTag("post_run_save_btn").fetchSemanticsNode().boundsInRoot
        val summaryBounds = composeRule.onNodeWithTag("post_run_summary_panel").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected Save Run button strictly above summary panel " +
                "(${saveBtnBoundsBeforeScroll.top}..${saveBtnBoundsBeforeScroll.bottom} < ${summaryBounds.top})",
            saveBtnBoundsBeforeScroll.top < summaryBounds.top &&
                saveBtnBoundsBeforeScroll.bottom < summaryBounds.top,
        )

        composeRule.onNodeWithTag("post_run_save_btn").performClick()
        assertTrue(saved)

        composeRule.onNodeWithTag("post_run_new_prs_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("post_run_title_input").performScrollTo().performTextReplacement("Speed Workout")
        assertEquals("Speed Workout", titleEdited)

        composeRule.onNodeWithTag("post_run_type_TEMPO").performScrollTo().performClick()
        assertEquals(RunType.TEMPO, selectedType)

        composeRule.onNodeWithTag("post_run_discard_btn").performScrollTo().assertIsDisplayed()
        val saveBtnBoundsAfterScroll = composeRule.onNodeWithTag("post_run_save_btn").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(saveBtnBoundsBeforeScroll.top, saveBtnBoundsAfterScroll.top, 0.5f)

        composeRule.onNodeWithTag("post_run_discard_btn").performClick()
        assertTrue(discarded)
    }

    @Test
    fun `post-run view orders Summary and Weather above 500m splits above Route Map and opens NGP rTSS info dialogs`() {
        val summary = RunSessionSummary(
            runId = 88L,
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
        val splits500m = listOf(
            IntervalSplit(1, 0.0, 500.0, 500.0, 122_000L, 122_000L, 244.0, -6.0, 6.0, 0.0),
            IntervalSplit(2, 500.0, 1_000.0, 500.0, 128_000L, 250_000L, 256.0, 6.0, 12.0, 4.0),
            IntervalSplit(3, 1_000.0, 1_200.0, 200.0, 50_000L, 300_000L, 250.0, 0.0, 0.0, 8.0, isPartial = true),
        )
        val weather = WeatherSnapshot(
            temperatureC = 18.0,
            feelsLikeC = 16.0,
            humidityPct = 62,
            windSpeedKmh = 20.0,
            windGustsKmh = 31.0,
            windDirectionDeg = 0.0,
            weatherCode = 2,
        )
        val uiState = RecordUiState(
            live = LiveRunUiState(
                sessionState = RunSessionState.FINISHED,
                postRunSummary = PostRunSummaryUiState(
                    runId = 88L,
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
                    newPrs = emptyList(),
                    summary = summary,
                    intervalSplits500m = splits500m,
                    weatherState = WeatherLoadState.Loaded(weather),
                    runBearingDeg = 0.0,
                ),
            ),
            draftTitle = "Morning Run",
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RecordScreen(uiState = uiState, callbacks = RecordScreenCallbacks())
            }
        }

        composeRule.onNodeWithTag("post_run_save_btn").assertIsDisplayed()
        val saveBtnBounds = composeRule.onNodeWithTag("post_run_save_btn").fetchSemanticsNode().boundsInRoot
        val summaryTop = composeRule.onNodeWithTag("post_run_summary_panel").fetchSemanticsNode().positionInRoot.y
        val weatherTop = composeRule.onNodeWithTag("weather_wind_card").fetchSemanticsNode().positionInRoot.y
        val splitsTop = composeRule.onNodeWithTag("post_run_500m_splits_card").fetchSemanticsNode().positionInRoot.y
        val mapTop = composeRule.onNodeWithTag("route_map_canvas").fetchSemanticsNode().positionInRoot.y

        assertTrue(
            "Expected Save Run button strictly above summary panel (${saveBtnBounds.bottom} < $summaryTop)",
            saveBtnBounds.bottom < summaryTop,
        )
        assertTrue("Expected summary above weather ($summaryTop < $weatherTop)", summaryTop < weatherTop)
        assertTrue("Expected weather above 500m splits ($weatherTop < $splitsTop)", weatherTop < splitsTop)
        assertTrue("Expected 500m splits above route map ($splitsTop < $mapTop)", splitsTop < mapTop)

        composeRule.onNodeWithTag("weather_wind_speed").assertTextContains("20 km/h")
        composeRule.onNodeWithTag("weather_wind_gusts").assertTextContains("Gusts 31 km/h")
        composeRule.onNodeWithTag("weather_wind_direction").assertTextContains("N 0°")
        composeRule.onNodeWithTag("weather_wind_effect_chip").assertTextContains("Headwind")
        composeRule.onNodeWithTag("weather_condition").assertTextContains("Partly Cloudy")
        composeRule.onNodeWithTag("weather_temperature").assertTextContains("18°C", substring = true)
        composeRule.onNodeWithTag("weather_humidity").assertTextContains("62%")

        composeRule.onNodeWithTag("interval_split_dist_1").performScrollTo().assertTextContains("0.5k")
        composeRule.onNodeWithTag("interval_split_delta_1").assertTextContains("-0:06")
        composeRule.onNodeWithTag("interval_split_elev_1").assertTextContains("+6/-0")
        composeRule.onNodeWithTag("interval_split_dist_2").performScrollTo().assertTextContains("1.0k")
        composeRule.onNodeWithTag("interval_split_delta_2").assertTextContains("+0:06")
        composeRule.onNodeWithTag("interval_split_elev_2").assertTextContains("+12/-4")
        composeRule.onNodeWithTag("interval_split_dist_3").performScrollTo().assertTextContains("1.20k")
        composeRule.onNodeWithTag("interval_split_total_3").assertTextContains("05:00")
        composeRule.onNodeWithTag("interval_split_elev_3").assertTextContains("+0/-8")
        composeRule.onNodeWithTag("post_run_moving_time").performScrollTo().assertTextContains("05:00")

        // Tap NGP info icon -> dialog opens and dismisses cleanly
        composeRule.onNodeWithTag("post_run_ngp_info_btn").performScrollTo().performClick()
        composeRule.onNodeWithTag("metric_info_dialog_NGP").assertIsDisplayed()
        composeRule.onNodeWithTag("metric_info_dismiss_btn").performClick()
        composeRule.onNodeWithTag("metric_info_dialog_NGP").assertDoesNotExist()

        // Tap rTSS info icon -> dialog opens and dismisses cleanly
        composeRule.onNodeWithTag("post_run_rtss_info_btn").performScrollTo().performClick()
        composeRule.onNodeWithTag("metric_info_dialog_RTSS").assertIsDisplayed()
        composeRule.onNodeWithTag("metric_info_dismiss_btn").performClick()
        composeRule.onNodeWithTag("metric_info_dialog_RTSS").assertDoesNotExist()

        // Scroll all the way to Discard at the bottom and verify Save Run stays pinned at the top
        composeRule.onNodeWithTag("post_run_discard_btn").performScrollTo().assertIsDisplayed()
        val pinnedBounds = composeRule.onNodeWithTag("post_run_save_btn").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(saveBtnBounds.top, pinnedBounds.top, 0.5f)
        assertEquals(saveBtnBounds.bottom, pinnedBounds.bottom, 0.5f)
    }

    @Test
    fun `post-run weather offline state shows graceful fallback message`() {
        val summary = RunSessionSummary(
            runId = 89L,
            startedAtMs = 1_000L,
            endedAtMs = 61_000L,
            elapsedTimeMs = 60_000L,
            movingTimeMs = 60_000L,
            distanceMeters = 250.0,
            elevationGainMeters = 0.0,
            elevationLossMeters = 0.0,
            avgPaceSecPerKm = 240.0,
            ngpSpeedMps = null,
            ngpSecPerKm = null,
            rtss = null,
            encodedPolyline = "",
            splitsKm = emptyList(),
            splitsMile = emptyList(),
            personalRecords = emptyList(),
            trackPoints = emptyList(),
        )
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RecordScreen(
                    uiState = RecordUiState(
                        live = LiveRunUiState(
                            sessionState = RunSessionState.FINISHED,
                            postRunSummary = PostRunSummaryUiState(
                                runId = 89L,
                                startedAtMs = 1_000L,
                                endedAtMs = 61_000L,
                                elapsedTimeMs = 60_000L,
                                movingTimeMs = 60_000L,
                                distanceMeters = 250.0,
                                elevationGainMeters = 0.0,
                                elevationLossMeters = 0.0,
                                avgPaceSecPerKm = 240.0,
                                ngpSecPerKm = null,
                                rtss = null,
                                encodedPolyline = "",
                                routePoints = emptyList(),
                                defaultTitle = "Short Run",
                                selectedShoeId = null,
                                newPrs = emptyList(),
                                summary = summary,
                                weatherState = WeatherLoadState.Unavailable,
                            ),
                        ),
                    ),
                    callbacks = RecordScreenCallbacks(),
                )
            }
        }
        composeRule.onNodeWithTag("weather_unavailable").assertIsDisplayed()
        composeRule.onNodeWithText("Weather unavailable offline").assertIsDisplayed()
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

    @Test
    fun `audio cue summary chip shows 0_1 to 0_5k ramp badge when ramp is active in DISTANCE mode`() {
        var currentSettings by mutableStateOf(
            UserSettings(
                audioCuesEnabled = true,
                cueTriggerMode = CueTriggerMode.DISTANCE,
                cueDistanceIntervalMeters = 500,
                cueWarmupRampEnabled = true,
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
                    callbacks = RecordScreenCallbacks(),
                )
            }
        }

        composeRule.onNodeWithTag("audio_cue_summary_chip").assertTextContains("0.1–0.5k ramp · every 500m")

        currentSettings = currentSettings.copy(cueWarmupRampEnabled = false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("audio_cue_summary_chip").assertTextContains("Audio: Every 500 m")

        currentSettings = currentSettings.copy(cueWarmupRampEnabled = true, cueDistanceIntervalMeters = 100)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("audio_cue_summary_chip").assertTextContains("Audio: Every 100 m")

        currentSettings = currentSettings.copy(cueTriggerMode = CueTriggerMode.TIME, cueTimeIntervalSeconds = 120)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("audio_cue_summary_chip").assertTextContains("Audio: Every 120 s")
    }

    @Test
    fun `interval splits card renders 2-decimal partial distance and consistent +0-0 elevation cleanly`() {
        val splits = listOf(
            IntervalSplit(20, 9_500.0, 10_000.0, 500.0, 150_000L, 3_000_000L, 300.0, 0.0, 0.0, 0.0, isPartial = false),
            IntervalSplit(21, 10_000.0, 10_250.0, 250.0, 75_000L, 3_075_000L, 300.0, 0.0, 0.2, 0.1, isPartial = true),
        )
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                com.robinworld.runtracker.ui.components.IntervalSplitsCard(
                    splits = splits,
                    unit = DistanceUnit.KM,
                )
            }
        }

        composeRule.onNodeWithTag("interval_split_dist_20").assertTextContains("10.0k")
        composeRule.onNodeWithTag("interval_split_elev_20").assertTextContains("+0/-0")
        composeRule.onNodeWithTag("interval_split_dist_21").assertTextContains("10.25k")
        composeRule.onNodeWithTag("interval_split_total_21").assertTextContains("51:15")
        composeRule.onNodeWithTag("interval_split_elev_21").assertTextContains("+0/-0")
    }
}
