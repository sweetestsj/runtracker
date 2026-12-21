package com.robinworld.runtracker.domain.audio

import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.gps.GeoMath
import kotlin.math.roundToLong

sealed interface VoicePlaybackStep {
    data class PlayClip(val clipKey: String) : VoicePlaybackStep
    data class Pause(val durationMs: Long) : VoicePlaybackStep
}

/**
 * Pure-Kotlin planner converting live announcements and run events into canonical
 * offline voice clip playback sequences. Returns null whenever any requested field
 * is unsupported by clip splicing or any required clip key is missing, allowing
 * callers to fall back seamlessly to Android TTS.
 */
object VoiceClipSequencePlanner {

    fun planAnnouncement(
        announcement: CueAnnouncement,
        settings: UserSettings,
        availableKeys: Set<String>,
    ): List<VoicePlaybackStep>? {
        if (settings.cueSpeakDuration || settings.cueSpeakElevationGain) return null
        if (availableKeys.isEmpty()) return null

        val distanceSteps = if (settings.cueSpeakDistance) {
            planDistanceSteps(
                distanceMeters = announcement.distanceMeters,
                unit = settings.distanceUnit,
            ) ?: return null
        } else {
            emptyList()
        }

        val followUpSteps = ArrayList<VoicePlaybackStep>(18)

        if (settings.cueSpeakIntervalPace) {
            val paceSteps = planPaceStepsOrSkip(
                labelKey = CanonicalVoiceClipKeys.SPLIT_PACE,
                paceSecPerKm = announcement.intervalPaceSecPerKm,
                unit = settings.distanceUnit,
            ) ?: return null
            followUpSteps.addAll(paceSteps)
        }

        if (settings.cueSpeakAvgPace) {
            val paceSteps = planPaceStepsOrSkip(
                labelKey = CanonicalVoiceClipKeys.AVERAGE_PACE,
                paceSecPerKm = announcement.avgPaceSecPerKm,
                unit = settings.distanceUnit,
            ) ?: return null
            followUpSteps.addAll(paceSteps)
        }

        if (settings.cueSpeakCurrentPace) {
            val paceSteps = planPaceStepsOrSkip(
                labelKey = CanonicalVoiceClipKeys.CURRENT_PACE,
                paceSecPerKm = announcement.currentPaceSecPerKm,
                unit = settings.distanceUnit,
            ) ?: return null
            followUpSteps.addAll(paceSteps)
        }

        if (distanceSteps.isEmpty() && followUpSteps.isEmpty()) return null

        val result = ArrayList<VoicePlaybackStep>(distanceSteps.size + followUpSteps.size + 1)
        result.addAll(distanceSteps)
        if (distanceSteps.isNotEmpty() && followUpSteps.isNotEmpty()) {
            result.add(VoicePlaybackStep.Pause(CuePhraseFormatter.SHORT_PAUSE_MS))
        }
        result.addAll(followUpSteps)

        val allAvailable = result.all { step ->
            step !is VoicePlaybackStep.PlayClip || step.clipKey in availableKeys
        }
        return if (allAvailable) result else null
    }

    fun planRunEvent(
        event: RunEventType,
        settings: UserSettings,
        availableKeys: Set<String>,
    ): List<VoicePlaybackStep>? {
        if (!settings.audioCuesEnabled || !settings.cueSpeakRunEvents) return null
        val key = when (event) {
            RunEventType.START -> CanonicalVoiceClipKeys.RUN_STARTED
            RunEventType.PAUSE -> CanonicalVoiceClipKeys.RUN_PAUSED
            RunEventType.RESUME -> CanonicalVoiceClipKeys.RUN_RESUMED
            RunEventType.AUTO_PAUSE -> CanonicalVoiceClipKeys.AUTO_PAUSED
            RunEventType.AUTO_RESUME -> CanonicalVoiceClipKeys.RESUMED
            RunEventType.FINISH -> CanonicalVoiceClipKeys.RUN_COMPLETED
        }
        return if (key in availableKeys) listOf(VoicePlaybackStep.PlayClip(key)) else null
    }

