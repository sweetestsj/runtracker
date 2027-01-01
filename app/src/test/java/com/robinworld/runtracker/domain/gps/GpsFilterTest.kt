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
    fun `GpsFilter computes accurate uniform telescoping rolling pace over 20-30s window`() {
        val filter = GpsFilter()
        val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        val speedMps = 4.0 // 250.0 sec/km (4:10/km)

        var latest: FilteredTrackPoint? = null
        for (sec in 0..30) {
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
                timestampMs = 31_000L,
                latitude = (31 * speedMps) / metersPerDegLat,
                longitude = 0.0,
                altitudeMeters = Double.NaN,
                accuracyMeters = 4f,
            ),
        ) as GpsFilterResult.Accepted
        assertNull(nanAlt.point.altitudeMeters)
    }

    @Test
    fun `GpsFilter keeps rolling pace within 8 sec per km of true split pace under constant-speed GPS jitter`() {
        val filter = GpsFilter()
        val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        val trueSpeedMps = 2.85 // ~5:51/km (350.88 sec/km)
        val truePaceSecPerKm = GeoMath.METERS_PER_KM / trueSpeedMps

        val accepted = ArrayList<FilteredTrackPoint>()
        for (sec in 0..45) {
            // Alternating +/-0.75m position noise produces sawtooth 1.35m and 4.35m steps around 2.85 m/s
            val noiseMeters = if (sec == 0) 0.0 else if (sec % 2 == 1) -0.75 else 0.75
            val lat = (sec * trueSpeedMps + noiseMeters) / metersPerDegLat
            val res = filter.process(
                RawGpsFix(
                    timestampMs = sec * 1_000L,
                    latitude = lat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = null,
                ),
            ) as GpsFilterResult.Accepted
            accepted.add(res.point)
        }

        val last = accepted.last()
        val overallSplitPace = GeoMath.METERS_PER_KM / (last.cumulativeDistanceMeters / (last.movingTimeMs / 1000.0))
        assertEquals(truePaceSecPerKm, overallSplitPace, 3.0)

        for (pt in accepted.filter { it.movingTimeMs >= 20_000L }) {
            val pace = pt.rollingPaceSecPerKm
            assertNotNull("Expected rolling pace at ${pt.movingTimeMs}ms", pace)
            assertEquals(
                "Rolling pace diverged at ${pt.movingTimeMs}ms: $pace vs $overallSplitPace",
                overallSplitPace,
                pace!!,
                8.0,
            )
            assertEquals(truePaceSecPerKm, pace, 8.0)
        }
    }

    @Test
    fun `GpsFilter rolling pace converges smoothly across pace acceleration`() {
        val filter = GpsFilter()
        val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        var distanceMeters = 0.0

        // 25s at 3.0 m/s (333.3 sec/km)
        var lastPace: Double? = null
        for (sec in 0..25) {
            if (sec > 0) distanceMeters += 3.0
            val res = filter.process(
                RawGpsFix(
                    timestampMs = sec * 1_000L,
                    latitude = distanceMeters / metersPerDegLat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 3.0f,
                ),
            ) as GpsFilterResult.Accepted
            lastPace = res.point.rollingPaceSecPerKm
        }
        assertNotNull(lastPace)
        assertEquals(GeoMath.METERS_PER_KM / 3.0, lastPace!!, 1.0)

        // Accelerate to 4.0 m/s (250.0 sec/km) for 30s
        var prevPace: Double = lastPace!!
        for (sec in 26..55) {
            distanceMeters += 4.0
            val res = filter.process(
                RawGpsFix(
                    timestampMs = sec * 1_000L,
                    latitude = distanceMeters / metersPerDegLat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            ) as GpsFilterResult.Accepted
            val currentPace = res.point.rollingPaceSecPerKm!!
            assertTrue(
                "Expected monotonic speed-up at ${sec}s: $currentPace <= $prevPace",
                currentPace <= prevPace + 1e-6,
            )
            assertTrue("Expected no overshoot below 250.0 at ${sec}s: $currentPace", currentPace >= 249.9)
            prevPace = currentPace
        }
        assertEquals(250.0, prevPace, 5.0)
    }

    @Test
    fun `GpsFilter resets EMA across pause resume and respects restoreFromPoints breakSegment`() {
        val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        val filter = GpsFilter()
        val segment0Points = ArrayList<FilteredTrackPoint>()

        // Establish steady 2.0 m/s (500 sec/km) in segment 0
        for (sec in 0..25) {
            val res = filter.process(
                RawGpsFix(
                    timestampMs = sec * 1_000L,
                    latitude = (sec * 2.0) / metersPerDegLat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 2.0f,
                ),
            ) as GpsFilterResult.Accepted
            segment0Points.add(res.point)
        }
        assertEquals(500.0, segment0Points.last().rollingPaceSecPerKm!!, 1.0)

        // Pause/resume must reset EMA so segment 1 starts fresh at 4.0 m/s (250 sec/km)
        filter.onPause()
        filter.onResume()
        val seg1Anchor = (
            filter.process(
                RawGpsFix(
                    timestampMs = 40_000L,
                    latitude = 50.0 / metersPerDegLat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            ) as GpsFilterResult.Accepted
            ).point
        assertNull(seg1Anchor.rollingPaceSecPerKm)

        val seg1Next = (
            filter.process(
                RawGpsFix(
                    timestampMs = 42_000L,
                    latitude = 58.0 / metersPerDegLat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            ) as GpsFilterResult.Accepted
            ).point
        assertEquals(250.0, seg1Next.rollingPaceSecPerKm!!, 1.0)

        // restoreFromPoints(breakSegment = true) resets EMA cleanly
        val brokenRestore = GpsFilter()
        brokenRestore.restoreFromPoints(
            points = segment0Points,
            initialMovingTimeMs = 25_000L,
            paused = false,
            breakSegment = true,
        )
        val brokenAnchor = (
            brokenRestore.process(
                RawGpsFix(
                    timestampMs = 30_000L,
                    latitude = 50.0 / metersPerDegLat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            ) as GpsFilterResult.Accepted
            ).point
        assertNull(brokenAnchor.rollingPaceSecPerKm)
        val brokenNext = (
            brokenRestore.process(
                RawGpsFix(
                    timestampMs = 32_000L,
                    latitude = 58.0 / metersPerDegLat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            ) as GpsFilterResult.Accepted
            ).point
        assertEquals(250.0, brokenNext.rollingPaceSecPerKm!!, 1.0)

        // restoreFromPoints(breakSegment = false) seeds EMA cleanly from restored moving window
        val continuedRestore = GpsFilter()
        continuedRestore.restoreFromPoints(
            points = segment0Points.map { it.copy(rollingPaceSecPerKm = null) },
            initialMovingTimeMs = 25_000L,
            paused = false,
            breakSegment = false,
        )
        val continuedBurst = (
            continuedRestore.process(
                RawGpsFix(
                    timestampMs = 27_000L,
                    latitude = 58.0 / metersPerDegLat, // +8m in 2s = 4.0 m/s over restored 2.0 m/s window
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            ) as GpsFilterResult.Accepted
            ).point
        // Window is ~27s / 58m (~2.148 m/s) blended with restored 2.0 m/s EMA -> ~489 s/km (never 250 s/km!)
        assertNotNull(continuedBurst.rollingPaceSecPerKm)
        assertTrue(
            "Expected continued restore EMA to remain near 500 s/km, got ${continuedBurst.rollingPaceSecPerKm}",
            continuedBurst.rollingPaceSecPerKm!! in 470.0..505.0,
        )

        // restoreFromPoints(emptyList()) clears prior EMA so a fresh run never inherits stale speed
        continuedRestore.restoreFromPoints(
            points = emptyList(),
            initialMovingTimeMs = 0L,
            paused = false,
            breakSegment = false,
        )
        val freshAnchor = (
            continuedRestore.process(
                RawGpsFix(0L, 0.0, 0.0, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            ) as GpsFilterResult.Accepted
            ).point
        assertNull(freshAnchor.rollingPaceSecPerKm)
        val freshNext = (
            continuedRestore.process(
                RawGpsFix(2_000L, 8.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            ) as GpsFilterResult.Accepted
            ).point
        assertEquals(250.0, freshNext.rollingPaceSecPerKm!!, 1.0)
    }

    @Test
    fun `GpsFilter trims rolling window by movingTimeMs so brief stationary gaps do not shrink window`() {
        val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        val filter = GpsFilter()

        // Move 20s at 2.0 m/s (40m)
        for (sec in 0..20) {
            filter.process(
                RawGpsFix(
                    timestampMs = sec * 1_000L,
                    latitude = (sec * 2.0) / metersPerDegLat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 2.0f,
                ),
            )
        }

        // 25s stationary gap (wall time advances to 45s, movingTime stays 20s)
        for (sec in 21..45) {
            val res = filter.process(
                RawGpsFix(
                    timestampMs = sec * 1_000L,
                    latitude = 40.0 / metersPerDegLat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 0.0f,
                ),
            ) as GpsFilterResult.Accepted
            assertFalse(res.point.isMoving)
            assertNull(res.point.rollingPaceSecPerKm)
        }

        // Resume moving at 47s with a short burst (+8m in 2s = 4.0 m/s):
        // If window had trimmed by wall time, only [40m/20s, 48m/22s] (4.0 m/s = 250 s/km) would remain.
        // Trimming by movingTimeMs retains the full 22s moving window (48m / 22s = 2.18 m/s).
        val postGap = (
            filter.process(
                RawGpsFix(
                    timestampMs = 47_000L,
                    latitude = 48.0 / metersPerDegLat,
                    longitude = 0.0,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
            ) as GpsFilterResult.Accepted
            ).point
        assertNotNull(postGap.rollingPaceSecPerKm)
        assertTrue(
            "Expected moving-time window to retain pre-gap points (~487 s/km), got ${postGap.rollingPaceSecPerKm}",
            postGap.rollingPaceSecPerKm!! > 450.0,
        )
    }

    @Test
    fun `GpsFilter fails closed on short startup and sanitizes invalid rolling pace config`() {
        val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        val filter = GpsFilter()

        // Single fix -> null
        val p0 = (
            filter.process(
                RawGpsFix(0L, 0.0, 0.0, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            ) as GpsFilterResult.Accepted
            ).point
        assertNull(p0.rollingPaceSecPerKm)

        // < 1.5s elapsed (even with > 5m displacement) -> null
        val tooShort = (
            filter.process(
                RawGpsFix(1_000L, 6.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 6.0f),
            ) as GpsFilterResult.Accepted
            ).point
        assertNull(tooShort.rollingPaceSecPerKm)

        // < 5.0m displacement with >= 1.5s elapsed -> null
        val distFilter = GpsFilter()
        distFilter.process(RawGpsFix(0L, 0.0, 0.0, accuracyMeters = 4f, reportedSpeedMps = 2.0f))
        val tooClose = (
            distFilter.process(
                RawGpsFix(2_000L, 4.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 2.0f),
            ) as GpsFilterResult.Accepted
            ).point
        assertTrue(tooClose.isMoving)
        assertNull(tooClose.rollingPaceSecPerKm)

        // Invalid config values sanitize safely
        val nanConfig = GpsFilterConfig(
            rollingPaceMinWindowMs = -10L,
            rollingPaceMaxWindowMs = 0L,
            rollingPaceMinDistanceMeters = Double.NaN,
            rollingPaceEmaAlpha = Double.NaN,
        )
        assertEquals(20_000L, nanConfig.safeRollingPaceMinWindowMs)
        assertEquals(30_000L, nanConfig.safeRollingPaceMaxWindowMs)
        assertEquals(75.0, nanConfig.safeRollingPaceMinDistanceMeters, 0.0)
        assertEquals(0.30, nanConfig.safeRollingPaceEmaAlpha, 0.0)

        assertEquals(0.30, GpsFilterConfig(rollingPaceEmaAlpha = 0.0).safeRollingPaceEmaAlpha, 0.0)
        assertEquals(0.30, GpsFilterConfig(rollingPaceEmaAlpha = -0.0).safeRollingPaceEmaAlpha, 0.0)
        assertEquals(0.30, GpsFilterConfig(rollingPaceEmaAlpha = -0.5).safeRollingPaceEmaAlpha, 0.0)
        assertEquals(0.30, GpsFilterConfig(rollingPaceEmaAlpha = Double.POSITIVE_INFINITY).safeRollingPaceEmaAlpha, 0.0)
        assertEquals(0.01, GpsFilterConfig(rollingPaceEmaAlpha = 1e-300).safeRollingPaceEmaAlpha, 0.0)
        assertEquals(0.01, GpsFilterConfig(rollingPaceEmaAlpha = Double.MIN_VALUE).safeRollingPaceEmaAlpha, 0.0)
        assertEquals(0.01, GpsFilterConfig(rollingPaceEmaAlpha = 0.005).safeRollingPaceEmaAlpha, 0.0)
        assertEquals(1.0, GpsFilterConfig(rollingPaceEmaAlpha = 1.5).safeRollingPaceEmaAlpha, 0.0)
        assertEquals(
            40_000L,
            GpsFilterConfig(rollingPaceMinWindowMs = 40_000L, rollingPaceMaxWindowMs = 15_000L).safeRollingPaceMaxWindowMs,
        )
        assertEquals(75.0, GpsFilterConfig(rollingPaceMinDistanceMeters = -1.0).safeRollingPaceMinDistanceMeters, 0.0)

        // Running with NaN alpha matches default 0.30 behavior
        val nanAlphaFilter = GpsFilter(nanConfig)
        val defaultFilter = GpsFilter()
        var nanLast: Double? = null
        var defaultLast: Double? = null
        for (sec in 0..25) {
            val step = if (sec < 10) 3.0 else 4.0
            val dist = if (sec == 0) 0.0 else if (sec < 10) sec * 3.0 else 27.0 + (sec - 9) * 4.0
            val fix = RawGpsFix(sec * 1_000L, dist / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = step.toFloat())
            nanLast = (nanAlphaFilter.process(fix) as GpsFilterResult.Accepted).point.rollingPaceSecPerKm
            defaultLast = (defaultFilter.process(fix) as GpsFilterResult.Accepted).point.rollingPaceSecPerKm
        }
        assertNotNull(nanLast)
        assertEquals(defaultLast!!, nanLast!!, 1e-9)
    }

    @Test
    fun `GpsFilter clears zombie EMA when rolling pace drops to null with autoPauseEnabled false`() {
        val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        for (alpha in listOf(0.30, 0.05)) {
            val filter = GpsFilter(
                GpsFilterConfig(
                    autoPauseEnabled = false,
                    rollingPaceEmaAlpha = alpha,
                ),
            )

            // 25s at 4.0 m/s (100m, 250 s/km)
            for (sec in 0..25) {
                filter.process(
                    RawGpsFix(
                        timestampMs = sec * 1_000L,
                        latitude = (sec * 4.0) / metersPerDegLat,
                        longitude = 0.0,
                        accuracyMeters = 4f,
                        reportedSpeedMps = 4.0f,
                    ),
                )
            }

            // 35s stop (autoPauseEnabled = false -> movingTime advances, distance stays 100m)
            var lastStopPace: Double? = Double.NaN
            for (sec in 26..60) {
                val res = filter.process(
                    RawGpsFix(
                        timestampMs = sec * 1_000L,
                        latitude = 100.0 / metersPerDegLat,
                        longitude = 0.0,
                        accuracyMeters = 4f,
                        reportedSpeedMps = 0.0f,
                    ),
                ) as GpsFilterResult.Accepted
                lastStopPace = res.point.rollingPaceSecPerKm
            }
            assertNull("Expected null rolling pace after 35s stop (alpha=$alpha)", lastStopPace)

            // Next +5m in 2s step at t=62s -> 30s window has ~5m / 30s = 0.1667 m/s (~6000 s/km)
            val resumed = (
                filter.process(
                    RawGpsFix(
                        timestampMs = 62_000L,
                        latitude = 105.0 / metersPerDegLat,
                        longitude = 0.0,
                        accuracyMeters = 4f,
                        reportedSpeedMps = 2.5f,
                    ),
                ) as GpsFilterResult.Accepted
                ).point
            assertNotNull("Expected fresh pace after resuming (alpha=$alpha)", resumed.rollingPaceSecPerKm)
            assertEquals(
                "Zombie EMA pulled resumed pace off fresh 30s window (alpha=$alpha)",
                6_000.0,
                resumed.rollingPaceSecPerKm!!,
                50.0,
            )
        }
    }

    @Test
    fun `GpsFilter restoreFromPoints breakSegment false guards flat non-monotonic and negative movingTimeMs`() {
        val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)

        fun point(seq: Int, tsMs: Long, distMeters: Double, movingMs: Long): FilteredTrackPoint {
            return FilteredTrackPoint(
                sequenceIndex = seq,
                segmentIndex = 0,
                timestampMs = tsMs,
                latitude = distMeters / metersPerDegLat,
                longitude = 0.0,
                altitudeMeters = null,
                accuracyMeters = 4f,
                speedMps = 2.0f,
                cumulativeDistanceMeters = distMeters,
                movingTimeMs = movingMs,
                elapsedTimeMs = tsMs,
                isMoving = true,
                rollingPaceSecPerKm = null,
            )
        }

        // Case 2A: flat movingTimeMs = 0L across advancing distances
        val flatZero = GpsFilter()
        flatZero.restoreFromPoints(
            points = (0..25).map { point(it, it * 1_000L, it * 2.0, 0L) },
            initialMovingTimeMs = 0L,
            paused = false,
            breakSegment = false,
        )
        val flatZeroNext1 = (
            flatZero.process(RawGpsFix(27_000L, 54.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 2.0f))
                as GpsFilterResult.Accepted
            ).point
        assertNull(flatZeroNext1.rollingPaceSecPerKm)
        val flatZeroNext2 = (
            flatZero.process(RawGpsFix(29_000L, 58.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 2.0f))
                as GpsFilterResult.Accepted
            ).point
        assertEquals(500.0, flatZeroNext2.rollingPaceSecPerKm!!, 2.0)

        // Case 2B: equal non-zero movingTimeMs = 5_000L across advancing distances
        val flatNonZero = GpsFilter()
        flatNonZero.restoreFromPoints(
            points = (0..25).map { point(it, it * 1_000L, it * 2.0, 5_000L) },
            initialMovingTimeMs = 5_000L,
            paused = false,
            breakSegment = false,
        )
        val flatNonZeroNext1 = (
            flatNonZero.process(RawGpsFix(27_000L, 54.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 2.0f))
                as GpsFilterResult.Accepted
            ).point
        assertNull(flatNonZeroNext1.rollingPaceSecPerKm)
        val flatNonZeroNext2 = (
            flatNonZero.process(RawGpsFix(29_000L, 58.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 2.0f))
                as GpsFilterResult.Accepted
            ).point
        assertEquals(500.0, flatNonZeroNext2.rollingPaceSecPerKm!!, 2.0)

        // Case 2C: initialMovingTimeMs = 100_000L with flat/mismatched restored movingTimeMs = 0L
        val mismatchedClock = GpsFilter()
        mismatchedClock.restoreFromPoints(
            points = (0..100).map { point(it, it * 1_000L, it * 2.0, 0L) },
            initialMovingTimeMs = 100_000L,
            paused = false,
            breakSegment = false,
        )
        val mismatchedNext1 = (
            mismatchedClock.process(RawGpsFix(102_000L, 204.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 2.0f))
                as GpsFilterResult.Accepted
            ).point
        assertNull(mismatchedNext1.rollingPaceSecPerKm)
        val mismatchedNext2 = (
            mismatchedClock.process(RawGpsFix(104_000L, 208.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 2.0f))
                as GpsFilterResult.Accepted
            ).point
        assertEquals(500.0, mismatchedNext2.rollingPaceSecPerKm!!, 2.0)

        // Case 2D: non-monotonic movingTimeMs [10_000, 5_000, 8_000]
        val nonMonotonic = GpsFilter()
        nonMonotonic.restoreFromPoints(
            points = listOf(
                point(0, 0L, 0.0, 10_000L),
                point(1, 1_000L, 3.0, 5_000L),
                point(2, 2_000L, 6.0, 8_000L),
            ),
            initialMovingTimeMs = 8_000L,
            paused = false,
            breakSegment = false,
        )
        val nonMonoNext1 = (
            nonMonotonic.process(RawGpsFix(5_000L, 15.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 3.0f))
                as GpsFilterResult.Accepted
            ).point
        val nonMonoNext2 = (
            nonMonotonic.process(RawGpsFix(6_000L, 18.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 3.0f))
                as GpsFilterResult.Accepted
            ).point
        assertEquals(333.33, nonMonoNext1.rollingPaceSecPerKm!!, 2.0)
        assertEquals(333.33, nonMonoNext2.rollingPaceSecPerKm!!, 2.0)

        // Case 2E: negative movingTimeMs [-10_000, -5_000, 0]
        val negative = GpsFilter()
        negative.restoreFromPoints(
            points = listOf(
                point(0, 0L, 0.0, -10_000L),
                point(1, 1_000L, 3.0, -5_000L),
                point(2, 2_000L, 6.0, 0L),
            ),
            initialMovingTimeMs = 0L,
            paused = false,
            breakSegment = false,
        )
        val negNext1 = (
            negative.process(RawGpsFix(3_000L, 9.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 3.0f))
                as GpsFilterResult.Accepted
            ).point
        assertNull(negNext1.rollingPaceSecPerKm)
        val negNext2 = (
            negative.process(RawGpsFix(4_000L, 12.0 / metersPerDegLat, 0.0, accuracyMeters = 4f, reportedSpeedMps = 3.0f))
                as GpsFilterResult.Accepted
            ).point
        assertEquals(333.33, negNext2.rollingPaceSecPerKm!!, 2.0)
    }
}
