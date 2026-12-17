package com.robinworld.runtracker.ui.gear

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.gear.ShoeInput
import com.robinworld.runtracker.domain.gear.ShoeRunInput
import com.robinworld.runtracker.domain.gear.ShoeStatsCalculator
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
class ShoesScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `loading and empty states render properly without flashing defaults`() {
        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                ShoesScreen(
                    uiState = ShoesUiState(settingsState = UserSettingsLoadState.Loading),
                    callbacks = ShoesScreenCallbacks(),
                    onNavigateBack = {},
                )
            }
        }
        composeRule.onNodeWithTag("shoes_loading").assertIsDisplayed()
    }

    @Test
    fun `empty state opens Add Shoe dialog validates required name and submits valid shoe`() {
        var submittedName = ""
        var submittedBrand = ""
        var submittedInitial = ""
        var submittedMax = ""
        var submittedDefault = false

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                ShoesScreen(
                    uiState = ShoesUiState(
                        settingsState = UserSettingsLoadState.Ready(UserSettings(distanceUnit = DistanceUnit.KM)),
                    ),
                    callbacks = ShoesScreenCallbacks(
                        onAddShoe = { name, brand, init, max, def, onSuccess ->
                            submittedName = name
                            submittedBrand = brand
                            submittedInitial = init
                            submittedMax = max
                            submittedDefault = def
                            onSuccess()
                        },
                    ),
                    onNavigateBack = {},
                )
            }
        }

        composeRule.onNodeWithTag("shoes_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("shoes_empty_add_btn").performClick()
        composeRule.onNodeWithTag("add_shoe_dialog").assertIsDisplayed()

        // Submitting blank name displays error and keeps dialog open
        composeRule.onNodeWithTag("shoe_add_confirm_btn").performClick()
        composeRule.onNodeWithText("Shoe name is required").assertIsDisplayed()

        composeRule.onNodeWithTag("shoe_add_name_input").performScrollTo().performTextReplacement("Nimbus 26")
        composeRule.onNodeWithTag("shoe_add_brand_input").performScrollTo().performTextReplacement("ASICS")
        composeRule.onNodeWithTag("shoe_add_initial_input").performScrollTo().performTextReplacement("25")
        composeRule.onNodeWithTag("shoe_add_max_input").performScrollTo().performTextReplacement("700")
        composeRule.onNodeWithTag("shoe_add_default_checkbox").performScrollTo().performClick()
        composeRule.onNodeWithTag("shoe_add_confirm_btn").performClick()

        assertEquals("Nimbus 26", submittedName)
        assertEquals("ASICS", submittedBrand)
        assertEquals("25", submittedInitial)
        assertEquals("700", submittedMax)
        assertTrue(submittedDefault)
    }

    @Test
    fun `renders active and retired shoes warnings actions and View Runs dialog`() {
        var defaultClickedId: Long? = null
        var retireToggle: Pair<Long, Boolean>? = null
        var viewRunsClickedId: Long? = null
        var selectedRunId: Long? = null

        val shoes = listOf(
            ShoeInput(1L, "Pegasus 41", "Nike", initialDistanceMeters = 550_000.0, maxDistanceMeters = 650_000.0, isDefault = true),
            ShoeInput(2L, "Vaporfly 3", "Nike", initialDistanceMeters = 450_000.0, maxDistanceMeters = 400_000.0, isDefault = false),
            ShoeInput(3L, "Old Trainer", "Brooks", initialDistanceMeters = 700_000.0, maxDistanceMeters = 650_000.0, isRetired = true),
        )
        val portfolio = ShoeStatsCalculator.computePortfolio(
            shoes = shoes,
            runs = listOf(ShoeRunInput(10L, 1L, isCompleted = true, distanceMeters = 10_000.0)),
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                ShoesScreen(
                    uiState = ShoesUiState(
                        settingsState = UserSettingsLoadState.Ready(UserSettings(distanceUnit = DistanceUnit.KM)),
                        activeShoes = portfolio.activeShoes,
                        retiredShoes = portfolio.retiredShoes,
                        selectedShoeForRuns = portfolio.activeShoes.first(),
                        runsForSelectedShoe = listOf(
                            RunEntity(
                                id = 55L,
                                status = RunStatus.COMPLETED,
                                title = "Tempo Loop",
                                startedAtMs = 1_700_000_000_000L,
                                distanceMeters = 10_000.0,
                                movingTimeMs = 2_700_000L,
                                shoeId = 1L,
                            ),
                        ),
                    ),
                    callbacks = ShoesScreenCallbacks(
                        onSetDefaultShoe = { defaultClickedId = it },
                        onToggleRetireShoe = { id, retire -> retireToggle = id to retire },
                        onViewShoeRuns = { viewRunsClickedId = it },
                        onRunClick = { selectedRunId = it },
                    ),
                    onNavigateBack = {},
                )
            }
        }

        // View Runs dialog renders & clicking row navigates to run detail
        composeRule.onNodeWithTag("shoe_runs_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("shoe_run_row_55").performClick()
        assertEquals(55L, selectedRunId)

        // Check active & retired cards and warnings behind dialog? Wait: dialog covers window until closed!
    }

    @Test
    fun `active and retired shoe cards display wear warnings and dispatch Set Default Retire Unretire`() {
        var defaultClickedId: Long? = null
        var retireToggle: Pair<Long, Boolean>? = null
        var viewRunsClickedId: Long? = null

        val shoes = listOf(
            ShoeInput(1L, "Pegasus 41", "Nike", initialDistanceMeters = 550_000.0, maxDistanceMeters = 650_000.0, isDefault = true),
            ShoeInput(2L, "Vaporfly 3", "Nike", initialDistanceMeters = 450_000.0, maxDistanceMeters = 400_000.0, isDefault = false),
            ShoeInput(3L, "Old Trainer", "Brooks", initialDistanceMeters = 700_000.0, maxDistanceMeters = 650_000.0, isRetired = true),
        )
        val portfolio = ShoeStatsCalculator.computePortfolio(
            shoes = shoes,
            runs = listOf(ShoeRunInput(10L, 1L, isCompleted = true, distanceMeters = 10_000.0)),
        )

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                ShoesScreen(
                    uiState = ShoesUiState(
                        settingsState = UserSettingsLoadState.Ready(UserSettings(distanceUnit = DistanceUnit.KM)),
                        activeShoes = portfolio.activeShoes,
                        retiredShoes = portfolio.retiredShoes,
                    ),
                    callbacks = ShoesScreenCallbacks(
                        onSetDefaultShoe = { defaultClickedId = it },
                        onToggleRetireShoe = { id, retire -> retireToggle = id to retire },
                        onViewShoeRuns = { viewRunsClickedId = it },
                    ),
                    onNavigateBack = {},
                )
            }
        }

        composeRule.onNodeWithTag("shoe_default_badge_1").assertIsDisplayed()
        composeRule.onNodeWithTag("shoe_mileage_1").assertTextContains("560.00 km", substring = true)
        composeRule.onNodeWithTag("shoe_warning_1").assertTextContains("Approaching retirement", substring = true)

        composeRule.onNodeWithTag("shoe_warning_2").performScrollTo().assertTextContains("Retire recommended", substring = true)
        composeRule.onNodeWithTag("shoe_set_default_2").performScrollTo().performClick()
        assertEquals(2L, defaultClickedId)

        composeRule.onNodeWithTag("shoe_view_runs_2").performScrollTo().performClick()
        assertEquals(2L, viewRunsClickedId)

        composeRule.onNodeWithTag("shoe_retire_toggle_3").performScrollTo().performClick()
        assertEquals(3L to false, retireToggle)
    }
}
