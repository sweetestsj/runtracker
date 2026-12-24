package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.prefs.DistanceUnit
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnitFormatterTest {

    @Test
    fun `distance pace and duration format cleanly for KM and MILE`() {
        assertEquals("5.00 km", UnitFormatter.formatDistanceWithUnit(5_000.0, DistanceUnit.KM))
        assertEquals("3.11 mi", UnitFormatter.formatDistanceWithUnit(5_000.0, DistanceUnit.MILE))
        assertEquals("5:00 /km", UnitFormatter.formatPaceWithUnit(300.0, DistanceUnit.KM))
        assertEquals("8:03 /mi", UnitFormatter.formatPaceWithUnit(300.0, DistanceUnit.MILE))
        assertEquals("--:-- /km", UnitFormatter.formatPaceWithUnit(Double.NaN, DistanceUnit.KM))
        assertEquals("42:05", UnitFormatter.formatDurationClock(2_525_000L))
    }

    @Test
    fun `elevation gain loss altitude and rtss fail closed on invalid values`() {
        assertEquals("+45 m", UnitFormatter.formatElevationGain(45.2, DistanceUnit.KM))
        assertEquals("+148 ft", UnitFormatter.formatElevationGain(45.2, DistanceUnit.MILE))
        assertEquals("-30 m", UnitFormatter.formatElevationLoss(30.4, DistanceUnit.KM))
        assertEquals("0 m", UnitFormatter.formatElevationLoss(0.2, DistanceUnit.KM))
        assertEquals("0 ft", UnitFormatter.formatElevationLoss(Double.NaN, DistanceUnit.MILE))
        assertEquals("+45 m / -30 m", UnitFormatter.formatElevationGainLoss(45.2, 30.4, DistanceUnit.KM))

        assertEquals("142 m", UnitFormatter.formatAltitude(142.4, DistanceUnit.KM))
        assertEquals("328 ft", UnitFormatter.formatAltitude(100.0, DistanceUnit.MILE))
        assertEquals("--", UnitFormatter.formatAltitude(null, DistanceUnit.KM))
        assertEquals("--", UnitFormatter.formatAltitude(Double.POSITIVE_INFINITY, DistanceUnit.MILE))

        assertEquals("64", UnitFormatter.formatRtss(63.8))
        assertEquals("--", UnitFormatter.formatRtss(null))
        assertEquals("--", UnitFormatter.formatRtss(-5.0))
        assertEquals("--", UnitFormatter.formatRtss(Double.NaN))
    }

    @Test
    fun `runType PR labels date formatting and split pace handle valid and edge inputs`() {
        assertEquals("Intervals", UnitFormatter.formatRunTypeLabel(RunType.INTERVALS))
        assertEquals("Tempo", UnitFormatter.formatRunTypeLabel(RunType.TEMPO))

        assertEquals("400m", UnitFormatter.formatPrDistanceLabel("400M"))
        assertEquals("1 mi", UnitFormatter.formatPrDistanceLabel("1MI"))
        assertEquals("Half", UnitFormatter.formatPrDistanceLabel("HALF_MARATHON"))
        assertEquals("Marathon", UnitFormatter.formatPrDistanceLabel("MARATHON"))
        assertEquals("PR", UnitFormatter.formatPrDistanceLabel("   "))

        val formattedDateTime = UnitFormatter.formatRunDateTime(
            timestampMs = 1_700_000_000_000L,
            zoneId = ZoneId.of("UTC"),
        )
        assertEquals("Nov 14, 2023 • 10:13 PM", formattedDateTime)
        val dec22Ms = LocalDate.of(2026, 12, 22).atTime(18, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        val dec22Date = UnitFormatter.formatRunDate(dec22Ms, ZoneId.of("UTC"))
        val dec22DateTime = UnitFormatter.formatRunDateTime(dec22Ms, ZoneId.of("UTC"))
        assertEquals("Dec 22, 2026", dec22Date)
        assertEquals("Dec 22, 2026 • 6:30 PM", dec22DateTime)
        assertFalse(dec22Date.contains("M12"))
        assertFalse(dec22DateTime.contains("M12"))

        val expectedMonths = listOf(
            "Jan", "Feb", "Mar", "Apr", "May", "Jun",
            "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
        )
        expectedMonths.forEachIndexed { index, abbr ->
            val monthMs = LocalDate.of(2026, index + 1, 15).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
            val dateStr = UnitFormatter.formatRunDate(monthMs, ZoneId.of("UTC"))
            assertTrue("Expected $abbr in $dateStr", dateStr.startsWith("$abbr 15, 2026"))
            assertFalse("Unexpected CLDR Mxx in $dateStr", Regex("^M\\d{2}\\b").containsMatchIn(dateStr))
        }

        // Extreme negative / huge timestamps clamp safely without throwing
        assertEquals("Jan 1, 1970", UnitFormatter.formatRunDate(-999_999L, ZoneId.of("UTC")))
        assertEquals("Jan 1, 2100", UnitFormatter.formatRunDate(Long.MAX_VALUE, ZoneId.of("UTC")))

        // Split pace accounts for partial splits accurately
        val partialSplitPace = UnitFormatter.computeSplitPaceSecPerKm(500.0, 150_000L)
        assertEquals(300.0, partialSplitPace!!, 0.001)
        assertEquals("0.50 km", UnitFormatter.formatSplitDistance(500.0, DistanceUnit.KM))
        assertEquals("1.00 km", UnitFormatter.formatSplitDistance(999.8, DistanceUnit.KM))
        assertNull(UnitFormatter.computeSplitPaceSecPerKm(0.0, 10_000L))
        assertNull(UnitFormatter.computeSplitPaceSecPerKm(Double.NaN, 10_000L))
        assertNull(UnitFormatter.computeSplitPaceSecPerKm(1_000.0, 0L))
    }

    @Test
    fun `rounding rollover 59_6s advances minute cleanly without 60s overflow and negative pace fails closed`() {
        assertEquals("5:00", UnitFormatter.formatPace(299.6, DistanceUnit.KM))
        assertEquals("1:00", UnitFormatter.formatPace(59.6, DistanceUnit.KM))
        assertEquals("01:00", UnitFormatter.formatDurationClock(59_600L))
        assertEquals("1:00:00", UnitFormatter.formatDurationClock(3_599_600L))

        assertEquals("--:--", UnitFormatter.formatPace(-300.0, DistanceUnit.KM))
        assertEquals("--:-- /mi", UnitFormatter.formatPaceWithUnit(-1.0, DistanceUnit.MILE))
        assertEquals("--:--", UnitFormatter.formatPace(0.0, DistanceUnit.KM))
    }

    @Test
    fun `interval distance pace delta and compact elevation format cleanly across units`() {
        assertEquals("0.5k", UnitFormatter.formatIntervalDistance(500.0))
        assertEquals("1.0k", UnitFormatter.formatIntervalDistance(1_000.0))
        assertEquals("1.5k", UnitFormatter.formatIntervalDistance(1_500.0))
        assertEquals("1.2k", UnitFormatter.formatIntervalDistance(1_234.0))
        assertEquals("1.65k", UnitFormatter.formatIntervalDistance(1_650.0, isPartial = true))
        assertEquals("1.23k", UnitFormatter.formatIntervalDistance(1_230.0, isPartial = true))
        assertEquals("1.20k", UnitFormatter.formatIntervalDistance(1_200.0, isPartial = true))
        assertEquals("10.25k", UnitFormatter.formatIntervalDistance(10_250.0, isPartial = true))
        assertEquals("80m", UnitFormatter.formatIntervalDistance(80.0, isPartial = true))
        assertEquals("99m", UnitFormatter.formatIntervalDistance(99.4))
        assertEquals("99m", UnitFormatter.formatIntervalDistance(99.4, isPartial = true))
        assertEquals("100m", UnitFormatter.formatIntervalDistance(99.6))
        assertEquals("100m", UnitFormatter.formatIntervalDistance(99.6, isPartial = true))
        assertEquals("0.1k", UnitFormatter.formatIntervalDistance(100.0))
        assertEquals("0.10k", UnitFormatter.formatIntervalDistance(100.0, isPartial = true))
        assertEquals("50m", UnitFormatter.formatIntervalDistance(50.0))
        assertEquals("0m", UnitFormatter.formatIntervalDistance(-0.0, isPartial = false))
        assertEquals("0m", UnitFormatter.formatIntervalDistance(-0.0, isPartial = true))
        assertEquals("0m", UnitFormatter.formatIntervalDistance(-20.0, isPartial = true))
        assertEquals("0m", UnitFormatter.formatIntervalDistance(Double.NaN))
        assertEquals("0m", UnitFormatter.formatIntervalDistance(Double.POSITIVE_INFINITY, isPartial = true))

        assertEquals("-0:03", UnitFormatter.formatPaceDelta(-3.0, DistanceUnit.KM))
        assertEquals("+0:04", UnitFormatter.formatPaceDelta(4.0, DistanceUnit.KM))
        assertEquals("0:00", UnitFormatter.formatPaceDelta(0.2, DistanceUnit.KM))
        assertEquals("-1:05", UnitFormatter.formatPaceDelta(-65.0, DistanceUnit.KM))
        assertEquals("-0:05", UnitFormatter.formatPaceDelta(-3.0, DistanceUnit.MILE))
        assertEquals("--", UnitFormatter.formatPaceDelta(null, DistanceUnit.KM))
        assertEquals("--", UnitFormatter.formatPaceDelta(Double.NaN, DistanceUnit.MILE))

        // Rounding-to-display parity between roundedPaceDeltaSeconds (color) and formatPaceDelta (text)
        assertEquals(0L, UnitFormatter.roundedPaceDeltaSeconds(-0.5, DistanceUnit.KM))
        assertEquals("0:00", UnitFormatter.formatPaceDelta(-0.5, DistanceUnit.KM))
        assertEquals(1L, UnitFormatter.roundedPaceDeltaSeconds(0.5, DistanceUnit.KM))
        assertEquals("+0:01", UnitFormatter.formatPaceDelta(0.5, DistanceUnit.KM))
        assertEquals(-1L, UnitFormatter.roundedPaceDeltaSeconds(-0.35, DistanceUnit.MILE))
        assertEquals("-0:01", UnitFormatter.formatPaceDelta(-0.35, DistanceUnit.MILE))
        assertEquals(1L, UnitFormatter.roundedPaceDeltaSeconds(0.35, DistanceUnit.MILE))
        assertEquals("+0:01", UnitFormatter.formatPaceDelta(0.35, DistanceUnit.MILE))
        assertNull(UnitFormatter.roundedPaceDeltaSeconds(null, DistanceUnit.KM))
        assertNull(UnitFormatter.roundedPaceDeltaSeconds(Double.POSITIVE_INFINITY, DistanceUnit.MILE))

        assertEquals("+0/-0", UnitFormatter.formatCompactElevationDelta(0.2, 0.1, DistanceUnit.KM))
        assertEquals("+5/-0", UnitFormatter.formatCompactElevationDelta(5.0, 0.2, DistanceUnit.KM))
        assertEquals("+0/-3", UnitFormatter.formatCompactElevationDelta(0.0, 3.0, DistanceUnit.KM))
        assertEquals("+5/-3", UnitFormatter.formatCompactElevationDelta(5.0, 3.0, DistanceUnit.KM))
        assertEquals("+0/-0", UnitFormatter.formatCompactElevationDelta(0.0, 0.0, DistanceUnit.MILE))
        assertEquals("+16/-0", UnitFormatter.formatCompactElevationDelta(5.0, 0.0, DistanceUnit.MILE))
        assertEquals("+0/-10", UnitFormatter.formatCompactElevationDelta(0.0, 3.0, DistanceUnit.MILE))
        assertEquals("+16/-10", UnitFormatter.formatCompactElevationDelta(5.0, 3.0, DistanceUnit.MILE))
        assertEquals("+0/-0", UnitFormatter.formatCompactElevationDelta(Double.NaN, -5.0, DistanceUnit.KM))
        assertEquals("+0/-0", UnitFormatter.formatCompactElevationDelta(-0.0, Double.POSITIVE_INFINITY, DistanceUnit.MILE))
    }
}
