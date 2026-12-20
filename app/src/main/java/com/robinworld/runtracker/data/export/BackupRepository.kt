package com.robinworld.runtracker.data.export

import androidx.room.withTransaction
import com.robinworld.runtracker.data.db.PersonalRecordDao
import com.robinworld.runtracker.data.db.PersonalRecordEntity
import com.robinworld.runtracker.data.db.RunDao
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunTrackerDatabase
import com.robinworld.runtracker.data.db.ShoeDao
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.db.SplitDao
import com.robinworld.runtracker.data.db.SplitEntity
import com.robinworld.runtracker.data.db.TrackPointDao
import com.robinworld.runtracker.data.db.TrackPointEntity
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.domain.export.BackupCodec
import com.robinworld.runtracker.domain.export.BackupManifest
import com.robinworld.runtracker.domain.export.BackupParseResult
import com.robinworld.runtracker.domain.export.BackupPayload
import com.robinworld.runtracker.domain.export.BackupPersonalRecord
import com.robinworld.runtracker.domain.export.BackupRun
import com.robinworld.runtracker.domain.export.BackupShoe
import com.robinworld.runtracker.domain.export.BackupSplit
import com.robinworld.runtracker.domain.export.BackupTrackPoint
import com.robinworld.runtracker.domain.export.GpxRunInput
import com.robinworld.runtracker.domain.export.GpxSerializer
import com.robinworld.runtracker.domain.export.GpxTrackPointInput
import com.robinworld.runtracker.domain.tracking.RunFormatters
import com.robinworld.runtracker.service.Clock
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class BackupLibrarySummary(
    val runCount: Int = 0,
    val trackPointCount: Int = 0,
    val shoeCount: Int = 0,
    val personalRecordCount: Int = 0,
)

data class GpxExportResult(
    val filename: String,
    val pointCount: Int,
)

data class BackupSummary(
    val schemaVersion: Int,
    val exportedAtMs: Long,
    val shoeCount: Int,
    val runCount: Int,
    val trackPointCount: Int,
    val splitCount: Int,
    val personalRecordCount: Int,
)

