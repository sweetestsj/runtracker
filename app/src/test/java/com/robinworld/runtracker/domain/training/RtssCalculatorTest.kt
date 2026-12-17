package com.robinworld.runtracker.domain.training

import org.junit.Assert.assertEquals
import org.junit.Test

class RtssCalculatorTest {

    @Test
    fun `1 hour at threshold yields rTSS 100 and scales quadratically with IF`() {
        // Threshold 300 sec/km => 3.3333... m/s
        val thresholdPace = 300.0
        val thresholdSpeed = 1000.0 / thresholdPace

        assertEquals(1.0, RtssCalculator.intensityFactor(thresholdSpeed, thresholdPace), 1e-9)
        assertEquals(100.0, RtssCalculator.calculate(3_600_000L, thresholdSpeed, thresholdPace), 1e-9)
        assertEquals(100.0, RtssCalculator.calculateFromPace(3_600_000L, thresholdPace, thresholdPace), 1e-9)

        // IF = 1.2 for 30 minutes => 0.5 * 1.44 * 100 = 72.0
        assertEquals(
            72.0,
            RtssCalculator.calculate(1_800_000L, thresholdSpeed * 1.2, thresholdPace),
            1e-9,
        )
    }

    @Test
    fun `fails closed to zero on non-positive or non-finite inputs`() {
        assertEquals(0.0, RtssCalculator.calculate(0L, 4.0, 300.0), 0.0)
        assertEquals(0.0, RtssCalculator.calculate(-1000L, 4.0, 300.0), 0.0)
        assertEquals(0.0, RtssCalculator.calculate(3_600_000L, 0.0, 300.0), 0.0)
        assertEquals(0.0, RtssCalculator.calculate(3_600_000L, Double.NaN, 300.0), 0.0)
        assertEquals(0.0, RtssCalculator.calculate(3_600_000L, 4.0, -300.0), 0.0)
        assertEquals(0.0, RtssCalculator.calculate(3_600_000L, 4.0, Double.POSITIVE_INFINITY), 0.0)
        assertEquals(0.0, RtssCalculator.calculateFromPace(3_600_000L, 0.0, 300.0), 0.0)
    }
}
