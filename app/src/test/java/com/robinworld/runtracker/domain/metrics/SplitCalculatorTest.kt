package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitCalculatorTest {

    private fun point(
        seq: Int,
        seg: Int = 0,
        tsMs: Long,
        distMeters: Double,
        movingMs: Long = tsMs,
        altMeters: Double? = 100.0,
        isMoving: Boolean = true,
    ) = FilteredTrackPoint(
        sequenceIndex = seq,
        segmentIndex = seg,
        timestampMs = tsMs,
        latitude = 37.0,
        longitude = -122.0,
        altitudeMeters = altMeters,
        accuracyMeters = 5f,
        speedMps = 4.0f,
        cumulativeDistanceMeters = distMeters,
        movingTimeMs = movingMs,
        elapsedTimeMs = tsMs,
        isMoving = isMoving,
        rollingPaceSecPerKm = null,
    )

    @Test
    fun `interpolates exact KM boundary duration and elevation across step overshoots`() {
        // 0m@0s, 500m@125s (4m/s), 1500m@425s (1000m in 300s -> 3.33m/s), 2250m@650s
        // Wait: 500m -> 1500m crosses 1000m halfway -> 125s + 150s = 275s for Split 1!
        // Elevation climbs linearly 100 -> 120 across 500 -> 1500: +10m in Split 1, +10m in Split 2.
        val points = listOf(
            point(0, tsMs = 0L, distMeters = 0.0, altMeters = 100.0),
            point(1, tsMs = 125_000L, distMeters = 500.0, altMeters = 100.0),
            point(2, tsMs = 425_000L, distMeters = 1_500.0, altMeters = 120.0),
            point(3, tsMs = 650_000L, distMeters = 2_250.0, altMeters = 120.0),
        )

        val splits = SplitCalculator.calculateSplits(points, DistanceUnit.KM, includePartialFinalSplit = true)
        assertEquals(3, splits.size)

        assertEquals(1, splits[0].splitNumber)
        assertEquals(1_000.0, splits[0].distanceMeters, 1e-6)
        assertEquals(275_000L, splits[0].durationMs)
        assertEquals(10.0, splits[0].elevationGainMeters, 1e-6)
        assertNotNull(splits[0].avgGradeAdjustedPaceSecPerKm)

        assertEquals(2, splits[1].splitNumber)
        assertEquals(1_000.0, splits[1].distanceMeters, 1e-6)
        assertEquals(300_000L, splits[1].durationMs)
        assertEquals(10.0, splits[1].elevationGainMeters, 1e-6)

        assertEquals(3, splits[2].splitNumber)
        assertEquals(250.0, splits[2].distanceMeters, 1e-6)
        assertEquals(75_000L, splits[2].durationMs)

        val fullOnly = SplitCalculator.calculateSplits(points, DistanceUnit.KM, includePartialFinalSplit = false)
        assertEquals(2, fullOnly.size)
    }

    @Test
    fun `excludes manual pause segment gaps and auto-paused stationary time from split duration`() {
        val points = listOf(
            point(0, seg = 0, tsMs = 0L, distMeters = 0.0, movingMs = 0L),
            point(1, seg = 0, tsMs = 150_000L, distMeters = 500.0, movingMs = 150_000L),
            // Auto-paused 60s at 500m
            point(2, seg = 0, tsMs = 210_000L, distMeters = 500.0, movingMs = 150_000L, isMoving = false),
            // Manual pause 300s between seg 0 and seg 1
            point(3, seg = 1, tsMs = 510_000L, distMeters = 500.0, movingMs = 150_000L),
            point(4, seg = 1, tsMs = 660_000L, distMeters = 1_000.0, movingMs = 300_000L),
        )

        val splits = SplitCalculator.calculateSplits(points, DistanceUnit.KM)
        assertEquals(1, splits.size)
        assertEquals(1_000.0, splits[0].distanceMeters, 1e-6)
        assertEquals(300_000L, splits[0].durationMs)
    }

    @Test
    fun `computes MILE splits accurately and handles empty input`() {
        assertTrue(SplitCalculator.calculateSplits(emptyList(), DistanceUnit.MILE).isEmpty())

        val points = listOf(
            point(0, tsMs = 0L, distMeters = 0.0),
            point(1, tsMs = 965_606L, distMeters = 3_218.688), // 2.0 miles at ~300 sec/km
        )
        val mileSplits = SplitCalculator.calculateSplits(points, DistanceUnit.MILE)
        assertEquals(2, mileSplits.size)
        assertEquals(1_609.344, mileSplits[0].distanceMeters, 1e-4)
        assertEquals(1_609.344, mileSplits[1].distanceMeters, 1e-4)
        assertEquals(482_803.0, mileSplits[0].durationMs.toDouble(), 2.0)
    }
}
