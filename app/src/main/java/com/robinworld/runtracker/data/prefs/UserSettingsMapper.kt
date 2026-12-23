package com.robinworld.runtracker.data.prefs

import com.robinworld.runtracker.domain.audio.CueVolumePolicy
import com.robinworld.runtracker.domain.audio.VoicePackManifest

/**
 * Pure, side-effect-free mapper and validator for [UserSettings].
 * Never throws on missing, wrong-type, non-finite, or out-of-range values.
 */
object UserSettingsMapper {
    const val KEY_DISTANCE_UNIT = "distance_unit"
    const val KEY_THRESHOLD_PACE_SEC_PER_KM = "threshold_pace_sec_per_km"
    const val KEY_AUTO_PAUSE_ENABLED = "auto_pause_enabled"
    const val KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS = "auto_pause_speed_threshold_mps"
    const val KEY_WEEKLY_DISTANCE_GOAL_METERS = "weekly_distance_goal_meters"
    const val KEY_KEEP_SCREEN_ON_WHILE_RECORDING = "keep_screen_on_while_recording"
    const val KEY_AUDIO_CUES_ENABLED = "audio_cues_enabled"
    const val KEY_CUE_TRIGGER_MODE = "cue_trigger_mode"
    const val KEY_CUE_DISTANCE_INTERVAL_METERS = "cue_distance_interval_meters"
    const val KEY_CUE_TIME_INTERVAL_SECONDS = "cue_time_interval_seconds"
    const val KEY_CUE_SPEAK_DISTANCE = "cue_speak_distance"
    const val KEY_CUE_SPEAK_DURATION = "cue_speak_duration"
    const val KEY_CUE_SPEAK_INTERVAL_PACE = "cue_speak_interval_pace"
    const val KEY_CUE_SPEAK_AVG_PACE = "cue_speak_avg_pace"
    const val KEY_CUE_SPEAK_CURRENT_PACE = "cue_speak_current_pace"
    const val KEY_CUE_SPEAK_ELEVATION_GAIN = "cue_speak_elevation_gain"
    const val KEY_CUE_SPEAK_RUN_EVENTS = "cue_speak_run_events"
    const val KEY_CUE_SPEECH_RATE = "cue_speech_rate"
    const val KEY_CUE_VOICE_GENDER = "cue_voice_gender"
    const val KEY_CUE_VOICE_TONE = "cue_voice_tone"
    const val KEY_CUE_WARMUP_RAMP_ENABLED = "cue_warmup_ramp_enabled"
    const val KEY_CUE_VOICE_PACK_ID = "cue_voice_pack_id"
    const val KEY_CUE_VOLUME = "cue_volume"
    const val KEY_CUE_MUSIC_BEHAVIOR = "cue_music_behavior"

    const val MIN_CUE_DISTANCE_INTERVAL_METERS = 1
    const val MIN_CUE_TIME_INTERVAL_SECONDS = 1
    const val MIN_CUE_SPEECH_RATE = 0.75f
    const val MAX_CUE_SPEECH_RATE = 1.5f
    const val MIN_CUE_VOLUME = CueVolumePolicy.MIN_VOLUME
    const val MAX_CUE_VOLUME = CueVolumePolicy.MAX_VOLUME
    const val MIN_WEEKLY_DISTANCE_GOAL_METERS = 0.0
    const val MIN_AUTO_PAUSE_SPEED_THRESHOLD_MPS = 0.0f

