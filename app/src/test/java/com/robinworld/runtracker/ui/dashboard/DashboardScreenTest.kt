package com.robinworld.runtracker.ui.dashboard

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.analytics.DashboardAnalytics
import com.robinworld.runtracker.domain.analytics.RunSummaryInput
import com.robinworld.runtracker.domain.analytics.VolumeRange
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.ui.theme.RunTrackerTheme
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DashboardScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `loading settings state shows spinner without flashing defaults`() {
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                DashboardScreen(
                    uiState = DashboardUiState(settingsState = UserSettingsLoadState.Loading),
                    callbacks = DashboardCallbacks(),
                )
            }
        }
        composeRule.onNodeWithTag("dashboard_loading").assertIsDisplayed()
    }

    @Test
    fun `empty state shows Start a Run CTA and dispatches onOpenTrack`() {
        var openedTrack = false
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                DashboardScreen(
                    uiState = DashboardUiState(
                        settingsState = UserSettingsLoadState.Ready(UserSettings()),
                        hasAnyCompletedRuns = false,
                    ),
                    callbacks = DashboardCallbacks(onOpenTrack = { openedTrack = true }),
                )
            }
        }
        composeRule.onNodeWithTag("dashboard_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_start_run_btn").performClick()
        assertTrue(openedTrack)
    }

    @Test
    fun `renders weekly goal streak volume range chips heatmap PMC card and recent runs`() {
        var selectedRange: VolumeRange? = null
        var openedTrends = false
        var clickedRunId: Long? = null

        val today = LocalDate.of(2025, 3, 12)
        val ts = today.minusDays(1).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val snapshot = DashboardAnalytics.compute(
            runs = listOf(
                RunSummaryInput(10L, ts, 16_093.44, 4_800_000L, rtss = 95.0),
            ),
            weeklyGoalMeters = 32_186.88, // 20 mi
            todayEpochDay = today.toEpochDay(),
            zoneOffsetSeconds = 0,
            volumeRange = VolumeRange.W4,
        )

        val uiState = DashboardUiState(
            settingsState = UserSettingsLoadState.Ready(
                UserSettings(distanceUnit = DistanceUnit.MILE, weeklyDistanceGoalMeters = 32_186.88),
            ),
            selectedRange = VolumeRange.W4,
            snapshot = snapshot,
            recentRuns = listOf(
                DashboardRecentRunUiModel(
                    id = 10L,
                    title = "Bridge 10-Miler",
                    startedAtMs = ts,
                    runType = RunType.LONG,
                    distanceMeters = 16_093.44,
                    movingTimeMs = 4_800_000L,
                    avgPaceSecPerKm = 298.26,
                    routePoints = listOf(RoutePoint(37.77, -122.42, 0), RoutePoint(37.78, -122.41, 0)),
                ),
            ),
            hasAnyCompletedRuns = true,
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                DashboardScreen(
                    uiState = uiState,
                    callbacks = DashboardCallbacks(
                        onVolumeRangeSelected = { selectedRange = it },
                        onOpenTrends = { openedTrends = true },
                        onRunClick = { clickedRunId = it },
                    ),
                )
            }
        }

        composeRule.onNodeWithTag("dashboard_weekly_goal_card").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_weekly_distance").assertTextContains("10.00 mi")
        composeRule.onNodeWithTag("dashboard_weekly_goal_pct").assertTextContains("50%")
        composeRule.onNodeWithTag("dashboard_streak_badge").assertTextContains("1d streak", substring = true)

        composeRule.onNodeWithTag("dashboard_volume_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_volume_chart").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_volume_range_W12").performClick()
        assertEquals(VolumeRange.W12, selectedRange)
        composeRule.onNodeWithTag("dashboard_volume_range_Y1").performClick()
        assertEquals(VolumeRange.Y1, selectedRange)

        composeRule.onNodeWithTag("dashboard_heatmap_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_heatmap_canvas").assertIsDisplayed()

        composeRule.onNodeWithTag("dashboard_pmc_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_pmc_status", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_pmc_card").performClick()
        assertTrue(openedTrends)

        composeRule.onNodeWithTag("dashboard_recent_run_10").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Bridge 10-Miler").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_recent_run_10").performClick()
        assertEquals(10L, clickedRunId)
    }
}
