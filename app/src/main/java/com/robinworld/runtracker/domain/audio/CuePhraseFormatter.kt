package com.robinworld.runtracker.domain.audio

import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.gps.GeoMath
import java.util.Locale
import kotlin.math.roundToLong

data class CueSpeechSegment(
    val text: String,
    val pauseAfterMs: Long = 0L,
)

object CuePhraseFormatter {
    const val SHORT_PAUSE_MS: Long = 350L
    private const val FEET_PER_METER = 3.280839895013123

    fun format(
        announcement: CueAnnouncement,
        settings: UserSettings,
    ): String {
        return formatSegments(announcement, settings).joinToString(" ") { it.text }
    }

    fun formatSegments(
        announcement: CueAnnouncement,
        settings: UserSettings,
    ): List<CueSpeechSegment> {
        val distanceClause = if (settings.cueSpeakDistance) {
            formatDistance(announcement.distanceMeters, settings.distanceUnit)?.let {
                "$it in."
            }
        } else {
            null
        }

        val followUpClauses = ArrayList<String>(5)

        if (settings.cueSpeakIntervalPace) {
            formatPace(
                paceSecPerKm = announcement.intervalPaceSecPerKm,
                unit = settings.distanceUnit,
                includeUnit = true,
            )?.let {
                followUpClauses.add("Split pace: $it.")
            }
        }

        if (settings.cueSpeakAvgPace) {
            formatPace(
                paceSecPerKm = announcement.avgPaceSecPerKm,
                unit = settings.distanceUnit,
                includeUnit = true,
            )?.let {
                followUpClauses.add("Average pace: $it.")
            }
        }

        if (settings.cueSpeakDuration && announcement.durationMs >= 0L) {
            followUpClauses.add("Time ${formatDuration(announcement.durationMs)}.")
        }

        if (settings.cueSpeakCurrentPace) {
            formatPace(
                paceSecPerKm = announcement.currentPaceSecPerKm,
                unit = settings.distanceUnit,
                includeUnit = true,
            )?.let {
                followUpClauses.add("Current pace: $it.")
            }
        }

        if (settings.cueSpeakElevationGain) {
            formatElevationGain(announcement.elevationGainMeters, settings.distanceUnit)?.let {
                followUpClauses.add("Elevation gain $it.")
            }
        }

        val segments = ArrayList<CueSpeechSegment>(followUpClauses.size + 1)
        if (distanceClause != null) {
            segments.add(
                CueSpeechSegment(
                    text = distanceClause,
                    pauseAfterMs = if (followUpClauses.isNotEmpty()) SHORT_PAUSE_MS else 0L,
                ),
            )
        }
        for (clause in followUpClauses) {
            segments.add(CueSpeechSegment(text = clause, pauseAfterMs = 0L))
        }
        return segments
    }

    fun formatPreview(segments: List<CueSpeechSegment>): String {
        val valid = segments.filter { it.text.isNotBlank() }
        if (valid.isEmpty()) return ""
        val sb = StringBuilder()
        valid.forEachIndexed { index, segment ->
            if (index > 0) sb.append(' ')
            sb.append(segment.text)
            if (index < valid.lastIndex && segment.pauseAfterMs > 0L) {
                sb.append(" (pause)")
            }
        }
        return sb.toString()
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
        val (scaled, singular, plural) = when (unit) {
            // Divide by 10.0 directly to avoid IEEE-754 drift on values like 1005.0 / 1000.0 * 100.0 = 100.49999999999999
            DistanceUnit.KM -> Triple(distanceMeters / 10.0, "kilometer", "kilometers")
            DistanceUnit.MILE -> Triple((distanceMeters / GeoMath.METERS_PER_MILE) * 100.0, "mile", "miles")
        }
        if (!scaled.isFinite() || scaled < 0.0 || scaled >= Long.MAX_VALUE.toDouble()) return null
        val hundredths = scaled.roundToLong()
        return formatHundredthsSpoken(hundredths, singular, plural)
    }

    internal fun formatDuration(durationMs: Long): String {
        val safeMs = durationMs.coerceAtLeast(0L)
        val totalSeconds = if (safeMs > Long.MAX_VALUE - 500L) {
            safeMs / 1000L
        } else {
            (safeMs + 500L) / 1000L
        }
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
        if (!paceInUnitSec.isFinite() || paceInUnitSec <= 0.0 || paceInUnitSec >= Long.MAX_VALUE.toDouble()) {
            return null
        }

        val roundedSec = paceInUnitSec.roundToLong().coerceAtLeast(1L)
        val minutes = roundedSec / 60L
        val seconds = roundedSec % 60L

        val base = when {
            minutes > 0L && seconds > 0L ->
                "$minutes ${plural(minutes, "minute", "minutes")} $seconds ${plural(seconds, "second", "seconds")}"
            minutes > 0L ->
                "$minutes ${plural(minutes, "minute", "minutes")}"
            else ->
                "$seconds ${plural(seconds, "second", "seconds")}"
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
                if (elevationGainMeters >= Long.MAX_VALUE.toDouble()) return null
                val meters = elevationGainMeters.roundToLong()
                "$meters ${plural(meters, "meter", "meters")}"
            }
            DistanceUnit.MILE -> {
                val feetVal = elevationGainMeters * FEET_PER_METER
                if (!feetVal.isFinite() || feetVal >= Long.MAX_VALUE.toDouble()) return null
                val feet = feetVal.roundToLong()
                "$feet ${plural(feet, "foot", "feet")}"
            }
        }
    }

    private fun formatHundredthsSpoken(
        hundredths: Long,
        singular: String,
        plural: String,
    ): String {
        val whole = hundredths / 100L
        val frac = hundredths % 100L
        if (frac == 0L) {
            return "$whole ${if (whole == 1L) singular else plural}"
        }
        val fracStr = if (frac % 10L == 0L) {
            (frac / 10L).toString()
        } else {
            String.format(Locale.ROOT, "%02d", frac)
        }
        return if (whole == 0L) {
            "Point $fracStr $plural"
        } else {
            "$whole point $fracStr $plural"
        }
    }

    private fun plural(count: Long, singular: String, plural: String): String {
        return if (count == 1L) singular else plural
    }
}
