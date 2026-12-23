package com.robinworld.runtracker.ui.analytics

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.analytics.PmcRange
import com.robinworld.runtracker.domain.analytics.PrWallInput
import com.robinworld.runtracker.domain.analytics.TrainingLoadAnalytics
import com.robinworld.runtracker.domain.analytics.TrainingLoadRunInput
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
class AnalyticsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `loading settings state shows spinner without flashing defaults`() {
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                AnalyticsScreen(
                    uiState = AnalyticsUiState(settingsState = UserSettingsLoadState.Loading),
                    callbacks = AnalyticsCallbacks(),
                )
            }
        }
        composeRule.onNodeWithTag("analytics_loading").assertIsDisplayed()
    }

    @Test
    fun `renders PMC chart range selectors stacked pace zones PR wall and PR history dialog`() {
        var selectedRange: PmcRange? = null
        var openedHistoryDist: PersonalRecordDistance? = null
        var clickedRunId: Long? = null

        val today = LocalDate.of(2025, 4, 9)
        val run1Ms = today.minusDays(10).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val run2Ms = today.minusDays(1).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

        val snap = TrainingLoadAnalytics.compute(
            runs = listOf(
                TrainingLoadRunInput(1L, run1Ms, 5_000.0, 1_500_000L, avgPaceSecPerKm = 300.0, rtss = 60.0),
                TrainingLoadRunInput(2L, run2Ms, 5_000.0, 1_200_000L, avgPaceSecPerKm = 240.0, rtss = 100.0),
            ),
            personalRecords = listOf(
                PrWallInput(101L, "5K", 1L, 1_500_000L, run1Ms, isCurrentBest = false, runTitle = "Base 5K"),
                PrWallInput(102L, "5K", 2L, 1_200_000L, run2Ms, isCurrentBest = true, runTitle = "Fast 5K"),
            ),
            thresholdPaceSecPerKm = 300.0,
            todayEpochDay = today.toEpochDay(),
            pmcRange = PmcRange.D30,
        )

        val fiveKItem = snap.prWall.first { it.distance == PersonalRecordDistance.DIST_5K }

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                AnalyticsScreen(
                    uiState = AnalyticsUiState(
                        settingsState = UserSettingsLoadState.Ready(UserSettings(distanceUnit = DistanceUnit.KM)),
                        selectedPmcRange = PmcRange.D30,
                        snapshot = snap,
                        selectedHistoryItem = fiveKItem,
                    ),
                    callbacks = AnalyticsCallbacks(
                        onPmcRangeSelected = { selectedRange = it },
                        onOpenPrHistory = { openedHistoryDist = it },
                        onRunClick = { clickedRunId = it },
                    ),
                )
            }
        }

        // Verify PR History dialog renders & row click navigates to source run
        composeRule.onNodeWithTag("analytics_pr_history_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("analytics_pr_history_row_102").performClick()
        assertEquals(2L, clickedRunId)
    }

    @Test
    fun `tapping PMC range chips PR history button and PR card dispatches callbacks cleanly`() {
        var selectedRange: PmcRange? = null
        var openedHistoryDist: PersonalRecordDistance? = null
        var clickedRunId: Long? = null

        val today = LocalDate.of(2025, 4, 9)
        val runMs = today.minusDays(1).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val snap = TrainingLoadAnalytics.compute(
            runs = listOf(
                TrainingLoadRunInput(2L, runMs, 5_000.0, 1_200_000L, avgPaceSecPerKm = 240.0, rtss = 100.0),
            ),
            personalRecords = listOf(
                PrWallInput(102L, "5K", 2L, 1_200_000L, runMs, isCurrentBest = true, runTitle = "Fast 5K"),
            ),
            thresholdPaceSecPerKm = 300.0,
            todayEpochDay = today.toEpochDay(),
            pmcRange = PmcRange.D30,
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                AnalyticsScreen(
                    uiState = AnalyticsUiState(
                        settingsState = UserSettingsLoadState.Ready(UserSettings(distanceUnit = DistanceUnit.KM)),
                        selectedPmcRange = PmcRange.D30,
                        snapshot = snap,
                        selectedHistoryItem = null,
                    ),
                    callbacks = AnalyticsCallbacks(
                        onPmcRangeSelected = { selectedRange = it },
                        onOpenPrHistory = { openedHistoryDist = it },
                        onRunClick = { clickedRunId = it },
                    ),
                )
            }
        }

        composeRule.onNodeWithText("Analytics").assertIsDisplayed()
        composeRule.onNodeWithText("Trends").assertDoesNotExist()

        // Verify PR-first vertical section order: Personal Records Wall -> PMC -> Weekly Pace Zones
        val prWallTop = composeRule.onNodeWithTag("analytics_pr_wall_section").fetchSemanticsNode().positionInRoot.y
        val pmcTop = composeRule.onNodeWithTag("analytics_pmc_card").fetchSemanticsNode().positionInRoot.y
        val zonesTop = composeRule.onNodeWithTag("analytics_pace_zones_card").fetchSemanticsNode().positionInRoot.y
        assertTrue("Expected PR Wall above PMC ($prWallTop < $pmcTop)", prWallTop < pmcTop)
        assertTrue("Expected PMC above Weekly Pace Zones ($pmcTop < $zonesTop)", pmcTop < zonesTop)

        composeRule.onNodeWithTag("analytics_pr_card_5K").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("20:00 • 4:00 /km").assertIsDisplayed()
        composeRule.onNodeWithTag("analytics_pr_history_btn_5K").performClick()
        assertEquals(PersonalRecordDistance.DIST_5K, openedHistoryDist)

        composeRule.onNodeWithTag("analytics_pr_card_5K").performClick()
        assertEquals(2L, clickedRunId)

        composeRule.onNodeWithTag("analytics_pr_card_MARATHON").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("analytics_pr_empty_MARATHON").assertTextContains("Not yet achieved")

        composeRule.onNodeWithTag("analytics_pmc_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("analytics_pmc_chart").assertIsDisplayed()
        composeRule.onNodeWithTag("analytics_pmc_range_D90").performClick()
        assertEquals(PmcRange.D90, selectedRange)
        composeRule.onNodeWithTag("analytics_pmc_range_Y1").performClick()
        assertEquals(PmcRange.Y1, selectedRange)

        composeRule.onNodeWithTag("analytics_pace_zones_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("analytics_pace_zones_chart").assertIsDisplayed()
        composeRule.onNodeWithTag("analytics_pace_zones_legend").performScrollTo().assertIsDisplayed()
        listOf("Z1 Recovery", "Z2 Easy", "Z3 Tempo", "Z4 Threshold", "Z5 Interval").forEach { label ->
            composeRule.onNodeWithText(label).assertIsDisplayed()
        }
    }
}
