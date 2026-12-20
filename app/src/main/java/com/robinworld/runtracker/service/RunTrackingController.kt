package com.robinworld.runtracker.service

import com.robinworld.runtracker.data.db.PersonalRecordEntity
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.SplitEntity
import com.robinworld.runtracker.data.db.TrackPointEntity
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.RunRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.data.weather.WeatherClient
import com.robinworld.runtracker.di.ApplicationScope
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.RawGpsFix
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.domain.metrics.IntervalSplit
import com.robinworld.runtracker.domain.metrics.SplitCalculator
import com.robinworld.runtracker.domain.tracking.RunFormatters
import com.robinworld.runtracker.domain.tracking.RunSessionEngine
import com.robinworld.runtracker.domain.tracking.RunSessionSnapshot
import com.robinworld.runtracker.domain.tracking.RunSessionState
import com.robinworld.runtracker.domain.tracking.RunSessionSummary
import com.robinworld.runtracker.domain.tracking.SessionCue
import com.robinworld.runtracker.domain.weather.WeatherLoadState
import com.robinworld.runtracker.domain.weather.WindEffectCalculator
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class GpsLockStatus {
    PERMISSION_REQUIRED,
    SEARCHING,
    POOR_SIGNAL,
    READY,
}

data class RecoverableRunPrompt(
    val runId: Long,
    val startedAtMs: Long,
    val elapsedTimeMs: Long,
    val movingTimeMs: Long,
    val distanceMeters: Double,
    val wasPaused: Boolean,
    val pointCount: Int,
)

data class NewPrUiModel(
    val distanceKey: String,
    val durationMs: Long,
)

data class PostRunSummaryUiState(
    val runId: Long,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val elapsedTimeMs: Long,
    val movingTimeMs: Long,
    val distanceMeters: Double,
    val elevationGainMeters: Double,
    val elevationLossMeters: Double,
    val avgPaceSecPerKm: Double?,
    val ngpSecPerKm: Double?,
    val rtss: Double?,
    val encodedPolyline: String,
    val routePoints: List<RoutePoint>,
    val defaultTitle: String,
    val selectedShoeId: Long?,
    val newPrs: List<NewPrUiModel>,
    val summary: RunSessionSummary,
    val intervalSplits500m: List<IntervalSplit> = emptyList(),
    val weatherState: WeatherLoadState = WeatherLoadState.Idle,
    val runBearingDeg: Double? = null,
)

