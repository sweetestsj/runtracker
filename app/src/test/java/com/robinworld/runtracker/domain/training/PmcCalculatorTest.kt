package com.robinworld.runtracker.domain.training

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PmcCalculatorTest {

    @Test
    fun `empty history returns empty series`() {
        assertTrue(PmcCalculator.calculateDailySeries(emptyList()).isEmpty())
        assertTrue(PmcCalculator.calculateFromTimestamps(emptyList()).isEmpty())
    }

    @Test
    fun `computes CTL 42d EMA ATL 7d EMA TSB and fills multi-day rest gaps`() {
        val series = PmcCalculator.calculateDailySeries(
            listOf(
                DailyRunLoad(epochDay = 100L, rtss = 42.0),
                DailyRunLoad(epochDay = 100L, rtss = 42.0), // Multiple runs same day sum -> 84.0
                // Day 101: rest day (0.0)
                DailyRunLoad(epochDay = 102L, rtss = 70.0),
            ),
        )

        assertEquals(3, series.size)

        // Day 100: prevCtl=0, prevAtl=0, daily=84
        val d100 = series[0]
        assertEquals(100L, d100.epochDay)
        assertEquals(84.0, d100.dailyRtss, 1e-9)
        assertEquals(0.0, d100.tsb, 1e-9)
        assertEquals(2.0, d100.ctl, 1e-9) // 84 / 42 = 2.0
        assertEquals(12.0, d100.atl, 1e-9) // 84 / 7 = 12.0

        // Day 101 (rest): daily=0, tsb = 2 - 12 = -10
        val d101 = series[1]
        assertEquals(101L, d101.epochDay)
        assertEquals(0.0, d101.dailyRtss, 1e-9)
        assertEquals(-10.0, d101.tsb, 1e-9)
        val expectedCtl101 = 2.0 + (0.0 - 2.0) / 42.0
        val expectedAtl101 = 12.0 + (0.0 - 12.0) / 7.0
        assertEquals(expectedCtl101, d101.ctl, 1e-9)
        assertEquals(expectedAtl101, d101.atl, 1e-9)

        // Day 102: daily=70
        val d102 = series[2]
        assertEquals(102L, d102.epochDay)
        assertEquals(expectedCtl101 - expectedAtl101, d102.tsb, 1e-9)
    }

    @Test
    fun `timestamp grouping ignores NaN negative rTSS and bounds extreme day gaps`() {
        val dayMs = 86_400_000L
        val series = PmcCalculator.calculateFromTimestamps(
            runs = listOf(
                TimestampedRunLoad(startedAtMs = 19_000L * dayMs + 3_600_000L, rtss = 50.0),
                TimestampedRunLoad(startedAtMs = 19_000L * dayMs + 7_200_000L, rtss = Double.NaN),
                TimestampedRunLoad(startedAtMs = 19_000L * dayMs + 10_800_000L, rtss = -20.0),
            ),
            zoneId = ZoneOffset.UTC,
            endEpochDay = 19_002L,
        )
        assertEquals(3, series.size)
        assertEquals(50.0, series[0].dailyRtss, 1e-9)
        assertEquals(0.0, series[1].dailyRtss, 1e-9)
        assertEquals(0.0, series[2].dailyRtss, 1e-9)

        // Extreme billion-day gap stays bounded instead of OOM
        val extreme = PmcCalculator.calculateDailySeries(
            listOf(
                DailyRunLoad(epochDay = 0L, rtss = 50.0),
                DailyRunLoad(epochDay = 10_000_000L, rtss = 50.0),
            ),
        )
        assertTrue(extreme.size <= 36_501)
    }
}
