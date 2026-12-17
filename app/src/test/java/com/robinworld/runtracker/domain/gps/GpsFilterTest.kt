package com.robinworld.runtracker.domain.gps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsFilterTest {

    @Test
    fun `GeoMath validates coordinates and computes accurate haversine distance`() {
        assertTrue(GeoMath.isValidCoordinate(37.7749, -122.4194))
        assertTrue(GeoMath.isValidCoordinate(-90.0, 180.0))
        assertFalse(GeoMath.isValidCoordinate(90.0001, 0.0))
        assertFalse(GeoMath.isValidCoordinate(0.0, -180.0001))
        assertFalse(GeoMath.isValidCoordinate(Double.NaN, 0.0))
        assertFalse(GeoMath.isValidCoordinate(0.0, Double.POSITIVE_INFINITY))

        assertEquals(0.0, GeoMath.haversineDistanceMeters(37.7749, -122.4194, 37.7749, -122.4194), 0.0)
        assertEquals(0.0, GeoMath.haversineDistanceMeters(Double.NaN, 0.0, 37.0, -122.0), 0.0)

        // ~111.195 km per degree of latitude
        val oneDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        assertEquals(111_195.0, oneDegLat, 250.0)
    }

    @Test
    fun `GpsFilter rejects invalid lat lon accuracy non-monotonic timestamps and impossible speeds`() {
        val filter = GpsFilter()

        assertEquals(
            GpsFilterResult.Rejected(GpsRejectReason.INVALID_COORDINATE),
            filter.process(RawGpsFix(1_000L, 95.0, 0.0, accuracyMeters = 5f)),
        )
        assertEquals(
            GpsFilterResult.Rejected(GpsRejectReason.INVALID_COORDINATE),
            filter.process(RawGpsFix(1_000L, 37.0, Double.NaN, accuracyMeters = 5f)),
        )
        assertEquals(
            GpsFilterResult.Rejected(GpsRejectReason.INVALID_TIMESTAMP),
            filter.process(RawGpsFix(-1L, 37.0, -122.0, accuracyMeters = 5f)),
        )
        assertEquals(
            GpsFilterResult.Rejected(GpsRejectReason.NON_FINITE_OR_INVALID_ACCURACY),
            filter.process(RawGpsFix(1_000L, 37.0, -122.0, accuracyMeters = null)),
        )
        assertEquals(
            GpsFilterResult.Rejected(GpsRejectReason.NON_FINITE_OR_INVALID_ACCURACY),
            filter.process(RawGpsFix(1_000L, 37.0, -122.0, accuracyMeters = 0f)),
        )
        assertEquals(
            GpsFilterResult.Rejected(GpsRejectReason.NON_FINITE_OR_INVALID_ACCURACY),
            filter.process(RawGpsFix(1_000L, 37.0, -122.0, accuracyMeters = Float.NaN)),
        )
        assertEquals(
            GpsFilterResult.Rejected(GpsRejectReason.POOR_ACCURACY),
            filter.process(RawGpsFix(1_000L, 37.0, -122.0, accuracyMeters = 25.1f)),
        )

        // First valid fix
        val first = filter.process(RawGpsFix(1_000L, 37.0, -122.0, accuracyMeters = 5f))
        assertTrue(first is GpsFilterResult.Accepted)

        // Non-monotonic timestamp
        assertEquals(
            GpsFilterResult.Rejected(GpsRejectReason.NON_MONOTONIC_TIMESTAMP),
            filter.process(RawGpsFix(1_000L, 37.0001, -122.0, accuracyMeters = 5f)),
        )
        assertEquals(
            GpsFilterResult.Rejected(GpsRejectReason.NON_MONOTONIC_TIMESTAMP),
            filter.process(RawGpsFix(900L, 37.0001, -122.0, accuracyMeters = 5f)),
        )

        // Impossible speed jump: 1 degree latitude (~111km) in 10s
        assertEquals(
            GpsFilterResult.Rejected(GpsRejectReason.IMPOSSIBLE_SPEED),
            filter.process(RawGpsFix(11_000L, 38.0, -122.0, accuracyMeters = 5f)),
        )

        // Next valid fix continues cleanly from anchor (37.0, -122.0)
        val valid = filter.process(RawGpsFix(11_000L, 37.0003, -122.0, accuracyMeters = 5f))
        assertTrue(valid is GpsFilterResult.Accepted)
        val accepted = (valid as GpsFilterResult.Accepted).point
        assertEquals(1, accepted.sequenceIndex)
        assertTrue(accepted.cumulativeDistanceMeters in 30.0..36.0)
    }

    @Test
    fun `GpsFilter suppresses stationary micro-jitter and freezes distance and moving time`() {
        val filter = GpsFilter(
            GpsFilterConfig(
                autoPauseEnabled = true,
                autoPauseSpeedThresholdMps = 0.8f,
            ),
        )

        val p0 = (filter.process(RawGpsFix(0L, 37.7749, -122.4194, accuracyMeters = 10f)) as GpsFilterResult.Accepted).point
        assertEquals(0.0, p0.cumulativeDistanceMeters, 0.0)

        // 1.5m jitter (< max(3.0, 10*0.5)=5.0) at 0.3 m/s (< 0.8f) repeated 5 times
        var latestPoint = p0
        for (i in 1..5) {
            val jitterLat = 37.7749 + (if (i % 2 == 0) 0.00001 else -0.00001)
            val result = filter.process(
                RawGpsFix(
                    timestampMs = i * 5_000L,
                    latitude = jitterLat,
                    longitude = -122.4194,
                    accuracyMeters = 10f,
                    reportedSpeedMps = 0.2f,
                ),
            ) as GpsFilterResult.Accepted
            latestPoint = result.point
            assertFalse(latestPoint.isMoving)
            assertEquals(0.0, latestPoint.cumulativeDistanceMeters, 0.0)
            assertEquals(0L, latestPoint.movingTimeMs)
            assertEquals(37.7749, latestPoint.latitude, 0.0)
        }
        assertEquals(25_000L, latestPoint.elapsedTimeMs)
    }

    @Test
    fun `GpsFilter pause and resume increments segmentIndex and avoids teleport distance`() {
        val filter = GpsFilter()

        val p0 = (filter.process(RawGpsFix(0L, 37.0, -122.0, accuracyMeters = 5f)) as GpsFilterResult.Accepted).point
        assertEquals(0, p0.segmentIndex)

        // Move ~33.4m north in 10s (~3.34 m/s)
        val p1 = (filter.process(RawGpsFix(10_000L, 37.0003, -122.0, accuracyMeters = 5f)) as GpsFilterResult.Accepted).point
        assertEquals(0, p1.segmentIndex)
        val distBeforePause = p1.cumulativeDistanceMeters
        assertTrue(distBeforePause > 30.0)

        filter.onPause()
        assertEquals(
            GpsFilterResult.Rejected(GpsRejectReason.PAUSED),
            filter.process(RawGpsFix(15_000L, 37.001, -122.0, accuracyMeters = 5f)),
        )

        filter.onResume()
        // Resume 5km away after 60s pause: must NOT trigger IMPOSSIBLE_SPEED or add 5km distance!
        val p2 = (filter.process(RawGpsFix(70_000L, 37.05, -122.0, accuracyMeters = 5f)) as GpsFilterResult.Accepted).point
        assertEquals(1, p2.segmentIndex)
        assertEquals(distBeforePause, p2.cumulativeDistanceMeters, 0.0)
        assertEquals(10_000L, p2.movingTimeMs)
        assertEquals(70_000L, p2.elapsedTimeMs)

        // Continue moving in segment 1
        val p3 = (filter.process(RawGpsFix(80_000L, 37.0503, -122.0, accuracyMeters = 5f)) as GpsFilterResult.Accepted).point
        assertEquals(1, p3.segmentIndex)
        assertEquals(distBeforePause * 2.0, p3.cumulativeDistanceMeters, 1.0)
        assertEquals(20_000L, p3.movingTimeMs)
    }

    @Test
    fun `GpsFilter computes accurate weighted rolling pace over 10-15s window`() {
        val filter = GpsFilter()
        val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        val speedMps = 4.0 // 250.0 sec/km (4:10/km)

        var latest: FilteredTrackPoint? = null
        for (sec in 0..20) {
            val lat = (sec * speedMps) / metersPerDegLat
            val res = filter.process(
                RawGpsFix(
                    timestampMs = sec * 1_000L,
                    latitude = lat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = speedMps.toFloat(),
                ),
            ) as GpsFilterResult.Accepted
            latest = res.point
        }

        assertNotNull(latest)
        assertNotNull(latest!!.rollingPaceSecPerKm)
        assertEquals(250.0, latest.rollingPaceSecPerKm!!, 1.0)

        // Sanitizes NaN altitude without dropping fix
        val nanAlt = filter.process(
            RawGpsFix(
                timestampMs = 21_000L,
                latitude = (21 * speedMps) / metersPerDegLat,
                longitude = 0.0,
                altitudeMeters = Double.NaN,
                accuracyMeters = 4f,
            ),
        ) as GpsFilterResult.Accepted
        assertNull(nanAlt.point.altitudeMeters)
    }
}
