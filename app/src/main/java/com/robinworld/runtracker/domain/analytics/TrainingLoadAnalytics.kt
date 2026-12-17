package com.robinworld.runtracker.domain.analytics

import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.metrics.PaceZone
import com.robinworld.runtracker.domain.metrics.PaceZoneCalculator
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.domain.training.DailyRunLoad
import com.robinworld.runtracker.domain.training.PmcCalculator
import com.robinworld.runtracker.domain.training.PmcDayPoint
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.floor

enum class PmcRange(val days: Int, val label: String) {
    D30(30, "30d"),
    D90(90, "90d"),
    Y1(365, "1Y"),
}

data class TrainingLoadRunInput(
    val id: Long,
    val startedAtMs: Long,
    val distanceMeters: Double,
    val movingTimeMs: Long,
    val avgPaceSecPerKm: Double? = null,
    val ngpSecPerKm: Double? = null,
    val rtss: Double? = null,
    val trackPoints: List<FilteredTrackPoint> = emptyList(),
)

data class PrWallInput(
    val id: Long,
    val distanceKey: String,
    val runId: Long,
    val durationMs: Long,
    val achievedAtMs: Long,
    val isCurrentBest: Boolean,
    val runTitle: String = "",
)

data class PrWallEntry(
    val id: Long,
    val runId: Long,
    val durationMs: Long,
    val achievedAtMs: Long,
    val avgPaceSecPerKm: Double?,
    val isCurrentBest: Boolean,
    val runTitle: String,
)

data class PrWallItem(
    val distance: PersonalRecordDistance,
    val displayLabel: String,
    val currentBest: PrWallEntry?,
    val history: List<PrWallEntry>,
)

data class WeeklyZoneSlice(
    val zone: PaceZone,
    val durationMs: Long,
    val fraction: Float,
    val percentage: Int,
)

data class WeeklyPaceZoneBucket(
    val weekLabel: String,
    val startEpochDay: Long,
    val endEpochDay: Long,
    val totalMovingMs: Long,
    val slices: List<WeeklyZoneSlice>,
)

data class TrainingLoadSnapshot(
    val todayEpochDay: Long,
    val pmcRange: PmcRange,
    val pmcPoints: List<PmcDayPoint>,
    val pmcSummary: PmcSummary,
    val weeklyPaceZones: List<WeeklyPaceZoneBucket>,
    val prWall: List<PrWallItem>,
)

object TrainingLoadAnalytics {
    const val PACE_ZONE_WEEKS = 8
    private const val MIN_EPOCH_MS = 0L
    private const val MAX_EPOCH_MS = 4_102_444_800_000L // 2100-01-01T00:00:00Z
    private const val MIN_ZONE_OFFSET_SEC = -64_800
    private const val MAX_ZONE_OFFSET_SEC = 64_800

    private val weekAxisFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("M/d", Locale.ROOT)

    fun compute(
        runs: List<TrainingLoadRunInput>,
        personalRecords: List<PrWallInput>,
        thresholdPaceSecPerKm: Double,
        todayEpochDay: Long,
        zoneOffsetSeconds: Int = 0,
        pmcRange: PmcRange = PmcRange.D30,
    ): TrainingLoadSnapshot {
        val safeTodayEpochDay = todayEpochDay.coerceIn(0L, 47_482L)
        val safeOffset = ZoneOffset.ofTotalSeconds(
            zoneOffsetSeconds.coerceIn(MIN_ZONE_OFFSET_SEC, MAX_ZONE_OFFSET_SEC),
        )
        val todayDate = LocalDate.ofEpochDay(safeTodayEpochDay)
        val currentWeekMonday = todayDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

        val (pastRuns, futureRunIds) = partitionRunsByDay(runs, safeTodayEpochDay, safeOffset)

        val (pmcPoints, pmcSummary) = computePmc(
            runs = pastRuns,
            safeOffset = safeOffset,
            todayEpochDay = safeTodayEpochDay,
            pmcRange = pmcRange,
        )

        val weeklyPaceZones = computeWeeklyPaceZones(
            runs = pastRuns,
            thresholdPaceSecPerKm = thresholdPaceSecPerKm,
            currentWeekMonday = currentWeekMonday,
            safeOffset = safeOffset,
        )

        val prWall = buildPrWall(
            records = personalRecords,
            futureRunIds = futureRunIds,
            todayEpochDay = safeTodayEpochDay,
            safeOffset = safeOffset,
        )

        return TrainingLoadSnapshot(
            todayEpochDay = safeTodayEpochDay,
            pmcRange = pmcRange,
            pmcPoints = pmcPoints,
            pmcSummary = pmcSummary,
            weeklyPaceZones = weeklyPaceZones,
            prWall = prWall,
        )
    }

