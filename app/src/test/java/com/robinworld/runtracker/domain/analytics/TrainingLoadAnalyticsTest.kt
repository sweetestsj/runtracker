package com.robinworld.runtracker.domain.analytics

import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import com.robinworld.runtracker.domain.metrics.PaceZone
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrainingLoadAnalyticsTest {

    private fun epochMs(date: LocalDate, hour: Int = 8): Long =
        date.atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun `empty inputs return NO_DATA PMC 8 empty pace zone weeks and 7 empty PR wall items`() {
        val today = LocalDate.of(2025, 4, 9)
        val snap = TrainingLoadAnalytics.compute(
            runs = emptyList(),
            personalRecords = emptyList(),
            thresholdPaceSecPerKm = 300.0,
            todayEpochDay = today.toEpochDay(),
        )

        assertFalse(snap.pmcSummary.hasData)
        assertEquals(FormStatus.NO_DATA, snap.pmcSummary.formStatus)
        assertTrue(snap.pmcPoints.isEmpty())

        assertEquals(TrainingLoadAnalytics.PACE_ZONE_WEEKS, snap.weeklyPaceZones.size)
        assertTrue(snap.weeklyPaceZones.all { week ->
            week.totalMovingMs == 0L &&
                week.slices.all { it.fraction == 0f && it.percentage == 0 }
        })

        assertEquals(PersonalRecordDistance.entries.size, snap.prWall.size)
        assertTrue(snap.prWall.all { it.currentBest == null && it.history.isEmpty() })
    }

    @Test
    fun `PMC slices D30 D90 Y1 preserve full warmup exclude future runs and compute 8-week pace zones`() {
        val today = LocalDate.of(2025, 6, 15)
        val oldRunDay = today.minusDays(119) // 120-day span
        val midRunDay = today.minusDays(45)
        val recentTrackDay = today.minusDays(2)
        val futureRunDay = today.plusDays(1) // tomorrow -> must be excluded everywhere!

        // Trackpoints with Z2 (2.7 m/s for 10s) and Z5 (3.8 m/s for 10s) against threshold 300 sec/km (3.333 m/s)
        val trackStartMs = epochMs(recentTrackDay)
        val trackPoints = listOf(
            FilteredTrackPoint(0, 0, trackStartMs, 37.77, -122.42, 10.0, 4f, 2.7f, 0.0, 0L, 0L, true, null),
            FilteredTrackPoint(1, 0, trackStartMs + 10_000L, 37.771, -122.42, 10.0, 4f, 2.7f, 27.0, 10_000L, 10_000L, true, null),
            FilteredTrackPoint(2, 0, trackStartMs + 20_000L, 37.772, -122.42, 10.0, 4f, 3.8f, 65.0, 20_000L, 20_000L, true, null),
        )

        val runs = listOf(
            TrainingLoadRunInput(1L, epochMs(oldRunDay), 10_000.0, 3_000_000L, avgPaceSecPerKm = 300.0, rtss = 100.0),
            TrainingLoadRunInput(2L, epochMs(midRunDay), 8_000.0, 2_400_000L, avgPaceSecPerKm = 300.0, rtss = 80.0),
            TrainingLoadRunInput(3L, trackStartMs, 65.0, 20_000L, avgPaceSecPerKm = 307.0, rtss = 15.0, trackPoints = trackPoints),
            // Future run + future PR must be excluded!
            TrainingLoadRunInput(4L, epochMs(futureRunDay), 30_000.0, 8_000_000L, avgPaceSecPerKm = 240.0, rtss = 300.0),
        )

        val d30 = TrainingLoadAnalytics.compute(runs, emptyList(), 300.0, today.toEpochDay(), 0, PmcRange.D30)
        val d90 = TrainingLoadAnalytics.compute(runs, emptyList(), 300.0, today.toEpochDay(), 0, PmcRange.D90)
        val y1 = TrainingLoadAnalytics.compute(runs, emptyList(), 300.0, today.toEpochDay(), 0, PmcRange.Y1)

        assertEquals(30, d30.pmcPoints.size)
        assertEquals(90, d90.pmcPoints.size)
        assertEquals(120, y1.pmcPoints.size)
        assertEquals(today.toEpochDay(), d30.pmcPoints.last().epochDay)
        // Full 120-day warmup produces identical latest CTL/ATL/TSB regardless of slice range
        assertEquals(y1.pmcSummary.ctl, d30.pmcSummary.ctl, 1e-6)
        assertEquals(y1.pmcSummary.atl, d90.pmcSummary.atl, 1e-6)
        assertTrue(d30.pmcSummary.hasData)

        // Check 8-week pace zone distribution
        assertEquals(8, d30.weeklyPaceZones.size)
        val latestWeek = d30.weeklyPaceZones.last()
        assertEquals(20_000L, latestWeek.totalMovingMs)
        assertEquals(10_000L, latestWeek.slices.first { it.zone == PaceZone.Z2_EASY }.durationMs)
        assertEquals(10_000L, latestWeek.slices.first { it.zone == PaceZone.Z5_INTERVAL }.durationMs)
        assertEquals(1.0f, latestWeek.slices.sumOf { it.fraction.toDouble() }.toFloat(), 1e-4f)
        assertEquals(100, latestWeek.slices.sumOf { it.percentage })

        // Mid-run 45 days ago (~6 weeks ago) used summary fallback (avgPace = 300s -> 3.333 m/s = Z4_THRESHOLD)
        val midWeek = d30.weeklyPaceZones.first { it.totalMovingMs == 2_400_000L }
        assertEquals(2_400_000L, midWeek.slices.first { it.zone == PaceZone.Z4_THRESHOLD }.durationMs)
        assertEquals(100, midWeek.slices.sumOf { it.percentage })
    }

    @Test
    fun `PR wall populates all 7 distances chronological progression avgPace and excludes invalid or future PRs`() {
        val today = LocalDate.of(2025, 6, 15)
        val pastRun1 = TrainingLoadRunInput(10L, epochMs(today.minusDays(20)), 5_000.0, 1_500_000L)
        val pastRun2 = TrainingLoadRunInput(11L, epochMs(today.minusDays(5)), 5_000.0, 1_200_000L)
        val futureRun = TrainingLoadRunInput(12L, epochMs(today.plusDays(2)), 5_000.0, 900_000L)

        val prs = listOf(
            PrWallInput(1L, "5K", 10L, 1_500_000L, epochMs(today.minusDays(20)), isCurrentBest = false, runTitle = "Old 5K"),
            PrWallInput(2L, "5K", 11L, 1_200_000L, epochMs(today.minusDays(5)), isCurrentBest = true, runTitle = "Fast 5K"),
            // Future run PR and zero-duration / unknown key PRs must fail closed!
            PrWallInput(3L, "5K", 12L, 900_000L, epochMs(today.plusDays(2)), isCurrentBest = true, runTitle = "Future 5K"),
            PrWallInput(4L, "10K", 11L, 0L, epochMs(today.minusDays(5)), isCurrentBest = true),
            PrWallInput(5L, "UNKNOWN", 11L, 1_000_000L, epochMs(today.minusDays(5)), isCurrentBest = true),
        )

        val snap = TrainingLoadAnalytics.compute(
            runs = listOf(pastRun1, pastRun2, futureRun),
            personalRecords = prs,
            thresholdPaceSecPerKm = 300.0,
            todayEpochDay = today.toEpochDay(),
        )

        val fiveK = snap.prWall.first { it.distance == PersonalRecordDistance.DIST_5K }
        assertNotNull(fiveK.currentBest)
        assertEquals(11L, fiveK.currentBest!!.runId)
        assertEquals(240.0, fiveK.currentBest!!.avgPaceSecPerKm!!, 0.01) // 20:00 / 5K = 4:00/km
        assertEquals(listOf(1L, 2L), fiveK.history.map { it.id })

        val tenK = snap.prWall.first { it.distance == PersonalRecordDistance.DIST_10K }
        assertNull(tenK.currentBest)
        assertTrue(tenK.history.isEmpty())
    }

    @Test
    fun `edge cases over-365d warmup single-run PMC stationary trackpoint fallback invalid threshold PR ties and orphan future achievedAtMs`() {
        val today = LocalDate.of(2025, 6, 15)

        // 1-run PMC on today -> 1 point with hasData = true
        val oneRunSnap = TrainingLoadAnalytics.compute(
            runs = listOf(TrainingLoadRunInput(1L, epochMs(today), 5_000.0, 1_500_000L, avgPaceSecPerKm = 300.0, rtss = 50.0)),
            personalRecords = emptyList(),
            thresholdPaceSecPerKm = 300.0,
            todayEpochDay = today.toEpochDay(),
            pmcRange = PmcRange.D30,
        )
        assertEquals(1, oneRunSnap.pmcPoints.size)
        assertTrue(oneRunSnap.pmcSummary.hasData)

        // > 365d warmup (400 days ago + today): Y1 slices to 365 days while keeping prior EMA warmup
        val longHistorySnap = TrainingLoadAnalytics.compute(
            runs = listOf(
                TrainingLoadRunInput(1L, epochMs(today.minusDays(399)), 10_000.0, 3_000_000L, avgPaceSecPerKm = 300.0, rtss = 200.0),
                TrainingLoadRunInput(2L, epochMs(today), 10_000.0, 3_000_000L, avgPaceSecPerKm = 300.0, rtss = 80.0),
            ),
            personalRecords = emptyList(),
            thresholdPaceSecPerKm = 300.0,
            todayEpochDay = today.toEpochDay(),
            pmcRange = PmcRange.Y1,
        )
        assertEquals(365, longHistorySnap.pmcPoints.size)
        assertEquals(today.minusDays(364).toEpochDay(), longHistorySnap.pmcPoints.first().epochDay)
        assertTrue(longHistorySnap.pmcPoints.first().ctl > 0.0)
        assertTrue(longHistorySnap.pmcSummary.ctl > 0.0)

        // isMoving = false trackpoints fall back cleanly to run summary avgPaceSecPerKm; invalid threshold falls back to 300.0
        val runMs = epochMs(today.minusDays(1))
        val nonMovingTrack = listOf(
            FilteredTrackPoint(0, 0, runMs, 37.77, -122.42, 10.0, 4f, 0f, 0.0, 0L, 0L, false, null),
            FilteredTrackPoint(1, 0, runMs + 10_000L, 37.77, -122.42, 10.0, 4f, 0f, 0.0, 0L, 0L, false, null),
        )
        listOf(0.0, -250.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { badThreshold ->
            val fallbackSnap = TrainingLoadAnalytics.compute(
                runs = listOf(
                    TrainingLoadRunInput(
                        id = 5L,
                        startedAtMs = runMs,
                        distanceMeters = 5_000.0,
                        movingTimeMs = 1_500_000L,
                        avgPaceSecPerKm = 300.0, // vs default 300.0 -> speed ratio 1.0 -> Z4_THRESHOLD
                        rtss = 50.0,
                        trackPoints = nonMovingTrack,
                    ),
                ),
                personalRecords = emptyList(),
                thresholdPaceSecPerKm = badThreshold,
                todayEpochDay = today.toEpochDay(),
            )
            val week = fallbackSnap.weeklyPaceZones.last()
            assertEquals(1_500_000L, week.totalMovingMs)
            assertEquals(100, week.slices.first { it.zone == PaceZone.Z4_THRESHOLD }.percentage)
            assertEquals(1.0f, week.slices.sumOf { it.fraction.toDouble() }.toFloat(), 1e-4f)
        }

        // Duplicate isCurrentBest = true PR ties & orphan future achievedAtMs PR (with runs = emptyList())
        val duplicateBestSnap = TrainingLoadAnalytics.compute(
            runs = emptyList(),
            personalRecords = listOf(
                PrWallInput(1L, "5K", 10L, 1_300_000L, epochMs(today.minusDays(10)), isCurrentBest = true),
                PrWallInput(2L, "5K", 11L, 1_200_000L, epochMs(today.minusDays(5)), isCurrentBest = true),
                PrWallInput(3L, "5K", 12L, 1_200_000L, epochMs(today.minusDays(3)), isCurrentBest = true),
                // Future achievedAtMs without matching run MUST be excluded!
                PrWallInput(4L, "5K", 99L, 900_000L, epochMs(today.plusDays(1)), isCurrentBest = true),
            ),
            thresholdPaceSecPerKm = 300.0,
            todayEpochDay = today.toEpochDay(),
        )
        val fiveK = duplicateBestSnap.prWall.first { it.distance == PersonalRecordDistance.DIST_5K }
        assertEquals(3, fiveK.history.size)
        assertEquals(1, fiveK.history.count { it.isCurrentBest })
        // Tie-breaker between id=2 (day-5, 1200s) and id=3 (day-3, 1200s) picks earlier achievedAtMs (id=2)
        assertEquals(2L, fiveK.currentBest!!.id)
        assertTrue(fiveK.history.first { it.id == 2L }.isCurrentBest)
        assertFalse(fiveK.history.first { it.id == 1L }.isCurrentBest)
        assertFalse(fiveK.history.first { it.id == 3L }.isCurrentBest)
    }

    @Test
    fun `normalizes missing Best badge when only future-dated PR was marked isCurrentBest`() {
        val today = LocalDate.of(2025, 6, 15)
        val snap = TrainingLoadAnalytics.compute(
            runs = emptyList(),
            personalRecords = listOf(
                PrWallInput(10L, "10K", 100L, 2_800_000L, epochMs(today.minusDays(20)), isCurrentBest = false),
                PrWallInput(11L, "10K", 101L, 2_600_000L, epochMs(today.minusDays(7)), isCurrentBest = false),
                PrWallInput(12L, "10K", 102L, 2_400_000L, epochMs(today.plusDays(1)), isCurrentBest = true),
            ),
            thresholdPaceSecPerKm = 300.0,
            todayEpochDay = today.toEpochDay(),
        )

        val tenK = snap.prWall.first { it.distance == PersonalRecordDistance.DIST_10K }
        assertEquals(2, tenK.history.size)
        assertEquals(11L, tenK.currentBest?.id)
        assertEquals(1, tenK.history.count { it.isCurrentBest })
        assertTrue(tenK.history.first { it.id == 11L }.isCurrentBest)
        assertFalse(tenK.history.first { it.id == 10L }.isCurrentBest)
    }
}
