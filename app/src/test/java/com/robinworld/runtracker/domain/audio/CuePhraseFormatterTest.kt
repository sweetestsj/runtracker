package com.robinworld.runtracker.domain.audio

import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class CuePhraseFormatterTest {

    @Test
    fun `formats spec kilometer example with natural singular and plural grammar`() {
        val settings = UserSettings(
            distanceUnit = DistanceUnit.KM,
            cueSpeakDistance = true,
            cueSpeakDuration = true,
            cueSpeakIntervalPace = true,
            cueSpeakAvgPace = true,
            cueSpeakCurrentPace = false,
            cueSpeakElevationGain = false,
        )
        val announcement = CueAnnouncement(
            triggerMode = CueTriggerMode.DISTANCE,
            distanceMeters = 1_500.0,
            durationMs = 452_000L, // 7m 32s
            intervalPaceSecPerKm = 298.0, // 4m 58s
            avgPaceSecPerKm = 301.0, // 5m 1s
            currentPaceSecPerKm = 295.0,
            elevationGainMeters = 24.0,
        )

        assertEquals(
            "Distance 1.5 kilometers. Time 7 minutes 32 seconds. Split pace 4 minutes 58 per kilometer. Average pace 5 minutes 1.",
            CuePhraseFormatter.format(announcement, settings),
        )
    }

    @Test
    fun `formats sub-km meters exact 1 kilometer and exact 1 minute 1 second grammar`() {
        val settings = UserSettings(
            distanceUnit = DistanceUnit.KM,
            cueSpeakDistance = true,
            cueSpeakDuration = true,
            cueSpeakIntervalPace = false,
            cueSpeakAvgPace = false,
        )

        val subKm = CueAnnouncement(
            triggerMode = CueTriggerMode.TIME,
            distanceMeters = 410.0,
            durationMs = 61_000L,
            intervalPaceSecPerKm = null,
            avgPaceSecPerKm = null,
            currentPaceSecPerKm = null,
            elevationGainMeters = 0.0,
        )
        assertEquals(
            "Distance 410 meters. Time 1 minute 1 second.",
            CuePhraseFormatter.format(subKm, settings),
        )

        val exact1Km = subKm.copy(distanceMeters = 1_000.0, durationMs = 3_600_000L)
        assertEquals(
            "Distance 1 kilometer. Time 1 hour.",
            CuePhraseFormatter.format(exact1Km, settings),
        )
    }

    @Test
    fun `formats mile units and elevation in feet`() {
        val settings = UserSettings(
            distanceUnit = DistanceUnit.MILE,
            cueSpeakDistance = true,
            cueSpeakDuration = false,
            cueSpeakIntervalPace = false,
            cueSpeakAvgPace = true,
            cueSpeakCurrentPace = true,
            cueSpeakElevationGain = true,
        )

        val oneMile = CueAnnouncement(
            triggerMode = CueTriggerMode.DISTANCE,
            distanceMeters = 1_609.344,
            durationMs = 480_000L,
            intervalPaceSecPerKm = null,
            avgPaceSecPerKm = 300.0, // 8m 03s per mile (482.8s -> 483s)
            currentPaceSecPerKm = 298.258, // ~480s = 8m per mile
            elevationGainMeters = 10.0, // ~33 feet
        )
        assertEquals(
            "Distance 1 mile. Average pace 8 minutes 3 per mile. Current pace 8 minutes. Elevation gain 33 feet.",
            CuePhraseFormatter.format(oneMile, settings),
        )

        val twoPointFiveMiles = oneMile.copy(distanceMeters = 1_609.344 * 2.5)
        assertEquals(
            "Distance 2.5 miles. Average pace 8 minutes 3 per mile. Current pace 8 minutes. Elevation gain 33 feet.",
            CuePhraseFormatter.format(twoPointFiveMiles, settings),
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
        assertEquals("", CuePhraseFormatter.format(announcement, silent))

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
            val formatted = CuePhraseFormatter.formatDistance(1_500.0, DistanceUnit.KM)
            assertEquals("1.5 kilometers", formatted)
        } finally {
            Locale.setDefault(prev)
        }
    }
}
