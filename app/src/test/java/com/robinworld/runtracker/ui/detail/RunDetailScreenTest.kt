package com.robinworld.runtracker.ui.detail

import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.metrics.IntervalSplit
import com.robinworld.runtracker.domain.metrics.RouteChartProjection
import com.robinworld.runtracker.domain.metrics.SplitInput
import com.robinworld.runtracker.domain.metrics.TrackPointSample
import com.robinworld.runtracker.domain.weather.WeatherSnapshot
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
class RunDetailScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `NotFound state displays clean message and back button`() {
        var navigatedBack = false
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RunDetailScreen(
                    uiState = RunDetailUiState(loadState = RunDetailLoadState.NotFound),
                    callbacks = RunDetailCallbacks(),
                    onNavigateBack = { navigatedBack = true },
                )
            }
        }

        composeRule.onNodeWithTag("detail_not_found").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_not_found_back_btn").performClick()
        assertTrue(navigatedBack)
    }

    @Test
    fun `renders full activity detail in requested order with 500m splits default PR highlight edit delete and export GPX`() {
        var prHighlightedId: Long? = null
        var scrubbedFraction: Float? = null
        var savedMetadata: Triple<String, String, RunType>? = null
        var savedShoeId: Long? = -1L
        var deletedConfirmed = false
        var exportedRunId: Long? = null

        val trackSamples = listOf(
            TrackPointSample(0, 0, 1_700_000_000_000L, 37.770, -122.420, 12.0, 4.0f, 0.0, true),
            TrackPointSample(1, 0, 1_700_000_125_000L, 37.775, -122.418, 22.0, 4.0f, 500.0, true),
            TrackPointSample(2, 0, 1_700_000_250_000L, 37.780, -122.415, 18.0, 4.0f, 1_000.0, true),
        )
        val projectedRoute = RouteChartProjection.projectRoute(trackSamples, 300.0)
        val chartSeries = RouteChartProjection.buildChartSeries(trackSamples)
        val splits = RouteChartProjection.prepareSplits(
            storedSplits = listOf(
                SplitInput(DistanceUnit.KM, 1, 1_000.0, 250_000L, 10.0, 4.0, 245.0),
            ),
            trackPoints = trackSamples,
            activeUnit = DistanceUnit.KM,
        )
        val zones = RouteChartProjection.computePaceZoneBreakdown(trackSamples, 300.0)
        val scrubSample = chartSeries.sampleAtFraction(0.5f)

        val content = RunDetailContent(
            run = RunEntity(
                id = 99L,
                status = RunStatus.COMPLETED,
                title = "Lake Tempo",
                notes = "Steady cruise",
                runType = RunType.TEMPO,
                startedAtMs = 1_700_000_000_000L,
                endedAtMs = 1_700_000_250_000L,
                elapsedTimeMs = 250_000L,
                movingTimeMs = 250_000L,
                distanceMeters = 1_000.0,
                elevationGainMeters = 10.0,
                elevationLossMeters = 4.0,
                avgPaceSecPerKm = 250.0,
                ngpSecPerKm = 245.0,
                rtss = 18.0,
                shoeId = 5L,
            ),
            displayTitle = "Lake Tempo",
            unit = DistanceUnit.KM,
            thresholdPaceSecPerKm = 300.0,
            shoeName = "Pegasus 41",
            editableShoes = listOf(
                ShoeEntity(id = 5L, name = "Pegasus 41", createdAtMs = 100L),
                ShoeEntity(id = 6L, name = "Alphafly", createdAtMs = 200L),
            ),
            prs = listOf(
                RunDetailPrUiModel(11L, "1K", "1K", 250_000L, true, 0, 2),
            ),
            selectedPrId = null,
            paceSegments = projectedRoute.segments,
            fallbackRoutePoints = projectedRoute.routePoints,
            highlightedRoutePoints = emptyList(),
            chartSeries = chartSeries,
            scrubFraction = 0.5f,
            scrubSample = scrubSample,
            scrubLocation = LatLon(37.775, -122.418),
            splits = splits,
            paceZones = zones,
            splits500m = listOf(
                IntervalSplit(1, 0.0, 500.0, 500.0, 125_000L, 125_000L, 250.0, 0.0, 10.0, 0.0),
                IntervalSplit(2, 500.0, 1_000.0, 500.0, 125_000L, 250_000L, 250.0, 0.0, 0.0, 4.0),
            ),
            weather = WeatherSnapshot(
                temperatureC = 19.0,
                feelsLikeC = 18.0,
                humidityPct = 55,
                windSpeedKmh = 14.0,
                windGustsKmh = 21.0,
                windDirectionDeg = 180.0,
                weatherCode = 0,
            ),
            runBearingDeg = 0.0,
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RunDetailScreen(
                    uiState = RunDetailUiState(loadState = RunDetailLoadState.Ready(content)),
                    callbacks = RunDetailCallbacks(
                        onSelectPrHighlight = { prHighlightedId = it },
                        onScrubChart = { scrubbedFraction = it },
                        onSaveMetadata = { title, notes, type, shoeId ->
                            savedMetadata = Triple(title, notes, type)
                            savedShoeId = shoeId
                        },
                        onDeleteRun = { deletedConfirmed = true },
                        onExportGpx = { exportedRunId = it },
                    ),
                    onNavigateBack = {},
                )
            }
        }

        // Verify strict top-to-bottom section ordering:
        // Summary -> Weather -> Splits -> Route Map -> PRs -> Elevation/Pace Profiles -> Pace Zones
        val summaryTop = composeRule.onNodeWithTag("detail_metrics_card").fetchSemanticsNode().positionInRoot.y
        val weatherTop = composeRule.onNodeWithTag("weather_wind_card").fetchSemanticsNode().positionInRoot.y
        val splitsTop = composeRule.onNodeWithTag("detail_splits_card").fetchSemanticsNode().positionInRoot.y
        val mapTop = composeRule.onNodeWithTag("pace_route_map_canvas").fetchSemanticsNode().positionInRoot.y
        val prsTop = composeRule.onNodeWithTag("detail_pr_section").fetchSemanticsNode().positionInRoot.y
        val elevTop = composeRule.onNodeWithTag("detail_elevation_chart").fetchSemanticsNode().positionInRoot.y
        val paceTop = composeRule.onNodeWithTag("detail_pace_chart").fetchSemanticsNode().positionInRoot.y
        val zonesTop = composeRule.onNodeWithTag("detail_pace_zones_card").fetchSemanticsNode().positionInRoot.y

        assertTrue("Expected Summary above Weather ($summaryTop < $weatherTop)", summaryTop < weatherTop)
        assertTrue("Expected Weather above Splits ($weatherTop < $splitsTop)", weatherTop < splitsTop)
        assertTrue("Expected Splits above Route Map ($splitsTop < $mapTop)", splitsTop < mapTop)
        assertTrue("Expected Route Map above PRs ($mapTop < $prsTop)", mapTop < prsTop)
        assertTrue("Expected PRs above Elevation Chart ($prsTop < $elevTop)", prsTop < elevTop)
        assertTrue("Expected Elevation Chart above Pace Chart ($elevTop < $paceTop)", elevTop < paceTop)
        assertTrue("Expected Pace Chart above Pace Zones ($paceTop < $zonesTop)", paceTop < zonesTop)

        // Summary panel is at the top and immediately visible
        composeRule.onNodeWithTag("detail_metric_distance").assertIsDisplayed().assertTextContains("1.00 km")
        composeRule.onNodeWithTag("detail_metric_avg_pace").assertTextContains("4:10 /km")
        composeRule.onNodeWithTag("detail_metric_ngp").assertTextContains("4:05 /km")
        composeRule.onNodeWithTag("detail_metric_rtss").assertTextContains("18")
        composeRule.onNodeWithTag("detail_notes_text").assertTextContains("Steady cruise")

        // NGP and rTSS info dialogs
        composeRule.onNodeWithTag("detail_ngp_info_btn").performScrollTo().performClick()
        composeRule.onNodeWithTag("metric_info_dialog_NGP").assertIsDisplayed()
        composeRule.onNodeWithTag("metric_info_dismiss_btn").performClick()
        composeRule.onNodeWithTag("detail_rtss_info_btn").performScrollTo().performClick()
        composeRule.onNodeWithTag("metric_info_dialog_RTSS").assertIsDisplayed()
        composeRule.onNodeWithTag("metric_info_dismiss_btn").performClick()

        // Weather & Wind card
        composeRule.onNodeWithTag("weather_wind_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("weather_wind_speed").assertTextContains("14 km/h")
        composeRule.onNodeWithTag("weather_wind_effect_chip").assertTextContains("Tailwind")
        composeRule.onNodeWithTag("weather_condition").assertTextContains("Clear")

        // Splits default to 500m when intervalSplits500m is non-empty, and toggle cleanly to 1 km and back
        composeRule.onNodeWithTag("detail_splits_toggle_500m").performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag("detail_splits_toggle_unit").assertIsNotSelected()
        composeRule.onNodeWithTag("interval_split_row_1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("interval_split_dist_1").assertTextContains("0.5k")
        composeRule.onNodeWithTag("interval_split_elev_1").assertTextContains("+10/-0")
        composeRule.onNodeWithTag("interval_split_row_2").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("interval_split_dist_2").assertTextContains("1.0k")
        composeRule.onNodeWithTag("interval_split_total_2").assertTextContains("04:10")
        composeRule.onNodeWithTag("interval_split_elev_2").assertTextContains("+0/-4")
        composeRule.onNodeWithTag("detail_metric_moving_time").performScrollTo().assertTextContains("04:10")
        composeRule.onNodeWithTag("detail_split_row_1").assertDoesNotExist()

        composeRule.onNodeWithTag("detail_splits_toggle_unit").performScrollTo().performClick()
        composeRule.onNodeWithTag("detail_splits_toggle_unit").assertIsSelected()
        composeRule.onNodeWithTag("detail_split_row_1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("interval_split_row_1").assertDoesNotExist()

        composeRule.onNodeWithTag("detail_splits_toggle_500m").performScrollTo().performClick()
        composeRule.onNodeWithTag("interval_split_row_1").performScrollTo().assertIsDisplayed()

        // Map & PR chip
        composeRule.onNodeWithTag("pace_route_map_canvas").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_pr_chip_1K").performScrollTo().performClick()
        assertEquals(11L, prHighlightedId)

        // Elevation & Pace charts
        composeRule.onNodeWithTag("detail_chart_scrub_readout").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_chart_scrub_clear_btn").performClick()
        assertEquals(null, scrubbedFraction)

        composeRule.onNodeWithTag("detail_elevation_chart").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_elevation_chart").performTouchInput {
            click(center)
        }
        assertTrue((scrubbedFraction ?: -1f) in 0.4f..0.6f)
        composeRule.onNodeWithTag("detail_pace_chart").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("detail_pace_zones_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_pace_zone_pct_5").assertTextContains("100%", substring = true)

        // Export GPX hook
        composeRule.onNodeWithTag("detail_export_gpx_btn").performClick()
        assertEquals(99L, exportedRunId)

        // Edit metadata dialog
        composeRule.onNodeWithTag("detail_edit_btn").performClick()
        composeRule.onNodeWithTag("detail_edit_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_edit_title_input").performTextReplacement("Track 1K TT")
        composeRule.onNodeWithTag("detail_edit_type_RACE").performClick()
        composeRule.onNodeWithTag("detail_edit_shoe_selector").performClick()
        composeRule.onNodeWithTag("detail_edit_shoe_option_6").performClick()
        composeRule.onNodeWithTag("detail_edit_notes_input").performTextReplacement("All out")
        composeRule.onNodeWithTag("detail_edit_save_btn").performClick()

        assertEquals(Triple("Track 1K TT", "All out", RunType.RACE), savedMetadata)
        assertEquals(6L, savedShoeId)

        // Delete confirmation dialog
        composeRule.onNodeWithTag("detail_delete_btn").performClick()
        composeRule.onNodeWithTag("detail_delete_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_delete_confirm_btn").performClick()
        assertTrue(deletedConfirmed)
    }

    @Test
    fun `export GPX button without hook shows unavailable snackbar and statusMessage renders cleanly`() {
        var dismissedStatus = false
        val content = RunDetailContent(
            run = RunEntity(id = 1L, status = RunStatus.COMPLETED, startedAtMs = 1_000L, title = "Run"),
            displayTitle = "Run",
            unit = DistanceUnit.KM,
            thresholdPaceSecPerKm = 300.0,
            shoeName = null,
            editableShoes = emptyList(),
            prs = emptyList(),
            selectedPrId = null,
            paceSegments = emptyList(),
            fallbackRoutePoints = emptyList(),
            highlightedRoutePoints = emptyList(),
            chartSeries = RouteChartProjection.buildChartSeries(emptyList()),
            scrubFraction = null,
            scrubSample = null,
            scrubLocation = null,
            splits = emptyList(),
            paceZones = RouteChartProjection.computePaceZoneBreakdown(emptyList(), 300.0),
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RunDetailScreen(
                    uiState = RunDetailUiState(
                        loadState = RunDetailLoadState.Ready(content),
                        statusMessage = "GPX exported: run.gpx",
                    ),
                    callbacks = RunDetailCallbacks(
                        onExportGpx = null,
                        onDismissStatus = { dismissedStatus = true },
                    ),
                    onNavigateBack = {},
                )
            }
        }

        composeRule.onNodeWithText("GPX exported: run.gpx").assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(5_000L)
        composeRule.waitForIdle()
        assertTrue(dismissedStatus)

        composeRule.onNodeWithTag("detail_export_gpx_btn").performClick()
        composeRule.onNodeWithText("GPX export unavailable").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_wind_card").assertDoesNotExist()
    }

    @Test
    fun `splits table falls back to 1 mi default when 500m interval splits are empty`() {
        val content = RunDetailContent(
            run = RunEntity(id = 2L, status = RunStatus.COMPLETED, startedAtMs = 1_000L, title = "Mile Run"),
            displayTitle = "Mile Run",
            unit = DistanceUnit.MILE,
            thresholdPaceSecPerKm = 300.0,
            shoeName = null,
            editableShoes = emptyList(),
            prs = emptyList(),
            selectedPrId = null,
            paceSegments = emptyList(),
            fallbackRoutePoints = emptyList(),
            highlightedRoutePoints = emptyList(),
            chartSeries = RouteChartProjection.buildChartSeries(emptyList()),
            scrubFraction = null,
            scrubSample = null,
            scrubLocation = null,
            splits = listOf(
                com.robinworld.runtracker.domain.metrics.SplitDisplayRow(
                    splitNumber = 1,
                    unitType = DistanceUnit.MILE,
                    distanceMeters = 1_609.344,
                    durationMs = 480_000L,
                    paceSecPerKm = 298.26,
                    elevationGainMeters = 5.0,
                    elevationLossMeters = 2.0,
                    avgGradeAdjustedPaceSecPerKm = 295.0,
                    paceRatioToFastest = 1f,
                ),
            ),
            paceZones = RouteChartProjection.computePaceZoneBreakdown(emptyList(), 300.0),
            splits500m = emptyList(),
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RunDetailScreen(
                    uiState = RunDetailUiState(loadState = RunDetailLoadState.Ready(content)),
                    callbacks = RunDetailCallbacks(),
                    onNavigateBack = {},
                )
            }
        }

        composeRule.onNodeWithTag("detail_splits_toggle_unit").performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag("detail_splits_toggle_unit").assertTextContains("1 mi")
        composeRule.onNodeWithTag("detail_splits_toggle_500m").assertIsNotSelected()
        composeRule.onNodeWithTag("detail_split_row_1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_splits_toggle_500m").performScrollTo().performClick()
        composeRule.onNodeWithTag("interval_splits_empty").performScrollTo().assertIsDisplayed()
    }
}
