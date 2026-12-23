package com.robinworld.runtracker.data.prefs

import java.util.Locale

enum class DistanceUnit {
    KM,
    MILE;

    companion object {
        fun fromStorage(raw: String?): DistanceUnit {
            val normalized = raw?.trim()?.uppercase(Locale.ROOT) ?: return KM
            return entries.firstOrNull { it.name == normalized } ?: KM
        }
    }
}

enum class CueTriggerMode {
    DISTANCE,
    TIME,
    OFF;

    companion object {
        fun fromStorage(raw: String?): CueTriggerMode {
            val normalized = raw?.trim()?.uppercase(Locale.ROOT) ?: return DISTANCE
            return entries.firstOrNull { it.name == normalized } ?: DISTANCE
        }
    }
}

enum class VoiceGender {
    DEFAULT,
    FEMALE,
    MALE;

    companion object {
        fun fromStorage(raw: String?): VoiceGender {
            val normalized = raw?.trim()?.uppercase(Locale.ROOT) ?: return DEFAULT
            return entries.firstOrNull { it.name == normalized } ?: DEFAULT
        }
    }
}

enum class VoiceTone(
    val pitchMultiplier: Float,
    val rateMultiplier: Float,
) {
    NEUTRAL(1.00f, 1.00f),
    ENERGETIC(1.12f, 1.08f),
    CALM(0.92f, 0.92f),
    DEEP_COACH(0.80f, 0.96f),
    CRISP(1.18f, 1.02f);

    companion object {
        fun fromStorage(raw: String?): VoiceTone {
            val normalized = raw?.trim()?.uppercase(Locale.ROOT) ?: return NEUTRAL
            return entries.firstOrNull { it.name == normalized } ?: NEUTRAL
        }
    }
}

enum class CueMusicBehavior {
    PAUSE_MUSIC,
    DUCK_MUSIC,
    MIX;

    companion object {
        fun fromStorage(raw: String?): CueMusicBehavior {
            val normalized = raw?.trim()?.uppercase(Locale.ROOT) ?: return PAUSE_MUSIC
            return entries.firstOrNull { it.name == normalized } ?: PAUSE_MUSIC
        }
    }
}

data class UserSettings(
    val distanceUnit: DistanceUnit = DistanceUnit.KM,
    val thresholdPaceSecPerKm: Double = DEFAULT_THRESHOLD_PACE_SEC_PER_KM,
    val autoPauseEnabled: Boolean = true,
    val autoPauseSpeedThresholdMps: Float = DEFAULT_AUTO_PAUSE_SPEED_THRESHOLD_MPS,
    val weeklyDistanceGoalMeters: Double = DEFAULT_WEEKLY_DISTANCE_GOAL_METERS,
    val keepScreenOnWhileRecording: Boolean = false,
    val audioCuesEnabled: Boolean = true,
    val cueTriggerMode: CueTriggerMode = CueTriggerMode.DISTANCE,
    val cueDistanceIntervalMeters: Int = DEFAULT_CUE_DISTANCE_INTERVAL_METERS,
    val cueTimeIntervalSeconds: Int = DEFAULT_CUE_TIME_INTERVAL_SECONDS,
    val cueSpeakDistance: Boolean = true,
    val cueSpeakDuration: Boolean = true,
    val cueSpeakIntervalPace: Boolean = true,
    val cueSpeakAvgPace: Boolean = true,
    val cueSpeakCurrentPace: Boolean = false,
    val cueSpeakElevationGain: Boolean = false,
    val cueSpeakRunEvents: Boolean = true,
    val cueSpeechRate: Float = DEFAULT_CUE_SPEECH_RATE,
    val cueVoiceGender: VoiceGender = VoiceGender.DEFAULT,
    val cueVoiceTone: VoiceTone = VoiceTone.NEUTRAL,
    val cueWarmupRampEnabled: Boolean = true,
    val cueVoicePackId: String? = null,
    val cueVolume: Float = DEFAULT_CUE_VOLUME,
    val cueMusicBehavior: CueMusicBehavior = CueMusicBehavior.PAUSE_MUSIC,
) {
    companion object {
        const val DEFAULT_THRESHOLD_PACE_SEC_PER_KM: Double = 300.0
        const val DEFAULT_AUTO_PAUSE_SPEED_THRESHOLD_MPS: Float = 0.8f
        const val DEFAULT_WEEKLY_DISTANCE_GOAL_METERS: Double = 30_000.0
        const val DEFAULT_CUE_DISTANCE_INTERVAL_METERS: Int = 500
        const val DEFAULT_CUE_TIME_INTERVAL_SECONDS: Int = 120
        const val DEFAULT_CUE_SPEECH_RATE: Float = 1.0f
        const val DEFAULT_CUE_VOLUME: Float = 1.5f
    }
}