    private fun computePmc(
        runs: List<TrainingLoadRunInput>,
        safeOffset: ZoneOffset,
        todayEpochDay: Long,
        pmcRange: PmcRange,
    ): Pair<List<PmcDayPoint>, PmcSummary> {
        val dailyLoads = ArrayList<DailyRunLoad>(runs.size)
        for (run in runs) {
            val cleanRtss = run.rtss?.takeIf { it.isFinite() && it > 0.0 } ?: continue
            val safeMs = run.startedAtMs.coerceIn(MIN_EPOCH_MS, MAX_EPOCH_MS)
            val epochDay = Instant.ofEpochMilli(safeMs)
                .atOffset(safeOffset)
                .toLocalDate()
                .toEpochDay()
            if (epochDay <= todayEpochDay) {
                dailyLoads.add(DailyRunLoad(epochDay = epochDay, rtss = cleanRtss))
            }
        }

        if (dailyLoads.isEmpty()) {
            return emptyList<PmcDayPoint>() to PmcSummary(
                ctl = 0.0,
                atl = 0.0,
                tsb = 0.0,
                formStatus = FormStatus.NO_DATA,
                hasData = false,
            )
        }

        val fullSeries = PmcCalculator.calculateDailySeries(
            dailyLoads = dailyLoads,
            endEpochDay = todayEpochDay,
        )
        val latest = fullSeries.lastOrNull() ?: return emptyList<PmcDayPoint>() to PmcSummary(
            ctl = 0.0,
            atl = 0.0,
            tsb = 0.0,
            formStatus = FormStatus.NO_DATA,
            hasData = false,
        )

        val windowStartDay = todayEpochDay - (pmcRange.days - 1).toLong()
        val sliced = fullSeries.filter { it.epochDay >= windowStartDay }
        val summary = PmcSummary(
            ctl = latest.ctl,
            atl = latest.atl,
            tsb = latest.tsb,
            formStatus = DashboardAnalytics.classifyFormStatus(latest.tsb),
            hasData = true,
        )
        return sliced to summary
    }

    private fun computeWeeklyPaceZones(
        runs: List<TrainingLoadRunInput>,
        thresholdPaceSecPerKm: Double,
        currentWeekMonday: LocalDate,
        safeOffset: ZoneOffset,
    ): List<WeeklyPaceZoneBucket> {
        val weekMondays = (PACE_ZONE_WEEKS - 1 downTo 0).map { offset ->
            currentWeekMonday.minusWeeks(offset.toLong())
        }
        val oldestWeekDay = weekMondays.first().toEpochDay()
        val newestWeekDay = weekMondays.last().plusDays(6L).toEpochDay()

        val durationsByWeek = Array(PACE_ZONE_WEEKS) {
            LongArray(PaceZone.entries.size)
        }

        for (run in runs) {
            val safeMs = run.startedAtMs.coerceIn(MIN_EPOCH_MS, MAX_EPOCH_MS)
            val epochDay = Instant.ofEpochMilli(safeMs)
                .atOffset(safeOffset)
                .toLocalDate()
                .toEpochDay()
            if (epochDay < oldestWeekDay || epochDay > newestWeekDay) continue

            val weekIdx = ((epochDay - oldestWeekDay) / 7L).toInt()
            if (weekIdx !in 0 until PACE_ZONE_WEEKS) continue

            val runZones = computeRunZoneDurations(run, thresholdPaceSecPerKm)
            for (zone in PaceZone.entries) {
                val addMs = runZones[zone] ?: 0L
                if (addMs > 0L) {
                    durationsByWeek[weekIdx][zone.ordinal] += addMs
                }
            }
        }

        return weekMondays.mapIndexed { idx, monday ->
            val startDay = monday.toEpochDay()
            val endDay = monday.plusDays(6L).toEpochDay()
            val counts = durationsByWeek[idx]
            val totalMs = counts.sum()
            val slices = buildNormalizedZoneSlices(counts, totalMs)
            WeeklyPaceZoneBucket(
                weekLabel = monday.format(weekAxisFormatter),
                startEpochDay = startDay,
                endEpochDay = endDay,
                totalMovingMs = totalMs,
                slices = slices,
            )
        }
    }

