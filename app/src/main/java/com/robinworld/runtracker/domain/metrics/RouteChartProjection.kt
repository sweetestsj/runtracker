package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.RoutePoint
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class TrackPointSample(
    val sequenceIndex: Int,
    val segmentIndex: Int = 0,
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double? = null,
    val speedMps: Float? = null,
    val cumulativeDistanceMeters: Double = 0.0,
    val isMoving: Boolean = true,
)

data class PrPointRange(
    val startPointIndex: Int,
    val endPointIndex: Int,
)

data class PaceColoredSegment(
    val segmentIndex: Int,
    val startPoint: LatLon,
    val endPoint: LatLon,
    val startSequenceIndex: Int,
    val endSequenceIndex: Int,
    val speedMps: Double,
    val paceSecPerKm: Double?,
    val paceZone: PaceZone,
    val normalizedIntensity: Float,
    val isPrHighlighted: Boolean = false,
)

data class ProjectedPaceRoute(
    val segments: List<PaceColoredSegment>,
    val routePoints: List<RoutePoint>,
    val highlightedPoints: List<RoutePoint>,
)

data class ChartSamplePoint(
    val distanceMeters: Double,
    val value: Double,
    val timestampMs: Long,
    val fraction: Float,
    val latitude: Double? = null,
    val longitude: Double? = null,
)

data class ScrubSample(
    val fraction: Float,
    val distanceMeters: Double,
    val elevationMeters: Double?,
    val paceSecPerKm: Double?,
    val timestampMs: Long,
    val latitude: Double? = null,
    val longitude: Double? = null,
)

