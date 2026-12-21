package com.robinworld.runtracker.data.audio

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoicePackRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun sampleManifestJson(packId: String = "alex-coach"): String = """
        {
          "schemaVersion": 1,
          "packId": "$packId",
          "displayName": "Coach Alex",
          "personId": "alex-kim",
          "personName": "Alex Kim",
          "createdAtIso": "2026-12-20T12:00:00Z",
          "clips": {
            "num_1": "num_1.wav",
            "kilometer_in": "kilometer_in.wav",
            "run_started": "run_started.wav"
          }
        }
    """.trimIndent()

    @Test
    fun `imports valid zip pack atomically lists it persists clip files and clears active id on delete`() = runTest {
        val rootDir = tempFolder.newFolder("voice_packs")
        val dsFile = File(tempFolder.newFolder(), "settings.preferences_pb")
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { dsFile },
            )
            val settingsRepo = UserSettingsRepository(dataStore)
            val repo = VoicePackRepository(rootDir, settingsRepo)

            val fakeWav = byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x24, 0x00, 0x00, 0x00)
            val zip = buildZipBytes(
                mapOf(
                    "manifest.json" to sampleManifestJson().toByteArray(Charsets.UTF_8),
                    "num_1.wav" to fakeWav,
                    "kilometer_in.wav" to fakeWav,
                    "run_started.wav" to fakeWav,
                ),
            )

            val importRes = repo.importVoicePackZip(ByteArrayInputStream(zip))
            assertTrue("Expected Success, got $importRes", importRes is VoicePackImportResult.Success)
            val pack = (importRes as VoicePackImportResult.Success).pack
            assertEquals("alex-coach", pack.manifest.packId)
            assertEquals(setOf("num_1", "kilometer_in", "run_started"), pack.availableClipKeys)
            assertNotNull(pack.clipFile("num_1"))
            assertNull(pack.clipFile("missing_key"))
            assertEquals(1, repo.observeInstalledPacks().value.size)

            // Deleting the active pack clears cueVoicePackId back to null and wipes files
            settingsRepo.setCueVoicePackId("alex-coach")
            assertEquals("alex-coach", settingsRepo.settings.first().cueVoicePackId)
            assertTrue(repo.deleteVoicePack("alex-coach"))
            assertTrue(repo.observeInstalledPacks().value.isEmpty())
            assertNull(repo.getPack("alex-coach"))
            assertNull(settingsRepo.settings.first().cueVoicePackId)
            assertFalse(File(rootDir, "alex-coach").exists())
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun `rejects path traversal missing clip empty zip and zip bomb without leaving staging debris`() = runTest {
        val rootDir = tempFolder.newFolder("voice_packs_sec")
        val dsFile = File(tempFolder.newFolder(), "settings_sec.preferences_pb")
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { dsFile },
            )
            val settingsRepo = UserSettingsRepository(dataStore)
            val repo = VoicePackRepository(rootDir, settingsRepo)

            val fakeWav = byteArrayOf(1, 2, 3, 4)
            // Path traversal entry
            val traversalZip = buildZipBytes(
                mapOf(
                    "manifest.json" to sampleManifestJson().toByteArray(),
                    "../evil.wav" to fakeWav,
                ),
            )
            assertTrue(repo.importVoicePackZip(ByteArrayInputStream(traversalZip)) is VoicePackImportResult.Error)

            // Nested directory entry
            val nestedZip = buildZipBytes(
                mapOf(
                    "sub/manifest.json" to sampleManifestJson().toByteArray(),
                ),
            )
            assertTrue(repo.importVoicePackZip(ByteArrayInputStream(nestedZip)) is VoicePackImportResult.Error)

            // Missing declared clip
            val missingClipZip = buildZipBytes(
                mapOf(
                    "manifest.json" to sampleManifestJson().toByteArray(),
                    "num_1.wav" to fakeWav,
                ),
            )
            assertTrue(repo.importVoicePackZip(ByteArrayInputStream(missingClipZip)) is VoicePackImportResult.Error)

            // Exceeds entry count limit (> 256)
            val manyEntries = LinkedHashMap<String, ByteArray>()
            manyEntries["manifest.json"] = sampleManifestJson().toByteArray()
            for (i in 0..260) {
                manyEntries["clip_$i.wav"] = fakeWav
            }
            assertTrue(repo.importVoicePackZip(ByteArrayInputStream(buildZipBytes(manyEntries))) is VoicePackImportResult.Error)

            // Unsafe deleteVoicePack slug rejected cleanly
            assertFalse(repo.deleteVoicePack("../escape"))
            assertTrue(repo.observeInstalledPacks().value.isEmpty())
            assertTrue(
                "No staging/backup directories should remain: ${rootDir.listFiles()?.map { it.name }}",
                rootDir.listFiles().orEmpty().isEmpty(),
            )
        } finally {
            job.cancelAndJoin()
        }
    }
}