@Singleton
class BackupRepository @Inject constructor(
    private val database: RunTrackerDatabase,
    private val shoeDao: ShoeDao,
    private val runDao: RunDao,
    private val trackPointDao: TrackPointDao,
    private val splitDao: SplitDao,
    private val personalRecordDao: PersonalRecordDao,
    private val userSettingsRepository: UserSettingsRepository,
    private val clock: Clock,
) {

    fun observeLibrarySummary(): Flow<BackupLibrarySummary> = combine(
        runDao.observeCount(),
        trackPointDao.observeCount(),
        shoeDao.observeCount(),
        personalRecordDao.observeCount(),
    ) { runs, points, shoes, prs ->
        BackupLibrarySummary(
            runCount = runs,
            trackPointCount = points,
            shoeCount = shoes,
            personalRecordCount = prs,
        )
    }

    suspend fun exportRunGpx(
        runId: Long,
        outputStream: OutputStream,
    ): Result<GpxExportResult> = withContext(Dispatchers.IO) {
        try {
            if (runId <= 0L) {
                return@withContext Result.failure(IllegalArgumentException("Invalid run ID"))
            }
            val (run, points) = database.withTransaction {
                runDao.getById(runId) to trackPointDao.getByRunId(runId)
            }
            if (run == null) {
                return@withContext Result.failure(IllegalArgumentException("Run not found"))
            }

            val cleanTitle = run.title.trim().ifBlank {
                RunFormatters.generateDefaultRunTitle(run.startedAtMs)
            }
            val gpxRun = GpxRunInput(
                title = cleanTitle,
                notes = run.notes,
                runType = run.runType,
                startedAtMs = run.startedAtMs,
            )
            val gpxPoints = points.map { pt ->
                GpxTrackPointInput(
                    segmentIndex = pt.segmentIndex,
                    timestampMs = pt.timestampMs,
                    latitude = pt.latitude,
                    longitude = pt.longitude,
                    altitudeMeters = pt.altitudeMeters,
                )
            }
            val gpxXml = GpxSerializer.serialize(gpxRun, gpxPoints)
            outputStream.write(gpxXml.toByteArray(StandardCharsets.UTF_8))
            outputStream.flush()

            Result.success(
                GpxExportResult(
                    filename = GpxSerializer.suggestedFilename(cleanTitle, run.startedAtMs),
                    pointCount = points.size,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun exportFullBackupZip(
        outputStream: OutputStream,
    ): Result<BackupSummary> = withContext(Dispatchers.IO) {
        try {
            val exportedAtMs = clock.nowMs().coerceAtLeast(0L)
            val dbSnapshot = database.withTransaction {
                DbSnapshot(
                    shoes = shoeDao.getAll(),
                    runs = runDao.getAll(),
                    trackPoints = trackPointDao.getAll(),
                    splits = splitDao.getAll(),
                    personalRecords = personalRecordDao.getAll(),
                )
            }
            val settings = userSettingsRepository.settings.first()

            val payload = BackupPayload(
                schemaVersion = BackupCodec.CURRENT_SCHEMA_VERSION,
                exportedAtMs = exportedAtMs,
                shoes = dbSnapshot.shoes.map {
                    BackupShoe(
                        id = it.id,
                        name = it.name,
                        brand = it.brand,
                        initialDistanceMeters = it.initialDistanceMeters,
                        maxDistanceMeters = it.maxDistanceMeters,
                        isDefault = it.isDefault,
                        isRetired = it.isRetired,
                        createdAtMs = it.createdAtMs,
                    )
                },
                runs = dbSnapshot.runs.map {
                    BackupRun(
                        id = it.id,
                        status = it.status,
                        title = it.title,
                        notes = it.notes,
                        runType = it.runType,
                        startedAtMs = it.startedAtMs,
                        endedAtMs = it.endedAtMs,
                        elapsedTimeMs = it.elapsedTimeMs,
                        movingTimeMs = it.movingTimeMs,
                        distanceMeters = it.distanceMeters,
                        elevationGainMeters = it.elevationGainMeters,
                        elevationLossMeters = it.elevationLossMeters,
                        avgPaceSecPerKm = it.avgPaceSecPerKm,
                        ngpSecPerKm = it.ngpSecPerKm,
                        rtss = it.rtss,
                        shoeId = it.shoeId,
                        encodedPolyline = it.encodedPolyline,
                        weatherTempC = it.weatherTempC,
                        weatherFeelsLikeC = it.weatherFeelsLikeC,
                        weatherHumidityPct = it.weatherHumidityPct,
                        weatherWindSpeedKmh = it.weatherWindSpeedKmh,
                        weatherWindGustsKmh = it.weatherWindGustsKmh,
                        weatherWindDirectionDeg = it.weatherWindDirectionDeg,
                        weatherCode = it.weatherCode,
                    )
                },
                trackPoints = dbSnapshot.trackPoints.map {
                    BackupTrackPoint(
                        id = it.id,
                        runId = it.runId,
                        sequenceIndex = it.sequenceIndex,
                        segmentIndex = it.segmentIndex,
                        timestampMs = it.timestampMs,
                        latitude = it.latitude,
                        longitude = it.longitude,
                        altitudeMeters = it.altitudeMeters,
                        accuracyMeters = it.accuracyMeters,
                        speedMps = it.speedMps,
                        cumulativeDistanceMeters = it.cumulativeDistanceMeters,
                        isMoving = it.isMoving,
                    )
                },
                splits = dbSnapshot.splits.map {
                    BackupSplit(
                        id = it.id,
                        runId = it.runId,
                        unitType = it.unitType,
                        splitNumber = it.splitNumber,
                        distanceMeters = it.distanceMeters,
                        durationMs = it.durationMs,
                        elevationGainMeters = it.elevationGainMeters,
                        elevationLossMeters = it.elevationLossMeters,
                        avgGradeAdjustedPaceSecPerKm = it.avgGradeAdjustedPaceSecPerKm,
                    )
                },
                personalRecords = dbSnapshot.personalRecords.map {
                    BackupPersonalRecord(
                        id = it.id,
                        distanceKey = it.distanceKey,
                        targetDistanceMeters = it.targetDistanceMeters,
                        runId = it.runId,
                        durationMs = it.durationMs,
                        achievedAtMs = it.achievedAtMs,
                        startPointIndex = it.startPointIndex,
                        endPointIndex = it.endPointIndex,
                        isCurrentBest = it.isCurrentBest,
                    )
                },
                userSettings = settings,
            )

            val manifest = BackupManifest(
                schemaVersion = BackupCodec.CURRENT_SCHEMA_VERSION,
                exportedAtMs = exportedAtMs,
                shoeCount = payload.shoes.size,
                runCount = payload.runs.size,
                trackPointCount = payload.trackPoints.size,
                splitCount = payload.splits.size,
                personalRecordCount = payload.personalRecords.size,
            )

            val manifestJsonBytes = BackupCodec.encodeManifest(manifest).toByteArray(StandardCharsets.UTF_8)
            val backupJsonBytes = BackupCodec.encode(payload).toByteArray(StandardCharsets.UTF_8)

            val zos = ZipOutputStream(BufferedOutputStream(outputStream))
            zos.putNextEntry(ZipEntry(MANIFEST_ENTRY_NAME))
            zos.write(manifestJsonBytes)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry(BACKUP_ENTRY_NAME))
            zos.write(backupJsonBytes)
            zos.closeEntry()

            zos.finish()
            zos.flush()

            Result.success(
                BackupSummary(
                    schemaVersion = manifest.schemaVersion,
                    exportedAtMs = manifest.exportedAtMs,
                    shoeCount = manifest.shoeCount,
                    runCount = manifest.runCount,
                    trackPointCount = manifest.trackPointCount,
                    splitCount = manifest.splitCount,
                    personalRecordCount = manifest.personalRecordCount,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun restoreFullBackupZip(
        inputStream: InputStream,
    ): Result<BackupSummary> = withContext(Dispatchers.IO) {
        try {
            val backupJson = readBackupJsonFromZip(inputStream)
            val payload = when (val decoded = BackupCodec.decode(backupJson)) {
                is BackupParseResult.Error -> {
                    return@withContext Result.failure(IllegalArgumentException(decoded.reason))
                }
                is BackupParseResult.Success -> decoded.payload
            }

            val shoeEntities = payload.shoes.map {
                ShoeEntity(
                    id = it.id,
                    name = it.name,
                    brand = it.brand,
                    initialDistanceMeters = it.initialDistanceMeters,
                    maxDistanceMeters = it.maxDistanceMeters,
                    isDefault = it.isDefault,
                    isRetired = it.isRetired,
                    createdAtMs = it.createdAtMs,
                )
            }
            val runEntities = payload.runs.map {
                RunEntity(
                    id = it.id,
                    status = it.status,
                    title = it.title,
                    notes = it.notes,
                    runType = it.runType,
                    startedAtMs = it.startedAtMs,
                    endedAtMs = it.endedAtMs,
                    elapsedTimeMs = it.elapsedTimeMs,
                    movingTimeMs = it.movingTimeMs,
                    distanceMeters = it.distanceMeters,
                    elevationGainMeters = it.elevationGainMeters,
                    elevationLossMeters = it.elevationLossMeters,
                    avgPaceSecPerKm = it.avgPaceSecPerKm,
                    ngpSecPerKm = it.ngpSecPerKm,
                    rtss = it.rtss,
                    shoeId = it.shoeId,
                    encodedPolyline = it.encodedPolyline,
                    weatherTempC = it.weatherTempC,
                    weatherFeelsLikeC = it.weatherFeelsLikeC,
                    weatherHumidityPct = it.weatherHumidityPct,
                    weatherWindSpeedKmh = it.weatherWindSpeedKmh,
                    weatherWindGustsKmh = it.weatherWindGustsKmh,
                    weatherWindDirectionDeg = it.weatherWindDirectionDeg,
                    weatherCode = it.weatherCode,
                )
            }
            val trackPointEntities = payload.trackPoints.map {
                TrackPointEntity(
                    id = it.id,
                    runId = it.runId,
                    sequenceIndex = it.sequenceIndex,
                    segmentIndex = it.segmentIndex,
                    timestampMs = it.timestampMs,
                    latitude = it.latitude,
                    longitude = it.longitude,
                    altitudeMeters = it.altitudeMeters,
                    accuracyMeters = it.accuracyMeters,
                    speedMps = it.speedMps,
                    cumulativeDistanceMeters = it.cumulativeDistanceMeters,
                    isMoving = it.isMoving,
                )
            }
            val splitEntities = payload.splits.map {
                SplitEntity(
                    id = it.id,
                    runId = it.runId,
                    unitType = it.unitType,
                    splitNumber = it.splitNumber,
                    distanceMeters = it.distanceMeters,
                    durationMs = it.durationMs,
                    elevationGainMeters = it.elevationGainMeters,
                    elevationLossMeters = it.elevationLossMeters,
                    avgGradeAdjustedPaceSecPerKm = it.avgGradeAdjustedPaceSecPerKm,
                )
            }
            val prEntities = payload.personalRecords.map {
                PersonalRecordEntity(
                    id = it.id,
                    distanceKey = it.distanceKey,
                    targetDistanceMeters = it.targetDistanceMeters,
                    runId = it.runId,
                    durationMs = it.durationMs,
                    achievedAtMs = it.achievedAtMs,
                    startPointIndex = it.startPointIndex,
                    endPointIndex = it.endPointIndex,
                    isCurrentBest = it.isCurrentBest,
                )
            }

            database.withTransaction {
                personalRecordDao.deleteAll()
                splitDao.deleteAll()
                trackPointDao.deleteAll()
                runDao.deleteAll()
                shoeDao.deleteAll()

                if (shoeEntities.isNotEmpty()) {
                    shoeDao.insertAll(shoeEntities)
                }
                if (runEntities.isNotEmpty()) {
                    runDao.insertAll(runEntities)
                }
                if (trackPointEntities.isNotEmpty()) {
                    trackPointDao.insertAll(trackPointEntities)
                }
                if (splitEntities.isNotEmpty()) {
                    splitDao.insertAll(splitEntities)
                }
                if (prEntities.isNotEmpty()) {
                    personalRecordDao.insertAll(prEntities)
                    val keys = prEntities.map { it.distanceKey }.distinct()
                    for (distanceKey in keys) {
                        val fastest = personalRecordDao.getFastestForDistance(distanceKey)
                        if (fastest != null) {
                            personalRecordDao.clearCurrentBestExcept(distanceKey, fastest.id)
                            if (!fastest.isCurrentBest) {
                                personalRecordDao.markAsCurrentBest(fastest.id)
                            }
                        }
                    }
                }
            }

            userSettingsRepository.updateSettings { payload.userSettings }

            Result.success(
                BackupSummary(
                    schemaVersion = payload.schemaVersion,
                    exportedAtMs = payload.exportedAtMs,
                    shoeCount = shoeEntities.size,
                    runCount = runEntities.size,
                    trackPointCount = trackPointEntities.size,
                    splitCount = splitEntities.size,
                    personalRecordCount = prEntities.size,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun readBackupJsonFromZip(inputStream: InputStream): String {
        val zis = ZipInputStream(BufferedInputStream(inputStream))
        var entryCount = 0
        var totalBytesRead = 0L
        var backupBytes: ByteArray? = null
        val buffer = ByteArray(8192)

        while (true) {
            val entry = zis.nextEntry ?: break
            entryCount++
            if (entryCount > MAX_ZIP_ENTRIES) {
                throw IllegalArgumentException("ZIP archive contains too many entries")
            }
            if (entry.isDirectory) {
                zis.closeEntry()
                continue
            }

            val cleanName = entry.name.trimStart('/')
            if (cleanName.contains("..")) {
                throw IllegalArgumentException("Invalid ZIP entry path")
            }

            val out = if (cleanName == BACKUP_ENTRY_NAME) ByteArrayOutputStream() else null
            var entryBytes = 0L
            while (true) {
                val read = zis.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                entryBytes += read
                totalBytesRead += read
                if (entryBytes > MAX_ENTRY_UNCOMPRESSED_BYTES ||
                    totalBytesRead > MAX_TOTAL_UNCOMPRESSED_BYTES
                ) {
                    throw IllegalArgumentException("Backup ZIP exceeds maximum allowed size")
                }
                out?.write(buffer, 0, read)
            }
            zis.closeEntry()

            if (out != null) {
                if (backupBytes != null) {
                    throw IllegalArgumentException("Backup ZIP contains duplicate $BACKUP_ENTRY_NAME entries")
                }
                backupBytes = out.toByteArray()
            }
        }

        val resolved = backupBytes
            ?: throw IllegalArgumentException("Backup ZIP is missing $BACKUP_ENTRY_NAME")
        return String(resolved, StandardCharsets.UTF_8)
    }

    private data class DbSnapshot(
        val shoes: List<ShoeEntity>,
        val runs: List<RunEntity>,
        val trackPoints: List<TrackPointEntity>,
        val splits: List<SplitEntity>,
        val personalRecords: List<PersonalRecordEntity>,
    )

    companion object {
        const val BACKUP_ENTRY_NAME = "backup.json"
        const val MANIFEST_ENTRY_NAME = "manifest.json"
        const val MAX_ENTRY_UNCOMPRESSED_BYTES = 50L * 1024L * 1024L
        const val MAX_TOTAL_UNCOMPRESSED_BYTES = 64L * 1024L * 1024L
        const val MAX_ZIP_ENTRIES = 64
    }
}
