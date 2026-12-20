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

    @Test
    fun `computeIntervalSplits computes 500m intervals cumulative time pace delta and partial final`() {
        // 0->500m in 120s (240 sec/km = faster than 260 avg -> -20s)
        // 500->1000m in 140s (280 sec/km = slower than 260 avg -> +20s)
        // 1000->1250m in 65s (260 sec/km = equal to 260 avg -> 0s)
        val points = listOf(
            point(0, tsMs = 0L, distMeters = 0.0, altMeters = 100.0),
            point(1, tsMs = 120_000L, distMeters = 500.0, altMeters = 108.0),
            point(2, tsMs = 260_000L, distMeters = 1_000.0, altMeters = 103.0),
            point(3, tsMs = 325_000L, distMeters = 1_250.0, altMeters = 106.0),
        )

        val splits = SplitCalculator.computeIntervalSplits(
            trackPoints = points,
            intervalMeters = 500.0,
            avgPaceSecPerKm = 260.0,
        )
        assertEquals(3, splits.size)

        assertEquals(1, splits[0].intervalIndex)
        assertEquals(0.0, splits[0].startDistanceMeters, 1e-6)
        assertEquals(500.0, splits[0].endDistanceMeters, 1e-6)
        assertEquals(500.0, splits[0].distanceMeters, 1e-6)
        assertEquals(120_000L, splits[0].durationMs)
        assertEquals(120_000L, splits[0].cumulativeDurationMs)
        assertEquals(240.0, splits[0].paceSecPerKm!!, 1e-6)
        assertEquals(-20.0, splits[0].paceDeltaVsAvgSecPerKm!!, 1e-6)
        assertEquals(8.0, splits[0].elevationGainMeters, 1e-6)
        assertEquals(0.0, splits[0].elevationLossMeters, 1e-6)

        assertEquals(2, splits[1].intervalIndex)
        assertEquals(500.0, splits[1].startDistanceMeters, 1e-6)
        assertEquals(1_000.0, splits[1].endDistanceMeters, 1e-6)
        assertEquals(140_000L, splits[1].durationMs)
        assertEquals(260_000L, splits[1].cumulativeDurationMs)
        assertEquals(280.0, splits[1].paceSecPerKm!!, 1e-6)
        assertEquals(20.0, splits[1].paceDeltaVsAvgSecPerKm!!, 1e-6)
        assertEquals(0.0, splits[1].elevationGainMeters, 1e-6)
        assertEquals(5.0, splits[1].elevationLossMeters, 1e-6)

        assertEquals(3, splits[2].intervalIndex)
        assertEquals(1_000.0, splits[2].startDistanceMeters, 1e-6)
        assertEquals(1_250.0, splits[2].endDistanceMeters, 1e-6)
        assertEquals(250.0, splits[2].distanceMeters, 1e-6)
        assertEquals(65_000L, splits[2].durationMs)
        assertEquals(325_000L, splits[2].cumulativeDurationMs)
        assertEquals(260.0, splits[2].paceSecPerKm!!, 1e-6)
        assertEquals(0.0, splits[2].paceDeltaVsAvgSecPerKm!!, 1e-6)
        assertEquals(3.0, splits[2].elevationGainMeters, 1e-6)

        // When avgPace is unavailable/invalid, paceDeltaVsAvgSecPerKm is null
        val noDelta = SplitCalculator.computeIntervalSplits(points, avgPaceSecPerKm = null)
        assertTrue(noDelta.all { it.paceDeltaVsAvgSecPerKm == null })
        val nanDelta = SplitCalculator.computeIntervalSplits(points, avgPaceSecPerKm = Double.NaN)
        assertTrue(nanDelta.all { it.paceDeltaVsAvgSecPerKm == null })
    }

    @Test
    fun `computeIntervalSplits handles sub-500m run pauses and fails closed on invalid inputs`() {
        val shortRun = listOf(
            point(0, seg = 0, tsMs = 0L, distMeters = 0.0, movingMs = 0L),
            point(1, seg = 0, tsMs = 45_000L, distMeters = 150.0, movingMs = 45_000L),
            point(2, seg = 0, tsMs = 105_000L, distMeters = 150.0, movingMs = 45_000L, isMoving = false),
            point(3, seg = 1, tsMs = 305_000L, distMeters = 150.0, movingMs = 45_000L),
            point(4, seg = 1, tsMs = 350_000L, distMeters = 300.0, movingMs = 90_000L),
        )
        val shortSplits = SplitCalculator.computeIntervalSplits(shortRun, 500.0, avgPaceSecPerKm = 300.0)
        assertEquals(1, shortSplits.size)
        assertEquals(300.0, shortSplits[0].distanceMeters, 1e-6)
        assertEquals(90_000L, shortSplits[0].durationMs)
        assertEquals(90_000L, shortSplits[0].cumulativeDurationMs)
        assertEquals(300.0, shortSplits[0].paceSecPerKm!!, 1e-6)

        assertTrue(SplitCalculator.computeIntervalSplits(emptyList()).isEmpty())
        assertTrue(SplitCalculator.computeIntervalSplits(shortRun.take(1)).isEmpty())
        assertTrue(SplitCalculator.computeIntervalSplits(shortRun, intervalMeters = 0.0).isEmpty())
        assertTrue(SplitCalculator.computeIntervalSplits(shortRun, intervalMeters = -500.0).isEmpty())
        assertTrue(SplitCalculator.computeIntervalSplits(shortRun, intervalMeters = Double.NaN).isEmpty())
        assertTrue(SplitCalculator.computeIntervalSplits(shortRun, intervalMeters = Double.POSITIVE_INFINITY).isEmpty())
        assertTrue(SplitCalculator.computeIntervalSplits(shortRun, intervalMeters = 1e-9).isEmpty())

        val nanPoints = listOf(
            point(0, tsMs = 0L, distMeters = 0.0),
            point(1, tsMs = 10_000L, distMeters = Double.NaN),
            point(2, tsMs = 20_000L, distMeters = Double.POSITIVE_INFINITY),
        )
        assertTrue(SplitCalculator.computeIntervalSplits(nanPoints).isEmpty())
    }
}
