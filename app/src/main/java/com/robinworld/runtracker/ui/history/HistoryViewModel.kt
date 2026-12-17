package com.robinworld.runtracker.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinworld.runtracker.data.db.PersonalRecordEntity
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.domain.gps.PolylineEncoder
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.domain.metrics.RunFilterCriteria
import com.robinworld.runtracker.domain.metrics.RunFilterEngine
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.domain.tracking.RunFormatters
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HistoryPrBadgeUiModel(
    val distanceKey: String,
    val label: String,
    val durationMs: Long,
)

data class HistoryRunCardUiModel(
    val id: Long,
    val title: String,
    val notes: String,
    val startedAtMs: Long,
    val runType: RunType,
    val distanceMeters: Double,
    val movingTimeMs: Long,
    val avgPaceSecPerKm: Double?,
    val elevationGainMeters: Double,
    val shoeId: Long?,
    val shoeName: String?,
    val prBadges: List<HistoryPrBadgeUiModel>,
    val routePoints: List<RoutePoint>,
)

data class HistoryUiState(
    val settingsState: UserSettingsLoadState = UserSettingsLoadState.Loading,
    val filterCriteria: RunFilterCriteria = RunFilterCriteria(),
    val totalCompletedRunsCount: Int = 0,
    val availableShoes: List<ShoeEntity> = emptyList(),
    val runs: List<HistoryRunCardUiModel> = emptyList(),
) {
    val activeUnit: DistanceUnit?
        get() = (settingsState as? UserSettingsLoadState.Ready)?.settings?.distanceUnit
}

@HiltViewModel
class HistoryViewModel @Inject constructor(
    runRepository: RunRepository,
    shoeRepository: ShoeRepository,
    userSettingsRepository: UserSettingsRepository,
) : ViewModel() {

    private val filterCriteriaState = MutableStateFlow(RunFilterCriteria())

    init {
        viewModelScope.launch {
            shoeRepository.observeAllShoes().collect { shoes ->
                val validShoeIds = shoes.mapTo(HashSet(shoes.size)) { it.id }
                filterCriteriaState.update { current ->
                    if (current.shoeId != null && current.shoeId !in validShoeIds) {
                        current.copy(shoeId = null)
                    } else {
                        current
                    }
                }
            }
        }
    }

    val uiState: StateFlow<HistoryUiState> = combine(
        runRepository.observeRunsByStatus(RunStatus.COMPLETED),
        runRepository.observeCurrentBestPrs(),
        shoeRepository.observeAllShoes(),
        userSettingsRepository.settingsState,
        filterCriteriaState,
    ) { completedRuns, currentBestPrs, shoes, settingsState, criteria ->
        val shoesById = shoes.associateBy { it.id }
        val effectiveCriteria = if (criteria.shoeId != null && criteria.shoeId !in shoesById) {
            criteria.copy(shoeId = null)
        } else {
            criteria
        }
        val prsByRunId = currentBestPrs
            .filter { it.isCurrentBest }
            .groupBy { it.runId }

        val cardModels = completedRuns.map { run ->
            mapRunToCardModel(
                run = run,
                shoesById = shoesById,
                prsForRun = prsByRunId[run.id].orEmpty(),
            )
        }

        val filtered = RunFilterEngine.filterAndSortBy(
            runs = cardModels,
            criteria = effectiveCriteria,
            idSelector = { it.id },
            titleSelector = { it.title },
            notesSelector = { it.notes },
            runTypeSelector = { it.runType },
            shoeIdSelector = { it.shoeId },
            startedAtMsSelector = { it.startedAtMs },
            hasPrSelector = { it.prBadges.isNotEmpty() },
        )

        HistoryUiState(
            settingsState = settingsState,
            filterCriteria = effectiveCriteria,
            totalCompletedRunsCount = completedRuns.size,
            availableShoes = shoes,
            runs = filtered,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HistoryUiState(),
    )

    fun onSearchQueryChanged(query: String) {
        filterCriteriaState.update { it.copy(searchQuery = query) }
    }

    fun onRunTypeFilterToggled(runType: RunType) {
        filterCriteriaState.update { current ->
            val next = if (current.runType == runType) null else runType
            current.copy(runType = next)
        }
    }

    fun onShoeFilterToggled(shoeId: Long) {
        filterCriteriaState.update { current ->
            val next = if (current.shoeId == shoeId) null else shoeId
            current.copy(shoeId = next)
        }
    }

    fun onOnlyWithPrsToggled() {
        filterCriteriaState.update { current ->
            current.copy(onlyWithPrs = !current.onlyWithPrs)
        }
    }

    fun onClearFilters() {
        filterCriteriaState.value = RunFilterCriteria()
    }

    private fun mapRunToCardModel(
        run: RunEntity,
        shoesById: Map<Long, ShoeEntity>,
        prsForRun: List<PersonalRecordEntity>,
    ): HistoryRunCardUiModel {
        val displayTitle = run.title.trim().ifBlank {
            RunFormatters.generateDefaultRunTitle(run.startedAtMs)
        }
        val decodedPoints = run.encodedPolyline
            ?.takeIf { it.isNotBlank() }
            ?.let { encoded ->
                PolylineEncoder.decode(encoded).map { RoutePoint(it.latitude, it.longitude, segmentIndex = 0) }
            }
            ?: emptyList()
        val prBadges = prsForRun
            .sortedWith(compareBy<PersonalRecordEntity> { it.targetDistanceMeters }.thenBy { it.id })
            .map { pr ->
                HistoryPrBadgeUiModel(
                    distanceKey = pr.distanceKey,
                    label = "${UnitFormatter.formatPrDistanceLabel(pr.distanceKey)} PR",
                    durationMs = pr.durationMs,
                )
            }

        return HistoryRunCardUiModel(
            id = run.id,
            title = displayTitle,
            notes = run.notes,
            startedAtMs = run.startedAtMs,
            runType = run.runType,
            distanceMeters = run.distanceMeters,
            movingTimeMs = run.movingTimeMs,
            avgPaceSecPerKm = run.avgPaceSecPerKm,
            elevationGainMeters = run.elevationGainMeters,
            shoeId = run.shoeId,
            shoeName = run.shoeId?.let { shoesById[it]?.name },
            prBadges = prBadges,
            routePoints = decodedPoints,
        )
    }
}
