package com.robinworld.runtracker.domain.training

import com.robinworld.runtracker.data.db.PersonalRecordDistance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ThresholdPaceEstimatorTest {

    @Test
    fun `empty non-best invalid duration and 400m-only PRs fail closed to null`() {
        assertNull(ThresholdPaceEstimator.estimate(emptyList()))
        assertNull(
            ThresholdPaceEstimator.estimate(
                listOf(
                    PrRecordSample("400M", 400.0, 80_000L, isCurrentBest = true),
                    PrRecordSample("5K", 5_000.0, 0L, isCurrentBest = true),
                    PrRecordSample("10K", 10_000.0, 2_400_000L, isCurrentBest = false),
                    PrRecordSample("UNKNOWN", 5_000.0, 1_200_000L, isCurrentBest = true),
                ),
            ),
        )
    }

    @Test
    fun `estimates threshold pace using Jack Daniels multipliers and prefers 10K then 5K then Half`() {
        // 5K in 20:00 (240 sec/km) * 1.05 = 252.0 sec/km
        val from5K = ThresholdPaceEstimator.estimate(
            listOf(
                PrRecordSample(PersonalRecordDistance.DIST_1K.key, 1_000.0, 220_000L),
                PrRecordSample(PersonalRecordDistance.DIST_1MI.key, 1_609.344, 370_000L),
                PrRecordSample(PersonalRecordDistance.DIST_5K.key, 5_000.0, 1_200_000L),
            ),
        )
        assertNotNull(from5K)
        assertEquals("5K", from5K!!.sourceDistanceKey)
        assertEquals(252.0, from5K.thresholdPaceSecPerKm, 0.01)

        // Adding 10K PR (42:00 = 252.0 sec/km) takes priority over 5K
        val from10K = ThresholdPaceEstimator.estimate(
            listOf(
                PrRecordSample(PersonalRecordDistance.DIST_5K.key, 5_000.0, 1_200_000L),
                PrRecordSample(PersonalRecordDistance.DIST_10K.key, 10_000.0, 2_520_000L),
            ),
        )
        assertNotNull(from10K)
        assertEquals("10K", from10K!!.sourceDistanceKey)
        assertEquals(252.0, from10K.thresholdPaceSecPerKm, 0.01)

        // Half Marathon (1:30:00 = 5400s over 21.0975km = 255.95 sec/km) * 0.95 = 243.16 sec/km
        val fromHalf = ThresholdPaceEstimator.estimate(
            listOf(
                PrRecordSample(PersonalRecordDistance.HALF_MARATHON.key, 21_097.5, 5_400_000L),
                PrRecordSample(PersonalRecordDistance.DIST_1K.key, 1_000.0, 210_000L),
            ),
        )
        assertNotNull(fromHalf)
        assertEquals("HALF_MARATHON", fromHalf!!.sourceDistanceKey)
        assertEquals((5_400.0 / 21.0975) * 0.95, fromHalf.thresholdPaceSecPerKm, 0.01)
    }

    @Test
    fun `clamps extreme fast and slow PR estimates to safe bounds`() {
        val superFast = ThresholdPaceEstimator.estimateSecPerKm(
            listOf(PrRecordSample("1K", 1_000.0, 100_000L)), // 1:40 /km -> clamped to 150s (2:30 /km)
        )
        assertEquals(ThresholdPaceEstimator.MIN_THRESHOLD_PACE_SEC_PER_KM, superFast!!, 0.001)

        val superSlow = ThresholdPaceEstimator.estimateSecPerKm(
            listOf(PrRecordSample("5K", 5_000.0, 6_000_000L)), // 20:00 /km -> clamped to 720s (12:00 /km)
        )
        assertEquals(ThresholdPaceEstimator.MAX_THRESHOLD_PACE_SEC_PER_KM, superSlow!!, 0.001)
    }

    @Test
    fun `respects 1MI over 1K over MARATHON priority and handles negative or Long MAX durationMs`() {
        val marOnly = ThresholdPaceEstimator.estimate(
            listOf(PrRecordSample("MARATHON", 42_195.0, 12_658_500L)), // ~5:00/km * 0.89
        )
        assertEquals("MARATHON", marOnly!!.sourceDistanceKey)
        assertEquals(300.0 * 0.89, marOnly.thresholdPaceSecPerKm, 0.1)

        val oneKOverMar = ThresholdPaceEstimator.estimate(
            listOf(
                PrRecordSample("MARATHON", 42_195.0, 12_658_500L),
                PrRecordSample("1K", 1_000.0, 240_000L), // 4:00/km * 1.16 = 278.4
            ),
        )
        assertEquals("1K", oneKOverMar!!.sourceDistanceKey)
        assertEquals(240.0 * 1.16, oneKOverMar.thresholdPaceSecPerKm, 0.01)

        val oneMiOverOneK = ThresholdPaceEstimator.estimate(
            listOf(
                PrRecordSample("MARATHON", 42_195.0, 12_658_500L),
                PrRecordSample("1K", 1_000.0, 240_000L),
                PrRecordSample("1MI", 1_609.344, 402_336L), // 250 sec/km * 1.12 = 280.0
            ),
        )
        assertEquals("1MI", oneMiOverOneK!!.sourceDistanceKey)
        assertEquals(280.0, oneMiOverOneK.thresholdPaceSecPerKm, 0.05)

        // Negative duration fails closed; Long.MAX_VALUE clamps safely to MAX_THRESHOLD_PACE_SEC_PER_KM
        assertNull(ThresholdPaceEstimator.estimate(listOf(PrRecordSample("5K", 5_000.0, -5_000L))))
        val hugeDuration = ThresholdPaceEstimator.estimateSecPerKm(
            listOf(PrRecordSample("5K", 5_000.0, Long.MAX_VALUE)),
        )
        assertEquals(ThresholdPaceEstimator.MAX_THRESHOLD_PACE_SEC_PER_KM, hugeDuration!!, 0.001)
    }
}
