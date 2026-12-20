package com.robinworld.runtracker.domain

import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.audio.AudioCueScheduler
import com.robinworld.runtracker.domain.audio.CuePhraseFormatter
import com.robinworld.runtracker.domain.audio.RunEventType
import com.robinworld.runtracker.domain.gps.ElevationSmoother
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.gps.GpsFilter
import com.robinworld.runtracker.domain.gps.GpsFilterConfig
import com.robinworld.runtracker.domain.gps.GpsFilterResult
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.PolylineEncoder
import com.robinworld.runtracker.domain.gps.RawGpsFix
import com.robinworld.runtracker.domain.metrics.GapCalculator
import com.robinworld.runtracker.domain.metrics.PaceZone
import com.robinworld.runtracker.domain.metrics.PaceZoneCalculator
import com.robinworld.runtracker.domain.metrics.SplitCalculator
import com.robinworld.runtracker.domain.pr.PersonalRecordDetector
import com.robinworld.runtracker.domain.training.DailyRunLoad
import com.robinworld.runtracker.domain.training.PmcCalculator
import com.robinworld.runtracker.domain.training.RtssCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainPipelineIntegrationTest {

    @Test
    fun `full 5K-plus hilly run with jitter spike and pause flows coherently across all domain engines`() {
        val settings = UserSettings(
            distanceUnit = DistanceUnit.KM,
            thresholdPaceSecPerKm = 270.0, // 4:30/km (3.70 m/s)
            autoPauseEnabled = true,
            autoPauseSpeedThresholdMps = 0.8f,
            audioCuesEnabled = true,
            cueTriggerMode = CueTriggerMode.DISTANCE,
            cueDistanceIntervalMeters = 1_000,
            cueWarmupRampEnabled = false,
        )

        val gpsFilter = GpsFilter(
            GpsFilterConfig(
                autoPauseEnabled = settings.autoPauseEnabled,
                autoPauseSpeedThresholdMps = settings.autoPauseSpeedThresholdMps,
            ),
        )
        val elevationSmoother = ElevationSmoother()
        val cueScheduler = AudioCueScheduler(settings)

        val acceptedPoints = ArrayList<FilteredTrackPoint>()
        val smoothedAltitudes = ArrayList<Double?>()
        val spokenCues = ArrayList<String>()

        spokenCues.add(CuePhraseFormatter.formatRunEvent(RunEventType.START, settings))

        val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        val startLat = 37.7749
        val startLon = -122.4194

        var tMs = 1_700_000_000_000L
        var northMeters = 0.0

        fun emitFix(
            dtMs: Long,
            advanceMeters: Double,
            altitudeMeters: Double?,
            accuracyMeters: Float = 5f,
            reportedSpeedMps: Float? = null,
            transientOffsetMeters: Double = 0.0,
        ) {
            tMs += dtMs
            northMeters += advanceMeters
            val lat = startLat + ((northMeters + transientOffsetMeters) / metersPerDegLat)
            val result = gpsFilter.process(
                RawGpsFix(
                    timestampMs = tMs,
                    latitude = lat,
                    longitude = startLon,
                    altitudeMeters = altitudeMeters,
                    accuracyMeters = accuracyMeters,
                    reportedSpeedMps = reportedSpeedMps,
                ),
            )
            if (result is GpsFilterResult.Accepted) {
                val elev = elevationSmoother.addSample(result.point.altitudeMeters)
                val pointWithSmoothedAlt = result.point.copy(altitudeMeters = elev.smoothedAltitudeMeters)
                acceptedPoints.add(pointWithSmoothedAlt)
                smoothedAltitudes.add(elev.smoothedAltitudeMeters)
                cueScheduler.onTrackPoint(
                    point = pointWithSmoothedAlt,
                    elevationGainMeters = elev.elevationGainMeters,
                )?.let { announcement ->
                    spokenCues.add(CuePhraseFormatter.format(announcement, settings))
                }
            }
        }

        // Initial fix at 50m elevation
        emitFix(dtMs = 0L, advanceMeters = 0.0, altitudeMeters = 50.0, reportedSpeedMps = 3.6f)

        // Leg 1: 2.7 km uphill climb (+50m elevation over 2700m, ~3.6 m/s -> 750s)
        // Includes one poor-accuracy outlier fix and one impossible GPS teleport jump mid-leg
        for (step in 1..150) {
            if (step == 30) {
                // Poor accuracy fix rejected
                emitFix(
                    dtMs = 1_000L,
                    advanceMeters = 0.0,
                    altitudeMeters = 60.0,
                    accuracyMeters = 45f,
                    transientOffsetMeters = 3.6,
                )
                // Impossible speed teleport fix rejected
                emitFix(
                    dtMs = 1_000L,
                    advanceMeters = 0.0,
                    altitudeMeters = 60.0,
                    accuracyMeters = 5f,
                    transientOffsetMeters = 500.0,
                )
                // Next real fix happens 3s later (+18m total over the 5s step)
                emitFix(dtMs = 3_000L, advanceMeters = 18.0, altitudeMeters = 50.0 + (step / 150.0) * 50.0, reportedSpeedMps = 3.6f)
                continue
            }
            val alt = 50.0 + (step / 150.0) * 50.0 + if (step == 50) 30.0 else 0.0 // includes 30m alt spike
            emitFix(dtMs = 5_000L, advanceMeters = 18.0, altitudeMeters = alt, reportedSpeedMps = 3.6f)
        }

        // Brief stationary micro-jitter stop (15s) that auto-pauses
        for (j in 1..3) {
            emitFix(
                dtMs = 5_000L,
                advanceMeters = 0.0,
                altitudeMeters = 100.0,
                accuracyMeters = 8f,
                reportedSpeedMps = 0.2f,
                transientOffsetMeters = if (j % 2 == 0) 1.0 else -1.0,
            )
        }

        // Manual pause for 2 minutes with 100m walk while paused
        gpsFilter.onPause()
        spokenCues.add(CuePhraseFormatter.formatRunEvent(RunEventType.PAUSE, settings))
        tMs += 120_000L
        northMeters += 100.0
        gpsFilter.onResume()
        spokenCues.add(CuePhraseFormatter.formatRunEvent(RunEventType.RESUME, settings))
        // Resume anchor fix starts segment 1 without adding pause teleport distance
        emitFix(dtMs = 0L, advanceMeters = 0.0, altitudeMeters = 100.0, reportedSpeedMps = 4.0f)

        // Leg 2: 2.7 km flat/downhill finish at faster tempo (~4.0 m/s -> 675s)
        for (step in 1..135) {
            val alt = 100.0 - (step / 135.0) * 30.0
            emitFix(dtMs = 5_000L, advanceMeters = 20.0, altitudeMeters = alt, reportedSpeedMps = 4.0f)
        }
        spokenCues.add(CuePhraseFormatter.formatRunEvent(RunEventType.FINISH, settings))

        // 1. Distance & elevation assertions
        val lastPoint = acceptedPoints.last()
        assertEquals(5_400.0, lastPoint.cumulativeDistanceMeters, 15.0)
        assertTrue(lastPoint.elapsedTimeMs > lastPoint.movingTimeMs + 130_000L)
        assertTrue(elevationSmoother.snapshot().elevationGainMeters in 44.0..51.0)
        assertTrue(elevationSmoother.snapshot().elevationLossMeters in 24.0..31.0)

        // 2. Polyline encode/decode round-trip & simplification
        val latLons = acceptedPoints.map { LatLon(it.latitude, it.longitude) }
        val encoded = PolylineEncoder.encode(latLons)
        assertTrue(encoded.isNotEmpty())
        assertEquals(latLons.size, PolylineEncoder.decode(encoded).size)
        assertTrue(PolylineEncoder.simplify(latLons, 5.0).size < latLons.size)

        // 3. Audio cues: Start + 1km + 2km + Pause + Resume + 3km + 4km + 5km + Finish = 9 spoken phrases
        assertEquals(9, spokenCues.size)
        assertEquals("Run started.", spokenCues[0])
        assertTrue("Expected ~1km cue, got: ${spokenCues[1]}", spokenCues[1].contains("kilometer") && spokenCues[1].contains("in."))
        assertTrue("Expected ~2km cue, got: ${spokenCues[2]}", spokenCues[2].contains("2") && spokenCues[2].contains("kilometers in."))
        assertEquals("Run paused.", spokenCues[3])
        assertEquals("Run resumed.", spokenCues[4])
        assertTrue("Expected ~3km cue, got: ${spokenCues[5]}", spokenCues[5].contains("3") && spokenCues[5].contains("kilometers in."))
        assertTrue("Expected ~5km cue, got: ${spokenCues[7]}", spokenCues[7].contains("5") && spokenCues[7].contains("kilometers in."))
        assertEquals("Run completed.", spokenCues[8])

        // 4. Splits (5 full KM splits + 1 partial 400m split = 6 splits)
        val kmSplits = SplitCalculator.calculateSplits(acceptedPoints, DistanceUnit.KM)
        assertEquals(6, kmSplits.size)
        assertEquals(1_000.0, kmSplits[0].distanceMeters, 1e-6)
        assertEquals(400.0, kmSplits[5].distanceMeters, 15.0)
        val totalSplitMovingMs = kmSplits.sumOf { it.durationMs }
        assertEquals(lastPoint.movingTimeMs, totalSplitMovingMs)

        // 5. GAP & NGP (with 50m climb and 30m descent, NGP speed should be valid and realistic)
        val ngp = GapCalculator.computeNgp(acceptedPoints)
        assertNotNull(ngp.ngpSpeedMps)
        assertNotNull(ngp.ngpSecPerKm)
        assertTrue(ngp.ngpSpeedMps!! in 3.5..4.5)

        // 6. Pace zones Z1-Z5
        val zoneTimes = PaceZoneCalculator.computeTimeInZones(
            acceptedPoints,
            settings.thresholdPaceSecPerKm,
        )
        assertEquals(lastPoint.movingTimeMs, zoneTimes.values.sum())
        assertTrue(zoneTimes[PaceZone.Z4_THRESHOLD]!! > 0L)
        assertTrue(zoneTimes[PaceZone.Z5_INTERVAL]!! > 0L)

        // 7. Personal records: 400M, 1K, 1MI, 5K detected
        val prs = PersonalRecordDetector.detect(acceptedPoints)
        assertEquals(listOf("400M", "1K", "1MI", "5K"), prs.map { it.distanceKey })
        // 400M PR should occur in faster Leg 2 (~4.0 m/s -> ~100s)
        val pr400 = prs.first { it.distanceKey == "400M" }
        assertEquals(100_000.0, pr400.durationMs.toDouble(), 2_000.0)
        // 5K PR spans across the pause, so elapsed PR duration > 5K moving time
        val pr5K = prs.first { it.distanceKey == "5K" }
        assertTrue(pr5K.durationMs > 1_300_000L)

        // 8. rTSS & PMC
        val rtss = RtssCalculator.calculate(
            movingTimeMs = lastPoint.movingTimeMs,
            ngpSpeedMps = ngp.ngpSpeedMps!!,
            thresholdPaceSecPerKm = settings.thresholdPaceSecPerKm,
        )
        assertTrue(rtss in 30.0..70.0)

        val pmc = PmcCalculator.calculateDailySeries(
            listOf(
                DailyRunLoad(epochDay = 20_000L, rtss = rtss),
                DailyRunLoad(epochDay = 20_002L, rtss = rtss * 0.8),
            ),
        )
        assertEquals(3, pmc.size)
        assertTrue(pmc.last().ctl > 0.0)
        assertTrue(pmc.last().atl > pmc.last().ctl)
        assertFalse(pmc.last().tsb.isNaN())
    }
}
