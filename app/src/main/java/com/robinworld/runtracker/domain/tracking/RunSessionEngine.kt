package com.robinworld.runtracker.domain.tracking

import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.domain.audio.AudioCueScheduler
import com.robinworld.runtracker.domain.audio.CueAnnouncement
import com.robinworld.runtracker.domain.audio.CuePhraseFormatter
import com.robinworld.runtracker.domain.audio.CueProgressSnapshot
import com.robinworld.runtracker.domain.audio.RunEventType
import com.robinworld.runtracker.domain.gps.ElevationSmoother
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.gps.GpsFilter
import com.robinworld.runtracker.domain.gps.GpsFilterConfig
import com.robinworld.runtracker.domain.gps.GpsFilterResult
import com.robinworld.runtracker.domain.gps.GpsRejectReason
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.PolylineEncoder
import com.robinworld.runtracker.domain.gps.RawGpsFix
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.domain.metrics.GapCalculator
import com.robinworld.runtracker.domain.metrics.SplitCalculator
import com.robinworld.runtracker.domain.metrics.SplitMetric
import com.robinworld.runtracker.domain.pr.DetectedPr
import com.robinworld.runtracker.domain.pr.PersonalRecordDetector
import com.robinworld.runtracker.domain.training.RtssCalculator
import kotlin.math.max
import kotlin.math.roundToLong

enum class RunSessionState {
    IDLE,
    RECORDING,
    PAUSED,
    AUTO_PAUSED,
    FINISHED,
}

sealed interface SessionCue {
    data class Event(
        val eventType: RunEventType,
        val spokenText: String,
    ) : SessionCue

    data class Progress(
        val announcement: CueAnnouncement,
        val spokenText: String,
    ) : SessionCue
}

data class RunSessionSummary(
    val runId: Long,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val elapsedTimeMs: Long,
    val movingTimeMs: Long,
    val distanceMeters: Double,
    val elevationGainMeters: Double,
    val elevationLossMeters: Double,
    val avgPaceSecPerKm: Double?,
    val ngpSpeedMps: Double?,
    val ngpSecPerKm: Double?,
    val rtss: Double?,
    val encodedPolyline: String,
    val splitsKm: List<SplitMetric>,
    val splitsMile: List<SplitMetric>,
    val personalRecords: List<DetectedPr>,
    val trackPoints: List<FilteredTrackPoint>,
) {
    val allSplits: List<SplitMetric>
        get() = splitsKm + splitsMile

    fun splitsForUnit(unit: DistanceUnit): List<SplitMetric> = when (unit) {
        DistanceUnit.KM -> splitsKm
        DistanceUnit.MILE -> splitsMile
    }
}

data class RunSessionSnapshot(
    val runId: Long = 0L,
    val state: RunSessionState = RunSessionState.IDLE,
    val startedAtMs: Long = 0L,
    val elapsedTimeMs: Long = 0L,
    val movingTimeMs: Long = 0L,
    val distanceMeters: Double = 0.0,
    val currentPaceSecPerKm: Double? = null,
    val avgPaceSecPerKm: Double? = null,
    val elevationGainMeters: Double = 0.0,
    val elevationLossMeters: Double = 0.0,
    val lastPoint: FilteredTrackPoint? = null,
    val routePoints: List<RoutePoint> = emptyList(),
    val trackPointCount: Int = 0,
)

data class SessionUpdateResult(
    val snapshot: RunSessionSnapshot,
    val acceptedPoint: FilteredTrackPoint? = null,
    val rejectReason: GpsRejectReason? = null,
    val cues: List<SessionCue> = emptyList(),
    val summary: RunSessionSummary? = null,
)

/**
 * Pure-Kotlin live run session state machine unifying GPS filtering, elevation smoothing,
 * auto-pause detection, manual pause/resume, audio cue scheduling, and crash recovery.
 * Zero android.* / androidx.* imports; deterministic and side-effect-free.
 */
