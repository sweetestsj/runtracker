package com.robinworld.runtracker.domain.audio

import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CuePhraseFormatterTest {

    @Test
    fun `formats requested 250m split and average pace example with 350ms pause after distance`() {
        val settings = UserSettings(
            distanceUnit = DistanceUnit.KM,
            cueSpeakDistance = true,
            cueSpeakDuration = false,
            cueSpeakIntervalPace = true,
            cueSpeakAvgPace = true,
            cueSpeakCurrentPace = false,
            cueSpeakElevationGain = false,
        )
        val announcement = CueAnnouncement(
            triggerMode = CueTriggerMode.DISTANCE,
            distanceMeters = 250.0,
            durationMs = 75_000L,
            intervalPaceSecPerKm = 298.0, // 4m 58s
            avgPaceSecPerKm = 301.0, // 5m 1s
            currentPaceSecPerKm = 295.0,
            elevationGainMeters = 24.0,
        )

        val segments = CuePhraseFormatter.formatSegments(announcement, settings)
        assertEquals(
            listOf(
                CueSpeechSegment("Point 25 kilometers in.", pauseAfterMs = 350L),
                CueSpeechSegment("Split pace: 4 minutes 58 seconds per kilometer.", pauseAfterMs = 0L),
                CueSpeechSegment("Average pace: 5 minutes 1 second per kilometer.", pauseAfterMs = 0L),
            ),
            segments,
        )
        assertEquals(350L, CuePhraseFormatter.SHORT_PAUSE_MS)
        assertEquals(
            "Point 25 kilometers in. Split pace: 4 minutes 58 seconds per kilometer. Average pace: 5 minutes 1 second per kilometer.",
            CuePhraseFormatter.format(announcement, settings),
        )
        assertEquals(
            "Point 25 kilometers in. (pause) Split pace: 4 minutes 58 seconds per kilometer. Average pace: 5 minutes 1 second per kilometer.",
            CuePhraseFormatter.formatPreview(segments),
        )
    }

    @Test
    fun `formats natural spoken KM and MILE distances to up to two decimals stripping trailing zeros`() {
        val kmCases = listOf(
            0.0 to "0 kilometers",
            -0.0 to "0 kilometers",
            5.0 to "Point 01 kilometers",
            50.0 to "Point 05 kilometers",
            95.0 to "Point 1 kilometers",
            250.0 to "Point 25 kilometers",
            500.0 to "Point 5 kilometers",
            750.0 to "Point 75 kilometers",
            999.0 to "1 kilometer",
            1_000.0 to "1 kilometer",
            1_005.0 to "1 point 01 kilometers",
            1_250.0 to "1 point 25 kilometers",
            1_500.0 to "1 point 5 kilometers",
            2_000.0 to "2 kilometers",
        )
        kmCases.forEach { (meters, expected) ->
            assertEquals("KM $meters", expected, CuePhraseFormatter.formatDistance(meters, DistanceUnit.KM))
        }
        assertEquals("Point 01 kilometers in.", CuePhraseFormatter.formatSegments(
            CueAnnouncement(CueTriggerMode.DISTANCE, 5.0, 0L, null, null, null, 0.0),
            UserSettings(distanceUnit = DistanceUnit.KM, cueSpeakDistance = true, cueSpeakDuration = false, cueSpeakIntervalPace = false, cueSpeakAvgPace = false),
        ).single().text)
        assertEquals("Point 1 kilometers in.", CuePhraseFormatter.formatSegments(
            CueAnnouncement(CueTriggerMode.DISTANCE, 95.0, 0L, null, null, null, 0.0),
            UserSettings(distanceUnit = DistanceUnit.KM, cueSpeakDistance = true, cueSpeakDuration = false, cueSpeakIntervalPace = false, cueSpeakAvgPace = false),
        ).single().text)
        assertEquals("1 kilometer in.", CuePhraseFormatter.formatSegments(
            CueAnnouncement(CueTriggerMode.DISTANCE, 999.0, 0L, null, null, null, 0.0),
            UserSettings(distanceUnit = DistanceUnit.KM, cueSpeakDistance = true, cueSpeakDuration = false, cueSpeakIntervalPace = false, cueSpeakAvgPace = false),
        ).single().text)
        assertEquals("1 point 01 kilometers in.", CuePhraseFormatter.formatSegments(
            CueAnnouncement(CueTriggerMode.DISTANCE, 1_005.0, 0L, null, null, null, 0.0),
            UserSettings(distanceUnit = DistanceUnit.KM, cueSpeakDistance = true, cueSpeakDuration = false, cueSpeakIntervalPace = false, cueSpeakAvgPace = false),
        ).single().text)

        val mileCases = listOf(
            0.0 to "0 miles",
            1_609.344 * 0.25 to "Point 25 miles",
            1_609.344 * 0.50 to "Point 5 miles",
            1_609.344 * 1.00 to "1 mile",
            1_609.344 * 1.25 to "1 point 25 miles",
            1_609.344 * 2.50 to "2 point 5 miles",
        )
        mileCases.forEach { (meters, expected) ->
            assertEquals("MILE $meters", expected, CuePhraseFormatter.formatDistance(meters, DistanceUnit.MILE))
        }

        assertNull(CuePhraseFormatter.formatDistance(-1.0, DistanceUnit.KM))
        assertNull(CuePhraseFormatter.formatDistance(Double.NaN, DistanceUnit.KM))
        assertNull(CuePhraseFormatter.formatDistance(Double.POSITIVE_INFINITY, DistanceUnit.MILE))
        assertNull(CuePhraseFormatter.formatDistance(1e20, DistanceUnit.KM))
    }

    @Test
    fun `formats singular plural exact minute sub-minute paces and optional duration current pace elevation`() {
        assertEquals("1 minute per kilometer", CuePhraseFormatter.formatPace(60.0, DistanceUnit.KM, true))
        assertEquals("1 minute 1 second per kilometer", CuePhraseFormatter.formatPace(61.0, DistanceUnit.KM, true))
        assertEquals("5 minutes per kilometer", CuePhraseFormatter.formatPace(300.0, DistanceUnit.KM, true))
        assertEquals("5 minutes per kilometer", CuePhraseFormatter.formatPace(299.6, DistanceUnit.KM, true))
        assertEquals("45 seconds per kilometer", CuePhraseFormatter.formatPace(45.0, DistanceUnit.KM, true))
        assertEquals("1 second per kilometer", CuePhraseFormatter.formatPace(0.4, DistanceUnit.KM, true))
        assertEquals("8 minutes 3 seconds per mile", CuePhraseFormatter.formatPace(300.0, DistanceUnit.MILE, true))
        assertNull(CuePhraseFormatter.formatPace(null, DistanceUnit.KM, true))
        assertNull(CuePhraseFormatter.formatPace(0.0, DistanceUnit.KM, true))
        assertNull(CuePhraseFormatter.formatPace(-10.0, DistanceUnit.KM, true))
        assertNull(CuePhraseFormatter.formatPace(Double.NaN, DistanceUnit.KM, true))
        assertNull(CuePhraseFormatter.formatPace(Double.POSITIVE_INFINITY, DistanceUnit.KM, true))
        assertNull(CuePhraseFormatter.formatPace(1e20, DistanceUnit.MILE, true))

        val settings = UserSettings(
            distanceUnit = DistanceUnit.KM,
            cueSpeakDistance = true,
            cueSpeakDuration = true,
            cueSpeakIntervalPace = false,
            cueSpeakAvgPace = true,
            cueSpeakCurrentPace = true,
            cueSpeakElevationGain = true,
        )
        val announcement = CueAnnouncement(
            triggerMode = CueTriggerMode.DISTANCE,
            distanceMeters = 1_500.0,
            durationMs = 452_000L, // 7m 32s
            intervalPaceSecPerKm = 298.0,
            avgPaceSecPerKm = 300.0, // 5m
            currentPaceSecPerKm = 45.0, // 45s
            elevationGainMeters = 24.0,
        )
        assertEquals(
            listOf(
                CueSpeechSegment("1 point 5 kilometers in.", pauseAfterMs = 350L),
                CueSpeechSegment("Average pace: 5 minutes per kilometer.", pauseAfterMs = 0L),
                CueSpeechSegment("Time 7 minutes 32 seconds.", pauseAfterMs = 0L),
                CueSpeechSegment("Current pace: 45 seconds per kilometer.", pauseAfterMs = 0L),
                CueSpeechSegment("Elevation gain 24 meters.", pauseAfterMs = 0L),
            ),
            CuePhraseFormatter.formatSegments(announcement, settings),
        )

        val mileSettings = settings.copy(distanceUnit = DistanceUnit.MILE, cueSpeakDuration = false)
        val mileAnnouncement = announcement.copy(
            distanceMeters = 1_609.344,
            avgPaceSecPerKm = 300.0, // 8m 03s per mile
            currentPaceSecPerKm = 298.258, // ~8m per mile
            elevationGainMeters = 10.0, // ~33 feet
        )
        assertEquals(
            "1 mile in. Average pace: 8 minutes 3 seconds per mile. Current pace: 8 minutes per mile. Elevation gain 33 feet.",
            CuePhraseFormatter.format(mileAnnouncement, mileSettings),
        )
    }

    @Test
    fun `distance-only segment has zero trailing pause and duration handles exact hour and overflow`() {
        val distanceOnly = UserSettings(
            distanceUnit = DistanceUnit.KM,
            cueSpeakDistance = true,
            cueSpeakDuration = false,
            cueSpeakIntervalPace = false,
            cueSpeakAvgPace = false,
            cueSpeakCurrentPace = false,
            cueSpeakElevationGain = false,
        )
        val announcement = CueAnnouncement(
            triggerMode = CueTriggerMode.DISTANCE,
            distanceMeters = 1_000.0,
            durationMs = 3_600_000L,
            intervalPaceSecPerKm = null,
            avgPaceSecPerKm = null,
            currentPaceSecPerKm = null,
            elevationGainMeters = 0.0,
        )
        val segments = CuePhraseFormatter.formatSegments(announcement, distanceOnly)
        assertEquals(listOf(CueSpeechSegment("1 kilometer in.", pauseAfterMs = 0L)), segments)
        assertEquals("1 kilometer in.", CuePhraseFormatter.formatPreview(segments))
        assertEquals("1 hour", CuePhraseFormatter.formatDuration(3_600_000L))
        assertEquals("1 minute 1 second", CuePhraseFormatter.formatDuration(61_000L))
        // Overflow guard on Long.MAX_VALUE
        assertEquals(
            CuePhraseFormatter.formatDuration(Long.MAX_VALUE - 1_000L).substringBefore(" "),
            CuePhraseFormatter.formatDuration(Long.MAX_VALUE).substringBefore(" "),
        )
    }

    @Test
    fun `respects all toggles disabled and formats run events`() {
        val silent = UserSettings(
            cueSpeakDistance = false,
            cueSpeakDuration = false,
            cueSpeakIntervalPace = false,
            cueSpeakAvgPace = false,
            cueSpeakCurrentPace = false,
            cueSpeakElevationGain = false,
        )
        val announcement = CueAnnouncement(
            triggerMode = CueTriggerMode.DISTANCE,
            distanceMeters = 1000.0,
            durationMs = 300_000L,
            intervalPaceSecPerKm = 300.0,
            avgPaceSecPerKm = 300.0,
            currentPaceSecPerKm = 300.0,
            elevationGainMeters = 50.0,
        )
        assertEquals(emptyList<CueSpeechSegment>(), CuePhraseFormatter.formatSegments(announcement, silent))
        assertEquals("", CuePhraseFormatter.format(announcement, silent))
        assertEquals("", CuePhraseFormatter.formatPreview(emptyList()))

        val eventsOn = UserSettings(audioCuesEnabled = true, cueSpeakRunEvents = true)
        assertEquals("Run started.", CuePhraseFormatter.formatRunEvent(RunEventType.START, eventsOn))
        assertEquals("Run paused.", CuePhraseFormatter.formatRunEvent(RunEventType.PAUSE, eventsOn))
        assertEquals("Run resumed.", CuePhraseFormatter.formatRunEvent(RunEventType.RESUME, eventsOn))
        assertEquals("Auto paused.", CuePhraseFormatter.formatRunEvent(RunEventType.AUTO_PAUSE, eventsOn))
        assertEquals("Resumed.", CuePhraseFormatter.formatRunEvent(RunEventType.AUTO_RESUME, eventsOn))
        assertEquals("Run completed.", CuePhraseFormatter.formatRunEvent(RunEventType.FINISH, eventsOn))

        assertEquals(
            "",
            CuePhraseFormatter.formatRunEvent(
                RunEventType.START,
                eventsOn.copy(cueSpeakRunEvents = false),
            ),
        )
        assertEquals(
            "",
            CuePhraseFormatter.formatRunEvent(
                RunEventType.START,
                eventsOn.copy(audioCuesEnabled = false),
            ),
        )
    }

    @Test
    fun `uses Locale ROOT decimal formatting under comma-decimal locales`() {
        val prev = Locale.getDefault()
        Locale.setDefault(Locale.FRANCE)
        try {
            assertEquals("Point 05 kilometers", CuePhraseFormatter.formatDistance(50.0, DistanceUnit.KM))
            assertEquals("1 point 25 kilometers", CuePhraseFormatter.formatDistance(1_250.0, DistanceUnit.KM))
        } finally {
            Locale.setDefault(prev)
        }
    }
}
