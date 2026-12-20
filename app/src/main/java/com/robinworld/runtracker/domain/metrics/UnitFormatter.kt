package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.tracking.RunFormatters
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

object UnitFormatter {
    private const val FEET_PER_METER = 3.280839895013123
    private const val MAX_FORMATTABLE_EPOCH_MS = 4_102_444_800_000L // 2100-01-01T00:00:00Z

    private val dateTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy • h:mm a", Locale.ROOT)
    private val dateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ROOT)
    private val timeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("h:mm a", Locale.ROOT)

    fun unitLabel(unit: DistanceUnit): String = RunFormatters.unitLabel(unit)

    fun elevationUnitLabel(unit: DistanceUnit): String = when (unit) {
        DistanceUnit.KM -> "m"
        DistanceUnit.MILE -> "ft"
    }

    fun formatDistanceValue(distanceMeters: Double, unit: DistanceUnit): String =
        RunFormatters.formatDistanceValue(distanceMeters, unit)

    fun formatDistanceWithUnit(distanceMeters: Double, unit: DistanceUnit): String =
        RunFormatters.formatDistanceWithUnit(distanceMeters, unit)

    fun formatDurationClock(durationMs: Long): String =
        RunFormatters.formatDurationClock(durationMs)

    fun formatPace(paceSecPerKm: Double?, unit: DistanceUnit): String =
        RunFormatters.formatPace(paceSecPerKm, unit)

    fun formatPaceWithUnit(paceSecPerKm: Double?, unit: DistanceUnit): String =
        RunFormatters.formatPaceWithUnit(paceSecPerKm, unit)

    fun formatElevationGain(elevationGainMeters: Double, unit: DistanceUnit): String =
        RunFormatters.formatElevationGain(elevationGainMeters, unit)

    fun formatElevationLoss(elevationLossMeters: Double, unit: DistanceUnit): String {
        val safe = if (elevationLossMeters.isFinite() && elevationLossMeters > 0.0) {
            elevationLossMeters
        } else {
            0.0
        }
        val rounded = when (unit) {
            DistanceUnit.KM -> safe.roundToLong()
            DistanceUnit.MILE -> (safe * FEET_PER_METER).roundToLong()
        }
        val suffix = elevationUnitLabel(unit)
        return if (rounded > 0L) "-$rounded $suffix" else "0 $suffix"
    }

    fun formatElevationGainLoss(
        gainMeters: Double,
        lossMeters: Double,
        unit: DistanceUnit,
    ): String {
        return "${formatElevationGain(gainMeters, unit)} / ${formatElevationLoss(lossMeters, unit)}"
    }

    fun formatAltitude(altitudeMeters: Double?, unit: DistanceUnit): String {
        if (altitudeMeters == null || !altitudeMeters.isFinite()) return "--"
        val converted = when (unit) {
            DistanceUnit.KM -> altitudeMeters.roundToLong()
            DistanceUnit.MILE -> (altitudeMeters * FEET_PER_METER).roundToLong()
        }
        return "$converted ${elevationUnitLabel(unit)}"
    }

    fun formatRtss(rtss: Double?): String {
        if (rtss == null || !rtss.isFinite() || rtss < 0.0) return "--"
        return String.format(Locale.ROOT, "%.0f", rtss)
    }

    fun formatRunTypeLabel(runType: RunType): String = when (runType) {
        RunType.EASY -> "Easy"
        RunType.LONG -> "Long"
        RunType.TEMPO -> "Tempo"
        RunType.INTERVALS -> "Intervals"
        RunType.RACE -> "Race"
        RunType.TRAIL -> "Trail"
        RunType.RECOVERY -> "Recovery"
    }

    fun formatPrDistanceLabel(distanceKey: String): String {
        val parsed = PersonalRecordDistance.fromKey(distanceKey)
        return when (parsed) {
            PersonalRecordDistance.DIST_400M -> "400m"
            PersonalRecordDistance.DIST_1K -> "1K"
            PersonalRecordDistance.DIST_1MI -> "1 mi"
            PersonalRecordDistance.DIST_5K -> "5K"
            PersonalRecordDistance.DIST_10K -> "10K"
            PersonalRecordDistance.HALF_MARATHON -> "Half"
            PersonalRecordDistance.MARATHON -> "Marathon"
            null -> distanceKey.trim().ifBlank { "PR" }
        }
    }

    fun formatRunDateTime(
        timestampMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val safeMillis = timestampMs.coerceIn(0L, MAX_FORMATTABLE_EPOCH_MS)
        return Instant.ofEpochMilli(safeMillis)
            .atZone(zoneId)
            .format(dateTimeFormatter)
    }

    fun formatRunDate(
        timestampMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val safeMillis = timestampMs.coerceIn(0L, MAX_FORMATTABLE_EPOCH_MS)
        return Instant.ofEpochMilli(safeMillis)
            .atZone(zoneId)
            .format(dateFormatter)
    }

    fun formatRunTime(
        timestampMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val safeMillis = timestampMs.coerceIn(0L, MAX_FORMATTABLE_EPOCH_MS)
        return Instant.ofEpochMilli(safeMillis)
            .atZone(zoneId)
            .format(timeFormatter)
    }

    fun computeSplitPaceSecPerKm(distanceMeters: Double, durationMs: Long): Double? {
        if (!distanceMeters.isFinite() || distanceMeters <= 0.5 || durationMs <= 0L) {
            return null
        }
        val speedMps = distanceMeters / (durationMs / 1000.0)
        if (!speedMps.isFinite() || speedMps <= 0.0) return null
        val paceSecPerKm = GeoMath.METERS_PER_KM / speedMps
        return if (paceSecPerKm.isFinite() && paceSecPerKm > 0.0) paceSecPerKm else null
    }

    fun formatSplitDistance(distanceMeters: Double, unit: DistanceUnit): String {
        val safeMeters = if (distanceMeters.isFinite() && distanceMeters >= 0.0) distanceMeters else 0.0
        val unitMeters = SplitCalculator.unitDistanceMeters(unit)
        val normalized = if (kotlin.math.abs(safeMeters - unitMeters) <= 1.0) {
            unitMeters
        } else {
            safeMeters
        }
        return formatDistanceWithUnit(normalized, unit)
    }

    fun formatIntervalDistance(endDistanceMeters: Double): String {
        val safe = if (endDistanceMeters.isFinite() && endDistanceMeters >= 0.0) endDistanceMeters else 0.0
        return if (safe < 100.0) {
            String.format(Locale.ROOT, "%.0fm", safe)
        } else {
            String.format(Locale.ROOT, "%.1fk", safe / GeoMath.METERS_PER_KM)
        }
    }

    fun roundedPaceDeltaSeconds(deltaSecPerKm: Double?, unit: DistanceUnit): Long? {
        if (deltaSecPerKm == null || !deltaSecPerKm.isFinite()) return null
        val unitDelta = when (unit) {
            DistanceUnit.KM -> deltaSecPerKm
            DistanceUnit.MILE -> deltaSecPerKm * (GeoMath.METERS_PER_MILE / GeoMath.METERS_PER_KM)
        }
        if (!unitDelta.isFinite()) return null
        return unitDelta.roundToLong()
    }

    fun formatPaceDelta(deltaSecPerKm: Double?, unit: DistanceUnit): String {
        val roundedSec = roundedPaceDeltaSeconds(deltaSecPerKm, unit) ?: return "--"
        if (roundedSec == 0L) return "0:00"
        val sign = if (roundedSec < 0L) "-" else "+"
        val absSec = kotlin.math.abs(roundedSec)
        val minutes = absSec / 60L
        val seconds = absSec % 60L
        return String.format(Locale.ROOT, "%s%d:%02d", sign, minutes, seconds)
    }

    fun formatCompactElevationDelta(
        gainMeters: Double,
        lossMeters: Double,
        unit: DistanceUnit,
    ): String {
        val safeGain = if (gainMeters.isFinite() && gainMeters > 0.0) gainMeters else 0.0
        val safeLoss = if (lossMeters.isFinite() && lossMeters > 0.0) lossMeters else 0.0
        val gainRounded = when (unit) {
            DistanceUnit.KM -> safeGain.roundToLong()
            DistanceUnit.MILE -> (safeGain * FEET_PER_METER).roundToLong()
        }
        val lossRounded = when (unit) {
            DistanceUnit.KM -> safeLoss.roundToLong()
            DistanceUnit.MILE -> (safeLoss * FEET_PER_METER).roundToLong()
        }
        val suffix = elevationUnitLabel(unit)
        return when {
            gainRounded == 0L && lossRounded == 0L -> "0$suffix"
            gainRounded > 0L && lossRounded == 0L -> "+$gainRounded$suffix"
            gainRounded == 0L && lossRounded > 0L -> "-$lossRounded$suffix"
            else -> "+$gainRounded/-$lossRounded"
        }
    }
}
