package com.robinworld.runtracker.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.training.ThresholdPaceEstimate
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
class GeneralSettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `loading settings state renders spinner without flashing defaults`() {
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                GeneralSettingsScreen(
                    uiState = GeneralSettingsUiState(loadState = UserSettingsLoadState.Loading),
                    callbacks = GeneralSettingsCallbacks(),
                )
            }
        }
        composeRule.onNodeWithTag("general_settings_loading").assertIsDisplayed()
    }

    @Test
    fun `renders units threshold PR estimation weekly goal auto-pause keep-screen-on and battery controls`() {
        var unitSelected: DistanceUnit? = null
        var thresholdTyped = ""
        var estimatedClicked = false
        var goalPresetClicked: Double? = null
        var goalTyped = ""
        var autoPauseToggled: Boolean? = null
        var autoPauseSpeedSelected: Float? = null
        var keepScreenOnToggled: Boolean? = null
        var batteryOpened = false

        val uiState = GeneralSettingsUiState(
            loadState = UserSettingsLoadState.Ready(
                UserSettings(
                    distanceUnit = DistanceUnit.KM,
                    autoPauseEnabled = true,
                    autoPauseSpeedThresholdMps = 0.8f,
                    keepScreenOnWhileRecording = false,
                ),
            ),
            thresholdPaceInput = "4:30",
            thresholdEstimate = ThresholdPaceEstimate(252.0, "5K", 1_200_000L),
            weeklyGoalInput = "30",
            isIgnoringBatteryOptimizations = false,
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                GeneralSettingsScreen(
                    uiState = uiState,
                    callbacks = GeneralSettingsCallbacks(
                        onDistanceUnitSelected = { unitSelected = it },
                        onThresholdPaceChanged = { thresholdTyped = it },
                        onEstimateThresholdFromPrs = { estimatedClicked = true },
                        onWeeklyGoalPresetSelected = { goalPresetClicked = it },
                        onWeeklyGoalChanged = { goalTyped = it },
                        onAutoPauseEnabledChanged = { autoPauseToggled = it },
                        onAutoPauseSpeedSelected = { autoPauseSpeedSelected = it },
                        onKeepScreenOnChanged = { keepScreenOnToggled = it },
                        onOpenBatterySettings = { batteryOpened = true },
                    ),
                )
            }
        }

        composeRule.onNodeWithTag("general_unit_mile").performScrollTo().performClick()
        assertEquals(DistanceUnit.MILE, unitSelected)

        composeRule.onNodeWithTag("general_threshold_pace_input").performScrollTo().performTextReplacement("4:45")
        assertEquals("4:45", thresholdTyped)

        composeRule.onNodeWithTag("general_estimate_threshold_btn").performScrollTo().performClick()
        assertTrue(estimatedClicked)
        composeRule.onNodeWithText("5K", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("general_goal_preset_50").performScrollTo().performClick()
        assertEquals(50.0, goalPresetClicked!!, 0.01)

        composeRule.onNodeWithTag("general_weekly_goal_input").performScrollTo().performTextReplacement("42")
        assertEquals("42", goalTyped)

        composeRule.onNodeWithTag("general_auto_pause_switch").performScrollTo().performClick()
        assertEquals(false, autoPauseToggled)

        composeRule.onNodeWithTag("general_auto_pause_speed_1_2").performScrollTo().performClick()
        assertEquals(1.2f, autoPauseSpeedSelected!!, 0.001f)

        composeRule.onNodeWithTag("general_keep_screen_on_switch").performScrollTo().performClick()
        assertEquals(true, keepScreenOnToggled)

        composeRule.onNodeWithTag("general_battery_opt_btn").performScrollTo().performClick()
        assertTrue(batteryOpened)
    }
}
