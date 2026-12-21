package com.robinworld.runtracker.data.audio

import android.content.Context
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.domain.audio.VoicePackManifest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class InstalledVoicePack(
    val manifest: VoicePackManifest,
    val directory: File,
    val availableClipKeys: Set<String>,
) {
    fun clipFile(clipKey: String): File? {
        val filename = manifest.clips[clipKey] ?: return null
        if (!VoicePackManifest.isSafeClipFilename(filename)) return null
        return runCatching {
            val baseCanonical = directory.canonicalPath
            val candidate = File(directory, filename).canonicalFile
            if (!candidate.path.startsWith("$baseCanonical${File.separator}")) return@runCatching null
            if (!candidate.isFile || candidate.length() <= 0L) return@runCatching null
            candidate
        }.getOrNull()
    }
}

sealed interface VoicePackImportResult {
    data class Success(val pack: InstalledVoicePack) : VoicePackImportResult
    data class Error(val reason: String) : VoicePackImportResult
}

interface VoicePackLookup {
    fun getPack(packId: String): InstalledVoicePack?
}

object NoOpVoicePackLookup : VoicePackLookup {
    override fun getPack(packId: String): InstalledVoicePack? = null
}

/**
 * Manages offline custom voice packs stored under `<filesDir>/voice_packs/<packId>/`
 * with zip-bomb caps, single-segment path-traversal rejection, atomic staging swaps,
 * and automatic reset of active `cueVoicePackId` on deletion.
 */