data class ActivityChartSeries(
    val elevationSamples: List<ChartSamplePoint>,
    val paceSamples: List<ChartSamplePoint>,
    val minElevationMeters: Double?,
    val maxElevationMeters: Double?,
    val minPaceSecPerKm: Double?,
    val maxPaceSecPerKm: Double?,
    val startDistanceMeters: Double,
    val totalDistanceMeters: Double,
    val startTimestampMs: Long,
    val endTimestampMs: Long,
    private val anchorSamples: List<ChartSamplePoint> = emptyList(),
) {
    val hasAnyChartData: Boolean
        get() = elevationSamples.isNotEmpty() || paceSamples.isNotEmpty()

    fun sampleAtFraction(fraction: Float): ScrubSample? {
        if (!fraction.isFinite() || fraction < 0f || fraction > 1f) {
            return null
        }
        if (elevationSamples.isEmpty() && paceSamples.isEmpty()) {
            return null
        }

        val distanceSpan = (totalDistanceMeters - startDistanceMeters).coerceAtLeast(0.0)
        val targetDistance = if (distanceSpan > 0.0) {
            startDistanceMeters + fraction.toDouble() * distanceSpan
        } else {
            startDistanceMeters
        }

        val elev = interpolateSeries(elevationSamples, fraction, targetDistance, distanceSpan)
        val pace = interpolateSeries(paceSamples, fraction, targetDistance, distanceSpan)
        val anchor = interpolateAnchor(anchorSamples, fraction, targetDistance, distanceSpan)
            ?: interpolateAnchor(elevationSamples, fraction, targetDistance, distanceSpan)
            ?: interpolateAnchor(paceSamples, fraction, targetDistance, distanceSpan)

        val timestamp = anchor?.timestampMs ?: run {
            val timeSpan = (endTimestampMs - startTimestampMs).coerceAtLeast(0L)
            startTimestampMs + (fraction.toDouble() * timeSpan.toDouble()).roundToLong()
        }

        return ScrubSample(
            fraction = fraction,
            distanceMeters = targetDistance,
            elevationMeters = elev,
            paceSecPerKm = pace,
            timestampMs = timestamp,
            latitude = anchor?.latitude,
            longitude = anchor?.longitude,
        )
    }

    private fun interpolateSeries(
        samples: List<ChartSamplePoint>,
        fraction: Float,
        targetDistance: Double,
        distanceSpan: Double,
    ): Double? {
        if (samples.isEmpty()) return null
        if (samples.size == 1) return samples.first().value

        if (distanceSpan > 0.0) {
            if (targetDistance <= samples.first().distanceMeters) return samples.first().value
            if (targetDistance >= samples.last().distanceMeters) return samples.last().value
            val idx = findRightBracketByDistance(samples, targetDistance)
            val left = samples[idx - 1]
            val right = samples[idx]
            val span = right.distanceMeters - left.distanceMeters
            if (!span.isFinite() || span <= 1e-9) return right.value
            val t = ((targetDistance - left.distanceMeters) / span).coerceIn(0.0, 1.0)
            return left.value + t * (right.value - left.value)
        }

        if (fraction <= samples.first().fraction) return samples.first().value
        if (fraction >= samples.last().fraction) return samples.last().value
        val idx = findRightBracketByFraction(samples, fraction)
        val left = samples[idx - 1]
        val right = samples[idx]
        val span = (right.fraction - left.fraction).toDouble()
        if (!span.isFinite() || span <= 1e-9) return right.value
        val t = ((fraction - left.fraction) / span).coerceIn(0.0, 1.0)
        return left.value + t * (right.value - left.value)
    }

    private data class AnchorResult(
        val timestampMs: Long,
        val latitude: Double?,
        val longitude: Double?,
    )

    private fun interpolateAnchor(
        samples: List<ChartSamplePoint>,
        fraction: Float,
        targetDistance: Double,
        distanceSpan: Double,
    ): AnchorResult? {
        if (samples.isEmpty()) return null
        if (samples.size == 1) {
            val pt = samples.first()
            return AnchorResult(pt.timestampMs, pt.latitude, pt.longitude)
        }

        val (left, right, t) = if (distanceSpan > 0.0) {
            when {
                targetDistance <= samples.first().distanceMeters -> {
                    val pt = samples.first()
                    return AnchorResult(pt.timestampMs, pt.latitude, pt.longitude)
                }
                targetDistance >= samples.last().distanceMeters -> {
                    val pt = samples.last()
                    return AnchorResult(pt.timestampMs, pt.latitude, pt.longitude)
                }
                else -> {
                    val idx = findRightBracketByDistance(samples, targetDistance)
                    val l = samples[idx - 1]
                    val r = samples[idx]
                    val span = r.distanceMeters - l.distanceMeters
                    val frac = if (span > 1e-9) ((targetDistance - l.distanceMeters) / span).coerceIn(0.0, 1.0) else 1.0
                    Triple(l, r, frac)
                }
            }
        } else {
            when {
                fraction <= samples.first().fraction -> {
                    val pt = samples.first()
                    return AnchorResult(pt.timestampMs, pt.latitude, pt.longitude)
                }
                fraction >= samples.last().fraction -> {
                    val pt = samples.last()
                    return AnchorResult(pt.timestampMs, pt.latitude, pt.longitude)
                }
                else -> {
                    val idx = findRightBracketByFraction(samples, fraction)
                    val l = samples[idx - 1]
                    val r = samples[idx]
                    val span = (r.fraction - l.fraction).toDouble()
                    val frac = if (span > 1e-9) ((fraction - l.fraction) / span).coerceIn(0.0, 1.0) else 1.0
                    Triple(l, r, frac)
                }
            }
        }

        val ts = left.timestampMs + (t * (right.timestampMs - left.timestampMs).toDouble()).roundToLong()
        val lat = if (left.latitude != null && right.latitude != null) {
            left.latitude + t * (right.latitude - left.latitude)
        } else {
            left.latitude ?: right.latitude
        }
        val lon = if (left.longitude != null && right.longitude != null) {
            left.longitude + t * (right.longitude - left.longitude)
        } else {
            left.longitude ?: right.longitude
        }
        return AnchorResult(ts, lat, lon)
    }

    private fun findRightBracketByDistance(
        samples: List<ChartSamplePoint>,
        targetDistance: Double,
    ): Int {
        var lo = 1
        var hi = samples.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (samples[mid].distanceMeters < targetDistance) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }

    private fun findRightBracketByFraction(
        samples: List<ChartSamplePoint>,
        fraction: Float,
    ): Int {
        var lo = 1
        var hi = samples.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (samples[mid].fraction < fraction) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }
}

data class SplitInput(
    val unitType: DistanceUnit,
    val splitNumber: Int,
    val distanceMeters: Double,
    val durationMs: Long,
    val elevationGainMeters: Double = 0.0,
    val elevationLossMeters: Double = 0.0,
    val avgGradeAdjustedPaceSecPerKm: Double? = null,
)

