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

data class IntervalSplit(
    val intervalIndex: Int,
    val startDistanceMeters: Double,
    val endDistanceMeters: Double,
    val distanceMeters: Double,
    val durationMs: Long,
    val cumulativeDurationMs: Long,
    val paceSecPerKm: Double?,
    val paceDeltaVsAvgSecPerKm: Double?,
    val elevationGainMeters: Double,
    val elevationLossMeters: Double,
    val isPartial: Boolean = false,
)

object SplitCalculator {
    const val DEFAULT_INTERVAL_METERS: Double = 500.0
    const val MIN_PARTIAL_SPLIT_DISTANCE_METERS: Double = 25.0
    const val MIN_PARTIAL_SPLIT_DURATION_MS: Long = 1_000L
    private const val MAX_SPLIT_COUNT: Int = 10_000
    private const val PARTIAL_DISTANCE_EPSILON_METERS: Double = 1e-3

    fun unitDistanceMeters(unit: DistanceUnit): Double = when (unit) {
        DistanceUnit.KM -> GeoMath.METERS_PER_KM
        DistanceUnit.MILE -> GeoMath.METERS_PER_MILE
    }

    fun calculateSplits(
        points: List<FilteredTrackPoint>,
        unit: DistanceUnit,
        includePartialFinalSplit: Boolean = true,
    ): List<SplitMetric> {
        val rawSplits = calculateRawSplits(
            points = points,
            intervalMeters = unitDistanceMeters(unit),
            includePartialFinalSplit = includePartialFinalSplit,
        )
        return rawSplits.map { raw ->
            SplitMetric(
                unitType = unit,
                splitNumber = raw.splitNumber,
                distanceMeters = raw.distanceMeters,
                durationMs = raw.durationMs,
                elevationGainMeters = raw.elevationGainMeters,
                elevationLossMeters = raw.elevationLossMeters,
                avgGradeAdjustedPaceSecPerKm = computeGapPace(
                    gapEquivalentDistanceMeters = raw.gapEquivalentDistanceMeters,
                    durationMs = raw.durationMs,
                ),
            )
        }
    }

    fun computeIntervalSplits(
        trackPoints: List<FilteredTrackPoint>,
        intervalMeters: Double = DEFAULT_INTERVAL_METERS,
        avgPaceSecPerKm: Double? = null,
        totalMovingTimeMs: Long? = null,
    ): List<IntervalSplit> {
        if (!intervalMeters.isFinite() || intervalMeters <= 0.0) return emptyList()
        val rawSplits = calculateRawSplits(
            points = trackPoints,
            intervalMeters = intervalMeters,
            includePartialFinalSplit = true,
        )
        if (rawSplits.isEmpty()) return emptyList()

        val effectiveRaw = rawSplits.toMutableList()
        val trailing = effectiveRaw.last()
        val trailingIsPartial = trailing.distanceMeters < intervalMeters - PARTIAL_DISTANCE_EPSILON_METERS
        val shouldDropTrailing = trailingIsPartial && (
            trailing.distanceMeters < MIN_PARTIAL_SPLIT_DISTANCE_METERS ||
                trailing.durationMs < MIN_PARTIAL_SPLIT_DURATION_MS
            )
        if (shouldDropTrailing) {
            effectiveRaw.removeAt(effectiveRaw.lastIndex)
            if (effectiveRaw.isEmpty()) return emptyList()
            val prevIdx = effectiveRaw.lastIndex
            val prev = effectiveRaw[prevIdx]
            effectiveRaw[prevIdx] = prev.copy(
                durationMs = saturatingAddNonNegative(prev.durationMs, trailing.durationMs),
                elevationGainMeters = prev.elevationGainMeters + trailing.elevationGainMeters,
                elevationLossMeters = prev.elevationLossMeters + trailing.elevationLossMeters,
            )
        }

        val validAvgPace = avgPaceSecPerKm?.takeIf { it.isFinite() && it > 0.0 }
        val result = ArrayList<IntervalSplit>(effectiveRaw.size)
        var cumulativeDistance = 0.0
        var cumulativeDurationMs = 0L

        for (raw in effectiveRaw) {
            val startDist = cumulativeDistance
            val endDist = startDist + raw.distanceMeters
            cumulativeDistance = endDist
            cumulativeDurationMs = saturatingAddNonNegative(cumulativeDurationMs, raw.durationMs)

            val paceSecPerKm = computePaceSecPerKm(raw.distanceMeters, raw.durationMs)
            val paceDelta = computePaceDelta(paceSecPerKm, validAvgPace)
            val isPartial = raw.distanceMeters < intervalMeters - PARTIAL_DISTANCE_EPSILON_METERS

            result.add(
                IntervalSplit(
                    intervalIndex = raw.splitNumber,
                    startDistanceMeters = startDist,
                    endDistanceMeters = endDist,
                    distanceMeters = raw.distanceMeters,
                    durationMs = raw.durationMs,
                    cumulativeDurationMs = cumulativeDurationMs,
                    paceSecPerKm = paceSecPerKm,
                    paceDeltaVsAvgSecPerKm = paceDelta,
                    elevationGainMeters = raw.elevationGainMeters,
                    elevationLossMeters = raw.elevationLossMeters,
                    isPartial = isPartial,
                ),
            )
        }

        if (totalMovingTimeMs != null && totalMovingTimeMs > cumulativeDurationMs && result.isNotEmpty()) {
            val leftoverMs = totalMovingTimeMs - cumulativeDurationMs
            val lastIdx = result.lastIndex
            val last = result[lastIdx]
            val updatedDurationMs = saturatingAddNonNegative(last.durationMs, leftoverMs)
            val updatedPace = computePaceSecPerKm(last.distanceMeters, updatedDurationMs)
            val updatedDelta = computePaceDelta(updatedPace, validAvgPace)
            result[lastIdx] = last.copy(
                durationMs = updatedDurationMs,
                cumulativeDurationMs = totalMovingTimeMs,
                paceSecPerKm = updatedPace,
                paceDeltaVsAvgSecPerKm = updatedDelta,
            )
        }

        return result
    }

