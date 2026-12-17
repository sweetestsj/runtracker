package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GapCalculatorTest {

    @Test
    fun `Minetti curve matches flat baseline and physiological uphill and downhill behavior`() {
        assertEquals(3.6, GapCalculator.minettiCost(0.0), 1e-9)
        assertEquals(1.0, GapCalculator.gradeAdjustmentFactor(0.0), 1e-9)

        val uphillFactor = GapCalculator.gradeAdjustmentFactor(0.10)
        val downhillFactor = GapCalculator.gradeAdjustmentFactor(-0.10)
        assertTrue(uphillFactor > 1.5)
        assertTrue(downhillFactor < 0.7)

        // Clamped outside [-0.30, 0.30] and safe on NaN/Infinity
        assertEquals(
            GapCalculator.gradeAdjustmentFactor(0.30),
            GapCalculator.gradeAdjustmentFactor(0.95),
            1e-9,
        )
        assertEquals(
            GapCalculator.gradeAdjustmentFactor(-0.30),
            GapCalculator.gradeAdjustmentFactor(-0.95),
            1e-9,
        )
        assertEquals(1.0, GapCalculator.gradeAdjustmentFactor(Double.NaN), 1e-9)
        assertEquals(0.0, GapCalculator.gradeAdjustedSpeedMps(Double.NaN, 0.05), 0.0)
        assertNull(GapCalculator.gradeAdjustedPaceSecPerKm(-10.0, 0.05))
    }

    @Test
    fun `NGP equals steady pace on flat constant run and increases for surging run`() {
        fun buildPoints(speeds: List<Double>, dtSec: Long = 10L): List<FilteredTrackPoint> {
            val pts = ArrayList<FilteredTrackPoint>(speeds.size + 1)
            var tMs = 0L
            var dist = 0.0
            pts.add(
                FilteredTrackPoint(
                    sequenceIndex = 0,
                    segmentIndex = 0,
                    timestampMs = 0L,
                    latitude = 37.0,
                    longitude = -122.0,
                    altitudeMeters = 100.0,
                    accuracyMeters = 4f,
                    speedMps = speeds.first().toFloat(),
                    cumulativeDistanceMeters = 0.0,
                    movingTimeMs = 0L,
                    elapsedTimeMs = 0L,
                    isMoving = true,
                    rollingPaceSecPerKm = null,
                ),
            )
            speeds.forEachIndexed { idx, v ->
                tMs += dtSec * 1_000L
                dist += v * dtSec
                pts.add(
                    FilteredTrackPoint(
                        sequenceIndex = idx + 1,
                        segmentIndex = 0,
                        timestampMs = tMs,
                        latitude = 37.0,
                        longitude = -122.0,
                        altitudeMeters = 100.0,
                        accuracyMeters = 4f,
                        speedMps = v.toFloat(),
                        cumulativeDistanceMeters = dist,
                        movingTimeMs = tMs,
                        elapsedTimeMs = tMs,
                        isMoving = true,
                        rollingPaceSecPerKm = null,
                    ),
                )
            }
            return pts
        }

        val steady = GapCalculator.computeNgp(buildPoints(List(12) { 4.0 }))
        assertNotNull(steady.ngpSpeedMps)
        assertEquals(4.0, steady.ngpSpeedMps!!, 1e-6)
        assertEquals(250.0, steady.ngpSecPerKm!!, 1e-6)

        // Surging intervals averaging 4.0 m/s (60s @ 5.0 m/s + 60s @ 3.0 m/s) yield higher NGP
        val surging = GapCalculator.computeNgp(
            buildPoints(List(6) { 5.0 } + List(6) { 3.0 }),
        )
        assertNotNull(surging.ngpSpeedMps)
        assertTrue(surging.ngpSpeedMps!! > 4.0)
        assertTrue(surging.ngpSecPerKm!! < 250.0)
    }

    @Test
    fun `smoothed grade uses 25-50m window and handles short runs and extreme gaps safely`() {
        // 10m steps climbing +1m per step -> 10% smoothed grade across 25-50m window
        val uphillPoints = (0..10).map { i ->
            FilteredTrackPoint(
                sequenceIndex = i,
                segmentIndex = 0,
                timestampMs = i * 2_500L,
                latitude = 37.0,
                longitude = -122.0,
                altitudeMeters = 100.0 + i * 1.0,
                accuracyMeters = 4f,
                speedMps = 4.0f,
                cumulativeDistanceMeters = i * 10.0,
                movingTimeMs = i * 2_500L,
                elapsedTimeMs = i * 2_500L,
                isMoving = true,
                rollingPaceSecPerKm = null,
            )
        }
        val segments = GapCalculator.computeGapSegments(uphillPoints)
        assertEquals(10, segments.size)
        assertEquals(0.10, segments[5].smoothedGrade, 1e-6)
        assertTrue(segments[5].gapSpeedMps > 4.0 * 1.5)

        // Short < 30s fallback
        val shortNgp = GapCalculator.computeNgp(uphillPoints.take(3))
        assertNotNull(shortNgp.ngpSpeedMps)

        // Extreme synthetic gap does not hang or OOM
        val extreme = listOf(
            uphillPoints[0],
            uphillPoints[1].copy(
                timestampMs = 500_000_000_000L,
                movingTimeMs = 500_000_000_000L,
                cumulativeDistanceMeters = 1_000_000.0,
            ),
        )
        assertNotNull(GapCalculator.computeNgp(extreme).ngpSpeedMps)
        assertNull(GapCalculator.computeNgp(emptyList()).ngpSpeedMps)
    }
}
