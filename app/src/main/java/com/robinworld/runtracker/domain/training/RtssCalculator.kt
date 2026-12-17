package com.robinworld.runtracker.domain.training

import com.robinworld.runtracker.domain.gps.GeoMath

object RtssCalculator {
    fun intensityFactor(
        ngpSpeedMps: Double,
        thresholdPaceSecPerKm: Double,
    ): Double {
        if (!ngpSpeedMps.isFinite() || ngpSpeedMps <= 0.0 ||
            !thresholdPaceSecPerKm.isFinite() || thresholdPaceSecPerKm <= 0.0
        ) {
            return 0.0
        }
        val thresholdSpeedMps = GeoMath.METERS_PER_KM / thresholdPaceSecPerKm
        if (!thresholdSpeedMps.isFinite() || thresholdSpeedMps <= 0.0) return 0.0
        val factor = ngpSpeedMps / thresholdSpeedMps
        return if (factor.isFinite() && factor >= 0.0) factor else 0.0
    }

    fun calculate(
        movingTimeMs: Long,
        ngpSpeedMps: Double,
        thresholdPaceSecPerKm: Double,
    ): Double {
        if (movingTimeMs <= 0L) return 0.0
        val intensity = intensityFactor(ngpSpeedMps, thresholdPaceSecPerKm)
        if (intensity <= 0.0) return 0.0
        val movingTimeHours = (movingTimeMs / 1000.0) / 3600.0
        val rtss = movingTimeHours * intensity * intensity * 100.0
        return if (rtss.isFinite() && rtss >= 0.0) rtss else 0.0
    }

    fun calculateFromPace(
        movingTimeMs: Long,
        ngpSecPerKm: Double,
        thresholdPaceSecPerKm: Double,
    ): Double {
        if (!ngpSecPerKm.isFinite() || ngpSecPerKm <= 0.0) return 0.0
        val ngpSpeedMps = GeoMath.METERS_PER_KM / ngpSecPerKm
        return calculate(movingTimeMs, ngpSpeedMps, thresholdPaceSecPerKm)
    }
}
