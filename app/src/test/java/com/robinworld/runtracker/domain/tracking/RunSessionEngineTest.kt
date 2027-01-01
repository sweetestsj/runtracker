package com.robinworld.runtracker.domain.tracking

import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.audio.RunEventType
import com.robinworld.runtracker.domain.gps.FilteredTrackPoint
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.gps.GpsRejectReason
import com.robinworld.runtracker.domain.gps.PolylineEncoder
import com.robinworld.runtracker.domain.gps.RawGpsFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunSessionEngineTest {

    private val metersPerDegLat = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
    private val baseLat = 37.7749
    private val baseLon = -122.4194

    private fun latAtNorthMeters(northMeters: Double): Double {
        return baseLat + (northMeters / metersPerDegLat)
    }

    @Test
    fun `start emits START event cue when enabled and suppresses when disabled`() {
        val engine = RunSessionEngine()
        val withEvents = engine.start(
            runId = 1L,
            startedAtMs = 1_000L,
            settings = UserSettings(audioCuesEnabled = true, cueSpeakRunEvents = true),
        )
        assertEquals(RunSessionState.RECORDING, withEvents.snapshot.state)
        assertEquals(1, withEvents.cues.size)
        val cue = withEvents.cues.single() as SessionCue.Event
        assertEquals(RunEventType.START, cue.eventType)
        assertEquals("Run started.", cue.spokenText)

        val withoutEvents = engine.start(
            runId = 2L,
            startedAtMs = 2_000L,
            settings = UserSettings(audioCuesEnabled = true, cueSpeakRunEvents = false),
        )
        assertTrue(withoutEvents.cues.isEmpty())
    }

    @Test
    fun `location fixes filter invalid points smooth elevation emit distance cues and compute finish summary`() {
        val engine = RunSessionEngine()
        val settings = UserSettings(
            distanceUnit = DistanceUnit.KM,
            thresholdPaceSecPerKm = 300.0,
            autoPauseEnabled = true,
            audioCuesEnabled = true,
            cueTriggerMode = CueTriggerMode.DISTANCE,
            cueDistanceIntervalMeters = 500,
            cueWarmupRampEnabled = false,
        )
        engine.start(runId = 7L, startedAtMs = 1_000_000L, settings = settings)

        // Fix 0 at 0m
        val r0 = engine.onLocationFix(
            RawGpsFix(1_000_000L, latAtNorthMeters(0.0), baseLon, altitudeMeters = 50.0, accuracyMeters = 5f, reportedSpeedMps = 4.0f),
            nowMs = 1_000_000L,
        )
        assertNotNull(r0.acceptedPoint)

        // Poor accuracy fix rejected
        val poor = engine.onLocationFix(
            RawGpsFix(1_002_000L, latAtNorthMeters(50.0), baseLon, accuracyMeters = 45f),
            nowMs = 1_002_000L,
        )
        assertEquals(GpsRejectReason.POOR_ACCURACY, poor.rejectReason)
        assertNull(poor.acceptedPoint)

        // Teleport spike rejected
        val spike = engine.onLocationFix(
            RawGpsFix(1_003_000L, latAtNorthMeters(2_000.0), baseLon, accuracyMeters = 5f),
            nowMs = 1_003_000L,
        )
        assertEquals(GpsRejectReason.IMPOSSIBLE_SPEED, spike.rejectReason)

        // Run 1212m at ~4.0 m/s in 25s steps (101m per 25s) climbing +12m
        val progressCues = ArrayList<SessionCue.Progress>()
        for (step in 1..12) {
            val dist = step * 101.0
            val ts = 1_000_000L + step * 25_000L
            val alt = 50.0 + step * 1.0
            val res = engine.onLocationFix(
                RawGpsFix(
                    timestampMs = ts,
                    latitude = latAtNorthMeters(dist),
                    longitude = baseLon,
                    altitudeMeters = alt,
                    accuracyMeters = 4f,
                    reportedSpeedMps = 4.0f,
                ),
                nowMs = ts,
            )
            res.cues.filterIsInstance<SessionCue.Progress>().forEach(progressCues::add)
        }

        // Should have fired cues at 505m (500m threshold) and 1010m (1000m threshold)
        assertEquals(2, progressCues.size)
        assertTrue("Expected ~505m cue, got: ${progressCues[0].spokenText}", progressCues[0].spokenText.contains("Point 5 kilometers in."))
        assertTrue("Expected ~1010m cue, got: ${progressCues[1].spokenText}", progressCues[1].spokenText.contains("1 point 01 kilometers in."))

        val finish = engine.finish(nowMs = 1_300_000L)
        assertEquals(RunSessionState.FINISHED, finish.snapshot.state)
        val finishEvent = finish.cues.single() as SessionCue.Event
        assertEquals(RunEventType.FINISH, finishEvent.eventType)

        val summary = finish.summary!!
        assertEquals(1_212.0, summary.distanceMeters, 3.0)
        assertEquals(300_000L, summary.movingTimeMs)
        assertEquals(300_000L, summary.elapsedTimeMs)
        assertTrue(summary.elevationGainMeters >= 6.0)
        assertEquals(2, summary.splitsKm.size) // 1000m + 200m
        assertEquals(1, summary.splitsMile.size) // partial 0.75mi
        assertEquals(listOf("400M", "1K"), summary.personalRecords.map { it.distanceKey })
        assertNotNull(summary.ngpSecPerKm)
        assertNotNull(summary.rtss)
        assertTrue(PolylineEncoder.decode(summary.encodedPolyline).size >= 10)
    }

    @Test
    fun `auto-pause requires sustained low speed for 5s and resumes cleanly when moving again`() {
        val engine = RunSessionEngine(autoPauseDelayMs = 5_000L)
        val settings = UserSettings(
            autoPauseEnabled = true,
            autoPauseSpeedThresholdMps = 0.8f,
            audioCuesEnabled = true,
            cueSpeakRunEvents = true,
        )
        engine.start(1L, 0L, settings)

        // Move 40m in 10s
        engine.onLocationFix(RawGpsFix(0L, latAtNorthMeters(0.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f), 0L)
        engine.onLocationFix(RawGpsFix(10_000L, latAtNorthMeters(40.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f), 10_000L)
        assertEquals(RunSessionState.RECORDING, engine.state())
        assertEquals(10_000L, engine.snapshot().movingTimeMs)

        // Low speed fix #1 at 12s (only 0s sustained -> stays RECORDING)
        val slow1 = engine.onLocationFix(
            RawGpsFix(12_000L, latAtNorthMeters(40.2), baseLon, accuracyMeters = 6f, reportedSpeedMps = 0.2f),
            12_000L,
        )
        assertEquals(RunSessionState.RECORDING, slow1.snapshot.state)
        assertTrue(slow1.cues.isEmpty())

        // Low speed fix #2 at 14s (2s sustained < 5s -> stays RECORDING)
        val slow2 = engine.onLocationFix(
            RawGpsFix(14_000L, latAtNorthMeters(40.1), baseLon, accuracyMeters = 6f, reportedSpeedMps = 0.1f),
            14_000L,
        )
        assertEquals(RunSessionState.RECORDING, slow2.snapshot.state)

        // Low speed fix #3 at 17s (17 - 12 = 5s >= 5s -> AUTO_PAUSED!)
        val slow3 = engine.onLocationFix(
            RawGpsFix(17_000L, latAtNorthMeters(40.0), baseLon, accuracyMeters = 6f, reportedSpeedMps = 0.0f),
            17_000L,
        )
        assertEquals(RunSessionState.AUTO_PAUSED, slow3.snapshot.state)
        val autoPauseCue = slow3.cues.single() as SessionCue.Event
        assertEquals(RunEventType.AUTO_PAUSE, autoPauseCue.eventType)
        val movingAtAutoPause = slow3.snapshot.movingTimeMs

        // Ticking while AUTO_PAUSED advances elapsedTimeMs ONLY, never movingTimeMs
        val tickWhileAutoPaused = engine.onTick(47_000L)
        assertEquals(RunSessionState.AUTO_PAUSED, tickWhileAutoPaused.snapshot.state)
        assertEquals(47_000L, tickWhileAutoPaused.snapshot.elapsedTimeMs)
        assertEquals(movingAtAutoPause, tickWhileAutoPaused.snapshot.movingTimeMs)

        // Moving again at 50s (+12m north, 4.0 m/s) -> AUTO_RESUME in segment 1 WITHOUT adding 33s auto-pause downtime!
        val resumeFix = engine.onLocationFix(
            RawGpsFix(50_000L, latAtNorthMeters(52.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            50_000L,
        )
        assertEquals(RunSessionState.RECORDING, resumeFix.snapshot.state)
        val autoResumeCue = resumeFix.cues.single() as SessionCue.Event
        assertEquals(RunEventType.AUTO_RESUME, autoResumeCue.eventType)
        assertEquals(1, resumeFix.acceptedPoint!!.segmentIndex)
        assertEquals(movingAtAutoPause, resumeFix.snapshot.movingTimeMs)
        assertEquals(40.0, resumeFix.snapshot.distanceMeters, 1.5)

        // Subsequent fix in segment 1 (+12m in 3s = 4.0 m/s) advances movingTimeMs by 3s and preserves accurate rolling pace (~250 sec/km)
        val postResumeFix = engine.onLocationFix(
            RawGpsFix(53_000L, latAtNorthMeters(64.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            53_000L,
        )
        assertEquals(movingAtAutoPause + 3_000L, postResumeFix.snapshot.movingTimeMs)
        assertEquals(52.0, postResumeFix.snapshot.distanceMeters, 1.5)
        assertNotNull(postResumeFix.acceptedPoint?.rollingPaceSecPerKm)
        assertEquals(250.0, postResumeFix.acceptedPoint!!.rollingPaceSecPerKm!!, 5.0)
    }

    @Test
    fun `manual pause and resume isolate segmentIndex without adding teleport distance and onTick triggers time cues`() {
        val engine = RunSessionEngine()
        val settings = UserSettings(
            autoPauseEnabled = false,
            audioCuesEnabled = true,
            cueTriggerMode = CueTriggerMode.TIME,
            cueTimeIntervalSeconds = 30,
            cueSpeakRunEvents = true,
        )
        engine.start(2L, 0L, settings)
        engine.onLocationFix(RawGpsFix(0L, latAtNorthMeters(0.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f), 0L)
        engine.onLocationFix(RawGpsFix(20_000L, latAtNorthMeters(80.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f), 20_000L)

        // Tick at 30s fires TIME cue!
        val tick30 = engine.onTick(30_000L)
        assertEquals(30_000L, tick30.snapshot.movingTimeMs)
        assertEquals(1, tick30.cues.filterIsInstance<SessionCue.Progress>().size)

        // Pause at 30s
        val paused = engine.pause(30_000L)
        assertEquals(RunSessionState.PAUSED, paused.snapshot.state)
        assertEquals(RunEventType.PAUSE, (paused.cues.single() as SessionCue.Event).eventType)

        // Fix while paused is rejected
        val rejectedDuringPause = engine.onLocationFix(
            RawGpsFix(45_000L, latAtNorthMeters(200.0), baseLon, accuracyMeters = 4f),
            45_000L,
        )
        assertEquals(GpsRejectReason.PAUSED, rejectedDuringPause.rejectReason)

        // Tick while paused does NOT advance movingTimeMs or fire time cues
        val tickDuringPause = engine.onTick(90_000L)
        assertEquals(90_000L, tickDuringPause.snapshot.elapsedTimeMs)
        assertEquals(30_000L, tickDuringPause.snapshot.movingTimeMs)
        assertTrue(tickDuringPause.cues.isEmpty())

        // Resume at 90s, 500m away -> segmentIndex increments to 1 and distance stays 80m!
        val resumed = engine.resume(90_000L)
        assertEquals(RunSessionState.RECORDING, resumed.snapshot.state)
        assertEquals(RunEventType.RESUME, (resumed.cues.single() as SessionCue.Event).eventType)

        val anchorAfterResume = engine.onLocationFix(
            RawGpsFix(91_000L, latAtNorthMeters(580.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            91_000L,
        )
        assertNotNull(anchorAfterResume.acceptedPoint)
        assertEquals(1, anchorAfterResume.acceptedPoint!!.segmentIndex)
        assertEquals(80.0, anchorAfterResume.snapshot.distanceMeters, 1.5)
    }

    @Test
    fun `updateSettings live-updates cues and auto-pause without firing stale backlog cues`() {
        val engine = RunSessionEngine(autoPauseDelayMs = 2_000L)
        engine.start(
            3L,
            0L,
            UserSettings(
                audioCuesEnabled = false,
                autoPauseEnabled = true,
                cueTriggerMode = CueTriggerMode.DISTANCE,
                cueDistanceIntervalMeters = 500,
            ),
        )
        engine.onLocationFix(RawGpsFix(0L, latAtNorthMeters(0.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f), 0L)
        engine.onLocationFix(RawGpsFix(200_000L, latAtNorthMeters(800.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f), 200_000L)

        // Enable cues mid-run at 800m: must NOT fire stale 500m cue!
        val updateRes = engine.updateSettings(
            UserSettings(
                audioCuesEnabled = true,
                autoPauseEnabled = true,
                cueTriggerMode = CueTriggerMode.DISTANCE,
                cueDistanceIntervalMeters = 500,
            ),
        )
        assertTrue(updateRes.cues.isEmpty())

        val at900 = engine.onLocationFix(
            RawGpsFix(225_000L, latAtNorthMeters(900.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            225_000L,
        )
        assertTrue(at900.cues.isEmpty())

        // Cross 1000m fires cleanly
        val at1010 = engine.onLocationFix(
            RawGpsFix(252_500L, latAtNorthMeters(1_010.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            252_500L,
        )
        assertEquals(1, at1010.cues.filterIsInstance<SessionCue.Progress>().size)

        // Enter AUTO_PAUSED, then turn autoPauseEnabled OFF -> resumes to RECORDING
        engine.onLocationFix(RawGpsFix(255_000L, latAtNorthMeters(1_010.0), baseLon, accuracyMeters = 5f, reportedSpeedMps = 0.0f), 255_000L)
        engine.onLocationFix(RawGpsFix(258_000L, latAtNorthMeters(1_010.0), baseLon, accuracyMeters = 5f, reportedSpeedMps = 0.0f), 258_000L)
        assertEquals(RunSessionState.AUTO_PAUSED, engine.state())

        val disabledAutoPause = engine.updateSettings(
            UserSettings(audioCuesEnabled = true, autoPauseEnabled = false),
        )
        assertEquals(RunSessionState.RECORDING, disabledAutoPause.snapshot.state)
    }

    @Test
    fun `restoreFromCrash reconstructs Room trackpoints without stale cues or split distortion`() {
        val engine = RunSessionEngine()
        val settings = UserSettings(
            audioCuesEnabled = true,
            cueTriggerMode = CueTriggerMode.DISTANCE,
            cueDistanceIntervalMeters = 500,
        )
        // Simulate TrackPointEntity rows restored from Room (movingTimeMs = 0L in Room rows!)
        val restoredPoints = listOf(
            FilteredTrackPoint(
                sequenceIndex = 0,
                segmentIndex = 0,
                timestampMs = 1_000L,
                latitude = latAtNorthMeters(0.0),
                longitude = baseLon,
                altitudeMeters = 20.0,
                accuracyMeters = 4f,
                speedMps = 4.0f,
                cumulativeDistanceMeters = 0.0,
                movingTimeMs = 0L,
                elapsedTimeMs = 0L,
                isMoving = true,
                rollingPaceSecPerKm = null,
            ),
            FilteredTrackPoint(
                sequenceIndex = 1,
                segmentIndex = 0,
                timestampMs = 151_000L,
                latitude = latAtNorthMeters(600.0),
                longitude = baseLon,
                altitudeMeters = 25.0,
                accuracyMeters = 4f,
                speedMps = 4.0f,
                cumulativeDistanceMeters = 600.0,
                movingTimeMs = 0L,
                elapsedTimeMs = 150_000L,
                isMoving = true,
                rollingPaceSecPerKm = null,
            ),
        )

        val restored = engine.restoreFromCrash(
            runId = 99L,
            startedAtMs = 1_000L,
            initialElapsedMs = 180_000L, // e.g., paused 30s
            initialMovingMs = 150_000L,
            existingPoints = restoredPoints,
            wasPaused = true,
            settings = settings,
        )
        assertEquals(RunSessionState.PAUSED, restored.snapshot.state)
        assertEquals(600.0, restored.snapshot.distanceMeters, 0.01)
        assertEquals(150_000L, restored.snapshot.movingTimeMs)
        assertEquals(0, engine.pendingFlushCount())

        // Resume at 190s and add post-recovery fixes up to 1200m in 150s
        engine.resume(nowMs = 190_000L)
        // Anchor fix at 600m (segment 1)
        val post1 = engine.onLocationFix(
            RawGpsFix(190_000L, latAtNorthMeters(600.0), baseLon, altitudeMeters = 25.0, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            nowMs = 190_000L,
        )
        assertTrue(post1.cues.isEmpty()) // Must NOT re-fire 500m cue!
        assertEquals(1, post1.acceptedPoint!!.segmentIndex)

        // Advance +600m in 150s -> total 1200m, crosses 1000m cue!
        val post2 = engine.onLocationFix(
            RawGpsFix(340_000L, latAtNorthMeters(1_200.0), baseLon, altitudeMeters = 30.0, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            nowMs = 340_000L,
        )
        assertEquals(1, post2.cues.filterIsInstance<SessionCue.Progress>().size)
        assertTrue("Expected 1.2km cue, got: ${post2.cues.filterIsInstance<SessionCue.Progress>().single().spokenText}", post2.cues.filterIsInstance<SessionCue.Progress>().single().spokenText.contains("1 point 2 kilometers in."))
        assertEquals(2, engine.pendingFlushCount())

        val summary = engine.finish(nowMs = 340_000L).summary!!
        assertEquals(1_200.0, summary.distanceMeters, 2.0)
        assertEquals(300_000L, summary.movingTimeMs)
        // Split 1 (1000m): 600m in 150s + 400m in 100s = 250_000ms (excludes 39s pause cleanly!)
        assertEquals(2, summary.splitsKm.size)
        assertEquals(250_000.0, summary.splitsKm[0].durationMs.toDouble(), 2_000.0)
        assertEquals(listOf("400M", "1K"), summary.personalRecords.map { it.distanceKey })
    }

    @Test
    fun `restoreFromCrash with wasPaused false resumes recording seamlessly and AUTO_PAUSED rejects single teleport spikes`() {
        val engine = RunSessionEngine(autoPauseDelayMs = 2_000L)
        val settings = UserSettings(autoPauseEnabled = true, autoPauseSpeedThresholdMps = 0.8f)

        val restoredPoints = listOf(
            FilteredTrackPoint(
                sequenceIndex = 0,
                segmentIndex = 0,
                timestampMs = 1_000L,
                latitude = latAtNorthMeters(0.0),
                longitude = baseLon,
                altitudeMeters = 10.0,
                accuracyMeters = 4f,
                speedMps = 4.0f,
                cumulativeDistanceMeters = 0.0,
                movingTimeMs = 0L,
                elapsedTimeMs = 0L,
                isMoving = true,
                rollingPaceSecPerKm = null,
            ),
            FilteredTrackPoint(
                sequenceIndex = 1,
                segmentIndex = 0,
                timestampMs = 26_000L,
                latitude = latAtNorthMeters(100.0),
                longitude = baseLon,
                altitudeMeters = 10.0,
                accuracyMeters = 4f,
                speedMps = 4.0f,
                cumulativeDistanceMeters = 100.0,
                movingTimeMs = 0L,
                elapsedTimeMs = 25_000L,
                isMoving = true,
                rollingPaceSecPerKm = null,
            ),
        )

        val restored = engine.restoreFromCrash(
            runId = 12L,
            startedAtMs = 1_000L,
            initialElapsedMs = 25_000L,
            initialMovingMs = 25_000L,
            existingPoints = restoredPoints,
            wasPaused = false,
            settings = settings,
            nowMs = 31_000L,
        )
        assertEquals(RunSessionState.RECORDING, restored.snapshot.state)
        assertEquals(25_000L, restored.snapshot.movingTimeMs)

        // First fix after crash starts segment 1 cleanly without bridging the crash gap
        val contAnchor = engine.onLocationFix(
            RawGpsFix(31_000L, latAtNorthMeters(120.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            31_000L,
        )
        assertEquals(1, contAnchor.acceptedPoint!!.segmentIndex)
        assertEquals(100.0, contAnchor.snapshot.distanceMeters, 1.0)
        assertEquals(25_000L, contAnchor.snapshot.movingTimeMs)

        // Second fix in segment 1 advances distance (+20m -> 120m) and movingTime (+5s -> 30s)
        val cont = engine.onLocationFix(
            RawGpsFix(36_000L, latAtNorthMeters(140.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            36_000L,
        )
        assertEquals(120.0, cont.snapshot.distanceMeters, 1.0)
        assertEquals(30_000L, cont.snapshot.movingTimeMs)

        // Trigger AUTO_PAUSED (2s sustained low speed)
        engine.onLocationFix(RawGpsFix(38_000L, latAtNorthMeters(140.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 0.0f), 38_000L)
        engine.onLocationFix(RawGpsFix(41_000L, latAtNorthMeters(140.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 0.0f), 41_000L)
        assertEquals(RunSessionState.AUTO_PAUSED, engine.state())

        // Single teleport spike 5km away during AUTO_PAUSED MUST be rejected!
        val spike = engine.onLocationFix(
            RawGpsFix(43_000L, latAtNorthMeters(5_140.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            43_000L,
        )
        assertEquals(GpsRejectReason.IMPOSSIBLE_SPEED, spike.rejectReason)
        assertEquals(RunSessionState.AUTO_PAUSED, spike.snapshot.state)

        // Two consistent fixes 500m away (e.g. walked indoors while auto-paused) recover via re-anchor without adding 500m teleport
        val walk2 = engine.onLocationFix(
            RawGpsFix(46_000L, latAtNorthMeters(5_152.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            46_000L,
        )
        assertEquals(RunSessionState.RECORDING, walk2.snapshot.state)
        assertEquals(120.0, walk2.snapshot.distanceMeters, 1.0)
        assertEquals(2, walk2.acceptedPoint!!.segmentIndex)
    }

    @Test
    fun `restoreFromCrash clamps movingTimeMs to elapsedTimeMs and anchors nowMs across 1 hour gap`() {
        val engine = RunSessionEngine()
        val restoredPoints = listOf(
            FilteredTrackPoint(
                sequenceIndex = 0,
                segmentIndex = 0,
                timestampMs = 1_000L,
                latitude = latAtNorthMeters(0.0),
                longitude = baseLon,
                altitudeMeters = null,
                accuracyMeters = 4f,
                speedMps = 4.0f,
                cumulativeDistanceMeters = 0.0,
                movingTimeMs = 0L,
                elapsedTimeMs = 0L,
                isMoving = true,
                rollingPaceSecPerKm = null,
            ),
            FilteredTrackPoint(
                sequenceIndex = 1,
                segmentIndex = 0,
                timestampMs = 41_000L,
                latitude = latAtNorthMeters(160.0),
                longitude = baseLon,
                altitudeMeters = null,
                accuracyMeters = 4f,
                speedMps = 4.0f,
                cumulativeDistanceMeters = 160.0,
                movingTimeMs = 0L,
                elapsedTimeMs = 40_000L,
                isMoving = true,
                rollingPaceSecPerKm = null,
            ),
        )

        // Inconsistent DB row (initialMovingMs 95_000 > initialElapsedMs 40_000) + 1 hour crash gap
        val oneHourLaterMs = 41_000L + 3_600_000L
        val restored = engine.restoreFromCrash(
            runId = 77L,
            startedAtMs = 1_000L,
            initialElapsedMs = 40_000L,
            initialMovingMs = 95_000L,
            existingPoints = restoredPoints,
            wasPaused = false,
            settings = UserSettings(),
            nowMs = oneHourLaterMs,
        )
        assertEquals(40_000L, restored.snapshot.movingTimeMs)
        assertEquals(3_640_000L, restored.snapshot.elapsedTimeMs)
        assertTrue(restored.snapshot.movingTimeMs <= restored.snapshot.elapsedTimeMs)

        // Next tick 1s later adds ONLY 1s (not 1 hour!)
        val tick = engine.onTick(oneHourLaterMs + 1_000L)
        assertEquals(41_000L, tick.snapshot.movingTimeMs)
        assertEquals(3_641_000L, tick.snapshot.elapsedTimeMs)

        // Next fix 10km away after crash starts segment 1 without IMPOSSIBLE_SPEED lockout
        val postFix = engine.onLocationFix(
            RawGpsFix(oneHourLaterMs + 2_000L, latAtNorthMeters(10_160.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            nowMs = oneHourLaterMs + 2_000L,
        )
        assertNotNull(postFix.acceptedPoint)
        assertEquals(1, postFix.acceptedPoint!!.segmentIndex)
        assertEquals(160.0, postFix.snapshot.distanceMeters, 0.5)
    }

    @Test
    fun `onTick transitions to AUTO_PAUSED when stationary without fixes and auto-resumes without reportedSpeedMps`() {
        val engine = RunSessionEngine(autoPauseDelayMs = 5_000L)
        val settings = UserSettings(
            autoPauseEnabled = true,
            autoPauseSpeedThresholdMps = 0.8f,
            audioCuesEnabled = true,
            cueSpeakRunEvents = true,
        )
        engine.start(5L, 0L, settings)

        // Run 40m in 10s
        engine.onLocationFix(RawGpsFix(0L, latAtNorthMeters(0.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f), 0L)
        engine.onLocationFix(RawGpsFix(10_000L, latAtNorthMeters(40.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f), 10_000L)

        // Case A: runner stands completely still and FusedLocation stops emitting fixes (minUpdateDistanceMeters = 2f)
        for (sec in 11..14) {
            val tick = engine.onTick(sec * 1_000L)
            assertEquals(RunSessionState.RECORDING, tick.snapshot.state)
        }
        val autoPausedTick = engine.onTick(15_000L)
        assertEquals(RunSessionState.AUTO_PAUSED, autoPausedTick.snapshot.state)
        assertEquals(14_000L, autoPausedTick.snapshot.movingTimeMs)
        assertEquals(RunEventType.AUTO_PAUSE, (autoPausedTick.cues.single() as SessionCue.Event).eventType)

        // Remain AUTO_PAUSED for 60s
        val heldTick = engine.onTick(75_000L)
        assertEquals(RunSessionState.AUTO_PAUSED, heldTick.snapshot.state)
        assertEquals(14_000L, heldTick.snapshot.movingTimeMs)

        // Resume moving WITHOUT reportedSpeedMps (null): two fixes 1.5s apart trigger AUTO_RESUME cleanly!
        val firstMove = engine.onLocationFix(
            RawGpsFix(76_500L, latAtNorthMeters(45.5), baseLon, accuracyMeters = 4f, reportedSpeedMps = null),
            76_500L,
        )
        assertEquals(RunSessionState.AUTO_PAUSED, firstMove.snapshot.state)

        val secondMove = engine.onLocationFix(
            RawGpsFix(78_000L, latAtNorthMeters(51.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = null),
            78_000L,
        )
        assertEquals(RunSessionState.RECORDING, secondMove.snapshot.state)
        assertEquals(1, secondMove.acceptedPoint!!.segmentIndex)
        assertEquals(14_000L, secondMove.snapshot.movingTimeMs)
        assertEquals(RunEventType.AUTO_RESUME, (secondMove.cues.single() as SessionCue.Event).eventType)

        // Case B: slow fix sets lowSpeedStartMs at 80s, then GPS stops emitting -> onTick auto-pauses at 85s
        val slow = engine.onLocationFix(
            RawGpsFix(80_000L, latAtNorthMeters(51.2), baseLon, accuracyMeters = 4f, reportedSpeedMps = 0.2f),
            80_000L,
        )
        assertEquals(RunSessionState.RECORDING, slow.snapshot.state)
        assertEquals(RunSessionState.RECORDING, engine.onTick(84_000L).snapshot.state)
        val pausedFromSlowTick = engine.onTick(85_000L)
        assertEquals(RunSessionState.AUTO_PAUSED, pausedFromSlowTick.snapshot.state)
    }

    @Test
    fun `routePoints preserves segmentIndex breaks across pauses even at identical coordinates and rejects pre-start fixes`() {
        val engine = RunSessionEngine()
        engine.start(8L, 10_000L, UserSettings(autoPauseEnabled = false))

        // Stale pre-start fix must be rejected
        val stale = engine.onLocationFix(
            RawGpsFix(9_000L, latAtNorthMeters(500.0), baseLon, accuracyMeters = 4f),
            10_000L,
        )
        assertEquals(GpsRejectReason.NON_MONOTONIC_TIMESTAMP, stale.rejectReason)
        assertEquals(0, stale.snapshot.trackPointCount)

        // Segment 0
        engine.onLocationFix(RawGpsFix(10_000L, latAtNorthMeters(0.0), baseLon, accuracyMeters = 4f), 10_000L)
        engine.onLocationFix(RawGpsFix(20_000L, latAtNorthMeters(40.0), baseLon, accuracyMeters = 4f), 20_000L)

        // Pause and resume at the EXACT SAME coordinate -> segment 1 point must NOT be deduplicated away!
        engine.pause(20_000L)
        engine.resume(30_000L)
        engine.onLocationFix(RawGpsFix(30_000L, latAtNorthMeters(40.0), baseLon, accuracyMeters = 4f), 30_000L)
        val seg1Next = engine.onLocationFix(RawGpsFix(40_000L, latAtNorthMeters(80.0), baseLon, accuracyMeters = 4f), 40_000L)

        val route = seg1Next.snapshot.routePoints
        assertEquals(4, route.size)
        assertEquals(listOf(0, 0, 1, 1), route.map { it.segmentIndex })
    }

    @Test
    fun `fails closed on invalid states negative clocks and repeated lifecycle transitions`() {
        val engine = RunSessionEngine()
        // Actions in IDLE are safe no-ops
        assertEquals(RunSessionState.IDLE, engine.onTick(5_000L).snapshot.state)
        assertEquals(RunSessionState.IDLE, engine.pause(5_000L).snapshot.state)
        assertEquals(RunSessionState.IDLE, engine.resume(5_000L).snapshot.state)
        assertNull(engine.finish(5_000L).summary)

        engine.start(10L, 10_000L, UserSettings())
        // Regressing nowMs does not regress elapsed/moving time
        val regressed = engine.onTick(5_000L)
        assertEquals(0L, regressed.snapshot.elapsedTimeMs)
        assertEquals(0L, regressed.snapshot.movingTimeMs)

        // Double pause / double finish fail closed cleanly
        engine.pause(15_000L)
        assertTrue(engine.pause(16_000L).cues.isEmpty())
        val firstFinish = engine.finish(20_000L)
        assertNotNull(firstFinish.summary)
        val secondFinish = engine.finish(25_000L)
        assertNull(secondFinish.summary)
        assertFalse(secondFinish.cues.isNotEmpty())
    }

    @Test
    fun `snapshot currentPaceSecPerKm stays null until rolling pace window is valid`() {
        val engine = RunSessionEngine()
        engine.start(42L, 0L, UserSettings(autoPauseEnabled = true))

        // First fix has noisy reportedSpeedMps = 4.5f but rollingPaceSecPerKm == null -> must NOT flash raw speed
        val first = engine.onLocationFix(
            RawGpsFix(0L, latAtNorthMeters(0.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.5f),
            nowMs = 0L,
        )
        assertNotNull(first.acceptedPoint)
        assertNull(first.acceptedPoint!!.rollingPaceSecPerKm)
        assertNull(first.snapshot.currentPaceSecPerKm)

        // Sub-window fix (1.0s < 1.5s) still has rollingPaceSecPerKm == null -> still null
        val subWindow = engine.onLocationFix(
            RawGpsFix(1_000L, latAtNorthMeters(6.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 6.0f),
            nowMs = 1_000L,
        )
        assertNotNull(subWindow.acceptedPoint)
        assertNull(subWindow.acceptedPoint!!.rollingPaceSecPerKm)
        assertNull(subWindow.snapshot.currentPaceSecPerKm)

        // Valid rolling window fix (>= 1.5s and >= 5m) surfaces rollingPaceSecPerKm directly
        val valid = engine.onLocationFix(
            RawGpsFix(2_000L, latAtNorthMeters(10.0), baseLon, accuracyMeters = 4f, reportedSpeedMps = 4.0f),
            nowMs = 2_000L,
        )
        assertNotNull(valid.acceptedPoint?.rollingPaceSecPerKm)
        assertEquals(valid.acceptedPoint!!.rollingPaceSecPerKm!!, valid.snapshot.currentPaceSecPerKm!!, 1e-9)
    }
}
