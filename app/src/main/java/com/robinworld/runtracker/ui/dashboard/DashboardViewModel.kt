package com.robinworld.runtracker.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.domain.analytics.DashboardAnalytics
import com.robinworld.runtracker.domain.analytics.DashboardSnapshot
import com.robinworld.runtracker.domain.analytics.RunSummaryInput
import com.robinworld.runtracker.domain.analytics.VolumeRange
import com.robinworld.runtracker.domain.gps.PolylineEncoder
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.domain.tracking.RunFormatters
import com.robinworld.runtracker.service.Clock
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class DashboardRecentRunUiModel(
    val id: Long,
    val title: String,
    val startedAtMs: Long,
    val runType: RunType,
    val distanceMeters: Double,
    val movingTimeMs: Long,
    val avgPaceSecPerKm: Double?,
    val routePoints: List<RoutePoint>,
)

data class DashboardUiState(
    val settingsState: UserSettingsLoadState = UserSettingsLoadState.Loading,
    val selectedRange: VolumeRange = VolumeRange.W4,
    val selectedVolumeBucketIndex: Int? = null,
    val snapshot: DashboardSnapshot? = null,
    val recentRuns: List<DashboardRecentRunUiModel> = emptyList(),
    val hasAnyCompletedRuns: Boolean = false,
) {
    val activeUnit: DistanceUnit?
        get() = (settingsState as? UserSettingsLoadState.Ready)?.settings?.distanceUnit
}

@HiltViewModel
class DashboardViewModel internal constructor(
    runRepository: RunRepository,
    userSettingsRepository: UserSettingsRepository,
    private val clock: Clock,
    private val zoneId: ZoneId,
) : ViewModel() {

    @Inject
    constructor(
        runRepository: RunRepository,
        userSettingsRepository: UserSettingsRepository,
        clock: Clock,
    ) : this(
        runRepository = runRepository,
        userSettingsRepository = userSettingsRepository,
        clock = clock,
        zoneId = ZoneId.systemDefault(),
    )

    private val selectedRangeState = MutableStateFlow(VolumeRange.W4)
    private val selectedBucketIndexState = MutableStateFlow<Int?>(null)

    val uiState: StateFlow<DashboardUiState> = combine(
        runRepository.observeRunsByStatus(RunStatus.COMPLETED),
        userSettingsRepository.settingsState,
        selectedRangeState,
        selectedBucketIndexState,
    ) { completedRuns, settingsState, selectedRange, selectedBucketIndex ->
        val snapshot = when (settingsState) {
            is UserSettingsLoadState.Ready -> {
                val nowMs = clock.nowMs().coerceAtLeast(0L)
                val zoned = Instant.ofEpochMilli(nowMs).atZone(zoneId)
                val todayEpochDay = zoned.toLocalDate().toEpochDay()
                val zoneOffsetSeconds = zoned.offset.totalSeconds

                val inputs = completedRuns.map { run ->
                    RunSummaryInput(
                        id = run.id,
                        startedAtMs = run.startedAtMs,
                        distanceMeters = run.distanceMeters,
                        movingTimeMs = run.movingTimeMs,
                        rtss = run.rtss,
                    )
                }
                DashboardAnalytics.compute(
                    runs = inputs,
                    weeklyGoalMeters = settingsState.settings.weeklyDistanceGoalMeters,
                    todayEpochDay = todayEpochDay,
                    zoneOffsetSeconds = zoneOffsetSeconds,
                    volumeRange = selectedRange,
                )
            }
            UserSettingsLoadState.Loading, is UserSettingsLoadState.Error -> null
        }

        val clampedSelectedBucketIndex = if (snapshot != null && selectedBucketIndex != null) {
            selectedBucketIndex.takeIf { it in snapshot.volumeBuckets.indices }
        } else {
            null
        }

        val recentRuns = completedRuns
            .sortedWith(compareByDescending<RunEntity> { it.startedAtMs }.thenByDescending { it.id })
            .take(MAX_RECENT_RUNS)
            .map { run -> mapRecentRun(run) }

        DashboardUiState(
            settingsState = settingsState,
            selectedRange = selectedRange,
            selectedVolumeBucketIndex = clampedSelectedBucketIndex,
            snapshot = snapshot,
            recentRuns = recentRuns,
            hasAnyCompletedRuns = completedRuns.isNotEmpty(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DashboardUiState(),
    )

    fun onVolumeRangeSelected(range: VolumeRange) {
        if (selectedRangeState.value != range) {
            selectedRangeState.value = range
            selectedBucketIndexState.value = null
        }
    }

    fun onVolumeBucketSelected(index: Int?) {
        val current = selectedBucketIndexState.value
        selectedBucketIndexState.value = if (current == index) null else index
    }

    private fun mapRecentRun(run: RunEntity): DashboardRecentRunUiModel {
        val displayTitle = run.title.trim().ifBlank {
            RunFormatters.generateDefaultRunTitle(run.startedAtMs, zoneId)
        }
        val routePoints = run.encodedPolyline
            ?.takeIf { it.isNotBlank() }
            ?.let { encoded ->
                PolylineEncoder.decode(encoded).map { RoutePoint(it.latitude, it.longitude, segmentIndex = 0) }
            }
            ?: emptyList()
        return DashboardRecentRunUiModel(
            id = run.id,
            title = displayTitle,
            startedAtMs = run.startedAtMs,
            runType = run.runType,
            distanceMeters = run.distanceMeters,
            movingTimeMs = run.movingTimeMs,
            avgPaceSecPerKm = run.avgPaceSecPerKm,
            routePoints = routePoints,
        )
    }

    companion object {
        const val MAX_RECENT_RUNS = 5
    }
}
