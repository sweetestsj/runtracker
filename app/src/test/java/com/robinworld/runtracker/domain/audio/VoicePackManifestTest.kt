package com.robinworld.runtracker.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePackManifestTest {

    @Test
    fun `canonical voice clip keys include numbers 0 to 59 plus all distance pace and event keys`() {
        assertEquals(60, CanonicalVoiceClipKeys.NUMBER_KEYS.size)
        assertEquals("num_0", CanonicalVoiceClipKeys.numberKey(0))
        assertEquals("num_59", CanonicalVoiceClipKeys.numberKey(59))
        assertNull(CanonicalVoiceClipKeys.numberKey(-1))
        assertNull(CanonicalVoiceClipKeys.numberKey(60))
        assertEquals(80, CanonicalVoiceClipKeys.ALL_KEYS.size)
        assertTrue(CanonicalVoiceClipKeys.POINT in CanonicalVoiceClipKeys.ALL_KEYS)
        assertTrue(CanonicalVoiceClipKeys.KILOMETERS_IN in CanonicalVoiceClipKeys.ALL_KEYS)
        assertTrue(CanonicalVoiceClipKeys.SPLIT_PACE in CanonicalVoiceClipKeys.ALL_KEYS)
        assertTrue(CanonicalVoiceClipKeys.AVERAGE_PACE in CanonicalVoiceClipKeys.ALL_KEYS)
        assertTrue(CanonicalVoiceClipKeys.CURRENT_PACE in CanonicalVoiceClipKeys.ALL_KEYS)
        assertTrue(CanonicalVoiceClipKeys.RUN_COMPLETED in CanonicalVoiceClipKeys.ALL_KEYS)
    }

    @Test
    fun `parses valid v1 manifest and validates clip filenames`() {
        val json = """
            {
              "schemaVersion": 1,
              "packId": "alex-coach",
              "displayName": "Coach Alex",
              "personId": "alex-kim",
              "personName": "Alex Kim",
              "createdAtIso": "2026-12-20T12:00:00Z",
              "clips": {
                "num_0": "num_0.wav",
                "num_1": "num_1.mp3",
                "point": "point.ogg",
                "run_started": "run_started.m4a"
              }
            }
        """.trimIndent()

        val manifest = VoicePackManifest.parse(json)
        assertNotNull(manifest)
        assertEquals(1, manifest!!.schemaVersion)
        assertEquals("alex-coach", manifest.packId)
        assertEquals("Coach Alex", manifest.displayName)
        assertEquals("alex-kim", manifest.personId)
        assertEquals("Alex Kim", manifest.personName)
        assertEquals("2026-12-20T12:00:00Z", manifest.createdAtIso)
        assertEquals(4, manifest.clips.size)
        assertEquals("num_0.wav", manifest.clips["num_0"])
    }

    @Test
    fun `fails closed on invalid schema version slugs filenames traversal empty clips and huge JSON`() {
        val invalidManifests = listOf(
            "",
            "{",
            "[]",
            """{"schemaVersion":2,"packId":"a","displayName":"A","personId":"p","personName":"P","clips":{"num_0":"num_0.wav"}}""",
            """{"schemaVersion":0,"packId":"a","displayName":"A","personId":"p","personName":"P","clips":{"num_0":"num_0.wav"}}""",
            """{"schemaVersion":1,"packId":"../evil","displayName":"A","personId":"p","personName":"P","clips":{"num_0":"num_0.wav"}}""",
            """{"schemaVersion":1,"packId":"UpperCase","displayName":"A","personId":"p","personName":"P","clips":{"num_0":"num_0.wav"}}""",
            """{"schemaVersion":1,"packId":"a","displayName":"   ","personId":"p","personName":"P","clips":{"num_0":"num_0.wav"}}""",
            """{"schemaVersion":1,"packId":"a","displayName":"A","personId":"BAD/ID","personName":"P","clips":{"num_0":"num_0.wav"}}""",
            """{"schemaVersion":1,"packId":"a","displayName":"A","personId":"p","personName":"","clips":{"num_0":"num_0.wav"}}""",
            """{"schemaVersion":1,"packId":"a","displayName":"A","personId":"p","personName":"P","clips":{}}""",
            """{"schemaVersion":1,"packId":"a","displayName":"A","personId":"p","personName":"P","clips":{"num_0":"../evil.wav"}}""",
            """{"schemaVersion":1,"packId":"a","displayName":"A","personId":"p","personName":"P","clips":{"num_0":"sub/clip.wav"}}""",
            """{"schemaVersion":1,"packId":"a","displayName":"A","personId":"p","personName":"P","clips":{"num_0":"sub\\clip.wav"}}""",
            """{"schemaVersion":1,"packId":"a","displayName":"A","personId":"p","personName":"P","clips":{"num_0":".hidden.wav"}}""",
            """{"schemaVersion":1,"packId":"a","displayName":"A","personId":"p","personName":"P","clips":{"num_0":"clip.exe"}}""",
            """{"schemaVersion":1,"packId":"a","displayName":"A","personId":"p","personName":"P","clips":{"../bad":"num_0.wav"}}""",
            "x".repeat(VoicePackManifest.MAX_MANIFEST_BYTES + 1),
        )
        invalidManifests.forEach { bad ->
            assertNull("Expected null for invalid manifest: ${bad.take(80)}", VoicePackManifest.parse(bad))
        }

        assertFalse(VoicePackManifest.isSafeSlug("../etc"))
        assertFalse(VoicePackManifest.isSafeSlug(""))
        assertFalse(VoicePackManifest.isSafeClipFilename("a..b.wav"))
        assertFalse(VoicePackManifest.isSafeClipFilename("clip.flac"))
        assertTrue(VoicePackManifest.isSafeSlug("alex_kim-01"))
        assertTrue(VoicePackManifest.isSafeClipFilename("num_25.wav"))
    }
}
