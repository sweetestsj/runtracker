package com.robinworld.runtracker.ui.gear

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
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.AnalyticsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.domain.gear.ShoeWearWarning
import com.robinworld.runtracker.service.Clock
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class ShoesViewModelTest {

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

    private lateinit var txExecutorDelegate: ExecutorService
    private lateinit var txExecutor: GatedExecutor
    private lateinit var db: RunTrackerDatabase
    private lateinit var runRepository: RunRepository
    private lateinit var shoeRepository: ShoeRepository
    private lateinit var analyticsRepository: AnalyticsRepository
    private lateinit var userSettingsRepository: UserSettingsRepository
    private lateinit var dataStoreScope: CoroutineScope

    private var clockMs = 1_700_000_000_000L
    private val fakeClock = object : Clock {
        override fun nowMs(): Long = clockMs
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        txExecutorDelegate = Executors.newSingleThreadExecutor()
        txExecutor = GatedExecutor(txExecutorDelegate)
        db = Room.inMemoryDatabaseBuilder(context, RunTrackerDatabase::class.java)
            .allowMainThreadQueries()
            .setTransactionExecutor(txExecutor)
            .build()
        runRepository = RunRepository(
            database = db,
            runDao = db.runDao(),
            trackPointDao = db.trackPointDao(),
            splitDao = db.splitDao(),
            personalRecordDao = db.personalRecordDao(),
        )
        shoeRepository = ShoeRepository(database = db, shoeDao = db.shoeDao())
        analyticsRepository = AnalyticsRepository(
            runDao = db.runDao(),
            personalRecordDao = db.personalRecordDao(),
            shoeDao = db.shoeDao(),
            trackPointDao = db.trackPointDao(),
        )
        val prefsFile = File(tempFolder.newFolder(), "shoes_prefs.preferences_pb")
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = dataStoreScope,
            produceFile = { prefsFile },
        )
        userSettingsRepository = UserSettingsRepository(dataStore)
    }

    @After
    fun tearDown() {
        dataStoreScope.cancel()
        db.close()
        txExecutorDelegate.shutdownNow()
    }

    private fun awaitOnMain(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (!predicate()) Thread.sleep(10L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Timed out waiting for ShoesViewModel state", predicate())
    }

    @Test
    fun `addShoe double-tap guard default retire unretire view-runs and unit conversion work with real Room`() = runBlocking {
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ShoesViewModel(
                    analyticsRepository = analyticsRepository,
                    shoeRepository = shoeRepository,
                    userSettingsRepository = userSettingsRepository,
                    clock = fakeClock,
                ) as T
            }
        }
        val vm = ViewModelProvider(store, factory)[ShoesViewModel::class.java]
        val collectScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collector = collectScope.launch { vm.uiState.collect {} }

        try {
            awaitOnMain { vm.uiState.value.settingsState is UserSettingsLoadState.Ready }
            assertTrue(vm.uiState.value.activeShoes.isEmpty())

            // Double-tap addShoe concurrently while first insert transaction is in flight must only insert ONE shoe!
            var successCalls = 0
            val (enteredTx, releaseTx) = txExecutor.armNextGate()
            try {
                vm.addShoe("Pegasus 41", "Nike", "550", "650", setAsDefault = true) { successCalls++ }
                assertTrue(enteredTx.await(3, TimeUnit.SECONDS))
                vm.addShoe("Pegasus 41", "Nike", "550", "650", setAsDefault = true) { successCalls++ }
            } finally {
                releaseTx.countDown()
            }
            awaitOnMain {
                !vm.uiState.value.isMutating &&
                    vm.uiState.value.activeShoes.size == 1 &&
                    successCalls == 1
            }
            assertEquals(1, vm.uiState.value.activeShoes.size)
            assertEquals(1, successCalls)

            val pegId = vm.uiState.value.activeShoes.single().shoe.id
            assertEquals(ShoeWearWarning.APPROACHING_RETIREMENT, vm.uiState.value.activeShoes.single().warningLevel)

            // Add second shoe in MILE mode
            userSettingsRepository.setDistanceUnit(DistanceUnit.MILE)
            awaitOnMain { vm.uiState.value.activeUnit == DistanceUnit.MILE }
            clockMs += 1_000L
            vm.addShoe("Endorphin Speed", "Saucony", "10", "400", setAsDefault = false) {}
            awaitOnMain { vm.uiState.value.activeShoes.size == 2 }
            val speedId = vm.uiState.value.activeShoes.first { it.shoe.name == "Endorphin Speed" }.shoe.id

            // Default shoe (pegId) appears first; setDefaultShoe switches default to speedId
            assertEquals(pegId, vm.uiState.value.activeShoes.first().shoe.id)
            vm.setDefaultShoe(speedId)
            awaitOnMain {
                vm.uiState.value.activeShoes.first().shoe.id == speedId &&
                    vm.uiState.value.activeShoes.first().shoe.isDefault
            }

            // Log completed + IN_PROGRESS runs on pegId -> mileage & view-runs exclude IN_PROGRESS
            val run1 = runRepository.insertRun(
                RunEntity(
                    status = RunStatus.COMPLETED,
                    title = "Morning 100K Ultra",
                    startedAtMs = 1_699_000_000_000L,
                    distanceMeters = 100_000.0, // 550km + 100km = 650km (100% -> RETIRE_RECOMMENDED)
                    movingTimeMs = 30_000_000L,
                    shoeId = pegId,
                ),
            )
            runRepository.insertRun(
                RunEntity(
                    status = RunStatus.IN_PROGRESS,
                    title = "In Progress Run",
                    startedAtMs = 1_699_500_000_000L,
                    distanceMeters = 50_000.0,
                    shoeId = pegId,
                ),
            )
            awaitOnMain {
                val peg = vm.uiState.value.activeShoes.firstOrNull { it.shoe.id == pegId }
                peg?.warningLevel == ShoeWearWarning.RETIRE_RECOMMENDED && peg.loggedRunCount == 1
            }

            // View runs for pegId shows only completed run1
            vm.openRunsForShoe(pegId)
            awaitOnMain { vm.uiState.value.selectedShoeForRuns != null }
            assertEquals(listOf(run1), vm.uiState.value.runsForSelectedShoe.map { it.id })
            vm.closeRunsForShoe()
            awaitOnMain { vm.uiState.value.selectedShoeForRuns == null }
            assertNull(vm.uiState.value.selectedShoeForRuns)

            // Retire speedId (was default -> isDefault cleared cleanly!) then unretire
            vm.toggleRetireShoe(speedId, retire = true)
            awaitOnMain {
                vm.uiState.value.retiredShoes.size == 1 && vm.uiState.value.activeShoes.size == 1
            }
            assertFalse(vm.uiState.value.retiredShoes.single().shoe.isDefault)
            assertNotNull(vm.uiState.value.retiredShoes.single())

            vm.toggleRetireShoe(speedId, retire = false)
            awaitOnMain { vm.uiState.value.activeShoes.size == 2 && vm.uiState.value.retiredShoes.isEmpty() }
            // Unretired shoe must stay non-default (does NOT auto-repromote!)
            assertFalse(vm.uiState.value.activeShoes.first { it.shoe.id == speedId }.shoe.isDefault)

            // Retiring or deleting a shoe while View Runs modal is open stays consistent without crashing
            vm.openRunsForShoe(pegId)
            awaitOnMain { vm.uiState.value.selectedShoeForRuns?.shoe?.id == pegId }
            vm.toggleRetireShoe(pegId, retire = true)
            awaitOnMain { vm.uiState.value.selectedShoeForRuns?.shoe?.isRetired == true }
            assertEquals(listOf(run1), vm.uiState.value.runsForSelectedShoe.map { it.id })

            shoeRepository.deleteShoeById(pegId)
            awaitOnMain {
                vm.uiState.value.selectedShoeForRuns == null &&
                    vm.uiState.value.runsForSelectedShoe.isEmpty()
            }
        } finally {
            collector.cancel()
            collectScope.cancel()
            store.clear()
        }
    }
}