data class SplitDisplayRow(
    val splitNumber: Int,
    val unitType: DistanceUnit,
    val distanceMeters: Double,
    val durationMs: Long,
    val paceSecPerKm: Double?,
    val elevationGainMeters: Double,
    val elevationLossMeters: Double,
    val avgGradeAdjustedPaceSecPerKm: Double?,
    val paceRatioToFastest: Float,
)

data class PaceZoneBreakdownRow(
    val zone: PaceZone,
    val durationMs: Long,
    val percentage: Int,
    val fraction: Float,
)

object RouteChartProjection {
    const val DEFAULT_MAX_CHART_SAMPLES = 180
    private const val MAX_REASONABLE_SPEED_MPS = 15.0
    private const val MIN_CHART_SPEED_MPS = 0.5
    private const val MIN_CHART_PACE_SEC_PER_KM = 60.0
    private const val MAX_CHART_PACE_SEC_PER_KM = 1_500.0

    fun projectRoute(
        points: List<TrackPointSample>,
        thresholdPaceSecPerKm: Double,
        selectedPrRange: PrPointRange? = null,
    ): ProjectedPaceRoute {
        val validPoints = sanitizeOrderedPoints(points, requireValidCoords = true)
        if (validPoints.isEmpty()) {
            return ProjectedPaceRoute(
                segments = emptyList(),
                routePoints = emptyList(),
                highlightedPoints = emptyList(),
            )
        }

        val routePoints = validPoints.map { RoutePoint(it.latitude, it.longitude, it.segmentIndex) }
        if (validPoints.size < 2) {
            return ProjectedPaceRoute(
                segments = emptyList(),
                routePoints = routePoints,
                highlightedPoints = emptyList(),
            )
        }

        val minSeq = validPoints.first().sequenceIndex
        val maxSeq = validPoints.last().sequenceIndex
        val validPrRange = selectedPrRange?.let { range ->
            if (range.startPointIndex > range.endPointIndex ||
                range.endPointIndex < minSeq ||
                range.startPointIndex > maxSeq
            ) {
                null
            } else {
                val clampedStart = range.startPointIndex.coerceIn(minSeq, maxSeq)
                val clampedEnd = range.endPointIndex.coerceIn(minSeq, maxSeq)
                if (clampedStart < clampedEnd) {
                    PrPointRange(clampedStart, clampedEnd)
                } else {
                    null
                }
            }
        }

        val thresholdSpeed = PaceZoneCalculator.thresholdSpeedMps(thresholdPaceSecPerKm)
        val segments = ArrayList<PaceColoredSegment>(validPoints.size - 1)
        val highlightedPoints = ArrayList<RoutePoint>()

        for (i in 1 until validPoints.size) {
            val prev = validPoints[i - 1]
            val curr = validPoints[i]
            if (curr.segmentIndex != prev.segmentIndex) {
                // Preserve segment breaks cleanly across pauses without drawing lines across gaps.
                continue
            }

            val speedMps = resolveSegmentSpeedMps(prev, curr)
            val paceSecPerKm = if (speedMps > 0.1) GeoMath.METERS_PER_KM / speedMps else null
            val paceZone = PaceZoneCalculator.classifySpeed(speedMps, thresholdPaceSecPerKm)
            val ratio = if (thresholdSpeed > 0.0) speedMps / thresholdSpeed else 0.0
            val intensity = ((ratio - 0.65) / 0.50).toFloat().let {
                if (it.isFinite()) it.coerceIn(0f, 1f) else 0f
            }

            val isHighlighted = validPrRange != null &&
                prev.sequenceIndex >= validPrRange.startPointIndex &&
                curr.sequenceIndex <= validPrRange.endPointIndex

            val startLatLon = LatLon(prev.latitude, prev.longitude)
            val endLatLon = LatLon(curr.latitude, curr.longitude)

            segments.add(
                PaceColoredSegment(
                    segmentIndex = curr.segmentIndex,
                    startPoint = startLatLon,
                    endPoint = endLatLon,
                    startSequenceIndex = prev.sequenceIndex,
                    endSequenceIndex = curr.sequenceIndex,
                    speedMps = speedMps,
                    paceSecPerKm = paceSecPerKm,
                    paceZone = paceZone,
                    normalizedIntensity = intensity,
                    isPrHighlighted = isHighlighted,
                ),
            )

            if (isHighlighted) {
                val prevRoutePt = RoutePoint(prev.latitude, prev.longitude, prev.segmentIndex)
                val currRoutePt = RoutePoint(curr.latitude, curr.longitude, curr.segmentIndex)
                if (highlightedPoints.lastOrNull() != prevRoutePt) {
                    highlightedPoints.add(prevRoutePt)
                }
                if (highlightedPoints.lastOrNull() != currRoutePt) {
                    highlightedPoints.add(currRoutePt)
                }
            }
        }

        return ProjectedPaceRoute(
            segments = segments,
            routePoints = routePoints,
            highlightedPoints = highlightedPoints,
        )
    }

