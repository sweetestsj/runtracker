package com.robinworld.runtracker.domain.gps

import kotlin.math.max

data class RawGpsFix(
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double? = null,
    val accuracyMeters: Float? = null,
    val reportedSpeedMps: Float? = null,
)

data class GpsFilterConfig(
    val maxAccuracyMeters: Float = 25.0f,
    val maxSpeedMps: Double = 12.0,
    val minJitterDisplacementMeters: Double = 3.0,
    val jitterAccuracyFactor: Double = 0.5,
    val autoPauseEnabled: Boolean = true,
    val autoPauseSpeedThresholdMps: Float = 0.8f,
    val rollingPaceMinWindowMs: Long = 10_000L,
    val rollingPaceMaxWindowMs: Long = 15_000L,
    val rollingPaceMinDistanceMeters: Double = 50.0,
) {
    val safeMaxAccuracyMeters: Float =
        if (maxAccuracyMeters.isFinite() && maxAccuracyMeters > 0f) maxAccuracyMeters else 25.0f
    val safeMaxSpeedMps: Double =
        if (maxSpeedMps.isFinite() && maxSpeedMps > 0.0) maxSpeedMps else 12.0
    val safeMinJitterMeters: Double =
        if (minJitterDisplacementMeters.isFinite() && minJitterDisplacementMeters >= 0.0) {
            minJitterDisplacementMeters
        } else {
            3.0
        }
    val safeJitterAccuracyFactor: Double =
        if (jitterAccuracyFactor.isFinite() && jitterAccuracyFactor >= 0.0) {
            jitterAccuracyFactor
        } else {
            0.5
        }
    val safeAutoPauseThresholdMps: Float =
        if (autoPauseSpeedThresholdMps.isFinite() && autoPauseSpeedThresholdMps >= 0f) {
            autoPauseSpeedThresholdMps
        } else {
            0.8f
        }
}

enum class GpsRejectReason {
    INVALID_COORDINATE,
    INVALID_TIMESTAMP,
    NON_FINITE_OR_INVALID_ACCURACY,
    POOR_ACCURACY,
    NON_MONOTONIC_TIMESTAMP,
    IMPOSSIBLE_SPEED,
    PAUSED,
}

data class FilteredTrackPoint(
    val sequenceIndex: Int,
    val segmentIndex: Int,
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double?,
    val accuracyMeters: Float,
    val speedMps: Float,
    val cumulativeDistanceMeters: Double,
    val movingTimeMs: Long,
    val elapsedTimeMs: Long,
    val isMoving: Boolean,
    val rollingPaceSecPerKm: Double?,
)

sealed interface GpsFilterResult {
    data class Accepted(val point: FilteredTrackPoint) : GpsFilterResult
    data class Rejected(val reason: GpsRejectReason) : GpsFilterResult
}

