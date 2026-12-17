package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import com.robinworld.runtracker.domain.gps.GeoMath
import kotlin.math.roundToLong

data class SplitMetric(
    val unitType: DistanceUnit,
    val splitNumber: Int,
    val distanceMeters: Double,
    val durationMs: Long,
    val elevationGainMeters: Double,
    val elevationLossMeters: Double,
    val avgGradeAdjustedPaceSecPerKm: Double?,
)

object SplitCalculator {
    fun unitDistanceMeters(unit: DistanceUnit): Double = when (unit) {
        DistanceUnit.KM -> GeoMath.METERS_PER_KM
        DistanceUnit.MILE -> GeoMath.METERS_PER_MILE
    }

    fun calculateSplits(
        points: List<FilteredTrackPoint>,
        unit: DistanceUnit,
        includePartialFinalSplit: Boolean = true,
    ): List<SplitMetric> {
        if (points.size < 2) return emptyList()

        val unitMeters = unitDistanceMeters(unit)
        val hasExplicitMovingTime = points.any { it.movingTimeMs > 0L }
        val gapSegments = GapCalculator.computeGapSegments(points)
        val gradeFactorByPairIndex = HashMap<Int, Double>(gapSegments.size)
        for (seg in gapSegments) {
            gradeFactorByPairIndex[seg.endPointIndex] =
                GapCalculator.gradeAdjustmentFactor(seg.smoothedGrade)
        }

        val splits = ArrayList<SplitMetric>()
        var splitNumber = 1
        var nextBoundaryDist = unitMeters

        var currentSplitDistance = 0.0
        var currentSplitDurationMs = 0L
        var currentSplitGain = 0.0
        var currentSplitLoss = 0.0
        var currentSplitGapEquivalentDistance = 0.0

        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            if (curr.timestampMs < prev.timestampMs ||
                curr.cumulativeDistanceMeters < prev.cumulativeDistanceMeters
            ) {
                continue
            }

            if (curr.segmentIndex != prev.segmentIndex) {
                // Across a pause boundary: paused time is excluded; carry forward only valid distance if any
                val jumpDist =
                    (curr.cumulativeDistanceMeters - prev.cumulativeDistanceMeters).coerceAtLeast(0.0)
                if (jumpDist <= 0.0) continue
            }

            val stepMovingMs = if (curr.segmentIndex != prev.segmentIndex) {
                0L
            } else if (hasExplicitMovingTime) {
                (curr.movingTimeMs - prev.movingTimeMs).coerceAtLeast(0L)
            } else if (curr.isMoving) {
                (curr.timestampMs - prev.timestampMs).coerceAtLeast(0L)
            } else {
                0L
            }

            val totalStepDist = curr.cumulativeDistanceMeters - prev.cumulativeDistanceMeters
            if (totalStepDist <= 0.0 && stepMovingMs == 0L) continue

            val gapFactor = gradeFactorByPairIndex[i] ?: 1.0

            var sliceStartDist = prev.cumulativeDistanceMeters
            var remainingMs = stepMovingMs
            var sliceStartAlt = prev.altitudeMeters?.takeIf { it.isFinite() }
            val endAlt = curr.altitudeMeters?.takeIf { it.isFinite() }

            if (totalStepDist <= 0.0) {
                // Moving in place without distance increase: attribute time to active split
                currentSplitDurationMs += remainingMs
                continue
            }

            while (curr.cumulativeDistanceMeters >= nextBoundaryDist - 1e-9) {
                val remainingDist = curr.cumulativeDistanceMeters - sliceStartDist
                if (remainingDist <= 1e-9) break

                val sliceDist = (nextBoundaryDist - sliceStartDist).coerceAtLeast(0.0)
                val fraction = (sliceDist / remainingDist).coerceIn(0.0, 1.0)
                val sliceMs = (remainingMs * fraction).roundToLong()

                val boundaryAlt = if (sliceStartAlt != null && endAlt != null) {
                    sliceStartAlt + fraction * (endAlt - sliceStartAlt)
                } else {
                    null
                }

                if (sliceStartAlt != null && boundaryAlt != null) {
                    val altDelta = boundaryAlt - sliceStartAlt
                    if (altDelta > 0.0) currentSplitGain += altDelta
                    else if (altDelta < 0.0) currentSplitLoss += -altDelta
                }

                currentSplitDistance += sliceDist
                currentSplitDurationMs += sliceMs
                currentSplitGapEquivalentDistance += sliceDist * gapFactor

                splits.add(
                    SplitMetric(
                        unitType = unit,
                        splitNumber = splitNumber,
                        distanceMeters = currentSplitDistance,
                        durationMs = currentSplitDurationMs,
                        elevationGainMeters = currentSplitGain,
                        elevationLossMeters = currentSplitLoss,
                        avgGradeAdjustedPaceSecPerKm = computeGapPace(
                            gapEquivalentDistanceMeters = currentSplitGapEquivalentDistance,
                            durationMs = currentSplitDurationMs,
                        ),
                    ),
                )

                splitNumber += 1
                nextBoundaryDist = splitNumber * unitMeters
                currentSplitDistance = 0.0
                currentSplitDurationMs = 0L
                currentSplitGain = 0.0
                currentSplitLoss = 0.0
                currentSplitGapEquivalentDistance = 0.0

                sliceStartDist += sliceDist
                remainingMs = (remainingMs - sliceMs).coerceAtLeast(0L)
                if (boundaryAlt != null) {
                    sliceStartAlt = boundaryAlt
                }
            }

            val tailDist = (curr.cumulativeDistanceMeters - sliceStartDist).coerceAtLeast(0.0)
            if (tailDist > 0.0 || remainingMs > 0L) {
                if (sliceStartAlt != null && endAlt != null) {
                    val altDelta = endAlt - sliceStartAlt
                    if (altDelta > 0.0) currentSplitGain += altDelta
                    else if (altDelta < 0.0) currentSplitLoss += -altDelta
                }
                currentSplitDistance += tailDist
                currentSplitDurationMs += remainingMs
                currentSplitGapEquivalentDistance += tailDist * gapFactor
            }
        }

        if (includePartialFinalSplit && currentSplitDistance > 0.01) {
            splits.add(
                SplitMetric(
                    unitType = unit,
                    splitNumber = splitNumber,
                    distanceMeters = currentSplitDistance,
                    durationMs = currentSplitDurationMs,
                    elevationGainMeters = currentSplitGain,
                    elevationLossMeters = currentSplitLoss,
                    avgGradeAdjustedPaceSecPerKm = computeGapPace(
                        gapEquivalentDistanceMeters = currentSplitGapEquivalentDistance,
                        durationMs = currentSplitDurationMs,
                    ),
                ),
            )
        }

        return splits
    }

    private fun computeGapPace(
        gapEquivalentDistanceMeters: Double,
        durationMs: Long,
    ): Double? {
        if (!gapEquivalentDistanceMeters.isFinite() ||
            gapEquivalentDistanceMeters <= 0.5 ||
            durationMs <= 0L
        ) {
            return null
        }
        val gapSpeedMps = gapEquivalentDistanceMeters / (durationMs / 1000.0)
        if (!gapSpeedMps.isFinite() || gapSpeedMps <= 0.0) return null
        return GeoMath.METERS_PER_KM / gapSpeedMps
    }
}
