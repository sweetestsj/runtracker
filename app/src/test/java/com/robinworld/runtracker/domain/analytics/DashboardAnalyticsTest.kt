package com.robinworld.runtracker.domain.analytics

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardAnalyticsTest {

    private fun epochMsAtUtcDay(day: LocalDate, hour: Int = 8): Long {
        return day.atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    }

    @Test
    fun `empty runs produce zero weekly progress zero streak 112 empty heatmap days and NO_DATA PMC`() {
        val today = LocalDate.of(2025, 3, 12) // Wednesday
        val snapshot = DashboardAnalytics.compute(
            runs = emptyList(),
            weeklyGoalMeters = 30_000.0,
            todayEpochDay = today.toEpochDay(),
            zoneOffsetSeconds = 0,
            volumeRange = VolumeRange.W4,
        )

        assertEquals(0.0, snapshot.weeklySummary.weeklyDistanceMeters, 0.001)
        assertEquals(0f, snapshot.weeklySummary.goalProgressFraction, 0.0001f)
        assertEquals(0, snapshot.weeklySummary.goalProgressPercent)
        assertEquals(0L, snapshot.weeklySummary.weeklyMovingTimeMs)
        assertEquals(0, snapshot.weeklySummary.weeklyRunCount)

        assertEquals(0, snapshot.streak.currentStreakDays)
        assertEquals(0, snapshot.streak.longestStreakDays)

        assertEquals(4, snapshot.volumeBuckets.size)
        assertTrue(snapshot.volumeBuckets.all { it.distanceMeters == 0.0 && it.runCount == 0 })
        assertTrue(snapshot.volumeBuckets.last().isCurrentPeriod)

        assertEquals(DashboardAnalytics.HEATMAP_DAYS, snapshot.heatmapDays.size)
        assertTrue(snapshot.heatmapDays.all { it.intensityLevel == 0 && it.runCount == 0 })

        assertEquals(FormStatus.NO_DATA, snapshot.pmcSummary.formStatus)
        assertFalse(snapshot.pmcSummary.hasData)
    }

    @Test
    fun `weekly ISO Mon-Sun bounds streaks yesterday-grace and invalid goals calculate accurately`() {
        val wednesday = LocalDate.of(2025, 3, 12)
        val tuesday = wednesday.minusDays(1) // Mar 11
        val monday = wednesday.minusDays(2) // Mar 10 (start of ISO week)
        val prevSunday = wednesday.minusDays(3) // Mar 9 (previous ISO week!)
        val earlier1 = LocalDate.of(2025, 2, 1)
        val earlier2 = LocalDate.of(2025, 2, 2)
        val earlier3 = LocalDate.of(2025, 2, 3)
        val earlier4 = LocalDate.of(2025, 2, 4)

        val runs = listOf(
            // 4-day historical streak in Feb
            RunSummaryInput(1L, epochMsAtUtcDay(earlier1), 5_000.0, 1_500_000L, rtss = 40.0),
            RunSummaryInput(2L, epochMsAtUtcDay(earlier2), 5_000.0, 1_500_000L, rtss = 40.0),
            RunSummaryInput(3L, epochMsAtUtcDay(earlier3), 5_000.0, 1_500_000L, rtss = 40.0),
            RunSummaryInput(4L, epochMsAtUtcDay(earlier4), 5_000.0, 1_500_000L, rtss = 40.0),
            // Current streak: Sun + Mon + two runs on Tue (yesterday grace; no run yet on Wed)
            RunSummaryInput(5L, epochMsAtUtcDay(prevSunday), 8_000.0, 2_400_000L, rtss = 55.0),
            RunSummaryInput(6L, epochMsAtUtcDay(monday), 10_000.0, 3_000_000L, rtss = 70.0),
            RunSummaryInput(7L, epochMsAtUtcDay(tuesday, hour = 7), 12_000.0, 3_600_000L, rtss = 85.0),
            RunSummaryInput(8L, epochMsAtUtcDay(tuesday, hour = 18), 3_000.0, 900_000L, rtss = 20.0),
        )

        val snapshot = DashboardAnalytics.compute(
            runs = runs,
            weeklyGoalMeters = 20_000.0,
            todayEpochDay = wednesday.toEpochDay(),
            zoneOffsetSeconds = 0,
            volumeRange = VolumeRange.W4,
        )

        // Only Monday + Tuesday (10km + 12km + 3km = 25km) count in current ISO week!
        assertEquals(25_000.0, snapshot.weeklySummary.weeklyDistanceMeters, 0.001)
        assertEquals(7_500_000L, snapshot.weeklySummary.weeklyMovingTimeMs)
        assertEquals(3, snapshot.weeklySummary.weeklyRunCount)
        assertEquals(1.0f, snapshot.weeklySummary.goalProgressFraction, 0.0001f)
        assertEquals(125, snapshot.weeklySummary.goalProgressPercent)

        // Current streak = 3 days (Sun, Mon, Tue) even with two runs on Tue and zero on Wed!
        assertEquals(3, snapshot.streak.currentStreakDays)
        assertEquals(4, snapshot.streak.longestStreakDays)

        // Gap of 2 days (no run yesterday or today) resets current streak to 0
        val friday = wednesday.plusDays(2) // Mar 14
        val brokenStreakSnap = DashboardAnalytics.compute(
            runs = runs,
            weeklyGoalMeters = 0.0,
            todayEpochDay = friday.toEpochDay(),
            zoneOffsetSeconds = 0,
        )
        assertEquals(0, brokenStreakSnap.streak.currentStreakDays)
        assertEquals(4, brokenStreakSnap.streak.longestStreakDays)
        assertEquals(0f, brokenStreakSnap.weeklySummary.goalProgressFraction, 0.0001f)
        assertEquals(0, brokenStreakSnap.weeklySummary.goalProgressPercent)

        // NaN / negative goal fails closed cleanly
        val nanGoalSnap = DashboardAnalytics.compute(
            runs = runs,
            weeklyGoalMeters = Double.NaN,
            todayEpochDay = wednesday.toEpochDay(),
        )
        assertEquals(0.0, nanGoalSnap.weeklySummary.weeklyGoalMeters, 0.001)
        assertEquals(0, nanGoalSnap.weeklySummary.goalProgressPercent)
    }

    @Test
    fun `volume buckets W4 W12 Y1 heatmap intensity levels zone offset and PMC status compute deterministically`() {
        val today = LocalDate.of(2025, 4, 9) // Wednesday
        val runs = listOf(
            // 15km yesterday -> highest intensity level 4
            RunSummaryInput(1L, epochMsAtUtcDay(today.minusDays(1)), 15_000.0, 4_200_000L, rtss = 120.0),
            // 10km 3 days ago -> 10/15 = 0.67 -> level 3
            RunSummaryInput(2L, epochMsAtUtcDay(today.minusDays(3)), 10_000.0, 3_000_000L, rtss = 80.0),
            // 6km 10 days ago -> 6/15 = 0.40 -> level 2
            RunSummaryInput(3L, epochMsAtUtcDay(today.minusDays(10)), 6_000.0, 1_800_000L, rtss = 50.0),
            // 3km 20 days ago -> 3/15 = 0.20 -> level 1
            RunSummaryInput(4L, epochMsAtUtcDay(today.minusDays(20)), 3_000.0, 900_000L, rtss = 25.0),
            // Run from 6 months ago for Y1 bucket verification
            RunSummaryInput(5L, epochMsAtUtcDay(LocalDate.of(2024, 11, 15)), 20_000.0, 6_000_000L, rtss = 130.0),
            // Corrupt/negative fields must sanitize safely
            RunSummaryInput(6L, -500L, Double.NaN, -100L, rtss = Double.POSITIVE_INFINITY),
        )

        val w4 = DashboardAnalytics.compute(runs, 40_000.0, today.toEpochDay(), 0, VolumeRange.W4)
        val w12 = DashboardAnalytics.compute(runs, 40_000.0, today.toEpochDay(), 0, VolumeRange.W12)
        val y1 = DashboardAnalytics.compute(runs, 40_000.0, today.toEpochDay(), 0, VolumeRange.Y1)

        assertEquals(4, w4.volumeBuckets.size)
        assertEquals(12, w12.volumeBuckets.size)
        assertEquals(12, y1.volumeBuckets.size)
        assertEquals("Apr", y1.volumeBuckets.last().label)
        assertEquals(25_000.0, y1.volumeBuckets.last().distanceMeters, 0.001)
        val novBucket = y1.volumeBuckets.first { it.label == "Nov" }
        assertEquals(20_000.0, novBucket.distanceMeters, 0.001)
        assertEquals(1, novBucket.runCount)

        // Heatmap checks: exact 112 days, intensity levels 1..4 mapped properly, future days = level 0
        assertEquals(112, w4.heatmapDays.size)
        assertEquals(4, w4.heatmapDays.first { it.epochDay == today.minusDays(1).toEpochDay() }.intensityLevel)
        assertEquals(3, w4.heatmapDays.first { it.epochDay == today.minusDays(3).toEpochDay() }.intensityLevel)
        assertEquals(2, w4.heatmapDays.first { it.epochDay == today.minusDays(10).toEpochDay() }.intensityLevel)
        assertEquals(1, w4.heatmapDays.first { it.epochDay == today.minusDays(20).toEpochDay() }.intensityLevel)
        assertTrue(w4.heatmapDays.last().isFuture)
        assertEquals(0, w4.heatmapDays.last().intensityLevel)

        // Zone offset shifts UTC 22:00 into next day at +05:00
        val utcNight = LocalDate.of(2025, 4, 9).atTime(22, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val shiftedSnap = DashboardAnalytics.compute(
            runs = listOf(RunSummaryInput(10L, utcNight, 5_000.0, 1_500_000L, rtss = 40.0)),
            weeklyGoalMeters = 30_000.0,
            todayEpochDay = LocalDate.of(2025, 4, 10).toEpochDay(),
            zoneOffsetSeconds = 5 * 3600,
        )
        assertEquals(1, shiftedSnap.streak.currentStreakDays)

        // PMC classification boundaries
        assertTrue(w4.pmcSummary.hasData)
        assertEquals(FormStatus.FRESH, DashboardAnalytics.classifyFormStatus(12.0))
        assertEquals(FormStatus.OPTIMAL, DashboardAnalytics.classifyFormStatus(0.0))
        assertEquals(FormStatus.PRODUCTIVE, DashboardAnalytics.classifyFormStatus(-10.0))
        assertEquals(FormStatus.FATIGUED, DashboardAnalytics.classifyFormStatus(-20.0))
        assertEquals(FormStatus.OVERREACHING, DashboardAnalytics.classifyFormStatus(-30.0))
        assertEquals(FormStatus.NO_DATA, DashboardAnalytics.classifyFormStatus(Double.NaN))
    }

    @Test
    fun `future-dated runs inside current week and month and zero-activity runs are excluded consistently`() {
        val wednesday = LocalDate.of(2025, 3, 12)
        val thursdayFuture = wednesday.plusDays(1) // same ISO week & same month, but tomorrow!
        val tuesday = wednesday.minusDays(1)

        val runs = listOf(
            RunSummaryInput(1L, epochMsAtUtcDay(tuesday), 5_000.0, 1_500_000L, rtss = 40.0),
            // Future run tomorrow (Thursday) MUST be excluded from ALL aggregates
            RunSummaryInput(2L, epochMsAtUtcDay(thursdayFuture), 20_000.0, 6_000_000L, rtss = 150.0),
            // Zero-distance zero-time run today yields heatmap level 0 and streak 0 for today
            RunSummaryInput(3L, epochMsAtUtcDay(wednesday), 0.0, 0L, rtss = null),
        )

        val snapW4 = DashboardAnalytics.compute(runs, 20_000.0, wednesday.toEpochDay(), 0, VolumeRange.W4)
        val snapY1 = DashboardAnalytics.compute(runs, 20_000.0, wednesday.toEpochDay(), 0, VolumeRange.Y1)

        assertEquals(2, snapW4.totalRunCount)
        assertEquals(5_000.0, snapW4.weeklySummary.weeklyDistanceMeters, 0.001)
        assertEquals(5_000.0, snapW4.volumeBuckets.last().distanceMeters, 0.001)
        assertEquals(5_000.0, snapY1.volumeBuckets.last().distanceMeters, 0.001)
        assertEquals(1, snapW4.streak.currentStreakDays)
        // Zero-activity run on wednesday has heatmap intensity 0; future run on thursday has intensity 0
        assertEquals(0, snapW4.heatmapDays.first { it.epochDay == wednesday.toEpochDay() }.intensityLevel)
        assertEquals(0, snapW4.heatmapDays.first { it.epochDay == thursdayFuture.toEpochDay() }.intensityLevel)
    }

    @Test
    fun `Sunday vs Monday ISO rollover leap-year Feb 2024 and Jan 2026 Y1 boundaries and heatmap alignment`() {
        // Sunday 23:59 UTC belongs to old week; Monday 00:00 UTC starts new week
        val oldSundayLate = LocalDate.of(2025, 3, 9).atTime(23, 59).toInstant(ZoneOffset.UTC).toEpochMilli()
        val newMondayMidnight = LocalDate.of(2025, 3, 10).atTime(0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val rolloverSnap = DashboardAnalytics.compute(
            runs = listOf(
                RunSummaryInput(1L, oldSundayLate, 10_000.0, 3_000_000L),
                RunSummaryInput(2L, newMondayMidnight, 4_000.0, 1_200_000L),
            ),
            weeklyGoalMeters = 20_000.0,
            todayEpochDay = LocalDate.of(2025, 3, 10).toEpochDay(),
            zoneOffsetSeconds = 0,
            volumeRange = VolumeRange.W4,
        )
        assertEquals(4_000.0, rolloverSnap.weeklySummary.weeklyDistanceMeters, 0.001)
        assertEquals(1, rolloverSnap.weeklySummary.weeklyRunCount)
        assertEquals(10_000.0, rolloverSnap.volumeBuckets[2].distanceMeters, 0.001)
        assertEquals(4_000.0, rolloverSnap.volumeBuckets[3].distanceMeters, 0.001)

        // Heatmap Mon-Sun alignment & outlier scaling
        assertEquals(java.time.DayOfWeek.MONDAY, LocalDate.ofEpochDay(rolloverSnap.heatmapDays.first().epochDay).dayOfWeek)
        assertEquals(java.time.DayOfWeek.SUNDAY, LocalDate.ofEpochDay(rolloverSnap.heatmapDays.last().epochDay).dayOfWeek)

        val outlierSnap = DashboardAnalytics.compute(
            runs = listOf(
                RunSummaryInput(1L, epochMsAtUtcDay(LocalDate.of(2025, 3, 10)), 100.0, 60_000L),
                RunSummaryInput(2L, epochMsAtUtcDay(LocalDate.of(2025, 3, 11)), 40_000.0, 10_000_000L),
            ),
            weeklyGoalMeters = 50_000.0,
            todayEpochDay = LocalDate.of(2025, 3, 11).toEpochDay(),
        )
        assertEquals(1, outlierSnap.heatmapDays.first { it.epochDay == LocalDate.of(2025, 3, 10).toEpochDay() }.intensityLevel)
        assertEquals(4, outlierSnap.heatmapDays.first { it.epochDay == LocalDate.of(2025, 3, 11).toEpochDay() }.intensityLevel)

        // Leap-year Feb 29, 2024 included inside Y1 window ending Jan 2025; Jan 2026 vs Jan 2025 isolated cleanly
        val feb29_2024 = LocalDate.of(2024, 2, 29)
        val jan2025 = LocalDate.of(2025, 1, 15)
        val jan2026 = LocalDate.of(2026, 1, 15)
        val leapYearSnap = DashboardAnalytics.compute(
            runs = listOf(
                RunSummaryInput(1L, epochMsAtUtcDay(feb29_2024), 7_000.0, 2_000_000L),
                RunSummaryInput(2L, epochMsAtUtcDay(jan2025), 9_000.0, 2_500_000L),
            ),
            weeklyGoalMeters = 20_000.0,
            todayEpochDay = jan2025.toEpochDay(),
            volumeRange = VolumeRange.Y1,
        )
        assertEquals("Feb", leapYearSnap.volumeBuckets.first().label)
        assertEquals(7_000.0, leapYearSnap.volumeBuckets.first().distanceMeters, 0.001)
        assertEquals("Jan", leapYearSnap.volumeBuckets.last().label)
        assertEquals(9_000.0, leapYearSnap.volumeBuckets.last().distanceMeters, 0.001)

        // At Jan 2026, Jan 2025 (13 months prior) is excluded while Feb 2025..Jan 2026 (12 months) are tracked
        val jan2026Snap = DashboardAnalytics.compute(
            runs = listOf(
                RunSummaryInput(1L, epochMsAtUtcDay(jan2025), 9_000.0, 2_500_000L),
                RunSummaryInput(2L, epochMsAtUtcDay(jan2026), 11_000.0, 3_000_000L),
            ),
            weeklyGoalMeters = 20_000.0,
            todayEpochDay = jan2026.toEpochDay(),
            volumeRange = VolumeRange.Y1,
        )
        assertEquals("Feb", jan2026Snap.volumeBuckets.first().label)
        assertEquals("Jan", jan2026Snap.volumeBuckets.last().label)
        assertEquals(11_000.0, jan2026Snap.volumeBuckets.last().distanceMeters, 0.001)

        // December labels in W4 ("Dec ...") and Y1 ("Dec") use English month names, never CLDR M12
        val dec22_2026 = LocalDate.of(2026, 12, 22)
        val decW4Snap = DashboardAnalytics.compute(
            runs = listOf(RunSummaryInput(3L, epochMsAtUtcDay(dec22_2026), 6_000.0, 1_800_000L)),
            weeklyGoalMeters = 20_000.0,
            todayEpochDay = dec22_2026.toEpochDay(),
            volumeRange = VolumeRange.W4,
        )
        val decY1Snap = DashboardAnalytics.compute(
            runs = listOf(RunSummaryInput(3L, epochMsAtUtcDay(dec22_2026), 6_000.0, 1_800_000L)),
            weeklyGoalMeters = 20_000.0,
            todayEpochDay = dec22_2026.toEpochDay(),
            volumeRange = VolumeRange.Y1,
        )
        assertTrue(decW4Snap.volumeBuckets.last().label.startsWith("Dec "))
        assertFalse(decW4Snap.volumeBuckets.last().label.contains("M12"))
        assertEquals("Dec", decY1Snap.volumeBuckets.last().label)
    }
}
