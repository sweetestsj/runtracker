package com.robinworld.runtracker.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.service.VoiceCueSpeaker
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AudioCueSettingsUiState(
    val loadState: UserSettingsLoadState = UserSettingsLoadState.Loading,
    val customDistanceInput: String = UserSettings.DEFAULT_CUE_DISTANCE_INTERVAL_METERS.toString(),
    val customDistanceError: String? = null,
    val customTimeInput: String = UserSettings.DEFAULT_CUE_TIME_INTERVAL_SECONDS.toString(),
    val customTimeError: String? = null,
    val lastTestCuePhrase: String? = null,
) {
    val settingsOrNull: UserSettings?
        get() = (loadState as? UserSettingsLoadState.Ready)?.settings
}

private data class DraftValidationState(
    val customDistanceInput: String? = null,
    val customDistanceError: String? = null,
    val customTimeInput: String? = null,
    val customTimeError: String? = null,
    val lastSyncedDistance: Int? = null,
    val lastSyncedTime: Int? = null,
    val lastTestCuePhrase: String? = null,
)

@HiltViewModel
class AudioCueSettingsViewModel @Inject constructor(
    private val userSettingsRepository: UserSettingsRepository,
    private val voiceCueSpeaker: VoiceCueSpeaker,
) : ViewModel() {

    private val draftState = MutableStateFlow(DraftValidationState())

    val uiState: StateFlow<AudioCueSettingsUiState> = combine(
        userSettingsRepository.settingsState,
        draftState,
    ) { loadState, draft ->
        val ready = (loadState as? UserSettingsLoadState.Ready)?.settings
        val distInput = when {
            draft.customDistanceInput != null &&
                (ready == null || draft.lastSyncedDistance == ready.cueDistanceIntervalMeters || draft.customDistanceError != null) ->
                draft.customDistanceInput
            ready != null -> ready.cueDistanceIntervalMeters.toString()
            else -> UserSettings.DEFAULT_CUE_DISTANCE_INTERVAL_METERS.toString()
        }
        val timeInput = when {
            draft.customTimeInput != null &&
                (ready == null || draft.lastSyncedTime == ready.cueTimeIntervalSeconds || draft.customTimeError != null) ->
                draft.customTimeInput
            ready != null -> ready.cueTimeIntervalSeconds.toString()
            else -> UserSettings.DEFAULT_CUE_TIME_INTERVAL_SECONDS.toString()
        }
        AudioCueSettingsUiState(
            loadState = loadState,
            customDistanceInput = distInput,
            customDistanceError = draft.customDistanceError,
            customTimeInput = timeInput,
            customTimeError = draft.customTimeError,
            lastTestCuePhrase = draft.lastTestCuePhrase,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AudioCueSettingsUiState(),
    )

    fun setAudioCuesEnabled(enabled: Boolean) {
        viewModelScope.launch {
            userSettingsRepository.setAudioCuesEnabled(enabled)
        }
    }

    fun setCueTriggerMode(mode: CueTriggerMode) {
        viewModelScope.launch {
            userSettingsRepository.setCueTriggerMode(mode)
        }
    }

    fun selectDistancePreset(meters: Int) {
        val clean = UserSettingsMapper.sanitizeCueDistanceIntervalMeters(meters)
        draftState.update {
            it.copy(
                customDistanceInput = clean.toString(),
                customDistanceError = null,
                lastSyncedDistance = clean,
            )
        }
        viewModelScope.launch {
            userSettingsRepository.setCueDistanceIntervalMeters(clean)
        }
    }

    fun onCustomDistanceInputChanged(raw: String) {
        val trimmed = raw.trim()
        val parsed = trimmed.toIntOrNull()
        if (parsed == null || parsed < UserSettingsMapper.MIN_CUE_DISTANCE_INTERVAL_METERS) {
            draftState.update {
                it.copy(
                    customDistanceInput = raw,
                    customDistanceError = "Enter an integer >= 1",
                )
            }
            return
        }
        draftState.update {
            it.copy(
                customDistanceInput = raw,
                customDistanceError = null,
                lastSyncedDistance = parsed,
            )
        }
        viewModelScope.launch {
            userSettingsRepository.setCueDistanceIntervalMeters(parsed)
        }
    }

    fun selectTimePreset(seconds: Int) {
        val clean = UserSettingsMapper.sanitizeCueTimeIntervalSeconds(seconds)
        draftState.update {
            it.copy(
                customTimeInput = clean.toString(),
                customTimeError = null,
                lastSyncedTime = clean,
            )
        }
        viewModelScope.launch {
            userSettingsRepository.setCueTimeIntervalSeconds(clean)
        }
    }

    fun onCustomTimeInputChanged(raw: String) {
        val trimmed = raw.trim()
        val parsed = trimmed.toIntOrNull()
        if (parsed == null || parsed < UserSettingsMapper.MIN_CUE_TIME_INTERVAL_SECONDS) {
            draftState.update {
                it.copy(
                    customTimeInput = raw,
                    customTimeError = "Enter an integer >= 1",
                )
            }
            return
        }
        draftState.update {
            it.copy(
                customTimeInput = raw,
                customTimeError = null,
                lastSyncedTime = parsed,
            )
        }
        viewModelScope.launch {
            userSettingsRepository.setCueTimeIntervalSeconds(parsed)
        }
    }

    fun setCueSpeakDistance(speak: Boolean) {
        viewModelScope.launch { userSettingsRepository.setCueSpeakDistance(speak) }
    }

    fun setCueSpeakDuration(speak: Boolean) {
        viewModelScope.launch { userSettingsRepository.setCueSpeakDuration(speak) }
    }

    fun setCueSpeakIntervalPace(speak: Boolean) {
        viewModelScope.launch { userSettingsRepository.setCueSpeakIntervalPace(speak) }
    }

    fun setCueSpeakAvgPace(speak: Boolean) {
        viewModelScope.launch { userSettingsRepository.setCueSpeakAvgPace(speak) }
    }

    fun setCueSpeakCurrentPace(speak: Boolean) {
        viewModelScope.launch { userSettingsRepository.setCueSpeakCurrentPace(speak) }
    }

    fun setCueSpeakElevationGain(speak: Boolean) {
        viewModelScope.launch { userSettingsRepository.setCueSpeakElevationGain(speak) }
    }

    fun setCueSpeakRunEvents(speak: Boolean) {
        viewModelScope.launch { userSettingsRepository.setCueSpeakRunEvents(speak) }
    }

    fun setCueSpeechRate(rate: Float) {
        val clean = UserSettingsMapper.sanitizeCueSpeechRate(rate)
        viewModelScope.launch { userSettingsRepository.setCueSpeechRate(clean) }
    }

    fun testCue() {
        val settings = uiState.value.settingsOrNull ?: UserSettings()
        val spoken = voiceCueSpeaker.speakTestCue(settings)
        draftState.update { it.copy(lastTestCuePhrase = spoken) }
    }

    companion object {
        val DISTANCE_PRESETS_METERS = listOf(250, 500, 1_000)
        val TIME_PRESETS_SECONDS = listOf(30, 60, 120, 300)
    }
}
