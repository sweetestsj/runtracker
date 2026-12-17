package com.robinworld.runtracker.domain.analytics

import com.robinworld.runtracker.domain.training.DailyRunLoad
import com.robinworld.runtracker.domain.training.PmcCalculator
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.roundToInt

enum class VolumeRange {
    W4,
    W12,
    Y1,
}

enum class FormStatus(val label: String) {
    FRESH("Fresh"),
    OPTIMAL("Optimal"),
    PRODUCTIVE("Productive"),
    FATIGUED("Fatigued"),
    OVERREACHING("Overreaching"),
    NO_DATA("No Data"),
}

data class RunSummaryInput(
    val id: Long,
    val startedAtMs: Long,
    val distanceMeters: Double,
    val movingTimeMs: Long,
    val rtss: Double? = null,
)

data class WeeklySummary(
    val weekStartEpochDay: Long,
    val weekEndEpochDay: Long,
    val weeklyDistanceMeters: Double,
    val weeklyGoalMeters: Double,
    val goalProgressFraction: Float,
    val goalProgressPercent: Int,
    val weeklyMovingTimeMs: Long,
    val weeklyRunCount: Int,
)

data class StreakSummary(
    val currentStreakDays: Int,
    val longestStreakDays: Int,
)

data class VolumeBucket(
    val label: String,
    val startEpochDay: Long,
    val endEpochDay: Long,
    val distanceMeters: Double,
    val runCount: Int,
    val isCurrentPeriod: Boolean,
)

data class HeatmapDay(
    val epochDay: Long,
    val distanceMeters: Double,
    val runCount: Int,
    val intensityLevel: Int,
    val isFuture: Boolean,
)

data class PmcSummary(
    val ctl: Double,
    val atl: Double,
    val tsb: Double,
    val formStatus: FormStatus,
    val hasData: Boolean,
)

data class DashboardSnapshot(
    val todayEpochDay: Long,
    val weeklySummary: WeeklySummary,
    val streak: StreakSummary,
    val volumeRange: VolumeRange,
    val volumeBuckets: List<VolumeBucket>,
    val heatmapDays: List<HeatmapDay>,
    val pmcSummary: PmcSummary,
    val totalRunCount: Int,
)

object DashboardAnalytics {
    const val HEATMAP_WEEKS = 16
    const val HEATMAP_DAYS = HEATMAP_WEEKS * 7 // 112 days
    private const val MIN_EPOCH_MS = 0L
    private const val MAX_EPOCH_MS = 4_102_444_800_000L // 2100-01-01T00:00:00Z
    private const val MIN_ZONE_OFFSET_SEC = -64_800 // -18h
    private const val MAX_ZONE_OFFSET_SEC = 64_800 // +18h

    private val weekLabelMediumFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d", Locale.ROOT)
    private val weekLabelCompactFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("M/d", Locale.ROOT)
    private val monthLabelFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM", Locale.ROOT)

    private data class DayAggregate(
        var distanceMeters: Double = 0.0,
        var movingTimeMs: Long = 0L,
        var runCount: Int = 0,
        var rtssSum: Double = 0.0,
        var hasValidRtss: Boolean = false,
        var hasActivity: Boolean = false,
    )

