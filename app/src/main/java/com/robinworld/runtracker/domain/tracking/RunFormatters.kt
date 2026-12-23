package com.robinworld.runtracker.domain.tracking

import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.gps.GeoMath
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToLong

object RunFormatters {
    private const val FEET_PER_METER = 3.280839895013123

    fun formatDurationClock(durationMs: Long): String {
        val totalSeconds = (durationMs.coerceAtLeast(0L) + 500L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatDistanceValue(distanceMeters: Double, unit: DistanceUnit): String {
        val safeMeters = if (distanceMeters.isFinite() && distanceMeters >= 0.0) distanceMeters else 0.0
        val converted = when (unit) {
            DistanceUnit.KM -> safeMeters / GeoMath.METERS_PER_KM
            DistanceUnit.MILE -> safeMeters / GeoMath.METERS_PER_MILE
        }
        return String.format(Locale.ROOT, "%.2f", converted)
    }

    fun formatDistanceWithUnit(distanceMeters: Double, unit: DistanceUnit): String {
        return "${formatDistanceValue(distanceMeters, unit)} ${unitLabel(unit)}"
    }

    fun unitLabel(unit: DistanceUnit): String = when (unit) {
        DistanceUnit.KM -> "km"
        DistanceUnit.MILE -> "mi"
    }

    fun formatPace(paceSecPerKm: Double?, unit: DistanceUnit): String {
        if (paceSecPerKm == null || !paceSecPerKm.isFinite() || paceSecPerKm <= 0.0) {
            return "--:--"
        }
        val paceInUnit = when (unit) {
            DistanceUnit.KM -> paceSecPerKm
            DistanceUnit.MILE -> paceSecPerKm * (GeoMath.METERS_PER_MILE / GeoMath.METERS_PER_KM)
        }
        if (!paceInUnit.isFinite() || paceInUnit <= 0.0) return "--:--"
        val totalSeconds = paceInUnit.roundToLong().coerceAtLeast(1L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }

    fun formatPaceWithUnit(paceSecPerKm: Double?, unit: DistanceUnit): String {
        val base = formatPace(paceSecPerKm, unit)
        return "$base /${unitLabel(unit)}"
    }

    fun formatElevationGain(elevationGainMeters: Double, unit: DistanceUnit): String {
        val safe = if (elevationGainMeters.isFinite() && elevationGainMeters >= 0.0) {
            elevationGainMeters
        } else {
            0.0
        }
        return when (unit) {
            DistanceUnit.KM -> "+${safe.roundToLong()} m"
            DistanceUnit.MILE -> "+${(safe * FEET_PER_METER).roundToLong()} ft"
        }
    }

    fun formatCueSummary(settings: UserSettings): String {
        if (!settings.audioCuesEnabled || settings.cueTriggerMode == CueTriggerMode.OFF) {
            return "Audio: Off"
        }
        return when (settings.cueTriggerMode) {
            CueTriggerMode.DISTANCE -> {
                if (settings.cueWarmupRampEnabled && settings.cueDistanceIntervalMeters > 100) {
                    "0.1–0.5k ramp · every ${settings.cueDistanceIntervalMeters}m"
                } else {
                    "Audio: Every ${settings.cueDistanceIntervalMeters} m"
                }
            }
            CueTriggerMode.TIME -> "Audio: Every ${settings.cueTimeIntervalSeconds} s"
            CueTriggerMode.OFF -> "Audio: Off"
        }
    }

    fun generateDefaultRunTitle(
        startedAtMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val safeMillis = startedAtMs.coerceAtLeast(0L)
        val hour = Instant.ofEpochMilli(safeMillis).atZone(zoneId).hour
        return when (hour) {
            in 5..11 -> "Morning Run"
            in 12..16 -> "Afternoon Run"
            in 17..20 -> "Evening Run"
            else -> "Night Run"
        }
    }
}
