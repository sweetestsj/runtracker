package com.robinworld.runtracker.domain.gear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShoeStatsCalculatorTest {

    @Test
    fun `empty shoes returns empty active and retired lists`() {
        val portfolio = ShoeStatsCalculator.computePortfolio(
            shoes = emptyList(),
            runs = listOf(ShoeRunInput(1L, 10L, isCompleted = true, distanceMeters = 5_000.0)),
        )
        assertTrue(portfolio.activeShoes.isEmpty())
        assertTrue(portfolio.retiredShoes.isEmpty())
    }

    @Test
    fun `aggregates initial plus completed positive runs ignores active runs and computes 80 and 100 percent warnings`() {
        val shoes = listOf(
            ShoeInput(1L, "Under 80", initialDistanceMeters = 100_000.0, maxDistanceMeters = 500_000.0, isDefault = false, createdAtMs = 100L),
            ShoeInput(2L, "Approaching", initialDistanceMeters = 400_000.0, maxDistanceMeters = 500_000.0, isDefault = true, createdAtMs = 50L),
            ShoeInput(3L, "Over Limit", initialDistanceMeters = 600_000.0, maxDistanceMeters = 600_000.0, isRetired = false, createdAtMs = 200L),
            ShoeInput(4L, "Retired Pair", initialDistanceMeters = 50_000.0, maxDistanceMeters = 650_000.0, isRetired = true, createdAtMs = 300L),
            ShoeInput(5L, "Zero Max Invalid", initialDistanceMeters = -50.0, maxDistanceMeters = 0.0, isRetired = false, createdAtMs = 10L),
        )

        val runs = listOf(
            ShoeRunInput(10L, 1L, isCompleted = true, distanceMeters = 299_000.0), // total 399k / 500k = 79.8% -> NONE
            ShoeRunInput(11L, 1L, isCompleted = false, distanceMeters = 200_000.0), // IN_PROGRESS excluded!
            ShoeRunInput(12L, 1L, isCompleted = true, distanceMeters = Double.NaN), // NaN excluded!
            ShoeRunInput(13L, 2L, isCompleted = true, distanceMeters = 50_000.0), // total 450k / 500k = 90% -> APPROACHING
            ShoeRunInput(14L, 3L, isCompleted = true, distanceMeters = 30_000.0), // total 630k / 600k = 105% -> RETIRE_RECOMMENDED
            ShoeRunInput(15L, 4L, isCompleted = true, distanceMeters = 10_000.0), // total 60k on retired shoe
        )

        val portfolio = ShoeStatsCalculator.computePortfolio(shoes, runs)

        // Active ordering: default shoe (id=2) first, then newest non-default (3, 1, 5)
        assertEquals(listOf(2L, 3L, 1L, 5L), portfolio.activeShoes.map { it.shoe.id })
        assertEquals(listOf(4L), portfolio.retiredShoes.map { it.shoe.id })

        val under80 = portfolio.activeShoes.first { it.shoe.id == 1L }
        assertEquals(299_000.0, under80.loggedRunDistanceMeters, 0.001)
        assertEquals(1, under80.loggedRunCount)
        assertEquals(399_000.0, under80.totalDistanceMeters, 0.001)
        assertEquals(80, under80.wearPercent) // rounds to 80 display %, but exact ratio 0.798 < 0.80 so warning stays NONE
        assertEquals(ShoeWearWarning.NONE, under80.warningLevel)

        val approaching = portfolio.activeShoes.first { it.shoe.id == 2L }
        assertEquals(0.90f, approaching.wearProgressFraction, 0.001f)
        assertEquals(90, approaching.wearPercent)
        assertEquals(ShoeWearWarning.APPROACHING_RETIREMENT, approaching.warningLevel)

        val overLimit = portfolio.activeShoes.first { it.shoe.id == 3L }
        assertEquals(1.0f, overLimit.wearProgressFraction, 0.001f)
        assertEquals(105, overLimit.wearPercent)
        assertEquals(ShoeWearWarning.RETIRE_RECOMMENDED, overLimit.warningLevel)

        val invalidMax = portfolio.activeShoes.first { it.shoe.id == 5L }
        assertEquals(0.0, invalidMax.totalDistanceMeters, 0.001)
        assertEquals(0f, invalidMax.wearProgressFraction, 0.001f)
        assertEquals(0, invalidMax.wearPercent)
        assertEquals(ShoeWearWarning.NONE, invalidMax.warningLevel)
    }

    @Test
    fun `exact 80 and 100 percent boundaries PAUSED exclusion negative Infinity distances NaN max and negative zero initial`() {
        val shoes = listOf(
            ShoeInput(1L, "Exact 80", initialDistanceMeters = -0.0, maxDistanceMeters = 100_000.0, createdAtMs = 10L),
            ShoeInput(2L, "Exact 100", initialDistanceMeters = 0.0, maxDistanceMeters = 100_000.0, createdAtMs = 20L),
            ShoeInput(3L, "NaN Max", initialDistanceMeters = 10_000.0, maxDistanceMeters = Double.NaN, createdAtMs = 30L),
            ShoeInput(4L, "Neg Zero No Runs", initialDistanceMeters = -0.0, maxDistanceMeters = 100_000.0, createdAtMs = 40L),
        )
        val runs = listOf(
            ShoeRunInput(1L, 1L, isCompleted = true, distanceMeters = 80_000.0), // exact 80.0% -> APPROACHING_RETIREMENT
            ShoeRunInput(2L, 1L, isCompleted = false, distanceMeters = 30_000.0), // PAUSED/IN_PROGRESS excluded
            ShoeRunInput(3L, 1L, isCompleted = true, distanceMeters = -500.0), // negative excluded
            ShoeRunInput(4L, 1L, isCompleted = true, distanceMeters = Double.POSITIVE_INFINITY), // Infinity excluded
            ShoeRunInput(5L, 2L, isCompleted = true, distanceMeters = 100_000.0), // exact 100.0% -> RETIRE_RECOMMENDED
            ShoeRunInput(6L, 4L, isCompleted = true, distanceMeters = Double.NEGATIVE_INFINITY), // -Infinity excluded
        )

        val portfolio = ShoeStatsCalculator.computePortfolio(shoes, runs)
        val exact80 = portfolio.activeShoes.first { it.shoe.id == 1L }
        assertEquals(80_000.0, exact80.totalDistanceMeters, 0.001)
        assertEquals(0.80f, exact80.wearProgressFraction, 0.0001f)
        assertEquals(ShoeWearWarning.APPROACHING_RETIREMENT, exact80.warningLevel)

        val exact100 = portfolio.activeShoes.first { it.shoe.id == 2L }
        assertEquals(1.0f, exact100.wearProgressFraction, 0.0001f)
        assertEquals(ShoeWearWarning.RETIRE_RECOMMENDED, exact100.warningLevel)

        val nanMax = portfolio.activeShoes.first { it.shoe.id == 3L }
        assertEquals(0f, nanMax.wearProgressFraction, 0.0001f)
        assertEquals(0, nanMax.wearPercent)
        assertEquals(ShoeWearWarning.NONE, nanMax.warningLevel)

        val negZeroNoRuns = portfolio.activeShoes.first { it.shoe.id == 4L }
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(negZeroNoRuns.totalDistanceMeters))
        assertEquals(0, negZeroNoRuns.loggedRunCount)
    }
}
