package com.robinworld.runtracker.data.export

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.data.db.PersonalRecordEntity
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunTrackerDatabase
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.db.SplitEntity
import com.robinworld.runtracker.data.db.TrackPointEntity
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.service.Clock
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: RunTrackerDatabase
    private lateinit var runRepository: RunRepository
    private lateinit var shoeRepository: ShoeRepository
    private lateinit var userSettingsRepository: UserSettingsRepository
    private lateinit var backupRepository: BackupRepository
    private lateinit var dataStoreScope: CoroutineScope

    private var nowMs = 1_700_000_900_000L
    private val clock = object : Clock {
        override fun nowMs(): Long = nowMs
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, RunTrackerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runRepository = RunRepository(
            database = db,
            runDao = db.runDao(),
            trackPointDao = db.trackPointDao(),
            splitDao = db.splitDao(),
            personalRecordDao = db.personalRecordDao(),
        )
        shoeRepository = ShoeRepository(database = db, shoeDao = db.shoeDao())
        val prefsFile = File(tempFolder.newFolder(), "backup_prefs.preferences_pb")
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = dataStoreScope,
            produceFile = { prefsFile },
        )
        userSettingsRepository = UserSettingsRepository(dataStore)
        backupRepository = BackupRepository(
            database = db,
            shoeDao = db.shoeDao(),
            runDao = db.runDao(),
            trackPointDao = db.trackPointDao(),
            splitDao = db.splitDao(),
            personalRecordDao = db.personalRecordDao(),
            userSettingsRepository = userSettingsRepository,
            clock = clock,
        )
    }

    @After
    fun tearDown() {
        dataStoreScope.cancel()
        db.close()
    }

    @Test
    fun `exportRunGpx writes valid multi-segment GPX 1_1 XML and fails closed for missing run`() = runBlocking {
        val runId = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Harbor Loop & Hill",
                notes = "Windy <morning>",
                runType = RunType.LONG,
                startedAtMs = 1_700_000_000_000L,
                movingTimeMs = 120_000L,
                distanceMeters = 500.0,
            ),
        )
        runRepository.insertTrackPoints(
            listOf(
                TrackPointEntity(runId = runId, sequenceIndex = 0, segmentIndex = 0, timestampMs = 1_700_000_000_000L, latitude = 37.770, longitude = -122.420, altitudeMeters = 10.0),
                TrackPointEntity(runId = runId, sequenceIndex = 1, segmentIndex = 1, timestampMs = 1_700_000_120_000L, latitude = 37.775, longitude = -122.415, altitudeMeters = 15.0),
            ),
        )

        val out = ByteArrayOutputStream()
        val res = backupRepository.exportRunGpx(runId, out)
        assertTrue(res.isSuccess)
        val exported = res.getOrThrow()
        assertEquals(2, exported.pointCount)
        assertTrue(exported.filename.startsWith("runtracker_harbor_loop_hill_"))
        assertTrue(exported.filename.endsWith(".gpx"))

        val xml = out.toString(StandardCharsets.UTF_8.name())
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(ByteArrayInputStream(xml.toByteArray(StandardCharsets.UTF_8)))
        assertEquals(2, doc.documentElement.getElementsByTagName("trkseg").length)
        assertEquals(2, doc.documentElement.getElementsByTagName("trkpt").length)

        val missing = backupRepository.exportRunGpx(9999L, ByteArrayOutputStream())
        assertTrue(missing.isFailure)
        assertTrue(backupRepository.exportRunGpx(0L, ByteArrayOutputStream()).isFailure)
        assertTrue(backupRepository.exportRunGpx(-1L, ByteArrayOutputStream()).isFailure)
    }

    @Test
    fun `full ZIP backup export wipe and restore round-trips Room tables and DataStore settings atomically`() = runBlocking {
        val shoeId = shoeRepository.insertShoe(
            ShoeEntity(name = "Alphafly 3", brand = "Nike", initialDistanceMeters = 12_000.0, isDefault = true, createdAtMs = 100L),
        )
        val runId = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Race 5K",
                notes = "PB effort",
                runType = RunType.RACE,
                startedAtMs = 1_700_000_000_000L,
                endedAtMs = 1_700_001_200_000L,
                elapsedTimeMs = 1_200_000L,
                movingTimeMs = 1_200_000L,
                distanceMeters = 5_000.0,
                avgPaceSecPerKm = 240.0,
                shoeId = shoeId,
                encodedPolyline = "_p~iF~ps|U",
                weatherTempC = 16.5,
                weatherFeelsLikeC = 15.0,
                weatherHumidityPct = 61,
                weatherWindSpeedKmh = 14.0,
                weatherWindGustsKmh = 22.0,
                weatherWindDirectionDeg = 270.0,
                weatherCode = 2,
            ),
        )
        runRepository.insertTrackPoints(
            listOf(
                TrackPointEntity(runId = runId, sequenceIndex = 0, segmentIndex = 0, timestampMs = 1_700_000_000_000L, latitude = 37.77, longitude = -122.42, altitudeMeters = 10.0, speedMps = 4.2f, cumulativeDistanceMeters = 0.0),
                TrackPointEntity(runId = runId, sequenceIndex = 1, segmentIndex = 0, timestampMs = 1_700_001_200_000L, latitude = 37.78, longitude = -122.41, altitudeMeters = 18.0, speedMps = 4.2f, cumulativeDistanceMeters = 5_000.0),
            ),
        )
        runRepository.replaceSplits(
            runId,
            listOf(
                SplitEntity(runId = runId, unitType = DistanceUnit.MILE, splitNumber = 1, distanceMeters = 1_609.344, durationMs = 386_000L),
            ),
        )
        runRepository.recordPersonalRecord(
            PersonalRecordEntity(
                distanceKey = PersonalRecordDistance.DIST_5K.key,
                targetDistanceMeters = 5_000.0,
                runId = runId,
                durationMs = 1_200_000L,
                achievedAtMs = 1_700_001_200_000L,
                startPointIndex = 0,
                endPointIndex = 1,
                isCurrentBest = true,
            ),
        )
        userSettingsRepository.updateSettings {
            it.copy(
                distanceUnit = DistanceUnit.MILE,
                thresholdPaceSecPerKm = 275.0,
                cueTriggerMode = CueTriggerMode.TIME,
                cueTimeIntervalSeconds = 75,
                cueSpeechRate = 1.25f,
            )
        }

        val zipOut = ByteArrayOutputStream()
        val exportResult = backupRepository.exportFullBackupZip(zipOut)
        assertTrue(exportResult.isSuccess)
        val exported = exportResult.getOrThrow()
        assertEquals(1, exported.shoeCount)
        assertEquals(1, exported.runCount)
        assertEquals(2, exported.trackPointCount)
        assertEquals(1, exported.splitCount)
        assertEquals(1, exported.personalRecordCount)

        val zipBytes = zipOut.toByteArray()
        val entryNames = ArrayList<String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryNames.add(entry.name)
                zis.closeEntry()
            }
        }
        assertTrue(entryNames.contains(BackupRepository.MANIFEST_ENTRY_NAME))
        assertTrue(entryNames.contains(BackupRepository.BACKUP_ENTRY_NAME))

        // Wipe local DB and reset settings completely
        db.personalRecordDao().deleteAll()
        db.splitDao().deleteAll()
        db.trackPointDao().deleteAll()
        db.runDao().deleteAll()
        db.shoeDao().deleteAll()
        userSettingsRepository.resetToDefaults()
        assertEquals(0, db.runDao().getAll().size)
        assertEquals(DistanceUnit.KM, userSettingsRepository.settings.first().distanceUnit)

        // Restore from ZIP
        val restoreResult = backupRepository.restoreFullBackupZip(ByteArrayInputStream(zipBytes))
        assertTrue("Expected restore success, got $restoreResult", restoreResult.isSuccess)

        assertEquals(1, db.shoeDao().getAll().size)
        assertEquals("Alphafly 3", db.shoeDao().getAll().single().name)
        assertEquals(1, db.runDao().getAll().size)
        val restoredRun = db.runDao().getAll().single()
        assertEquals("Race 5K", restoredRun.title)
        assertEquals(16.5, restoredRun.weatherTempC!!, 1e-9)
        assertEquals(15.0, restoredRun.weatherFeelsLikeC!!, 1e-9)
        assertEquals(61, restoredRun.weatherHumidityPct)
        assertEquals(14.0, restoredRun.weatherWindSpeedKmh!!, 1e-9)
        assertEquals(22.0, restoredRun.weatherWindGustsKmh!!, 1e-9)
        assertEquals(270.0, restoredRun.weatherWindDirectionDeg!!, 1e-9)
        assertEquals(2, restoredRun.weatherCode)
        assertEquals(2, db.trackPointDao().getAll().size)
        assertEquals(1, db.splitDao().getAll().size)
        assertEquals(1, db.personalRecordDao().getAll().size)
        assertTrue(db.personalRecordDao().getAll().single().isCurrentBest)

        val restoredSettings = userSettingsRepository.settings.first()
        assertEquals(DistanceUnit.MILE, restoredSettings.distanceUnit)
        assertEquals(275.0, restoredSettings.thresholdPaceSecPerKm, 0.01)
        assertEquals(CueTriggerMode.TIME, restoredSettings.cueTriggerMode)
        assertEquals(75, restoredSettings.cueTimeIntervalSeconds)
        assertEquals(1.25f, restoredSettings.cueSpeechRate, 0.001f)

        // Verify post-restore autoGenerate IDs continue cleanly without PK conflicts
        val nextRunId = runRepository.insertRun(
            RunEntity(status = RunStatus.COMPLETED, title = "Post Restore", startedAtMs = 1_700_100_000_000L),
        )
        assertTrue(nextRunId > runId)
        assertNotNull(runRepository.getRunById(nextRunId))
    }

    @Test
    fun `invalid corrupted missing-backup or oversized ZIP restore fails closed without wiping existing DB or settings`() = runBlocking {
        val existingShoe = shoeRepository.insertShoe(ShoeEntity(name = "Existing Shoe", isDefault = true, createdAtMs = 10L))
        val existingRun = runRepository.insertRun(RunEntity(status = RunStatus.COMPLETED, title = "Keep Me", startedAtMs = 500L, shoeId = existingShoe))
        userSettingsRepository.setDistanceUnit(DistanceUnit.MILE)

        // 1. Not a ZIP
        assertTrue(backupRepository.restoreFullBackupZip(ByteArrayInputStream("plain text".toByteArray())).isFailure)

        // 2. ZIP missing backup.json
        val missingBackupZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("other.txt"))
                zos.write("hello".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()
        assertTrue(backupRepository.restoreFullBackupZip(ByteArrayInputStream(missingBackupZip)).isFailure)

        // 3. ZIP with invalid FK / future schemaVersion
        val badPayloadZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry(BackupRepository.BACKUP_ENTRY_NAME))
                zos.write("""{"schemaVersion":99,"exportedAtMs":1,"shoes":[],"runs":[],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}""".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()
        assertTrue(backupRepository.restoreFullBackupZip(ByteArrayInputStream(badPayloadZip)).isFailure)

        // 4. Zip bomb / >50MB single-entry stream guard (streams >50MB without allocating 51MB in RAM!)
        val hugeZipFile = File(tempFolder.newFolder(), "huge.zip")
        ZipOutputStream(hugeZipFile.outputStream().buffered()).use { zos ->
            zos.putNextEntry(ZipEntry(BackupRepository.BACKUP_ENTRY_NAME))
            val chunk = ByteArray(1024 * 1024) { 'a'.code.toByte() }
            repeat(52) {
                zos.write(chunk)
            }
            zos.closeEntry()
        }
        val hugeResult = hugeZipFile.inputStream().buffered().use {
            backupRepository.restoreFullBackupZip(it)
        }
        assertTrue("Expected oversized single-entry ZIP failure", hugeResult.isFailure)

        // 5. >64MB cumulative size across multiple <50MB entries (35MB + 35MB = 70MB > 64MB)
        val cumulativeZipFile = File(tempFolder.newFolder(), "cumulative.zip")
        ZipOutputStream(cumulativeZipFile.outputStream().buffered()).use { zos ->
            val chunk = ByteArray(1024 * 1024) { 'b'.code.toByte() }
            zos.putNextEntry(ZipEntry("filler1.bin"))
            repeat(35) { zos.write(chunk) }
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("filler2.bin"))
            repeat(35) { zos.write(chunk) }
            zos.closeEntry()
        }
        val cumulativeResult = cumulativeZipFile.inputStream().buffered().use {
            backupRepository.restoreFullBackupZip(it)
        }
        assertTrue("Expected cumulative >64MB ZIP failure", cumulativeResult.isFailure)

        // 6. ZIP path traversal entry ("../backup.json")
        val traversalZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("../backup.json"))
                zos.write("{}".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()
        assertTrue(backupRepository.restoreFullBackupZip(ByteArrayInputStream(traversalZip)).isFailure)

        // 7. >64 ZIP entries
        val manyEntriesZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                repeat(65) { idx ->
                    zos.putNextEntry(ZipEntry("entry_$idx.txt"))
                    zos.write("x".toByteArray())
                    zos.closeEntry()
                }
            }
        }.toByteArray()
        assertTrue(backupRepository.restoreFullBackupZip(ByteArrayInputStream(manyEntriesZip)).isFailure)

        // 8. Duplicate backup.json entry ("backup.json" and "/backup.json")
        val emptyBackupJson = """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}"""
        val dupEntryZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("backup.json"))
                zos.write(emptyBackupJson.toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("/backup.json"))
                zos.write(emptyBackupJson.toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()
        assertTrue(backupRepository.restoreFullBackupZip(ByteArrayInputStream(dupEntryZip)).isFailure)

        // 9. Corrupted JSON inside valid ZIP
        val corruptJsonZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry(BackupRepository.BACKUP_ENTRY_NAME))
                zos.write("{corrupt json".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()
        assertTrue(backupRepository.restoreFullBackupZip(ByteArrayInputStream(corruptJsonZip)).isFailure)

        // 10. Rejection of id=0 child rows (no silent drop/overwrite)
        val zeroChildIdPayloads = listOf(
            // trackPoint id = 0 mixed with id = 1
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":500.0,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[{"id":0,"runId":1,"sequenceIndex":0,"segmentIndex":0,"timestampMs":100,"latitude":37.0,"longitude":-122.0,"cumulativeDistanceMeters":0.0,"isMoving":true},{"id":1,"runId":1,"sequenceIndex":1,"segmentIndex":0,"timestampMs":110,"latitude":37.1,"longitude":-122.1,"cumulativeDistanceMeters":100.0,"isMoving":true}],"splits":[],"personalRecords":[],"userSettings":{}}""",
            // split id = 0
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":500.0,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[],"splits":[{"id":0,"runId":1,"unitType":"KM","splitNumber":1,"distanceMeters":500.0,"durationMs":100,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"personalRecords":[],"userSettings":{}}""",
            // personalRecord id = 0
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":500.0,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[],"splits":[],"personalRecords":[{"id":0,"distanceKey":"5K","targetDistanceMeters":5000.0,"runId":1,"durationMs":1200000,"achievedAtMs":200,"startPointIndex":0,"endPointIndex":1,"isCurrentBest":true}],"userSettings":{}}""",
        )
        zeroChildIdPayloads.forEach { badChildJson ->
            val zipBytes = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zos ->
                    zos.putNextEntry(ZipEntry(BackupRepository.BACKUP_ENTRY_NAME))
                    zos.write(badChildJson.toByteArray())
                    zos.closeEntry()
                }
            }.toByteArray()
            assertTrue(backupRepository.restoreFullBackupZip(ByteArrayInputStream(zipBytes)).isFailure)
        }

        // Existing DB & DataStore MUST remain completely intact!
        assertEquals(listOf(existingRun), db.runDao().getAll().map { it.id })
        assertEquals("Keep Me", db.runDao().getAll().single().title)
        assertEquals(DistanceUnit.MILE, userSettingsRepository.settings.first().distanceUnit)
    }
}