    private fun planDistanceSteps(
        distanceMeters: Double,
        unit: DistanceUnit,
    ): List<VoicePlaybackStep>? {
        if (!distanceMeters.isFinite() || distanceMeters < 0.0) return null
        val scaled = when (unit) {
            // Divide by 10.0 directly to match CuePhraseFormatter and avoid IEEE-754 drift at 1005m
            DistanceUnit.KM -> distanceMeters / 10.0
            DistanceUnit.MILE -> (distanceMeters / GeoMath.METERS_PER_MILE) * 100.0
        }
        if (!scaled.isFinite() || scaled < 0.0 || scaled >= Long.MAX_VALUE.toDouble()) return null
        val hundredths = scaled.roundToLong()
        val whole = hundredths / 100L
        val frac = hundredths % 100L
        val wholeKey = CanonicalVoiceClipKeys.numberKey(whole) ?: return null

        val unitKey = when (unit) {
            DistanceUnit.KM -> if (whole == 1L && frac == 0L) {
                CanonicalVoiceClipKeys.KILOMETER_IN
            } else {
                CanonicalVoiceClipKeys.KILOMETERS_IN
            }
            DistanceUnit.MILE -> if (whole == 1L && frac == 0L) {
                CanonicalVoiceClipKeys.MILE_IN
            } else {
                CanonicalVoiceClipKeys.MILES_IN
            }
        }

        val steps = ArrayList<VoicePlaybackStep>(5)
        if (frac == 0L) {
            steps.add(VoicePlaybackStep.PlayClip(wholeKey))
            steps.add(VoicePlaybackStep.PlayClip(unitKey))
            return steps
        }

        if (whole > 0L) {
            steps.add(VoicePlaybackStep.PlayClip(wholeKey))
        }
        steps.add(VoicePlaybackStep.PlayClip(CanonicalVoiceClipKeys.POINT))

        when {
            frac % 10L == 0L -> {
                val tenthsKey = CanonicalVoiceClipKeys.numberKey(frac / 10L) ?: return null
                steps.add(VoicePlaybackStep.PlayClip(tenthsKey))
            }
            frac in 1L..9L -> {
                steps.add(VoicePlaybackStep.PlayClip(CanonicalVoiceClipKeys.numberKey(0)!!))
                val digitKey = CanonicalVoiceClipKeys.numberKey(frac) ?: return null
                steps.add(VoicePlaybackStep.PlayClip(digitKey))
            }
            else -> {
                val fracKey = CanonicalVoiceClipKeys.numberKey(frac) ?: return null
                steps.add(VoicePlaybackStep.PlayClip(fracKey))
            }
        }
        steps.add(VoicePlaybackStep.PlayClip(unitKey))
        return steps
    }

    /**
     * Returns emptyList() when pace is absent/non-positive (matching CuePhraseFormatter),
     * or null when a valid pace requires a number > 59 that canonical clips cannot represent.
     */
    private fun planPaceStepsOrSkip(
        labelKey: String,
        paceSecPerKm: Double?,
        unit: DistanceUnit,
    ): List<VoicePlaybackStep>? {
        if (paceSecPerKm == null || !paceSecPerKm.isFinite() || paceSecPerKm <= 0.0) {
            return emptyList()
        }
        val paceInUnitSec = when (unit) {
            DistanceUnit.KM -> paceSecPerKm
            DistanceUnit.MILE -> paceSecPerKm * (GeoMath.METERS_PER_MILE / GeoMath.METERS_PER_KM)
        }
        if (!paceInUnitSec.isFinite() || paceInUnitSec <= 0.0 || paceInUnitSec >= Long.MAX_VALUE.toDouble()) {
            return emptyList()
        }

        val roundedSec = paceInUnitSec.roundToLong().coerceAtLeast(1L)
        val minutes = roundedSec / 60L
        val seconds = roundedSec % 60L

        val steps = ArrayList<VoicePlaybackStep>(6)
        steps.add(VoicePlaybackStep.PlayClip(labelKey))

        if (minutes > 0L) {
            val minKey = CanonicalVoiceClipKeys.numberKey(minutes) ?: return null
            steps.add(VoicePlaybackStep.PlayClip(minKey))
            steps.add(
                VoicePlaybackStep.PlayClip(
                    if (minutes == 1L) CanonicalVoiceClipKeys.MINUTE else CanonicalVoiceClipKeys.MINUTES,
                ),
            )
        }

        if (seconds > 0L) {
            val secKey = CanonicalVoiceClipKeys.numberKey(seconds) ?: return null
            steps.add(VoicePlaybackStep.PlayClip(secKey))
            steps.add(
                VoicePlaybackStep.PlayClip(
                    if (seconds == 1L) CanonicalVoiceClipKeys.SECOND else CanonicalVoiceClipKeys.SECONDS,
                ),
            )
        }

        steps.add(
            VoicePlaybackStep.PlayClip(
                if (unit == DistanceUnit.KM) {
                    CanonicalVoiceClipKeys.PER_KILOMETER
                } else {
                    CanonicalVoiceClipKeys.PER_MILE
                },
            ),
        )
        return steps
    }
}
