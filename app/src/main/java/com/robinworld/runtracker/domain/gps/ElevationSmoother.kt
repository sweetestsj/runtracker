package com.robinworld.runtracker.domain.gps

import kotlin.math.abs

data class ElevationSnapshot(
    val smoothedAltitudeMeters: Double?,
    val elevationGainMeters: Double,
    val elevationLossMeters: Double,
)

class ElevationSmoother(
    windowSize: Int = DEFAULT_WINDOW_SIZE,
    hysteresisMeters: Double = DEFAULT_HYSTERESIS_METERS,
) {
    private val safeWindowSize: Int = windowSize.coerceIn(1, 31)
    private val safeHysteresisMeters: Double =
        if (hysteresisMeters.isFinite() && hysteresisMeters >= 0.0) {
            hysteresisMeters
        } else {
            DEFAULT_HYSTERESIS_METERS
        }

    private val rawWindow = ArrayDeque<Double>()
    private var anchorAltitudeMeters: Double? = null
    private var lastSmoothedAltitudeMeters: Double? = null
    private var totalGainMeters: Double = 0.0
    private var totalLossMeters: Double = 0.0

    fun addSample(altitudeMeters: Double?): ElevationSnapshot {
        if (altitudeMeters == null || !altitudeMeters.isFinite()) {
            return snapshot()
        }

        rawWindow.addLast(altitudeMeters)
        if (rawWindow.size > safeWindowSize) {
            rawWindow.removeFirst()
        }

        val smoothed = computeMedian(rawWindow)
        lastSmoothedAltitudeMeters = smoothed

        val anchor = anchorAltitudeMeters
        if (anchor == null) {
            anchorAltitudeMeters = smoothed
            return snapshot()
        }

        val delta = smoothed - anchor
        if (abs(delta) >= safeHysteresisMeters) {
            if (delta > 0.0) {
                totalGainMeters += delta
            } else if (delta < 0.0) {
                totalLossMeters += -delta
            }
            anchorAltitudeMeters = smoothed
        }
        return snapshot()
    }

    fun reset() {
        rawWindow.clear()
        anchorAltitudeMeters = null
        lastSmoothedAltitudeMeters = null
        totalGainMeters = 0.0
        totalLossMeters = 0.0
    }

    fun restoreFromSamples(altitudes: List<Double?>): ElevationSnapshot {
        reset()
        for (alt in altitudes) {
            addSample(alt)
        }
        return snapshot()
    }

    fun snapshot(): ElevationSnapshot = ElevationSnapshot(
        smoothedAltitudeMeters = lastSmoothedAltitudeMeters,
        elevationGainMeters = totalGainMeters,
        elevationLossMeters = totalLossMeters,
    )

    private fun computeMedian(values: ArrayDeque<Double>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        }
    }

    companion object {
        const val DEFAULT_WINDOW_SIZE = 5
        const val DEFAULT_HYSTERESIS_METERS = 3.0

        fun accumulate(
            altitudes: List<Double?>,
            windowSize: Int = DEFAULT_WINDOW_SIZE,
            hysteresisMeters: Double = DEFAULT_HYSTERESIS_METERS,
        ): ElevationSnapshot {
            val smoother = ElevationSmoother(
                windowSize = windowSize,
                hysteresisMeters = hysteresisMeters,
            )
            var result = smoother.snapshot()
            for (alt in altitudes) {
                result = smoother.addSample(alt)
            }
            return result
        }
    }
}