class RunSessionEngine(
    autoPauseDelayMs: Long = DEFAULT_AUTO_PAUSE_DELAY_MS,
) {
    private val safeAutoPauseDelayMs: Long = autoPauseDelayMs.coerceAtLeast(0L)

    private var settings: UserSettings = UserSettings()
    private var gpsFilter: GpsFilter = GpsFilter(buildGpsConfig(settings))
    private var elevationSmoother: ElevationSmoother = ElevationSmoother()
    private var cueScheduler: AudioCueScheduler = AudioCueScheduler(settings)

    private var runId: Long = 0L
    private var state: RunSessionState = RunSessionState.IDLE
    private var startedAtMs: Long = 0L
    private var lastClockMs: Long = 0L
    private var elapsedTimeMs: Long = 0L
    private var movingTimeMs: Long = 0L
    private var distanceMeters: Double = 0.0
    private var prevGpsFilterMovingTimeMs: Long = 0L

    private var lowSpeedStartMs: Long? = null
    private var lastMovingFixClockMs: Long? = null
    private var lastAutoPauseObservedFix: RawGpsFix? = null
    private var autoPauseOutlierCandidate: RawGpsFix? = null

    private val acceptedPoints = ArrayList<FilteredTrackPoint>()
    private val pendingFlushPoints = ArrayList<FilteredTrackPoint>()
    private val routePoints = ArrayList<RoutePoint>()

    fun state(): RunSessionState = state

    fun lastClockMs(): Long = lastClockMs

    fun currentPoints(): List<FilteredTrackPoint> = acceptedPoints.toList()

    fun peekPendingFlushPoints(): List<FilteredTrackPoint> = pendingFlushPoints.toList()

    fun pendingFlushCount(): Int = pendingFlushPoints.size

    fun markPointsFlushed(upToSequenceIndex: Int) {
        if (pendingFlushPoints.isEmpty()) return
        val iterator = pendingFlushPoints.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().sequenceIndex <= upToSequenceIndex) {
                iterator.remove()
            } else {
                break
            }
        }
    }

    fun reset(): RunSessionSnapshot {
        runId = 0L
        state = RunSessionState.IDLE
        startedAtMs = 0L
        lastClockMs = 0L
        elapsedTimeMs = 0L
        movingTimeMs = 0L
        distanceMeters = 0.0
        prevGpsFilterMovingTimeMs = 0L
        lowSpeedStartMs = null
        lastMovingFixClockMs = null
        lastAutoPauseObservedFix = null
        autoPauseOutlierCandidate = null
        acceptedPoints.clear()
        pendingFlushPoints.clear()
        routePoints.clear()
        gpsFilter = GpsFilter(buildGpsConfig(settings))
        elevationSmoother.reset()
        cueScheduler = AudioCueScheduler(settings)
        return snapshot()
    }

    fun start(
        runId: Long,
        startedAtMs: Long,
        settings: UserSettings,
    ): SessionUpdateResult {
        val cleanSettings = UserSettingsMapper.sanitize(settings)
        val safeStartedAtMs = startedAtMs.coerceAtLeast(0L)

        this.settings = cleanSettings
        this.runId = runId.coerceAtLeast(0L)
        this.state = RunSessionState.RECORDING
        this.startedAtMs = safeStartedAtMs
        this.lastClockMs = safeStartedAtMs
        this.elapsedTimeMs = 0L
        this.movingTimeMs = 0L
        this.distanceMeters = 0.0
        this.prevGpsFilterMovingTimeMs = 0L
        this.lowSpeedStartMs = null
        this.lastMovingFixClockMs = null
        this.lastAutoPauseObservedFix = null
        this.autoPauseOutlierCandidate = null

        this.acceptedPoints.clear()
        this.pendingFlushPoints.clear()
        this.routePoints.clear()

        this.gpsFilter = GpsFilter(buildGpsConfig(cleanSettings))
        this.elevationSmoother.reset()
        this.cueScheduler = AudioCueScheduler(cleanSettings)

        val cues = ArrayList<SessionCue>(1)
        emitEventCue(RunEventType.START, cues)
        return SessionUpdateResult(snapshot = snapshot(), cues = cues)
    }

    fun restoreFromCrash(
        runId: Long,
        startedAtMs: Long,
        initialElapsedMs: Long,
        initialMovingMs: Long,
        existingPoints: List<FilteredTrackPoint>,
        wasPaused: Boolean,
        settings: UserSettings,
        nowMs: Long? = null,
    ): SessionUpdateResult {
        val cleanSettings = UserSettingsMapper.sanitize(settings)
        val safeStartedAtMs = startedAtMs.coerceAtLeast(0L)
        val safeElapsedMs = initialElapsedMs.coerceAtLeast(0L)

        val validSorted = existingPoints
            .asSequence()
            .filter {
                GeoMath.isValidCoordinate(it.latitude, it.longitude) &&
                    it.timestampMs >= 0L &&
                    it.cumulativeDistanceMeters.isFinite() &&
                    it.cumulativeDistanceMeters >= 0.0
            }
            .sortedWith(compareBy<FilteredTrackPoint> { it.sequenceIndex }.thenBy { it.timestampMs })
            .toList()

        val lastRawPointTs = validSorted.lastOrNull()?.timestampMs ?: safeStartedAtMs
        val maxRawElapsed = validSorted.maxOfOrNull { it.elapsedTimeMs.coerceAtLeast(0L) } ?: 0L
        val effectiveElapsedMs = maxOf(
            safeElapsedMs,
            (lastRawPointTs - safeStartedAtMs).coerceAtLeast(0L),
            maxRawElapsed,
        )
        val safeMovingMs = initialMovingMs.coerceIn(0L, effectiveElapsedMs)

        val cleanExisting = normalizeRestoredPoints(
            points = validSorted,
            startedAtMs = safeStartedAtMs,
            initialMovingMs = safeMovingMs,
        )

        this.settings = cleanSettings
        this.runId = runId.coerceAtLeast(0L)
        this.state = if (wasPaused) RunSessionState.PAUSED else RunSessionState.RECORDING
        this.startedAtMs = safeStartedAtMs

        val lastPointTs = cleanExisting.lastOrNull()?.timestampMs ?: safeStartedAtMs
        this.elapsedTimeMs = maxOf(effectiveElapsedMs, cleanExisting.lastOrNull()?.elapsedTimeMs ?: 0L)
        this.movingTimeMs = maxOf(safeMovingMs, cleanExisting.lastOrNull()?.movingTimeMs ?: 0L)
            .coerceIn(0L, this.elapsedTimeMs)
        val preCrashLastClockMs = maxOf(safeStartedAtMs + this.elapsedTimeMs, lastPointTs)
        if (nowMs != null) {
            val safeNow = max(nowMs, preCrashLastClockMs)
            this.elapsedTimeMs += (safeNow - preCrashLastClockMs).coerceAtLeast(0L)
            this.lastClockMs = safeNow
        } else {
            this.lastClockMs = preCrashLastClockMs
        }
        this.distanceMeters = cleanExisting.lastOrNull()?.cumulativeDistanceMeters ?: 0.0
        this.lowSpeedStartMs = null
        this.lastMovingFixClockMs = if (!wasPaused && cleanExisting.isNotEmpty()) this.lastClockMs else null
        this.lastAutoPauseObservedFix = null
        this.autoPauseOutlierCandidate = null

        this.acceptedPoints.clear()
        this.acceptedPoints.addAll(cleanExisting)
        this.pendingFlushPoints.clear()
        this.routePoints.clear()
        for (pt in cleanExisting) {
            appendRoutePointIfDistinct(RoutePoint(pt.latitude, pt.longitude, pt.segmentIndex))
        }

        this.gpsFilter = GpsFilter(buildGpsConfig(cleanSettings)).apply {
            restoreFromPoints(
                points = cleanExisting,
                initialMovingTimeMs = this@RunSessionEngine.movingTimeMs,
                paused = wasPaused,
                breakSegment = true,
            )
        }
        this.prevGpsFilterMovingTimeMs = this.gpsFilter.currentMovingTimeMs()

        this.elevationSmoother.restoreFromSamples(cleanExisting.map { it.altitudeMeters })

        this.cueScheduler = AudioCueScheduler(cleanSettings).apply {
            restore(
                distanceMeters = this@RunSessionEngine.distanceMeters,
                movingTimeMs = this@RunSessionEngine.movingTimeMs,
                newSettings = cleanSettings,
            )
        }

        return SessionUpdateResult(snapshot = snapshot())
    }

    fun onLocationFix(
        fix: RawGpsFix,
        nowMs: Long,
    ): SessionUpdateResult {
        if (state == RunSessionState.IDLE || state == RunSessionState.FINISHED) {
            return SessionUpdateResult(snapshot = snapshot())
        }

        val safeNow = max(nowMs, lastClockMs)
        val dtClock = (safeNow - lastClockMs).coerceAtLeast(0L)
        elapsedTimeMs += dtClock
        lastClockMs = safeNow

        if (fix.timestampMs < startedAtMs) {
            if (state == RunSessionState.RECORDING) {
                movingTimeMs += dtClock
            }
            return SessionUpdateResult(
                snapshot = snapshot(),
                rejectReason = GpsRejectReason.NON_MONOTONIC_TIMESTAMP,
            )
        }

        if (state == RunSessionState.PAUSED) {
            val pausedResult = gpsFilter.process(fix)
            val reason = (pausedResult as? GpsFilterResult.Rejected)?.reason ?: GpsRejectReason.PAUSED
            return SessionUpdateResult(snapshot = snapshot(), rejectReason = reason)
        }

        val cues = ArrayList<SessionCue>(2)
        val result: GpsFilterResult

        if (state == RunSessionState.AUTO_PAUSED) {
            val autoResumeOutcome = evaluateFixWhileAutoPaused(fix)
            if (autoResumeOutcome is GpsFilterResult.Rejected) {
                return SessionUpdateResult(
                    snapshot = snapshot(),
                    rejectReason = autoResumeOutcome.reason,
                )
            }
            result = autoResumeOutcome
            state = RunSessionState.RECORDING
            lowSpeedStartMs = null
            autoPauseOutlierCandidate = null
            lastAutoPauseObservedFix = null
            lastMovingFixClockMs = safeNow
            prevGpsFilterMovingTimeMs = gpsFilter.currentMovingTimeMs()
            emitEventCue(RunEventType.AUTO_RESUME, cues)
        } else {
            result = gpsFilter.process(fix)
            if (result is GpsFilterResult.Rejected) {
                movingTimeMs += dtClock
                return SessionUpdateResult(
                    snapshot = snapshot(),
                    rejectReason = result.reason,
                )
            }

            val rawFiltered = (result as GpsFilterResult.Accepted).point
            prevGpsFilterMovingTimeMs = gpsFilter.currentMovingTimeMs()

            if (settings.autoPauseEnabled && !rawFiltered.isMoving) {
                val slowStart = lowSpeedStartMs ?: safeNow
                lowSpeedStartMs = slowStart
                if (safeNow - slowStart >= safeAutoPauseDelayMs) {
                    state = RunSessionState.AUTO_PAUSED
                    gpsFilter.onPause()
                    lastAutoPauseObservedFix = fix
                    emitEventCue(RunEventType.AUTO_PAUSE, cues)
                } else {
                    movingTimeMs += dtClock
                }
            } else {
                lowSpeedStartMs = null
                lastAutoPauseObservedFix = null
                lastMovingFixClockMs = safeNow
                movingTimeMs += dtClock
            }
        }

        val rawFiltered = (result as GpsFilterResult.Accepted).point
        val elevSnapshot = elevationSmoother.addSample(rawFiltered.altitudeMeters)
        val finalPoint = rawFiltered.copy(
            altitudeMeters = elevSnapshot.smoothedAltitudeMeters,
            movingTimeMs = movingTimeMs,
            elapsedTimeMs = elapsedTimeMs,
        )

        distanceMeters = finalPoint.cumulativeDistanceMeters
        acceptedPoints.add(finalPoint)
        pendingFlushPoints.add(finalPoint)
        appendRoutePointIfDistinct(RoutePoint(finalPoint.latitude, finalPoint.longitude, finalPoint.segmentIndex))

        cueScheduler.onTrackPoint(
            point = finalPoint,
            elevationGainMeters = elevSnapshot.elevationGainMeters,
        )?.let { announcement ->
            emitProgressCue(announcement, cues)
        }

        return SessionUpdateResult(
            snapshot = snapshot(),
            acceptedPoint = finalPoint,
            cues = cues,
        )
    }

    fun onTick(nowMs: Long): SessionUpdateResult {
        if (state == RunSessionState.IDLE || state == RunSessionState.FINISHED) {
            return SessionUpdateResult(snapshot = snapshot())
        }

        val safeNow = max(nowMs, lastClockMs)
        val dt = (safeNow - lastClockMs).coerceAtLeast(0L)
        elapsedTimeMs += dt
        lastClockMs = safeNow

        val cues = ArrayList<SessionCue>(1)
        if (state == RunSessionState.RECORDING) {
            val idleAnchorMs = lowSpeedStartMs ?: lastMovingFixClockMs
            if (settings.autoPauseEnabled &&
                idleAnchorMs != null &&
                (safeNow - idleAnchorMs) >= safeAutoPauseDelayMs
            ) {
                state = RunSessionState.AUTO_PAUSED
                gpsFilter.onPause()
                lastAutoPauseObservedFix = null
                emitEventCue(RunEventType.AUTO_PAUSE, cues)
            } else {
                movingTimeMs += dt
                val snap = snapshot()
                cueScheduler.onProgress(
                    CueProgressSnapshot(
                        cumulativeDistanceMeters = distanceMeters,
                        movingTimeMs = movingTimeMs,
                        currentPaceSecPerKm = snap.currentPaceSecPerKm,
                        elevationGainMeters = elevationSmoother.snapshot().elevationGainMeters,
                        isMoving = true,
                    ),
                )?.let { announcement ->
                    emitProgressCue(announcement, cues)
                }
            }
        }

        return SessionUpdateResult(
            snapshot = snapshot(),
            cues = cues,
        )
    }

    fun pause(nowMs: Long): SessionUpdateResult {
        if (state != RunSessionState.RECORDING && state != RunSessionState.AUTO_PAUSED) {
            return SessionUpdateResult(snapshot = snapshot())
        }

        val safeNow = max(nowMs, lastClockMs)
        val dt = (safeNow - lastClockMs).coerceAtLeast(0L)
        elapsedTimeMs += dt
        if (state == RunSessionState.RECORDING) {
            movingTimeMs += dt
        }
        lastClockMs = safeNow

        lowSpeedStartMs = null
        lastAutoPauseObservedFix = null
        autoPauseOutlierCandidate = null
        state = RunSessionState.PAUSED
        gpsFilter.onPause()

        val cues = ArrayList<SessionCue>(1)
        emitEventCue(RunEventType.PAUSE, cues)
        return SessionUpdateResult(snapshot = snapshot(), cues = cues)
    }

    fun resume(nowMs: Long): SessionUpdateResult {
        if (state != RunSessionState.PAUSED) {
            return SessionUpdateResult(snapshot = snapshot())
        }

        val safeNow = max(nowMs, lastClockMs)
        elapsedTimeMs += (safeNow - lastClockMs).coerceAtLeast(0L)
        lastClockMs = safeNow

        lowSpeedStartMs = null
        lastAutoPauseObservedFix = null
        autoPauseOutlierCandidate = null
        lastMovingFixClockMs = safeNow
        state = RunSessionState.RECORDING
        gpsFilter.onResume()

        val cues = ArrayList<SessionCue>(1)
        emitEventCue(RunEventType.RESUME, cues)
        return SessionUpdateResult(snapshot = snapshot(), cues = cues)
    }

    fun finish(nowMs: Long): SessionUpdateResult {
        if (state != RunSessionState.RECORDING &&
            state != RunSessionState.PAUSED &&
            state != RunSessionState.AUTO_PAUSED
        ) {
            return SessionUpdateResult(snapshot = snapshot())
        }

        val safeNow = max(nowMs, lastClockMs)
        val dt = (safeNow - lastClockMs).coerceAtLeast(0L)
        elapsedTimeMs += dt
        if (state == RunSessionState.RECORDING) {
            movingTimeMs += dt
        }
        lastClockMs = safeNow
        lowSpeedStartMs = null
        lastAutoPauseObservedFix = null
        autoPauseOutlierCandidate = null
        state = RunSessionState.FINISHED

        val cues = ArrayList<SessionCue>(1)
        emitEventCue(RunEventType.FINISH, cues)

        val pointsCopy = acceptedPoints.toList()
        val elev = elevationSmoother.snapshot()
        val avgPace = computeAvgPaceSecPerKm(distanceMeters, movingTimeMs)
        val ngp = GapCalculator.computeNgp(pointsCopy)
        val rtss = ngp.ngpSpeedMps?.let { ngpSpeed ->
            val value = RtssCalculator.calculate(
                movingTimeMs = movingTimeMs,
                ngpSpeedMps = ngpSpeed,
                thresholdPaceSecPerKm = settings.thresholdPaceSecPerKm,
            )
            if (value.isFinite() && value > 0.0) value else null
        }
        val encodedPolyline = PolylineEncoder.encode(
            pointsCopy.map { LatLon(it.latitude, it.longitude) },
        )
        val splitsKm = SplitCalculator.calculateSplits(pointsCopy, DistanceUnit.KM)
        val splitsMile = SplitCalculator.calculateSplits(pointsCopy, DistanceUnit.MILE)
        val prs = PersonalRecordDetector.detect(pointsCopy)

        val summary = RunSessionSummary(
            runId = runId,
            startedAtMs = startedAtMs,
            endedAtMs = safeNow,
            elapsedTimeMs = elapsedTimeMs,
            movingTimeMs = movingTimeMs,
            distanceMeters = distanceMeters,
            elevationGainMeters = elev.elevationGainMeters,
            elevationLossMeters = elev.elevationLossMeters,
            avgPaceSecPerKm = avgPace,
            ngpSpeedMps = ngp.ngpSpeedMps,
            ngpSecPerKm = ngp.ngpSecPerKm,
            rtss = rtss,
            encodedPolyline = encodedPolyline,
            splitsKm = splitsKm,
            splitsMile = splitsMile,
            personalRecords = prs,
            trackPoints = pointsCopy,
        )

        return SessionUpdateResult(
            snapshot = snapshot(),
            cues = cues,
            summary = summary,
        )
    }

    fun updateSettings(newSettings: UserSettings): SessionUpdateResult {
        val clean = UserSettingsMapper.sanitize(newSettings)
        settings = clean
        gpsFilter.updateConfig(buildGpsConfig(clean))
        cueScheduler.updateSettings(clean)

        val cues = ArrayList<SessionCue>(1)
        if (!clean.autoPauseEnabled) {
            lowSpeedStartMs = null
            lastAutoPauseObservedFix = null
            autoPauseOutlierCandidate = null
            if (state == RunSessionState.AUTO_PAUSED) {
                state = RunSessionState.RECORDING
                lastMovingFixClockMs = lastClockMs
                gpsFilter.onResume()
                emitEventCue(RunEventType.AUTO_RESUME, cues)
            }
        }
        return SessionUpdateResult(snapshot = snapshot(), cues = cues)
    }

    fun snapshot(): RunSessionSnapshot {
        val elev = elevationSmoother.snapshot()
        val last = acceptedPoints.lastOrNull()
        val avgPace = computeAvgPaceSecPerKm(distanceMeters, movingTimeMs)
        val currentPace = if (state == RunSessionState.RECORDING && last != null && last.isMoving) {
            last.rollingPaceSecPerKm ?: run {
                val speed = last.speedMps.toDouble()
                if (speed.isFinite() && speed >= settings.autoPauseSpeedThresholdMps.coerceAtLeast(0.5f)) {
                    GeoMath.METERS_PER_KM / speed
                } else {
                    null
                }
            }
        } else {
            null
        }

        return RunSessionSnapshot(
            runId = runId,
            state = state,
            startedAtMs = startedAtMs,
            elapsedTimeMs = elapsedTimeMs,
            movingTimeMs = movingTimeMs,
            distanceMeters = distanceMeters,
            currentPaceSecPerKm = currentPace,
            avgPaceSecPerKm = avgPace,
            elevationGainMeters = elev.elevationGainMeters,
            elevationLossMeters = elev.elevationLossMeters,
            lastPoint = last,
            routePoints = routePoints.toList(),
            trackPointCount = acceptedPoints.size,
        )
    }

    private fun evaluateFixWhileAutoPaused(fix: RawGpsFix): GpsFilterResult {
        if (!GeoMath.isValidCoordinate(fix.latitude, fix.longitude)) {
            return GpsFilterResult.Rejected(GpsRejectReason.INVALID_COORDINATE)
        }
        if (fix.timestampMs < 0L) {
            return GpsFilterResult.Rejected(GpsRejectReason.INVALID_TIMESTAMP)
        }
        val accuracy = fix.accuracyMeters
        if (accuracy == null || !accuracy.isFinite() || accuracy <= 0f) {
            return GpsFilterResult.Rejected(GpsRejectReason.NON_FINITE_OR_INVALID_ACCURACY)
        }
        if (accuracy > DEFAULT_MAX_ACCURACY_METERS) {
            return GpsFilterResult.Rejected(GpsRejectReason.POOR_ACCURACY)
        }
        val lastGpsTs = gpsFilter.lastTimestampMs()
        if (lastGpsTs != null && fix.timestampMs <= lastGpsTs) {
            return GpsFilterResult.Rejected(GpsRejectReason.NON_MONOTONIC_TIMESTAMP)
        }

        val anchor = gpsFilter.lastAnchor()
        if (anchor == null || lastGpsTs == null) {
            gpsFilter.onResume()
            return gpsFilter.process(fix)
        }

        val distFromAnchor = GeoMath.haversineDistanceMeters(
            anchor.latitude,
            anchor.longitude,
            fix.latitude,
            fix.longitude,
        )
        val dtAnchorSec = (fix.timestampMs - lastGpsTs) / 1000.0
        val impliedFromAnchor = if (dtAnchorSec > 0.0) distFromAnchor / dtAnchorSec else 0.0
        if (!impliedFromAnchor.isFinite() || impliedFromAnchor > DEFAULT_MAX_SPEED_MPS) {
            return tryRecoverWalkAwayDuringAutoPause(fix)
                ?: GpsFilterResult.Rejected(GpsRejectReason.IMPOSSIBLE_SPEED)
        }

        autoPauseOutlierCandidate = null

        val cleanReportedSpeed = fix.reportedSpeedMps?.takeIf { it.isFinite() && it >= 0f }
        val jitterThreshold = max(DEFAULT_MIN_JITTER_METERS, accuracy.toDouble() * DEFAULT_JITTER_ACCURACY_FACTOR)
        val threshold = settings.autoPauseSpeedThresholdMps.toDouble()
        val prevObs = lastAutoPauseObservedFix
        val stepSpeed = if (prevObs != null && fix.timestampMs > prevObs.timestampMs) {
            val stepDtSec = (fix.timestampMs - prevObs.timestampMs) / 1000.0
            GeoMath.haversineDistanceMeters(
                prevObs.latitude,
                prevObs.longitude,
                fix.latitude,
                fix.longitude,
            ) / stepDtSec
        } else {
            impliedFromAnchor
        }

        val shouldResume = if (cleanReportedSpeed != null) {
            cleanReportedSpeed.toDouble() >= threshold &&
                (distFromAnchor >= jitterThreshold || stepSpeed >= threshold)
        } else {
            distFromAnchor >= jitterThreshold &&
                stepSpeed.isFinite() &&
                stepSpeed >= threshold &&
                stepSpeed <= DEFAULT_MAX_SPEED_MPS
        }

        if (!shouldResume) {
            lastAutoPauseObservedFix = fix
            return GpsFilterResult.Rejected(GpsRejectReason.PAUSED)
        }

        gpsFilter.onResume()
        val processed = gpsFilter.process(fix)
        if (processed !is GpsFilterResult.Accepted) {
            gpsFilter.onPause()
        }
        return processed
    }

    private fun tryRecoverWalkAwayDuringAutoPause(fix: RawGpsFix): GpsFilterResult? {
        val accuracy = fix.accuracyMeters
        if (!GeoMath.isValidCoordinate(fix.latitude, fix.longitude) ||
            fix.timestampMs < 0L ||
            accuracy == null ||
            !accuracy.isFinite() ||
            accuracy <= 0f ||
            accuracy > DEFAULT_MAX_ACCURACY_METERS
        ) {
            return null
        }

        val prevCandidate = autoPauseOutlierCandidate
        if (prevCandidate == null) {
            autoPauseOutlierCandidate = fix
            return null
        }

        val dtSec = (fix.timestampMs - prevCandidate.timestampMs) / 1000.0
        if (dtSec <= 0.0) return null
        val dist = GeoMath.haversineDistanceMeters(
            prevCandidate.latitude,
            prevCandidate.longitude,
            fix.latitude,
            fix.longitude,
        )
        val speed = dist / dtSec
        if (speed.isFinite() &&
            speed <= DEFAULT_MAX_SPEED_MPS &&
            speed >= settings.autoPauseSpeedThresholdMps
        ) {
            autoPauseOutlierCandidate = null
            gpsFilter.onPause()
            gpsFilter.onResume()
            val processed = gpsFilter.process(fix)
            if (processed !is GpsFilterResult.Accepted) {
                gpsFilter.onPause()
                return null
            }
            return processed
        }

        autoPauseOutlierCandidate = fix
        return null
    }

    private fun appendRoutePointIfDistinct(point: RoutePoint) {
        val last = routePoints.lastOrNull()
        if (last == null ||
            last.segmentIndex != point.segmentIndex ||
            last.latitude != point.latitude ||
            last.longitude != point.longitude
        ) {
            routePoints.add(point)
        }
    }

    private fun emitEventCue(eventType: RunEventType, out: MutableList<SessionCue>) {
        cueScheduler.onRunEvent(eventType)?.let { event ->
            val spoken = CuePhraseFormatter.formatRunEvent(event, settings)
            if (spoken.isNotBlank()) {
                out.add(SessionCue.Event(eventType = event, spokenText = spoken))
            }
        }
    }

    private fun emitProgressCue(announcement: CueAnnouncement, out: MutableList<SessionCue>) {
        val spoken = CuePhraseFormatter.format(announcement, settings)
        if (spoken.isNotBlank()) {
            out.add(SessionCue.Progress(announcement = announcement, spokenText = spoken))
        }
    }

    private fun computeAvgPaceSecPerKm(distanceMeters: Double, movingTimeMs: Long): Double? {
        if (!distanceMeters.isFinite() || distanceMeters <= 0.5 || movingTimeMs <= 0L) {
            return null
        }
        val pace = (movingTimeMs / 1000.0) / (distanceMeters / GeoMath.METERS_PER_KM)
        return if (pace.isFinite() && pace > 0.0) pace else null
    }

    private fun normalizeRestoredPoints(
        points: List<FilteredTrackPoint>,
        startedAtMs: Long,
        initialMovingMs: Long,
    ): List<FilteredTrackPoint> {
        val sorted = points
            .asSequence()
            .filter {
                GeoMath.isValidCoordinate(it.latitude, it.longitude) &&
                    it.timestampMs >= 0L &&
                    it.cumulativeDistanceMeters.isFinite() &&
                    it.cumulativeDistanceMeters >= 0.0
            }
            .sortedWith(compareBy<FilteredTrackPoint> { it.sequenceIndex }.thenBy { it.timestampMs })
            .toList()
        if (sorted.isEmpty()) return emptyList()

        val hasExplicitMovingTime = sorted.any { it.movingTimeMs > 0L }
        if (hasExplicitMovingTime) {
            var maxMoving = 0L
            return sorted.map { pt ->
                val cleanElapsed = max(pt.elapsedTimeMs, (pt.timestampMs - startedAtMs).coerceAtLeast(0L))
                val cleanMoving = max(maxMoving, pt.movingTimeMs.coerceAtLeast(0L)).coerceAtMost(cleanElapsed)
                maxMoving = cleanMoving
                pt.copy(movingTimeMs = cleanMoving, elapsedTimeMs = cleanElapsed)
            }
        }

        // Synthesize proportional monotonic movingTimeMs from TrackPointEntity timestamps
        val rawDeltas = LongArray(sorted.size)
        var rawMovingSum = 0L
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val curr = sorted[i]
            val delta = if (curr.segmentIndex == prev.segmentIndex && curr.isMoving) {
                (curr.timestampMs - prev.timestampMs).coerceAtLeast(0L)
            } else {
                0L
            }
            rawDeltas[i] = delta
            rawMovingSum += delta
        }

        val targetMovingSum = if (initialMovingMs > 0L) initialMovingMs else rawMovingSum
        var cumulativeMoving = 0L
        var accRaw = 0L
        return sorted.mapIndexed { idx, pt ->
            val cleanElapsed = (pt.timestampMs - startedAtMs).coerceAtLeast(0L)
            if (idx > 0 && rawMovingSum > 0L && targetMovingSum > 0L) {
                accRaw += rawDeltas[idx]
                cumulativeMoving = ((accRaw.toDouble() / rawMovingSum.toDouble()) * targetMovingSum)
                    .roundToLong()
                    .coerceIn(cumulativeMoving, targetMovingSum)
            }
            val clampedMoving = cumulativeMoving.coerceAtMost(cleanElapsed)
            cumulativeMoving = clampedMoving
            pt.copy(
                movingTimeMs = clampedMoving,
                elapsedTimeMs = cleanElapsed,
            )
        }
    }

    private fun buildGpsConfig(settings: UserSettings): GpsFilterConfig {
        return GpsFilterConfig(
            maxAccuracyMeters = DEFAULT_MAX_ACCURACY_METERS,
            maxSpeedMps = DEFAULT_MAX_SPEED_MPS,
            autoPauseEnabled = settings.autoPauseEnabled,
            autoPauseSpeedThresholdMps = settings.autoPauseSpeedThresholdMps,
        )
    }

    companion object {
        const val DEFAULT_AUTO_PAUSE_DELAY_MS: Long = 5_000L
        private const val DEFAULT_MAX_ACCURACY_METERS: Float = 25.0f
        private const val DEFAULT_MAX_SPEED_MPS: Double = 12.0
        private const val DEFAULT_MIN_JITTER_METERS: Double = 3.0
        private const val DEFAULT_JITTER_ACCURACY_FACTOR: Double = 0.5
    }
}
