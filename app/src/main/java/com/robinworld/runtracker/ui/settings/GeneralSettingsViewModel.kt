package com.robinworld.runtracker.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.domain.training.PrRecordSample
import com.robinworld.runtracker.domain.training.ThresholdPaceEstimate
import com.robinworld.runtracker.domain.training.ThresholdPaceEstimator
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class GeneralSettingsUiState(
    val loadState: UserSettingsLoadState = UserSettingsLoadState.Loading,
    val thresholdPaceInput: String = "5:00",
    val thresholdPaceError: String? = null,
    val thresholdEstimate: ThresholdPaceEstimate? = null,
    val thresholdEstimateMessage: String? = null,
    val weeklyGoalInput: String = "30",
    val weeklyGoalError: String? = null,
    val isIgnoringBatteryOptimizations: Boolean = true,
) {
    val settingsOrNull: UserSettings?
        get() = (loadState as? UserSettingsLoadState.Ready)?.settings
}

private data class GeneralDraftState(
    val pendingUnit: DistanceUnit? = null,
    val pendingUnitWrites: Int = 0,
    val unitEditGen: Long = 0L,
    val lastSyncedUnit: DistanceUnit? = null,
    val thresholdPaceInput: String? = null,
    val thresholdPaceError: String? = null,
    val pendingThresholdWrites: Int = 0,
    val thresholdEditGen: Long = 0L,
    val lastSyncedThresholdPaceSecPerKm: Double? = null,
    val thresholdEstimateMessage: String? = null,
    val weeklyGoalInput: String? = null,
    val weeklyGoalError: String? = null,
    val pendingGoalWrites: Int = 0,
    val goalEditGen: Long = 0L,
    val lastSyncedGoalMeters: Double? = null,
    val isIgnoringBatteryOptimizations: Boolean = true,
)

