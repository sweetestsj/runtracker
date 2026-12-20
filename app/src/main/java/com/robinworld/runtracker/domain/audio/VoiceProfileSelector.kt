package com.robinworld.runtracker.domain.audio

import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.data.prefs.VoiceGender
import com.robinworld.runtracker.data.prefs.VoiceTone
import java.util.Locale

data class TtsVoiceDescriptor(
    val name: String,
    val languageTag: String,
    val isNetworkConnectionRequired: Boolean,
    val quality: Int = 300,
)

data class ResolvedVoiceProfile(
    val selectedVoiceName: String?,
    val pitch: Float,
    val speechRate: Float,
)

/**
 * Pure-Kotlin offline TTS voice selector and pitch/rate profile calculator.
 * Zero android.* / androidx.* imports; deterministic and fail-closed on invalid inputs.
 */
object VoiceProfileSelector {
    const val MIN_PITCH: Float = 0.65f
    const val MAX_PITCH: Float = 1.50f
    const val MIN_SPEECH_RATE: Float = 0.65f
    const val MAX_SPEECH_RATE: Float = 1.65f
    const val FEMALE_FALLBACK_PITCH_OFFSET: Float = 0.14f
    const val MALE_FALLBACK_PITCH_OFFSET: Float = -0.16f

    private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9]+")
    private val SAMSUNG_FEMALE_REGEX = Regex("^(?:smt[-_]?f\\d*|f\\d{2})$")
    private val SAMSUNG_MALE_REGEX = Regex("^(?:smt[-_]?m\\d*|m\\d{2})$")
    private val SAMSUNG_BOUNDARY_FEMALE_REGEX = Regex("(?:^|[-_])smt[-_]f(?:\\d+)?(?:$|[-_])")
    private val SAMSUNG_BOUNDARY_MALE_REGEX = Regex("(?:^|[-_])smt[-_]m(?:\\d+)?(?:$|[-_])")

    private val EXPLICIT_FEMALE_TOKENS = setOf("female", "woman", "girl", "feminine")
    private val EXPLICIT_MALE_TOKENS = setOf("male", "man", "boy", "masculine")

    private val GOOGLE_FEMALE_CODES = setOf("sfg", "tpf", "iob", "tpc", "iol")
    private val GOOGLE_MALE_CODES = setOf("tpd", "iom", "iog", "stm", "gbb", "gbd")

    fun resolve(
        availableVoices: List<TtsVoiceDescriptor>,
        gender: VoiceGender,
        tone: VoiceTone,
        baseSpeechRate: Float,
    ): ResolvedVoiceProfile {
        val cleanBaseRate = UserSettingsMapper.sanitizeCueSpeechRate(baseSpeechRate)
        val matchedVoice = if (gender == VoiceGender.DEFAULT) {
            null
        } else {
            selectBestMatchingVoice(availableVoices, gender)
        }

        val genderPitchOffset = when {
            gender == VoiceGender.DEFAULT -> 0f
            matchedVoice != null -> 0f
            gender == VoiceGender.FEMALE -> FEMALE_FALLBACK_PITCH_OFFSET
            gender == VoiceGender.MALE -> MALE_FALLBACK_PITCH_OFFSET
            else -> 0f
        }

        val rawPitch = tone.pitchMultiplier + genderPitchOffset
        val pitch = if (rawPitch.isFinite()) {
            rawPitch.coerceIn(MIN_PITCH, MAX_PITCH)
        } else {
            1.0f
        }

        val rawRate = cleanBaseRate * tone.rateMultiplier
        val speechRate = if (rawRate.isFinite()) {
            rawRate.coerceIn(MIN_SPEECH_RATE, MAX_SPEECH_RATE)
        } else {
            UserSettings.DEFAULT_CUE_SPEECH_RATE
        }

        return ResolvedVoiceProfile(
            selectedVoiceName = matchedVoice?.name,
            pitch = pitch,
            speechRate = speechRate,
        )
    }

    internal fun classifyGender(voiceName: String): VoiceGender? {
        val normalized = voiceName.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return null

        val tokens = normalized.split(TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
        val explicitFemale = tokens.any { it in EXPLICIT_FEMALE_TOKENS }
        val explicitMale = tokens.any { it in EXPLICIT_MALE_TOKENS }
        if (explicitFemale && explicitMale) return null
        if (explicitFemale) return VoiceGender.FEMALE
        if (explicitMale) return VoiceGender.MALE

        val patternFemale = tokens.any { it in GOOGLE_FEMALE_CODES || SAMSUNG_FEMALE_REGEX.matches(it) } ||
            SAMSUNG_BOUNDARY_FEMALE_REGEX.containsMatchIn(normalized)
        val patternMale = tokens.any { it in GOOGLE_MALE_CODES || SAMSUNG_MALE_REGEX.matches(it) } ||
            SAMSUNG_BOUNDARY_MALE_REGEX.containsMatchIn(normalized)

        if (patternFemale && patternMale) return null
        if (patternFemale) return VoiceGender.FEMALE
        if (patternMale) return VoiceGender.MALE

        // Samsung shorthand like "en_us_f00" or "en-us-f-local"
        val hasTrailingFemaleTag = Regex("(?:^|[-_])se[-_]?f(?:[-_]|$)").containsMatchIn(normalized)
        val hasTrailingMaleTag = Regex("(?:^|[-_])se[-_]?m(?:[-_]|$)").containsMatchIn(normalized)
        if (hasTrailingFemaleTag && hasTrailingMaleTag) return null
        if (hasTrailingFemaleTag) return VoiceGender.FEMALE
        if (hasTrailingMaleTag) return VoiceGender.MALE

        return null
    }

    internal fun sanitizePitch(pitch: Float): Float {
        if (!pitch.isFinite()) return 1.0f
        return pitch.coerceIn(MIN_PITCH, MAX_PITCH)
    }

    private fun selectBestMatchingVoice(
        availableVoices: List<TtsVoiceDescriptor>,
        targetGender: VoiceGender,
    ): TtsVoiceDescriptor? {
        return availableVoices
            .asSequence()
            .filter { !it.isNetworkConnectionRequired && it.name.isNotBlank() && isEnglish(it.languageTag) }
            .filter { classifyGender(it.name) == targetGender }
            .sortedWith(
                compareByDescending<TtsVoiceDescriptor> { it.quality }
                    .thenByDescending { isEnUs(it.languageTag) }
                    .thenBy { it.name },
            )
            .firstOrNull()
    }

    private fun isEnglish(languageTag: String): Boolean {
        val normalized = languageTag.trim().lowercase(Locale.ROOT)
        return normalized == "en" || normalized.startsWith("en-") || normalized.startsWith("en_")
    }

    private fun isEnUs(languageTag: String): Boolean {
        val normalized = languageTag.trim().lowercase(Locale.ROOT).replace('_', '-')
        return normalized == "en-us"
    }
}
