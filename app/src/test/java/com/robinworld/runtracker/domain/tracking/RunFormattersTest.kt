package com.robinworld.runtracker.domain.tracking

import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class RunFormattersTest {

    @Test
    fun `formats clock durations distances paces and elevations accurately`() {
        assertEquals("00:00", RunFormatters.formatDurationClock(0L))
        assertEquals("00:00", RunFormatters.formatDurationClock(-500L))
        assertEquals("07:32", RunFormatters.formatDurationClock(452_000L))
        assertEquals("1:05:09", RunFormatters.formatDurationClock(3_909_000L))

        assertEquals("5.25 km", RunFormatters.formatDistanceWithUnit(5_250.0, DistanceUnit.KM))
        assertEquals("1.00 mi", RunFormatters.formatDistanceWithUnit(1_609.344, DistanceUnit.MILE))
        assertEquals("0.00 km", RunFormatters.formatDistanceWithUnit(Double.NaN, DistanceUnit.KM))

        assertEquals("5:00 /km", RunFormatters.formatPaceWithUnit(300.0, DistanceUnit.KM))
        assertEquals("8:03 /mi", RunFormatters.formatPaceWithUnit(300.0, DistanceUnit.MILE))
        assertEquals("--:-- /km", RunFormatters.formatPaceWithUnit(null, DistanceUnit.KM))
        assertEquals("--:-- /km", RunFormatters.formatPaceWithUnit(Double.NaN, DistanceUnit.KM))

        assertEquals("+42 m", RunFormatters.formatElevationGain(42.3, DistanceUnit.KM))
        assertEquals("+33 ft", RunFormatters.formatElevationGain(10.0, DistanceUnit.MILE))
        assertEquals("+0 m", RunFormatters.formatElevationGain(-5.0, DistanceUnit.KM))
    }

    @Test
    fun `formats cue summaries and default time-of-day run titles`() {
        assertEquals(
            "0.1–0.5k ramp · every 500m",
            RunFormatters.formatCueSummary(UserSettings()),
        )
        assertEquals(
            "Audio: Every 500 m",
            RunFormatters.formatCueSummary(UserSettings(cueWarmupRampEnabled = false)),
        )
        assertEquals(
            "Audio: Every 100 m",
            RunFormatters.formatCueSummary(
                UserSettings(cueWarmupRampEnabled = true, cueDistanceIntervalMeters = 100),
            ),
        )
        assertEquals(
            "Audio: Every 90 s",
            RunFormatters.formatCueSummary(
                UserSettings(cueTriggerMode = CueTriggerMode.TIME, cueTimeIntervalSeconds = 90),
            ),
        )
        assertEquals(
            "Audio: Off",
            RunFormatters.formatCueSummary(UserSettings(audioCuesEnabled = false)),
        )

        val morning = ZonedDateTime.of(2026, 6, 1, 7, 30, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val afternoon = ZonedDateTime.of(2026, 6, 1, 14, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val evening = ZonedDateTime.of(2026, 6, 1, 18, 45, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val night = ZonedDateTime.of(2026, 6, 1, 22, 15, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

        assertEquals("Morning Run", RunFormatters.generateDefaultRunTitle(morning, ZoneOffset.UTC))
        assertEquals("Afternoon Run", RunFormatters.generateDefaultRunTitle(afternoon, ZoneOffset.UTC))
        assertEquals("Evening Run", RunFormatters.generateDefaultRunTitle(evening, ZoneOffset.UTC))
        assertEquals("Night Run", RunFormatters.generateDefaultRunTitle(night, ZoneOffset.UTC))
    }

    @Test
    fun `uses Locale ROOT under comma-decimal locales`() {
        val prev = Locale.getDefault()
        Locale.setDefault(Locale.FRANCE)
        try {
            assertEquals("1.50", RunFormatters.formatDistanceValue(1_500.0, DistanceUnit.KM))
        } finally {
            Locale.setDefault(prev)
        }
    }
}
