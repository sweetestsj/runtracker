package com.robinworld.runtracker.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.prefs.VoiceGender
import com.robinworld.runtracker.data.prefs.VoiceTone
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    val pendingDistanceWrites: Int = 0,
    val distanceEditGen: Long = 0L,
    val lastSyncedDistance: Int? = null,
    val customTimeInput: String? = null,
    val customTimeError: String? = null,
    val pendingTimeWrites: Int = 0,
    val timeEditGen: Long = 0L,
    val lastSyncedTime: Int? = null,
    val lastTestCuePhrase: String? = null,
)

@HiltViewModel
class AudioCueSettingsViewModel @Inject constructor(
    private val userSettingsRepository: UserSettingsRepository,
    private val voiceCueSpeaker: VoiceCueSpeaker,
) : ViewModel() {

    private val draftState = MutableStateFlow(DraftValidationState())
    private val distanceWriteMutex = Mutex()
    private val timeWriteMutex = Mutex()

    val uiState: StateFlow<AudioCueSettingsUiState> = combine(
        userSettingsRepository.settingsState,
        draftState,
    ) { loadState, draft ->
        val ready = (loadState as? UserSettingsLoadState.Ready)?.settings
        val distInput = when {
            draft.customDistanceInput != null && (
                ready == null ||
                    draft.pendingDistanceWrites > 0 ||
                    draft.customDistanceError != null ||
                    draft.lastSyncedDistance == ready.cueDistanceIntervalMeters
                ) -> draft.customDistanceInput
            ready != null -> ready.cueDistanceIntervalMeters.toString()
            else -> UserSettings.DEFAULT_CUE_DISTANCE_INTERVAL_METERS.toString()
        }
        val timeInput = when {
            draft.customTimeInput != null && (
                ready == null ||
                    draft.pendingTimeWrites > 0 ||
                    draft.customTimeError != null ||
                    draft.lastSyncedTime == ready.cueTimeIntervalSeconds
                ) -> draft.customTimeInput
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
        persistDistanceInterval(rawInput = clean.toString(), value = clean)
    }

    fun onCustomDistanceInputChanged(raw: String) {
        val trimmed = raw.trim()
        val parsed = trimmed.toIntOrNull()
        if (parsed == null || parsed < UserSettingsMapper.MIN_CUE_DISTANCE_INTERVAL_METERS) {
            draftState.update {
                it.copy(
                    customDistanceInput = raw,
                    customDistanceError = "Enter an integer >= 1",
                    distanceEditGen = it.distanceEditGen + 1L,
                )
            }
            return
        }
        persistDistanceInterval(rawInput = raw, value = parsed)
    }

    fun selectTimePreset(seconds: Int) {
        val clean = UserSettingsMapper.sanitizeCueTimeIntervalSeconds(seconds)
        persistTimeInterval(rawInput = clean.toString(), value = clean)
    }

    fun onCustomTimeInputChanged(raw: String) {
        val trimmed = raw.trim()
        val parsed = trimmed.toIntOrNull()
        if (parsed == null || parsed < UserSettingsMapper.MIN_CUE_TIME_INTERVAL_SECONDS) {
            draftState.update {
                it.copy(
                    customTimeInput = raw,
                    customTimeError = "Enter an integer >= 1",
                    timeEditGen = it.timeEditGen + 1L,
                )
            }
            return
        }
        persistTimeInterval(rawInput = raw, value = parsed)
    }

    private fun persistDistanceInterval(rawInput: String, value: Int) {
        var editGen = 0L
        draftState.update {
            val nextGen = it.distanceEditGen + 1L
            editGen = nextGen
            it.copy(
                customDistanceInput = rawInput,
                customDistanceError = null,
                pendingDistanceWrites = it.pendingDistanceWrites + 1,
                distanceEditGen = nextGen,
                lastSyncedDistance = value,
            )
        }
        viewModelScope.launch {
            try {
                distanceWriteMutex.withLock {
                    if (draftState.value.distanceEditGen == editGen) {
                        userSettingsRepository.setCueDistanceIntervalMeters(value)
                    }
                }
            } finally {
                draftState.update {
                    it.copy(pendingDistanceWrites = (it.pendingDistanceWrites - 1).coerceAtLeast(0))
                }
            }
        }
    }

    private fun persistTimeInterval(rawInput: String, value: Int) {
        var editGen = 0L
        draftState.update {
            val nextGen = it.timeEditGen + 1L
            editGen = nextGen
            it.copy(
                customTimeInput = rawInput,
                customTimeError = null,
                pendingTimeWrites = it.pendingTimeWrites + 1,
                timeEditGen = nextGen,
                lastSyncedTime = value,
            )
        }
        viewModelScope.launch {
            try {
                timeWriteMutex.withLock {
                    if (draftState.value.timeEditGen == editGen) {
                        userSettingsRepository.setCueTimeIntervalSeconds(value)
                    }
                }
            } finally {
                draftState.update {
                    it.copy(pendingTimeWrites = (it.pendingTimeWrites - 1).coerceAtLeast(0))
                }
            }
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

    fun setCueVoiceGender(gender: VoiceGender) {
        viewModelScope.launch { userSettingsRepository.setCueVoiceGender(gender) }
    }

    fun setCueVoiceTone(tone: VoiceTone) {
        viewModelScope.launch { userSettingsRepository.setCueVoiceTone(tone) }
    }

    fun setCueWarmupRampEnabled(enabled: Boolean) {
        viewModelScope.launch { userSettingsRepository.setCueWarmupRampEnabled(enabled) }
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
