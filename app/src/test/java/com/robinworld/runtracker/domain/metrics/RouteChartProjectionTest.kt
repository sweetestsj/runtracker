package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.data.prefs.DistanceUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteChartProjectionTest {

    @Test
    fun `projectRoute preserves segmentIndex breaks handles non-finite speeds and classifies pace zones`() {
        // Threshold pace = 300 sec/km -> threshold speed = 1000 / 300 = 3.3333 m/s
        val points = listOf(
            TrackPointSample(
                sequenceIndex = 0,
                segmentIndex = 0,
                timestampMs = 1_000L,
                latitude = 37.7700,
                longitude = -122.4200,
                speedMps = 2.0f, // Z1 (<76% V_th)
                cumulativeDistanceMeters = 0.0,
            ),
            TrackPointSample(
                sequenceIndex = 1,
                segmentIndex = 0,
                timestampMs = 11_000L,
                latitude = 37.7702,
                longitude = -122.4200,
                speedMps = Float.NaN, // fallback to ds/dt = 20m / 10s = 2.0 m/s -> Z1
                cumulativeDistanceMeters = 20.0,
            ),
            // Invalid coordinate point ignored safely
            TrackPointSample(
                sequenceIndex = 2,
                segmentIndex = 0,
                timestampMs = 15_000L,
                latitude = 95.0,
                longitude = -122.4200,
                speedMps = 3.0f,
                cumulativeDistanceMeters = 30.0,
            ),
            // Pause break to segmentIndex = 1 (must NOT bridge from index 1 to index 3)
            TrackPointSample(
                sequenceIndex = 3,
                segmentIndex = 1,
                timestampMs = 60_000L,
                latitude = 37.7800,
                longitude = -122.4100,
                speedMps = 3.4f,
                cumulativeDistanceMeters = 20.0,
            ),
            TrackPointSample(
                sequenceIndex = 4,
                segmentIndex = 1,
                timestampMs = 70_000L,
                latitude = 37.7804,
                longitude = -122.4100,
                speedMps = 3.8f, // > 103% of 3.3333 -> Z5
                cumulativeDistanceMeters = 58.0,
            ),
        )

        val projected = RouteChartProjection.projectRoute(
            points = points,
            thresholdPaceSecPerKm = 300.0,
        )

        assertEquals(2, projected.segments.size)
        assertEquals(0, projected.segments[0].segmentIndex)
        assertEquals(1, projected.segments[1].segmentIndex)
        assertEquals(PaceZone.Z1_RECOVERY, projected.segments[0].paceZone)
        assertEquals(PaceZone.Z5_INTERVAL, projected.segments[1].paceZone)
        assertEquals(4, projected.routePoints.size)
    }

    @Test
    fun `projectRoute clamps PR highlight range and fails closed on inverted or disjoint ranges`() {
        val points = (0..4).map { idx ->
            TrackPointSample(
                sequenceIndex = idx,
                segmentIndex = 0,
                timestampMs = 1_000L + idx * 10_000L,
                latitude = 37.77 + idx * 0.001,
                longitude = -122.42,
                speedMps = 3.2f,
                cumulativeDistanceMeters = idx * 32.0,
            )
        }

        // Exact subrange 1..3 highlights segments (1->2) and (2->3)
        val exact = RouteChartProjection.projectRoute(
            points = points,
            thresholdPaceSecPerKm = 300.0,
            selectedPrRange = PrPointRange(1, 3),
        )
        assertEquals(listOf(false, true, true, false), exact.segments.map { it.isPrHighlighted })
        assertEquals(3, exact.highlightedPoints.size)

        // Out-of-bounds partial range -2..2 clamps safely to 0..2
        val clamped = RouteChartProjection.projectRoute(
            points = points,
            thresholdPaceSecPerKm = 300.0,
            selectedPrRange = PrPointRange(-2, 2),
        )
        assertEquals(listOf(true, true, false, false), clamped.segments.map { it.isPrHighlighted })

        // Disjoint range 10..20 and inverted range 4..1 fail closed with zero highlights
        val disjoint = RouteChartProjection.projectRoute(
            points = points,
            thresholdPaceSecPerKm = 300.0,
            selectedPrRange = PrPointRange(10, 20),
        )
        assertTrue(disjoint.segments.none { it.isPrHighlighted })
        assertTrue(disjoint.highlightedPoints.isEmpty())

        val inverted = RouteChartProjection.projectRoute(
            points = points,
            thresholdPaceSecPerKm = 300.0,
            selectedPrRange = PrPointRange(4, 1),
        )
        assertTrue(inverted.segments.none { it.isPrHighlighted })
        assertTrue(inverted.highlightedPoints.isEmpty())
    }

    @Test
    fun `buildChartSeries downsamples deterministically and sampleAtFraction fails closed on empty NaN or out-of-bounds`() {
        val emptySeries = RouteChartProjection.buildChartSeries(emptyList())
        assertFalse(emptySeries.hasAnyChartData)
        assertNull(emptySeries.sampleAtFraction(0.5f))

        // 500 points downsampled to 50 maxSamples
        val manyPoints = (0 until 500).map { i ->
            TrackPointSample(
                sequenceIndex = i,
                segmentIndex = 0,
                timestampMs = i * 1_000L,
                latitude = 37.77 + i * 0.0001,
                longitude = -122.42,
                altitudeMeters = 100.0 + i * 0.5,
                speedMps = 4.0f, // 250 sec/km
                cumulativeDistanceMeters = i * 4.0,
            )
        }
        val series = RouteChartProjection.buildChartSeries(manyPoints, maxSamples = 50)
        assertEquals(50, series.elevationSamples.size)
        assertEquals(50, series.paceSamples.size)
        assertEquals(0.0, series.elevationSamples.first().distanceMeters, 0.001)
        assertEquals(1996.0, series.elevationSamples.last().distanceMeters, 0.001)

        // Exact midpoint scrub
        val mid = series.sampleAtFraction(0.5f)
        assertNotNull(mid)
        assertEquals(998.0, mid!!.distanceMeters, 0.5)
        assertEquals(224.75, mid.elevationMeters!!, 1.0)
        assertEquals(250.0, mid.paceSecPerKm!!, 0.5)
        assertEquals(249_500L, mid.timestampMs)

        // Boundary fractions 0f and 1f succeed
        assertNotNull(series.sampleAtFraction(0f))
        assertNotNull(series.sampleAtFraction(1f))

        // Fail closed on NaN, Infinity, negative, and > 1f
        assertNull(series.sampleAtFraction(Float.NaN))
        assertNull(series.sampleAtFraction(Float.POSITIVE_INFINITY))
        assertNull(series.sampleAtFraction(Float.NEGATIVE_INFINITY))
        assertNull(series.sampleAtFraction(-0.01f))
        assertNull(series.sampleAtFraction(1.01f))
    }

    @Test
    fun `prepareSplits uses matching stored splits and recomputes via SplitCalculator when unit differs or splits absent`() {
        val storedKmOnly = listOf(
            SplitInput(
                unitType = DistanceUnit.KM,
                splitNumber = 1,
                distanceMeters = 1_000.0,
                durationMs = 240_000L, // 4:00 /km
                elevationGainMeters = 12.0,
                elevationLossMeters = 5.0,
                avgGradeAdjustedPaceSecPerKm = 235.0,
            ),
            SplitInput(
                unitType = DistanceUnit.KM,
                splitNumber = 2,
                distanceMeters = 609.344,
                durationMs = 182_803L, // ~5:00 /km
                elevationGainMeters = 4.0,
                elevationLossMeters = 6.0,
                avgGradeAdjustedPaceSecPerKm = 295.0,
            ),
        )

        val track = listOf(
            TrackPointSample(0, 0, 0L, 37.7700, -122.4200, 10.0, 4.0f, 0.0, true),
            TrackPointSample(1, 0, 250_000L, 37.7790, -122.4200, 20.0, 4.0f, 1_000.0, true),
            TrackPointSample(2, 0, 422_803L, 37.7850, -122.4200, 18.0, 3.52f, 1_609.344, true),
        )

        val kmDisplay = RouteChartProjection.prepareSplits(
            storedSplits = storedKmOnly,
            trackPoints = track,
            activeUnit = DistanceUnit.KM,
        )
        assertEquals(2, kmDisplay.size)
        assertEquals(240.0, kmDisplay[0].paceSecPerKm!!, 0.01)
        assertEquals(1.0f, kmDisplay[0].paceRatioToFastest, 0.001f)
        assertTrue(kmDisplay[1].paceRatioToFastest < 1.0f)

        // Switching to MILE when only KM splits were stored recomputes 1 full mile split from trackPoints!
        val mileDisplay = RouteChartProjection.prepareSplits(
            storedSplits = storedKmOnly,
            trackPoints = track,
            activeUnit = DistanceUnit.MILE,
        )
        assertEquals(1, mileDisplay.size)
        assertEquals(DistanceUnit.MILE, mileDisplay[0].unitType)
        assertEquals(1_609.344, mileDisplay[0].distanceMeters, 0.01)
        assertEquals(422_803L, mileDisplay[0].durationMs)

        // Empty stored + empty track fails closed
        assertTrue(
            RouteChartProjection.prepareSplits(emptyList(), emptyList(), DistanceUnit.KM).isEmpty(),
        )
    }

    @Test
    fun `computePaceZoneBreakdown sums cleanly to 100 percent and 0 percent on empty`() {
        val emptyZones = RouteChartProjection.computePaceZoneBreakdown(emptyList(), 300.0)
        assertEquals(5, emptyZones.size)
        assertEquals(0, emptyZones.sumOf { it.percentage })

        // 3 equal 10s segments in 3 different zones -> largest-remainder gives 34 + 33 + 33 = 100%
        val points = listOf(
            TrackPointSample(0, 0, 0L, 37.770, -122.420, 10.0, 2.0f, 0.0, true),
            TrackPointSample(1, 0, 10_000L, 37.771, -122.420, 10.0, 2.0f, 20.0, true), // Z1 (2.0 m/s)
            TrackPointSample(2, 0, 20_000L, 37.772, -122.420, 10.0, 2.7f, 47.0, true), // Z2 (2.7 m/s)
            TrackPointSample(3, 0, 30_000L, 37.773, -122.420, 10.0, 3.8f, 85.0, true), // Z5 (3.8 m/s)
            // Pause break to segmentIndex = 1 must not add paused gap duration
            TrackPointSample(4, 1, 90_000L, 37.774, -122.420, 10.0, 0.0f, 85.0, false),
        )
        val breakdown = RouteChartProjection.computePaceZoneBreakdown(points, thresholdPaceSecPerKm = 300.0)
        assertEquals(5, breakdown.size)
        assertEquals(100, breakdown.sumOf { it.percentage })
        assertEquals(30_000L, breakdown.sumOf { it.durationMs })
        assertEquals(10_000L, breakdown.first { it.zone == PaceZone.Z1_RECOVERY }.durationMs)
        assertEquals(10_000L, breakdown.first { it.zone == PaceZone.Z2_EASY }.durationMs)
        assertEquals(10_000L, breakdown.first { it.zone == PaceZone.Z5_INTERVAL }.durationMs)
    }

    @Test
    fun `edge cases 0 1 2 point tracks stationary speeds PR across segment break flat chart and invalid threshold pace`() {
        // 0-point and 1-point tracks fail closed without segments
        assertTrue(RouteChartProjection.projectRoute(emptyList(), 300.0).segments.isEmpty())
        val singlePoint = listOf(
            TrackPointSample(0, 0, 1_000L, 37.77, -122.42, altitudeMeters = 50.0, speedMps = 0f, cumulativeDistanceMeters = 0.0, isMoving = false),
        )
        val projectedSingle = RouteChartProjection.projectRoute(singlePoint, 300.0)
        assertTrue(projectedSingle.segments.isEmpty())
        assertEquals(1, projectedSingle.routePoints.size)

        // 1-sample flat zero-distance chart series samples cleanly at 0..1 and fails closed outside
        val singleSeries = RouteChartProjection.buildChartSeries(singlePoint)
        assertTrue(singleSeries.hasAnyChartData)
        assertEquals(1, singleSeries.elevationSamples.size)
        assertTrue(singleSeries.paceSamples.isEmpty())
        assertEquals(50.0, singleSeries.sampleAtFraction(0.5f)!!.elevationMeters!!, 0.001)
        assertNull(singleSeries.sampleAtFraction(0.5f)!!.paceSecPerKm)
        assertNull(singleSeries.sampleAtFraction(-0.1f))
        assertNull(singleSeries.sampleAtFraction(1.1f))

        // 2-point stationary/non-finite speed track + PR spanning segmentIndex break
        val stationaryTwo = listOf(
            TrackPointSample(0, 0, 1_000L, 37.770, -122.420, altitudeMeters = 100.0, speedMps = null, cumulativeDistanceMeters = 0.0, isMoving = false),
            TrackPointSample(1, 0, 2_000L, 37.770, -122.420, altitudeMeters = 100.0, speedMps = Float.POSITIVE_INFINITY, cumulativeDistanceMeters = 0.0, isMoving = false),
        )
        val stationaryProjected = RouteChartProjection.projectRoute(stationaryTwo, 300.0)
        assertEquals(1, stationaryProjected.segments.size)
        assertEquals(0.0, stationaryProjected.segments.single().speedMps, 0.001)
        val flatZeroSpanSeries = RouteChartProjection.buildChartSeries(stationaryTwo)
        assertEquals(100.0, flatZeroSpanSeries.sampleAtFraction(0.25f)!!.elevationMeters!!, 0.001)
        assertTrue(flatZeroSpanSeries.paceSamples.isEmpty())

        // PR highlight spanning a segmentIndex break preserves both segments separately
        val multiSegment = listOf(
            TrackPointSample(0, 0, 0L, 37.770, -122.420, speedMps = 3.5f, cumulativeDistanceMeters = 0.0, isMoving = true),
            TrackPointSample(1, 0, 10_000L, 37.771, -122.420, speedMps = 3.5f, cumulativeDistanceMeters = 35.0, isMoving = true),
            TrackPointSample(2, 1, 50_000L, 37.775, -122.415, speedMps = 3.5f, cumulativeDistanceMeters = 35.0, isMoving = true),
            TrackPointSample(3, 1, 60_000L, 37.776, -122.415, speedMps = 3.5f, cumulativeDistanceMeters = 70.0, isMoving = true),
        )
        val prMultiSeg = RouteChartProjection.projectRoute(
            points = multiSegment,
            thresholdPaceSecPerKm = 300.0,
            selectedPrRange = PrPointRange(0, 3),
        )
        assertEquals(2, prMultiSeg.segments.size)
        assertTrue(prMultiSeg.segments.all { it.isPrHighlighted })
        assertEquals(listOf(0, 0, 1, 1), prMultiSeg.highlightedPoints.map { it.segmentIndex })

        // Invalid thresholdPaceSecPerKm (<= 0, NaN, Infinity) falls back cleanly and sums to 100%
        listOf(0.0, -250.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { badThreshold ->
            val breakdown = RouteChartProjection.computePaceZoneBreakdown(multiSegment, badThreshold)
            assertEquals(100, breakdown.sumOf { it.percentage })
            assertEquals(20_000L, breakdown.sumOf { it.durationMs })
        }
    }
}
