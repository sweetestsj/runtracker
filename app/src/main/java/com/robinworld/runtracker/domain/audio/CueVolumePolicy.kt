package com.robinworld.runtracker.domain.audio

import kotlin.math.roundToInt

/**
 * Resolved playback gain for voice cues:
 * - [normalizedVolume] in `[0.5f, 1.0f]` for `TextToSpeech.Engine.KEY_PARAM_VOLUME` / `MediaPlayer.setVolume`
 * - [loudnessBoostMb] in `[0, 1200]` millibels for Android `LoudnessEnhancer.setTargetGain`
 * - [boostDb] in `[0.0, 12.0]` decibels for UI display
 */
data class ResolvedCueAudioGain(
    val normalizedVolume: Float,
    val loudnessBoostMb: Int,
    val boostDb: Double,
)

/**
 * Pure-Kotlin volume and loudness-boost policy for voice cues.
 * Zero android.* / androidx.* / org.json.* imports; deterministic and fail-closed.
 */
object CueVolumePolicy {
    const val MIN_VOLUME: Float = 0.5f
    const val MAX_VOLUME: Float = 2.0f
    const val DEFAULT_VOLUME: Float = 1.5f
    const val MAX_BOOST_DB: Double = 12.0
    const val MAX_BOOST_MB: Int = 1200

    fun sanitizeVolume(cueVolume: Float): Float {
        if (!cueVolume.isFinite()) {
            return DEFAULT_VOLUME
        }
        return cueVolume.coerceIn(MIN_VOLUME, MAX_VOLUME)
    }

    fun resolve(cueVolume: Float): ResolvedCueAudioGain {
        val clean = sanitizeVolume(cueVolume)
        return if (clean <= 1.0f) {
            ResolvedCueAudioGain(
                normalizedVolume = clean,
                loudnessBoostMb = 0,
                boostDb = 0.0,
            )
        } else {
            val boostDb = ((clean.toDouble() - 1.0) * MAX_BOOST_DB).coerceIn(0.0, MAX_BOOST_DB)
            val loudnessBoostMb = (boostDb * 100.0).roundToInt().coerceIn(0, MAX_BOOST_MB)
            ResolvedCueAudioGain(
                normalizedVolume = 1.0f,
                loudnessBoostMb = loudnessBoostMb,
                boostDb = boostDb,
            )
        }
    }
}
