package com.robinworld.runtracker.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RunTrackerDatabaseAndRepositoryTest {

    private lateinit var db: RunTrackerDatabase
    private lateinit var runRepository: RunRepository
    private lateinit var shoeRepository: ShoeRepository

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
        shoeRepository = ShoeRepository(
            database = db,
            shoeDao = db.shoeDao(),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `full entity round trip and sequence ordering works across all 5 tables`() = runTest {
        val shoeId = shoeRepository.insertShoe(
            ShoeEntity(
                name = "Pegasus 41",
                brand = "Nike",
                initialDistanceMeters = 12_000.0,
                maxDistanceMeters = 650_000.0,
                isDefault = true,
                createdAtMs = 1_700_000_000_000L,
            ),
        )

        val runId = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Morning Tempo",
                notes = "Felt smooth",
                runType = RunType.TEMPO,
                startedAtMs = 1_700_000_100_000L,
                endedAtMs = 1_700_001_600_000L,
                elapsedTimeMs = 1_500_000L,
                movingTimeMs = 1_480_000L,
                distanceMeters = 5_000.0,
                elevationGainMeters = 45.2,
                elevationLossMeters = 44.0,
                avgPaceSecPerKm = 296.0,
                ngpSecPerKm = 292.0,
                rtss = 42.5,
                shoeId = shoeId,
                encodedPolyline = "_p~iF~ps|U",
            ),
        )

        // Insert out of order to verify ordering by sequenceIndex
        runRepository.insertTrackPoints(
            listOf(
                TrackPointEntity(
                    runId = runId,
                    sequenceIndex = 2,
                    segmentIndex = 0,
                    timestampMs = 1_700_000_102_000L,
                    latitude = 37.7751,
                    longitude = -122.4196,
                    altitudeMeters = 15.0,
                    accuracyMeters = 4.0f,
                    speedMps = 3.5f,
                    cumulativeDistanceMeters = 20.0,
                    isMoving = true,
                ),
                TrackPointEntity(
                    runId = runId,
                    sequenceIndex = 0,
                    segmentIndex = 0,
                    timestampMs = 1_700_000_100_000L,
                    latitude = 37.7749,
                    longitude = -122.4194,
                    altitudeMeters = 14.0,
                    accuracyMeters = 3.5f,
                    speedMps = 3.2f,
                    cumulativeDistanceMeters = 0.0,
                    isMoving = true,
                ),
                TrackPointEntity(
                    runId = runId,
                    sequenceIndex = 1,
                    segmentIndex = 0,
                    timestampMs = 1_700_000_101_000L,
                    latitude = 37.7750,
                    longitude = -122.4195,
                    altitudeMeters = null,
                    accuracyMeters = 4.2f,
                    speedMps = 3.4f,
                    cumulativeDistanceMeters = 10.0,
                    isMoving = true,
                ),
            ),
        )

        runRepository.replaceSplits(
            runId = runId,
            splits = listOf(
                SplitEntity(
                    runId = runId,
                    unitType = DistanceUnit.KM,
                    splitNumber = 2,
                    distanceMeters = 1_000.0,
                    durationMs = 295_000L,
                    elevationGainMeters = 10.0,
                    elevationLossMeters = 8.0,
                    avgGradeAdjustedPaceSecPerKm = 291.0,
                ),
                SplitEntity(
                    runId = runId,
                    unitType = DistanceUnit.KM,
                    splitNumber = 1,
                    distanceMeters = 1_000.0,
                    durationMs = 300_000L,
                    elevationGainMeters = 5.0,
                    elevationLossMeters = 6.0,
                    avgGradeAdjustedPaceSecPerKm = 299.0,
                ),
                SplitEntity(
                    runId = runId,
                    unitType = DistanceUnit.MILE,
                    splitNumber = 1,
                    distanceMeters = 1_609.344,
                    durationMs = 478_000L,
                    elevationGainMeters = 12.0,
                    elevationLossMeters = 10.0,
                    avgGradeAdjustedPaceSecPerKm = 294.0,
                ),
            ),
        )

        runRepository.recordPersonalRecord(
            PersonalRecordEntity(
                distanceKey = PersonalRecordDistance.DIST_5K.key,
                targetDistanceMeters = PersonalRecordDistance.DIST_5K.targetDistanceMeters,
                runId = runId,
                durationMs = 1_480_000L,
                achievedAtMs = 1_700_001_600_000L,
                startPointIndex = 0,
                endPointIndex = 2,
                isCurrentBest = true,
            ),
        )

        val loadedRun = runRepository.getRunById(runId)
        assertNotNull(loadedRun)
        assertEquals(RunType.TEMPO, loadedRun!!.runType)
        assertEquals(shoeId, loadedRun.shoeId)

        val points = runRepository.getTrackPoints(runId)
        assertEquals(listOf(0, 1, 2), points.map { it.sequenceIndex })
        assertNull(points[1].altitudeMeters)

        val kmSplits = runRepository.observeSplits(runId, DistanceUnit.KM).first()
        assertEquals(listOf(1, 2), kmSplits.map { it.splitNumber })
        val mileSplits = runRepository.observeSplits(runId, DistanceUnit.MILE).first()
        assertEquals(1, mileSplits.size)

        val currentPr = runRepository.getCurrentBestPr(PersonalRecordDistance.DIST_5K.key)
        assertNotNull(currentPr)
        assertEquals(1_480_000L, currentPr!!.durationMs)
    }

    @Test
    fun `deleting run cascades to track_points splits and personal_records while isolating other runs`() =
        runTest {
            val runToDelete = runRepository.insertRun(
                RunEntity(status = RunStatus.COMPLETED, startedAtMs = 1_000L, distanceMeters = 5_000.0),
            )
            val runToKeep = runRepository.insertRun(
                RunEntity(status = RunStatus.COMPLETED, startedAtMs = 2_000L, distanceMeters = 3_000.0),
            )

            runRepository.insertTrackPoint(
                TrackPointEntity(
                    runId = runToDelete,
                    sequenceIndex = 0,
                    timestampMs = 1_000L,
                    latitude = 37.0,
                    longitude = -122.0,
                ),
            )
            runRepository.insertTrackPoint(
                TrackPointEntity(
                    runId = runToKeep,
                    sequenceIndex = 0,
                    timestampMs = 2_000L,
                    latitude = 37.1,
                    longitude = -122.1,
                ),
            )

            runRepository.replaceSplits(
                runToDelete,
                listOf(
                    SplitEntity(
                        runId = runToDelete,
                        unitType = DistanceUnit.KM,
                        splitNumber = 1,
                        distanceMeters = 1_000.0,
                        durationMs = 300_000L,
                    ),
                ),
            )
            runRepository.replaceSplits(
                runToKeep,
                listOf(
                    SplitEntity(
                        runId = runToKeep,
                        unitType = DistanceUnit.KM,
                        splitNumber = 1,
                        distanceMeters = 1_000.0,
                        durationMs = 310_000L,
                    ),
                ),
            )

            runRepository.recordPersonalRecord(
                PersonalRecordEntity(
                    distanceKey = PersonalRecordDistance.DIST_1K.key,
                    targetDistanceMeters = 1_000.0,
                    runId = runToDelete,
                    durationMs = 290_000L,
                    achievedAtMs = 1_500L,
                    startPointIndex = 0,
                    endPointIndex = 1,
                    isCurrentBest = true,
                ),
            )
            runRepository.recordPersonalRecord(
                PersonalRecordEntity(
                    distanceKey = PersonalRecordDistance.DIST_400M.key,
                    targetDistanceMeters = 400.0,
                    runId = runToKeep,
                    durationMs = 95_000L,
                    achievedAtMs = 2_500L,
                    startPointIndex = 0,
                    endPointIndex = 1,
                    isCurrentBest = true,
                ),
            )

            runRepository.deleteRunById(runToDelete)

            assertNull(runRepository.getRunById(runToDelete))
            assertTrue(runRepository.getTrackPoints(runToDelete).isEmpty())
            assertTrue(runRepository.getSplits(runToDelete).isEmpty())
            assertTrue(runRepository.getPrsForRun(runToDelete).isEmpty())
            assertNull(runRepository.getCurrentBestPr(PersonalRecordDistance.DIST_1K.key))

            // Second run and its child rows remain untouched
            assertNotNull(runRepository.getRunById(runToKeep))
            assertEquals(1, runRepository.countTrackPoints(runToKeep))
            assertEquals(1, runRepository.getSplits(runToKeep).size)
            assertEquals(1, runRepository.getPrsForRun(runToKeep).size)
        }

    @Test
    fun `deleting shoe sets run shoeId to null without deleting run`() = runTest {
        val shoeId = shoeRepository.insertShoe(
            ShoeEntity(name = "Vaporfly", brand = "Nike", createdAtMs = 1_000L),
        )
        val runId = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Race",
                startedAtMs = 2_000L,
                shoeId = shoeId,
                distanceMeters = 10_000.0,
            ),
        )

        shoeRepository.deleteShoeById(shoeId)

        assertNull(shoeRepository.getShoeById(shoeId))
        val runAfterDelete = runRepository.getRunById(runId)
        assertNotNull(runAfterDelete)
        assertNull(runAfterDelete!!.shoeId)
    }

    @Test
    fun `shoe distance aggregation sums completed runs only and setDefaultShoe is atomic`() =
        runTest {
            val shoeA = shoeRepository.insertShoe(
                ShoeEntity(
                    name = "Shoe A",
                    initialDistanceMeters = 100_000.0,
                    isDefault = true,
                    createdAtMs = 100L,
                ),
            )
            val shoeB = shoeRepository.insertShoe(
                ShoeEntity(
                    name = "Shoe B",
                    initialDistanceMeters = 0.0,
                    isDefault = false,
                    createdAtMs = 200L,
                ),
            )
            val retiredShoe = shoeRepository.insertShoe(
                ShoeEntity(
                    name = "Old Shoe",
                    isRetired = true,
                    createdAtMs = 50L,
                ),
            )

            runRepository.insertRun(
                RunEntity(
                    status = RunStatus.COMPLETED,
                    startedAtMs = 1_000L,
                    distanceMeters = 8_000.0,
                    shoeId = shoeA,
                ),
            )
            runRepository.insertRun(
                RunEntity(
                    status = RunStatus.IN_PROGRESS,
                    startedAtMs = 2_000L,
                    distanceMeters = 3_000.0,
                    shoeId = shoeA,
                ),
            )

            val shoesWithDistance = shoeRepository.observeAllShoesWithDistance().first()
            val shoeADistance = shoesWithDistance.first { it.shoe.id == shoeA }.totalDistanceMeters
            val shoeBDistance = shoesWithDistance.first { it.shoe.id == shoeB }.totalDistanceMeters
            assertEquals(108_000.0, shoeADistance, 0.001)
            assertEquals(0.0, shoeBDistance, 0.001)

            shoeRepository.setDefaultShoe(shoeB)
            assertEquals(shoeB, shoeRepository.getDefaultShoe()?.id)
            assertEquals(false, shoeRepository.getShoeById(shoeA)?.isDefault)

            // Retired shoe cannot be selected as default
            shoeRepository.setDefaultShoe(retiredShoe)
            assertEquals(shoeB, shoeRepository.getDefaultShoe()?.id)

            // Retiring the current default shoe clears isDefault
            val currentB = shoeRepository.getShoeById(shoeB)!!
            shoeRepository.updateShoe(currentB.copy(isRetired = true))
            assertNull(shoeRepository.getDefaultShoe())
            assertEquals(false, shoeRepository.getShoeById(shoeB)?.isDefault)
        }

    @Test
    fun `recordPersonalRecord atomically updates current best per distanceKey`() = runTest {
        val run1 = runRepository.insertRun(
            RunEntity(status = RunStatus.COMPLETED, startedAtMs = 1_000L),
        )
        val run2 = runRepository.insertRun(
            RunEntity(status = RunStatus.COMPLETED, startedAtMs = 2_000L),
        )

        runRepository.recordPersonalRecord(
            PersonalRecordEntity(
                distanceKey = "1K",
                targetDistanceMeters = 1_000.0,
                runId = run1,
                durationMs = 260_000L,
                achievedAtMs = 1_000L,
                startPointIndex = 0,
                endPointIndex = 10,
                isCurrentBest = true,
            ),
        )
        runRepository.recordPersonalRecord(
            PersonalRecordEntity(
                distanceKey = "5K",
                targetDistanceMeters = 5_000.0,
                runId = run1,
                durationMs = 1_400_000L,
                achievedAtMs = 1_000L,
                startPointIndex = 0,
                endPointIndex = 50,
                isCurrentBest = true,
            ),
        )
        runRepository.recordPersonalRecord(
            PersonalRecordEntity(
                distanceKey = "1K",
                targetDistanceMeters = 1_000.0,
                runId = run2,
                durationMs = 245_000L,
                achievedAtMs = 2_000L,
                startPointIndex = 0,
                endPointIndex = 10,
                isCurrentBest = true,
            ),
        )

        val currentBests = runRepository.observeCurrentBestPrs().first()
        assertEquals(2, currentBests.size)
        assertEquals(245_000L, currentBests.first { it.distanceKey == "1K" }.durationMs)
        assertEquals(1_400_000L, currentBests.first { it.distanceKey == "5K" }.durationMs)

        val history1K = runRepository.observePrHistory("1K").first()
        assertEquals(2, history1K.size)
        assertEquals(1, history1K.count { it.isCurrentBest })
    }

    @Test
    fun `active run query and completed date range query behave accurately`() = runTest {
        val activeId = runRepository.insertRun(
            RunEntity(status = RunStatus.IN_PROGRESS, startedAtMs = 3_000L),
        )
        runRepository.insertRun(
            RunEntity(status = RunStatus.COMPLETED, startedAtMs = 1_000L),
        )
        runRepository.insertRun(
            RunEntity(status = RunStatus.COMPLETED, startedAtMs = 2_000L),
        )

        assertEquals(activeId, runRepository.getActiveRun()?.id)

        val paused = runRepository.getRunById(activeId)!!.copy(status = RunStatus.PAUSED)
        runRepository.updateRun(paused)
        assertEquals(activeId, runRepository.observeActiveRun().first()?.id)

        val completed = paused.copy(status = RunStatus.COMPLETED)
        runRepository.updateRun(completed)
        assertNull(runRepository.getActiveRun())

        val inRange = runRepository.observeCompletedRunsInRange(1_500L, 3_500L).first()
        assertEquals(listOf(3_000L, 2_000L), inRange.map { it.startedAtMs })
    }

    @Test
    fun `DatabaseConverters fail closed on unexpected raw enum values in SQLite`() = runTest {
        db.openHelper.writableDatabase.execSQL(
            """
            INSERT INTO runs (
                status, title, notes, runType, startedAtMs, elapsedTimeMs, movingTimeMs,
                distanceMeters, elevationGainMeters, elevationLossMeters
            ) VALUES ('INVALID_STATUS', 'Corrupt', '', 'INVALID_TYPE', 5000, 0, 0, 0.0, 0.0, 0.0)
            """.trimIndent(),
        )

        val allRuns = runRepository.observeAllRuns().first()
        assertEquals(1, allRuns.size)
        assertEquals(RunStatus.COMPLETED, allRuns.first().status)
        assertEquals(RunType.EASY, allRuns.first().runType)
    }
}
