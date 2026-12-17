package com.robinworld.runtracker.domain.pr

import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import kotlin.math.roundToLong

data class DetectedPr(
    val distanceKey: String,
    val targetDistanceMeters: Double,
    val durationMs: Long,
    val startPointIndex: Int,
    val endPointIndex: Int,
)

object PersonalRecordDetector {

    fun detect(points: List<FilteredTrackPoint>): List<DetectedPr> {
        if (!isValidOrderedTrack(points)) return emptyList()

        val totalCoveredMeters =
            points.last().cumulativeDistanceMeters - points.first().cumulativeDistanceMeters
        if (!totalCoveredMeters.isFinite() || totalCoveredMeters <= 0.0) return emptyList()

        val results = ArrayList<DetectedPr>(PersonalRecordDistance.entries.size)
        for (prDistance in PersonalRecordDistance.entries) {
            val targetD = prDistance.targetDistanceMeters
            if (totalCoveredMeters < targetD - 1e-9) continue

            detectFastestForTarget(points, prDistance)?.let { results.add(it) }
        }
        return results
    }

    private fun isValidOrderedTrack(points: List<FilteredTrackPoint>): Boolean {
        if (points.size < 2) return false
        val first = points[0]
        if (!first.cumulativeDistanceMeters.isFinite() || first.cumulativeDistanceMeters < 0.0) {
            return false
        }
        if (first.timestampMs < 0L || first.segmentIndex < 0) {
            return false
        }

        for (k in 1 until points.size) {
            val prev = points[k - 1]
            val curr = points[k]
            if (!curr.cumulativeDistanceMeters.isFinite() || curr.cumulativeDistanceMeters < 0.0) {
                return false
            }
            if (curr.timestampMs < prev.timestampMs) return false
            if (curr.cumulativeDistanceMeters < prev.cumulativeDistanceMeters) return false
            if (curr.segmentIndex < prev.segmentIndex) return false
        }
        return true
    }

    private fun detectFastestForTarget(
        points: List<FilteredTrackPoint>,
        prDistance: PersonalRecordDistance,
    ): DetectedPr? {
        val targetD = prDistance.targetDistanceMeters
        var bestDurationMs = Long.MAX_VALUE
        var bestStartIdx = -1
        var bestEndIdx = -1

        // Pass 1: anchor left boundary at vertex i, interpolate right boundary on [j-1, j]
        var j = 1
        for (i in 0 until points.size - 1) {
            val targetEndDist = points[i].cumulativeDistanceMeters + targetD
            while (j < points.size && points[j].cumulativeDistanceMeters < targetEndDist - 1e-9) {
                j++
            }
            if (j >= points.size) break
            if (j <= i) {
                j = i + 1
                if (j >= points.size) break
            }
            if (points[j].cumulativeDistanceMeters < targetEndDist - 1e-9) continue

            val dPrev = points[j - 1].cumulativeDistanceMeters
            val dCurr = points[j].cumulativeDistanceMeters
            val span = dCurr - dPrev
            val tEnd = if (span > 1e-9) {
                val f = ((targetEndDist - dPrev) / span).coerceIn(0.0, 1.0)
                points[j - 1].timestampMs +
                    f * (points[j].timestampMs - points[j - 1].timestampMs).toDouble()
            } else {
                points[j].timestampMs.toDouble()
            }

            val durationMs = (tEnd - points[i].timestampMs.toDouble()).roundToLong()
            if (durationMs > 0L && durationMs < bestDurationMs) {
                bestDurationMs = durationMs
                bestStartIdx = i
                bestEndIdx = j
            }
        }

        // Pass 2: anchor right boundary at vertex j, interpolate left boundary on [i, i+1]
        var i = 0
        for (right in 1 until points.size) {
            val targetStartDist = points[right].cumulativeDistanceMeters - targetD
            if (targetStartDist < points[0].cumulativeDistanceMeters - 1e-9) continue
            while (i + 1 < right &&
                points[i + 1].cumulativeDistanceMeters <= targetStartDist + 1e-9
            ) {
                i++
            }
            if (i >= right) continue

            val dCurr = points[i].cumulativeDistanceMeters
            val dNext = points[i + 1].cumulativeDistanceMeters
            val span = dNext - dCurr
            val tStart = if (span > 1e-9) {
                val f = ((targetStartDist - dCurr) / span).coerceIn(0.0, 1.0)
                points[i].timestampMs +
                    f * (points[i + 1].timestampMs - points[i].timestampMs).toDouble()
            } else {
                points[i].timestampMs.toDouble()
            }

            val durationMs = (points[right].timestampMs.toDouble() - tStart).roundToLong()
            if (durationMs > 0L && durationMs < bestDurationMs) {
                bestDurationMs = durationMs
                bestStartIdx = i
                bestEndIdx = right
            }
        }

        if (bestStartIdx == -1 || bestEndIdx == -1 || bestDurationMs == Long.MAX_VALUE) {
            return null
        }

        return DetectedPr(
            distanceKey = prDistance.key,
            targetDistanceMeters = targetD,
            durationMs = bestDurationMs,
            startPointIndex = points[bestStartIdx].sequenceIndex,
            endPointIndex = points[bestEndIdx].sequenceIndex,
        )
    }
}