    private fun computeRunZoneDurations(
        run: TrainingLoadRunInput,
        thresholdPaceSecPerKm: Double,
    ): Map<PaceZone, Long> {
        if (run.trackPoints.size >= 2) {
            val fromTrack = PaceZoneCalculator.computeTimeInZones(run.trackPoints, thresholdPaceSecPerKm)
            if (fromTrack.values.sum() > 0L) {
                return fromTrack
            }
        }

        val cleanMovingMs = run.movingTimeMs.coerceAtLeast(0L)
        if (cleanMovingMs <= 0L) return emptyMap()

        val speedMps = resolveFallbackSpeedMps(run)
        val zone = PaceZoneCalculator.classifySpeed(speedMps, thresholdPaceSecPerKm)
        return mapOf(zone to cleanMovingMs)
    }

    private fun resolveFallbackSpeedMps(run: TrainingLoadRunInput): Double {
        val avgPace = run.avgPaceSecPerKm?.takeIf { it.isFinite() && it > 0.0 }
        if (avgPace != null) return GeoMath.METERS_PER_KM / avgPace

        val ngp = run.ngpSecPerKm?.takeIf { it.isFinite() && it > 0.0 }
        if (ngp != null) return GeoMath.METERS_PER_KM / ngp

        if (run.distanceMeters.isFinite() && run.distanceMeters > 0.0 && run.movingTimeMs > 0L) {
            return run.distanceMeters / (run.movingTimeMs / 1000.0)
        }
        return 0.0
    }

    private fun buildNormalizedZoneSlices(
        counts: LongArray,
        totalMs: Long,
    ): List<WeeklyZoneSlice> {
        if (totalMs <= 0L) {
            return PaceZone.entries.map { zone ->
                WeeklyZoneSlice(
                    zone = zone,
                    durationMs = 0L,
                    fraction = 0f,
                    percentage = 0,
                )
            }
        }

        val exactFractions = DoubleArray(PaceZone.entries.size)
        val floorPct = IntArray(PaceZone.entries.size)
        val remainders = DoubleArray(PaceZone.entries.size)

        for (i in PaceZone.entries.indices) {
            val d = counts[i].coerceAtLeast(0L)
            exactFractions[i] = d.toDouble() / totalMs.toDouble()
            val exactPct = exactFractions[i] * 100.0
            floorPct[i] = floor(exactPct).toInt().coerceIn(0, 100)
            remainders[i] = exactPct - floorPct[i]
        }

        val remainingPct = (100 - floorPct.sum()).coerceAtLeast(0)
        if (remainingPct > 0) {
            val rankedIndices = PaceZone.entries.indices
                .filter { counts[it] > 0L }
                .sortedWith(compareByDescending<Int> { remainders[it] }.thenBy { it })
            for (k in 0 until minOf(remainingPct, rankedIndices.size)) {
                floorPct[rankedIndices[k]] += 1
            }
        }

        return PaceZone.entries.mapIndexed { idx, zone ->
            WeeklyZoneSlice(
                zone = zone,
                durationMs = counts[idx],
                fraction = exactFractions[idx].toFloat().coerceIn(0f, 1f),
                percentage = floorPct[idx],
            )
        }
    }