    fun compute(
        runs: List<RunSummaryInput>,
        weeklyGoalMeters: Double,
        todayEpochDay: Long,
        zoneOffsetSeconds: Int = 0,
        volumeRange: VolumeRange = VolumeRange.W4,
    ): DashboardSnapshot {
        val safeTodayEpochDay = todayEpochDay.coerceIn(0L, 47_482L) // 1970..2100
        val safeZoneOffset = ZoneOffset.ofTotalSeconds(
            zoneOffsetSeconds.coerceIn(MIN_ZONE_OFFSET_SEC, MAX_ZONE_OFFSET_SEC),
        )
        val todayDate = LocalDate.ofEpochDay(safeTodayEpochDay)
        val currentWeekMonday = todayDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val currentWeekSunday = currentWeekMonday.plusDays(6L)
        val weekStartDay = currentWeekMonday.toEpochDay()
        val weekEndDay = currentWeekSunday.toEpochDay()

        val aggregatesByDay = HashMap<Long, DayAggregate>()
        var validTotalRunCount = 0

        for (run in runs) {
            val cleanDist = if (run.distanceMeters.isFinite() && run.distanceMeters >= 0.0) {
                run.distanceMeters
            } else {
                0.0
            }
            val cleanMovingMs = run.movingTimeMs.coerceAtLeast(0L)
            val cleanRtss = run.rtss?.takeIf { it.isFinite() && it >= 0.0 }
            val safeStartedAtMs = run.startedAtMs.coerceIn(MIN_EPOCH_MS, MAX_EPOCH_MS)
            val epochDay = Instant.ofEpochMilli(safeStartedAtMs)
                .atOffset(safeZoneOffset)
                .toLocalDate()
                .toEpochDay()
            if (epochDay > safeTodayEpochDay) continue

            val agg = aggregatesByDay.getOrPut(epochDay) { DayAggregate() }
            agg.distanceMeters += cleanDist
            agg.movingTimeMs += cleanMovingMs
            agg.runCount += 1
            if (cleanRtss != null) {
                agg.rtssSum += cleanRtss
                agg.hasValidRtss = true
            }
            if (cleanDist > 0.0 || cleanMovingMs > 0L) {
                agg.hasActivity = true
            }
            validTotalRunCount += 1
        }

        val weeklySummary = computeWeeklySummary(
            aggregatesByDay = aggregatesByDay,
            weekStartDay = weekStartDay,
            weekEndDay = weekEndDay,
            weeklyGoalMeters = weeklyGoalMeters,
        )

        val streak = computeStreaks(
            aggregatesByDay = aggregatesByDay,
            todayEpochDay = safeTodayEpochDay,
        )

        val volumeBuckets = computeVolumeBuckets(
            aggregatesByDay = aggregatesByDay,
            todayDate = todayDate,
            currentWeekMonday = currentWeekMonday,
            volumeRange = volumeRange,
        )

        val heatmapDays = computeHeatmap(
            aggregatesByDay = aggregatesByDay,
            currentWeekMonday = currentWeekMonday,
            todayEpochDay = safeTodayEpochDay,
        )

        val pmcSummary = computePmcSummary(
            aggregatesByDay = aggregatesByDay,
            todayEpochDay = safeTodayEpochDay,
        )

        return DashboardSnapshot(
            todayEpochDay = safeTodayEpochDay,
            weeklySummary = weeklySummary,
            streak = streak,
            volumeRange = volumeRange,
            volumeBuckets = volumeBuckets,
            heatmapDays = heatmapDays,
            pmcSummary = pmcSummary,
            totalRunCount = validTotalRunCount,
        )
    }

    private fun computeWeeklySummary(
        aggregatesByDay: Map<Long, DayAggregate>,
        weekStartDay: Long,
        weekEndDay: Long,
        weeklyGoalMeters: Double,
    ): WeeklySummary {
        var weeklyDist = 0.0
        var weeklyMovingMs = 0L
        var weeklyCount = 0

        for (day in weekStartDay..weekEndDay) {
            val agg = aggregatesByDay[day] ?: continue
            weeklyDist += agg.distanceMeters
            weeklyMovingMs += agg.movingTimeMs
            weeklyCount += agg.runCount
        }

        val safeGoal = if (weeklyGoalMeters.isFinite() && weeklyGoalMeters > 0.0) {
            weeklyGoalMeters
        } else {
            0.0
        }
        val fraction = if (safeGoal > 0.0) {
            (weeklyDist / safeGoal).toFloat().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
        } else {
            0f
        }
        val percent = if (safeGoal > 0.0) {
            ((weeklyDist / safeGoal) * 100.0).roundToInt().coerceAtLeast(0)
        } else {
            0
        }

        return WeeklySummary(
            weekStartEpochDay = weekStartDay,
            weekEndEpochDay = weekEndDay,
            weeklyDistanceMeters = weeklyDist,
            weeklyGoalMeters = safeGoal,
            goalProgressFraction = fraction,
            goalProgressPercent = percent,
            weeklyMovingTimeMs = weeklyMovingMs,
            weeklyRunCount = weeklyCount,
        )
    }

