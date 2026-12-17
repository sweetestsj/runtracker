package com.robinworld.runtracker.domain.training

import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.domain.gps.GeoMath

data class PrRecordSample(
    val distanceKey: String,
    val targetDistanceMeters: Double,
    val durationMs: Long,
    val isCurrentBest: Boolean = true,
)

data class ThresholdPaceEstimate(
    val thresholdPaceSecPerKm: Double,
    val sourceDistanceKey: String,
    val sourceDurationMs: Long,
)

object ThresholdPaceEstimator {
    const val MIN_THRESHOLD_PACE_SEC_PER_KM = 150.0 // 2:30 /km
    const val MAX_THRESHOLD_PACE_SEC_PER_KM = 720.0 // 12:00 /km

    private data class DistanceSpec(
        val distance: PersonalRecordDistance,
        val factor: Double,
        val priority: Int,
    )

    private val prioritySpecs: Map<PersonalRecordDistance, DistanceSpec> = mapOf(
        PersonalRecordDistance.DIST_10K to DistanceSpec(PersonalRecordDistance.DIST_10K, factor = 1.00, priority = 0),
        PersonalRecordDistance.DIST_5K to DistanceSpec(PersonalRecordDistance.DIST_5K, factor = 1.05, priority = 1),
        PersonalRecordDistance.HALF_MARATHON to DistanceSpec(PersonalRecordDistance.HALF_MARATHON, factor = 0.95, priority = 2),
        PersonalRecordDistance.DIST_1MI to DistanceSpec(PersonalRecordDistance.DIST_1MI, factor = 1.12, priority = 3),
        PersonalRecordDistance.DIST_1K to DistanceSpec(PersonalRecordDistance.DIST_1K, factor = 1.16, priority = 4),
        PersonalRecordDistance.MARATHON to DistanceSpec(PersonalRecordDistance.MARATHON, factor = 0.89, priority = 5),
    )

    fun estimate(records: List<PrRecordSample>): ThresholdPaceEstimate? {
        if (records.isEmpty()) return null

        var bestCandidate: PrRecordSample? = null
        var bestSpec: DistanceSpec? = null

        for (record in records) {
            if (!record.isCurrentBest || record.durationMs <= 0L) continue
            val prDist = PersonalRecordDistance.fromKey(record.distanceKey) ?: continue
            val spec = prioritySpecs[prDist] ?: continue

            val isBetter = when {
                bestSpec == null -> true
                spec.priority < bestSpec.priority -> true
                spec.priority == bestSpec.priority && record.durationMs < bestCandidate!!.durationMs -> true
                else -> false
            }
            if (isBetter) {
                bestCandidate = record
                bestSpec = spec
            }
        }

        val chosen = bestCandidate ?: return null
        val spec = bestSpec ?: return null

        val distanceKm = spec.distance.targetDistanceMeters / GeoMath.METERS_PER_KM
        if (!distanceKm.isFinite() || distanceKm <= 0.0) return null

        val prPaceSecPerKm = (chosen.durationMs.toDouble() / 1000.0) / distanceKm
        val rawThresholdPace = prPaceSecPerKm * spec.factor
        if (!rawThresholdPace.isFinite() || rawThresholdPace <= 0.0) return null

        val clamped = rawThresholdPace.coerceIn(
            MIN_THRESHOLD_PACE_SEC_PER_KM,
            MAX_THRESHOLD_PACE_SEC_PER_KM,
        )

        return ThresholdPaceEstimate(
            thresholdPaceSecPerKm = clamped,
            sourceDistanceKey = spec.distance.key,
            sourceDurationMs = chosen.durationMs,
        )
    }

    fun estimateSecPerKm(records: List<PrRecordSample>): Double? =
        estimate(records)?.thresholdPaceSecPerKm
}
