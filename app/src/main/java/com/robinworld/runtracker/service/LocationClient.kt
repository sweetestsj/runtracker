package com.robinworld.runtracker.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.robinworld.runtracker.domain.gps.RawGpsFix
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

interface LocationClient {
    fun locationUpdates(
        intervalMs: Long = DEFAULT_INTERVAL_MS,
        minUpdateDistanceMeters: Float = DEFAULT_MIN_UPDATE_DISTANCE_METERS,
        includeLastKnownIfFresh: Boolean = false,
    ): Flow<RawGpsFix>

    companion object {
        const val DEFAULT_INTERVAL_MS: Long = 1_500L
        const val DEFAULT_MIN_UPDATE_DISTANCE_METERS: Float = 2f
    }
}

@Singleton
class FusedLocationClientImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock,
) : LocationClient {
    private val appContext = context.applicationContext
    private val fusedClient by lazy {
        LocationServices.getFusedLocationProviderClient(appContext)
    }

    @SuppressLint("MissingPermission")
    override fun locationUpdates(
        intervalMs: Long,
        minUpdateDistanceMeters: Float,
        includeLastKnownIfFresh: Boolean,
    ): Flow<RawGpsFix> = callbackFlow {
        if (!hasLocationPermission(appContext)) {
            close()
            return@callbackFlow
        }

        val safeInterval = intervalMs.coerceAtLeast(500L)
        val safeMinDist = minUpdateDistanceMeters.coerceAtLeast(0f)
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, safeInterval)
            .setMinUpdateIntervalMillis((safeInterval / 2L).coerceAtLeast(500L))
            .setMinUpdateDistanceMeters(safeMinDist)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                for (location in result.locations) {
                    trySend(location.toRawGpsFix(clock.nowMs()))
                }
            }
        }

        val requested = runCatching {
            if (includeLastKnownIfFresh) {
                fusedClient.lastLocation.addOnSuccessListener { last ->
                    val now = clock.nowMs()
                    if (last != null && last.time > 0L && (now - last.time) in 0L..MAX_LAST_KNOWN_AGE_MS) {
                        trySend(last.toRawGpsFix(now))
                    }
                }
            }
            fusedClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
            true
        }.getOrElse {
            false
        }

        if (!requested) {
            close()
            return@callbackFlow
        }

        awaitClose {
            runCatching {
                fusedClient.removeLocationUpdates(callback)
            }
        }
    }

    private fun Location.toRawGpsFix(fallbackNowMs: Long): RawGpsFix {
        val ts = if (time > 0L) time else fallbackNowMs
        return RawGpsFix(
            timestampMs = ts,
            latitude = latitude,
            longitude = longitude,
            altitudeMeters = if (hasAltitude()) altitude else null,
            accuracyMeters = if (hasAccuracy()) accuracy else null,
            reportedSpeedMps = if (hasSpeed()) speed else null,
        )
    }

    companion object {
        private const val MAX_LAST_KNOWN_AGE_MS: Long = 30_000L

        fun hasLocationPermission(context: Context): Boolean {
            val fineGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
            val coarseGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
            return fineGranted || coarseGranted
        }
    }
}