    private fun computeStreaks(
        aggregatesByDay: Map<Long, DayAggregate>,
        todayEpochDay: Long,
    ): StreakSummary {
        val activeDays = aggregatesByDay.entries
            .asSequence()
            .filter { (day, agg) -> day <= todayEpochDay && agg.hasActivity }
            .map { it.key }
            .toHashSet()

        if (activeDays.isEmpty()) {
            return StreakSummary(currentStreakDays = 0, longestStreakDays = 0)
        }

        // Current streak uses today as anchor if run exists today, otherwise yesterday (grace period)
        var cursor = when {
            todayEpochDay in activeDays -> todayEpochDay
            (todayEpochDay - 1L) in activeDays -> todayEpochDay - 1L
            else -> Long.MIN_VALUE
        }
        var currentStreak = 0
        while (cursor != Long.MIN_VALUE && cursor in activeDays) {
            currentStreak += 1
            cursor -= 1L
        }

        val sortedDays = activeDays.sorted()
        var longest = 0
        var runLength = 0
        var prevDay: Long? = null
        for (day in sortedDays) {
            runLength = if (prevDay != null && day == prevDay + 1L) {
                runLength + 1
            } else {
                1
            }
            if (runLength > longest) {
                longest = runLength
            }
            prevDay = day
        }

        return StreakSummary(
            currentStreakDays = currentStreak,
            longestStreakDays = longest,
        )
    }

    private fun computeVolumeBuckets(
        aggregatesByDay: Map<Long, DayAggregate>,
        todayDate: LocalDate,
        currentWeekMonday: LocalDate,
        volumeRange: VolumeRange,
    ): List<VolumeBucket> {
        return when (volumeRange) {
            VolumeRange.W4 -> buildWeekBuckets(
                aggregatesByDay = aggregatesByDay,
                currentWeekMonday = currentWeekMonday,
                weekCount = 4,
                formatter = weekLabelMediumFormatter,
            )

            VolumeRange.W12 -> buildWeekBuckets(
                aggregatesByDay = aggregatesByDay,
                currentWeekMonday = currentWeekMonday,
                weekCount = 12,
                formatter = weekLabelCompactFormatter,
            )

            VolumeRange.Y1 -> buildMonthBuckets(
                aggregatesByDay = aggregatesByDay,
                todayDate = todayDate,
                monthCount = 12,
            )
        }
    }

    private fun buildWeekBuckets(
        aggregatesByDay: Map<Long, DayAggregate>,
        currentWeekMonday: LocalDate,
        weekCount: Int,
        formatter: DateTimeFormatter,
    ): List<VolumeBucket> {
        val buckets = ArrayList<VolumeBucket>(weekCount)
        for (offset in (weekCount - 1) downTo 0) {
            val start = currentWeekMonday.minusWeeks(offset.toLong())
            val end = start.plusDays(6L)
            val startDay = start.toEpochDay()
            val endDay = end.toEpochDay()

            var dist = 0.0
            var count = 0
            for (d in startDay..endDay) {
                val agg = aggregatesByDay[d] ?: continue
                dist += agg.distanceMeters
                count += agg.runCount
            }

            buckets.add(
                VolumeBucket(
                    label = start.format(formatter),
                    startEpochDay = startDay,
                    endEpochDay = endDay,
                    distanceMeters = dist,
                    runCount = count,
                    isCurrentPeriod = offset == 0,
                ),
            )
        }
        return buckets
    }

    private fun buildMonthBuckets(
        aggregatesByDay: Map<Long, DayAggregate>,
        todayDate: LocalDate,
        monthCount: Int,
    ): List<VolumeBucket> {
        val currentMonth = YearMonth.from(todayDate)
        val buckets = ArrayList<VolumeBucket>(monthCount)
        for (offset in (monthCount - 1) downTo 0) {
            val ym = currentMonth.minusMonths(offset.toLong())
            val startDay = ym.atDay(1).toEpochDay()
            val endDay = ym.atEndOfMonth().toEpochDay()

            var dist = 0.0
            var count = 0
            for ((day, agg) in aggregatesByDay) {
                if (day in startDay..endDay) {
                    dist += agg.distanceMeters
                    count += agg.runCount
                }
            }

            buckets.add(
                VolumeBucket(
                    label = ym.atDay(1).format(monthLabelFormatter),
                    startEpochDay = startDay,
                    endEpochDay = endDay,
                    distanceMeters = dist,
                    runCount = count,
                    isCurrentPeriod = offset == 0,
                ),
            )
        }
        return buckets
    }

