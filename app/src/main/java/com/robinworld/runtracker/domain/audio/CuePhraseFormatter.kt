package com.robinworld.runtracker.domain.audio

import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.gps.GeoMath
import java.util.Locale
import kotlin.math.roundToLong

object CuePhraseFormatter {
    private const val FEET_PER_METER = 3.280839895013123

    fun format(
        announcement: CueAnnouncement,
        settings: UserSettings,
    ): String {
        val parts = ArrayList<String>(6)

        if (settings.cueSpeakDistance) {
            formatDistance(announcement.distanceMeters, settings.distanceUnit)?.let {
                parts.add("Distance $it.")
            }
        }

        if (settings.cueSpeakDuration && announcement.durationMs >= 0L) {
            parts.add("Time ${formatDuration(announcement.durationMs)}.")
        }

        var unitSpokenInPace = false

        if (settings.cueSpeakIntervalPace) {
            formatPace(
                paceSecPerKm = announcement.intervalPaceSecPerKm,
                unit = settings.distanceUnit,
                includeUnit = true,
            )?.let {
                parts.add("Split pace $it.")
                unitSpokenInPace = true
            }
        }

        if (settings.cueSpeakAvgPace) {
            formatPace(
                paceSecPerKm = announcement.avgPaceSecPerKm,
                unit = settings.distanceUnit,
                includeUnit = !unitSpokenInPace,
            )?.let {
                parts.add("Average pace $it.")
                unitSpokenInPace = true
            }
        }

        if (settings.cueSpeakCurrentPace) {
            formatPace(
                paceSecPerKm = announcement.currentPaceSecPerKm,
                unit = settings.distanceUnit,
                includeUnit = !unitSpokenInPace,
            )?.let {
                parts.add("Current pace $it.")
            }
        }

        if (settings.cueSpeakElevationGain) {
            formatElevationGain(announcement.elevationGainMeters, settings.distanceUnit)?.let {
                parts.add("Elevation gain $it.")
            }
        }

        return parts.joinToString(" ")
    }

    fun formatRunEvent(
        event: RunEventType,
        settings: UserSettings,
    ): String {
        if (!settings.audioCuesEnabled || !settings.cueSpeakRunEvents) return ""
        return when (event) {
            RunEventType.START -> "Run started."
            RunEventType.PAUSE -> "Run paused."
            RunEventType.RESUME -> "Run resumed."
            RunEventType.AUTO_PAUSE -> "Auto paused."
            RunEventType.AUTO_RESUME -> "Resumed."
            RunEventType.FINISH -> "Run completed."
        }
    }

    internal fun formatDistance(distanceMeters: Double, unit: DistanceUnit): String? {
        if (!distanceMeters.isFinite() || distanceMeters < 0.0) return null
        return when (unit) {
            DistanceUnit.KM -> {
                if (distanceMeters < GeoMath.METERS_PER_KM) {
                    val meters = distanceMeters.roundToLong()
                    if (meters >= 1000L) {
                        "1 kilometer"
                    } else {
                        "$meters ${plural(meters, "meter", "meters")}"
                    }
                } else {
                    val tenths = ((distanceMeters / GeoMath.METERS_PER_KM) * 10.0).roundToLong()
                    formatTenthsValue(tenths, "kilometer", "kilometers")
                }
            }
            DistanceUnit.MILE -> {
                val miles = distanceMeters / GeoMath.METERS_PER_MILE
                val tenths = (miles * 10.0).roundToLong()
                if (tenths == 0L && distanceMeters > 0.0) {
                    val meters = distanceMeters.roundToLong()
                    "$meters ${plural(meters, "meter", "meters")}"
                } else {
                    formatTenthsValue(tenths, "mile", "miles")
                }
            }
        }
    }

    internal fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs.coerceAtLeast(0L) + 500L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L

        val segments = ArrayList<String>(3)
        if (hours > 0L) {
            segments.add("$hours ${plural(hours, "hour", "hours")}")
        }
        if (minutes > 0L) {
            segments.add("$minutes ${plural(minutes, "minute", "minutes")}")
        }
        if (seconds > 0L || segments.isEmpty()) {
            segments.add("$seconds ${plural(seconds, "second", "seconds")}")
        }
        return segments.joinToString(" ")
    }

    internal fun formatPace(
        paceSecPerKm: Double?,
        unit: DistanceUnit,
        includeUnit: Boolean,
    ): String? {
        if (paceSecPerKm == null || !paceSecPerKm.isFinite() || paceSecPerKm <= 0.0) return null
        val paceInUnitSec = when (unit) {
            DistanceUnit.KM -> paceSecPerKm
            DistanceUnit.MILE -> paceSecPerKm * (GeoMath.METERS_PER_MILE / GeoMath.METERS_PER_KM)
        }
        if (!paceInUnitSec.isFinite() || paceInUnitSec <= 0.0) return null

        val roundedSec = paceInUnitSec.roundToLong().coerceAtLeast(1L)
        val minutes = roundedSec / 60L
        val seconds = roundedSec % 60L

        val base = when {
            minutes > 0L && seconds > 0L -> "$minutes ${plural(minutes, "minute", "minutes")} $seconds"
            minutes > 0L -> "$minutes ${plural(minutes, "minute", "minutes")}"
            else -> "$seconds ${plural(seconds, "second", "seconds")}"
        }
        if (!includeUnit) return base
        val unitLabel = when (unit) {
            DistanceUnit.KM -> "per kilometer"
            DistanceUnit.MILE -> "per mile"
        }
        return "$base $unitLabel"
    }

    private fun formatElevationGain(elevationGainMeters: Double, unit: DistanceUnit): String? {
        if (!elevationGainMeters.isFinite() || elevationGainMeters < 0.0) return null
        return when (unit) {
            DistanceUnit.KM -> {
                val meters = elevationGainMeters.roundToLong()
                "$meters ${plural(meters, "meter", "meters")}"
            }
            DistanceUnit.MILE -> {
                val feet = (elevationGainMeters * FEET_PER_METER).roundToLong()
                "$feet ${plural(feet, "foot", "feet")}"
            }
        }
    }

    private fun formatTenthsValue(tenths: Long, singular: String, plural: String): String {
        val whole = tenths / 10L
        val frac = tenths % 10L
        return if (frac == 0L) {
            "$whole ${if (whole == 1L) singular else plural}"
        } else {
            String.format(Locale.ROOT, "%d.%d %s", whole, frac, plural)
        }
    }

    private fun plural(count: Long, singular: String, plural: String): String {
        return if (count == 1L) singular else plural
    }
}
