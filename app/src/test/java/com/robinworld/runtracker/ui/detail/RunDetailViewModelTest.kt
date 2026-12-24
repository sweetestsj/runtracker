package com.robinworld.runtracker.ui.detail

import android.content.Context
import android.os.Looper
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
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
import com.robinworld.runtracker.data.export.BackupRepository
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.service.Clock
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RunDetailViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class GatedExecutor(
        private val delegate: ExecutorService,
    ) : Executor {
        @Volatile
        private var pendingGate: Pair<CountDownLatch, CountDownLatch>? = null

        fun armNextGate(): Pair<CountDownLatch, CountDownLatch> {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            pendingGate = entered to release
            return entered to release
        }

        override fun execute(command: Runnable) {
            val gate = pendingGate
            if (gate != null) {
                pendingGate = null
                delegate.execute {
                    gate.first.countDown()
                    gate.second.await(5, TimeUnit.SECONDS)
                    command.run()
                }
            } else {
                delegate.execute(command)
            }
        }
    }

    private lateinit var queryExecutorDelegate: ExecutorService
    private lateinit var queryExecutor: GatedExecutor
    private lateinit var db: RunTrackerDatabase
    private lateinit var runRepository: RunRepository
    private lateinit var shoeRepository: ShoeRepository
    private lateinit var userSettingsRepository: UserSettingsRepository
    private lateinit var backupRepository: BackupRepository
    private lateinit var dataStoreScope: CoroutineScope

    private val testClock = object : Clock {
        override fun nowMs(): Long = 1_700_000_000_000L
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        queryExecutorDelegate = Executors.newSingleThreadExecutor()
        queryExecutor = GatedExecutor(queryExecutorDelegate)
        db = Room.inMemoryDatabaseBuilder(context, RunTrackerDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(queryExecutor)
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
        val prefsFile = File(tempFolder.newFolder(), "detail_prefs.preferences_pb")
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
            clock = testClock,
        )
    }

    @After
    fun tearDown() {
        dataStoreScope.cancel()
        db.close()
        queryExecutorDelegate.shutdownNow()
    }

    private fun awaitOnMain(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (!predicate()) {
                Thread.sleep(10L)
            }
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Timed out waiting for RunDetailViewModel state", predicate())
    }

    @Test
    fun `invalid or missing runId fails closed with NotFound`() = runBlocking {
        val store = ViewModelStore()
        try {
            val vmMissing = RunDetailViewModel(
                savedStateHandle = SavedStateHandle(),
                runRepository = runRepository,
                shoeRepository = shoeRepository,
                userSettingsRepository = userSettingsRepository,
                backupRepository = backupRepository,
            )
            assertTrue(vmMissing.uiState.value.loadState is RunDetailLoadState.NotFound)

            val vmBadString = RunDetailViewModel(
                savedStateHandle = SavedStateHandle(mapOf(RUN_DETAIL_ARG_ID to "not-a-number")),
                runRepository = runRepository,
                shoeRepository = shoeRepository,
                userSettingsRepository = userSettingsRepository,
                backupRepository = backupRepository,
            )
            assertTrue(vmBadString.uiState.value.loadState is RunDetailLoadState.NotFound)

            val vmNegative = RunDetailViewModel(
                savedStateHandle = SavedStateHandle(mapOf(RUN_DETAIL_ARG_ID to "-5")),
                runRepository = runRepository,
                shoeRepository = shoeRepository,
                userSettingsRepository = userSettingsRepository,
                backupRepository = backupRepository,
            )
            assertTrue(vmNegative.uiState.value.loadState is RunDetailLoadState.NotFound)
        } finally {
            store.clear()
        }
    }

    @Test
    fun `loads detail charts splits PR highlight switches units edits metadata and deletes promoting next PR`() = runBlocking {
        val shoe1 = shoeRepository.insertShoe(ShoeEntity(name = "Pegasus 41", createdAtMs = 100L))
        val shoe2 = shoeRepository.insertShoe(ShoeEntity(name = "Endorphin Speed", createdAtMs = 200L))

        val olderRunId = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Older Run",
                startedAtMs = 1_000_000L,
                distanceMeters = 2_000.0,
                movingTimeMs = 560_000L,
                shoeId = shoe1,
            ),
        )
        runRepository.recordPersonalRecord(
            PersonalRecordEntity(
                distanceKey = PersonalRecordDistance.DIST_1K.key,
                targetDistanceMeters = 1_000.0,
                runId = olderRunId,
                durationMs = 270_000L,
                achievedAtMs = 1_000_000L,
                startPointIndex = 0,
                endPointIndex = 5,
                isCurrentBest = false,
            ),
        )

        val targetRunId = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Morning Workout",
                notes = "Initial notes",
                runType = RunType.TEMPO,
                startedAtMs = 2_000_000L,
                endedAtMs = 2_450_000L,
                elapsedTimeMs = 450_000L,
                movingTimeMs = 420_000L,
                distanceMeters = 1_700.0,
                elevationGainMeters = 22.0,
                elevationLossMeters = 14.0,
                avgPaceSecPerKm = 247.0,
                ngpSecPerKm = 242.0,
                rtss = 28.0,
                shoeId = shoe1,
            ),
        )

        runRepository.insertTrackPoints(
            listOf(
                TrackPointEntity(runId = targetRunId, sequenceIndex = 0, segmentIndex = 0, timestampMs = 2_000_000L, latitude = 37.770, longitude = -122.420, altitudeMeters = 10.0, speedMps = 4.0f, cumulativeDistanceMeters = 0.0, isMoving = true),
                TrackPointEntity(runId = targetRunId, sequenceIndex = 1, segmentIndex = 0, timestampMs = 2_125_000L, latitude = 37.774, longitude = -122.420, altitudeMeters = 18.0, speedMps = 4.0f, cumulativeDistanceMeters = 500.0, isMoving = true),
                TrackPointEntity(runId = targetRunId, sequenceIndex = 2, segmentIndex = 0, timestampMs = 2_250_000L, latitude = 37.778, longitude = -122.420, altitudeMeters = 26.0, speedMps = 4.0f, cumulativeDistanceMeters = 1_000.0, isMoving = true),
                TrackPointEntity(runId = targetRunId, sequenceIndex = 3, segmentIndex = 1, timestampMs = 2_280_000L, latitude = 37.779, longitude = -122.419, altitudeMeters = 26.0, speedMps = 4.0f, cumulativeDistanceMeters = 1_000.0, isMoving = true),
                TrackPointEntity(runId = targetRunId, sequenceIndex = 4, segmentIndex = 1, timestampMs = 2_450_000L, latitude = 37.784, longitude = -122.419, altitudeMeters = 20.0, speedMps = 4.12f, cumulativeDistanceMeters = 1_700.0, isMoving = true),
            ),
        )

        runRepository.replaceSplits(
            targetRunId,
            listOf(
                SplitEntity(runId = targetRunId, unitType = DistanceUnit.KM, splitNumber = 1, distanceMeters = 1_000.0, durationMs = 250_000L, elevationGainMeters = 16.0, elevationLossMeters = 0.0, avgGradeAdjustedPaceSecPerKm = 244.0),
                SplitEntity(runId = targetRunId, unitType = DistanceUnit.KM, splitNumber = 2, distanceMeters = 700.0, durationMs = 170_000L, elevationGainMeters = 0.0, elevationLossMeters = 6.0, avgGradeAdjustedPaceSecPerKm = 240.0),
            ),
        )

        runRepository.recordPersonalRecord(
            PersonalRecordEntity(
                distanceKey = PersonalRecordDistance.DIST_1K.key,
                targetDistanceMeters = 1_000.0,
                runId = targetRunId,
                durationMs = 250_000L,
                achievedAtMs = 2_250_000L,
                startPointIndex = 0,
                endPointIndex = 2,
                isCurrentBest = true,
            ),
        )

        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return RunDetailViewModel(
                    savedStateHandle = SavedStateHandle(mapOf(RUN_DETAIL_ARG_ID to targetRunId.toString())),
                    runRepository = runRepository,
                    shoeRepository = shoeRepository,
                    userSettingsRepository = userSettingsRepository,
                    backupRepository = backupRepository,
                ) as T
            }
        }
        val vm = ViewModelProvider(store, factory)[RunDetailViewModel::class.java]
        val collectScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collector = collectScope.launch { vm.uiState.collect {} }

        try {
            awaitOnMain { vm.uiState.value.loadState is RunDetailLoadState.Ready }
            val content = (vm.uiState.value.loadState as RunDetailLoadState.Ready).content
            assertEquals("Morning Workout", content.displayTitle)
            assertEquals("Pegasus 41", content.shoeName)
            assertEquals(2, content.splits.size)
            assertEquals(DistanceUnit.KM, content.splits.first().unitType)
            assertEquals(100, content.paceZones.sumOf { it.percentage })
            assertEquals(3, content.paceSegments.size)

            // PR segment highlight toggles cleanly
            val prId = content.prs.single().id
            vm.selectPrHighlight(prId)
            awaitOnMain {
                (vm.uiState.value.loadState as? RunDetailLoadState.Ready)?.content?.selectedPrId == prId
            }
            val highlighted = (vm.uiState.value.loadState as RunDetailLoadState.Ready).content
            assertEquals(listOf(true, true, false), highlighted.paceSegments.map { it.isPrHighlighted })
            assertEquals(3, highlighted.highlightedRoutePoints.size)

            // Scrubbing works & NaN clears cleanly
            vm.onScrubChart(0.5f)
            awaitOnMain {
                (vm.uiState.value.loadState as? RunDetailLoadState.Ready)?.content?.scrubSample != null
            }
            val scrubbed = (vm.uiState.value.loadState as RunDetailLoadState.Ready).content
            assertEquals(850.0, scrubbed.scrubSample!!.distanceMeters, 1.0)
            assertNotNull(scrubbed.scrubLocation)

            vm.onScrubChart(Float.NaN)
            awaitOnMain {
                (vm.uiState.value.loadState as? RunDetailLoadState.Ready)?.content?.scrubSample == null
            }

            // Switch unit KM -> MILE recomputes 2 mile splits on the fly
            userSettingsRepository.setDistanceUnit(DistanceUnit.MILE)
            awaitOnMain {
                (vm.uiState.value.loadState as? RunDetailLoadState.Ready)?.content?.unit == DistanceUnit.MILE
            }
            val mileContent = (vm.uiState.value.loadState as RunDetailLoadState.Ready).content
            assertEquals(2, mileContent.splits.size)
            assertEquals(DistanceUnit.MILE, mileContent.splits.first().unitType)

            // Edit metadata updates Room without losing metrics
            vm.updateMetadata(
                title = "Speed Progression",
                notes = "Strong negative split",
                runType = RunType.RACE,
                shoeId = shoe2,
            )
            awaitOnMain {
                (vm.uiState.value.loadState as? RunDetailLoadState.Ready)?.content?.displayTitle == "Speed Progression"
            }
            val editedContent = (vm.uiState.value.loadState as RunDetailLoadState.Ready).content
            assertEquals("Strong negative split", editedContent.run.notes)
            assertEquals(RunType.RACE, editedContent.run.runType)
            assertEquals("Endorphin Speed", editedContent.shoeName)
            assertEquals(1_700.0, editedContent.run.distanceMeters, 0.01)

            // Monotonic loadGen++ guard: switching to olderRunId supersedes previous stream cleanly
            vm.loadRun(olderRunId)
            awaitOnMain {
                (vm.uiState.value.loadState as? RunDetailLoadState.Ready)?.content?.run?.id == olderRunId
            }
            assertEquals("Older Run", (vm.uiState.value.loadState as RunDetailLoadState.Ready).content.displayTitle)

            // Switch back to targetRunId, export GPX, and delete -> promotes olderRunId 1K PR & clears shoe2 mileage
            vm.loadRun(targetRunId)
            awaitOnMain {
                (vm.uiState.value.loadState as? RunDetailLoadState.Ready)?.content?.run?.id == targetRunId
            }

            val suggestedName = vm.suggestedGpxFilename()
            assertNotNull(suggestedName)
            assertTrue(suggestedName!!.endsWith(".gpx"))

            val gpxOut = ByteArrayOutputStream()
            vm.exportGpx { gpxOut }
            awaitOnMain { !vm.uiState.value.isExportingGpx && vm.uiState.value.statusMessage != null }
            assertTrue(vm.uiState.value.statusMessage!!.contains("GPX exported"))
            val gpxXml = gpxOut.toString(StandardCharsets.UTF_8.name())
            assertTrue(gpxXml.contains("<gpx version=\"1.1\""))
            assertTrue(gpxXml.contains("<trkseg>"))
            vm.clearStatus()

            vm.exportGpx { null }
            awaitOnMain { !vm.uiState.value.isExportingGpx && vm.uiState.value.errorMessage != null }
            vm.clearError()

            // Concurrent exportGpx double-tap while first export is actively in flight must be rejected cleanly
            val enteredExport = java.util.concurrent.CountDownLatch(1)
            val allowExportFinish = java.util.concurrent.CountDownLatch(1)
            val firstGpxOut = ByteArrayOutputStream()
            val blockingGpxOut = object : java.io.OutputStream() {
                override fun write(b: Int) {
                    enteredExport.countDown()
                    allowExportFinish.await()
                    firstGpxOut.write(b)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    enteredExport.countDown()
                    allowExportFinish.await()
                    firstGpxOut.write(b, off, len)
                }
            }
            val secondGpxOut = ByteArrayOutputStream()

            vm.exportGpx { blockingGpxOut }
            assertTrue(enteredExport.await(3, java.util.concurrent.TimeUnit.SECONDS))
            vm.exportGpx { secondGpxOut }
            allowExportFinish.countDown()
            awaitOnMain { !vm.uiState.value.isExportingGpx && vm.uiState.value.statusMessage != null }
            assertTrue(firstGpxOut.size() > 0)
            assertEquals(0, secondGpxOut.size())
            vm.clearStatus()

            // Concurrent exportGpx double-tap while updateMetadata holds mutationMutex must also reject duplicate export!
            val queuedExport1 = ByteArrayOutputStream()
            val queuedExport2 = ByteArrayOutputStream()
            val (enteredMetaQuery, releaseMetaQuery) = queryExecutor.armNextGate()
            try {
                vm.updateMetadata("Held Mutex Title", "Strong negative split", RunType.RACE, shoe2)
                assertTrue(enteredMetaQuery.await(3, TimeUnit.SECONDS))
                vm.exportGpx { queuedExport1 }
                vm.exportGpx { queuedExport2 }
            } finally {
                releaseMetaQuery.countDown()
            }
            awaitOnMain {
                !vm.uiState.value.isSavingMetadata &&
                    !vm.uiState.value.isExportingGpx &&
                    vm.uiState.value.statusMessage != null &&
                    (vm.uiState.value.loadState as? RunDetailLoadState.Ready)?.content?.displayTitle == "Held Mutex Title"
            }
            assertTrue(queuedExport1.size() > 0)
            assertEquals(0, queuedExport2.size())
            vm.clearStatus()

            val shoesBeforeDelete = shoeRepository.observeAllShoesWithDistance().first()
            assertEquals(1_700.0, shoesBeforeDelete.first { it.shoe.id == shoe2 }.totalDistanceMeters, 0.01)

            vm.deleteRun()
            awaitOnMain { vm.uiState.value.loadState is RunDetailLoadState.Deleted }
            assertNull(runRepository.getRunById(targetRunId))

            val promotedPr = runRepository.getCurrentBestPr(PersonalRecordDistance.DIST_1K.key)
            assertNotNull(promotedPr)
            assertEquals(olderRunId, promotedPr!!.runId)
            assertTrue(promotedPr.isCurrentBest)

            val shoesAfterDelete = shoeRepository.observeAllShoesWithDistance().first()
            assertEquals(0.0, shoesAfterDelete.first { it.shoe.id == shoe2 }.totalDistanceMeters, 0.01)
        } finally {
            collector.cancel()
            collectScope.cancel()
            store.clear()
        }
    }

    @Test
    fun `blank title fallback retired shoe preservation deselection shoe deletion and delete failure or race remain safe`() = runBlocking {
        val activeShoe = shoeRepository.insertShoe(ShoeEntity(name = "Active Shoe", createdAtMs = 100L))
        val assignedRetiredShoe = shoeRepository.insertShoe(
            ShoeEntity(name = "Legacy Retired", isRetired = true, createdAtMs = 200L),
        )
        val otherRetiredShoe = shoeRepository.insertShoe(
            ShoeEntity(name = "Other Retired", isRetired = true, createdAtMs = 300L),
        )

        val run1 = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Morning Run",
                notes = "Keep me",
                runType = RunType.EASY,
                startedAtMs = 1_700_000_000_000L,
                distanceMeters = 3_000.0,
                movingTimeMs = 900_000L,
                shoeId = assignedRetiredShoe,
            ),
        )
        val run2 = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Second Run",
                runType = RunType.TEMPO,
                startedAtMs = 1_700_100_000_000L,
                distanceMeters = 4_000.0,
                movingTimeMs = 1_000_000L,
                shoeId = activeShoe,
            ),
        )

        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return RunDetailViewModel(
                    savedStateHandle = SavedStateHandle(mapOf(RUN_DETAIL_ARG_ID to run1)),
                    runRepository = runRepository,
                    shoeRepository = shoeRepository,
                    userSettingsRepository = userSettingsRepository,
                    backupRepository = backupRepository,
                ) as T
            }
        }
        val vm = ViewModelProvider(store, factory)[RunDetailViewModel::class.java]
        val collectScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collector = collectScope.launch { vm.uiState.collect {} }

        try {
            awaitOnMain { vm.uiState.value.loadState is RunDetailLoadState.Ready }
            val initial = (vm.uiState.value.loadState as RunDetailLoadState.Ready).content
            assertEquals("Legacy Retired", initial.shoeName)
            // Only active shoes + currently assigned retired shoe appear in editableShoes
            assertEquals(
                setOf(activeShoe, assignedRetiredShoe),
                initial.editableShoes.map { it.id }.toSet(),
            )
            assertTrue(initial.editableShoes.none { it.id == otherRetiredShoe })

            // Blank title trims & falls back to generated default title while preserving assigned shoe
            vm.updateMetadata(
                title = "   \n  ",
                notes = "  trimmed note  ",
                runType = RunType.RECOVERY,
                shoeId = assignedRetiredShoe,
            )
            awaitOnMain {
                val ready = vm.uiState.value.loadState as? RunDetailLoadState.Ready
                ready?.content?.run?.notes == "trimmed note"
            }
            val afterBlankTitle = (vm.uiState.value.loadState as RunDetailLoadState.Ready).content
            assertTrue(afterBlankTitle.displayTitle.endsWith("Run"))
            assertEquals(assignedRetiredShoe, afterBlankTitle.run.shoeId)

            // Deleting assigned shoe reactively clears shoeName to null via ON DELETE SET NULL
            shoeRepository.deleteShoeById(assignedRetiredShoe)
            awaitOnMain {
                val ready = vm.uiState.value.loadState as? RunDetailLoadState.Ready
                ready?.content?.shoeName == null && ready?.content?.run?.shoeId == null
            }

            // Assign activeShoe then explicitly deselect to null
            vm.updateMetadata("Morning Run", "trimmed note", RunType.EASY, activeShoe)
            awaitOnMain {
                (vm.uiState.value.loadState as? RunDetailLoadState.Ready)?.content?.shoeName == "Active Shoe"
            }
            vm.updateMetadata("Morning Run", "trimmed note", RunType.EASY, null)
            awaitOnMain {
                val ready = vm.uiState.value.loadState as? RunDetailLoadState.Ready
                ready?.content?.shoeName == null && ready?.content?.run?.shoeId == null
            }

            // SQLite trigger forces deleteRunById failure -> UI MUST NOT strand on Loading/Deleted
            val sqliteDb = db.openHelper.writableDatabase
            sqliteDb.execSQL(
                """
                CREATE TRIGGER fail_run_delete BEFORE DELETE ON runs
                BEGIN
                    SELECT RAISE(ABORT, 'Simulated delete error');
                END;
                """.trimIndent(),
            )
            vm.deleteRun()
            awaitOnMain { vm.uiState.value.errorMessage != null }
            assertTrue(vm.uiState.value.loadState is RunDetailLoadState.Ready)
            assertEquals(false, vm.uiState.value.isDeleting)
            assertNotNull(runRepository.getRunById(run1))
            vm.clearError()
            awaitOnMain { vm.uiState.value.errorMessage == null }
            sqliteDb.execSQL("DROP TRIGGER fail_run_delete;")

            // Race test: deleteRun(run1) immediately superseded by loadRun(run2) must NOT overwrite run2 with Deleted
            vm.deleteRun()
            vm.loadRun(run2)
            awaitOnMain {
                (vm.uiState.value.loadState as? RunDetailLoadState.Ready)?.content?.run?.id == run2
            }
            assertEquals("Second Run", (vm.uiState.value.loadState as RunDetailLoadState.Ready).content.displayTitle)
        } finally {
            collector.cancel()
            collectScope.cancel()
            store.clear()
        }
    }

    @Test
    fun `loads stored weather runBearingDeg and 500m interval splits from Room`() = runBlocking {
        val runId = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Breezy 1K",
                startedAtMs = 1_700_000_000_000L,
                endedAtMs = 1_700_000_250_000L,
                elapsedTimeMs = 250_000L,
                movingTimeMs = 250_000L,
                distanceMeters = 1_000.0,
                avgPaceSecPerKm = 250.0,
                weatherTempC = 16.0,
                weatherFeelsLikeC = 14.5,
                weatherHumidityPct = 58,
                weatherWindSpeedKmh = 18.0,
                weatherWindGustsKmh = 27.0,
                weatherWindDirectionDeg = 0.0,
                weatherCode = 2,
            ),
        )
        runRepository.insertTrackPoints(
            listOf(
                TrackPointEntity(runId = runId, sequenceIndex = 0, timestampMs = 1_700_000_000_000L, latitude = 37.770, longitude = -122.420, cumulativeDistanceMeters = 0.0, isMoving = true),
                TrackPointEntity(runId = runId, sequenceIndex = 1, timestampMs = 1_700_000_120_000L, latitude = 37.7745, longitude = -122.420, cumulativeDistanceMeters = 500.0, isMoving = true),
                TrackPointEntity(runId = runId, sequenceIndex = 2, timestampMs = 1_700_000_250_000L, latitude = 37.779, longitude = -122.420, cumulativeDistanceMeters = 1_000.0, isMoving = true),
            ),
        )

        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return RunDetailViewModel(
                    savedStateHandle = SavedStateHandle(mapOf(RUN_DETAIL_ARG_ID to runId)),
                    runRepository = runRepository,
                    shoeRepository = shoeRepository,
                    userSettingsRepository = userSettingsRepository,
                    backupRepository = backupRepository,
                ) as T
            }
        }
        val vm = ViewModelProvider(store, factory)[RunDetailViewModel::class.java]
        val collectScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        val collector = collectScope.launch { vm.uiState.collect {} }
        try {
            awaitOnMain { vm.uiState.value.loadState is RunDetailLoadState.Ready }
            val content = (vm.uiState.value.loadState as RunDetailLoadState.Ready).content
            assertNotNull(content.weather)
            assertEquals(16.0, content.weather!!.temperatureC, 1e-9)
            assertEquals(18.0, content.weather.windSpeedKmh, 1e-9)
            assertEquals(27.0, content.weather.windGustsKmh!!, 1e-9)
            assertEquals(0.0, content.runBearingDeg!!, 1.0)
            assertEquals(2, content.splits500m.size)
            assertEquals(500.0, content.splits500m[0].distanceMeters, 1e-6)
            assertEquals(120_000L, content.splits500m[0].durationMs)
            assertEquals(250_000L, content.splits500m[1].cumulativeDurationMs)
        } finally {
            collector.cancel()
            collectScope.cancel()
            store.clear()
        }
    }

    @Test
    fun `drops ghost trailing 500m split and reconciles cumulative time to run movingTimeMs`() = runBlocking {
        val runId = runRepository.insertRun(
            RunEntity(
                status = RunStatus.COMPLETED,
                title = "Exact 1.5k + 2m",
                startedAtMs = 1_700_000_000_000L,
                endedAtMs = 1_700_000_378_000L,
                elapsedTimeMs = 378_000L,
                movingTimeMs = 378_000L,
                distanceMeters = 1_502.0,
                avgPaceSecPerKm = 250.0,
            ),
        )
        runRepository.insertTrackPoints(
            listOf(
                TrackPointEntity(runId = runId, sequenceIndex = 0, timestampMs = 1_700_000_000_000L, latitude = 37.770, longitude = -122.420, altitudeMeters = 10.0, cumulativeDistanceMeters = 0.0, isMoving = true),
                TrackPointEntity(runId = runId, sequenceIndex = 1, timestampMs = 1_700_000_125_000L, latitude = 37.7745, longitude = -122.420, altitudeMeters = 10.0, cumulativeDistanceMeters = 500.0, isMoving = true),
                TrackPointEntity(runId = runId, sequenceIndex = 2, timestampMs = 1_700_000_250_000L, latitude = 37.779, longitude = -122.420, altitudeMeters = 10.0, cumulativeDistanceMeters = 1_000.0, isMoving = true),
                TrackPointEntity(runId = runId, sequenceIndex = 3, timestampMs = 1_700_000_375_000L, latitude = 37.7835, longitude = -122.420, altitudeMeters = 12.0, cumulativeDistanceMeters = 1_500.0, isMoving = true),
                TrackPointEntity(runId = runId, sequenceIndex = 4, timestampMs = 1_700_000_375_500L, latitude = 37.78352, longitude = -122.420, altitudeMeters = 13.5, cumulativeDistanceMeters = 1_502.0, isMoving = true),
            ),
        )

        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return RunDetailViewModel(
                    savedStateHandle = SavedStateHandle(mapOf(RUN_DETAIL_ARG_ID to runId)),
                    runRepository = runRepository,
                    shoeRepository = shoeRepository,
                    userSettingsRepository = userSettingsRepository,
                    backupRepository = backupRepository,
                ) as T
            }
        }
        val vm = ViewModelProvider(store, factory)[RunDetailViewModel::class.java]
        val collectScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collector = collectScope.launch { vm.uiState.collect {} }
        try {
            awaitOnMain { vm.uiState.value.loadState is RunDetailLoadState.Ready }
            val content = (vm.uiState.value.loadState as RunDetailLoadState.Ready).content
            assertEquals(3, content.splits500m.size)
            val last = content.splits500m.last()
            assertEquals(1_500.0, last.endDistanceMeters, 1e-6)
            assertEquals(false, last.isPartial)
            assertEquals(128_000L, last.durationMs)
            assertEquals(378_000L, last.cumulativeDurationMs)
            assertEquals(content.run.movingTimeMs, last.cumulativeDurationMs)
            assertEquals(256.0, last.paceSecPerKm!!, 1e-6)
            assertEquals(6.0, last.paceDeltaVsAvgSecPerKm!!, 1e-6)
            assertEquals(3.5, last.elevationGainMeters, 1e-6)
        } finally {
            collector.cancel()
            collectScope.cancel()
            store.clear()
        }
    }
}
