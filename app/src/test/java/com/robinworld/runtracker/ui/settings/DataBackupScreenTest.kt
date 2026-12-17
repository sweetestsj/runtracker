package com.robinworld.runtracker.ui.settings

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
import com.robinworld.runtracker.data.export.BackupLibrarySummary
import com.robinworld.runtracker.ui.theme.RunTrackerTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DataBackupScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `renders summary counts dispatches export and shows explicit restore confirmation dialog`() {
        var exportClicked = false
        var restorePickerClicked = false
        var restoreConfirmed = false
        var showConfirm by mutableStateOf(false)

        composeRule.setContent {
            RunTrackerTheme(dynamicColor = false) {
                DataBackupScreen(
                    uiState = DataBackupUiState(
                        summary = BackupLibrarySummary(
                            runCount = 12,
                            trackPointCount = 4500,
                            shoeCount = 3,
                            personalRecordCount = 7,
                        ),
                    ),
                    showRestoreConfirmDialog = showConfirm,
                    callbacks = DataBackupCallbacks(
                        onExportBackupClick = { exportClicked = true },
                        onRestoreBackupClick = {
                            restorePickerClicked = true
                            showConfirm = true
                        },
                        onConfirmRestore = {
                            restoreConfirmed = true
                            showConfirm = false
                        },
                        onDismissRestoreConfirm = { showConfirm = false },
                    ),
                    onNavigateBack = {},
                )
            }
        }

        composeRule.onNodeWithTag("data_backup_summary_card").assertIsDisplayed()
        composeRule.onNodeWithTag("data_backup_runs_count").assertTextContains("12")
        composeRule.onNodeWithTag("data_backup_points_count").assertTextContains("4500")
        composeRule.onNodeWithTag("data_backup_shoes_count").assertTextContains("3")
        composeRule.onNodeWithTag("data_backup_prs_count").assertTextContains("7")

        composeRule.onNodeWithTag("data_backup_export_btn").performScrollTo().performClick()
        assertTrue(exportClicked)

        composeRule.onNodeWithTag("data_backup_restore_btn").performScrollTo().performClick()
        assertTrue(restorePickerClicked)

        // Explicit confirmation dialog appears before restore executes
        composeRule.onNodeWithTag("data_backup_restore_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("This will replace all current local runs, shoes, PRs, and settings", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("data_backup_restore_confirm_btn").performClick()
        assertTrue(restoreConfirmed)
    }
}
