package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import com.robinworld.runtracker.domain.gps.GeoMath
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class GapSegment(
    val startPointIndex: Int,
    val endPointIndex: Int,
    val startMovingTimeMs: Long,
    val endMovingTimeMs: Long,
    val distanceMeters: Double,
    val actualSpeedMps: Double,
    val smoothedGrade: Double,
    val gapSpeedMps: Double,
)

data class NgpResult(
    val ngpSpeedMps: Double?,
    val ngpSecPerKm: Double?,
)

object GapCalculator {
    const val MIN_GRADE = -0.30
    const val MAX_GRADE = 0.30
    const val DEFAULT_MIN_GRADE_WINDOW_METERS = 25.0
    const val DEFAULT_MAX_GRADE_WINDOW_METERS = 50.0
    const val NGP_ROLLING_WINDOW_SECONDS = 30.0
    private const val FLAT_METABOLIC_COST = 3.6
    private const val MAX_UNIFORM_GRID_SAMPLES = 86_400

    /**
     * Minetti / Strava metabolic energy cost polynomial:
     * cost(g) = 155.4g^5 - 30.4g^4 - 43.3g^3 + 46.3g^2 + 19.5g + 3.6
     */
    fun minettiCost(grade: Double): Double {
        val g = if (grade.isFinite()) grade.coerceIn(MIN_GRADE, MAX_GRADE) else 0.0
        val g2 = g * g
        val g3 = g2 * g
        val g4 = g2 * g2
        val g5 = g4 * g
        val cost = (155.4 * g5) - (30.4 * g4) - (43.3 * g3) + (46.3 * g2) + (19.5 * g) +
            FLAT_METABOLIC_COST
        return if (cost.isFinite()) cost.coerceAtLeast(0.1) else FLAT_METABOLIC_COST
    }

    fun gradeAdjustmentFactor(grade: Double): Double {
        val factor = minettiCost(grade) / FLAT_METABOLIC_COST
        return if (factor.isFinite()) factor.coerceAtLeast(0.1) else 1.0
    }

    fun gradeAdjustedSpeedMps(speedMps: Double, grade: Double): Double {
        if (!speedMps.isFinite() || speedMps <= 0.0) return 0.0
        val gap = speedMps * gradeAdjustmentFactor(grade)
        return if (gap.isFinite() && gap > 0.0) gap else 0.0
    }

    fun gradeAdjustedPaceSecPerKm(paceSecPerKm: Double, grade: Double): Double? {
        if (!paceSecPerKm.isFinite() || paceSecPerKm <= 0.0) return null
        val speed = GeoMath.METERS_PER_KM / paceSecPerKm
        val gapSpeed = gradeAdjustedSpeedMps(speed, grade)
        if (gapSpeed <= 0.0 || !gapSpeed.isFinite()) return null
        return GeoMath.METERS_PER_KM / gapSpeed
    }

    fun computeGapSegments(
        points: List<FilteredTrackPoint>,
        minGradeWindowMeters: Double = DEFAULT_MIN_GRADE_WINDOW_METERS,
        maxGradeWindowMeters: Double = DEFAULT_MAX_GRADE_WINDOW_METERS,
    ): List<GapSegment> {
        if (points.size < 2) return emptyList()
        val safeMinWindow =
            if (minGradeWindowMeters.isFinite() && minGradeWindowMeters > 0.0) {
                minGradeWindowMeters
            } else {
                DEFAULT_MIN_GRADE_WINDOW_METERS
            }
        val safeMaxWindow =
            if (maxGradeWindowMeters.isFinite() && maxGradeWindowMeters >= safeMinWindow) {
                maxGradeWindowMeters
            } else {
                maxOf(safeMinWindow, DEFAULT_MAX_GRADE_WINDOW_METERS)
            }

        val hasExplicitMovingTime = points.any { it.movingTimeMs > 0L }
        val segments = ArrayList<GapSegment>(points.size - 1)
        var cumulativeMovingCursorMs = 0L

        // Precompute segment index bounds to keep grade windows strictly inside one continuous segment
        var segStart = 0
        while (segStart < points.size) {
            val segId = points[segStart].segmentIndex
            var segEnd = segStart
            while (segEnd + 1 < points.size && points[segEnd + 1].segmentIndex == segId) {
                segEnd++
            }

            for (i in (segStart + 1)..segEnd) {
                val prev = points[i - 1]
                val curr = points[i]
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

                val ds = curr.cumulativeDistanceMeters - prev.cumulativeDistanceMeters
                if (dtMs <= 0L || ds <= 0.0 || !ds.isFinite()) continue

                val startMovingMs = cumulativeMovingCursorMs
                val endMovingMs = startMovingMs + dtMs
                cumulativeMovingCursorMs = endMovingMs

                val actualSpeed = ds / (dtMs / 1000.0)
                if (!actualSpeed.isFinite() || actualSpeed <= 0.0) continue

                val grade = computeSmoothedGrade(
                    points = points,
                    segStart = segStart,
                    segEnd = segEnd,
                    leftSeed = i - 1,
                    rightSeed = i,
                    minWindowMeters = safeMinWindow,
                    maxWindowMeters = safeMaxWindow,
                )
                val gapSpeed = gradeAdjustedSpeedMps(actualSpeed, grade)
                segments.add(
                    GapSegment(
                        startPointIndex = i - 1,
                        endPointIndex = i,
                        startMovingTimeMs = startMovingMs,
                        endMovingTimeMs = endMovingMs,
                        distanceMeters = ds,
                        actualSpeedMps = actualSpeed,
                        smoothedGrade = grade,
                        gapSpeedMps = gapSpeed,
                    ),
                )
            }

            segStart = segEnd + 1
        }
        return segments
    }