    private fun saturatingAddNonNegative(a: Long, b: Long): Long {
        val safeA = a.coerceAtLeast(0L)
        val safeB = b.coerceAtLeast(0L)
        return if (Long.MAX_VALUE - safeA < safeB) Long.MAX_VALUE else safeA + safeB
    }

    private fun computePaceDelta(
        paceSecPerKm: Double?,
        validAvgPace: Double?,
    ): Double? {
        if (paceSecPerKm == null || validAvgPace == null) return null
        val delta = paceSecPerKm - validAvgPace
        return if (delta == 0.0) 0.0 else delta
    }

    private data class RawSplit(
        val splitNumber: Int,
        val distanceMeters: Double,
        val durationMs: Long,
        val elevationGainMeters: Double,
        val elevationLossMeters: Double,
        val gapEquivalentDistanceMeters: Double,
    )

    private fun calculateRawSplits(
        points: List<FilteredTrackPoint>,
        intervalMeters: Double,
        includePartialFinalSplit: Boolean,
    ): List<RawSplit> {
        if (points.size < 2 || !intervalMeters.isFinite() || intervalMeters <= 0.0) {
            return emptyList()
        }

        val maxDistance = points.maxOfOrNull {
            if (it.cumulativeDistanceMeters.isFinite() && it.cumulativeDistanceMeters >= 0.0) {
                it.cumulativeDistanceMeters
            } else {
                0.0
            }
        } ?: 0.0
        val estimatedSplits = maxDistance / intervalMeters
        if (!estimatedSplits.isFinite() || estimatedSplits > MAX_SPLIT_COUNT) {
            return emptyList()
        }

        val hasExplicitMovingTime = points.any { it.movingTimeMs > 0L }
        val gapSegments = GapCalculator.computeGapSegments(points)
        val gradeFactorByPairIndex = HashMap<Int, Double>(gapSegments.size)
        for (seg in gapSegments) {
            gradeFactorByPairIndex[seg.endPointIndex] =
                GapCalculator.gradeAdjustmentFactor(seg.smoothedGrade)
        }

        val splits = ArrayList<RawSplit>()
        var splitNumber = 1
        var nextBoundaryDist = intervalMeters

        var currentSplitDistance = 0.0
        var currentSplitDurationMs = 0L
        var currentSplitGain = 0.0
        var currentSplitLoss = 0.0
        var currentSplitGapEquivalentDistance = 0.0

        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            if (!prev.cumulativeDistanceMeters.isFinite() ||
                !curr.cumulativeDistanceMeters.isFinite() ||
                prev.cumulativeDistanceMeters < 0.0 ||
                curr.cumulativeDistanceMeters < 0.0 ||
                curr.timestampMs < prev.timestampMs ||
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
                    RawSplit(
                        splitNumber = splitNumber,
                        distanceMeters = currentSplitDistance,
                        durationMs = currentSplitDurationMs,
                        elevationGainMeters = currentSplitGain,
                        elevationLossMeters = currentSplitLoss,
                        gapEquivalentDistanceMeters = currentSplitGapEquivalentDistance,
                    ),
                )

                splitNumber += 1
                nextBoundaryDist = splitNumber * intervalMeters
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
                RawSplit(
                    splitNumber = splitNumber,
                    distanceMeters = currentSplitDistance,
                    durationMs = currentSplitDurationMs,
                    elevationGainMeters = currentSplitGain,
                    elevationLossMeters = currentSplitLoss,
                    gapEquivalentDistanceMeters = currentSplitGapEquivalentDistance,
                ),
            )
        }

        return splits
    }

    private fun computePaceSecPerKm(
        distanceMeters: Double,
        durationMs: Long,
    ): Double? {
        if (!distanceMeters.isFinite() || distanceMeters <= 0.5 || durationMs <= 0L) {
            return null
        }
        val speedMps = distanceMeters / (durationMs / 1000.0)
        if (!speedMps.isFinite() || speedMps <= 0.0) return null
        val paceSecPerKm = GeoMath.METERS_PER_KM / speedMps
        return paceSecPerKm.takeIf { it.isFinite() && it > 0.0 }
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
