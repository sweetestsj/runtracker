package com.robinworld.runtracker

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.ui.navigation.TopLevelDestination
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [35])
class MainActivityHiltTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject
    lateinit var runRepository: RunRepository

    @Inject
    lateinit var shoeRepository: ShoeRepository

    @Inject
    lateinit var userSettingsRepository: UserSettingsRepository

    @Inject
    lateinit var runTrackingController: com.robinworld.runtracker.service.RunTrackingController

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun `hilt graph wires repositories and MainActivity renders 5-tab navigation shell and AudioCueSettings`() {
        assertNotNull(runRepository)
        assertNotNull(shoeRepository)
        assertNotNull(userSettingsRepository)
        assertNotNull(runTrackingController)

        composeRule.onNodeWithTag(TopLevelDestination.HOME.screenTestTag).assertIsDisplayed()

        // Track tab renders Hilt-wired RecordScreen
        composeRule.onNodeWithTag(TopLevelDestination.TRACK.tabTestTag).performClick()
        composeRule.onNodeWithTag(TopLevelDestination.TRACK.screenTestTag).assertIsDisplayed()
        composeRule.onNodeWithTag("record_pre_run_view").assertIsDisplayed()

        // More tab -> Audio Cue Settings -> Back
        composeRule.onNodeWithTag(TopLevelDestination.MORE.tabTestTag).performClick()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.screenTestTag).assertIsDisplayed()
        composeRule.onNodeWithTag("more_audio_cues_item").performClick()
        composeRule.onNodeWithTag("screen_audio_cue_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_cue_back_btn").performClick()
        composeRule.onNodeWithTag(TopLevelDestination.MORE.screenTestTag).assertIsDisplayed()
    }
}