data class LiveRunUiState(
    val sessionState: RunSessionState = RunSessionState.IDLE,
    val activeRunId: Long? = null,
    val snapshot: RunSessionSnapshot = RunSessionSnapshot(),
    val selectedShoeId: Long? = null,
    val hasExplicitShoeSelection: Boolean = false,
    val isAudioMuted: Boolean = false,
    val settings: UserSettings = UserSettings(),
    val gpsLockStatus: GpsLockStatus = GpsLockStatus.SEARCHING,
    val preRunLocation: LatLon? = null,
    val preRunAccuracyMeters: Float? = null,
    val recoverableRun: RecoverableRunPrompt? = null,
    val postRunSummary: PostRunSummaryUiState? = null,
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Shared singleton coordinator bridging [RunTrackingService], Room persistence,
 * [VoiceCueSpeaker], [RunSessionEngine], and Record UI ViewModels.
 *
 * Uses monotonic [sessionGen] counters and mutexes so stale async Room or GPS
 * callbacks can never overwrite or corrupt newer session state.
 */
@Singleton
class RunTrackingController @Inject constructor(
    private val runRepository: RunRepository,
    private val shoeRepository: ShoeRepository,
    private val userSettingsRepository: UserSettingsRepository,
    private val voiceCueSpeaker: VoiceCueSpeaker,
    private val runServiceBridge: RunServiceBridge,
    private val clock: Clock,
    private val weatherClient: WeatherClient,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val sessionMutex = Mutex()
    private val flushMutex = Mutex()
    private val engine = RunSessionEngine()

    private var sessionGen: Long = 0L
    private val weatherGen = AtomicLong(0L)
    private val weatherFetchJobRef = AtomicReference<Job?>(null)
    private var lastFlushAtMs: Long = 0L
    private var activeRunEntity: RunEntity? = null
    private var hasExplicitShoeSelection: Boolean = false

    private val _liveState = MutableStateFlow(
        LiveRunUiState(isAudioMuted = voiceCueSpeaker.isMuted.value),
    )
    val liveState: StateFlow<LiveRunUiState> = _liveState.asStateFlow()

    init {
        scope.launch {
            userSettingsRepository.settingsOrNull
                .filterNotNull()
                .collect { settings ->
                    applySettingsUpdate(settings)
                }
        }
        scope.launch {
            voiceCueSpeaker.isMuted.collect { muted ->
                _liveState.update { it.copy(isAudioMuted = muted) }
            }
        }
    }

    suspend fun checkForRecoverableRun() {
        val preCheckGen = sessionMutex.withLock {
            if (engine.state() != RunSessionState.IDLE || _liveState.value.postRunSummary != null) {
                return
            }
            sessionGen
        }

        val active = runRepository.getActiveRun() ?: return
        val points = runRepository.getTrackPoints(active.id)

        sessionMutex.withLock {
            if (preCheckGen != sessionGen ||
                engine.state() != RunSessionState.IDLE ||
                _liveState.value.postRunSummary != null
            ) {
                return
            }
            val lastDistance = maxOf(
                active.distanceMeters,
                points.lastOrNull()?.cumulativeDistanceMeters ?: 0.0,
            )
            _liveState.update {
                it.copy(
                    recoverableRun = RecoverableRunPrompt(
                        runId = active.id,
                        startedAtMs = active.startedAtMs,
                        elapsedTimeMs = active.elapsedTimeMs,
                        movingTimeMs = active.movingTimeMs,
                        distanceMeters = lastDistance,
                        wasPaused = active.status == RunStatus.PAUSED,
                        pointCount = points.size,
                    ),
                )
            }
        }
    }

    suspend fun startNewRun(shoeId: Long? = null) {
        sessionMutex.withLock {
            if (engine.state() != RunSessionState.IDLE || _liveState.value.postRunSummary != null) {
                return
            }
            val gen = ++sessionGen
            cancelWeatherFetchLocked()
            val nowMs = clock.nowMs()
            val resolvedShoeId = when {
                shoeId != null -> shoeId
                hasExplicitShoeSelection -> _liveState.value.selectedShoeId
                else -> _liveState.value.selectedShoeId
                    ?: runCatching { shoeRepository.getDefaultShoe()?.id }.getOrNull()
            }

            val initialEntity = RunEntity(
                status = RunStatus.IN_PROGRESS,
                startedAtMs = nowMs,
                shoeId = resolvedShoeId,
            )
            val insertedId = runRepository.insertRun(initialEntity)
            if (gen != sessionGen) {
                return
            }
            activeRunEntity = initialEntity.copy(id = insertedId)

            val settings = _liveState.value.settings
            val result = engine.start(
                runId = insertedId,
                startedAtMs = nowMs,
                settings = settings,
            )
            lastFlushAtMs = nowMs
            speakCues(result.cues, settings)

            _liveState.update {
                it.copy(
                    sessionState = result.snapshot.state,
                    activeRunId = insertedId,
                    snapshot = result.snapshot,
                    selectedShoeId = resolvedShoeId,
                    recoverableRun = null,
                    postRunSummary = null,
                    isBusy = false,
                    errorMessage = null,
                )
            }
            runServiceBridge.startTrackingService()
        }
    }

    suspend fun resumeRecoveredRun(runId: Long) {
        sessionMutex.withLock {
            if (engine.state() != RunSessionState.IDLE || _liveState.value.postRunSummary != null) {
                return
            }
            val gen = ++sessionGen
            cancelWeatherFetchLocked()
            val run = runRepository.getRunById(runId)
            if (run == null || gen != sessionGen) {
                _liveState.update { it.copy(recoverableRun = null) }
                return
            }
            val dbPoints = runRepository.getTrackPoints(runId)
            if (gen != sessionGen) return

            val settings = _liveState.value.settings
            val wasPaused = run.status == RunStatus.PAUSED
            val convertedPoints = dbPoints.map { it.toFilteredTrackPoint(run.startedAtMs) }
            val nowMs = clock.nowMs()

            engine.restoreFromCrash(
                runId = run.id,
                startedAtMs = run.startedAtMs,
                initialElapsedMs = run.elapsedTimeMs,
                initialMovingMs = run.movingTimeMs,
                existingPoints = convertedPoints,
                wasPaused = wasPaused,
                settings = settings,
                nowMs = if (wasPaused) null else nowMs,
            )

            if (wasPaused) {
                val resumed = engine.resume(nowMs)
                speakCues(resumed.cues, settings)
            }
            val snap = engine.snapshot()
            val updatedEntity = run.copy(
                status = RunStatus.IN_PROGRESS,
                elapsedTimeMs = snap.elapsedTimeMs,
                movingTimeMs = snap.movingTimeMs,
                distanceMeters = snap.distanceMeters,
            )
            activeRunEntity = updatedEntity
            var flushError: String? = null
            flushMutex.withLock {
                if (gen == sessionGen) {
                    try {
                        runRepository.updateRun(updatedEntity)
                        lastFlushAtMs = nowMs
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        flushError = t.message ?: "Failed to update resumed run"
                    }
                }
            }

            _liveState.update {
                it.copy(
                    sessionState = snap.state,
                    activeRunId = run.id,
                    snapshot = snap,
                    selectedShoeId = run.shoeId,
                    recoverableRun = null,
                    postRunSummary = null,
                    isBusy = false,
                    errorMessage = flushError,
                )
            }
            runServiceBridge.startTrackingService()
        }
    }

    suspend fun finishRecoveredRun(runId: Long) {
        val weatherJob = sessionMutex.withLock {
            if (engine.state() != RunSessionState.IDLE || _liveState.value.postRunSummary != null) {
                return
            }
            val gen = ++sessionGen
            val run = runRepository.getRunById(runId)
            if (run == null || gen != sessionGen) {
                _liveState.update { it.copy(recoverableRun = null) }
                return
            }
            val dbPoints = runRepository.getTrackPoints(runId)
            if (gen != sessionGen) return

            val settings = _liveState.value.settings
            val convertedPoints = dbPoints.map { it.toFilteredTrackPoint(run.startedAtMs) }
            engine.restoreFromCrash(
                runId = run.id,
                startedAtMs = run.startedAtMs,
                initialElapsedMs = run.elapsedTimeMs,
                initialMovingMs = run.movingTimeMs,
                existingPoints = convertedPoints,
                wasPaused = run.status == RunStatus.PAUSED,
                settings = settings,
                nowMs = null,
            )

            val finishResult = engine.finish(engine.lastClockMs())
            val summary = finishResult.summary ?: return
            activeRunEntity = run.copy(
                status = RunStatus.PAUSED,
                elapsedTimeMs = summary.elapsedTimeMs,
                movingTimeMs = summary.movingTimeMs,
                distanceMeters = summary.distanceMeters,
                elevationGainMeters = summary.elevationGainMeters,
                elevationLossMeters = summary.elevationLossMeters,
                avgPaceSecPerKm = summary.avgPaceSecPerKm,
            )
            flushLocked(
                expectedGen = gen,
                nowMs = clock.nowMs(),
                overrideStatus = RunStatus.PAUSED,
                overrideShoeId = run.shoeId,
            )
            val newPrs = detectNewPrs(summary)
            val weatherCoord = pickWeatherCoordinate(summary)
            val initialWeatherState = if (weatherCoord != null) {
                WeatherLoadState.Loading
            } else {
                WeatherLoadState.Unavailable
            }
            val nextJob = if (weatherCoord != null) {
                prepareWeatherFetchLocked(
                    expectedSessionGen = gen,
                    runId = run.id,
                    coordinate = weatherCoord,
                )
            } else {
                cancelWeatherFetchLocked()
                null
            }

            _liveState.update {
                it.copy(
                    sessionState = RunSessionState.FINISHED,
                    activeRunId = run.id,
                    snapshot = finishResult.snapshot,
                    selectedShoeId = run.shoeId,
                    recoverableRun = null,
                    postRunSummary = buildPostRunSummary(summary, run.shoeId, newPrs, initialWeatherState),
                    isBusy = false,
                )
            }
            nextJob
        }
        weatherJob?.start()
    }

    suspend fun discardRecoveredRun(runId: Long) {
        sessionMutex.withLock {
            ++sessionGen
            cancelWeatherFetchLocked()
            flushMutex.withLock {
                runRepository.deleteRunById(runId)
            }
            _liveState.update { it.copy(recoverableRun = null) }
        }
    }

    suspend fun onPreRunLocationFix(fix: RawGpsFix) {
        sessionMutex.withLock {
            if (engine.state() != RunSessionState.IDLE) return
            updatePreRunLockStateLocked(fix)
        }
    }

    suspend fun onLocationFix(fix: RawGpsFix) {
        sessionMutex.withLock {
            val state = engine.state()
            if (state == RunSessionState.IDLE || state == RunSessionState.FINISHED) {
                updatePreRunLockStateLocked(fix)
                return
            }

            val gen = sessionGen
            val nowMs = clock.nowMs()
            val result = engine.onLocationFix(fix, nowMs)
            speakCues(result.cues, _liveState.value.settings)

            _liveState.update {
                it.copy(
                    sessionState = result.snapshot.state,
                    snapshot = result.snapshot,
                )
            }

            val pendingCount = engine.pendingFlushCount()
            val shouldFlush = pendingCount >= FLUSH_POINT_THRESHOLD ||
                (pendingCount > 0 && nowMs - lastFlushAtMs >= FLUSH_INTERVAL_MS)
            if (shouldFlush) {
                flushLocked(expectedGen = gen, nowMs = nowMs)
            }
        }
    }

    suspend fun onTick() {
        sessionMutex.withLock {
            val state = engine.state()
            if (state == RunSessionState.IDLE || state == RunSessionState.FINISHED) {
                return
            }

            val gen = sessionGen
            val nowMs = clock.nowMs()
            val result = engine.onTick(nowMs)
            speakCues(result.cues, _liveState.value.settings)

            _liveState.update {
                it.copy(
                    sessionState = result.snapshot.state,
                    snapshot = result.snapshot,
                )
            }

            if (nowMs - lastFlushAtMs >= FLUSH_INTERVAL_MS) {
                flushLocked(expectedGen = gen, nowMs = nowMs)
            }
        }
    }

    suspend fun pauseRun() {
        sessionMutex.withLock {
            val state = engine.state()
            if (state != RunSessionState.RECORDING && state != RunSessionState.AUTO_PAUSED) {
                return
            }
            val gen = sessionGen
            val nowMs = clock.nowMs()
            val result = engine.pause(nowMs)
            speakCues(result.cues, _liveState.value.settings)

            _liveState.update {
                it.copy(
                    sessionState = result.snapshot.state,
                    snapshot = result.snapshot,
                )
            }
            flushLocked(expectedGen = gen, nowMs = nowMs)
        }
    }

    suspend fun resumeRun() {
        sessionMutex.withLock {
            if (engine.state() != RunSessionState.PAUSED) return
            val gen = sessionGen
            val nowMs = clock.nowMs()
            val result = engine.resume(nowMs)
            speakCues(result.cues, _liveState.value.settings)

            _liveState.update {
                it.copy(
                    sessionState = result.snapshot.state,
                    snapshot = result.snapshot,
                )
            }
            flushLocked(expectedGen = gen, nowMs = nowMs)
        }
    }

    suspend fun finishRun() {
        val weatherJob = sessionMutex.withLock {
            val state = engine.state()
            if (state != RunSessionState.RECORDING &&
                state != RunSessionState.PAUSED &&
                state != RunSessionState.AUTO_PAUSED
            ) {
                return
            }

            val gen = ++sessionGen
            val nowMs = clock.nowMs()
            val result = engine.finish(nowMs)
            val summary = result.summary ?: return
            speakCues(result.cues, _liveState.value.settings)
            runServiceBridge.stopTrackingService()

            flushLocked(expectedGen = gen, nowMs = nowMs, overrideStatus = RunStatus.PAUSED)
            val newPrs = detectNewPrs(summary)
            val shoeId = _liveState.value.selectedShoeId
            val weatherCoord = pickWeatherCoordinate(summary)
            val initialWeatherState = if (weatherCoord != null) {
                WeatherLoadState.Loading
            } else {
                WeatherLoadState.Unavailable
            }
            val nextJob = if (weatherCoord != null) {
                prepareWeatherFetchLocked(
                    expectedSessionGen = gen,
                    runId = summary.runId,
                    coordinate = weatherCoord,
                )
            } else {
                cancelWeatherFetchLocked()
                null
            }

            _liveState.update {
                it.copy(
                    sessionState = RunSessionState.FINISHED,
                    snapshot = result.snapshot,
                    postRunSummary = buildPostRunSummary(summary, shoeId, newPrs, initialWeatherState),
                    isBusy = false,
                )
            }
            nextJob
        }
        weatherJob?.start()
    }

    suspend fun saveCompletedRun(
        title: String,
        runType: RunType,
        shoeId: Long?,
        notes: String,
    ) {
        sessionMutex.withLock {
            val postRun = _liveState.value.postRunSummary ?: return
            val summary = postRun.summary
            ++sessionGen
            cancelWeatherFetchLocked()

            val loadedWeather = (postRun.weatherState as? WeatherLoadState.Loaded)?.snapshot
            val cleanTitle = title.trim().ifBlank { postRun.defaultTitle }
            val cleanNotes = notes.trim()
            val completedRun = RunEntity(
                id = postRun.runId,
                status = RunStatus.COMPLETED,
                title = cleanTitle,
                notes = cleanNotes,
                runType = runType,
                startedAtMs = summary.startedAtMs,
                endedAtMs = summary.endedAtMs,
                elapsedTimeMs = summary.elapsedTimeMs,
                movingTimeMs = summary.movingTimeMs,
                distanceMeters = summary.distanceMeters,
                elevationGainMeters = summary.elevationGainMeters,
                elevationLossMeters = summary.elevationLossMeters,
                avgPaceSecPerKm = summary.avgPaceSecPerKm,
                ngpSecPerKm = summary.ngpSecPerKm,
                rtss = summary.rtss,
                shoeId = shoeId,
                encodedPolyline = summary.encodedPolyline,
                weatherTempC = loadedWeather?.temperatureC,
                weatherFeelsLikeC = loadedWeather?.feelsLikeC,
                weatherHumidityPct = loadedWeather?.humidityPct,
                weatherWindSpeedKmh = loadedWeather?.windSpeedKmh,
                weatherWindGustsKmh = loadedWeather?.windGustsKmh,
                weatherWindDirectionDeg = loadedWeather?.windDirectionDeg,
                weatherCode = loadedWeather?.weatherCode,
            )

            val splitEntities = summary.allSplits.map { split ->
                SplitEntity(
                    runId = postRun.runId,
                    unitType = split.unitType,
                    splitNumber = split.splitNumber,
                    distanceMeters = split.distanceMeters,
                    durationMs = split.durationMs,
                    elevationGainMeters = split.elevationGainMeters,
                    elevationLossMeters = split.elevationLossMeters,
                    avgGradeAdjustedPaceSecPerKm = split.avgGradeAdjustedPaceSecPerKm,
                )
            }
            val prEntities = summary.personalRecords.map { pr ->
                PersonalRecordEntity(
                    distanceKey = pr.distanceKey,
                    targetDistanceMeters = pr.targetDistanceMeters,
                    runId = postRun.runId,
                    durationMs = pr.durationMs,
                    achievedAtMs = summary.endedAtMs,
                    startPointIndex = pr.startPointIndex,
                    endPointIndex = pr.endPointIndex,
                    isCurrentBest = false,
                )
            }

            flushMutex.withLock {
                runRepository.saveCompletedRunArtifacts(
                    run = completedRun,
                    splits = splitEntities,
                    personalRecords = prEntities,
                )
            }

            activeRunEntity = null
            val resetSnapshot = engine.reset()
            _liveState.update {
                it.copy(
                    sessionState = RunSessionState.IDLE,
                    activeRunId = null,
                    snapshot = resetSnapshot,
                    selectedShoeId = shoeId,
                    postRunSummary = null,
                    recoverableRun = null,
                    isBusy = false,
                    errorMessage = null,
                )
            }
        }
    }

    suspend fun discardCurrentRun() {
        sessionMutex.withLock {
            val runId = _liveState.value.activeRunId ?: _liveState.value.postRunSummary?.runId
            ++sessionGen
            cancelWeatherFetchLocked()
            runServiceBridge.stopTrackingService()
            activeRunEntity = null
            val resetSnapshot = engine.reset()

            if (runId != null && runId > 0L) {
                flushMutex.withLock {
                    runRepository.deleteRunById(runId)
                }
            }

            _liveState.update {
                it.copy(
                    sessionState = RunSessionState.IDLE,
                    activeRunId = null,
                    snapshot = resetSnapshot,
                    postRunSummary = null,
                    recoverableRun = null,
                    isBusy = false,
                    errorMessage = null,
                )
            }
        }
    }

    suspend fun setSelectedShoe(shoeId: Long?) {
        sessionMutex.withLock {
            val gen = sessionGen
            val currentRun = activeRunEntity
            hasExplicitShoeSelection = true
            _liveState.update { state ->
                state.copy(
                    selectedShoeId = shoeId,
                    hasExplicitShoeSelection = true,
                    postRunSummary = state.postRunSummary?.copy(selectedShoeId = shoeId),
                )
            }
            if (currentRun != null && currentRun.id > 0L && engine.state() != RunSessionState.IDLE) {
                val updated = currentRun.copy(shoeId = shoeId)
                activeRunEntity = updated
                flushMutex.withLock {
                    if (gen == sessionGen) {
                        try {
                            runRepository.updateRun(updated)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            _liveState.update {
                                it.copy(errorMessage = t.message ?: "Failed to update shoe selection")
                            }
                        }
                    }
                }
            }
        }
    }

    suspend fun updateSettings(newSettings: UserSettings) {
        applySettingsUpdate(newSettings)
    }

    fun toggleMuteAudioCues(): Boolean = voiceCueSpeaker.toggleMuted()

    fun updatePermissionStatus(hasLocationPermission: Boolean) {
        _liveState.update { state ->
            val nextGpsStatus = when {
                !hasLocationPermission -> GpsLockStatus.PERMISSION_REQUIRED
                state.gpsLockStatus == GpsLockStatus.PERMISSION_REQUIRED -> GpsLockStatus.SEARCHING
                else -> state.gpsLockStatus
            }
            state.copy(gpsLockStatus = nextGpsStatus)
        }
    }

    suspend fun flushNow() {
        sessionMutex.withLock {
            val state = engine.state()
            if (state == RunSessionState.IDLE || state == RunSessionState.FINISHED) return
            flushLocked(expectedGen = sessionGen, nowMs = clock.nowMs())
        }
    }

    private suspend fun applySettingsUpdate(newSettings: UserSettings) {
        val clean = UserSettingsMapper.sanitize(newSettings)
        sessionMutex.withLock {
            val result = engine.updateSettings(clean)
            speakCues(result.cues, clean)
            _liveState.update {
                it.copy(
                    settings = clean,
                    sessionState = if (engine.state() == RunSessionState.IDLE) {
                        RunSessionState.IDLE
                    } else {
                        result.snapshot.state
                    },
                    snapshot = if (engine.state() == RunSessionState.IDLE) {
                        it.snapshot
                    } else {
                        result.snapshot
                    },
                )
            }
        }
    }

    private suspend fun flushLocked(
        expectedGen: Long,
        nowMs: Long,
        overrideStatus: RunStatus? = null,
        overrideShoeId: Long? = _liveState.value.selectedShoeId,
    ) {
        val currentEntity = activeRunEntity ?: return
        if (currentEntity.id <= 0L || expectedGen != sessionGen) return

        val snapshot = engine.snapshot()
        val pointsToFlush = engine.peekPendingFlushPoints()
        val status = overrideStatus ?: when (snapshot.state) {
            RunSessionState.PAUSED -> RunStatus.PAUSED
            RunSessionState.RECORDING, RunSessionState.AUTO_PAUSED -> RunStatus.IN_PROGRESS
            RunSessionState.FINISHED, RunSessionState.IDLE -> RunStatus.PAUSED
        }

        val updatedRun = currentEntity.copy(
            status = status,
            elapsedTimeMs = snapshot.elapsedTimeMs,
            movingTimeMs = snapshot.movingTimeMs,
            distanceMeters = snapshot.distanceMeters,
            elevationGainMeters = snapshot.elevationGainMeters,
            elevationLossMeters = snapshot.elevationLossMeters,
            avgPaceSecPerKm = snapshot.avgPaceSecPerKm,
            shoeId = overrideShoeId,
        )

        var flushFailureMessage: String? = null
        val flushSucceeded = flushMutex.withLock {
            if (expectedGen != sessionGen) {
                false
            } else {
                val entities = pointsToFlush.map { pt ->
                    TrackPointEntity(
                        runId = currentEntity.id,
                        sequenceIndex = pt.sequenceIndex,
                        segmentIndex = pt.segmentIndex,
                        timestampMs = pt.timestampMs,
                        latitude = pt.latitude,
                        longitude = pt.longitude,
                        altitudeMeters = pt.altitudeMeters,
                        accuracyMeters = pt.accuracyMeters,
                        speedMps = pt.speedMps,
                        cumulativeDistanceMeters = pt.cumulativeDistanceMeters,
                        isMoving = pt.isMoving,
                    )
                }
                try {
                    runRepository.flushActiveRunBatch(
                        run = updatedRun,
                        trackPoints = entities,
                    )
                    true
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    flushFailureMessage = t.message ?: "Failed to save tracking progress"
                    false
                }
            }
        }

        if (expectedGen != sessionGen) return
        if (flushSucceeded) {
            activeRunEntity = updatedRun
            if (pointsToFlush.isNotEmpty()) {
                engine.markPointsFlushed(pointsToFlush.last().sequenceIndex)
            }
            lastFlushAtMs = nowMs
            if (_liveState.value.errorMessage != null) {
                _liveState.update { it.copy(errorMessage = null) }
            }
        } else if (flushFailureMessage != null) {
            _liveState.update { it.copy(errorMessage = flushFailureMessage) }
        }
    }

    private suspend fun detectNewPrs(summary: RunSessionSummary): List<NewPrUiModel> {
        return try {
            val out = ArrayList<NewPrUiModel>()
            for (pr in summary.personalRecords) {
                val currentBest = runRepository.getCurrentBestPr(pr.distanceKey)
                if (currentBest == null || pr.durationMs < currentBest.durationMs) {
                    out.add(NewPrUiModel(distanceKey = pr.distanceKey, durationMs = pr.durationMs))
                }
            }
            out
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun pickWeatherCoordinate(summary: RunSessionSummary): LatLon? {
        val valid = summary.trackPoints.filter { GeoMath.isValidCoordinate(it.latitude, it.longitude) }
        val point = valid.lastOrNull() ?: valid.firstOrNull() ?: return null
        return LatLon(point.latitude, point.longitude)
    }

    private fun computeRunBearing(summary: RunSessionSummary): Double? {
        val valid = summary.trackPoints.filter { GeoMath.isValidCoordinate(it.latitude, it.longitude) }
        if (valid.size < 2) return null
        val start = valid.first()
        val end = valid.last()
        return WindEffectCalculator.computeRunBearingDeg(
            startLat = start.latitude,
            startLon = start.longitude,
            endLat = end.latitude,
            endLon = end.longitude,
        )
    }

    private fun cancelWeatherFetchLocked() {
        weatherGen.incrementAndGet()
        weatherFetchJobRef.getAndSet(null)?.cancel()
    }

    /**
     * Registers and swaps the weather fetch coroutine strictly while [sessionMutex] is held
     * using [CoroutineStart.LAZY] so:
     * 1. A preempted earlier run can never overwrite or cancel a newer run's active job.
     * 2. Starting the job outside the lock cannot deadlock on `UnconfinedTestDispatcher`.
     */
    private fun prepareWeatherFetchLocked(
        expectedSessionGen: Long,
        runId: Long,
        coordinate: LatLon,
    ): Job {
        val expectedWeatherGen = weatherGen.incrementAndGet()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            if (weatherGen.get() != expectedWeatherGen) return@launch
            val snapshot = try {
                weatherClient.fetchCurrentWeather(
                    coordinate.latitude,
                    coordinate.longitude,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            val nextState = if (snapshot != null) {
                WeatherLoadState.Loaded(snapshot)
            } else {
                WeatherLoadState.Unavailable
            }
            sessionMutex.withLock {
                if (expectedSessionGen != sessionGen || expectedWeatherGen != weatherGen.get()) {
                    return@withLock
                }
                _liveState.update { state ->
                    val postRun = state.postRunSummary
                    if (postRun == null || postRun.runId != runId) {
                        state
                    } else {
                        state.copy(postRunSummary = postRun.copy(weatherState = nextState))
                    }
                }
            }
        }
        weatherFetchJobRef.getAndSet(job)?.cancel()
        return job
    }

    private fun buildPostRunSummary(
        summary: RunSessionSummary,
        shoeId: Long?,
        newPrs: List<NewPrUiModel>,
        weatherState: WeatherLoadState,
    ): PostRunSummaryUiState {
        return PostRunSummaryUiState(
            runId = summary.runId,
            startedAtMs = summary.startedAtMs,
            endedAtMs = summary.endedAtMs,
            elapsedTimeMs = summary.elapsedTimeMs,
            movingTimeMs = summary.movingTimeMs,
            distanceMeters = summary.distanceMeters,
            elevationGainMeters = summary.elevationGainMeters,
            elevationLossMeters = summary.elevationLossMeters,
            avgPaceSecPerKm = summary.avgPaceSecPerKm,
            ngpSecPerKm = summary.ngpSecPerKm,
            rtss = summary.rtss,
            encodedPolyline = summary.encodedPolyline,
            routePoints = summary.trackPoints.map { RoutePoint(it.latitude, it.longitude, it.segmentIndex) },
            defaultTitle = RunFormatters.generateDefaultRunTitle(summary.startedAtMs),
            selectedShoeId = shoeId,
            newPrs = newPrs,
            summary = summary,
            intervalSplits500m = SplitCalculator.computeIntervalSplits(
                trackPoints = summary.trackPoints,
                intervalMeters = SplitCalculator.DEFAULT_INTERVAL_METERS,
                avgPaceSecPerKm = summary.avgPaceSecPerKm,
            ),
            weatherState = weatherState,
            runBearingDeg = computeRunBearing(summary),
        )
    }

    private fun updatePreRunLockStateLocked(fix: RawGpsFix) {
        if (!GeoMath.isValidCoordinate(fix.latitude, fix.longitude)) return
        val acc = fix.accuracyMeters?.takeIf { it.isFinite() && it > 0f } ?: return
        val status = if (acc <= GOOD_GPS_ACCURACY_METERS) {
            GpsLockStatus.READY
        } else {
            GpsLockStatus.POOR_SIGNAL
        }
        _liveState.update {
            it.copy(
                gpsLockStatus = status,
                preRunLocation = LatLon(fix.latitude, fix.longitude),
                preRunAccuracyMeters = acc,
            )
        }
    }

    private fun speakCues(cues: List<SessionCue>, settings: UserSettings) {
        for (cue in cues) {
            when (cue) {
                is SessionCue.Event -> if (cue.spokenText.isNotBlank()) {
                    voiceCueSpeaker.speak(
                        text = cue.spokenText,
                        speechRate = settings.cueSpeechRate,
                        voiceGender = settings.cueVoiceGender,
                        voiceTone = settings.cueVoiceTone,
                    )
                }
                is SessionCue.Progress -> voiceCueSpeaker.speakAnnouncement(
                    announcement = cue.announcement,
                    settings = settings,
                )
            }
        }
    }

    private fun TrackPointEntity.toFilteredTrackPoint(runStartedAtMs: Long): FilteredTrackPoint {
        return FilteredTrackPoint(
            sequenceIndex = sequenceIndex,
            segmentIndex = segmentIndex,
            timestampMs = timestampMs,
            latitude = latitude,
            longitude = longitude,
            altitudeMeters = altitudeMeters,
            accuracyMeters = accuracyMeters ?: 10f,
            speedMps = speedMps ?: 0f,
            cumulativeDistanceMeters = cumulativeDistanceMeters,
            movingTimeMs = 0L,
            elapsedTimeMs = (timestampMs - runStartedAtMs).coerceAtLeast(0L),
            isMoving = isMoving,
            rollingPaceSecPerKm = null,
        )
    }

    companion object {
        const val FLUSH_INTERVAL_MS: Long = 5_000L
        const val FLUSH_POINT_THRESHOLD: Int = 5
        private const val GOOD_GPS_ACCURACY_METERS: Float = 25.0f
    }
}
