package com.robinworld.runtracker.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.robinworld.runtracker.MainActivity
import com.robinworld.runtracker.R
import com.robinworld.runtracker.domain.tracking.RunFormatters
import com.robinworld.runtracker.domain.tracking.RunSessionState
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@AndroidEntryPoint
class RunTrackingService : Service() {

    @Inject
    lateinit var trackingController: RunTrackingController

    @Inject
    lateinit var locationClient: LocationClient

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var locationJob: Job? = null
    private var tickerJob: Job? = null
    private var stateObserverJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                val state = trackingController.liveState.value
                if (state.sessionState == RunSessionState.IDLE ||
                    state.sessionState == RunSessionState.FINISHED
                ) {
                    stopTrackingLoopsAndSelf()
                    return START_NOT_STICKY
                }
                serviceScope.launch {
                    trackingController.pauseRun()
                    updateNotificationIfActive()
                }
            }
            ACTION_RESUME -> {
                val state = trackingController.liveState.value
                if (state.sessionState == RunSessionState.IDLE ||
                    state.sessionState == RunSessionState.FINISHED
                ) {
                    stopTrackingLoopsAndSelf()
                    return START_NOT_STICKY
                }
                serviceScope.launch {
                    trackingController.resumeRun()
                    updateNotificationIfActive()
                }
            }
            ACTION_STOP_SERVICE -> {
                stopTrackingLoopsAndSelf()
                return START_NOT_STICKY
            }
            ACTION_START_TRACKING, null -> {
                val state = trackingController.liveState.value
                if (state.sessionState == RunSessionState.IDLE ||
                    state.sessionState == RunSessionState.FINISHED
                ) {
                    stopTrackingLoopsAndSelf()
                    return START_NOT_STICKY
                }
                startForegroundWithNotification(state)
                startTrackingLoopsIfNeeded()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopTrackingLoops()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundWithNotification(state: LiveRunUiState) {
        val notification = buildTrackingNotification(this, state)
        runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        }.onFailure {
            stopSelf()
        }
    }

    private fun startTrackingLoopsIfNeeded() {
        if (locationJob?.isActive != true) {
            locationJob = serviceScope.launch {
                locationClient.locationUpdates(
                    intervalMs = LocationClient.DEFAULT_INTERVAL_MS,
                    minUpdateDistanceMeters = LocationClient.DEFAULT_MIN_UPDATE_DISTANCE_METERS,
                    includeLastKnownIfFresh = false,
                ).catch {
                    // Fail closed if location provider errors
                }.collect { fix ->
                    try {
                        trackingController.onLocationFix(fix)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Keep location updates alive on transient controller/DB errors
                    }
                }
            }
        }

        if (tickerJob?.isActive != true) {
            tickerJob = serviceScope.launch {
                while (isActive) {
                    delay(TICK_INTERVAL_MS)
                    try {
                        trackingController.onTick()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Keep ticker alive on transient controller/DB errors
                    }
                }
            }
        }

        if (stateObserverJob?.isActive != true) {
            stateObserverJob = serviceScope.launch {
                trackingController.liveState.collect { liveState ->
                    if (liveState.sessionState == RunSessionState.IDLE ||
                        liveState.sessionState == RunSessionState.FINISHED
                    ) {
                        stopTrackingLoopsAndSelf()
                    } else {
                        val manager = getSystemService(NotificationManager::class.java)
                        manager?.notify(
                            NOTIFICATION_ID,
                            buildTrackingNotification(this@RunTrackingService, liveState),
                        )
                    }
                }
            }
        }
    }

    private fun updateNotificationIfActive() {
        val state = trackingController.liveState.value
        if (state.sessionState == RunSessionState.IDLE || state.sessionState == RunSessionState.FINISHED) {
            return
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(
            NOTIFICATION_ID,
            buildTrackingNotification(this, state),
        )
    }

    private fun stopTrackingLoops() {
        locationJob?.cancel()
        locationJob = null
        tickerJob?.cancel()
        tickerJob = null
        stateObserverJob?.cancel()
        stateObserverJob = null
    }

    private fun stopTrackingLoopsAndSelf() {
        stopTrackingLoops()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        const val CHANNEL_ID = "run_tracking_channel"
        const val NOTIFICATION_ID = 1001
        const val TICK_INTERVAL_MS = 1_000L

        const val ACTION_START_TRACKING = "com.robinworld.runtracker.action.START_TRACKING"
        const val ACTION_PAUSE = "com.robinworld.runtracker.action.PAUSE"
        const val ACTION_RESUME = "com.robinworld.runtracker.action.RESUME"
        const val ACTION_STOP_SERVICE = "com.robinworld.runtracker.action.STOP_SERVICE"

        fun ensureNotificationChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Live Run Tracking",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Shows live duration, distance, and pace while recording a run."
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }

        fun formatNotificationText(state: LiveRunUiState): String {
            val unit = state.settings.distanceUnit
            val duration = RunFormatters.formatDurationClock(state.snapshot.movingTimeMs)
            val distance = RunFormatters.formatDistanceWithUnit(state.snapshot.distanceMeters, unit)
            val pace = RunFormatters.formatPaceWithUnit(state.snapshot.avgPaceSecPerKm, unit)
            return "$duration • $distance • $pace"
        }

        fun formatNotificationTitle(state: LiveRunUiState): String = when (state.sessionState) {
            RunSessionState.PAUSED -> "Run Paused"
            RunSessionState.AUTO_PAUSED -> "Auto-Paused"
            RunSessionState.RECORDING -> "Recording Run"
            RunSessionState.IDLE, RunSessionState.FINISHED -> "RunTracker"
        }

        fun buildTrackingNotification(
            context: Context,
            state: LiveRunUiState,
        ): Notification {
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentPendingIntent = PendingIntent.getActivity(
                context,
                0,
                launchIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

            val isPaused = state.sessionState == RunSessionState.PAUSED
            val toggleActionIntent = Intent(context, RunTrackingService::class.java).apply {
                action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
            }
            val togglePendingIntent = PendingIntent.getService(
                context,
                if (isPaused) 2 else 1,
                toggleActionIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val actionLabel = if (isPaused) "Resume" else "Pause"

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_run_notification)
                .setContentTitle(formatNotificationTitle(state))
                .setContentText(formatNotificationText(state))
                .setContentIntent(contentPendingIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_WORKOUT)
                .addAction(0, actionLabel, togglePendingIntent)
                .build()
        }
    }
}
