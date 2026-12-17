package com.robinworld.runtracker.ui.record

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.domain.tracking.RunSessionState
import com.robinworld.runtracker.service.LiveRunUiState
import com.robinworld.runtracker.service.LocationClient
import com.robinworld.runtracker.service.RunTrackingController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RecordUiState(
    val live: LiveRunUiState = LiveRunUiState(),
    val activeShoes: List<ShoeEntity> = emptyList(),
    val hasLocationPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val isIgnoringBatteryOptimizations: Boolean = true,
    val draftTitle: String = "",
    val draftRunType: RunType = RunType.EASY,
    val draftNotes: String = "",
    val draftShoeId: Long? = null,
)

private data class RecordLocalState(
    val hasLocationPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val isIgnoringBatteryOptimizations: Boolean = true,
    val draftTitle: String = "",
    val draftRunType: RunType = RunType.EASY,
    val draftNotes: String = "",
    val draftShoeId: Long? = null,
    val initializedPostRunId: Long? = null,
    val hasExplicitShoeSelection: Boolean = false,
)

@HiltViewModel
class RecordViewModel @Inject constructor(
    private val trackingController: RunTrackingController,
    private val shoeRepository: ShoeRepository,
    private val userSettingsRepository: UserSettingsRepository,
    private val locationClient: LocationClient,
) : ViewModel() {

    private val localState = MutableStateFlow(RecordLocalState())
    private var preRunLocationJob: Job? = null

    val uiState: StateFlow<RecordUiState> = combine(
        trackingController.liveState,
        shoeRepository.observeActiveShoes(),
        localState,
    ) { live, shoes, local ->
        val postRun = live.postRunSummary
        val resolvedDraftTitle = if (postRun != null && local.initializedPostRunId != postRun.runId) {
            postRun.defaultTitle
        } else {
            local.draftTitle
        }
        val resolvedDraftShoe = if (postRun != null && local.initializedPostRunId != postRun.runId) {
            postRun.selectedShoeId
        } else {
            local.draftShoeId
        }
        val resolvedDraftType = if (postRun != null && local.initializedPostRunId != postRun.runId) {
            RunType.EASY
        } else {
            local.draftRunType
        }
        val resolvedDraftNotes = if (postRun != null && local.initializedPostRunId != postRun.runId) {
            ""
        } else {
            local.draftNotes
        }

        RecordUiState(
            live = live,
            activeShoes = shoes,
            hasLocationPermission = local.hasLocationPermission,
            hasNotificationPermission = local.hasNotificationPermission,
            isIgnoringBatteryOptimizations = local.isIgnoringBatteryOptimizations,
            draftTitle = resolvedDraftTitle,
            draftRunType = resolvedDraftType,
            draftNotes = resolvedDraftNotes,
            draftShoeId = resolvedDraftShoe,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = RecordUiState(),
    )

    init {
        viewModelScope.launch {
            trackingController.checkForRecoverableRun()
        }
        viewModelScope.launch {
            shoeRepository.observeActiveShoes().collect { shoes ->
                val state = localState.value
                val live = trackingController.liveState.value
                if (!state.hasExplicitShoeSelection &&
                    live.sessionState == RunSessionState.IDLE &&
                    live.selectedShoeId == null
                ) {
                    val defaultShoeId = shoes.firstOrNull { it.isDefault }?.id
                    if (defaultShoeId != null) {
                        trackingController.setSelectedShoe(defaultShoeId)
                    }
                }
            }
        }
        viewModelScope.launch {
            trackingController.liveState.collect { live ->
                val postRun = live.postRunSummary
                if (postRun != null && localState.value.initializedPostRunId != postRun.runId) {
                    localState.update {
                        it.copy(
                            initializedPostRunId = postRun.runId,
                            draftTitle = postRun.defaultTitle,
                            draftRunType = RunType.EASY,
                            draftNotes = "",
                            draftShoeId = postRun.selectedShoeId,
                        )
                    }
                } else if (postRun == null && localState.value.initializedPostRunId != null) {
                    localState.update {
                        it.copy(
                            initializedPostRunId = null,
                            draftTitle = "",
                            draftNotes = "",
                        )
                    }
                }

                if (live.sessionState != RunSessionState.IDLE) {
                    stopPreRunLocationPreview()
                } else if (localState.value.hasLocationPermission) {
                    startPreRunLocationPreviewIfNeeded()
                }
            }
        }
    }

    fun refreshEnvironmentStatus(
        hasLocationPermission: Boolean,
        hasNotificationPermission: Boolean,
        isIgnoringBatteryOptimizations: Boolean,
    ) {
        localState.update {
            it.copy(
                hasLocationPermission = hasLocationPermission,
                hasNotificationPermission = hasNotificationPermission,
                isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
            )
        }
        trackingController.updatePermissionStatus(hasLocationPermission)
        if (hasLocationPermission && trackingController.liveState.value.sessionState == RunSessionState.IDLE) {
            startPreRunLocationPreviewIfNeeded()
        } else {
            stopPreRunLocationPreview()
        }
    }

    fun startRun() {
        viewModelScope.launch {
            trackingController.startNewRun(trackingController.liveState.value.selectedShoeId)
        }
    }

    fun pauseRun() {
        viewModelScope.launch {
            trackingController.pauseRun()
        }
    }

    fun resumeRun() {
        viewModelScope.launch {
            trackingController.resumeRun()
        }
    }

    fun finishRun() {
        viewModelScope.launch {
            trackingController.finishRun()
        }
    }

    fun toggleMuteAudioCues() {
        trackingController.toggleMuteAudioCues()
    }

    fun setAutoPauseEnabled(enabled: Boolean) {
        viewModelScope.launch {
            userSettingsRepository.setAutoPauseEnabled(enabled)
        }
    }

    fun selectPreRunShoe(shoeId: Long?) {
        localState.update { it.copy(hasExplicitShoeSelection = true) }
        viewModelScope.launch {
            trackingController.setSelectedShoe(shoeId)
        }
    }

    fun applyQuickCueConfig(
        mode: CueTriggerMode,
        distanceMeters: Int?,
        timeSeconds: Int?,
    ) {
        viewModelScope.launch {
            userSettingsRepository.updateSettings { current ->
                current.copy(
                    audioCuesEnabled = mode != CueTriggerMode.OFF,
                    cueTriggerMode = mode,
                    cueDistanceIntervalMeters = distanceMeters?.let {
                        UserSettingsMapper.sanitizeCueDistanceIntervalMeters(it)
                    } ?: current.cueDistanceIntervalMeters,
                    cueTimeIntervalSeconds = timeSeconds?.let {
                        UserSettingsMapper.sanitizeCueTimeIntervalSeconds(it)
                    } ?: current.cueTimeIntervalSeconds,
                )
            }
        }
    }

    fun resumeRecoveredRun(runId: Long) {
        viewModelScope.launch {
            trackingController.resumeRecoveredRun(runId)
        }
    }

    fun finishRecoveredRun(runId: Long) {
        viewModelScope.launch {
            trackingController.finishRecoveredRun(runId)
        }
    }

    fun discardRecoveredRun(runId: Long) {
        viewModelScope.launch {
            trackingController.discardRecoveredRun(runId)
        }
    }

    fun onPostRunTitleChanged(title: String) {
        localState.update { it.copy(draftTitle = title) }
    }

    fun onPostRunTypeSelected(runType: RunType) {
        localState.update { it.copy(draftRunType = runType) }
    }

    fun onPostRunShoeSelected(shoeId: Long?) {
        localState.update { it.copy(draftShoeId = shoeId) }
    }

    fun onPostRunNotesChanged(notes: String) {
        localState.update { it.copy(draftNotes = notes) }
    }

    fun saveRun() {
        val snapshot = uiState.value
        val postRun = snapshot.live.postRunSummary ?: return
        viewModelScope.launch {
            trackingController.saveCompletedRun(
                title = snapshot.draftTitle.ifBlank { postRun.defaultTitle },
                runType = snapshot.draftRunType,
                shoeId = snapshot.draftShoeId,
                notes = snapshot.draftNotes,
            )
        }
    }

    fun discardRun() {
        viewModelScope.launch {
            trackingController.discardCurrentRun()
        }
    }

    private fun startPreRunLocationPreviewIfNeeded() {
        if (preRunLocationJob?.isActive == true) return
        preRunLocationJob = viewModelScope.launch {
            locationClient.locationUpdates(
                intervalMs = 2_000L,
                minUpdateDistanceMeters = 2f,
                includeLastKnownIfFresh = true,
            ).catch {
                // Fail closed if location provider throws
            }.collect { fix ->
                trackingController.onPreRunLocationFix(fix)
            }
        }
    }

    private fun stopPreRunLocationPreview() {
        preRunLocationJob?.cancel()
        preRunLocationJob = null
    }

    override fun onCleared() {
        stopPreRunLocationPreview()
        super.onCleared()
    }
}
