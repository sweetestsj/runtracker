package com.robinworld.runtracker.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserSettingsMapperTest {

    @Test
    fun `default UserSettings matches exact specification`() {
        val settings = UserSettings()

        assertEquals(DistanceUnit.KM, settings.distanceUnit)
        assertEquals(300.0, settings.thresholdPaceSecPerKm, 0.0)
        assertTrue(settings.autoPauseEnabled)
        assertEquals(0.8f, settings.autoPauseSpeedThresholdMps, 0.0f)
        assertEquals(30_000.0, settings.weeklyDistanceGoalMeters, 0.0)
        assertFalse(settings.keepScreenOnWhileRecording)
        assertTrue(settings.audioCuesEnabled)
        assertEquals(CueTriggerMode.DISTANCE, settings.cueTriggerMode)
        assertEquals(500, settings.cueDistanceIntervalMeters)
        assertEquals(120, settings.cueTimeIntervalSeconds)
        assertTrue(settings.cueSpeakDistance)
        assertTrue(settings.cueSpeakDuration)
        assertTrue(settings.cueSpeakIntervalPace)
        assertTrue(settings.cueSpeakAvgPace)
        assertFalse(settings.cueSpeakCurrentPace)
        assertFalse(settings.cueSpeakElevationGain)
        assertTrue(settings.cueSpeakRunEvents)
        assertEquals(1.0f, settings.cueSpeechRate, 0.0f)
        assertEquals(VoiceGender.DEFAULT, settings.cueVoiceGender)
        assertEquals(VoiceTone.NEUTRAL, settings.cueVoiceTone)
        assertTrue(settings.cueWarmupRampEnabled)
        assertEquals(null, settings.cueVoicePackId)
        assertEquals(1.5f, settings.cueVolume, 0.0f)
        assertEquals(CueMusicBehavior.PAUSE_MUSIC, settings.cueMusicBehavior)
    }

    @Test
    fun `fromMap on empty map returns defaults`() {
        assertEquals(UserSettings(), UserSettingsMapper.fromMap(emptyMap()))
    }

    @Test
    fun `fromMap parses valid non-default values across all fields`() {
        val raw = mapOf<String, Any?>(
            UserSettingsMapper.KEY_DISTANCE_UNIT to "MILE",
            UserSettingsMapper.KEY_THRESHOLD_PACE_SEC_PER_KM to 245.5,
            UserSettingsMapper.KEY_AUTO_PAUSE_ENABLED to false,
            UserSettingsMapper.KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS to 1.25f,
            UserSettingsMapper.KEY_WEEKLY_DISTANCE_GOAL_METERS to 55_000.0,
            UserSettingsMapper.KEY_KEEP_SCREEN_ON_WHILE_RECORDING to true,
            UserSettingsMapper.KEY_AUDIO_CUES_ENABLED to false,
            UserSettingsMapper.KEY_CUE_TRIGGER_MODE to "TIME",
            UserSettingsMapper.KEY_CUE_DISTANCE_INTERVAL_METERS to 1000,
            UserSettingsMapper.KEY_CUE_TIME_INTERVAL_SECONDS to 60,
            UserSettingsMapper.KEY_CUE_SPEAK_DISTANCE to false,
            UserSettingsMapper.KEY_CUE_SPEAK_DURATION to false,
            UserSettingsMapper.KEY_CUE_SPEAK_INTERVAL_PACE to false,
            UserSettingsMapper.KEY_CUE_SPEAK_AVG_PACE to false,
            UserSettingsMapper.KEY_CUE_SPEAK_CURRENT_PACE to true,
            UserSettingsMapper.KEY_CUE_SPEAK_ELEVATION_GAIN to true,
            UserSettingsMapper.KEY_CUE_SPEAK_RUN_EVENTS to false,
            UserSettingsMapper.KEY_CUE_SPEECH_RATE to 1.35f,
            UserSettingsMapper.KEY_CUE_VOICE_GENDER to "FEMALE",
            UserSettingsMapper.KEY_CUE_VOICE_TONE to "DEEP_COACH",
            UserSettingsMapper.KEY_CUE_WARMUP_RAMP_ENABLED to false,
            UserSettingsMapper.KEY_CUE_VOICE_PACK_ID to "alex-coach",
            UserSettingsMapper.KEY_CUE_VOLUME to 1.8f,
            UserSettingsMapper.KEY_CUE_MUSIC_BEHAVIOR to "MIX",
        )

        val mapped = UserSettingsMapper.fromMap(raw)

        assertEquals(DistanceUnit.MILE, mapped.distanceUnit)
        assertEquals(245.5, mapped.thresholdPaceSecPerKm, 0.0)
        assertFalse(mapped.autoPauseEnabled)
        assertEquals(1.25f, mapped.autoPauseSpeedThresholdMps, 0.0f)
        assertEquals(55_000.0, mapped.weeklyDistanceGoalMeters, 0.0)
        assertTrue(mapped.keepScreenOnWhileRecording)
        assertFalse(mapped.audioCuesEnabled)
        assertEquals(CueTriggerMode.TIME, mapped.cueTriggerMode)
        assertEquals(1000, mapped.cueDistanceIntervalMeters)
        assertEquals(60, mapped.cueTimeIntervalSeconds)
        assertFalse(mapped.cueSpeakDistance)
        assertFalse(mapped.cueSpeakDuration)
        assertFalse(mapped.cueSpeakIntervalPace)
        assertFalse(mapped.cueSpeakAvgPace)
        assertTrue(mapped.cueSpeakCurrentPace)
        assertTrue(mapped.cueSpeakElevationGain)
        assertFalse(mapped.cueSpeakRunEvents)
        assertEquals(1.35f, mapped.cueSpeechRate, 0.0f)
        assertEquals(VoiceGender.FEMALE, mapped.cueVoiceGender)
        assertEquals(VoiceTone.DEEP_COACH, mapped.cueVoiceTone)
        assertFalse(mapped.cueWarmupRampEnabled)
        assertEquals("alex-coach", mapped.cueVoicePackId)
        assertEquals(1.8f, mapped.cueVolume, 0.0f)
        assertEquals(CueMusicBehavior.MIX, mapped.cueMusicBehavior)
    }

    @Test
    fun `enum storage parsers trim and ignore case and fail closed on unknown strings`() {
        assertEquals(DistanceUnit.MILE, DistanceUnit.fromStorage(" mile "))
        assertEquals(DistanceUnit.KM, DistanceUnit.fromStorage("YARDS"))
        assertEquals(DistanceUnit.KM, DistanceUnit.fromStorage(""))
        assertEquals(DistanceUnit.KM, DistanceUnit.fromStorage(null))

        assertEquals(CueTriggerMode.OFF, CueTriggerMode.fromStorage(" off "))
        assertEquals(CueTriggerMode.TIME, CueTriggerMode.fromStorage("Time"))
        assertEquals(CueTriggerMode.DISTANCE, CueTriggerMode.fromStorage("HEART_RATE"))
        assertEquals(CueTriggerMode.DISTANCE, CueTriggerMode.fromStorage("   "))
        assertEquals(CueTriggerMode.DISTANCE, CueTriggerMode.fromStorage(null))

        assertEquals(VoiceGender.FEMALE, VoiceGender.fromStorage(" female "))
        assertEquals(VoiceGender.MALE, VoiceGender.fromStorage("Male"))
        assertEquals(VoiceGender.DEFAULT, VoiceGender.fromStorage("ROBOT"))
        assertEquals(VoiceGender.DEFAULT, VoiceGender.fromStorage(""))
        assertEquals(VoiceGender.DEFAULT, VoiceGender.fromStorage(null))

        assertEquals(VoiceTone.ENERGETIC, VoiceTone.fromStorage(" energetic "))
        assertEquals(VoiceTone.DEEP_COACH, VoiceTone.fromStorage("deep_coach"))
        assertEquals(VoiceTone.CRISP, VoiceTone.fromStorage("Crisp"))
        assertEquals(VoiceTone.CALM, VoiceTone.fromStorage("CALM"))
        assertEquals(VoiceTone.NEUTRAL, VoiceTone.fromStorage("HYPE"))
        assertEquals(VoiceTone.NEUTRAL, VoiceTone.fromStorage("   "))
        assertEquals(VoiceTone.NEUTRAL, VoiceTone.fromStorage(null))

        assertEquals(CueMusicBehavior.PAUSE_MUSIC, CueMusicBehavior.fromStorage(" pause_music "))
        assertEquals(CueMusicBehavior.DUCK_MUSIC, CueMusicBehavior.fromStorage("Duck_Music"))
        assertEquals(CueMusicBehavior.MIX, CueMusicBehavior.fromStorage("mix"))
        assertEquals(CueMusicBehavior.PAUSE_MUSIC, CueMusicBehavior.fromStorage("MUTE"))
        assertEquals(CueMusicBehavior.PAUSE_MUSIC, CueMusicBehavior.fromStorage("   "))
        assertEquals(CueMusicBehavior.PAUSE_MUSIC, CueMusicBehavior.fromStorage(null))
    }

    @Test
    fun `fromMap fails closed on NaN Infinity negative and out-of-range numeric values`() {
        val nonFinite = mapOf<String, Any?>(
            UserSettingsMapper.KEY_THRESHOLD_PACE_SEC_PER_KM to Double.NaN,
            UserSettingsMapper.KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS to Float.POSITIVE_INFINITY,
            UserSettingsMapper.KEY_WEEKLY_DISTANCE_GOAL_METERS to Double.NEGATIVE_INFINITY,
            UserSettingsMapper.KEY_CUE_SPEECH_RATE to Float.NaN,
            UserSettingsMapper.KEY_CUE_VOLUME to Float.NaN,
            UserSettingsMapper.KEY_CUE_DISTANCE_INTERVAL_METERS to 0,
            UserSettingsMapper.KEY_CUE_TIME_INTERVAL_SECONDS to -42,
        )
        val nonFiniteResult = UserSettingsMapper.fromMap(nonFinite)
        assertEquals(300.0, nonFiniteResult.thresholdPaceSecPerKm, 0.0)
        assertEquals(0.8f, nonFiniteResult.autoPauseSpeedThresholdMps, 0.0f)
        assertEquals(30_000.0, nonFiniteResult.weeklyDistanceGoalMeters, 0.0)
        assertEquals(1.0f, nonFiniteResult.cueSpeechRate, 0.0f)
        assertEquals(1.5f, nonFiniteResult.cueVolume, 0.0f)
        assertEquals(1, nonFiniteResult.cueDistanceIntervalMeters)
        assertEquals(1, nonFiniteResult.cueTimeIntervalSeconds)

        val outOfRange = mapOf<String, Any?>(
            UserSettingsMapper.KEY_THRESHOLD_PACE_SEC_PER_KM to 0.0,
            UserSettingsMapper.KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS to -1.5f,
            UserSettingsMapper.KEY_WEEKLY_DISTANCE_GOAL_METERS to -500.0,
            UserSettingsMapper.KEY_CUE_SPEECH_RATE to 0.25f,
            UserSettingsMapper.KEY_CUE_VOLUME to 0.1f,
            UserSettingsMapper.KEY_CUE_DISTANCE_INTERVAL_METERS to Int.MIN_VALUE,
            UserSettingsMapper.KEY_CUE_TIME_INTERVAL_SECONDS to Int.MIN_VALUE,
        )
        val outOfRangeResult = UserSettingsMapper.fromMap(outOfRange)
        assertEquals(300.0, outOfRangeResult.thresholdPaceSecPerKm, 0.0)
        assertEquals(0.0f, outOfRangeResult.autoPauseSpeedThresholdMps, 0.0f)
        assertEquals(0.0, outOfRangeResult.weeklyDistanceGoalMeters, 0.0)
        assertEquals(0.75f, outOfRangeResult.cueSpeechRate, 0.0f)
        assertEquals(0.5f, outOfRangeResult.cueVolume, 0.0f)
        assertEquals(1, outOfRangeResult.cueDistanceIntervalMeters)
        assertEquals(1, outOfRangeResult.cueTimeIntervalSeconds)

        val highSpeechRate = UserSettingsMapper.fromMap(
            mapOf(
                UserSettingsMapper.KEY_CUE_SPEECH_RATE to 2.5f,
                UserSettingsMapper.KEY_CUE_VOLUME to 3.5f,
            ),
        )
        assertEquals(1.5f, highSpeechRate.cueSpeechRate, 0.0f)
        assertEquals(2.0f, highSpeechRate.cueVolume, 0.0f)
        assertEquals(1.5f, UserSettingsMapper.sanitizeCueVolume(Float.POSITIVE_INFINITY), 0.0f)
        assertEquals(1.5f, UserSettingsMapper.sanitizeCueVolume(Float.NEGATIVE_INFINITY), 0.0f)
    }

    @Test
    fun `fromMap fails closed on wrong primitive types without throwing`() {
        val corruptedTypes = mapOf<String, Any?>(
            UserSettingsMapper.KEY_DISTANCE_UNIT to 123,
            UserSettingsMapper.KEY_THRESHOLD_PACE_SEC_PER_KM to "fast",
            UserSettingsMapper.KEY_AUTO_PAUSE_ENABLED to "yes",
            UserSettingsMapper.KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS to true,
            UserSettingsMapper.KEY_WEEKLY_DISTANCE_GOAL_METERS to 30_000,
            UserSettingsMapper.KEY_KEEP_SCREEN_ON_WHILE_RECORDING to 1,
            UserSettingsMapper.KEY_AUDIO_CUES_ENABLED to "true",
            UserSettingsMapper.KEY_CUE_TRIGGER_MODE to 99,
            UserSettingsMapper.KEY_CUE_DISTANCE_INTERVAL_METERS to 500.5,
            UserSettingsMapper.KEY_CUE_TIME_INTERVAL_SECONDS to "120",
            UserSettingsMapper.KEY_CUE_SPEECH_RATE to "1.0",
            UserSettingsMapper.KEY_CUE_VOICE_GENDER to 42,
            UserSettingsMapper.KEY_CUE_VOICE_TONE to false,
            UserSettingsMapper.KEY_CUE_WARMUP_RAMP_ENABLED to "yes",
            UserSettingsMapper.KEY_CUE_VOICE_PACK_ID to "../escape",
            UserSettingsMapper.KEY_CUE_VOLUME to "loud",
            UserSettingsMapper.KEY_CUE_MUSIC_BEHAVIOR to 77,
        )

        val result = UserSettingsMapper.fromMap(corruptedTypes)
        assertEquals(UserSettings(), result)
    }

    @Test
    fun `sanitize clamps invalid fields and preserves valid boundary values`() {
        val boundaryValid = UserSettings(
            thresholdPaceSecPerKm = 150.0,
            autoPauseSpeedThresholdMps = 0.0f,
            weeklyDistanceGoalMeters = 0.0,
            cueDistanceIntervalMeters = 1,
            cueTimeIntervalSeconds = 1,
            cueSpeechRate = 0.75f,
        )
        assertEquals(boundaryValid, UserSettingsMapper.sanitize(boundaryValid))

        val maxSpeechRate = UserSettings(cueSpeechRate = 1.5f)
        assertEquals(1.5f, UserSettingsMapper.sanitize(maxSpeechRate).cueSpeechRate, 0.0f)

        val invalid = UserSettings(
            thresholdPaceSecPerKm = -10.0,
            autoPauseSpeedThresholdMps = -2.0f,
            weeklyDistanceGoalMeters = -1.0,
            cueDistanceIntervalMeters = 0,
            cueTimeIntervalSeconds = -5,
            cueSpeechRate = 3.0f,
            cueVolume = 4.0f,
        )
        val sanitized = UserSettingsMapper.sanitize(invalid)
        assertEquals(300.0, sanitized.thresholdPaceSecPerKm, 0.0)
        assertEquals(0.0f, sanitized.autoPauseSpeedThresholdMps, 0.0f)
        assertEquals(0.0, sanitized.weeklyDistanceGoalMeters, 0.0)
        assertEquals(1, sanitized.cueDistanceIntervalMeters)
        assertEquals(1, sanitized.cueTimeIntervalSeconds)
        assertEquals(1.5f, sanitized.cueSpeechRate, 0.0f)
        assertEquals(2.0f, sanitized.cueVolume, 0.0f)
    }

    @Test
    fun `negative zero values normalize to positive zero for data class equality`() {
        val fromMap = UserSettingsMapper.fromMap(
            mapOf(
                UserSettingsMapper.KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS to -0.0f,
                UserSettingsMapper.KEY_WEEKLY_DISTANCE_GOAL_METERS to -0.0,
            ),
        )
        assertEquals(
            0,
            java.lang.Float.floatToRawIntBits(fromMap.autoPauseSpeedThresholdMps),
        )
        assertEquals(
            0L,
            java.lang.Double.doubleToRawLongBits(fromMap.weeklyDistanceGoalMeters),
        )

        val sanitized = UserSettingsMapper.sanitize(
            UserSettings(
                autoPauseSpeedThresholdMps = -0.0f,
                weeklyDistanceGoalMeters = -0.0,
            ),
        )
        assertEquals(
            UserSettings(autoPauseSpeedThresholdMps = 0.0f, weeklyDistanceGoalMeters = 0.0),
            sanitized,
        )
        assertEquals(
            0,
            java.lang.Float.floatToRawIntBits(sanitized.autoPauseSpeedThresholdMps),
        )
        assertEquals(
            0L,
            java.lang.Double.doubleToRawLongBits(sanitized.weeklyDistanceGoalMeters),
        )
    }

    @Test
    fun `enum storage parsers use Locale ROOT under Turkish locale`() {
        val previousLocale = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
        try {
            assertEquals(DistanceUnit.MILE, DistanceUnit.fromStorage("mile"))
            assertEquals(CueTriggerMode.TIME, CueTriggerMode.fromStorage("time"))
            assertEquals(VoiceGender.MALE, VoiceGender.fromStorage("male"))
            assertEquals(VoiceTone.CRISP, VoiceTone.fromStorage("crisp"))
            assertEquals(CueMusicBehavior.MIX, CueMusicBehavior.fromStorage("mix"))
            assertEquals(CueMusicBehavior.DUCK_MUSIC, CueMusicBehavior.fromStorage("duck_music"))
            assertEquals(CueMusicBehavior.PAUSE_MUSIC, CueMusicBehavior.fromStorage("pause_music"))
        } finally {
            java.util.Locale.setDefault(previousLocale)
        }
    }
}