    private fun computeHeatmap(
        aggregatesByDay: Map<Long, DayAggregate>,
        currentWeekMonday: LocalDate,
        todayEpochDay: Long,
    ): List<HeatmapDay> {
        val gridStartDay = currentWeekMonday.minusWeeks((HEATMAP_WEEKS - 1).toLong()).toEpochDay()
        val gridEndDay = currentWeekMonday.plusDays(6L).toEpochDay()

        var maxDist = 0.0
        for (day in gridStartDay..todayEpochDay.coerceAtMost(gridEndDay)) {
            val d = aggregatesByDay[day]?.distanceMeters ?: 0.0
            if (d > maxDist) maxDist = d
        }

        val result = ArrayList<HeatmapDay>(HEATMAP_DAYS)
        for (day in gridStartDay..gridEndDay) {
            val isFuture = day > todayEpochDay
            if (isFuture) {
                result.add(
                    HeatmapDay(
                        epochDay = day,
                        distanceMeters = 0.0,
                        runCount = 0,
                        intensityLevel = 0,
                        isFuture = true,
                    ),
                )
            } else {
                val agg = aggregatesByDay[day]
                val dist = agg?.distanceMeters ?: 0.0
                val count = agg?.runCount ?: 0
                val hasActivity = agg?.hasActivity == true
                val level = when {
                    !hasActivity || count <= 0 -> 0
                    maxDist <= 0.0 || dist <= 0.0 -> 1
                    else -> {
                        val ratio = dist / maxDist
                        when {
                            ratio <= 0.25 -> 1
                            ratio <= 0.50 -> 2
                            ratio <= 0.75 -> 3
                            else -> 4
                        }
                    }
                }
                result.add(
                    HeatmapDay(
                        epochDay = day,
                        distanceMeters = dist,
                        runCount = count,
                        intensityLevel = level,
                        isFuture = false,
                    ),
                )
            }
        }
        return result
    }

    private fun computePmcSummary(
        aggregatesByDay: Map<Long, DayAggregate>,
        todayEpochDay: Long,
    ): PmcSummary {
        val loads = aggregatesByDay.entries
            .asSequence()
            .filter { (day, agg) -> day <= todayEpochDay && agg.hasValidRtss }
            .map { (day, agg) -> DailyRunLoad(epochDay = day, rtss = agg.rtssSum) }
            .toList()

        if (loads.isEmpty()) {
            return PmcSummary(
                ctl = 0.0,
                atl = 0.0,
                tsb = 0.0,
                formStatus = FormStatus.NO_DATA,
                hasData = false,
            )
        }

        val series = PmcCalculator.calculateDailySeries(
            dailyLoads = loads,
            endEpochDay = todayEpochDay,
        )
        val latest = series.lastOrNull() ?: return PmcSummary(
            ctl = 0.0,
            atl = 0.0,
            tsb = 0.0,
            formStatus = FormStatus.NO_DATA,
            hasData = false,
        )

        return PmcSummary(
            ctl = latest.ctl,
            atl = latest.atl,
            tsb = latest.tsb,
            formStatus = classifyFormStatus(latest.tsb),
            hasData = true,
        )
    }

    fun classifyFormStatus(tsb: Double): FormStatus {
        if (!tsb.isFinite()) return FormStatus.NO_DATA
        return when {
            tsb > 10.0 -> FormStatus.FRESH
            tsb > -5.0 -> FormStatus.OPTIMAL
            tsb > -15.0 -> FormStatus.PRODUCTIVE
            tsb >= -25.0 -> FormStatus.FATIGUED
            else -> FormStatus.OVERREACHING
        }
    }
}