    fun buildChartSeries(
        points: List<TrackPointSample>,
        maxSamples: Int = DEFAULT_MAX_CHART_SAMPLES,
    ): ActivityChartSeries {
        val validPoints = sanitizeOrderedPoints(points, requireValidCoords = false)
        if (validPoints.isEmpty()) {
            return ActivityChartSeries(
                elevationSamples = emptyList(),
                paceSamples = emptyList(),
                minElevationMeters = null,
                maxElevationMeters = null,
                minPaceSecPerKm = null,
                maxPaceSecPerKm = null,
                startDistanceMeters = 0.0,
                totalDistanceMeters = 0.0,
                startTimestampMs = 0L,
                endTimestampMs = 0L,
            )
        }

        val safeMaxSamples = maxSamples.coerceAtLeast(2)
        val startDistance = validPoints.first().cumulativeDistanceMeters
        val totalDistance = validPoints.last().cumulativeDistanceMeters
        val distanceSpan = (totalDistance - startDistance).coerceAtLeast(0.0)
        val startTs = validPoints.first().timestampMs
        val endTs = validPoints.last().timestampMs

        fun fractionFor(distance: Double, index: Int, count: Int): Float {
            return if (distanceSpan > 0.0) {
                ((distance - startDistance) / distanceSpan).toFloat().coerceIn(0f, 1f)
            } else if (count > 1) {
                (index.toFloat() / (count - 1)).coerceIn(0f, 1f)
            } else {
                0f
            }
        }

        val rawAnchors = validPoints.mapIndexed { idx, pt ->
            val hasCoord = GeoMath.isValidCoordinate(pt.latitude, pt.longitude)
            ChartSamplePoint(
                distanceMeters = pt.cumulativeDistanceMeters,
                value = 0.0,
                timestampMs = pt.timestampMs,
                fraction = fractionFor(pt.cumulativeDistanceMeters, idx, validPoints.size),
                latitude = if (hasCoord) pt.latitude else null,
                longitude = if (hasCoord) pt.longitude else null,
            )
        }

        val rawElevation = ArrayList<ChartSamplePoint>(validPoints.size)
        for ((idx, pt) in validPoints.withIndex()) {
            val alt = pt.altitudeMeters?.takeIf { it.isFinite() } ?: continue
            val hasCoord = GeoMath.isValidCoordinate(pt.latitude, pt.longitude)
            rawElevation.add(
                ChartSamplePoint(
                    distanceMeters = pt.cumulativeDistanceMeters,
                    value = alt,
                    timestampMs = pt.timestampMs,
                    fraction = fractionFor(pt.cumulativeDistanceMeters, idx, validPoints.size),
                    latitude = if (hasCoord) pt.latitude else null,
                    longitude = if (hasCoord) pt.longitude else null,
                ),
            )
        }

        val rawPace = ArrayList<ChartSamplePoint>(validPoints.size)
        if (validPoints.isNotEmpty()) {
            val first = validPoints.first()
            val firstSpeed = first.speedMps?.takeIf { it.isFinite() && it >= MIN_CHART_SPEED_MPS }
            if (first.isMoving && firstSpeed != null) {
                val clampedSpeed = firstSpeed.toDouble().coerceAtMost(MAX_REASONABLE_SPEED_MPS)
                val pace = (GeoMath.METERS_PER_KM / clampedSpeed)
                    .coerceIn(MIN_CHART_PACE_SEC_PER_KM, MAX_CHART_PACE_SEC_PER_KM)
                val hasCoord = GeoMath.isValidCoordinate(first.latitude, first.longitude)
                rawPace.add(
                    ChartSamplePoint(
                        distanceMeters = first.cumulativeDistanceMeters,
                        value = pace,
                        timestampMs = first.timestampMs,
                        fraction = fractionFor(first.cumulativeDistanceMeters, 0, validPoints.size),
                        latitude = if (hasCoord) first.latitude else null,
                        longitude = if (hasCoord) first.longitude else null,
                    ),
                )
            }
        }
        for (i in 1 until validPoints.size) {
            val prev = validPoints[i - 1]
            val curr = validPoints[i]
            if (curr.segmentIndex != prev.segmentIndex) continue
            if (!curr.isMoving) continue

            val speedMps = resolveSegmentSpeedMps(prev, curr)
            if (!speedMps.isFinite() || speedMps < MIN_CHART_SPEED_MPS) continue

            val pace = (GeoMath.METERS_PER_KM / speedMps)
                .coerceIn(MIN_CHART_PACE_SEC_PER_KM, MAX_CHART_PACE_SEC_PER_KM)
            val hasCoord = GeoMath.isValidCoordinate(curr.latitude, curr.longitude)
            rawPace.add(
                ChartSamplePoint(
                    distanceMeters = curr.cumulativeDistanceMeters,
                    value = pace,
                    timestampMs = curr.timestampMs,
                    fraction = fractionFor(curr.cumulativeDistanceMeters, i, validPoints.size),
                    latitude = if (hasCoord) curr.latitude else null,
                    longitude = if (hasCoord) curr.longitude else null,
                ),
            )
        }

        val sampledElevation = downsampleChartPoints(rawElevation, safeMaxSamples)
        val sampledPace = downsampleChartPoints(rawPace, safeMaxSamples)
        val sampledAnchors = downsampleChartPoints(rawAnchors, safeMaxSamples)

        return ActivityChartSeries(
            elevationSamples = sampledElevation,
            paceSamples = sampledPace,
            minElevationMeters = sampledElevation.minOfOrNull { it.value },
            maxElevationMeters = sampledElevation.maxOfOrNull { it.value },
            minPaceSecPerKm = sampledPace.minOfOrNull { it.value },
            maxPaceSecPerKm = sampledPace.maxOfOrNull { it.value },
            startDistanceMeters = startDistance,
            totalDistanceMeters = totalDistance,
            startTimestampMs = startTs,
            endTimestampMs = endTs,
            anchorSamples = sampledAnchors,
        )
    }

