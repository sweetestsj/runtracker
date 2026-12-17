package com.robinworld.runtracker.ui.gear

import com.robinworld.runtracker.data.prefs.DistanceUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddShoeValidatorTest {

    @Test
    fun `rejects blank names negative NaN Infinity overflow and zero or negative max distance`() {
        listOf("", "   ", "\n\t").forEach { badName ->
            val res = AddShoeValidator.validate(badName, "", "0", "650", DistanceUnit.KM)
            assertFalse(res.isValid)
            assertNotNull(res.nameError)
        }

        listOf("-5", "-10", "NaN", "Infinity", "-Infinity", "1e309", "50001", "abc").forEach { badInit ->
            val res = AddShoeValidator.validate("Pegasus", "Nike", badInit, "650", DistanceUnit.KM)
            assertFalse("Expected invalid initial='$badInit'", res.isValid)
            assertNotNull(res.initialDistanceError)
        }

        listOf("", "   ", "0", "-0.0", "-5", "-10", "NaN", "Infinity", "1e309", "50001").forEach { badMax ->
            val res = AddShoeValidator.validate("Pegasus", "Nike", "0", badMax, DistanceUnit.KM)
            assertFalse("Expected invalid max='$badMax'", res.isValid)
            assertNotNull(res.maxDistanceError)
        }
    }

    @Test
    fun `normalizes negative zero initial distance to positive zero and converts KM and MILE accurately`() {
        val negZeroKm = AddShoeValidator.validate("  Pegasus 41 ", "  Nike ", "-0.0", "650", DistanceUnit.KM)
        assertTrue(negZeroKm.isValid)
        assertEquals("Pegasus 41", negZeroKm.cleanName)
        assertEquals("Nike", negZeroKm.cleanBrand)
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(negZeroKm.initialMeters))
        assertEquals(650_000.0, negZeroKm.maxMeters, 0.01)

        val zeroDefault = AddShoeValidator.validate("Trainer", "", "", "400", DistanceUnit.MILE)
        assertTrue(zeroDefault.isValid)
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(zeroDefault.initialMeters))
        assertEquals(400.0 * 1_609.344, zeroDefault.maxMeters, 0.01)

        val validMile = AddShoeValidator.validate("Speed 4", "Saucony", "12.5", "400", DistanceUnit.MILE)
        assertTrue(validMile.isValid)
        assertEquals(12.5 * 1_609.344, validMile.initialMeters, 0.01)
        assertEquals(400.0 * 1_609.344, validMile.maxMeters, 0.01)
    }
}
