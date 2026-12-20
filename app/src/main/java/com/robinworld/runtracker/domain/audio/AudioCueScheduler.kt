package com.robinworld.runtracker.domain.audio

import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import com.robinworld.runtracker.domain.gps.GeoMath
import kotlin.math.floor
import kotlin.math.roundToLong

enum class RunEventType {
    START,
    PAUSE,
    RESUME,
    AUTO_PAUSE,
    AUTO_RESUME,
    FINISH,
}

data class CueProgressSnapshot(
    val cumulativeDistanceMeters: Double,
    val movingTimeMs: Long,
    val currentPaceSecPerKm: Double? = null,
    val elevationGainMeters: Double = 0.0,
    val isMoving: Boolean = true,
)

data class CueAnnouncement(
    val triggerMode: CueTriggerMode,
    val distanceMeters: Double,
    val durationMs: Long,
    val intervalPaceSecPerKm: Double?,
    val avgPaceSecPerKm: Double?,
    val currentPaceSecPerKm: Double?,
    val elevationGainMeters: Double,
)

class AudioCueScheduler(
    initialSettings: UserSettings = UserSettings(),
) {
    private data class TimeDistanceSample(
        val movingTimeMs: Long,
        val distanceMeters: Double,
    )

    private var settings: UserSettings = UserSettingsMapper.sanitize(initialSettings)

    private var latestDistanceMeters: Double = 0.0
    private var latestMovingTimeMs: Long = 0L

    private var prevDistanceMeters: Double = 0.0
    private var prevMovingTimeMs: Long = 0L

    private var nextDistanceTriggerMeters: Double =
        nextDistanceMilestoneAfter(
            distanceMeters = 0.0,
            intervalMeters = settings.cueDistanceIntervalMeters.toDouble(),
            warmupRampEnabled = settings.cueWarmupRampEnabled,
        )
    private var lastDistanceBoundaryMeters: Double = 0.0
    private var lastDistanceBoundaryMovingTimeMs: Long = 0L

    private var nextTimeTriggerMovingTimeMs: Long? =
        settings.cueTimeIntervalSeconds * 1000L

    private val timeSamples = ArrayDeque<TimeDistanceSample>().apply {
        addLast(TimeDistanceSample(0L, 0.0))
    }

    fun restore(
        distanceMeters: Double,
        movingTimeMs: Long,
        newSettings: UserSettings,
    ) {
        val clean = UserSettingsMapper.sanitize(newSettings)
        settings = clean

        val safeDist = if (distanceMeters.isFinite() && distanceMeters >= 0.0) distanceMeters else 0.0
        val safeMovingMs = movingTimeMs.coerceAtLeast(0L)
        latestDistanceMeters = safeDist
        latestMovingTimeMs = safeMovingMs
        prevDistanceMeters = safeDist
        prevMovingTimeMs = safeMovingMs

        val distInterval = clean.cueDistanceIntervalMeters.toDouble()
        nextDistanceTriggerMeters = nextDistanceMilestoneAfter(
            distanceMeters = safeDist,
            intervalMeters = distInterval,
            warmupRampEnabled = clean.cueWarmupRampEnabled,
        )
        val rawBoundaryMeters = previousDistanceMilestoneAtOrBefore(
            distanceMeters = safeDist,
            intervalMeters = distInterval,
            warmupRampEnabled = clean.cueWarmupRampEnabled,
        )
        lastDistanceBoundaryMeters = if (rawBoundaryMeters.isFinite()) rawBoundaryMeters else safeDist
        lastDistanceBoundaryMovingTimeMs = if (safeDist > 0.0 && lastDistanceBoundaryMeters > 0.0) {
            ((lastDistanceBoundaryMeters / safeDist) * safeMovingMs)
                .roundToLong()
                .coerceIn(0L, safeMovingMs)
        } else {
            0L
        }

        val timeIntervalMs = clean.cueTimeIntervalSeconds * 1000L
        nextTimeTriggerMovingTimeMs = computeNextTimeTrigger(safeMovingMs, timeIntervalMs)

        timeSamples.clear()
        timeSamples.addLast(TimeDistanceSample(0L, 0.0))
        if (safeMovingMs > 0L) {
            timeSamples.addLast(TimeDistanceSample(safeMovingMs, safeDist))
        }
        trimOldTimeSamples(safeMovingMs)
    }

    fun updateSettings(newSettings: UserSettings) {
        val old = settings
        val clean = UserSettingsMapper.sanitize(newSettings)
        settings = clean

        val reenabled = !old.audioCuesEnabled && clean.audioCuesEnabled
        val switchedToDistance =
            old.cueTriggerMode != CueTriggerMode.DISTANCE &&
                clean.cueTriggerMode == CueTriggerMode.DISTANCE
        val distanceIntervalChanged =
            old.cueDistanceIntervalMeters != clean.cueDistanceIntervalMeters
        val warmupRampChanged =
            old.cueWarmupRampEnabled != clean.cueWarmupRampEnabled

        if (reenabled || switchedToDistance || distanceIntervalChanged || warmupRampChanged) {
            val interval = clean.cueDistanceIntervalMeters.toDouble()
            nextDistanceTriggerMeters = nextDistanceMilestoneAfter(
                distanceMeters = latestDistanceMeters,
                intervalMeters = interval,
                warmupRampEnabled = clean.cueWarmupRampEnabled,
            )
            lastDistanceBoundaryMeters = latestDistanceMeters
            lastDistanceBoundaryMovingTimeMs = latestMovingTimeMs
        }

        val switchedToTime =
            old.cueTriggerMode != CueTriggerMode.TIME &&
                clean.cueTriggerMode == CueTriggerMode.TIME
        val timeIntervalChanged =
            old.cueTimeIntervalSeconds != clean.cueTimeIntervalSeconds

        if (reenabled || switchedToTime || timeIntervalChanged) {
            val intervalMs = clean.cueTimeIntervalSeconds * 1000L
            nextTimeTriggerMovingTimeMs = computeNextTimeTrigger(latestMovingTimeMs, intervalMs)
        }
    }

    fun onTrackPoint(
        point: FilteredTrackPoint,
        elevationGainMeters: Double = 0.0,
    ): CueAnnouncement? {
        return onProgress(
            CueProgressSnapshot(
                cumulativeDistanceMeters = point.cumulativeDistanceMeters,
                movingTimeMs = point.movingTimeMs,
                currentPaceSecPerKm = point.rollingPaceSecPerKm,
                elevationGainMeters = elevationGainMeters,
                isMoving = point.isMoving,
            ),
        )
    }

    fun onProgress(snapshot: CueProgressSnapshot): CueAnnouncement? {
        val dist = snapshot.cumulativeDistanceMeters
        val movingMs = snapshot.movingTimeMs
        if (!dist.isFinite() || dist < 0.0 || movingMs < 0L) {
            return null
        }
        // Fail closed on non-monotonic distance or moving time
        if (dist < latestDistanceMeters || movingMs < latestMovingTimeMs) {
            return null
        }

        val prevDist = latestDistanceMeters
        val prevTime = latestMovingTimeMs
        prevDistanceMeters = prevDist
        prevMovingTimeMs = prevTime
        latestDistanceMeters = dist
        latestMovingTimeMs = movingMs

        if (movingMs > timeSamples.last().movingTimeMs) {
            timeSamples.addLast(TimeDistanceSample(movingMs, dist))
        }
        trimOldTimeSamples(movingMs)

        if (!settings.audioCuesEnabled || settings.cueTriggerMode == CueTriggerMode.OFF) {
            return null
        }

        val cleanCurrentPace = snapshot.currentPaceSecPerKm?.takeIf { it.isFinite() && it > 0.0 }
        val cleanElevationGain =
            if (snapshot.elevationGainMeters.isFinite() && snapshot.elevationGainMeters >= 0.0) {
                snapshot.elevationGainMeters
            } else {
                0.0
            }

        return when (settings.cueTriggerMode) {
            CueTriggerMode.DISTANCE -> handleDistanceMode(
                dist = dist,
                movingMs = movingMs,
                prevDist = prevDist,
                prevTime = prevTime,
                currentPace = cleanCurrentPace,
                elevationGain = cleanElevationGain,
            )
            CueTriggerMode.TIME -> handleTimeMode(
                isMoving = snapshot.isMoving,
                dist = dist,
                movingMs = movingMs,
                currentPace = cleanCurrentPace,
                elevationGain = cleanElevationGain,
            )
            CueTriggerMode.OFF -> null
        }
    }

    fun onRunEvent(event: RunEventType): RunEventType? {
        if (!settings.audioCuesEnabled || !settings.cueSpeakRunEvents) return null
        return event
    }

    private fun handleDistanceMode(
        dist: Double,
        movingMs: Long,
        prevDist: Double,
        prevTime: Long,
        currentPace: Double?,
        elevationGain: Double,
    ): CueAnnouncement? {
        if (dist < nextDistanceTriggerMeters) return null

        val intervalMeters = settings.cueDistanceIntervalMeters.toDouble()
        val rawTriggeredTarget = previousDistanceMilestoneAtOrBefore(
            distanceMeters = dist,
            intervalMeters = intervalMeters,
            warmupRampEnabled = settings.cueWarmupRampEnabled,
        )
        val triggeredTargetMeters = if (rawTriggeredTarget.isFinite()) rawTriggeredTarget else dist
        nextDistanceTriggerMeters = nextDistanceMilestoneAfter(
            distanceMeters = dist,
            intervalMeters = intervalMeters,
            warmupRampEnabled = settings.cueWarmupRampEnabled,
        )

        val stepDist = dist - prevDist
        val crossedMovingTimeMs = if (stepDist > 1e-9) {
            val fraction = ((triggeredTargetMeters - prevDist) / stepDist).coerceIn(0.0, 1.0)
            prevTime + (fraction * (movingMs - prevTime)).roundToLong()
        } else {
            movingMs
        }

        val intervalDistance = (triggeredTargetMeters - lastDistanceBoundaryMeters).coerceAtLeast(0.0)
        val intervalDurationMs =
            (crossedMovingTimeMs - lastDistanceBoundaryMovingTimeMs).coerceAtLeast(0L)

        lastDistanceBoundaryMeters = triggeredTargetMeters
        lastDistanceBoundaryMovingTimeMs = crossedMovingTimeMs

        val intervalPaceSecPerKm = computePaceSecPerKm(intervalDistance, intervalDurationMs)
        val avgPaceSecPerKm = computePaceSecPerKm(dist, movingMs)

        return CueAnnouncement(
            triggerMode = CueTriggerMode.DISTANCE,
            distanceMeters = dist,
            durationMs = movingMs,
            intervalPaceSecPerKm = intervalPaceSecPerKm,
            avgPaceSecPerKm = avgPaceSecPerKm,
            currentPaceSecPerKm = currentPace,
            elevationGainMeters = elevationGain,
        )
    }

    private fun handleTimeMode(
        isMoving: Boolean,
        dist: Double,
        movingMs: Long,
        currentPace: Double?,
        elevationGain: Double,
    ): CueAnnouncement? {
        val nextTrigger = nextTimeTriggerMovingTimeMs ?: return null
        if (!isMoving || movingMs < nextTrigger) return null

        val intervalMs = settings.cueTimeIntervalSeconds * 1000L
        nextTimeTriggerMovingTimeMs = computeNextTimeTrigger(movingMs, intervalMs)

        val windowStartMs = (movingMs - intervalMs).coerceAtLeast(0L)
        val distanceAtWindowStart = interpolateDistanceAt(windowStartMs)
        val intervalDistance = (dist - distanceAtWindowStart).coerceAtLeast(0.0)
        val intervalDurationMs = (movingMs - windowStartMs).coerceAtLeast(0L)

        val intervalPaceSecPerKm = computePaceSecPerKm(intervalDistance, intervalDurationMs)
        val avgPaceSecPerKm = computePaceSecPerKm(dist, movingMs)

        return CueAnnouncement(
            triggerMode = CueTriggerMode.TIME,
            distanceMeters = dist,
            durationMs = movingMs,
            intervalPaceSecPerKm = intervalPaceSecPerKm,
            avgPaceSecPerKm = avgPaceSecPerKm,
            currentPaceSecPerKm = currentPace,
            elevationGainMeters = elevationGain,
        )
    }

    private fun trimOldTimeSamples(currentMovingMs: Long) {
        val intervalMs = settings.cueTimeIntervalSeconds * 1000L
        val keepThreshold = (currentMovingMs - intervalMs).coerceAtLeast(0L)
        while (timeSamples.size > 2 && timeSamples[1].movingTimeMs <= keepThreshold) {
            timeSamples.removeFirst()
        }
    }

    private fun interpolateDistanceAt(targetMovingMs: Long): Double {
        if (timeSamples.isEmpty()) return 0.0
        if (targetMovingMs <= timeSamples.first().movingTimeMs) {
            return timeSamples.first().distanceMeters
        }
        if (targetMovingMs >= timeSamples.last().movingTimeMs) {
            return timeSamples.last().distanceMeters
        }
        for (i in 1 until timeSamples.size) {
            val prev = timeSamples[i - 1]
            val curr = timeSamples[i]
            if (targetMovingMs <= curr.movingTimeMs) {
                val span = curr.movingTimeMs - prev.movingTimeMs
                if (span <= 0L) return curr.distanceMeters
                val fraction = (targetMovingMs - prev.movingTimeMs).toDouble() / span.toDouble()
                return prev.distanceMeters + fraction * (curr.distanceMeters - prev.distanceMeters)
            }
        }
        return timeSamples.last().distanceMeters
    }

    private fun computeNextTimeTrigger(movingMs: Long, intervalMs: Long): Long? {
        if (intervalMs <= 0L) return null
        val completedBuckets = movingMs / intervalMs
        return if (completedBuckets >= Long.MAX_VALUE / intervalMs) {
            null
        } else {
            (completedBuckets + 1L) * intervalMs
        }
    }

    private fun computePaceSecPerKm(distanceMeters: Double, durationMs: Long): Double? {
        if (!distanceMeters.isFinite() || distanceMeters <= 0.5 || durationMs <= 0L) return null
        val pace = (durationMs / 1000.0) / (distanceMeters / GeoMath.METERS_PER_KM)
        return if (pace.isFinite() && pace > 0.0) pace else null
    }

    companion object {
        const val WARMUP_STEP_METERS: Double = 100.0
        const val WARMUP_END_METERS: Double = 500.0

        fun previousDistanceMilestoneAtOrBefore(
            distanceMeters: Double,
            intervalMeters: Double,
            warmupRampEnabled: Boolean,
        ): Double {
            if (!distanceMeters.isFinite() || distanceMeters <= 0.0) return 0.0
            if (!intervalMeters.isFinite() || intervalMeters <= 0.0) return 0.0

            val useRamp = warmupRampEnabled && intervalMeters > WARMUP_STEP_METERS
            if (!useRamp) {
                val completedBuckets = floor(distanceMeters / intervalMeters)
                if (!completedBuckets.isFinite()) return distanceMeters
                val boundary = completedBuckets * intervalMeters
                return if (boundary.isFinite() && boundary >= 0.0) boundary else distanceMeters
            }

            if (distanceMeters < WARMUP_END_METERS) {
                val completedSteps = floor(distanceMeters / WARMUP_STEP_METERS)
                return (completedSteps * WARMUP_STEP_METERS).coerceAtLeast(0.0)
            }

            val postWarmup = distanceMeters - WARMUP_END_METERS
            val completedPostBuckets = floor(postWarmup / intervalMeters)
            if (!completedPostBuckets.isFinite()) return distanceMeters
            val boundary = WARMUP_END_METERS + completedPostBuckets * intervalMeters
            return if (boundary.isFinite() && boundary >= WARMUP_END_METERS) boundary else distanceMeters
        }

        fun nextDistanceMilestoneAfter(
            distanceMeters: Double,
            intervalMeters: Double,
            warmupRampEnabled: Boolean,
        ): Double {
            if (!distanceMeters.isFinite() || distanceMeters < 0.0) return Double.POSITIVE_INFINITY
            if (!intervalMeters.isFinite() || intervalMeters <= 0.0) return Double.POSITIVE_INFINITY

            val useRamp = warmupRampEnabled && intervalMeters > WARMUP_STEP_METERS
            if (!useRamp) {
                val completedBuckets = floor(distanceMeters / intervalMeters)
                if (!completedBuckets.isFinite()) return Double.POSITIVE_INFINITY
                val next = (completedBuckets + 1.0) * intervalMeters
                return if (!next.isFinite() || next <= distanceMeters) Double.POSITIVE_INFINITY else next
            }

            if (distanceMeters < WARMUP_END_METERS) {
                val completedSteps = floor(distanceMeters / WARMUP_STEP_METERS)
                val next = (completedSteps + 1.0) * WARMUP_STEP_METERS
                return if (!next.isFinite() || next <= distanceMeters) Double.POSITIVE_INFINITY else next
            }

            val postWarmup = distanceMeters - WARMUP_END_METERS
            val completedPostBuckets = floor(postWarmup / intervalMeters)
            if (!completedPostBuckets.isFinite()) return Double.POSITIVE_INFINITY
            val next = WARMUP_END_METERS + (completedPostBuckets + 1.0) * intervalMeters
            return if (!next.isFinite() || next <= distanceMeters) Double.POSITIVE_INFINITY else next
        }
    }
}
