package com.robinworld.runtracker.domain.audio

import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceClipSequencePlannerTest {

    private val fullKeys = CanonicalVoiceClipKeys.ALL_KEYS

    private val baseSettings = UserSettings(
        distanceUnit = DistanceUnit.KM,
        cueSpeakDistance = true,
        cueSpeakDuration = false,
        cueSpeakIntervalPace = true,
        cueSpeakAvgPace = true,
        cueSpeakCurrentPace = false,
        cueSpeakElevationGain = false,
    )

    @Test
    fun `plans exact 250m split and average pace sequence with 350ms pause`() {
        val announcement = CueAnnouncement(
            triggerMode = CueTriggerMode.DISTANCE,
            distanceMeters = 250.0,
            durationMs = 75_000L,
            intervalPaceSecPerKm = 298.0, // 4m 58s
            avgPaceSecPerKm = 301.0, // 5m 1s
            currentPaceSecPerKm = null,
            elevationGainMeters = 0.0,
        )

        val steps = VoiceClipSequencePlanner.planAnnouncement(announcement, baseSettings, fullKeys)
        assertEquals(
            listOf(
                VoicePlaybackStep.PlayClip("point"),
                VoicePlaybackStep.PlayClip("num_25"),
                VoicePlaybackStep.PlayClip("kilometers_in"),
                VoicePlaybackStep.Pause(350L),
                VoicePlaybackStep.PlayClip("split_pace"),
                VoicePlaybackStep.PlayClip("num_4"),
                VoicePlaybackStep.PlayClip("minutes"),
                VoicePlaybackStep.PlayClip("num_58"),
                VoicePlaybackStep.PlayClip("seconds"),
                VoicePlaybackStep.PlayClip("per_kilometer"),
                VoicePlaybackStep.PlayClip("average_pace"),
                VoicePlaybackStep.PlayClip("num_5"),
                VoicePlaybackStep.PlayClip("minutes"),
                VoicePlaybackStep.PlayClip("num_1"),
                VoicePlaybackStep.PlayClip("second"),
                VoicePlaybackStep.PlayClip("per_kilometer"),
            ),
            steps,
        )
    }

    @Test
    fun `plans exact 1000m 1250m 50m and MILE cues accurately`() {
        val distOnly = baseSettings.copy(cueSpeakIntervalPace = false, cueSpeakAvgPace = false)

        val km1 = VoiceClipSequencePlanner.planAnnouncement(
            CueAnnouncement(CueTriggerMode.DISTANCE, 1_000.0, 0L, null, null, null, 0.0),
            distOnly,
            fullKeys,
        )
        assertEquals(
            listOf(
                VoicePlaybackStep.PlayClip("num_1"),
                VoicePlaybackStep.PlayClip("kilometer_in"),
            ),
            km1,
        )

        val km125 = VoiceClipSequencePlanner.planAnnouncement(
            CueAnnouncement(CueTriggerMode.DISTANCE, 1_250.0, 0L, null, null, null, 0.0),
            distOnly,
            fullKeys,
        )
        assertEquals(
            listOf(
                VoicePlaybackStep.PlayClip("num_1"),
                VoicePlaybackStep.PlayClip("point"),
                VoicePlaybackStep.PlayClip("num_25"),
                VoicePlaybackStep.PlayClip("kilometers_in"),
            ),
            km125,
        )

        // 50m = 0.05 km emits leading zero (point, num_0, num_5, kilometers_in)
        val km005 = VoiceClipSequencePlanner.planAnnouncement(
            CueAnnouncement(CueTriggerMode.DISTANCE, 50.0, 0L, null, null, null, 0.0),
            distOnly,
            fullKeys,
        )
        assertEquals(
            listOf(
                VoicePlaybackStep.PlayClip("point"),
                VoicePlaybackStep.PlayClip("num_0"),
                VoicePlaybackStep.PlayClip("num_5"),
                VoicePlaybackStep.PlayClip("kilometers_in"),
            ),
            km005,
        )

        val mile1 = VoiceClipSequencePlanner.planAnnouncement(
            CueAnnouncement(CueTriggerMode.DISTANCE, 1_609.344, 0L, null, null, 300.0, 0.0),
            distOnly.copy(distanceUnit = DistanceUnit.MILE, cueSpeakCurrentPace = true),
            fullKeys,
        )
        assertEquals(
            listOf(
                VoicePlaybackStep.PlayClip("num_1"),
                VoicePlaybackStep.PlayClip("mile_in"),
                VoicePlaybackStep.Pause(350L),
                VoicePlaybackStep.PlayClip("current_pace"),
                VoicePlaybackStep.PlayClip("num_8"),
                VoicePlaybackStep.PlayClip("minutes"),
                VoicePlaybackStep.PlayClip("num_3"),
                VoicePlaybackStep.PlayClip("seconds"),
                VoicePlaybackStep.PlayClip("per_mile"),
            ),
            mile1,
        )
    }

    @Test
    fun `returns null for TTS fallback on duration elevation numbers over 59 or missing clips`() {
        val sample = CueAnnouncement(CueTriggerMode.DISTANCE, 250.0, 75_000L, 298.0, 301.0, null, 12.0)

        assertNull(VoiceClipSequencePlanner.planAnnouncement(sample, baseSettings.copy(cueSpeakDuration = true), fullKeys))
        assertNull(VoiceClipSequencePlanner.planAnnouncement(sample, baseSettings.copy(cueSpeakElevationGain = true), fullKeys))
        assertNull(VoiceClipSequencePlanner.planAnnouncement(sample, baseSettings, fullKeys - "split_pace"))
        assertNull(VoiceClipSequencePlanner.planAnnouncement(sample, baseSettings, emptySet()))

        // Distance > 59 km or fractional > 59 (0.75) returns null
        assertNull(VoiceClipSequencePlanner.planAnnouncement(sample.copy(distanceMeters = 60_000.0), baseSettings, fullKeys))
        assertNull(VoiceClipSequencePlanner.planAnnouncement(sample.copy(distanceMeters = 750.0), baseSettings, fullKeys))
        // Pace >= 60 minutes per km returns null
        assertNull(VoiceClipSequencePlanner.planAnnouncement(sample.copy(intervalPaceSecPerKm = 3_600.0), baseSettings, fullKeys))
    }

    @Test
    fun `plans run events and returns null when disabled or clip missing`() {
        val eventsOn = UserSettings(audioCuesEnabled = true, cueSpeakRunEvents = true)
        assertEquals(
            listOf(VoicePlaybackStep.PlayClip("run_started")),
            VoiceClipSequencePlanner.planRunEvent(RunEventType.START, eventsOn, fullKeys),
        )
        assertEquals(
            listOf(VoicePlaybackStep.PlayClip("run_paused")),
            VoiceClipSequencePlanner.planRunEvent(RunEventType.PAUSE, eventsOn, fullKeys),
        )
        assertEquals(
            listOf(VoicePlaybackStep.PlayClip("run_resumed")),
            VoiceClipSequencePlanner.planRunEvent(RunEventType.RESUME, eventsOn, fullKeys),
        )
        assertEquals(
            listOf(VoicePlaybackStep.PlayClip("auto_paused")),
            VoiceClipSequencePlanner.planRunEvent(RunEventType.AUTO_PAUSE, eventsOn, fullKeys),
        )
        assertEquals(
            listOf(VoicePlaybackStep.PlayClip("resumed")),
            VoiceClipSequencePlanner.planRunEvent(RunEventType.AUTO_RESUME, eventsOn, fullKeys),
        )
        assertEquals(
            listOf(VoicePlaybackStep.PlayClip("run_completed")),
            VoiceClipSequencePlanner.planRunEvent(RunEventType.FINISH, eventsOn, fullKeys),
        )
        assertNull(VoiceClipSequencePlanner.planRunEvent(RunEventType.FINISH, eventsOn, fullKeys - "run_completed"))
        assertNull(VoiceClipSequencePlanner.planRunEvent(RunEventType.START, eventsOn.copy(cueSpeakRunEvents = false), fullKeys))
    }
}
