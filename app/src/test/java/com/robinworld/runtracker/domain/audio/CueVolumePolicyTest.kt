package com.robinworld.runtracker.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class CueVolumePolicyTest {

    @Test
    fun `resolve maps 0_5 to 1_0 directly with zero loudness boost`() {
        val half = CueVolumePolicy.resolve(0.5f)
        assertEquals(0.5f, half.normalizedVolume, 0.0f)
        assertEquals(0, half.loudnessBoostMb)
        assertEquals(0.0, half.boostDb, 0.0)

        val eighty = CueVolumePolicy.resolve(0.8f)
        assertEquals(0.8f, eighty.normalizedVolume, 0.0f)
        assertEquals(0, eighty.loudnessBoostMb)
        assertEquals(0.0, eighty.boostDb, 0.0)

        val unity = CueVolumePolicy.resolve(1.0f)
        assertEquals(1.0f, unity.normalizedVolume, 0.0f)
        assertEquals(0, unity.loudnessBoostMb)
        assertEquals(0.0, unity.boostDb, 0.0)
    }

    @Test
    fun `resolve maps values above 1_0 to normalized 1_0 plus loudness boost up to 12 dB and 1200 mB`() {
        val defaultBoost = CueVolumePolicy.resolve(1.5f)
        assertEquals(1.0f, defaultBoost.normalizedVolume, 0.0f)
        assertEquals(6.0, defaultBoost.boostDb, 1e-6)
        assertEquals(600, defaultBoost.loudnessBoostMb)

        val slightBoost = CueVolumePolicy.resolve(1.1f)
        assertEquals(1.0f, slightBoost.normalizedVolume, 0.0f)
        assertEquals(1.2, slightBoost.boostDb, 1e-5)
        assertEquals(120, slightBoost.loudnessBoostMb)

        val maxBoost = CueVolumePolicy.resolve(2.0f)
        assertEquals(1.0f, maxBoost.normalizedVolume, 0.0f)
        assertEquals(12.0, maxBoost.boostDb, 1e-6)
        assertEquals(1200, maxBoost.loudnessBoostMb)
    }

    @Test
    fun `resolve clamps out-of-range inputs and fails closed on non-finite values to 1_5 default`() {
        val tooLow = CueVolumePolicy.resolve(0.0f)
        assertEquals(0.5f, tooLow.normalizedVolume, 0.0f)
        assertEquals(0, tooLow.loudnessBoostMb)
        assertEquals(0.0, tooLow.boostDb, 0.0)

        val negativeZero = CueVolumePolicy.resolve(-0.0f)
        assertEquals(0.5f, negativeZero.normalizedVolume, 0.0f)
        assertEquals(0, negativeZero.loudnessBoostMb)
        assertEquals(0.0, negativeZero.boostDb, 0.0)
        assertEquals(0.5f, CueVolumePolicy.sanitizeVolume(-0.0f), 0.0f)

        val negativeOne = CueVolumePolicy.resolve(-1.0f)
        assertEquals(0.5f, negativeOne.normalizedVolume, 0.0f)
        assertEquals(0, negativeOne.loudnessBoostMb)
        assertEquals(0.0, negativeOne.boostDb, 0.0)
        assertEquals(0.5f, CueVolumePolicy.sanitizeVolume(-1.0f), 0.0f)

        val negative = CueVolumePolicy.resolve(-3.0f)
        assertEquals(0.5f, negative.normalizedVolume, 0.0f)
        assertEquals(0, negative.loudnessBoostMb)

        val tooHigh = CueVolumePolicy.resolve(5.0f)
        assertEquals(1.0f, tooHigh.normalizedVolume, 0.0f)
        assertEquals(1200, tooHigh.loudnessBoostMb)
        assertEquals(12.0, tooHigh.boostDb, 1e-6)

        listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach { nonFinite ->
            val fallback = CueVolumePolicy.resolve(nonFinite)
            assertEquals(1.0f, fallback.normalizedVolume, 0.0f)
            assertEquals(600, fallback.loudnessBoostMb)
            assertEquals(6.0, fallback.boostDb, 1e-6)
            assertEquals(CueVolumePolicy.DEFAULT_VOLUME, CueVolumePolicy.sanitizeVolume(nonFinite), 0.0f)
        }
    }
}
