package com.robinworld.runtracker.ui.history

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.domain.metrics.RunFilterCriteria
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
class HistoryScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `loading settings state renders loading spinner without flashing units`() {
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                HistoryScreen(
                    uiState = HistoryUiState(settingsState = UserSettingsLoadState.Loading),
                    callbacks = HistoryScreenCallbacks(),
                    onRunClick = {},
                )
            }
        }
        composeRule.onNodeWithTag("history_loading").assertIsDisplayed()
    }

    @Test
    fun `renders run cards with PR badges thumbnails shoe names and interactive search and filter chips`() {
        var clickedRunId: Long? = null
        var searchQuery = ""
        var toggledType: RunType? = null
        var toggledShoe: Long? = null
        var cleared = false

        val shoe = ShoeEntity(id = 7L, name = "Pegasus 41", createdAtMs = 100L)
        val uiState = HistoryUiState(
            settingsState = UserSettingsLoadState.Ready(UserSettings(distanceUnit = DistanceUnit.MILE)),
            filterCriteria = RunFilterCriteria(runType = RunType.TEMPO),
            totalCompletedRunsCount = 1,
            availableShoes = listOf(shoe),
            runs = listOf(
                HistoryRunCardUiModel(
                    id = 42L,
                    title = "Bridge Tempo",
                    notes = "Strong finish",
                    startedAtMs = 1_700_000_000_000L,
                    runType = RunType.TEMPO,
                    distanceMeters = 8_046.72, // 5.00 mi
                    movingTimeMs = 2_400_000L, // 40:00
                    avgPaceSecPerKm = 298.26, // ~8:00 /mi
                    elevationGainMeters = 50.0, // +164 ft
                    shoeId = 7L,
                    shoeName = "Pegasus 41",
                    prBadges = listOf(HistoryPrBadgeUiModel("5K", "5K PR", 1_450_000L)),
                    routePoints = listOf(RoutePoint(37.77, -122.42, 0), RoutePoint(37.78, -122.41, 0)),
                ),
            ),
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                HistoryScreen(
                    uiState = uiState,
                    callbacks = HistoryScreenCallbacks(
                        onSearchQueryChanged = { searchQuery = it },
                        onRunTypeFilterToggled = { toggledType = it },
                        onShoeFilterToggled = { toggledShoe = it },
                        onClearFilters = { cleared = true },
                    ),
                    onRunClick = { clickedRunId = it },
                )
            }
        }

        composeRule.onNodeWithTag("history_run_card_42").assertIsDisplayed()
        composeRule.onNodeWithTag("route_thumbnail_canvas", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Bridge Tempo").assertIsDisplayed()
        composeRule.onNodeWithText("5.00 mi").assertIsDisplayed()
        composeRule.onNodeWithText("40:00").assertIsDisplayed()
        composeRule.onNodeWithText("Pegasus 41", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("history_pr_badge_42_5K", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("5K PR").assertIsDisplayed()

        composeRule.onNodeWithTag("history_search_input").performTextReplacement("Bridge")
        assertEquals("Bridge", searchQuery)

        composeRule.onNodeWithTag("history_filter_row")
            .performScrollToNode(hasTestTag("history_filter_type_EASY"))
        composeRule.onNodeWithTag("history_filter_type_EASY").performClick()
        assertEquals(RunType.EASY, toggledType)

        composeRule.onNodeWithTag("history_filter_row")
            .performScrollToNode(hasTestTag("history_filter_shoe_7"))
        composeRule.onNodeWithTag("history_filter_shoe_7").performClick()
        assertEquals(7L, toggledShoe)

        composeRule.onNodeWithTag("history_clear_filters_btn").performClick()
        assertTrue(cleared)

        composeRule.onNodeWithTag("history_run_card_42").performClick()
        assertEquals(42L, clickedRunId)
    }

    @Test
    fun `renders distinct empty states for zero runs and no filter matches`() {
        var cleared = false

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                HistoryScreen(
                    uiState = HistoryUiState(
                        settingsState = UserSettingsLoadState.Ready(UserSettings()),
                        filterCriteria = RunFilterCriteria(searchQuery = "marathon"),
                        totalCompletedRunsCount = 3,
                        runs = emptyList(),
                    ),
                    callbacks = HistoryScreenCallbacks(onClearFilters = { cleared = true }),
                    onRunClick = {},
                )
            }
        }

        composeRule.onNodeWithTag("history_empty_no_matches").assertIsDisplayed()
        composeRule.onNodeWithTag("history_empty_clear_filters_btn").performClick()
        assertTrue(cleared)
    }

    @Test
    fun `renders zero runs empty state when totalCompletedRunsCount is zero`() {
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                HistoryScreen(
                    uiState = HistoryUiState(
                        settingsState = UserSettingsLoadState.Ready(UserSettings()),
                        totalCompletedRunsCount = 0,
                        runs = emptyList(),
                    ),
                    callbacks = HistoryScreenCallbacks(),
                    onRunClick = {},
                )
            }
        }

        composeRule.onNodeWithTag("history_empty_no_runs").assertIsDisplayed()
        composeRule.onNodeWithText("No runs recorded yet").assertIsDisplayed()
    }
}