@Singleton
class VoicePackRepository internal constructor(
    private val rootDir: File,
    private val userSettingsRepository: UserSettingsRepository,
) : VoicePackLookup {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        userSettingsRepository: UserSettingsRepository,
    ) : this(
        rootDir = File(context.applicationContext.filesDir, VOICE_PACKS_DIR_NAME),
        userSettingsRepository = userSettingsRepository,
    )

    private val mutex = Mutex()
    private val _installedPacks = MutableStateFlow(scanInstalledPacks())
    val installedPacks: StateFlow<List<InstalledVoicePack>> = _installedPacks.asStateFlow()

    fun observeInstalledPacks(): StateFlow<List<InstalledVoicePack>> = installedPacks

    override fun getPack(packId: String): InstalledVoicePack? {
        val clean = VoicePackManifest.sanitizePackId(packId) ?: return null
        return _installedPacks.value.firstOrNull { it.manifest.packId == clean }
    }

    suspend fun refresh() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                _installedPacks.value = scanInstalledPacks()
            }
        }
    }

    suspend fun importVoicePackZip(inputStream: InputStream): VoicePackImportResult =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                var stagingDir: File? = null
                var backupDir: File? = null
                try {
                    if (!rootDir.exists() && !rootDir.mkdirs()) {
                        return@withContext VoicePackImportResult.Error("Unable to create voice packs directory")
                    }
                    val rootCanonical = rootDir.canonicalPath
                    val staging = File(rootDir, ".staging-${UUID.randomUUID()}")
                    stagingDir = staging
                    if (!staging.mkdirs()) {
                        return@withContext VoicePackImportResult.Error("Unable to create staging directory")
                    }
                    val stagingCanonical = staging.canonicalPath
                    val seenEntries = HashSet<String>()
                    var entryCount = 0
                    var totalBytes = 0L
                    val buffer = ByteArray(COPY_BUFFER_SIZE)

                    ZipInputStream(BufferedInputStream(inputStream)).use { zip ->
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            entryCount += 1
                            if (entryCount > MAX_ENTRY_COUNT) {
                                return@withContext VoicePackImportResult.Error(
                                    "Voice pack exceeds maximum entry count ($MAX_ENTRY_COUNT)",
                                )
                            }
                            if (entry.isDirectory) {
                                return@withContext VoicePackImportResult.Error(
                                    "Voice pack archives must contain flat single-segment files only",
                                )
                            }
                            val rawName = entry.name
                            if (!isAllowedEntryName(rawName)) {
                                return@withContext VoicePackImportResult.Error(
                                    "Invalid entry name in voice pack: $rawName",
                                )
                            }
                            if (!seenEntries.add(rawName)) {
                                return@withContext VoicePackImportResult.Error(
                                    "Duplicate entry in voice pack: $rawName",
                                )
                            }

                            val outFile = File(staging, rawName)
                            val outCanonical = outFile.canonicalPath
                            if (!outCanonical.startsWith("$stagingCanonical${File.separator}")) {
                                return@withContext VoicePackImportResult.Error(
                                    "Unsafe entry path rejected: $rawName",
                                )
                            }

                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val read = zip.read(buffer)
                                    if (read <= 0) break
                                    totalBytes += read
                                    if (totalBytes > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                                        return@withContext VoicePackImportResult.Error(
                                            "Voice pack exceeds maximum uncompressed size (30 MB)",
                                        )
                                    }
                                    fos.write(buffer, 0, read)
                                }
                            }
                            zip.closeEntry()
                        }
                    }

                    val manifestFile = File(staging, MANIFEST_FILENAME)
                    if (!manifestFile.isFile) {
                        return@withContext VoicePackImportResult.Error("Missing manifest.json in voice pack")
                    }
                    if (manifestFile.length() > VoicePackManifest.MAX_MANIFEST_BYTES) {
                        return@withContext VoicePackImportResult.Error("manifest.json exceeds size limit")
                    }
                    val manifestJson = manifestFile.readText(StandardCharsets.UTF_8)
                    val manifest = VoicePackManifest.parse(manifestJson)
                        ?: return@withContext VoicePackImportResult.Error("Invalid manifest.json in voice pack")

                    // Verify every declared clip exists and is non-empty
                    for ((key, filename) in manifest.clips) {
                        val clipFile = File(staging, filename)
                        if (!clipFile.isFile || clipFile.length() <= 0L) {
                            return@withContext VoicePackImportResult.Error(
                                "Missing or empty audio clip for '$key' ($filename)",
                            )
                        }
                    }

                    val targetDir = File(rootDir, manifest.packId)
                    val targetCanonical = targetDir.canonicalPath
                    if (!targetCanonical.startsWith("$rootCanonical${File.separator}")) {
                        return@withContext VoicePackImportResult.Error("Unsafe packId destination")
                    }

                    if (targetDir.exists()) {
                        val backup = File(rootDir, ".backup-${UUID.randomUUID()}")
                        backupDir = backup
                        if (!targetDir.renameTo(backup)) {
                            return@withContext VoicePackImportResult.Error("Failed to replace existing voice pack")
                        }
                    }

                    if (!staging.renameTo(targetDir)) {
                        // Restore previous installed pack on swap failure
                        backupDir?.let { old ->
                            if (old.exists() && !targetDir.exists()) {
                                old.renameTo(targetDir)
                            }
                        }
                        return@withContext VoicePackImportResult.Error("Failed to finalize voice pack install")
                    }
                    stagingDir = null
                    backupDir?.deleteRecursively()
                    backupDir = null

                    val updatedList = scanInstalledPacks()
                    _installedPacks.value = updatedList
                    val installed = updatedList.firstOrNull { it.manifest.packId == manifest.packId }
                        ?: return@withContext VoicePackImportResult.Error("Failed to verify installed voice pack")
                    VoicePackImportResult.Success(installed)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    VoicePackImportResult.Error(e.message ?: "Failed to import voice pack")
                } finally {
                    stagingDir?.takeIf { it.exists() }?.deleteRecursively()
                    backupDir?.takeIf { it.exists() }?.deleteRecursively()
                }
            }
        }

    suspend fun deleteVoicePack(packId: String): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            val clean = VoicePackManifest.sanitizePackId(packId) ?: return@withContext false
            if (!rootDir.exists()) return@withContext false

            val deleted = runCatching {
                val rootCanonical = rootDir.canonicalPath
                val targetDir = File(rootDir, clean)
                val targetCanonical = targetDir.canonicalPath
                if (!targetCanonical.startsWith("$rootCanonical${File.separator}")) {
                    return@runCatching false
                }
                if (!targetDir.exists()) {
                    return@runCatching false
                }
                targetDir.deleteRecursively()
            }.getOrDefault(false)

            _installedPacks.value = scanInstalledPacks()

            val currentActive = runCatching {
                userSettingsRepository.settings.first().cueVoicePackId
            }.getOrNull()
            if (currentActive == clean) {
                runCatching { userSettingsRepository.setCueVoicePackId(null) }
            }
            deleted
        }
    }

    private fun scanInstalledPacks(): List<InstalledVoicePack> {
        if (!rootDir.exists() || !rootDir.isDirectory) return emptyList()
        val rootCanonical = runCatching { rootDir.canonicalPath }.getOrNull() ?: return emptyList()
        val children = rootDir.listFiles() ?: return emptyList()

        val packs = ArrayList<InstalledVoicePack>(children.size)
        for (dir in children) {
            if (!dir.isDirectory || dir.name.startsWith(".")) continue
            if (!VoicePackManifest.isSafeSlug(dir.name)) continue
            val dirCanonical = runCatching { dir.canonicalPath }.getOrNull() ?: continue
            if (!dirCanonical.startsWith("$rootCanonical${File.separator}")) continue

            val manifestFile = File(dir, MANIFEST_FILENAME)
            if (!manifestFile.isFile || manifestFile.length() > VoicePackManifest.MAX_MANIFEST_BYTES) continue
            val manifestCanonical = runCatching { manifestFile.canonicalPath }.getOrNull() ?: continue
            if (!manifestCanonical.startsWith("$dirCanonical${File.separator}")) continue

            val manifest = runCatching {
                VoicePackManifest.parse(manifestFile.readText(StandardCharsets.UTF_8))
            }.getOrNull() ?: continue
            if (manifest.packId != dir.name) continue

            val availableKeys = manifest.clips.entries.mapNotNullTo(HashSet()) { (key, filename) ->
                val clipCanonical = runCatching { File(dir, filename).canonicalFile }.getOrNull()
                    ?: return@mapNotNullTo null
                if (!clipCanonical.path.startsWith("$dirCanonical${File.separator}")) {
                    return@mapNotNullTo null
                }
                if (clipCanonical.isFile && clipCanonical.length() > 0L) key else null
            }

            packs.add(
                InstalledVoicePack(
                    manifest = manifest,
                    directory = dir,
                    availableClipKeys = availableKeys,
                ),
            )
        }
        return packs.sortedWith(
            compareBy<InstalledVoicePack> { it.manifest.displayName.lowercase() }
                .thenBy { it.manifest.packId },
        )
    }

    private fun isAllowedEntryName(name: String?): Boolean {
        if (name.isNullOrEmpty() || name.startsWith("/") || name.startsWith(".")) return false
        if (name.contains('/') || name.contains('\\') || name.contains("..") || name.contains('\u0000')) {
            return false
        }
        return name == MANIFEST_FILENAME || VoicePackManifest.isSafeClipFilename(name)
    }

    companion object {
        const val VOICE_PACKS_DIR_NAME = "voice_packs"
        const val MANIFEST_FILENAME = "manifest.json"
        const val MAX_TOTAL_UNCOMPRESSED_BYTES = 30L * 1024L * 1024L
        const val MAX_ENTRY_COUNT = 256
        private const val COPY_BUFFER_SIZE = 8 * 1024
    }
}