    fun prepareSplits(
        storedSplits: List<SplitInput>,
        trackPoints: List<TrackPointSample>,
        activeUnit: DistanceUnit,
    ): List<SplitDisplayRow> {
        val matchingStored = storedSplits
            .asSequence()
            .filter {
                it.unitType == activeUnit &&
                    it.splitNumber > 0 &&
                    it.distanceMeters.isFinite() &&
                    it.distanceMeters > 0.5 &&
                    it.durationMs > 0L
            }
            .sortedBy { it.splitNumber }
            .toList()

        val rawRows: List<SplitInput> = if (matchingStored.isNotEmpty()) {
            matchingStored
        } else {
            val filtered = toFilteredTrackPoints(trackPoints)
            if (filtered.size < 2) {
                emptyList()
            } else {
                SplitCalculator.calculateSplits(filtered, activeUnit).map { metric ->
                    SplitInput(
                        unitType = metric.unitType,
                        splitNumber = metric.splitNumber,
                        distanceMeters = metric.distanceMeters,
                        durationMs = metric.durationMs,
                        elevationGainMeters = metric.elevationGainMeters,
                        elevationLossMeters = metric.elevationLossMeters,
                        avgGradeAdjustedPaceSecPerKm = metric.avgGradeAdjustedPaceSecPerKm,
                    )
                }
            }
        }

        if (rawRows.isEmpty()) return emptyList()

        val paces = rawRows.map { row ->
            UnitFormatter.computeSplitPaceSecPerKm(row.distanceMeters, row.durationMs)
        }
        val fastestPace = paces.filterNotNull().minOrNull()

        return rawRows.mapIndexed { idx, row ->
            val pace = paces[idx]
            val ratio = if (pace != null && fastestPace != null && pace > 0.0) {
                (fastestPace / pace).toFloat().coerceIn(0.15f, 1f)
            } else {
                0f
            }
            val safeGain = if (row.elevationGainMeters.isFinite() && row.elevationGainMeters >= 0.0) {
                row.elevationGainMeters
            } else {
                0.0
            }
            val safeLoss = if (row.elevationLossMeters.isFinite() && row.elevationLossMeters >= 0.0) {
                row.elevationLossMeters
            } else {
                0.0
            }
            val safeGap = row.avgGradeAdjustedPaceSecPerKm?.takeIf { it.isFinite() && it > 0.0 }
            SplitDisplayRow(
                splitNumber = row.splitNumber,
                unitType = activeUnit,
                distanceMeters = row.distanceMeters,
                durationMs = row.durationMs,
                paceSecPerKm = pace,
                elevationGainMeters = safeGain,
                elevationLossMeters = safeLoss,
                avgGradeAdjustedPaceSecPerKm = safeGap,
                paceRatioToFastest = ratio,
            )
        }
    }

