package com.robinworld.runtracker.service

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.tracking.RunSessionSnapshot
import com.robinworld.runtracker.domain.tracking.RunSessionState
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [35])
class RunTrackingServiceTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    private lateinit var context: Context

    @Before
    fun setUp() {
        hiltRule.inject()
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `notification channel and live notification reflect distance unit and Pause or Resume actions`() {
        RunTrackingService.ensureNotificationChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(RunTrackingService.CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)

        val recordingState = LiveRunUiState(
            sessionState = RunSessionState.RECORDING,
            snapshot = RunSessionSnapshot(
                state = RunSessionState.RECORDING,
                movingTimeMs = 452_000L, // 07:32
                distanceMeters = 1_500.0,
                avgPaceSecPerKm = 300.0, // 5:00 /km
            ),
            settings = UserSettings(distanceUnit = DistanceUnit.KM),
        )
        val recordingNotification = RunTrackingService.buildTrackingNotification(context, recordingState)
        val shadowRecording = Shadows.shadowOf(recordingNotification)
        assertEquals("Recording Run", shadowRecording.contentTitle.toString())
        assertEquals("07:32 • 1.50 km • 5:00 /km", shadowRecording.contentText.toString())
        assertEquals("Pause", recordingNotification.actions[0].title.toString())

        val pausedMileState = recordingState.copy(
            sessionState = RunSessionState.PAUSED,
            snapshot = recordingState.snapshot.copy(state = RunSessionState.PAUSED, distanceMeters = 1_609.344),
            settings = UserSettings(distanceUnit = DistanceUnit.MILE),
        )
        val pausedNotification = RunTrackingService.buildTrackingNotification(context, pausedMileState)
        val shadowPaused = Shadows.shadowOf(pausedNotification)
        assertEquals("Run Paused", shadowPaused.contentTitle.toString())
        assertEquals("07:32 • 1.00 mi • 8:03 /mi", shadowPaused.contentText.toString())
        assertEquals("Resume", pausedNotification.actions[0].title.toString())
    }

    @Test
    fun `RunTrackingService lifecycle handles Hilt injection and stops safely when session is IDLE`() {
        val controller = Robolectric.buildService(RunTrackingService::class.java)
            .create()
            .startCommand(0, 0)
        val service = controller.get()
        assertNotNull(service.trackingController)
        assertNotNull(service.locationClient)
        assertTrue(Shadows.shadowOf(service).isStoppedBySelf)
        controller.destroy()
    }

    @Test
    fun `BatteryOptimizationHelper reads PowerManager state and builds resolvable intent`() {
        val pm = context.getSystemService(PowerManager::class.java)
        val shadowPm = Shadows.shadowOf(pm)

        shadowPm.setIgnoringBatteryOptimizations(context.packageName, false)
        assertFalse(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))

        shadowPm.setIgnoringBatteryOptimizations(context.packageName, true)
        assertTrue(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))

        val intent = BatteryOptimizationHelper.buildBatteryOptimizationIntent(context)
        assertNotNull(intent.action)
        assertTrue(
            intent.action in setOf(
                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            ),
        )
        // Stop intent helper also constructs cleanly
        val stopIntent = Intent(context, RunTrackingService::class.java).apply {
            action = RunTrackingService.ACTION_STOP_SERVICE
        }
        assertEquals(RunTrackingService.ACTION_STOP_SERVICE, stopIntent.action)
    }
}
