package com.robinworld.runtracker.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinworld.runtracker.data.export.BackupLibrarySummary
import com.robinworld.runtracker.data.export.BackupRepository
import com.robinworld.runtracker.service.Clock
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class BackupAction {
    EXPORT_ZIP,
    RESTORE_ZIP,
}

data class DataBackupUiState(
    val summary: BackupLibrarySummary = BackupLibrarySummary(),
    val isWorking: Boolean = false,
    val activeAction: BackupAction? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

@HiltViewModel
class DataBackupViewModel @Inject constructor(
    private val backupRepository: BackupRepository,
    private val clock: Clock,
) : ViewModel() {

    private val opMutex = Mutex()
    private val opInFlight = AtomicBoolean(false)
    private val opGen = AtomicLong(0L)

    private val activeActionState = MutableStateFlow<BackupAction?>(null)
    private val statusMessageState = MutableStateFlow<String?>(null)
    private val errorMessageState = MutableStateFlow<String?>(null)

    val uiState: StateFlow<DataBackupUiState> = combine(
        backupRepository.observeLibrarySummary(),
        activeActionState,
        statusMessageState,
        errorMessageState,
    ) { summary, activeAction, statusMessage, errorMessage ->
        DataBackupUiState(
            summary = summary,
            isWorking = activeAction != null,
            activeAction = activeAction,
            statusMessage = statusMessage,
            errorMessage = errorMessage,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DataBackupUiState(),
    )

    fun suggestedBackupFilename(): String {
        val safeMs = clock.nowMs().coerceIn(0L, 4_102_444_800_000L)
        val dateStr = filenameDateFormatter.format(Instant.ofEpochMilli(safeMs))
        return "runtracker_backup_$dateStr.zip"
    }

    fun exportFullBackup(openOutputStream: () -> OutputStream?) {
        if (!opInFlight.compareAndSet(false, true)) return
        val gen = opGen.incrementAndGet()

        viewModelScope.launch {
            try {
                opMutex.withLock {
                    if (gen != opGen.get()) return@withLock
                    activeActionState.value = BackupAction.EXPORT_ZIP
                    statusMessageState.value = null
                    errorMessageState.value = null

                    val stream = openOutputStream()
                    if (stream == null) {
                        if (gen == opGen.get()) {
                            errorMessageState.value = "Unable to open destination file"
                        }
                        return@withLock
                    }

                    val result = stream.use { out ->
                        backupRepository.exportFullBackupZip(out)
                    }
                    if (gen != opGen.get()) return@withLock

                    result
                        .onSuccess { summary ->
                            statusMessageState.value =
                                "Backup exported (${summary.runCount} runs, ${summary.shoeCount} shoes, ${summary.personalRecordCount} PRs)"
                        }
                        .onFailure { err ->
                            errorMessageState.value = err.message ?: "Failed to export backup"
                        }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (gen == opGen.get()) {
                    errorMessageState.value = t.message ?: "Failed to export backup"
                }
            } finally {
                if (gen == opGen.get()) {
                    activeActionState.value = null
                }
                opInFlight.set(false)
            }
        }
    }

    fun restoreFullBackup(openInputStream: () -> InputStream?) {
        if (!opInFlight.compareAndSet(false, true)) return
        val gen = opGen.incrementAndGet()

        viewModelScope.launch {
            try {
                opMutex.withLock {
                    if (gen != opGen.get()) return@withLock
                    activeActionState.value = BackupAction.RESTORE_ZIP
                    statusMessageState.value = null
                    errorMessageState.value = null

                    val stream = openInputStream()
                    if (stream == null) {
                        if (gen == opGen.get()) {
                            errorMessageState.value = "Unable to open selected backup file"
                        }
                        return@withLock
                    }

                    val result = stream.use { input ->
                        backupRepository.restoreFullBackupZip(input)
                    }
                    if (gen != opGen.get()) return@withLock

                    result
                        .onSuccess { summary ->
                            statusMessageState.value =
                                "Backup restored (${summary.runCount} runs, ${summary.shoeCount} shoes, ${summary.personalRecordCount} PRs)"
                        }
                        .onFailure { err ->
                            errorMessageState.value = err.message ?: "Failed to restore backup"
                        }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (gen == opGen.get()) {
                    errorMessageState.value = t.message ?: "Failed to restore backup"
                }
            } finally {
                if (gen == opGen.get()) {
                    activeActionState.value = null
                }
                opInFlight.set(false)
            }
        }
    }

    fun clearStatus() {
        statusMessageState.value = null
    }

    fun clearError() {
        errorMessageState.value = null
    }

    companion object {
        private val filenameDateFormatter: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT)
                .withZone(ZoneOffset.UTC)
    }
}
