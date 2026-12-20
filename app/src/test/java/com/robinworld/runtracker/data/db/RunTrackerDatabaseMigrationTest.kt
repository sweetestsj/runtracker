package com.robinworld.runtracker.data.db

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RunTrackerDatabaseMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `MIGRATION_1_2 preserves existing v1 run rows with null weather and persists new weather columns`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val dbFile = tempFolder.newFile("runtracker_v1.db")

            // Build exact v1 schema using raw SQLite and insert a shoe + completed run
            val v1Helper = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbFile.absolutePath)
                    .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS `shoes` (
                                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                    `name` TEXT NOT NULL,
                                    `brand` TEXT NOT NULL,
                                    `initialDistanceMeters` REAL NOT NULL,
                                    `maxDistanceMeters` REAL NOT NULL,
                                    `isDefault` INTEGER NOT NULL,
                                    `isRetired` INTEGER NOT NULL,
                                    `createdAtMs` INTEGER NOT NULL
                                )
                                """.trimIndent(),
                            )
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS `runs` (
                                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                    `status` TEXT NOT NULL,
                                    `title` TEXT NOT NULL,
                                    `notes` TEXT NOT NULL,
                                    `runType` TEXT NOT NULL,
                                    `startedAtMs` INTEGER NOT NULL,
                                    `endedAtMs` INTEGER,
                                    `elapsedTimeMs` INTEGER NOT NULL,
                                    `movingTimeMs` INTEGER NOT NULL,
                                    `distanceMeters` REAL NOT NULL,
                                    `elevationGainMeters` REAL NOT NULL,
                                    `elevationLossMeters` REAL NOT NULL,
                                    `avgPaceSecPerKm` REAL,
                                    `ngpSecPerKm` REAL,
                                    `rtss` REAL,
                                    `shoeId` INTEGER,
                                    `encodedPolyline` TEXT,
                                    FOREIGN KEY(`shoeId`) REFERENCES `shoes`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
                                )
                                """.trimIndent(),
                            )
                            db.execSQL("CREATE INDEX IF NOT EXISTS `index_runs_shoeId` ON `runs` (`shoeId`)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS `index_runs_startedAtMs` ON `runs` (`startedAtMs`)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS `index_runs_status` ON `runs` (`status`)")
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS `track_points` (
                                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                    `runId` INTEGER NOT NULL,
                                    `sequenceIndex` INTEGER NOT NULL,
                                    `segmentIndex` INTEGER NOT NULL,
                                    `timestampMs` INTEGER NOT NULL,
                                    `latitude` REAL NOT NULL,
                                    `longitude` REAL NOT NULL,
                                    `altitudeMeters` REAL,
                                    `accuracyMeters` REAL,
                                    `speedMps` REAL,
                                    `cumulativeDistanceMeters` REAL NOT NULL,
                                    `isMoving` INTEGER NOT NULL,
                                    FOREIGN KEY(`runId`) REFERENCES `runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                                )
                                """.trimIndent(),
                            )
                            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_track_points_runId_sequenceIndex` ON `track_points` (`runId`, `sequenceIndex`)")
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS `splits` (
                                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                    `runId` INTEGER NOT NULL,
                                    `unitType` TEXT NOT NULL,
                                    `splitNumber` INTEGER NOT NULL,
                                    `distanceMeters` REAL NOT NULL,
                                    `durationMs` INTEGER NOT NULL,
                                    `elevationGainMeters` REAL NOT NULL,
                                    `elevationLossMeters` REAL NOT NULL,
                                    `avgGradeAdjustedPaceSecPerKm` REAL,
                                    FOREIGN KEY(`runId`) REFERENCES `runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                                )
                                """.trimIndent(),
                            )
                            db.execSQL("CREATE INDEX IF NOT EXISTS `index_splits_runId` ON `splits` (`runId`)")
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS `personal_records` (
                                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                    `distanceKey` TEXT NOT NULL,
                                    `targetDistanceMeters` REAL NOT NULL,
                                    `runId` INTEGER NOT NULL,
                                    `durationMs` INTEGER NOT NULL,
                                    `achievedAtMs` INTEGER NOT NULL,
                                    `startPointIndex` INTEGER NOT NULL,
                                    `endPointIndex` INTEGER NOT NULL,
                                    `isCurrentBest` INTEGER NOT NULL,
                                    FOREIGN KEY(`runId`) REFERENCES `runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                                )
                                """.trimIndent(),
                            )
                            db.execSQL("CREATE INDEX IF NOT EXISTS `index_personal_records_runId` ON `personal_records` (`runId`)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS `index_personal_records_distanceKey` ON `personal_records` (`distanceKey`)")
                        }

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    })
                    .build(),
            )
            val v1Db = v1Helper.writableDatabase
            v1Db.execSQL(
                "INSERT INTO shoes (id, name, brand, initialDistanceMeters, maxDistanceMeters, isDefault, isRetired, createdAtMs) " +
                    "VALUES (10, 'Pegasus 40', 'Nike', 5000.0, 650000.0, 1, 0, 1700000000000)",
            )
            v1Db.execSQL(
                "INSERT INTO runs (id, status, title, notes, runType, startedAtMs, endedAtMs, elapsedTimeMs, movingTimeMs, " +
                    "distanceMeters, elevationGainMeters, elevationLossMeters, avgPaceSecPerKm, ngpSecPerKm, rtss, shoeId, encodedPolyline) " +
                    "VALUES (42, 'COMPLETED', 'Legacy v1 Run', 'Pre-migration run', 'TEMPO', 1700000100000, 1700001600000, " +
                    "1500000, 1480000, 5000.0, 35.0, 30.0, 296.0, 290.0, 44.0, 10, '_p~iF~ps|U')",
            )
            v1Db.close()
            v1Helper.close()

            // Open as Room v2 with MIGRATION_1_2 (Room strictly validates migrated schema!)
            val migratedDb = Room.databaseBuilder(context, RunTrackerDatabase::class.java, dbFile.absolutePath)
                .addMigrations(RunTrackerDatabase.MIGRATION_1_2)
                .allowMainThreadQueries()
                .build()

            try {
                val legacyRun = migratedDb.runDao().getById(42L)
                assertNotNull(legacyRun)
                assertEquals("Legacy v1 Run", legacyRun!!.title)
                assertEquals("Pre-migration run", legacyRun.notes)
                assertEquals(RunStatus.COMPLETED, legacyRun.status)
                assertEquals(RunType.TEMPO, legacyRun.runType)
                assertEquals(5_000.0, legacyRun.distanceMeters, 1e-6)
                assertEquals(10L, legacyRun.shoeId)
                assertNull(legacyRun.weatherTempC)
                assertNull(legacyRun.weatherFeelsLikeC)
                assertNull(legacyRun.weatherHumidityPct)
                assertNull(legacyRun.weatherWindSpeedKmh)
                assertNull(legacyRun.weatherWindGustsKmh)
                assertNull(legacyRun.weatherWindDirectionDeg)
                assertNull(legacyRun.weatherCode)
                assertNull(legacyRun.toWeatherSnapshot())

                // Insert a new v2 run with weather columns and verify full persistence
                val newRunId = migratedDb.runDao().insert(
                    RunEntity(
                        status = RunStatus.COMPLETED,
                        title = "Windy v2 Run",
                        startedAtMs = 1_700_010_000_000L,
                        distanceMeters = 3_000.0,
                        weatherTempC = 14.5,
                        weatherFeelsLikeC = 12.0,
                        weatherHumidityPct = 71,
                        weatherWindSpeedKmh = 22.0,
                        weatherWindGustsKmh = 35.0,
                        weatherWindDirectionDeg = 315.0,
                        weatherCode = 3,
                    ),
                )
                val loaded = migratedDb.runDao().getById(newRunId)!!
                val weather = loaded.toWeatherSnapshot()
                assertNotNull(weather)
                assertEquals(14.5, weather!!.temperatureC, 1e-9)
                assertEquals(12.0, weather.feelsLikeC!!, 1e-9)
                assertEquals(71, weather.humidityPct)
                assertEquals(22.0, weather.windSpeedKmh, 1e-9)
                assertEquals(35.0, weather.windGustsKmh!!, 1e-9)
                assertEquals(315.0, weather.windDirectionDeg, 1e-9)
                assertEquals(3, weather.weatherCode)
            } finally {
                migratedDb.close()
            }
        }
}