    fun computePaceZoneBreakdown(
        trackPoints: List<TrackPointSample>,
        thresholdPaceSecPerKm: Double,
    ): List<PaceZoneBreakdownRow> {
        val filtered = toFilteredTrackPoints(trackPoints)
        val durationsByZone = PaceZoneCalculator.computeTimeInZones(filtered, thresholdPaceSecPerKm)
        val totalMs = durationsByZone.values.sum()

        if (totalMs <= 0L) {
            return PaceZone.entries.map { zone ->
                PaceZoneBreakdownRow(
                    zone = zone,
                    durationMs = 0L,
                    percentage = 0,
                    fraction = 0f,
                )
            }
        }

        data class PartialShare(
            val zone: PaceZone,
            val durationMs: Long,
            val floorPct: Int,
            val remainder: Double,
            val fraction: Float,
        )

        val partials = PaceZone.entries.map { zone ->
            val durationMs = durationsByZone[zone] ?: 0L
            val exactPct = (durationMs.toDouble() * 100.0) / totalMs.toDouble()
            val floorPct = floor(exactPct).toInt().coerceIn(0, 100)
            val remainder = exactPct - floorPct
            val fraction = (durationMs.toDouble() / totalMs.toDouble()).toFloat().coerceIn(0f, 1f)
            PartialShare(
                zone = zone,
                durationMs = durationMs,
                floorPct = floorPct,
                remainder = remainder,
                fraction = fraction,
            )
        }.toMutableList()

        val remainingPoints = (100 - partials.sumOf { it.floorPct }).coerceAtLeast(0)
        val bonusByZone = HashMap<PaceZone, Int>(partials.size)
        if (remainingPoints > 0) {
            val ranked = partials
                .filter { it.durationMs > 0L }
                .sortedWith(
                    compareByDescending<PartialShare> { it.remainder }
                        .thenBy { it.zone.zoneNumber },
                )
            for (k in 0 until minOf(remainingPoints, ranked.size)) {
                bonusByZone[ranked[k].zone] = (bonusByZone[ranked[k].zone] ?: 0) + 1
            }
        }

        return partials.map { share ->
            PaceZoneBreakdownRow(
                zone = share.zone,
                durationMs = share.durationMs,
                percentage = share.floorPct + (bonusByZone[share.zone] ?: 0),
                fraction = share.fraction,
            )
        }
    }

