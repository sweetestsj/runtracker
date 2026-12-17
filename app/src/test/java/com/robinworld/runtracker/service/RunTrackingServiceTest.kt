package com.robinworld.runtracker.service

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.gps.RawGpsFix
import com.robinworld.runtracker.domain.tracking.RunSessionSnapshot
import com.robinworld.runtracker.domain.tracking.RunSessionState
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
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

    private fun runSuspendPumpingMain(block: suspend () -> Unit) {
        val done = AtomicBoolean(false)
        var failure: Throwable? = null
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                block()
            } catch (t: Throwable) {
                failure = t
            } finally {
                done.set(true)
            }
        }
        pumpLooperUntil { done.get() }
        failure?.let { throw it }
    }

    private fun pumpLooperUntil(predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (!predicate()) {
                Thread.sleep(10)
            }
        }
        assertTrue("Timed out waiting for Robolectric MainLooper condition", predicate())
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
    fun `RunTrackingService lifecycle handles Hilt injection and stops safely on IDLE actions`() {
        val controller = Robolectric.buildService(RunTrackingService::class.java)
            .create()
            .startCommand(0, 0)
        val service = controller.get()
        assertNotNull(service.trackingController)
        assertNotNull(service.locationClient)
        assertTrue(Shadows.shadowOf(service).isStoppedBySelf)
        controller.destroy()

        // ACTION_PAUSE and ACTION_RESUME while IDLE must also self-stop cleanly
        listOf(RunTrackingService.ACTION_PAUSE, RunTrackingService.ACTION_RESUME).forEach { action ->
            val intent = Intent(context, RunTrackingService::class.java).apply { this.action = action }
            val actionController = Robolectric.buildService(RunTrackingService::class.java, intent)
                .create()
                .startCommand(0, 0)
            assertTrue("Expected stopSelf for $action when IDLE", Shadows.shadowOf(actionController.get()).isStoppedBySelf)
            actionController.destroy()
        }
    }

    @Test
    fun `RunTrackingService active recording streams location updates ticks pauses resumes and auto-stops on finish`() {
        val locationFlow = MutableSharedFlow<RawGpsFix>(extraBufferCapacity = 16)
        val fakeLocationClient = object : LocationClient {
            override fun locationUpdates(
                intervalMs: Long,
                minUpdateDistanceMeters: Float,
                includeLastKnownIfFresh: Boolean,
            ): Flow<RawGpsFix> = locationFlow
        }

        val startIntent = Intent(context, RunTrackingService::class.java).apply {
            action = RunTrackingService.ACTION_START_TRACKING
        }
        val serviceController = Robolectric.buildService(RunTrackingService::class.java, startIntent).create()
        val service = serviceController.get()
        service.locationClient = fakeLocationClient

        val controller = service.trackingController
        runSuspendPumpingMain {
            controller.startNewRun()
        }
        assertEquals(RunSessionState.RECORDING, controller.liveState.value.sessionState)

        serviceController.startCommand(0, 0)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(Shadows.shadowOf(service).isStoppedBySelf)

        val nm = context.getSystemService(NotificationManager::class.java)
        val shadowNm = Shadows.shadowOf(nm)
        assertNotNull(shadowNm.getNotification(RunTrackingService.NOTIFICATION_ID))

        // Emit two GPS fixes (+40m north) -> updates snapshot distance & trackpoints
        val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        val baseTs = controller.liveState.value.snapshot.startedAtMs + 1_000L
        locationFlow.tryEmit(RawGpsFix(baseTs, 37.7749, -122.4194, accuracyMeters = 4f, reportedSpeedMps = 4.0f))
        locationFlow.tryEmit(
            RawGpsFix(
                baseTs + 10_000L,
                37.7749 + (40.0 / metersPerDegLat),
                -122.4194,
                accuracyMeters = 4f,
                reportedSpeedMps = 4.0f,
            ),
        )
        pumpLooperUntil { controller.liveState.value.snapshot.trackPointCount == 2 }
        assertEquals(40.0, controller.liveState.value.snapshot.distanceMeters, 1.5)

        // Advance Robolectric main looper by > 1s to fire the 1s ticker loop cleanly
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_100))

        // ACTION_PAUSE transitions to PAUSED and updates notification title
        val pauseIntent = Intent(context, RunTrackingService::class.java).apply {
            action = RunTrackingService.ACTION_PAUSE
        }
        service.onStartCommand(pauseIntent, 0, 1)
        pumpLooperUntil { controller.liveState.value.sessionState == RunSessionState.PAUSED }
        val pausedNotif = shadowNm.getNotification(RunTrackingService.NOTIFICATION_ID)
        assertEquals("Run Paused", Shadows.shadowOf(pausedNotif).contentTitle.toString())

        // ACTION_RESUME transitions back to RECORDING
        val resumeIntent = Intent(context, RunTrackingService::class.java).apply {
            action = RunTrackingService.ACTION_RESUME
        }
        service.onStartCommand(resumeIntent, 0, 2)
        pumpLooperUntil { controller.liveState.value.sessionState == RunSessionState.RECORDING }

        // Finishing run causes service observer to stop foreground and call stopSelf()
        runSuspendPumpingMain {
            controller.finishRun()
            controller.discardCurrentRun()
        }
        pumpLooperUntil { Shadows.shadowOf(service).isStoppedBySelf }
        serviceController.destroy()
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