    fun fromMap(raw: Map<String, Any?>): UserSettings {
        val defaults = UserSettings()
        return UserSettings(
            distanceUnit = DistanceUnit.fromStorage(raw[KEY_DISTANCE_UNIT] as? String),
            thresholdPaceSecPerKm = sanitizeThresholdPaceSecPerKm(
                raw[KEY_THRESHOLD_PACE_SEC_PER_KM] as? Double
                    ?: defaults.thresholdPaceSecPerKm,
            ),
            autoPauseEnabled = raw[KEY_AUTO_PAUSE_ENABLED] as? Boolean
                ?: defaults.autoPauseEnabled,
            autoPauseSpeedThresholdMps = sanitizeAutoPauseSpeedThresholdMps(
                raw[KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS] as? Float
                    ?: defaults.autoPauseSpeedThresholdMps,
            ),
            weeklyDistanceGoalMeters = sanitizeWeeklyDistanceGoalMeters(
                raw[KEY_WEEKLY_DISTANCE_GOAL_METERS] as? Double
                    ?: defaults.weeklyDistanceGoalMeters,
            ),
            keepScreenOnWhileRecording = raw[KEY_KEEP_SCREEN_ON_WHILE_RECORDING] as? Boolean
                ?: defaults.keepScreenOnWhileRecording,
            audioCuesEnabled = raw[KEY_AUDIO_CUES_ENABLED] as? Boolean
                ?: defaults.audioCuesEnabled,
            cueTriggerMode = CueTriggerMode.fromStorage(raw[KEY_CUE_TRIGGER_MODE] as? String),
            cueDistanceIntervalMeters = sanitizeCueDistanceIntervalMeters(
                raw[KEY_CUE_DISTANCE_INTERVAL_METERS] as? Int
                    ?: defaults.cueDistanceIntervalMeters,
            ),
            cueTimeIntervalSeconds = sanitizeCueTimeIntervalSeconds(
                raw[KEY_CUE_TIME_INTERVAL_SECONDS] as? Int
                    ?: defaults.cueTimeIntervalSeconds,
            ),
            cueSpeakDistance = raw[KEY_CUE_SPEAK_DISTANCE] as? Boolean
                ?: defaults.cueSpeakDistance,
            cueSpeakDuration = raw[KEY_CUE_SPEAK_DURATION] as? Boolean
                ?: defaults.cueSpeakDuration,
            cueSpeakIntervalPace = raw[KEY_CUE_SPEAK_INTERVAL_PACE] as? Boolean
                ?: defaults.cueSpeakIntervalPace,
            cueSpeakAvgPace = raw[KEY_CUE_SPEAK_AVG_PACE] as? Boolean
                ?: defaults.cueSpeakAvgPace,
            cueSpeakCurrentPace = raw[KEY_CUE_SPEAK_CURRENT_PACE] as? Boolean
                ?: defaults.cueSpeakCurrentPace,
            cueSpeakElevationGain = raw[KEY_CUE_SPEAK_ELEVATION_GAIN] as? Boolean
                ?: defaults.cueSpeakElevationGain,
            cueSpeakRunEvents = raw[KEY_CUE_SPEAK_RUN_EVENTS] as? Boolean
                ?: defaults.cueSpeakRunEvents,
            cueSpeechRate = sanitizeCueSpeechRate(
                raw[KEY_CUE_SPEECH_RATE] as? Float
                    ?: defaults.cueSpeechRate,
            ),
            cueVoiceGender = VoiceGender.fromStorage(raw[KEY_CUE_VOICE_GENDER] as? String),
            cueVoiceTone = VoiceTone.fromStorage(raw[KEY_CUE_VOICE_TONE] as? String),
            cueWarmupRampEnabled = raw[KEY_CUE_WARMUP_RAMP_ENABLED] as? Boolean
                ?: defaults.cueWarmupRampEnabled,
            cueVoicePackId = sanitizeCueVoicePackId(raw[KEY_CUE_VOICE_PACK_ID] as? String),
            cueVolume = sanitizeCueVolume(
                raw[KEY_CUE_VOLUME] as? Float
                    ?: defaults.cueVolume,
            ),
            cueMusicBehavior = CueMusicBehavior.fromStorage(raw[KEY_CUE_MUSIC_BEHAVIOR] as? String),
        )
    }

    fun sanitize(settings: UserSettings): UserSettings = settings.copy(
        thresholdPaceSecPerKm = sanitizeThresholdPaceSecPerKm(settings.thresholdPaceSecPerKm),
        autoPauseSpeedThresholdMps = sanitizeAutoPauseSpeedThresholdMps(
            settings.autoPauseSpeedThresholdMps,
        ),
        weeklyDistanceGoalMeters = sanitizeWeeklyDistanceGoalMeters(
            settings.weeklyDistanceGoalMeters,
        ),
        cueDistanceIntervalMeters = sanitizeCueDistanceIntervalMeters(
            settings.cueDistanceIntervalMeters,
        ),
        cueTimeIntervalSeconds = sanitizeCueTimeIntervalSeconds(settings.cueTimeIntervalSeconds),
        cueSpeechRate = sanitizeCueSpeechRate(settings.cueSpeechRate),
        cueVoicePackId = sanitizeCueVoicePackId(settings.cueVoicePackId),
        cueVolume = sanitizeCueVolume(settings.cueVolume),
    )

    fun sanitizeThresholdPaceSecPerKm(value: Double): Double {
        if (!value.isFinite() || value <= 0.0) {
            return UserSettings.DEFAULT_THRESHOLD_PACE_SEC_PER_KM
        }
        return value
    }

    fun sanitizeAutoPauseSpeedThresholdMps(value: Float): Float {
        if (!value.isFinite()) {
            return UserSettings.DEFAULT_AUTO_PAUSE_SPEED_THRESHOLD_MPS
        }
        return if (value <= MIN_AUTO_PAUSE_SPEED_THRESHOLD_MPS) 0.0f else value
    }

    fun sanitizeWeeklyDistanceGoalMeters(value: Double): Double {
        if (!value.isFinite()) {
            return UserSettings.DEFAULT_WEEKLY_DISTANCE_GOAL_METERS
        }
        return if (value <= MIN_WEEKLY_DISTANCE_GOAL_METERS) 0.0 else value
    }

    fun sanitizeCueDistanceIntervalMeters(value: Int): Int {
        return value.coerceAtLeast(MIN_CUE_DISTANCE_INTERVAL_METERS)
    }

    fun sanitizeCueTimeIntervalSeconds(value: Int): Int {
        return value.coerceAtLeast(MIN_CUE_TIME_INTERVAL_SECONDS)
    }

    fun sanitizeCueSpeechRate(value: Float): Float {
        if (!value.isFinite()) {
            return UserSettings.DEFAULT_CUE_SPEECH_RATE
        }
        return value.coerceIn(MIN_CUE_SPEECH_RATE, MAX_CUE_SPEECH_RATE)
    }

    fun sanitizeCueVoicePackId(raw: String?): String? {
        return VoicePackManifest.sanitizePackId(raw)
    }

    fun sanitizeCueVolume(value: Float): Float {
        if (!value.isFinite()) {
            return UserSettings.DEFAULT_CUE_VOLUME
        }
        return value.coerceIn(MIN_CUE_VOLUME, MAX_CUE_VOLUME)
    }
}
