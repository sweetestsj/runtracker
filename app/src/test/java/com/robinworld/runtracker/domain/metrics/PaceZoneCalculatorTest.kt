package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class PaceZoneCalculatorTest {

    @Test
    fun `classifies speeds accurately across all Z1-Z5 threshold boundaries`() {
        // Threshold 250 sec/km => V_th = 4.0 m/s
        val thresholdPace = 250.0
        assertEquals(4.0, PaceZoneCalculator.thresholdSpeedMps(thresholdPace), 1e-9)

        assertEquals(PaceZone.Z1_RECOVERY, PaceZoneCalculator.classifySpeed(3.03, thresholdPace)) // 75.75%
        assertEquals(PaceZone.Z2_EASY, PaceZoneCalculator.classifySpeed(3.04, thresholdPace)) // 76.0%
        assertEquals(PaceZone.Z2_EASY, PaceZoneCalculator.classifySpeed(3.47, thresholdPace)) // 86.75%
        assertEquals(PaceZone.Z3_TEMPO, PaceZoneCalculator.classifySpeed(3.48, thresholdPace)) // 87.0%
        assertEquals(PaceZone.Z3_TEMPO, PaceZoneCalculator.classifySpeed(3.79, thresholdPace)) // 94.75%
        assertEquals(PaceZone.Z4_THRESHOLD, PaceZoneCalculator.classifySpeed(3.80, thresholdPace)) // 95.0%
        assertEquals(PaceZone.Z4_THRESHOLD, PaceZoneCalculator.classifySpeed(4.12, thresholdPace)) // 103.0%
        assertEquals(PaceZone.Z5_INTERVAL, PaceZoneCalculator.classifySpeed(4.13, thresholdPace)) // 103.25%

        // Fail-closed invalid inputs
        assertEquals(PaceZone.Z1_RECOVERY, PaceZoneCalculator.classifySpeed(Double.NaN, thresholdPace))
        assertEquals(PaceZone.Z1_RECOVERY, PaceZoneCalculator.classifySpeed(-2.0, thresholdPace))
        assertEquals(PaceZone.Z2_EASY, PaceZoneCalculator.classifyPace(360.0, 0.0)) // fallback 300s/km -> 2.778/3.333 = 83.3%
    }

    @Test
    fun `computes time-in-zone breakdown excluding pauses and auto-pauses`() {
        val thresholdPace = 250.0 // V_th = 4.0 m/s
        val points = listOf(
            FilteredTrackPoint(0, 0, 0L, 37.0, -122.0, null, 5f, 2.5f, 0.0, 0L, 0L, true, null),
            // 10s @ 2.5 m/s (62.5% -> Z1)
            FilteredTrackPoint(1, 0, 10_000L, 37.0, -122.0, null, 5f, 2.5f, 25.0, 10_000L, 10_000L, true, null),
            // 20s @ 3.2 m/s (80% -> Z2)
            FilteredTrackPoint(2, 0, 30_000L, 37.0, -122.0, null, 5f, 3.2f, 89.0, 30_000L, 30_000L, true, null),
            // Auto-paused 30s (must not count!)
            FilteredTrackPoint(3, 0, 60_000L, 37.0, -122.0, null, 5f, 0f, 89.0, 30_000L, 60_000L, false, null),
            // Pause segment jump 60s -> 120s (must not count!)
            FilteredTrackPoint(4, 1, 120_000L, 37.0, -122.0, null, 5f, 0f, 89.0, 30_000L, 120_000L, true, null),
            // 15s @ 4.0 m/s (100% -> Z4)
            FilteredTrackPoint(5, 1, 135_000L, 37.0, -122.0, null, 5f, 4.0f, 149.0, 45_000L, 135_000L, true, null),
            // 10s @ 4.5 m/s (112.5% -> Z5)
            FilteredTrackPoint(6, 1, 145_000L, 37.0, -122.0, null, 5f, 4.5f, 194.0, 55_000L, 145_000L, true, null),
        )

        val zones = PaceZoneCalculator.computeTimeInZones(points, thresholdPace)
        assertEquals(10_000L, zones[PaceZone.Z1_RECOVERY])
        assertEquals(20_000L, zones[PaceZone.Z2_EASY])
        assertEquals(0L, zones[PaceZone.Z3_TEMPO])
        assertEquals(15_000L, zones[PaceZone.Z4_THRESHOLD])
        assertEquals(10_000L, zones[PaceZone.Z5_INTERVAL])
    }
}
