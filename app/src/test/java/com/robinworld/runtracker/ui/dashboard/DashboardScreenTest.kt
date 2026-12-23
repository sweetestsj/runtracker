package com.robinworld.runtracker.ui.dashboard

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
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.analytics.DashboardAnalytics
import com.robinworld.runtracker.domain.analytics.RunSummaryInput
import com.robinworld.runtracker.domain.analytics.VolumeRange
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.domain.metrics.RunFilterCriteria
import com.robinworld.runtracker.ui.history.HistoryPrBadgeUiModel
import com.robinworld.runtracker.ui.history.HistoryRunCardUiModel
import com.robinworld.runtracker.ui.history.HistoryScreenCallbacks
import com.robinworld.runtracker.ui.history.HistoryUiState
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
    fun `loading history settings state also blocks rendering until ready`() {
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                DashboardScreen(
                    uiState = DashboardUiState(settingsState = UserSettingsLoadState.Ready(UserSettings())),
                    callbacks = DashboardCallbacks(),
                    historyUiState = HistoryUiState(settingsState = UserSettingsLoadState.Loading),
                )
            }
        }
        composeRule.onNodeWithTag("dashboard_loading").assertIsDisplayed()
    }

    @Test
    fun `empty state shows Runs title Start a Run CTA and dispatches onOpenTrack`() {
        var openedTrack = false
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                DashboardScreen(
                    uiState = DashboardUiState(
                        settingsState = UserSettingsLoadState.Ready(UserSettings()),
                        hasAnyCompletedRuns = false,
                    ),
                    callbacks = DashboardCallbacks(onOpenTrack = { openedTrack = true }),
                    historyUiState = HistoryUiState(
                        settingsState = UserSettingsLoadState.Ready(UserSettings()),
                        totalCompletedRunsCount = 0,
                    ),
                )
            }
        }
        composeRule.onNodeWithText("Runs").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_start_run_btn").performClick()
        assertTrue(openedTrack)
    }

    @Test
    fun `merged Runs tab orders Recent Runs above Heatmap Weekly Volume PMC and caps at 5 with Show More unfold`() {
        var selectedRange: VolumeRange? = null
        var openedAnalytics = false
        var clickedRunId: Long? = null
        var searchQuery = ""
        var prFilterToggled = false

        val today = LocalDate.of(2025, 3, 12)
        val ts = today.minusDays(1).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val snapshot = DashboardAnalytics.compute(
            runs = listOf(
                RunSummaryInput(1L, ts, 16_093.44, 4_800_000L, rtss = 95.0),
            ),
            weeklyGoalMeters = 32_186.88, // 20 mi
            todayEpochDay = today.toEpochDay(),
            zoneOffsetSeconds = 0,
            volumeRange = VolumeRange.W4,
        )

        val eightRuns = (1L..8L).map { idx ->
            HistoryRunCardUiModel(
                id = idx,
                title = "Run #$idx",
                notes = "",
                startedAtMs = ts - idx * 86_400_000L,
                runType = if (idx == 1L) RunType.LONG else RunType.EASY,
                distanceMeters = if (idx == 1L) 16_093.44 else 5_000.0,
                movingTimeMs = if (idx == 1L) 4_800_000L else 1_500_000L,
                avgPaceSecPerKm = 298.26,
                elevationGainMeters = 25.0,
                shoeId = 7L,
                shoeName = "Pegasus 41",
                prBadges = if (idx == 1L) listOf(HistoryPrBadgeUiModel("5K", "5K PR", 1_450_000L)) else emptyList(),
                routePoints = listOf(RoutePoint(37.77, -122.42, 0), RoutePoint(37.78, -122.41, 0)),
            )
        }

        val readySettings = UserSettingsLoadState.Ready(
            UserSettings(distanceUnit = DistanceUnit.MILE, weeklyDistanceGoalMeters = 32_186.88),
        )
        val uiState = DashboardUiState(
            settingsState = readySettings,
            selectedRange = VolumeRange.W4,
            snapshot = snapshot,
            hasAnyCompletedRuns = true,
        )
        val historyUiState = HistoryUiState(
            settingsState = readySettings,
            totalCompletedRunsCount = eightRuns.size,
            availableShoes = listOf(ShoeEntity(id = 7L, name = "Pegasus 41", createdAtMs = 100L)),
            runs = eightRuns,
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                DashboardScreen(
                    uiState = uiState,
                    callbacks = DashboardCallbacks(
                        onVolumeRangeSelected = { selectedRange = it },
                        onOpenAnalytics = { openedAnalytics = true },
                        onRunClick = { clickedRunId = it },
                    ),
                    historyUiState = historyUiState,
                    historyCallbacks = HistoryScreenCallbacks(
                        onSearchQueryChanged = { searchQuery = it },
                        onOnlyWithPrsToggled = { prFilterToggled = true },
                    ),
                )
            }
        }

        // Exact vertical order: Recent Runs -> Activity Heatmap -> This Week -> Volume -> PMC
        val recentTop = composeRule.onNodeWithTag("dashboard_recent_runs_section").fetchSemanticsNode().positionInRoot.y
        val heatmapTop = composeRule.onNodeWithTag("dashboard_heatmap_card").fetchSemanticsNode().positionInRoot.y
        val weeklyTop = composeRule.onNodeWithTag("dashboard_weekly_goal_card").fetchSemanticsNode().positionInRoot.y
        val volumeTop = composeRule.onNodeWithTag("dashboard_volume_card").fetchSemanticsNode().positionInRoot.y
        val pmcTop = composeRule.onNodeWithTag("dashboard_pmc_card").fetchSemanticsNode().positionInRoot.y
        assertTrue("Expected Recent Runs above Heatmap ($recentTop < $heatmapTop)", recentTop < heatmapTop)
        assertTrue("Expected Heatmap above This Week ($heatmapTop < $weeklyTop)", heatmapTop < weeklyTop)
        assertTrue("Expected This Week above Volume ($weeklyTop < $volumeTop)", weeklyTop < volumeTop)
        assertTrue("Expected Volume above PMC ($volumeTop < $pmcTop)", volumeTop < pmcTop)

        // Default cap shows 5 runs, hides 6..8 behind Show More (3 more)
        (1L..5L).forEach { id ->
            composeRule.onNodeWithTag("history_run_card_$id").assertExists()
        }
        composeRule.onNodeWithTag("history_run_card_6").assertDoesNotExist()
        composeRule.onNodeWithTag("runs_show_more_btn")
            .performScrollTo()
            .assertTextContains("Show More (3 more)")
            .performClick()

        // Expanded shows all 8 and flips to Show Less
        composeRule.onNodeWithTag("history_run_card_6").assertExists()
        composeRule.onNodeWithTag("history_run_card_8").assertExists()
        composeRule.onNodeWithTag("runs_show_more_btn")
            .performScrollTo()
            .assertTextContains("Show Less")
            .performClick()
        composeRule.onNodeWithTag("history_run_card_6").assertDoesNotExist()

        // Search & Filter panel is collapsed by default and toggles open/closed
        composeRule.onNodeWithTag("history_search_input").assertDoesNotExist()
        composeRule.onNodeWithTag("runs_search_filter_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_search_input").performScrollTo().performTextReplacement("Run #1")
        assertEquals("Run #1", searchQuery)
        composeRule.onNodeWithTag("history_filter_pr").performClick()
        assertTrue(prFilterToggled)
        composeRule.onNodeWithTag("runs_search_filter_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_search_input").assertDoesNotExist()

        // Rich run card details & click navigation
        composeRule.onNodeWithTag("history_pr_badge_1_5K", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("history_run_card_1").performScrollTo().performClick()
        assertEquals(1L, clickedRunId)

        // Dashboard analytics cards below Recent Runs remain interactive
        composeRule.onNodeWithTag("dashboard_heatmap_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_heatmap_canvas").assertIsDisplayed()

        composeRule.onNodeWithTag("dashboard_weekly_goal_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_weekly_distance").assertTextContains("10.00 mi")
        composeRule.onNodeWithTag("dashboard_weekly_goal_pct").assertTextContains("50%")
        composeRule.onNodeWithTag("dashboard_streak_badge").assertTextContains("1d streak", substring = true)

        composeRule.onNodeWithTag("dashboard_volume_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_volume_chart").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_volume_range_W12").performClick()
        assertEquals(VolumeRange.W12, selectedRange)
        composeRule.onNodeWithTag("dashboard_volume_range_Y1").performClick()
        assertEquals(VolumeRange.Y1, selectedRange)

        composeRule.onNodeWithTag("dashboard_pmc_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_pmc_status", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_pmc_card").performClick()
        assertTrue(openedAnalytics)
    }

    @Test
    fun `no matching runs filter state preserves analytics cards below and clears filters`() {
        var cleared = false
        val today = LocalDate.of(2025, 3, 12)
        val ts = today.minusDays(1).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val ready = UserSettingsLoadState.Ready(UserSettings())
        val snapshot = DashboardAnalytics.compute(
            runs = listOf(RunSummaryInput(1L, ts, 5_000.0, 1_500_000L, rtss = 50.0)),
            weeklyGoalMeters = 20_000.0,
            todayEpochDay = today.toEpochDay(),
            zoneOffsetSeconds = 0,
            volumeRange = VolumeRange.W4,
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                DashboardScreen(
                    uiState = DashboardUiState(
                        settingsState = ready,
                        snapshot = snapshot,
                        hasAnyCompletedRuns = true,
                    ),
                    callbacks = DashboardCallbacks(),
                    historyUiState = HistoryUiState(
                        settingsState = ready,
                        filterCriteria = RunFilterCriteria(searchQuery = "marathon"),
                        totalCompletedRunsCount = 1,
                        runs = emptyList(),
                    ),
                    historyCallbacks = HistoryScreenCallbacks(onClearFilters = { cleared = true }),
                )
            }
        }

        composeRule.onNodeWithTag("history_empty_no_matches").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_heatmap_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("history_empty_clear_filters_btn").performScrollTo().performClick()
        assertTrue(cleared)
    }
}
