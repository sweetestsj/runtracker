package com.robinworld.runtracker.domain.audio

import com.robinworld.runtracker.data.prefs.VoiceGender
import com.robinworld.runtracker.data.prefs.VoiceTone
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceProfileSelectorTest {

    @Test
    fun `matches Google TTS female and male offline English voice codes`() {
        val googleVoices = listOf(
            TtsVoiceDescriptor("en-us-x-sfg-local", "en-US", isNetworkConnectionRequired = false, quality = 300),
            TtsVoiceDescriptor("en-us-x-tpf-local", "en-US", isNetworkConnectionRequired = false, quality = 400),
            TtsVoiceDescriptor("en-us-x-iob-local", "en-US", isNetworkConnectionRequired = false, quality = 300),
            TtsVoiceDescriptor("en-us-x-tpc-local", "en-US", isNetworkConnectionRequired = false, quality = 300),
            TtsVoiceDescriptor("en-us-x-iol-local", "en-US", isNetworkConnectionRequired = false, quality = 300),
            TtsVoiceDescriptor("en-us-x-tpd-local", "en-US", isNetworkConnectionRequired = false, quality = 400),
            TtsVoiceDescriptor("en-us-x-iom-local", "en-US", isNetworkConnectionRequired = false, quality = 300),
            TtsVoiceDescriptor("en-us-x-iog-local", "en-US", isNetworkConnectionRequired = false, quality = 300),
            TtsVoiceDescriptor("en-us-x-stm-local", "en-US", isNetworkConnectionRequired = false, quality = 300),
            TtsVoiceDescriptor("en-gb-x-gbb-local", "en-GB", isNetworkConnectionRequired = false, quality = 350),
            TtsVoiceDescriptor("en-gb-x-gbd-local", "en-GB", isNetworkConnectionRequired = false, quality = 350),
        )

        val female = VoiceProfileSelector.resolve(googleVoices, VoiceGender.FEMALE, VoiceTone.NEUTRAL, 1.0f)
        assertEquals("en-us-x-tpf-local", female.selectedVoiceName)
        assertEquals(1.0f, female.pitch, 1e-5f)
        assertEquals(1.0f, female.speechRate, 1e-5f)

        val male = VoiceProfileSelector.resolve(googleVoices, VoiceGender.MALE, VoiceTone.NEUTRAL, 1.0f)
        assertEquals("en-us-x-tpd-local", male.selectedVoiceName)
        assertEquals(1.0f, male.pitch, 1e-5f)
        assertEquals(1.0f, male.speechRate, 1e-5f)

        listOf("sfg", "tpf", "iob", "tpc", "iol").forEach { code ->
            assertEquals(VoiceGender.FEMALE, VoiceProfileSelector.classifyGender("en-us-x-$code-local"))
        }
        listOf("tpd", "iom", "iog", "stm", "gbb", "gbd").forEach { code ->
            assertEquals(VoiceGender.MALE, VoiceProfileSelector.classifyGender("en-us-x-$code-local"))
        }
    }

    @Test
    fun `matches explicit tokens and Samsung TTS patterns without false substring collisions`() {
        assertEquals(VoiceGender.FEMALE, VoiceProfileSelector.classifyGender("en-US-female-natural"))
        assertEquals(VoiceGender.MALE, VoiceProfileSelector.classifyGender("en-US-male-natural"))
        assertEquals(VoiceGender.FEMALE, VoiceProfileSelector.classifyGender("en-US-woman-1"))
        assertEquals(VoiceGender.MALE, VoiceProfileSelector.classifyGender("en-US-man-1"))
        assertEquals(VoiceGender.FEMALE, VoiceProfileSelector.classifyGender("en-US-SMTf00"))
        assertEquals(VoiceGender.MALE, VoiceProfileSelector.classifyGender("en-US-SMTm00"))
        assertEquals(VoiceGender.FEMALE, VoiceProfileSelector.classifyGender("en-US-smt-f01"))
        assertEquals(VoiceGender.MALE, VoiceProfileSelector.classifyGender("en-US-smt-m02"))
        assertEquals(VoiceGender.FEMALE, VoiceProfileSelector.classifyGender("en_US_f00"))
        assertEquals(VoiceGender.MALE, VoiceProfileSelector.classifyGender("en_US_m01"))

        // Ambiguous or non-matching names fail closed to null (triggering pitch fallback)
        assertNull(VoiceProfileSelector.classifyGender("en-US-language"))
        assertNull(VoiceProfileSelector.classifyGender("en-us-smt-foo"))
        assertNull(VoiceProfileSelector.classifyGender("en-us-smt-max"))
        assertNull(VoiceProfileSelector.classifyGender("en-US-female-male-mixed"))
        assertNull(VoiceProfileSelector.classifyGender(""))
    }

    @Test
    fun `filters out network and non-English voices and prefers highest quality then en-US`() {
        val voices = listOf(
            TtsVoiceDescriptor("en-us-female-high-net", "en-US", isNetworkConnectionRequired = true, quality = 500),
            TtsVoiceDescriptor("fr-fr-female-high-local", "fr-FR", isNetworkConnectionRequired = false, quality = 500),
            TtsVoiceDescriptor("en-gb-female-local", "en-GB", isNetworkConnectionRequired = false, quality = 400),
            TtsVoiceDescriptor("en-us-female-local", "en-US", isNetworkConnectionRequired = false, quality = 400),
            TtsVoiceDescriptor("en-au-male-hq", "en-AU", isNetworkConnectionRequired = false, quality = 450),
            TtsVoiceDescriptor("en-us-male-std", "en-US", isNetworkConnectionRequired = false, quality = 300),
        )

        val female = VoiceProfileSelector.resolve(voices, VoiceGender.FEMALE, VoiceTone.NEUTRAL, 1.0f)
        // Same quality 400 -> en-US wins over en-GB; network & fr-FR ignored
        assertEquals("en-us-female-local", female.selectedVoiceName)

        val male = VoiceProfileSelector.resolve(voices, VoiceGender.MALE, VoiceTone.NEUTRAL, 1.0f)
        // Higher quality 450 wins over 300
        assertEquals("en-au-male-hq", male.selectedVoiceName)
    }

    @Test
    fun `DEFAULT gender keeps system voice with zero pitch offset and missing gender voice uses distinct pitch fallback`() {
        val voices = listOf(
            TtsVoiceDescriptor("en-us-x-sfg-local", "en-US", isNetworkConnectionRequired = false, quality = 400),
        )

        val defaultProfile = VoiceProfileSelector.resolve(voices, VoiceGender.DEFAULT, VoiceTone.NEUTRAL, 1.0f)
        assertNull(defaultProfile.selectedVoiceName)
        assertEquals(1.0f, defaultProfile.pitch, 1e-5f)
        assertEquals(1.0f, defaultProfile.speechRate, 1e-5f)

        val noMatchVoices = emptyList<TtsVoiceDescriptor>()
        val femaleFallback = VoiceProfileSelector.resolve(noMatchVoices, VoiceGender.FEMALE, VoiceTone.NEUTRAL, 1.0f)
        val maleFallback = VoiceProfileSelector.resolve(noMatchVoices, VoiceGender.MALE, VoiceTone.NEUTRAL, 1.0f)
        assertNull(femaleFallback.selectedVoiceName)
        assertNull(maleFallback.selectedVoiceName)
        assertEquals(1.14f, femaleFallback.pitch, 1e-5f)
        assertEquals(0.84f, maleFallback.pitch, 1e-5f)
        assertTrue(femaleFallback.pitch - maleFallback.pitch >= 0.29f)
    }

    @Test
    fun `applies all tone multipliers clamps pitch and rate and fails closed on non-finite base rate`() {
        val none = emptyList<TtsVoiceDescriptor>()

        val neutral = VoiceProfileSelector.resolve(none, VoiceGender.DEFAULT, VoiceTone.NEUTRAL, 1.0f)
        assertEquals(1.00f, neutral.pitch, 1e-5f)
        assertEquals(1.00f, neutral.speechRate, 1e-5f)

        val energetic = VoiceProfileSelector.resolve(none, VoiceGender.DEFAULT, VoiceTone.ENERGETIC, 1.0f)
        assertEquals(1.12f, energetic.pitch, 1e-5f)
        assertEquals(1.08f, energetic.speechRate, 1e-5f)

        val calm = VoiceProfileSelector.resolve(none, VoiceGender.DEFAULT, VoiceTone.CALM, 1.0f)
        assertEquals(0.92f, calm.pitch, 1e-5f)
        assertEquals(0.92f, calm.speechRate, 1e-5f)

        val deepCoach = VoiceProfileSelector.resolve(none, VoiceGender.DEFAULT, VoiceTone.DEEP_COACH, 1.0f)
        assertEquals(0.80f, deepCoach.pitch, 1e-5f)
        assertEquals(0.96f, deepCoach.speechRate, 1e-5f)

        val crisp = VoiceProfileSelector.resolve(none, VoiceGender.DEFAULT, VoiceTone.CRISP, 1.0f)
        assertEquals(1.18f, crisp.pitch, 1e-5f)
        assertEquals(1.02f, crisp.speechRate, 1e-5f)

        // Clamps low pitch: 0.80 - 0.16 = 0.64 -> 0.65
        val clampedLowPitch = VoiceProfileSelector.resolve(none, VoiceGender.MALE, VoiceTone.DEEP_COACH, 0.75f)
        assertEquals(0.65f, clampedLowPitch.pitch, 1e-5f)
        assertEquals(0.72f, clampedLowPitch.speechRate, 1e-5f)

        // High base rate sanitized to 1.50 * 1.08 = 1.62 (<= 1.65)
        val clampedHighRate = VoiceProfileSelector.resolve(none, VoiceGender.FEMALE, VoiceTone.ENERGETIC, 5.0f)
        assertEquals(1.26f, clampedHighRate.pitch, 1e-5f)
        assertEquals(1.62f, clampedHighRate.speechRate, 1e-5f)

        // Non-finite base rate fails closed to default 1.0f before multiplying tone rate
        val nanRate = VoiceProfileSelector.resolve(none, VoiceGender.DEFAULT, VoiceTone.CALM, Float.NaN)
        assertEquals(0.92f, nanRate.speechRate, 1e-5f)
        val infRate = VoiceProfileSelector.resolve(none, VoiceGender.DEFAULT, VoiceTone.ENERGETIC, Float.POSITIVE_INFINITY)
        assertEquals(1.08f, infRate.speechRate, 1e-5f)

        // sanitizePitch clamps and fails closed on non-finite values
        assertEquals(1.0f, VoiceProfileSelector.sanitizePitch(Float.NaN), 1e-5f)
        assertEquals(1.0f, VoiceProfileSelector.sanitizePitch(Float.NEGATIVE_INFINITY), 1e-5f)
        assertEquals(0.65f, VoiceProfileSelector.sanitizePitch(0.1f), 1e-5f)
        assertEquals(1.50f, VoiceProfileSelector.sanitizePitch(3.0f), 1e-5f)
    }

    @Test
    fun `Turkish locale does not break classification or language filtering`() {
        val prev = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("tr-TR"))
        try {
            val voices = listOf(
                TtsVoiceDescriptor("en-US-x-iob-local", "en-US", isNetworkConnectionRequired = false, quality = 300),
            )
            val resolved = VoiceProfileSelector.resolve(voices, VoiceGender.FEMALE, VoiceTone.CRISP, 1.0f)
            assertEquals("en-US-x-iob-local", resolved.selectedVoiceName)
        } finally {
            Locale.setDefault(prev)
        }
    }
}