class GpsFilter(
    config: GpsFilterConfig = GpsFilterConfig(),
) {
    private var config: GpsFilterConfig = config
    private var isPaused: Boolean = false
    private var currentSegmentIndex: Int = 0
    private var startNewSegmentOnNextFix: Boolean = false

    private var firstTimestampMs: Long? = null
    private var lastTimestampMs: Long? = null
    private var lastMovingAnchorLat: Double = 0.0
    private var lastMovingAnchorLon: Double = 0.0
    private var hasAcceptedFix: Boolean = false

    private var nextSequenceIndex: Int = 0
    private var cumulativeDistanceMeters: Double = 0.0
    private var movingTimeMs: Long = 0L

    private val rollingMovingPoints = ArrayDeque<FilteredTrackPoint>()

    fun currentMovingTimeMs(): Long = movingTimeMs

    fun isPaused(): Boolean = isPaused

    fun lastTimestampMs(): Long? = lastTimestampMs

    fun lastAnchor(): LatLon? = if (hasAcceptedFix) LatLon(lastMovingAnchorLat, lastMovingAnchorLon) else null

    fun restoreFromPoints(
        points: List<FilteredTrackPoint>,
        initialMovingTimeMs: Long,
        paused: Boolean,
        breakSegment: Boolean = false,
    ) {
        isPaused = paused
        startNewSegmentOnNextFix = false
        rollingMovingPoints.clear()

        val validPoints = points
            .asSequence()
            .filter {
                GeoMath.isValidCoordinate(it.latitude, it.longitude) &&
                    it.timestampMs >= 0L &&
                    it.cumulativeDistanceMeters.isFinite() &&
                    it.cumulativeDistanceMeters >= 0.0
            }
            .sortedWith(compareBy<FilteredTrackPoint> { it.sequenceIndex }.thenBy { it.timestampMs })
            .toList()

        if (validPoints.isEmpty()) {
            currentSegmentIndex = 0
            firstTimestampMs = null
            lastTimestampMs = null
            lastMovingAnchorLat = 0.0
            lastMovingAnchorLon = 0.0
            hasAcceptedFix = false
            nextSequenceIndex = 0
            cumulativeDistanceMeters = 0.0
            movingTimeMs = initialMovingTimeMs.coerceAtLeast(0L)
            return
        }

        val last = validPoints.last()
        firstTimestampMs = validPoints.first().timestampMs
        lastTimestampMs = last.timestampMs
        lastMovingAnchorLat = last.latitude
        lastMovingAnchorLon = last.longitude
        hasAcceptedFix = true
        currentSegmentIndex = last.segmentIndex.coerceAtLeast(0)
        nextSequenceIndex = (last.sequenceIndex + 1).coerceAtLeast(validPoints.size)
        cumulativeDistanceMeters = last.cumulativeDistanceMeters
        movingTimeMs = maxOf(initialMovingTimeMs.coerceAtLeast(0L), last.movingTimeMs)

        if (breakSegment) {
            startNewSegment()
        } else {
            for (pt in validPoints) {
                if (pt.segmentIndex == currentSegmentIndex && pt.isMoving) {
                    rollingMovingPoints.addLast(pt)
                }
            }
            trimRollingWindow()
        }
    }

    fun updateConfig(newConfig: GpsFilterConfig) {
        config = newConfig
    }

    fun startNewSegment() {
        if (hasAcceptedFix && !startNewSegmentOnNextFix) {
            currentSegmentIndex += 1
            startNewSegmentOnNextFix = true
            rollingMovingPoints.clear()
        }
    }

    fun onPause() {
        if (isPaused) return
        isPaused = true
    }

    fun onResume() {
        if (!isPaused) return
        isPaused = false
        startNewSegment()
    }

    fun process(fix: RawGpsFix): GpsFilterResult {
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
        if (accuracy > config.safeMaxAccuracyMeters) {
            return GpsFilterResult.Rejected(GpsRejectReason.POOR_ACCURACY)
        }
        if (isPaused) {
            return GpsFilterResult.Rejected(GpsRejectReason.PAUSED)
        }

        val prevTimestamp = lastTimestampMs
        if (prevTimestamp != null && fix.timestampMs <= prevTimestamp) {
            return GpsFilterResult.Rejected(GpsRejectReason.NON_MONOTONIC_TIMESTAMP)
        }

        val cleanAltitude = fix.altitudeMeters?.takeIf { it.isFinite() }
        val cleanReportedSpeed = fix.reportedSpeedMps?.takeIf { it.isFinite() && it >= 0f }

        if (!hasAcceptedFix || startNewSegmentOnNextFix) {
            val firstTs = firstTimestampMs ?: fix.timestampMs
            firstTimestampMs = firstTs
            hasAcceptedFix = true
            startNewSegmentOnNextFix = false
            lastTimestampMs = fix.timestampMs
            lastMovingAnchorLat = fix.latitude
            lastMovingAnchorLon = fix.longitude

            val initialSpeed = cleanReportedSpeed ?: 0f
            val point = FilteredTrackPoint(
                sequenceIndex = nextSequenceIndex++,
                segmentIndex = currentSegmentIndex,
                timestampMs = fix.timestampMs,
                latitude = fix.latitude,
                longitude = fix.longitude,
                altitudeMeters = cleanAltitude,
                accuracyMeters = accuracy,
                speedMps = initialSpeed,
                cumulativeDistanceMeters = cumulativeDistanceMeters,
                movingTimeMs = movingTimeMs,
                elapsedTimeMs = fix.timestampMs - firstTs,
                isMoving = true,
                rollingPaceSecPerKm = null,
            )
            rollingMovingPoints.addLast(point)
            return GpsFilterResult.Accepted(point)
        }

        val dtMs = fix.timestampMs - prevTimestamp!!
        val dtSec = dtMs / 1000.0
        val displacement = GeoMath.haversineDistanceMeters(
            lastMovingAnchorLat,
            lastMovingAnchorLon,
            fix.latitude,
            fix.longitude,
        )
        val impliedSpeedMps = displacement / dtSec
        if (!impliedSpeedMps.isFinite() || impliedSpeedMps > config.safeMaxSpeedMps) {
            return GpsFilterResult.Rejected(GpsRejectReason.IMPOSSIBLE_SPEED)
        }

        val jitterThreshold = max(
            config.safeMinJitterMeters,
            accuracy.toDouble() * config.safeJitterAccuracyFactor,
        )
        val autoPauseThreshold = config.safeAutoPauseThresholdMps.toDouble()
        val isSlowSpeed = impliedSpeedMps < autoPauseThreshold ||
            (cleanReportedSpeed != null && cleanReportedSpeed.toDouble() < autoPauseThreshold)
        val isStationaryJitter = displacement < jitterThreshold && isSlowSpeed

        val effectiveSpeed = cleanReportedSpeed?.toDouble() ?: impliedSpeedMps
        val isMoving = when {
            isStationaryJitter -> !config.autoPauseEnabled
            config.autoPauseEnabled -> effectiveSpeed >= autoPauseThreshold
            else -> true
        }

        val outputLat: Double
        val outputLon: Double
        val outputSpeedMps: Float
        if (isStationaryJitter || !isMoving) {
            // Hold spatial anchor so micro-jitter never leaks into cumulative distance or polyline
            outputLat = lastMovingAnchorLat
            outputLon = lastMovingAnchorLon
            outputSpeedMps = 0f
            if (isMoving) {
                // autoPauseEnabled == false while stationary: movingTime advances, jitter distance does not
                movingTimeMs += dtMs
            }
        } else {
            outputLat = fix.latitude
            outputLon = fix.longitude
            lastMovingAnchorLat = fix.latitude
            lastMovingAnchorLon = fix.longitude
            cumulativeDistanceMeters += displacement
            movingTimeMs += dtMs
            outputSpeedMps = effectiveSpeed.toFloat()
        }

        lastTimestampMs = fix.timestampMs
        val elapsedMs = fix.timestampMs - firstTimestampMs!!

        val draftPoint = FilteredTrackPoint(
            sequenceIndex = nextSequenceIndex++,
            segmentIndex = currentSegmentIndex,
            timestampMs = fix.timestampMs,
            latitude = outputLat,
            longitude = outputLon,
            altitudeMeters = cleanAltitude,
            accuracyMeters = accuracy,
            speedMps = outputSpeedMps,
            cumulativeDistanceMeters = cumulativeDistanceMeters,
            movingTimeMs = movingTimeMs,
            elapsedTimeMs = elapsedMs,
            isMoving = isMoving,
            rollingPaceSecPerKm = null,
        )

        val rollingPace = if (isMoving) {
            rollingMovingPoints.addLast(draftPoint)
            trimRollingWindow()
            computeWeightedRollingPaceSecPerKm()
        } else {
            null
        }

        return GpsFilterResult.Accepted(draftPoint.copy(rollingPaceSecPerKm = rollingPace))
    }

    private fun trimRollingWindow() {
        while (rollingMovingPoints.size > 2) {
            val newest = rollingMovingPoints.last()
            val nextCandidate = rollingMovingPoints[1]
            val nextDurationMs = newest.timestampMs - nextCandidate.timestampMs
            val nextDistance = newest.cumulativeDistanceMeters - nextCandidate.cumulativeDistanceMeters
            val exceedsMaxWindow = nextDurationMs >= config.rollingPaceMaxWindowMs
            val satisfiesMinWindowAndDistance =
                nextDurationMs >= config.rollingPaceMinWindowMs &&
                    nextDistance >= config.rollingPaceMinDistanceMeters
            if (exceedsMaxWindow || satisfiesMinWindowAndDistance) {
                rollingMovingPoints.removeFirst()
            } else {
                break
            }
        }
    }

    private fun computeWeightedRollingPaceSecPerKm(): Double? {
        if (rollingMovingPoints.size < 2) return null
        val totalDistance = rollingMovingPoints.last().cumulativeDistanceMeters -
            rollingMovingPoints.first().cumulativeDistanceMeters
        if (totalDistance < 5.0) return null

        var weightedDistanceSum = 0.0
        var weightedTimeSecSum = 0.0
        for (i in 1 until rollingMovingPoints.size) {
            val prev = rollingMovingPoints[i - 1]
            val curr = rollingMovingPoints[i]
            val dtSec = (curr.movingTimeMs - prev.movingTimeMs) / 1000.0
            val ds = curr.cumulativeDistanceMeters - prev.cumulativeDistanceMeters
            if (dtSec > 0.0 && ds >= 0.0) {
                val weight = i.toDouble()
                weightedDistanceSum += weight * ds
                weightedTimeSecSum += weight * dtSec
            }
        }
        if (weightedTimeSecSum <= 0.0 || weightedDistanceSum <= 0.0) return null
        val weightedSpeedMps = weightedDistanceSum / weightedTimeSecSum
        if (!weightedSpeedMps.isFinite() || weightedSpeedMps <= 0.1) return null
        val paceSecPerKm = GeoMath.METERS_PER_KM / weightedSpeedMps
        return if (paceSecPerKm.isFinite() && paceSecPerKm > 0.0) paceSecPerKm else null
    }
}
