package com.robinworld.runtracker.ui.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinworld.runtracker.data.db.PersonalRecordEntity
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.db.SplitEntity
import com.robinworld.runtracker.data.db.TrackPointEntity
import com.robinworld.runtracker.data.db.toWeatherSnapshot
import com.robinworld.runtracker.data.export.BackupRepository
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.domain.export.GpxSerializer
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.PolylineEncoder
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.domain.metrics.ActivityChartSeries
import com.robinworld.runtracker.domain.metrics.IntervalSplit
import com.robinworld.runtracker.domain.metrics.PaceColoredSegment
import com.robinworld.runtracker.domain.metrics.PaceZoneBreakdownRow
import com.robinworld.runtracker.domain.metrics.PrPointRange
import com.robinworld.runtracker.domain.metrics.RouteChartProjection
import com.robinworld.runtracker.domain.metrics.ScrubSample
import com.robinworld.runtracker.domain.metrics.SplitCalculator
import com.robinworld.runtracker.domain.metrics.SplitDisplayRow
import com.robinworld.runtracker.domain.metrics.SplitInput
import com.robinworld.runtracker.domain.metrics.TrackPointSample
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.domain.tracking.RunFormatters
import com.robinworld.runtracker.domain.weather.WeatherSnapshot
import com.robinworld.runtracker.domain.weather.WindEffectCalculator
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

const val RUN_DETAIL_ARG_ID = "runId"

data class RunDetailPrUiModel(
    val id: Long,
    val distanceKey: String,
    val label: String,
    val durationMs: Long,
    val isCurrentBest: Boolean,
    val startPointIndex: Int,
    val endPointIndex: Int,
)

data class RunDetailContent(
    val run: RunEntity,
    val displayTitle: String,
    val unit: DistanceUnit,
    val thresholdPaceSecPerKm: Double,
    val shoeName: String?,
    val editableShoes: List<ShoeEntity>,
    val prs: List<RunDetailPrUiModel>,
    val selectedPrId: Long?,
    val paceSegments: List<PaceColoredSegment>,
    val fallbackRoutePoints: List<RoutePoint>,
    val highlightedRoutePoints: List<RoutePoint>,
    val chartSeries: ActivityChartSeries,
    val scrubFraction: Float?,
    val scrubSample: ScrubSample?,
    val scrubLocation: LatLon?,
    val splits: List<SplitDisplayRow>,
    val paceZones: List<PaceZoneBreakdownRow>,
    val splits500m: List<IntervalSplit> = emptyList(),
    val weather: WeatherSnapshot? = null,
    val runBearingDeg: Double? = null,
)

sealed interface RunDetailLoadState {
    data object Loading : RunDetailLoadState
    data object NotFound : RunDetailLoadState
    data object Deleted : RunDetailLoadState
    data class SettingsError(val throwable: Throwable) : RunDetailLoadState
    data class Ready(val content: RunDetailContent) : RunDetailLoadState
}