    private fun partitionRunsByDay(
        runs: List<TrainingLoadRunInput>,
        todayEpochDay: Long,
        safeOffset: ZoneOffset,
    ): Pair<List<TrainingLoadRunInput>, Set<Long>> {
        val past = ArrayList<TrainingLoadRunInput>(runs.size)
        val futureIds = HashSet<Long>()
        for (run in runs) {
            val safeMs = run.startedAtMs.coerceIn(MIN_EPOCH_MS, MAX_EPOCH_MS)
            val epochDay = Instant.ofEpochMilli(safeMs)
                .atOffset(safeOffset)
                .toLocalDate()
                .toEpochDay()
            if (epochDay <= todayEpochDay) {
                past.add(run)
            } else {
                futureIds.add(run.id)
            }
        }
        return past to futureIds
    }

    private fun buildPrWall(
        records: List<PrWallInput>,
        futureRunIds: Set<Long>,
        todayEpochDay: Long,
        safeOffset: ZoneOffset,
    ): List<PrWallItem> {
        val grouped = HashMap<PersonalRecordDistance, MutableList<PrWallEntry>>()

        for (record in records) {
            if (record.durationMs <= 0L || record.runId <= 0L) continue
            if (record.runId in futureRunIds) continue
            val prDist = PersonalRecordDistance.fromKey(record.distanceKey) ?: continue
            val safeAchievedMs = record.achievedAtMs.coerceIn(MIN_EPOCH_MS, MAX_EPOCH_MS)
            val achievedDay = Instant.ofEpochMilli(safeAchievedMs)
                .atOffset(safeOffset)
                .toLocalDate()
                .toEpochDay()
            if (achievedDay > todayEpochDay) continue

            val pace = UnitFormatter.computeSplitPaceSecPerKm(
                distanceMeters = prDist.targetDistanceMeters,
                durationMs = record.durationMs,
            )
            grouped.getOrPut(prDist) { ArrayList() }.add(
                PrWallEntry(
                    id = record.id,
                    runId = record.runId,
                    durationMs = record.durationMs,
                    achievedAtMs = safeAchievedMs,
                    avgPaceSecPerKm = pace,
                    isCurrentBest = record.isCurrentBest,
                    runTitle = record.runTitle,
                ),
            )
        }

        return PersonalRecordDistance.entries.map { dist ->
            val rawEntries = grouped[dist].orEmpty()
            val chronologicalHistory = rawEntries.sortedWith(
                compareBy<PrWallEntry> { it.achievedAtMs }
                    .thenBy { it.durationMs }
                    .thenBy { it.id },
            )
            val bestComparator = Comparator<Int> { a, b ->
                val ea = chronologicalHistory[a]
                val eb = chronologicalHistory[b]
                compareValuesBy(ea, eb, { it.durationMs }, { it.achievedAtMs }, { it.id })
            }
            val bestIdx = chronologicalHistory.indices
                .filter { chronologicalHistory[it].isCurrentBest }
                .minWithOrNull(bestComparator)
                ?: chronologicalHistory.indices.minWithOrNull(bestComparator)

            val normalizedHistory = chronologicalHistory.mapIndexed { idx, entry ->
                entry.copy(isCurrentBest = idx == bestIdx)
            }
            val currentBest = bestIdx?.let { normalizedHistory[it] }

            PrWallItem(
                distance = dist,
                displayLabel = formatPrWallLabel(dist),
                currentBest = currentBest,
                history = normalizedHistory,
            )
        }
    }

    fun formatPrWallLabel(distance: PersonalRecordDistance): String = when (distance) {
        PersonalRecordDistance.DIST_400M -> "400m"
        PersonalRecordDistance.DIST_1K -> "1K"
        PersonalRecordDistance.DIST_1MI -> "1 Mile"
        PersonalRecordDistance.DIST_5K -> "5K"
        PersonalRecordDistance.DIST_10K -> "10K"
        PersonalRecordDistance.HALF_MARATHON -> "Half Marathon"
        PersonalRecordDistance.MARATHON -> "Marathon"
    }
}
