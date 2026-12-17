package com.robinworld.runtracker.domain.gps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ElevationSmootherTest {

    @Test
    fun `rejects single GPS altitude spikes and small jitter below 3m hysteresis`() {
        val smoother = ElevationSmoother(windowSize = 5, hysteresisMeters = 3.0)

        // Flat baseline at 100m with one 150m spike and ±2m jitter
        val samples = listOf(100.0, 102.0, 150.0, 98.5, 101.0, 100.5, 99.0, 101.5)
        var snapshot = smoother.snapshot()
        for (alt in samples) {
            snapshot = smoother.addSample(alt)
        }

        assertEquals(0.0, snapshot.elevationGainMeters, 0.0)
        assertEquals(0.0, snapshot.elevationLossMeters, 0.0)
    }

    @Test
    fun `accumulates steady climb and descent accurately past hysteresis threshold`() {
        // Climb 100 -> 112m in 1m steps, then descend back to 100m
        val climbs = (100..112).map { it.toDouble() }
        val descents = (111 downTo 100).map { it.toDouble() } + List(3) { 100.0 }
        val snapshot = ElevationSmoother.accumulate(climbs + descents)

        assertEquals(9.0, snapshot.elevationGainMeters, 2.0)
        assertEquals(9.0, snapshot.elevationLossMeters, 2.0)
    }

    @Test
    fun `ignores null and non-finite altitudes without throwing`() {
        val smoother = ElevationSmoother(windowSize = -1, hysteresisMeters = Double.NaN)
        assertNull(smoother.addSample(null).smoothedAltitudeMeters)
        assertNull(smoother.addSample(Double.NaN).smoothedAltitudeMeters)
        assertNull(smoother.addSample(Double.POSITIVE_INFINITY).smoothedAltitudeMeters)

        val valid = smoother.addSample(50.0)
        assertEquals(50.0, valid.smoothedAltitudeMeters!!, 0.0)
        assertEquals(50.0, smoother.addSample(null).smoothedAltitudeMeters!!, 0.0)
    }
}