    fun computeNgp(points: List<FilteredTrackPoint>): NgpResult {
        val segments = computeGapSegments(points)
        return computeNgpFromSegments(segments)
    }

    fun computeNgpFromSegments(segments: List<GapSegment>): NgpResult {
        if (segments.isEmpty()) return NgpResult(ngpSpeedMps = null, ngpSecPerKm = null)
        val totalMovingMs = segments.last().endMovingTimeMs - segments.first().startMovingTimeMs
        if (totalMovingMs <= 0L) return NgpResult(ngpSpeedMps = null, ngpSecPerKm = null)

        val originMs = segments.first().startMovingTimeMs
        val totalMovingSec = totalMovingMs / 1000.0
        val stepSec = if (totalMovingSec <= MAX_UNIFORM_GRID_SAMPLES) {
            1.0
        } else {
            totalMovingSec / MAX_UNIFORM_GRID_SAMPLES
        }
        val numSamples = ceil(totalMovingSec / stepSec).toInt().coerceIn(1, MAX_UNIFORM_GRID_SAMPLES)
        val samples = DoubleArray(numSamples)

        var segIdx = 0
        for (sampleIdx in 0 until numSamples) {
            val sampleTimeMs = originMs + ((sampleIdx + 0.5) * stepSec * 1000.0).toLong()
            while (segIdx + 1 < segments.size && sampleTimeMs >= segments[segIdx].endMovingTimeMs) {
                segIdx++
            }
            samples[sampleIdx] = segments[segIdx].gapSpeedMps
        }

        val windowSize = (NGP_ROLLING_WINDOW_SECONDS / stepSec).roundToInt().coerceAtLeast(1)
        var pow4Sum = 0.0
        var pow4Count = 0

        if (numSamples < windowSize) {
            for (v in samples) {
                val p2 = v * v
                pow4Sum += p2 * p2
                pow4Count++
            }
        } else {
            var rollingSum = 0.0
            for (k in 0 until numSamples) {
                rollingSum += samples[k]
                if (k >= windowSize) {
                    rollingSum -= samples[k - windowSize]
                }
                if (k >= windowSize - 1) {
                    val avg = rollingSum / windowSize
                    val p2 = avg * avg
                    pow4Sum += p2 * p2
                    pow4Count++
                }
            }
        }

        if (pow4Count <= 0 || pow4Sum <= 0.0) {
            return NgpResult(ngpSpeedMps = null, ngpSecPerKm = null)
        }
        val ngpSpeed = (pow4Sum / pow4Count).pow(0.25)
        if (!ngpSpeed.isFinite() || ngpSpeed <= 0.0) {
            return NgpResult(ngpSpeedMps = null, ngpSecPerKm = null)
        }
        return NgpResult(
            ngpSpeedMps = ngpSpeed,
            ngpSecPerKm = GeoMath.METERS_PER_KM / ngpSpeed,
        )
    }

    private fun computeSmoothedGrade(
        points: List<FilteredTrackPoint>,
        segStart: Int,
        segEnd: Int,
        leftSeed: Int,
        rightSeed: Int,
        minWindowMeters: Double,
        maxWindowMeters: Double,
    ): Double {
        var l = leftSeed
        var r = rightSeed

        while ((points[r].cumulativeDistanceMeters - points[l].cumulativeDistanceMeters) < minWindowMeters) {
            val canExpandLeft = l > segStart &&
                (points[r].cumulativeDistanceMeters - points[l - 1].cumulativeDistanceMeters) <= maxWindowMeters
            val canExpandRight = r < segEnd &&
                (points[r + 1].cumulativeDistanceMeters - points[l].cumulativeDistanceMeters) <= maxWindowMeters

            if (canExpandLeft && canExpandRight) {
                // Expand symmetrically while staying inside maxWindowMeters
                l--
                if ((points[r].cumulativeDistanceMeters - points[l].cumulativeDistanceMeters) < minWindowMeters &&
                    (points[r + 1].cumulativeDistanceMeters - points[l].cumulativeDistanceMeters) <= maxWindowMeters
                ) {
                    r++
                }
            } else if (canExpandLeft) {
                l--
            } else if (canExpandRight) {
                r++
            } else {
                break
            }
        }

        // Resolve nearest finite altitudes at or outward from [l, r] inside the segment
        var altLeftIdx = l
        while (altLeftIdx > segStart && points[altLeftIdx].altitudeMeters?.isFinite() != true) {
            altLeftIdx--
        }
        var altRightIdx = r
        while (altRightIdx < segEnd && points[altRightIdx].altitudeMeters?.isFinite() != true) {
            altRightIdx++
        }

        val altLeft = points[altLeftIdx].altitudeMeters?.takeIf { it.isFinite() } ?: return 0.0
        val altRight = points[altRightIdx].altitudeMeters?.takeIf { it.isFinite() } ?: return 0.0
        if (altRightIdx <= altLeftIdx) return 0.0

        val spanMeters =
            points[altRightIdx].cumulativeDistanceMeters - points[altLeftIdx].cumulativeDistanceMeters
        if (!spanMeters.isFinite() || spanMeters < 1.0) return 0.0

        val grade = (altRight - altLeft) / spanMeters
        return if (grade.isFinite()) grade.coerceIn(MIN_GRADE, MAX_GRADE) else 0.0
    }
}
