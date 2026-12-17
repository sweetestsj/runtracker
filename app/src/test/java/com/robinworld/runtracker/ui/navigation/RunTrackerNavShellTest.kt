package com.robinworld.runtracker.ui.navigation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.robinworld.runtracker.ui.theme.RunTrackerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RunTrackerNavShellTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `5-tab navigation shell switches between Home Runs Track Trends and More idempotently`() {
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RunTrackerNavShell()
            }
        }

        // Starts on Home
        composeRule.onNodeWithTag(TopLevelDestination.HOME.screenTestTag).assertIsDisplayed()

        // Navigate across all 5 tabs
        TopLevelDestination.entries.forEach { destination ->
            composeRule.onNodeWithTag(destination.tabTestTag).performClick()
            composeRule.onNodeWithTag(destination.screenTestTag).assertIsDisplayed()

            // Re-clicking active tab remains idempotent
            composeRule.onNodeWithTag(destination.tabTestTag).performClick()
            composeRule.onNodeWithTag(destination.screenTestTag).assertIsDisplayed()
        }
    }
}
