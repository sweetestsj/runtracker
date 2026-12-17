package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import com.robinworld.runtracker.domain.gps.GeoMath

enum class PaceZone(
    val zoneNumber: Int,
    val label: String,
) {
    Z1_RECOVERY(1, "Recovery"),
    Z2_EASY(2, "Easy"),
    Z3_TEMPO(3, "Tempo"),
    Z4_THRESHOLD(4, "Threshold"),
    Z5_INTERVAL(5, "Interval"),
}

object PaceZoneCalculator {
    const val Z1_UPPER_RATIO = 0.76
    const val Z2_UPPER_RATIO = 0.87
    const val Z3_UPPER_RATIO = 0.95
    const val Z4_UPPER_RATIO = 1.03

    fun thresholdSpeedMps(thresholdPaceSecPerKm: Double): Double {
        val safePace = if (thresholdPaceSecPerKm.isFinite() && thresholdPaceSecPerKm > 0.0) {
            thresholdPaceSecPerKm
        } else {
            UserSettings.DEFAULT_THRESHOLD_PACE_SEC_PER_KM
        }
        return GeoMath.METERS_PER_KM / safePace
    }

    fun classifySpeed(
        speedMps: Double,
        thresholdPaceSecPerKm: Double,
    ): PaceZone {
        if (!speedMps.isFinite() || speedMps <= 0.0) {
            return PaceZone.Z1_RECOVERY
        }
        val ratio = speedMps / thresholdSpeedMps(thresholdPaceSecPerKm)
        return when {
            ratio < Z1_UPPER_RATIO -> PaceZone.Z1_RECOVERY
            ratio < Z2_UPPER_RATIO -> PaceZone.Z2_EASY
            ratio < Z3_UPPER_RATIO -> PaceZone.Z3_TEMPO
            ratio <= Z4_UPPER_RATIO -> PaceZone.Z4_THRESHOLD
            else -> PaceZone.Z5_INTERVAL
        }
    }

    fun classifyPace(
        paceSecPerKm: Double,
        thresholdPaceSecPerKm: Double,
    ): PaceZone {
        if (!paceSecPerKm.isFinite() || paceSecPerKm <= 0.0) {
            return PaceZone.Z1_RECOVERY
        }
        val speedMps = GeoMath.METERS_PER_KM / paceSecPerKm
        return classifySpeed(speedMps, thresholdPaceSecPerKm)
    }

    fun computeTimeInZones(
        points: List<FilteredTrackPoint>,
        thresholdPaceSecPerKm: Double,
    ): Map<PaceZone, Long> {
        val breakdown = LinkedHashMap<PaceZone, Long>(PaceZone.entries.size)
        for (zone in PaceZone.entries) {
            breakdown[zone] = 0L
        }
        if (points.size < 2) return breakdown

        val hasExplicitMovingTime = points.any { it.movingTimeMs > 0L }

        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            if (curr.segmentIndex != prev.segmentIndex) continue
            if (curr.timestampMs < prev.timestampMs ||
                curr.cumulativeDistanceMeters < prev.cumulativeDistanceMeters
            ) {
                continue
            }

            val dtMs = if (hasExplicitMovingTime) {
                (curr.movingTimeMs - prev.movingTimeMs).coerceAtLeast(0L)
            } else if (curr.isMoving) {
                (curr.timestampMs - prev.timestampMs).coerceAtLeast(0L)
            } else {
                0L
            }
            if (dtMs <= 0L) continue

            val ds = curr.cumulativeDistanceMeters - prev.cumulativeDistanceMeters
            val speedMps = if (ds > 0.0) {
                ds / (dtMs / 1000.0)
            } else {
                curr.speedMps.toDouble()
            }
            val zone = classifySpeed(speedMps, thresholdPaceSecPerKm)
            breakdown[zone] = (breakdown[zone] ?: 0L) + dtMs
        }

        return breakdown
    }
}
