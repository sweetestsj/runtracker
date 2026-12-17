package com.robinworld.runtracker.domain.pr

import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalRecordDetectorTest {

    private fun pt(
        seq: Int,
        tsMs: Long,
        dist: Double,
        seg: Int = 0,
        movingMs: Long = tsMs,
    ) = FilteredTrackPoint(
        sequenceIndex = seq,
        segmentIndex = seg,
        timestampMs = tsMs,
        latitude = 37.0,
        longitude = -122.0,
        altitudeMeters = 10.0,
        accuracyMeters = 4f,
        speedMps = 4.0f,
        cumulativeDistanceMeters = dist,
        movingTimeMs = movingMs,
        elapsedTimeMs = tsMs,
        isMoving = true,
        rollingPaceSecPerKm = null,
    )

    @Test
    fun `detects fastest interpolated PRs across sliding window including Pass 1 and Pass 2 boundaries`() {
        // Warmup 0..300m at 2 m/s (150s), fast 300..1500m at 5 m/s (240s), cooldown 1500..2000m at 2 m/s (250s)
        // Best 400M: inside [300..1500] at 5 m/s = 80s (80_000 ms)
        // Best 1K: inside [300..1500] at 5 m/s = 200s (200_000 ms)
        // Best 1MI (1609.344m): needs 1200m fast (240s) + 409.344m slow @ 2 m/s (204.672s) -> 444_672 ms
        //Wait: check starting at 300m (fast) + 409.344m tail vs starting before 300m + ending at 1500m (Pass 2)! Both slow ends are 2 m/s, so 444_672 ms!
        val points = listOf(
            pt(0, 0L, 0.0),
            pt(1, 150_000L, 300.0),
            pt(2, 230_000L, 700.0),
            pt(3, 390_000L, 1_500.0),
            pt(4, 640_000L, 2_000.0),
        )

        val detected = PersonalRecordDetector.detect(points)
        assertEquals(listOf("400M", "1K", "1MI"), detected.map { it.distanceKey })

        val pr400 = detected.first { it.distanceKey == "400M" }
        assertEquals(80_000L, pr400.durationMs)
        assertEquals(1, pr400.startPointIndex)
        assertEquals(2, pr400.endPointIndex)

        val pr1K = detected.first { it.distanceKey == "1K" }
        assertEquals(200_000L, pr1K.durationMs)
        assertEquals(1, pr1K.startPointIndex)
        assertEquals(3, pr1K.endPointIndex)

        val pr1Mi = detected.first { it.distanceKey == "1MI" }
        assertEquals(444_672.0, pr1Mi.durationMs.toDouble(), 1.0)
    }

    @Test
    fun `Pass 2 finds optimal window when ending at a sample point after slow segment`() {
        // 0..200m @ 1 m/s (200s), 200..1100m @ 5 m/s (180s). Total = 1100m.
        // Optimal 1K ends right at 1100m (vertex 2) and starts at 100m (halfway in [0, 1])!
        // Time = 100s (100..200m) + 180s (200..1100m) = 280s = 280_000 ms!
        val points = listOf(
            pt(0, 0L, 0.0),
            pt(1, 200_000L, 200.0),
            pt(2, 380_000L, 1_100.0),
        )

        val pr1K = PersonalRecordDetector.detect(points).first { it.distanceKey == "1K" }
        assertEquals(280_000L, pr1K.durationMs)
        assertEquals(0, pr1K.startPointIndex)
        assertEquals(2, pr1K.endPointIndex)
    }

    @Test
    fun `uses elapsed time across pauses rather than moving time`() {
        // 0..500m in 100s moving, 300s paused (movingTime stays 100s, timestamp advances +300s), 500..1000m in 100s
        val points = listOf(
            pt(0, tsMs = 0L, dist = 0.0, seg = 0, movingMs = 0L),
            pt(1, tsMs = 100_000L, dist = 500.0, seg = 0, movingMs = 100_000L),
            pt(2, tsMs = 400_000L, dist = 500.0, seg = 1, movingMs = 100_000L),
            pt(3, tsMs = 500_000L, dist = 1_000.0, seg = 1, movingMs = 200_000L),
        )

        val pr1K = PersonalRecordDetector.detect(points).firstOrNull { it.distanceKey == "1K" }
        assertNotNull(pr1K)
        // Elapsed time is 500_000 ms, NOT 200_000 ms moving time!
        assertEquals(500_000L, pr1K!!.durationMs)
    }

    @Test
    fun `detects all 7 PR distances on marathon-length track and fails closed on short or unsorted inputs`() {
        assertTrue(PersonalRecordDetector.detect(emptyList()).isEmpty())
        assertTrue(PersonalRecordDetector.detect(listOf(pt(0, 0L, 0.0), pt(1, 50_000L, 200.0))).isEmpty())

        // Unsorted timestamp -> fails closed
        assertTrue(
            PersonalRecordDetector.detect(
                listOf(pt(0, 10_000L, 0.0), pt(1, 5_000L, 500.0)),
            ).isEmpty(),
        )
        // Decreasing distance -> fails closed
        assertTrue(
            PersonalRecordDetector.detect(
                listOf(pt(0, 0L, 500.0), pt(1, 5_000L, 400.0)),
            ).isEmpty(),
        )
        // Decreasing segmentIndex -> fails closed
        assertTrue(
            PersonalRecordDetector.detect(
                listOf(pt(0, 0L, 0.0, seg = 1), pt(1, 5_000L, 500.0, seg = 0)),
            ).isEmpty(),
        )

        // Marathon-length track at exact 4.0 m/s (250 sec/km) sampled every 100m
        val marathonPoints = (0..425).map { idx ->
            val d = idx * 100.0
            val t = idx * 25_000L
            pt(idx, t, d)
        }
        val prs = PersonalRecordDetector.detect(marathonPoints)
        assertEquals(PersonalRecordDistance.entries.size, prs.size)
        for (pr in prs) {
            val expectedMs = (pr.targetDistanceMeters / 4.0 * 1000.0).toLong()
            assertEquals(expectedMs.toDouble(), pr.durationMs.toDouble(), 5.0)
        }
    }
}