    fun toFilteredTrackPoints(points: List<TrackPointSample>): List<FilteredTrackPoint> {
        val ordered = sanitizeOrderedPoints(points, requireValidCoords = true)
        if (ordered.isEmpty()) return emptyList()
        val firstTs = ordered.first().timestampMs
        return ordered.map { pt ->
            val cleanSpeed = pt.speedMps?.takeIf { it.isFinite() && it >= 0f } ?: 0f
            FilteredTrackPoint(
                sequenceIndex = pt.sequenceIndex,
                segmentIndex = pt.segmentIndex,
                timestampMs = pt.timestampMs,
                latitude = pt.latitude,
                longitude = pt.longitude,
                altitudeMeters = pt.altitudeMeters?.takeIf { it.isFinite() },
                accuracyMeters = 5f,
                speedMps = cleanSpeed,
                cumulativeDistanceMeters = pt.cumulativeDistanceMeters,
                movingTimeMs = 0L,
                elapsedTimeMs = (pt.timestampMs - firstTs).coerceAtLeast(0L),
                isMoving = pt.isMoving,
                rollingPaceSecPerKm = null,
            )
        }
    }

    private fun sanitizeOrderedPoints(
        points: List<TrackPointSample>,
        requireValidCoords: Boolean,
    ): List<TrackPointSample> {
        if (points.isEmpty()) return emptyList()

        val sorted = points.asSequence()
            .filter { pt ->
                pt.timestampMs >= 0L &&
                    pt.segmentIndex >= 0 &&
                    pt.cumulativeDistanceMeters.isFinite() &&
                    pt.cumulativeDistanceMeters >= 0.0 &&
                    (!requireValidCoords || GeoMath.isValidCoordinate(pt.latitude, pt.longitude))
            }
            .sortedWith(compareBy<TrackPointSample> { it.sequenceIndex }.thenBy { it.timestampMs })
            .toList()

        if (sorted.isEmpty()) return emptyList()

        val monotonic = ArrayList<TrackPointSample>(sorted.size)
        var lastTs = -1L
        var lastDist = -1.0
        var lastSeg = -1

        for (pt in sorted) {
            if (monotonic.isEmpty()) {
                monotonic.add(pt)
                lastTs = pt.timestampMs
                lastDist = pt.cumulativeDistanceMeters
                lastSeg = pt.segmentIndex
            } else {
                val safeTs = maxOf(pt.timestampMs, lastTs)
                val safeDist = maxOf(pt.cumulativeDistanceMeters, lastDist)
                val safeSeg = maxOf(pt.segmentIndex, lastSeg)
                monotonic.add(
                    pt.copy(
                        timestampMs = safeTs,
                        cumulativeDistanceMeters = safeDist,
                        segmentIndex = safeSeg,
                    ),
                )
                lastTs = safeTs
                lastDist = safeDist
                lastSeg = safeSeg
            }
        }
        return monotonic
    }

    private fun resolveSegmentSpeedMps(prev: TrackPointSample, curr: TrackPointSample): Double {
        val reported = curr.speedMps?.takeIf { it.isFinite() && it > 0f }?.toDouble()
        if (reported != null) {
            return reported.coerceIn(0.0, MAX_REASONABLE_SPEED_MPS)
        }
        val dtMs = curr.timestampMs - prev.timestampMs
        val ds = curr.cumulativeDistanceMeters - prev.cumulativeDistanceMeters
        if (dtMs > 0L && ds.isFinite() && ds > 0.0) {
            val computed = ds / (dtMs / 1000.0)
            if (computed.isFinite() && computed > 0.0) {
                return computed.coerceIn(0.0, MAX_REASONABLE_SPEED_MPS)
            }
        }
        return 0.0
    }

    private fun downsampleChartPoints(
        raw: List<ChartSamplePoint>,
        maxSamples: Int,
    ): List<ChartSamplePoint> {
        if (raw.size <= maxSamples) return raw
        val out = ArrayList<ChartSamplePoint>(maxSamples)
        var lastPickedIndex = -1
        for (k in 0 until maxSamples) {
            val rawIndex = ((k.toDouble() / (maxSamples - 1)) * (raw.size - 1))
                .roundToInt()
                .coerceIn(0, raw.lastIndex)
            val safeIndex = if (rawIndex <= lastPickedIndex) {
                (lastPickedIndex + 1).coerceAtMost(raw.lastIndex)
            } else {
                rawIndex
            }
            if (safeIndex != lastPickedIndex) {
                out.add(raw[safeIndex])
                lastPickedIndex = safeIndex
            }
        }
        if (out.lastOrNull() != raw.last()) {
            if (out.size == maxSamples) {
                out[out.lastIndex] = raw.last()
            } else {
                out.add(raw.last())
            }
        }
        return out
    }
}