@HiltViewModel
class GeneralSettingsViewModel @Inject constructor(
    private val userSettingsRepository: UserSettingsRepository,
    runRepository: RunRepository,
) : ViewModel() {

    private val draftState = MutableStateFlow(GeneralDraftState())
    private val unitWriteMutex = Mutex()
    private val thresholdWriteMutex = Mutex()
    private val goalWriteMutex = Mutex()

    val uiState: StateFlow<GeneralSettingsUiState> = combine(
        userSettingsRepository.settingsState,
        runRepository.observeCurrentBestPrs(),
        draftState,
    ) { loadState, currentBestPrs, draft ->
        val ready = (loadState as? UserSettingsLoadState.Ready)?.settings
        val effectiveUnit = draft.pendingUnit ?: ready?.distanceUnit
        val unitChanged = effectiveUnit != null &&
            draft.lastSyncedUnit != null &&
            draft.lastSyncedUnit != effectiveUnit

        val effectiveLoadState = if (loadState is UserSettingsLoadState.Ready && effectiveUnit != null) {
            UserSettingsLoadState.Ready(loadState.settings.copy(distanceUnit = effectiveUnit))
        } else {
            loadState
        }

        val prSamples = currentBestPrs.map { pr ->
            PrRecordSample(
                distanceKey = pr.distanceKey,
                targetDistanceMeters = pr.targetDistanceMeters,
                durationMs = pr.durationMs,
                isCurrentBest = pr.isCurrentBest,
            )
        }
        val estimate = ThresholdPaceEstimator.estimate(prSamples)

        val resolvedThresholdInput = when {
            ready == null || effectiveUnit == null -> draft.thresholdPaceInput ?: "5:00"
            !unitChanged && draft.thresholdPaceInput != null && (
                draft.pendingThresholdWrites > 0 ||
                    draft.thresholdPaceError != null ||
                    isApproximatelyEqual(draft.lastSyncedThresholdPaceSecPerKm, ready.thresholdPaceSecPerKm)
                ) -> draft.thresholdPaceInput
            else -> UnitFormatter.formatPace(ready.thresholdPaceSecPerKm, effectiveUnit)
        }

        val resolvedGoalInput = when {
            ready == null || effectiveUnit == null -> draft.weeklyGoalInput ?: "30"
            !unitChanged && draft.weeklyGoalInput != null && (
                draft.pendingGoalWrites > 0 ||
                    draft.weeklyGoalError != null ||
                    isApproximatelyEqual(draft.lastSyncedGoalMeters, ready.weeklyDistanceGoalMeters)
                ) -> draft.weeklyGoalInput
            else -> formatGoalInput(ready.weeklyDistanceGoalMeters, effectiveUnit)
        }

        GeneralSettingsUiState(
            loadState = effectiveLoadState,
            thresholdPaceInput = resolvedThresholdInput,
            thresholdPaceError = if (unitChanged) null else draft.thresholdPaceError,
            thresholdEstimate = estimate,
            thresholdEstimateMessage = draft.thresholdEstimateMessage,
            weeklyGoalInput = resolvedGoalInput,
            weeklyGoalError = if (unitChanged) null else draft.weeklyGoalError,
            isIgnoringBatteryOptimizations = draft.isIgnoringBatteryOptimizations,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = GeneralSettingsUiState(),
    )

    fun refreshBatteryOptimizationStatus(isIgnoring: Boolean) {
        draftState.update { it.copy(isIgnoringBatteryOptimizations = isIgnoring) }
    }

    fun setDistanceUnit(unit: DistanceUnit) {
        var unitGen = 0L
        draftState.update { current ->
            val nextGen = current.unitEditGen + 1L
            unitGen = nextGen
            current.copy(
                pendingUnit = unit,
                pendingUnitWrites = current.pendingUnitWrites + 1,
                unitEditGen = nextGen,
                lastSyncedUnit = current.pendingUnit ?: uiState.value.settingsOrNull?.distanceUnit ?: current.lastSyncedUnit,
                thresholdPaceInput = null,
                thresholdPaceError = null,
                thresholdEstimateMessage = null,
                weeklyGoalInput = null,
                weeklyGoalError = null,
            )
        }
        viewModelScope.launch {
            try {
                unitWriteMutex.withLock {
                    if (draftState.value.unitEditGen == unitGen) {
                        userSettingsRepository.setDistanceUnit(unit)
                    }
                }
            } finally {
                draftState.update { current ->
                    val remaining = (current.pendingUnitWrites - 1).coerceAtLeast(0)
                    current.copy(
                        pendingUnitWrites = remaining,
                        pendingUnit = if (remaining == 0) null else current.pendingUnit,
                        lastSyncedUnit = if (remaining == 0 && current.unitEditGen == unitGen) unit else current.lastSyncedUnit,
                    )
                }
            }
        }
    }

    fun onThresholdPaceInputChanged(raw: String) {
        val activeUnit = currentActiveUnit()
        val parsedSecPerKm = parseThresholdPaceToSecPerKm(raw, activeUnit)
        if (parsedSecPerKm == null) {
            draftState.update {
                it.copy(
                    lastSyncedUnit = activeUnit,
                    thresholdPaceInput = raw,
                    thresholdPaceError = thresholdBoundsHint(activeUnit),
                    thresholdEditGen = it.thresholdEditGen + 1L,
                    thresholdEstimateMessage = null,
                )
            }
            return
        }
        persistThresholdPace(
            rawInput = raw,
            secPerKm = parsedSecPerKm,
            unit = activeUnit,
            estimateMsg = null,
        )
    }

    fun estimateThresholdFromPrs() {
        val state = uiState.value
        val activeUnit = currentActiveUnit()
        val estimate = state.thresholdEstimate
        if (estimate == null) {
            draftState.update {
                it.copy(
                    thresholdEstimateMessage = "No qualifying PRs yet (1K or longer needed)",
                )
            }
            return
        }
        val formatted = UnitFormatter.formatPace(estimate.thresholdPaceSecPerKm, activeUnit)
        val formattedWithUnit = UnitFormatter.formatPaceWithUnit(estimate.thresholdPaceSecPerKm, activeUnit)
        val sourceLabel = UnitFormatter.formatPrDistanceLabel(estimate.sourceDistanceKey)
        persistThresholdPace(
            rawInput = formatted,
            secPerKm = estimate.thresholdPaceSecPerKm,
            unit = activeUnit,
            estimateMsg = "Estimated $formattedWithUnit from your $sourceLabel PR",
        )
    }

    private fun persistThresholdPace(
        rawInput: String,
        secPerKm: Double,
        unit: DistanceUnit,
        estimateMsg: String?,
    ) {
        val clean = UserSettingsMapper.sanitizeThresholdPaceSecPerKm(secPerKm)
        var editGen = 0L
        draftState.update {
            val nextGen = it.thresholdEditGen + 1L
            editGen = nextGen
            it.copy(
                lastSyncedUnit = unit,
                thresholdPaceInput = rawInput,
                thresholdPaceError = null,
                pendingThresholdWrites = it.pendingThresholdWrites + 1,
                thresholdEditGen = nextGen,
                lastSyncedThresholdPaceSecPerKm = clean,
                thresholdEstimateMessage = estimateMsg,
            )
        }
        viewModelScope.launch {
            try {
                thresholdWriteMutex.withLock {
                    if (draftState.value.thresholdEditGen == editGen) {
                        userSettingsRepository.setThresholdPaceSecPerKm(clean)
                    }
                }
            } finally {
                draftState.update {
                    it.copy(pendingThresholdWrites = (it.pendingThresholdWrites - 1).coerceAtLeast(0))
                }
            }
        }
    }

    fun selectWeeklyGoalPreset(valueInActiveUnit: Double) {
        val activeUnit = currentActiveUnit()
        val meters = convertDisplayDistanceToMeters(valueInActiveUnit, activeUnit)
        val formatted = formatNumericDisplay(valueInActiveUnit)
        persistWeeklyGoal(rawInput = formatted, meters = meters, unit = activeUnit)
    }

    fun onWeeklyGoalInputChanged(raw: String) {
        val activeUnit = currentActiveUnit()
        val trimmed = raw.trim()
        val parsed = trimmed.toDoubleOrNull()
        if (parsed == null || !parsed.isFinite() || parsed < 0.0 || parsed > MAX_DISPLAY_WEEKLY_GOAL) {
            draftState.update {
                it.copy(
                    lastSyncedUnit = activeUnit,
                    weeklyGoalInput = raw,
                    weeklyGoalError = "Enter a number from 0 to 1000",
                    goalEditGen = it.goalEditGen + 1L,
                )
            }
            return
        }
        val meters = convertDisplayDistanceToMeters(parsed, activeUnit)
        persistWeeklyGoal(rawInput = raw, meters = meters, unit = activeUnit)
    }

    private fun persistWeeklyGoal(
        rawInput: String,
        meters: Double,
        unit: DistanceUnit,
    ) {
        val clean = UserSettingsMapper.sanitizeWeeklyDistanceGoalMeters(meters)
        var editGen = 0L
        draftState.update {
            val nextGen = it.goalEditGen + 1L
            editGen = nextGen
            it.copy(
                lastSyncedUnit = unit,
                weeklyGoalInput = rawInput,
                weeklyGoalError = null,
                pendingGoalWrites = it.pendingGoalWrites + 1,
                goalEditGen = nextGen,
                lastSyncedGoalMeters = clean,
            )
        }
        viewModelScope.launch {
            try {
                goalWriteMutex.withLock {
                    if (draftState.value.goalEditGen == editGen) {
                        userSettingsRepository.setWeeklyDistanceGoalMeters(clean)
                    }
                }
            } finally {
                draftState.update {
                    it.copy(pendingGoalWrites = (it.pendingGoalWrites - 1).coerceAtLeast(0))
                }
            }
        }
    }

    fun setAutoPauseEnabled(enabled: Boolean) {
        viewModelScope.launch {
            userSettingsRepository.setAutoPauseEnabled(enabled)
        }
    }

    fun setAutoPauseSpeedThresholdMps(speedMps: Float) {
        val clean = UserSettingsMapper.sanitizeAutoPauseSpeedThresholdMps(speedMps)
        viewModelScope.launch {
            userSettingsRepository.setAutoPauseSpeedThresholdMps(clean)
        }
    }

    fun setKeepScreenOnWhileRecording(keepOn: Boolean) {
        viewModelScope.launch {
            userSettingsRepository.setKeepScreenOnWhileRecording(keepOn)
        }
    }

    private fun currentActiveUnit(): DistanceUnit =
        draftState.value.pendingUnit
            ?: uiState.value.settingsOrNull?.distanceUnit
            ?: DistanceUnit.KM

    private fun parseThresholdPaceToSecPerKm(raw: String, unit: DistanceUnit): Double? {
        val parts = raw.trim().split(':')
        if (parts.size != 2) return null
        val minsStr = parts[0].trim()
        val secsStr = parts[1].trim()
        if (minsStr.isEmpty() || !minsStr.all { it in '0'..'9' }) return null
        if (secsStr.length != 2 || !secsStr.all { it in '0'..'9' }) return null
        val mins = minsStr.toIntOrNull() ?: return null
        val secs = secsStr.toIntOrNull() ?: return null
        if (mins < 0 || secs !in 0..59) return null
        val totalSecInUnit = (mins * 60 + secs).toDouble()
        if (!totalSecInUnit.isFinite() || totalSecInUnit <= 0.0) return null

        val secPerKm = when (unit) {
            DistanceUnit.KM -> totalSecInUnit
            DistanceUnit.MILE -> totalSecInUnit / (GeoMath.METERS_PER_MILE / GeoMath.METERS_PER_KM)
        }
        if (!secPerKm.isFinite()) return null
        val minBound = ThresholdPaceEstimator.MIN_THRESHOLD_PACE_SEC_PER_KM - 0.5
        val maxBound = ThresholdPaceEstimator.MAX_THRESHOLD_PACE_SEC_PER_KM + 0.5
        return if (secPerKm in minBound..maxBound) {
            secPerKm.coerceIn(
                ThresholdPaceEstimator.MIN_THRESHOLD_PACE_SEC_PER_KM,
                ThresholdPaceEstimator.MAX_THRESHOLD_PACE_SEC_PER_KM,
            )
        } else {
            null
        }
    }

    private fun thresholdBoundsHint(unit: DistanceUnit): String = when (unit) {
        DistanceUnit.KM -> "Use mm:ss (2:30–12:00 /km)"
        DistanceUnit.MILE -> "Use mm:ss (4:01–19:19 /mi)"
    }

    private fun convertDisplayDistanceToMeters(value: Double, unit: DistanceUnit): Double = when (unit) {
        DistanceUnit.KM -> value * GeoMath.METERS_PER_KM
        DistanceUnit.MILE -> value * GeoMath.METERS_PER_MILE
    }

    private fun formatGoalInput(meters: Double, unit: DistanceUnit): String {
        val safeMeters = if (meters.isFinite() && meters >= 0.0) meters else 0.0
        val converted = when (unit) {
            DistanceUnit.KM -> safeMeters / GeoMath.METERS_PER_KM
            DistanceUnit.MILE -> safeMeters / GeoMath.METERS_PER_MILE
        }
        return formatNumericDisplay(converted)
    }

    private fun formatNumericDisplay(value: Double): String {
        val roundedInt = value.roundToLong()
        return if (abs(value - roundedInt.toDouble()) < 0.05) {
            roundedInt.toString()
        } else {
            val tenths = (value * 10.0).roundToInt() / 10.0
            String.format(Locale.ROOT, "%.1f", tenths)
        }
    }

    private fun isApproximatelyEqual(a: Double?, b: Double): Boolean {
        if (a == null || !a.isFinite() || !b.isFinite()) return false
        return abs(a - b) <= 0.01
    }

    companion object {
        const val MAX_DISPLAY_WEEKLY_GOAL = 1_000.0
        val WEEKLY_GOAL_PRESETS_KM = listOf(15.0, 30.0, 50.0, 70.0)
        val WEEKLY_GOAL_PRESETS_MILE = listOf(10.0, 20.0, 30.0, 45.0)
        val AUTO_PAUSE_SPEED_PRESETS_MPS = listOf(0.5f, 0.8f, 1.0f, 1.2f)
    }
}
