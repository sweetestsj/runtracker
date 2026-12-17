package com.robinworld.runtracker.domain.training

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

data class DailyRunLoad(
    val epochDay: Long,
    val rtss: Double,
)

data class TimestampedRunLoad(
    val startedAtMs: Long,
    val rtss: Double,
)

data class PmcDayPoint(
    val epochDay: Long,
    val dailyRtss: Double,
    val ctl: Double,
    val atl: Double,
    val tsb: Double,
)

object PmcCalculator {
    const val CTL_TIME_CONSTANT_DAYS = 42.0
    const val ATL_TIME_CONSTANT_DAYS = 7.0
    private const val MAX_SERIES_SPAN_DAYS = 36_500L

    fun calculateFromTimestamps(
        runs: List<TimestampedRunLoad>,
        zoneId: ZoneId = ZoneOffset.UTC,
        endEpochDay: Long? = null,
    ): List<PmcDayPoint> {
        if (runs.isEmpty()) return emptyList()
        val dailyLoads = runs.map { run ->
            val epochDay = Instant.ofEpochMilli(run.startedAtMs)
                .atZone(zoneId)
                .toLocalDate()
                .toEpochDay()
            DailyRunLoad(epochDay = epochDay, rtss = run.rtss)
        }
        return calculateDailySeries(dailyLoads = dailyLoads, endEpochDay = endEpochDay)
    }

    fun calculateDailySeries(
        dailyLoads: List<DailyRunLoad>,
        endEpochDay: Long? = null,
    ): List<PmcDayPoint> {
        if (dailyLoads.isEmpty()) return emptyList()

        val rtssByDay = HashMap<Long, Double>()
        var minDay = Long.MAX_VALUE
        var maxDay = Long.MIN_VALUE

        for (load in dailyLoads) {
            val cleanRtss = if (load.rtss.isFinite() && load.rtss > 0.0) load.rtss else 0.0
            rtssByDay[load.epochDay] = (rtssByDay[load.epochDay] ?: 0.0) + cleanRtss
            if (load.epochDay < minDay) minDay = load.epochDay
            if (load.epochDay > maxDay) maxDay = load.epochDay
        }

        if (endEpochDay != null && endEpochDay > maxDay) {
            maxDay = endEpochDay
        }

        val boundedStartDay = if (maxDay - minDay > MAX_SERIES_SPAN_DAYS) {
            maxDay - MAX_SERIES_SPAN_DAYS
        } else {
            minDay
        }

        val totalDays = (maxDay - boundedStartDay + 1L).toInt()
        val result = ArrayList<PmcDayPoint>(totalDays)

        var prevCtl = 0.0
        var prevAtl = 0.0

        for (day in boundedStartDay..maxDay) {
            val dailyRtss = rtssByDay[day] ?: 0.0
            val tsb = prevCtl - prevAtl
            val ctl = prevCtl + (dailyRtss - prevCtl) / CTL_TIME_CONSTANT_DAYS
            val atl = prevAtl + (dailyRtss - prevAtl) / ATL_TIME_CONSTANT_DAYS

            result.add(
                PmcDayPoint(
                    epochDay = day,
                    dailyRtss = dailyRtss,
                    ctl = ctl,
                    atl = atl,
                    tsb = tsb,
                ),
            )
            prevCtl = ctl
            prevAtl = atl
        }

        return result
    }
}