data class RunDetailUiState(
    val loadState: RunDetailLoadState = RunDetailLoadState.Loading,
    val isSavingMetadata: Boolean = false,
    val isDeleting: Boolean = false,
    val isExportingGpx: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

private data class DetailDbBundle(
    val run: RunEntity?,
    val trackPoints: List<TrackPointEntity>,
    val splitsKm: List<SplitEntity>,
    val splitsMile: List<SplitEntity>,
    val prs: List<PersonalRecordEntity>,
    val shoes: List<ShoeEntity>,
    val settingsState: UserSettingsLoadState,
)

private data class MutationUiFlags(
    val isSaving: Boolean,
    val deletingGen: Long?,
    val isExportingGpx: Boolean,
    val statusMessage: String?,
    val errorMessage: String?,
)

@HiltViewModel
class RunDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val runRepository: RunRepository,
    private val shoeRepository: ShoeRepository,
    private val userSettingsRepository: UserSettingsRepository,
    private val backupRepository: BackupRepository,
) : ViewModel() {

    private val mutationMutex = Mutex()
    private val exportInFlight = AtomicBoolean(false)
    private val loadGen = AtomicLong(0L)
    private var loadJob: Job? = null

    @Volatile
    private var currentRunId: Long? = parseRunId(savedStateHandle)

    private val selectedPrIdState = MutableStateFlow<Long?>(null)
    private val scrubFractionState = MutableStateFlow<Float?>(null)
    private val deletingGenState = MutableStateFlow<Long?>(null)
    private val isDeletedState = MutableStateFlow(false)
    private val isSavingState = MutableStateFlow(false)
    private val isExportingGpxState = MutableStateFlow(false)
    private val statusMessageState = MutableStateFlow<String?>(null)
    private val errorMessageState = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow(RunDetailUiState())
    val uiState: StateFlow<RunDetailUiState> = _uiState.asStateFlow()

    init {
        val initialId = currentRunId
        if (initialId == null) {
            _uiState.value = RunDetailUiState(loadState = RunDetailLoadState.NotFound)
        } else {
            loadRun(initialId)
        }
    }

    fun loadRun(runId: Long) {
        val gen = loadGen.incrementAndGet()
        loadJob?.cancel()
        currentRunId = runId.takeIf { it > 0L }
        selectedPrIdState.value = null
        scrubFractionState.value = null
        deletingGenState.value = null
        isDeletedState.value = false
        isSavingState.value = false
        isExportingGpxState.value = false
        statusMessageState.value = null
        errorMessageState.value = null

        if (runId <= 0L) {
            _uiState.value = RunDetailUiState(loadState = RunDetailLoadState.NotFound)
            return
        }

        _uiState.value = RunDetailUiState(loadState = RunDetailLoadState.Loading)

        val dbFlow = combine(
            runRepository.observeRunById(runId),
            runRepository.observeTrackPoints(runId),
            runRepository.observeSplits(runId, DistanceUnit.KM),
            runRepository.observeSplits(runId, DistanceUnit.MILE),
            runRepository.observePrsForRun(runId),
        ) { run, trackPoints, splitsKm, splitsMile, prs ->
            DetailDbPart(
                run = run,
                trackPoints = trackPoints,
                splitsKm = splitsKm,
                splitsMile = splitsMile,
                prs = prs,
            )
        }

        val bundleFlow = combine(
            dbFlow,
            shoeRepository.observeAllShoes(),
            userSettingsRepository.settingsState,
        ) { dbPart, shoes, settingsState ->
            DetailDbBundle(
                run = dbPart.run,
                trackPoints = dbPart.trackPoints,
                splitsKm = dbPart.splitsKm,
                splitsMile = dbPart.splitsMile,
                prs = dbPart.prs,
                shoes = shoes,
                settingsState = settingsState,
            )
        }

        val mutationFlow = combine(
            isSavingState,
            deletingGenState,
            isExportingGpxState,
            statusMessageState,
            errorMessageState,
        ) { isSaving, deletingGen, isExportingGpx, statusMessage, errorMessage ->
            MutationUiFlags(
                isSaving = isSaving,
                deletingGen = deletingGen,
                isExportingGpx = isExportingGpx,
                statusMessage = statusMessage,
                errorMessage = errorMessage,
            )
        }

        loadJob = viewModelScope.launch {
            combine(
                bundleFlow,
                selectedPrIdState,
                scrubFractionState,
                mutationFlow,
            ) { bundle, selectedPrId, scrubFraction, mutationFlags ->
                FourTuple(bundle, selectedPrId, scrubFraction, mutationFlags)
            }.collect { (bundle, selectedPrId, scrubFraction, mutationFlags) ->
                if (gen != loadGen.get() || currentRunId != runId) return@collect
                if (isDeletedState.value) {
                    _uiState.value = RunDetailUiState(
                        loadState = RunDetailLoadState.Deleted,
                        isSavingMetadata = false,
                        isDeleting = false,
                        isExportingGpx = false,
                        statusMessage = null,
                        errorMessage = null,
                    )
                    return@collect
                }

                val isDeletingThisGen = mutationFlags.deletingGen == gen
                if (isDeletingThisGen && bundle.run == null) {
                    // Suppress transient "Run not found" flicker while deleteRunById transaction completes.
                    _uiState.update { current ->
                        current.copy(
                            isSavingMetadata = mutationFlags.isSaving,
                            isDeleting = true,
                            isExportingGpx = mutationFlags.isExportingGpx,
                            statusMessage = mutationFlags.statusMessage,
                            errorMessage = mutationFlags.errorMessage,
                        )
                    }
                    return@collect
                }

                val nextLoadState = buildLoadState(
                    bundle = bundle,
                    selectedPrId = selectedPrId,
                    scrubFraction = scrubFraction,
                )
                _uiState.value = RunDetailUiState(
                    loadState = nextLoadState,
                    isSavingMetadata = mutationFlags.isSaving,
                    isDeleting = isDeletingThisGen,
                    isExportingGpx = mutationFlags.isExportingGpx,
                    statusMessage = mutationFlags.statusMessage,
                    errorMessage = mutationFlags.errorMessage,
                )
            }
        }
    }

    fun selectPrHighlight(prId: Long) {
        val current = selectedPrIdState.value
        selectedPrIdState.value = if (current == prId) null else prId
    }

    fun onScrubChart(fraction: Float?) {
        scrubFractionState.value = fraction
            ?.takeIf { it.isFinite() }
            ?.coerceIn(0f, 1f)
    }

    fun clearStatus() {
        statusMessageState.value = null
    }

    fun clearError() {
        errorMessageState.value = null
    }

    fun suggestedGpxFilename(): String? {
        val ready = _uiState.value.loadState as? RunDetailLoadState.Ready ?: return null
        return GpxSerializer.suggestedFilename(
            title = ready.content.displayTitle,
            startedAtMs = ready.content.run.startedAtMs,
        )
    }

    fun exportGpx(openOutputStream: () -> OutputStream?) {
        val targetRunId = currentRunId ?: return
        val targetGen = loadGen.get()
        if (isDeletedState.value) return
        if (!exportInFlight.compareAndSet(false, true)) return

        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    if (loadGen.get() != targetGen || currentRunId != targetRunId || isDeletedState.value) {
                        return@withLock
                    }
                    isExportingGpxState.value = true
                    errorMessageState.value = null
                    statusMessageState.value = null
                    try {
                        val stream = openOutputStream()
                        if (stream == null) {
                            if (loadGen.get() == targetGen && currentRunId == targetRunId) {
                                errorMessageState.value = "Unable to open GPX destination file"
                            }
                            return@withLock
                        }
                        val result = stream.use { out ->
                            backupRepository.exportRunGpx(targetRunId, out)
                        }
                        if (loadGen.get() != targetGen || currentRunId != targetRunId) {
                            return@withLock
                        }
                        result
                            .onSuccess { exported ->
                                statusMessageState.value =
                                    "GPX exported: ${exported.filename} (${exported.pointCount} points)"
                            }
                            .onFailure { err ->
                                errorMessageState.value = err.message ?: "Failed to export GPX"
                            }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        if (loadGen.get() == targetGen && currentRunId == targetRunId) {
                            errorMessageState.value = t.message ?: "Failed to export GPX"
                        }
                    } finally {
                        if (loadGen.get() == targetGen) {
                            isExportingGpxState.value = false
                        }
                    }
                }
            } finally {
                exportInFlight.set(false)
            }
        }
    }

    fun updateMetadata(
        title: String,
        notes: String,
        runType: RunType,
        shoeId: Long?,
    ) {
        val targetRunId = currentRunId ?: return
        val targetGen = loadGen.get()
        viewModelScope.launch {
            mutationMutex.withLock {
                if (loadGen.get() != targetGen || currentRunId != targetRunId || isDeletedState.value) {
                    return@withLock
                }
                isSavingState.value = true
                errorMessageState.value = null
                try {
                    val latestRun = runRepository.getRunById(targetRunId) ?: return@withLock
                    if (loadGen.get() != targetGen || currentRunId != targetRunId || isDeletedState.value) {
                        return@withLock
                    }
                    val resolvedShoeId = if (shoeId != null) {
                        shoeRepository.getShoeById(shoeId)?.id
                    } else {
                        null
                    }
                    val cleanTitle = title.trim().ifBlank {
                        RunFormatters.generateDefaultRunTitle(latestRun.startedAtMs)
                    }
                    val cleanNotes = notes.trim()
                    runRepository.updateRun(
                        latestRun.copy(
                            title = cleanTitle,
                            notes = cleanNotes,
                            runType = runType,
                            shoeId = resolvedShoeId,
                        ),
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    if (loadGen.get() == targetGen && currentRunId == targetRunId) {
                        errorMessageState.value = t.message ?: "Failed to update run metadata"
                    }
                } finally {
                    if (loadGen.get() == targetGen) {
                        isSavingState.value = false
                    }
                }
            }
        }
    }

    fun deleteRun() {
        val targetRunId = currentRunId ?: return
        val targetGen = loadGen.get()
        viewModelScope.launch {
            mutationMutex.withLock {
                if (loadGen.get() != targetGen || currentRunId != targetRunId || isDeletedState.value) {
                    return@withLock
                }
                deletingGenState.value = targetGen
                errorMessageState.value = null
                try {
                    runRepository.deleteRunById(targetRunId)
                    if (loadGen.get() != targetGen || currentRunId != targetRunId) {
                        return@withLock
                    }
                    loadGen.incrementAndGet()
                    loadJob?.cancel()
                    isDeletedState.value = true
                    _uiState.value = RunDetailUiState(
                        loadState = RunDetailLoadState.Deleted,
                        isSavingMetadata = false,
                        isDeleting = false,
                        errorMessage = null,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    if (loadGen.get() == targetGen && currentRunId == targetRunId) {
                        errorMessageState.value = t.message ?: "Failed to delete run"
                    }
                } finally {
                    if (deletingGenState.value == targetGen) {
                        deletingGenState.value = null
                    }
                }
            }
        }
    }

    private fun buildLoadState(
        bundle: DetailDbBundle,
        selectedPrId: Long?,
        scrubFraction: Float?,
    ): RunDetailLoadState {
        return when (val settingsState = bundle.settingsState) {
            UserSettingsLoadState.Loading -> RunDetailLoadState.Loading
            is UserSettingsLoadState.Error -> RunDetailLoadState.SettingsError(settingsState.cause)
            is UserSettingsLoadState.Ready -> {
                val run = bundle.run ?: return RunDetailLoadState.NotFound
                val settings: UserSettings = settingsState.settings
                val unit = settings.distanceUnit
                val thresholdPace = settings.thresholdPaceSecPerKm

                val shoesById = bundle.shoes.associateBy { it.id }
                val shoeName = run.shoeId?.let { shoesById[it]?.name }
                val editableShoes = bundle.shoes.filter { !it.isRetired || it.id == run.shoeId }

                val prModels = bundle.prs
                    .sortedWith(compareBy<PersonalRecordEntity> { it.targetDistanceMeters }.thenBy { it.id })
                    .map { pr ->
                        RunDetailPrUiModel(
                            id = pr.id,
                            distanceKey = pr.distanceKey,
                            label = UnitFormatter.formatPrDistanceLabel(pr.distanceKey),
                            durationMs = pr.durationMs,
                            isCurrentBest = pr.isCurrentBest,
                            startPointIndex = pr.startPointIndex,
                            endPointIndex = pr.endPointIndex,
                        )
                    }

                val activePr = prModels.firstOrNull { it.id == selectedPrId }
                val prRange = activePr?.let {
                    PrPointRange(
                        startPointIndex = it.startPointIndex,
                        endPointIndex = it.endPointIndex,
                    )
                }

                val trackSamples = bundle.trackPoints.map { pt ->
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
                }

                val projectedRoute = RouteChartProjection.projectRoute(
                    points = trackSamples,
                    thresholdPaceSecPerKm = thresholdPace,
                    selectedPrRange = prRange,
                )

                val fallbackRoutePoints = if (projectedRoute.routePoints.isNotEmpty()) {
                    projectedRoute.routePoints
                } else {
                    run.encodedPolyline
                        ?.takeIf { it.isNotBlank() }
                        ?.let { encoded ->
                            PolylineEncoder.decode(encoded).map {
                                RoutePoint(it.latitude, it.longitude, segmentIndex = 0)
                            }
                        }
                        ?: emptyList()
                }

                val chartSeries = RouteChartProjection.buildChartSeries(trackSamples)
                val scrubSample = scrubFraction?.let { chartSeries.sampleAtFraction(it) }
                val scrubLocation = if (scrubSample?.latitude != null && scrubSample.longitude != null) {
                    LatLon(scrubSample.latitude, scrubSample.longitude)
                } else {
                    null
                }

                val storedSplits = (bundle.splitsKm + bundle.splitsMile).map { split ->
                    SplitInput(
                        unitType = split.unitType,
                        splitNumber = split.splitNumber,
                        distanceMeters = split.distanceMeters,
                        durationMs = split.durationMs,
                        elevationGainMeters = split.elevationGainMeters,
                        elevationLossMeters = split.elevationLossMeters,
                        avgGradeAdjustedPaceSecPerKm = split.avgGradeAdjustedPaceSecPerKm,
                    )
                }
                val splits = RouteChartProjection.prepareSplits(
                    storedSplits = storedSplits,
                    trackPoints = trackSamples,
                    activeUnit = unit,
                )
                val splits500m = SplitCalculator.computeIntervalSplits(
                    trackPoints = RouteChartProjection.toFilteredTrackPoints(trackSamples),
                    intervalMeters = SplitCalculator.DEFAULT_INTERVAL_METERS,
                    avgPaceSecPerKm = run.avgPaceSecPerKm,
                    totalMovingTimeMs = run.movingTimeMs,
                )
                val weather = run.toWeatherSnapshot()
                val validTrackCoords = trackSamples.filter {
                    GeoMath.isValidCoordinate(it.latitude, it.longitude)
                }
                val runBearingDeg = when {
                    validTrackCoords.size >= 2 -> WindEffectCalculator.computeRunBearingDeg(
                        startLat = validTrackCoords.first().latitude,
                        startLon = validTrackCoords.first().longitude,
                        endLat = validTrackCoords.last().latitude,
                        endLon = validTrackCoords.last().longitude,
                    )
                    fallbackRoutePoints.size >= 2 -> WindEffectCalculator.computeRunBearingDeg(
                        startLat = fallbackRoutePoints.first().latitude,
                        startLon = fallbackRoutePoints.first().longitude,
                        endLat = fallbackRoutePoints.last().latitude,
                        endLon = fallbackRoutePoints.last().longitude,
                    )
                    else -> null
                }
                val paceZones = RouteChartProjection.computePaceZoneBreakdown(
                    trackPoints = trackSamples,
                    thresholdPaceSecPerKm = thresholdPace,
                )

                val displayTitle = run.title.trim().ifBlank {
                    RunFormatters.generateDefaultRunTitle(run.startedAtMs)
                }

                RunDetailLoadState.Ready(
                    RunDetailContent(
                        run = run,
                        displayTitle = displayTitle,
                        unit = unit,
                        thresholdPaceSecPerKm = thresholdPace,
                        shoeName = shoeName,
                        editableShoes = editableShoes,
                        prs = prModels,
                        selectedPrId = activePr?.id,
                        paceSegments = projectedRoute.segments,
                        fallbackRoutePoints = fallbackRoutePoints,
                        highlightedRoutePoints = projectedRoute.highlightedPoints,
                        chartSeries = chartSeries,
                        scrubFraction = scrubSample?.fraction,
                        scrubSample = scrubSample,
                        scrubLocation = scrubLocation,
                        splits = splits,
                        paceZones = paceZones,
                        splits500m = splits500m,
                        weather = weather,
                        runBearingDeg = runBearingDeg,
                    ),
                )
            }
        }
    }

    private fun parseRunId(savedStateHandle: SavedStateHandle): Long? {
        val raw = savedStateHandle.get<Any?>(RUN_DETAIL_ARG_ID) ?: return null
        return when (raw) {
            is Long -> raw.takeIf { it > 0L }
            is Int -> raw.toLong().takeIf { it > 0L }
            is String -> raw.trim().toLongOrNull()?.takeIf { it > 0L }
            else -> null
        }
    }

    private data class DetailDbPart(
        val run: RunEntity?,
        val trackPoints: List<TrackPointEntity>,
        val splitsKm: List<SplitEntity>,
        val splitsMile: List<SplitEntity>,
        val prs: List<PersonalRecordEntity>,
    )

    private data class FourTuple<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
    )
}
