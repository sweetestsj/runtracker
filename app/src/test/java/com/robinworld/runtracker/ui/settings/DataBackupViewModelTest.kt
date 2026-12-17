package com.robinworld.runtracker.ui.settings

import android.content.Context
import android.os.Looper
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunTrackerDatabase
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.export.BackupRepository
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.service.Clock
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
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
class DataBackupViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: RunTrackerDatabase
    private lateinit var runRepository: RunRepository
    private lateinit var shoeRepository: ShoeRepository
    private lateinit var userSettingsRepository: UserSettingsRepository
    private lateinit var backupRepository: BackupRepository
    private lateinit var dataStoreScope: CoroutineScope

    private val fixedMs = LocalDate.of(2025, 4, 9).atTime(10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val clock = object : Clock {
        override fun nowMs(): Long = fixedMs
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
        val prefsFile = File(tempFolder.newFolder(), "data_backup_vm.preferences_pb")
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

    private fun awaitOnMain(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (!predicate()) Thread.sleep(10L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Timed out waiting for DataBackupViewModel state", predicate())
    }

    @Test
    fun `summary export restore null stream and corrupt file handling work cleanly`() = runBlocking {
        val store = ViewModelStore()
        val vm = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    DataBackupViewModel(backupRepository, clock) as T
            },
        )[DataBackupViewModel::class.java]
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val job = scope.launch { vm.uiState.collect {} }

        try {
            assertEquals("runtracker_backup_20250409.zip", vm.suggestedBackupFilename())

            val shoeId = shoeRepository.insertShoe(ShoeEntity(name = "Pegasus", createdAtMs = 100L))
            runRepository.insertRun(RunEntity(status = RunStatus.COMPLETED, title = "Saved Run", startedAtMs = 200L, shoeId = shoeId))
            userSettingsRepository.setDistanceUnit(DistanceUnit.MILE)

            awaitOnMain {
                vm.uiState.value.summary.runCount == 1 && vm.uiState.value.summary.shoeCount == 1
            }

            // Export to ZIP
            val zipOut = ByteArrayOutputStream()
            vm.exportFullBackup { zipOut }
            awaitOnMain { !vm.uiState.value.isWorking && vm.uiState.value.statusMessage != null }
            assertTrue(vm.uiState.value.statusMessage!!.contains("Backup exported"))
            vm.clearStatus()

            // Wipe DB & reset unit
            db.runDao().deleteAll()
            db.shoeDao().deleteAll()
            userSettingsRepository.resetToDefaults()
            awaitOnMain { vm.uiState.value.summary.runCount == 0 && vm.uiState.value.summary.shoeCount == 0 }

            // Restore from ZIP
            val zipBytes = zipOut.toByteArray()
            vm.restoreFullBackup { ByteArrayInputStream(zipBytes) }
            awaitOnMain {
                !vm.uiState.value.isWorking &&
                    vm.uiState.value.statusMessage != null &&
                    vm.uiState.value.summary.runCount == 1
            }
            assertTrue(vm.uiState.value.statusMessage!!.contains("Backup restored"))
            assertEquals(DistanceUnit.MILE, userSettingsRepository.settings.first().distanceUnit)
            vm.clearStatus()

            // Null stream surfaces errorMessage cleanly without wiping DB
            vm.restoreFullBackup { null }
            awaitOnMain { !vm.uiState.value.isWorking && vm.uiState.value.errorMessage != null }
            assertNotNull(vm.uiState.value.errorMessage)
            assertEquals(1, vm.uiState.value.summary.runCount)
            vm.clearError()

            // Corrupt ZIP fails closed cleanly
            vm.restoreFullBackup { ByteArrayInputStream("bad".toByteArray()) }
            awaitOnMain { !vm.uiState.value.isWorking && vm.uiState.value.errorMessage != null }
            assertEquals(1, vm.uiState.value.summary.runCount)
            vm.clearError()
        } finally {
            job.cancel()
            scope.cancel()
            store.clear()
        }
    }

    @Test
    fun `concurrent export or restore calls while operation is in flight are rejected deterministically`() = runBlocking {
        val store = ViewModelStore()
        val vm = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    DataBackupViewModel(backupRepository, clock) as T
            },
        )[DataBackupViewModel::class.java]
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val job = scope.launch { vm.uiState.collect {} }

        try {
            shoeRepository.insertShoe(ShoeEntity(name = "Speed", createdAtMs = 10L))
            awaitOnMain { vm.uiState.value.summary.shoeCount == 1 }

            val enteredWrite = java.util.concurrent.CountDownLatch(1)
            val allowFinish = java.util.concurrent.CountDownLatch(1)
            val firstOut = ByteArrayOutputStream()
            val blockingOut = object : java.io.OutputStream() {
                override fun write(b: Int) {
                    enteredWrite.countDown()
                    allowFinish.await()
                    firstOut.write(b)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    enteredWrite.countDown()
                    allowFinish.await()
                    firstOut.write(b, off, len)
                }
            }
            val secondOut = ByteArrayOutputStream()

            vm.exportFullBackup { blockingOut }
            assertTrue(enteredWrite.await(3, java.util.concurrent.TimeUnit.SECONDS))
            // Second export & concurrent restore while first is actively in flight must be ignored
            vm.exportFullBackup { secondOut }
            vm.restoreFullBackup { ByteArrayInputStream(ByteArray(0)) }

            allowFinish.countDown()
            awaitOnMain { !vm.uiState.value.isWorking && vm.uiState.value.statusMessage != null }

            assertTrue(firstOut.size() > 0)
            assertEquals(0, secondOut.size())
            assertEquals(null, vm.uiState.value.errorMessage)
        } finally {
            job.cancel()
            scope.cancel()
            store.clear()
        }
    }
}
