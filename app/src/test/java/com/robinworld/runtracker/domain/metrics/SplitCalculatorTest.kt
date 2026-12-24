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
        assertEquals(false, splits[0].isPartial)

        assertEquals(2, splits[1].intervalIndex)
        assertEquals(500.0, splits[1].startDistanceMeters, 1e-6)
        assertEquals(1_000.0, splits[1].endDistanceMeters, 1e-6)
        assertEquals(140_000L, splits[1].durationMs)
        assertEquals(260_000L, splits[1].cumulativeDurationMs)
        assertEquals(280.0, splits[1].paceSecPerKm!!, 1e-6)
        assertEquals(20.0, splits[1].paceDeltaVsAvgSecPerKm!!, 1e-6)
        assertEquals(0.0, splits[1].elevationGainMeters, 1e-6)
        assertEquals(5.0, splits[1].elevationLossMeters, 1e-6)
        assertEquals(false, splits[1].isPartial)

        assertEquals(3, splits[2].intervalIndex)
        assertEquals(1_000.0, splits[2].startDistanceMeters, 1e-6)
        assertEquals(1_250.0, splits[2].endDistanceMeters, 1e-6)
        assertEquals(250.0, splits[2].distanceMeters, 1e-6)
        assertEquals(65_000L, splits[2].durationMs)
        assertEquals(325_000L, splits[2].cumulativeDurationMs)
        assertEquals(260.0, splits[2].paceSecPerKm!!, 1e-6)
        assertEquals(0.0, splits[2].paceDeltaVsAvgSecPerKm!!, 1e-6)
        assertEquals(3.0, splits[2].elevationGainMeters, 1e-6)
        assertEquals(true, splits[2].isPartial)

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
        assertEquals(true, shortSplits[0].isPartial)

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

    @Test
    fun `computeIntervalSplits drops ghost trailing partial splits under 25m or 1000ms and folds time and elevation`() {
        // 1503m run: trailing 3m / 500ms fragment with +1.5m gain and +0.5m loss
        val tinyDistPoints = listOf(
            point(0, tsMs = 0L, distMeters = 0.0, altMeters = 100.0),
            point(1, tsMs = 125_000L, distMeters = 500.0, altMeters = 102.0),
            point(2, tsMs = 250_000L, distMeters = 1_000.0, altMeters = 102.0),
            point(3, tsMs = 375_000L, distMeters = 1_500.0, altMeters = 105.0),
            point(4, tsMs = 375_400L, distMeters = 1_502.0, altMeters = 106.5),
            point(5, tsMs = 375_500L, distMeters = 1_503.0, altMeters = 106.0),
        )
        val folded = SplitCalculator.computeIntervalSplits(
            trackPoints = tinyDistPoints,
            intervalMeters = 500.0,
            avgPaceSecPerKm = 250.0,
        )
        assertEquals(3, folded.size)
        val last = folded.last()
        assertEquals(3, last.intervalIndex)
        assertEquals(500.0, last.distanceMeters, 1e-6)
        assertEquals(1_500.0, last.endDistanceMeters, 1e-6)
        assertEquals(false, last.isPartial)
        assertEquals(125_500L, last.durationMs)
        assertEquals(375_500L, last.cumulativeDurationMs)
        assertEquals(251.0, last.paceSecPerKm!!, 1e-6)
        assertEquals(1.0, last.paceDeltaVsAvgSecPerKm!!, 1e-6)
        assertEquals(4.5, last.elevationGainMeters, 1e-6)
        assertEquals(0.5, last.elevationLossMeters, 1e-6)

        // Trailing 1500.02m / 0ms is dropped cleanly without duplicate 1.5k row
        val zeroMsTinyPoints = listOf(
            point(0, tsMs = 0L, distMeters = 0.0),
            point(1, tsMs = 125_000L, distMeters = 500.0),
            point(2, tsMs = 250_000L, distMeters = 1_000.0),
            point(3, tsMs = 375_000L, distMeters = 1_500.0),
            point(4, tsMs = 375_000L, distMeters = 1_500.02),
        )
        val zeroMsTiny = SplitCalculator.computeIntervalSplits(zeroMsTinyPoints, avgPaceSecPerKm = 250.0)
        assertEquals(3, zeroMsTiny.size)
        assertEquals(1_500.0, zeroMsTiny.last().endDistanceMeters, 1e-6)
        assertEquals(false, zeroMsTiny.last().isPartial)
        assertEquals(375_000L, zeroMsTiny.last().cumulativeDurationMs)

        // Trailing exactly 25.0m with 999ms (< 1000ms) is dropped and folded
        val exactDistShortTimePoints = listOf(
            point(0, tsMs = 0L, distMeters = 0.0),
            point(1, tsMs = 125_000L, distMeters = 500.0),
            point(2, tsMs = 250_000L, distMeters = 1_000.0),
            point(3, tsMs = 375_000L, distMeters = 1_500.0),
            point(4, tsMs = 375_999L, distMeters = 1_525.0),
        )
        val exactDistShortTime = SplitCalculator.computeIntervalSplits(exactDistShortTimePoints, avgPaceSecPerKm = 250.0)
        assertEquals(3, exactDistShortTime.size)
        assertEquals(1_500.0, exactDistShortTime.last().endDistanceMeters, 1e-6)
        assertEquals(125_999L, exactDistShortTime.last().durationMs)
        assertEquals(375_999L, exactDistShortTime.last().cumulativeDurationMs)

        // Trailing 24.9m / 6000ms (distance < 25m) is dropped and folded
        val under25mPoints = listOf(
            point(0, tsMs = 0L, distMeters = 0.0, altMeters = 100.0),
            point(1, tsMs = 125_000L, distMeters = 500.0, altMeters = 100.0),
            point(2, tsMs = 131_000L, distMeters = 524.9, altMeters = 98.0),
        )
        val under25m = SplitCalculator.computeIntervalSplits(under25mPoints, avgPaceSecPerKm = 250.0)
        assertEquals(1, under25m.size)
        assertEquals(500.0, under25m[0].endDistanceMeters, 1e-6)
        assertEquals(131_000L, under25m[0].durationMs)
        assertEquals(2.0, under25m[0].elevationLossMeters, 1e-6)
        assertEquals(262.0, under25m[0].paceSecPerKm!!, 1e-6)

        // Trailing 40m / 500ms (duration < 1000ms) is dropped and folded
        val under1sPoints = listOf(
            point(0, tsMs = 0L, distMeters = 0.0, altMeters = 100.0),
            point(1, tsMs = 125_000L, distMeters = 500.0, altMeters = 100.0),
            point(2, tsMs = 125_500L, distMeters = 540.0, altMeters = 103.0),
        )
        val under1s = SplitCalculator.computeIntervalSplits(under1sPoints, avgPaceSecPerKm = 250.0)
        assertEquals(1, under1s.size)
        assertEquals(500.0, under1s[0].endDistanceMeters, 1e-6)
        assertEquals(125_500L, under1s[0].durationMs)
        assertEquals(3.0, under1s[0].elevationGainMeters, 1e-6)

        // Trailing exactly 25.0m / 1000ms IS kept as partial row
        val exactThresholdPoints = listOf(
            point(0, tsMs = 0L, distMeters = 0.0),
            point(1, tsMs = 125_000L, distMeters = 500.0),
            point(2, tsMs = 126_000L, distMeters = 525.0),
        )
        val kept = SplitCalculator.computeIntervalSplits(exactThresholdPoints, avgPaceSecPerKm = 250.0)
        assertEquals(2, kept.size)
        assertEquals(false, kept[0].isPartial)
        assertEquals(true, kept[1].isPartial)
        assertEquals(525.0, kept[1].endDistanceMeters, 1e-6)
        assertEquals(1_000L, kept[1].durationMs)

        // Entire run < 25m or < 1000ms returns emptyList
        val tinyRunDist = listOf(
            point(0, tsMs = 0L, distMeters = 0.0),
            point(1, tsMs = 5_000L, distMeters = 20.0),
        )
        assertTrue(SplitCalculator.computeIntervalSplits(tinyRunDist).isEmpty())

        val tinyRunTime = listOf(
            point(0, tsMs = 0L, distMeters = 0.0),
            point(1, tsMs = 500L, distMeters = 100.0),
        )
        assertTrue(SplitCalculator.computeIntervalSplits(tinyRunTime).isEmpty())

        // Full splits smaller than 25m (custom intervalMeters = 10m) are never dropped as ghost rows
        val microIntervalPoints = listOf(
            point(0, tsMs = 0L, distMeters = 0.0),
            point(1, tsMs = 10_000L, distMeters = 20.0),
        )
        val microSplits = SplitCalculator.computeIntervalSplits(microIntervalPoints, intervalMeters = 10.0)
        assertEquals(2, microSplits.size)
        assertTrue(microSplits.none { it.isPartial })

        // calculateSplits (1 km) remains backward-compatible with partial splits
        val kmTinyTail = listOf(
            point(0, tsMs = 0L, distMeters = 0.0),
            point(1, tsMs = 250_000L, distMeters = 1_000.0),
            point(2, tsMs = 250_500L, distMeters = 1_002.0),
        )
        val kmSplits = SplitCalculator.calculateSplits(kmTinyTail, DistanceUnit.KM)
        assertEquals(2, kmSplits.size)
        assertEquals(2.0, kmSplits[1].distanceMeters, 1e-6)
    }

    @Test
    fun `computeIntervalSplits reconciles positive totalMovingTimeMs leftover into final row and fails closed`() {
        val points = listOf(
            point(0, tsMs = 0L, distMeters = 0.0),
            point(1, tsMs = 120_000L, distMeters = 500.0),
            point(2, tsMs = 245_000L, distMeters = 1_000.0),
            point(3, tsMs = 245_400L, distMeters = 1_002.0), // ghost fragment folded (+400ms)
        )

        // Ghost fold yields 245_400ms; totalMovingTimeMs = 250_000ms adds +4_600ms leftover -> 130_000ms final split
        val reconciled = SplitCalculator.computeIntervalSplits(
            trackPoints = points,
            intervalMeters = 500.0,
            avgPaceSecPerKm = 250.0,
            totalMovingTimeMs = 250_000L,
        )
        assertEquals(2, reconciled.size)
        assertEquals(120_000L, reconciled[0].durationMs)
        assertEquals(130_000L, reconciled[1].durationMs)
        assertEquals(250_000L, reconciled[1].cumulativeDurationMs)
        assertEquals(1_000.0, reconciled[1].endDistanceMeters, 1e-6)
        assertEquals(false, reconciled[1].isPartial)
        assertEquals(260.0, reconciled[1].paceSecPerKm!!, 1e-6)
        assertEquals(10.0, reconciled[1].paceDeltaVsAvgSecPerKm!!, 1e-6)

        // Smaller, zero, negative, or null totalMovingTimeMs never subtract time
        listOf(240_000L, 0L, -5_000L, null).forEach { invalidOrSmaller ->
            val unchanged = SplitCalculator.computeIntervalSplits(
                trackPoints = points,
                intervalMeters = 500.0,
                avgPaceSecPerKm = 250.0,
                totalMovingTimeMs = invalidOrSmaller,
            )
            assertEquals(2, unchanged.size)
            assertEquals(125_400L, unchanged[1].durationMs)
            assertEquals(245_400L, unchanged[1].cumulativeDurationMs)
        }

        // Exact delta zero after reconciliation normalizes to +0.0, and null avgPace keeps null delta
        val zeroDelta = SplitCalculator.computeIntervalSplits(
            trackPoints = points,
            intervalMeters = 500.0,
            avgPaceSecPerKm = 260.0,
            totalMovingTimeMs = 250_000L,
        )
        assertEquals(0.0, zeroDelta[1].paceDeltaVsAvgSecPerKm!!, 0.0)
        assertEquals(0.0.toBits(), zeroDelta[1].paceDeltaVsAvgSecPerKm!!.toBits())

        val nullAvg = SplitCalculator.computeIntervalSplits(
            trackPoints = points,
            intervalMeters = 500.0,
            avgPaceSecPerKm = null,
            totalMovingTimeMs = 250_000L,
        )
        assertTrue(nullAvg.all { it.paceDeltaVsAvgSecPerKm == null })

        // Exact match leaves rows unchanged
        val exactMatch = SplitCalculator.computeIntervalSplits(
            trackPoints = points,
            intervalMeters = 500.0,
            avgPaceSecPerKm = 250.0,
            totalMovingTimeMs = 245_400L,
        )
        assertEquals(125_400L, exactMatch[1].durationMs)
        assertEquals(245_400L, exactMatch[1].cumulativeDurationMs)

        // Partial final row (1650m) reconciles positive leftover moving time accurately
        val partialPoints = listOf(
            point(0, tsMs = 0L, distMeters = 0.0),
            point(1, tsMs = 125_000L, distMeters = 500.0),
            point(2, tsMs = 250_000L, distMeters = 1_000.0),
            point(3, tsMs = 375_000L, distMeters = 1_500.0),
            point(4, tsMs = 412_500L, distMeters = 1_650.0),
        )
        val partialReconciled = SplitCalculator.computeIntervalSplits(
            trackPoints = partialPoints,
            intervalMeters = 500.0,
            avgPaceSecPerKm = 250.0,
            totalMovingTimeMs = 415_000L,
        )
        assertEquals(4, partialReconciled.size)
        val partialLast = partialReconciled.last()
        assertEquals(true, partialLast.isPartial)
        assertEquals(1_650.0, partialLast.endDistanceMeters, 1e-6)
        assertEquals(150.0, partialLast.distanceMeters, 1e-6)
        assertEquals(40_000L, partialLast.durationMs)
        assertEquals(415_000L, partialLast.cumulativeDurationMs)
        assertEquals(266.6666666667, partialLast.paceSecPerKm!!, 1e-6)
        assertEquals(16.6666666667, partialLast.paceDeltaVsAvgSecPerKm!!, 1e-6)

        // totalMovingTimeMs = Long.MAX_VALUE never overflows reconciliation
        val maxTime = SplitCalculator.computeIntervalSplits(
            trackPoints = points,
            intervalMeters = 500.0,
            avgPaceSecPerKm = 250.0,
            totalMovingTimeMs = Long.MAX_VALUE,
        )
        assertEquals(Long.MAX_VALUE, maxTime.last().cumulativeDurationMs)
        assertEquals(Long.MAX_VALUE - 120_000L, maxTime.last().durationMs)
        assertTrue(maxTime.last().paceSecPerKm!!.isFinite() && maxTime.last().paceSecPerKm!! > 0.0)
    }

    @Test
    fun `computeIntervalSplits saturates Long overflow on ghost fold and cumulative duration and handles pause tail`() {
        // Non-monotonic movingTimeMs provoking Long.MAX_VALUE + 500L during ghost fold
        val overflowFoldPoints = listOf(
            point(0, tsMs = 0L, distMeters = 0.0, movingMs = 0L),
            point(1, tsMs = 100L, distMeters = 500.0, movingMs = Long.MAX_VALUE - 100L),
            point(2, tsMs = 200L, distMeters = 500.0, movingMs = 0L),
            point(3, tsMs = 300L, distMeters = 502.0, movingMs = 500L),
        )
        val overflowFold = SplitCalculator.computeIntervalSplits(
            trackPoints = overflowFoldPoints,
            intervalMeters = 500.0,
            avgPaceSecPerKm = 250.0,
            totalMovingTimeMs = Long.MAX_VALUE,
        )
        assertEquals(1, overflowFold.size)
        assertEquals(Long.MAX_VALUE, overflowFold[0].durationMs)
        assertEquals(Long.MAX_VALUE, overflowFold[0].cumulativeDurationMs)
        assertTrue(overflowFold[0].paceSecPerKm!!.isFinite() && overflowFold[0].paceSecPerKm!! > 0.0)

        // Cumulative overflow across two full splits saturates cleanly without wrapping negative
        val overflowCumPoints = listOf(
            point(0, tsMs = 0L, distMeters = 0.0, movingMs = 0L),
            point(1, tsMs = 100L, distMeters = 500.0, movingMs = Long.MAX_VALUE - 100L),
            point(2, tsMs = 200L, distMeters = 500.0, movingMs = 0L),
            point(3, tsMs = 700L, distMeters = 1_000.0, movingMs = 500L),
        )
        val overflowCum = SplitCalculator.computeIntervalSplits(
            trackPoints = overflowCumPoints,
            intervalMeters = 500.0,
            avgPaceSecPerKm = 250.0,
            totalMovingTimeMs = Long.MAX_VALUE,
        )
        assertEquals(2, overflowCum.size)
        assertEquals(Long.MAX_VALUE, overflowCum[1].cumulativeDurationMs)
        assertEquals(500L, overflowCum[1].durationMs)

        // Pause boundary followed by tiny trailing fragment excludes pause gap and folds fragment time + elevation
        val pauseTailPoints = listOf(
            point(0, seg = 0, tsMs = 0L, distMeters = 0.0, movingMs = 0L, altMeters = 100.0),
            point(1, seg = 0, tsMs = 125_000L, distMeters = 500.0, movingMs = 125_000L, altMeters = 102.0),
            point(2, seg = 0, tsMs = 250_000L, distMeters = 1_000.0, movingMs = 250_000L, altMeters = 104.0),
            point(3, seg = 0, tsMs = 375_000L, distMeters = 1_500.0, movingMs = 375_000L, altMeters = 105.0),
            // 60s manual pause
            point(4, seg = 1, tsMs = 435_000L, distMeters = 1_500.0, movingMs = 375_000L, altMeters = 105.0),
            point(5, seg = 1, tsMs = 438_000L, distMeters = 1_518.0, movingMs = 378_000L, altMeters = 106.5),
            point(6, seg = 1, tsMs = 439_000L, distMeters = 1_520.0, movingMs = 379_000L, altMeters = 106.0),
        )
        val pauseTail = SplitCalculator.computeIntervalSplits(
            trackPoints = pauseTailPoints,
            intervalMeters = 500.0,
            avgPaceSecPerKm = 250.0,
            totalMovingTimeMs = 379_500L,
        )
        assertEquals(3, pauseTail.size)
        assertEquals(1_500.0, pauseTail.last().endDistanceMeters, 1e-6)
        assertEquals(false, pauseTail.last().isPartial)
        assertEquals(129_500L, pauseTail.last().durationMs)
        assertEquals(379_500L, pauseTail.last().cumulativeDurationMs)
        assertEquals(2.5, pauseTail.last().elevationGainMeters, 1e-6)
        assertEquals(0.5, pauseTail.last().elevationLossMeters, 1e-6)
    }
}
