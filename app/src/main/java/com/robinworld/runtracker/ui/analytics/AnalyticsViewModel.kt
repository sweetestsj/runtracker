package com.robinworld.runtracker.ui.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.data.db.TrackPointEntity
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.AnalyticsRepository
import com.robinworld.runtracker.domain.analytics.PmcRange
import com.robinworld.runtracker.domain.analytics.PrWallInput
import com.robinworld.runtracker.domain.analytics.PrWallItem
import com.robinworld.runtracker.domain.analytics.TrainingLoadAnalytics
import com.robinworld.runtracker.domain.analytics.TrainingLoadRunInput
import com.robinworld.runtracker.domain.analytics.TrainingLoadSnapshot
import com.robinworld.runtracker.domain.metrics.RouteChartProjection
import com.robinworld.runtracker.domain.metrics.TrackPointSample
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

data class AnalyticsUiState(
    val settingsState: UserSettingsLoadState = UserSettingsLoadState.Loading,
    val selectedPmcRange: PmcRange = PmcRange.D30,
    val snapshot: TrainingLoadSnapshot? = null,
    val selectedHistoryItem: PrWallItem? = null,
) {
    val activeUnit: DistanceUnit?
        get() = (settingsState as? UserSettingsLoadState.Ready)?.settings?.distanceUnit
}

@HiltViewModel
class AnalyticsViewModel internal constructor(
    analyticsRepository: AnalyticsRepository,
    userSettingsRepository: UserSettingsRepository,
    private val clock: Clock,
    private val zoneId: ZoneId,
) : ViewModel() {

    @Inject
    constructor(
        analyticsRepository: AnalyticsRepository,
        userSettingsRepository: UserSettingsRepository,
        clock: Clock,
    ) : this(
        analyticsRepository = analyticsRepository,
        userSettingsRepository = userSettingsRepository,
        clock = clock,
        zoneId = ZoneId.systemDefault(),
    )

    private val selectedRangeState = MutableStateFlow(PmcRange.D30)
    private val selectedHistoryDistanceState = MutableStateFlow<PersonalRecordDistance?>(null)

    private val trackPointsSinceMs: Long =
        (clock.nowMs() - PACE_ZONE_LOOKBACK_MS).coerceAtLeast(0L)

    val uiState: StateFlow<AnalyticsUiState> = combine(
        analyticsRepository.observeTrainingLoadBundle(trackPointsSinceMs),
        userSettingsRepository.settingsState,
        selectedRangeState,
        selectedHistoryDistanceState,
    ) { bundle, settingsState, range, historyDistance ->
        val snapshot = when (settingsState) {
            is UserSettingsLoadState.Ready -> {
                val nowMs = clock.nowMs().coerceAtLeast(0L)
                val zoned = Instant.ofEpochMilli(nowMs).atZone(zoneId)
                val todayEpochDay = zoned.toLocalDate().toEpochDay()
                val zoneOffsetSeconds = zoned.offset.totalSeconds

                val runsById = bundle.completedRuns.associateBy { it.id }
                val runInputs = bundle.completedRuns.map { run ->
                    val rawPoints = bundle.trackPointsByRunId[run.id].orEmpty()
                    val filteredPoints = if (rawPoints.size >= 2) {
                        mapTrackPoints(rawPoints)
                    } else {
                        emptyList()
                    }
                    TrainingLoadRunInput(
                        id = run.id,
                        startedAtMs = run.startedAtMs,
                        distanceMeters = run.distanceMeters,
                        movingTimeMs = run.movingTimeMs,
                        avgPaceSecPerKm = run.avgPaceSecPerKm,
                        ngpSecPerKm = run.ngpSecPerKm,
                        rtss = run.rtss,
                        trackPoints = filteredPoints,
                    )
                }

                val prInputs = bundle.personalRecords.map { pr ->
                    val run = runsById[pr.runId]
                    val title = run?.title?.trim()?.ifBlank {
                        RunFormatters.generateDefaultRunTitle(run.startedAtMs, zoneId)
                    } ?: ""
                    PrWallInput(
                        id = pr.id,
                        distanceKey = pr.distanceKey,
                        runId = pr.runId,
                        durationMs = pr.durationMs,
                        achievedAtMs = pr.achievedAtMs,
                        isCurrentBest = pr.isCurrentBest,
                        runTitle = title,
                    )
                }

                TrainingLoadAnalytics.compute(
                    runs = runInputs,
                    personalRecords = prInputs,
                    thresholdPaceSecPerKm = settingsState.settings.thresholdPaceSecPerKm,
                    todayEpochDay = todayEpochDay,
                    zoneOffsetSeconds = zoneOffsetSeconds,
                    pmcRange = range,
                )
            }
            UserSettingsLoadState.Loading, is UserSettingsLoadState.Error -> null
        }

        val selectedHistoryItem = if (snapshot != null && historyDistance != null) {
            snapshot.prWall.firstOrNull { it.distance == historyDistance && it.history.isNotEmpty() }
        } else {
            null
        }

        AnalyticsUiState(
            settingsState = settingsState,
            selectedPmcRange = range,
            snapshot = snapshot,
            selectedHistoryItem = selectedHistoryItem,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AnalyticsUiState(),
    )

    fun onPmcRangeSelected(range: PmcRange) {
        selectedRangeState.value = range
    }

    fun onOpenPrHistory(distance: PersonalRecordDistance) {
        selectedHistoryDistanceState.value = distance
    }

    fun onClosePrHistory() {
        selectedHistoryDistanceState.value = null
    }

    private fun mapTrackPoints(entities: List<TrackPointEntity>) =
        RouteChartProjection.toFilteredTrackPoints(
            entities.map { pt ->
                TrackPointSample(
                    sequenceIndex = pt.sequenceIndex,
                    segmentIndex = pt.segmentIndex,
                    timestampMs = pt.timestampMs,
                    latitude = pt.latitude,
                    longitude = pt.longitude,
                    altitudeMeters = pt.altitudeMeters,
                    speedMps = pt.speedMps,
                    cumulativeDistanceMeters = pt.cumulativeDistanceMeters,
                    isMoving = pt.isMoving,
                )
            },
        )

    companion object {
        private const val PACE_ZONE_LOOKBACK_MS = 70L * 86_400_000L
    }
}
