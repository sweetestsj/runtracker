package com.robinworld.runtracker.ui.navigation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.rememberNavController
import com.robinworld.runtracker.BuildConfig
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
class RunTrackerNavShellTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `4-tab navigation shell lands on Track and switches cleanly in order Track Runs Analytics More`() {
        assertEquals(
            listOf("Track", "Runs", "Analytics", "More"),
            TopLevelDestination.entries.map { it.label },
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RunTrackerNavShell()
            }
        }

        // Starts on Track tab
        composeRule.onNodeWithTag(TopLevelDestination.TRACK.screenTestTag).assertIsDisplayed()

        // Verify left-to-right tab ordering in bottom bar
        val tabX = TopLevelDestination.entries.map { dest ->
            composeRule.onNodeWithTag(dest.tabTestTag).fetchSemanticsNode().positionInRoot.x
        }
        assertTrue("Expected tab X coordinates strictly ascending, got $tabX", tabX.zipWithNext().all { (a, b) -> a < b })

        // Navigate across all 4 tabs
        TopLevelDestination.entries.forEach { destination ->
            composeRule.onNodeWithTag(destination.tabTestTag).performClick()
            composeRule.onNodeWithTag(destination.screenTestTag).assertIsDisplayed()

            // Re-clicking active tab remains idempotent
            composeRule.onNodeWithTag(destination.tabTestTag).performClick()
            composeRule.onNodeWithTag(destination.screenTestTag).assertIsDisplayed()
        }
    }

    @Test
    fun `More tab navigates to General Settings and Shoes and Runs empty CTA navigates to Track`() {
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                RunTrackerNavShell()
            }
        }

        // Switch to Runs empty state -> Start a Run CTA opens Track tab
        composeRule.onNodeWithTag(TopLevelDestination.RUNS.tabTestTag).performClick()
        composeRule.onNodeWithTag(TopLevelDestination.RUNS.screenTestTag).assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_start_run_btn").performClick()
        composeRule.onNodeWithTag(TopLevelDestination.TRACK.screenTestTag).assertIsDisplayed()

        // More -> General Settings -> Back
        composeRule.onNodeWithTag(TopLevelDestination.MORE.tabTestTag).performClick()
        composeRule.onNodeWithTag("more_general_settings_item").performClick()
        composeRule.onNodeWithTag("screen_general_settings").assertIsDisplayed()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.tabTestTag).assertDoesNotExist()
        composeRule.onNodeWithTag("general_settings_back_btn").performClick()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.screenTestTag).assertIsDisplayed()

        // More -> Shoes -> Back
        composeRule.onNodeWithTag("more_shoes_item").performScrollTo().performClick()
        composeRule.onNodeWithTag("screen_shoes").assertIsDisplayed()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.tabTestTag).assertDoesNotExist()
        composeRule.onNodeWithTag("shoes_back_btn").performClick()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.screenTestTag).assertIsDisplayed()

        // More -> Data & Backup -> Back
        composeRule.onNodeWithTag("more_data_backup_item").performScrollTo().performClick()
        composeRule.onNodeWithTag("screen_data_backup").assertIsDisplayed()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.tabTestTag).assertDoesNotExist()
        composeRule.onNodeWithTag("data_backup_back_btn").performClick()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.screenTestTag).assertIsDisplayed()

        // More screen footer exposes app version and BuildConfig.BUILD_SHA
        assertTrue(
            "Expected monotonic BuildConfig.VERSION_CODE >= 2, got ${BuildConfig.VERSION_CODE}",
            BuildConfig.VERSION_CODE >= 2,
        )
        composeRule.onNodeWithTag("more_build_version_footer")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("RunTracker v${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_SHA})")
    }

    @Test
    fun `navigating to invalid run_detail route hides bottom bar shows NotFound and pops back cleanly`() {
        lateinit var navController: androidx.navigation.NavHostController
        composeRule.setContent {
            navController = rememberNavController()
            RunTrackerTheme(dynamicColor = false) {
                RunTrackerNavShell(navController = navController)
            }
        }

        composeRule.onNodeWithTag(TopLevelDestination.RUNS.tabTestTag).performClick()
        composeRule.onNodeWithTag(TopLevelDestination.RUNS.screenTestTag).assertIsDisplayed()

        composeRule.runOnUiThread {
            navController.navigate("$RUN_DETAIL_ROUTE_BASE/invalid_id")
        }
        composeRule.onNodeWithTag("screen_run_detail").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_not_found").assertIsDisplayed()
        composeRule.onNodeWithTag(TopLevelDestination.RUNS.tabTestTag).assertDoesNotExist()

        composeRule.onNodeWithTag("detail_not_found_back_btn").performClick()
        composeRule.onNodeWithTag(TopLevelDestination.RUNS.screenTestTag).assertIsDisplayed()
        composeRule.onNodeWithTag(TopLevelDestination.RUNS.tabTestTag).assertIsDisplayed()
    }
}
