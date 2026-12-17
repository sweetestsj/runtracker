package com.robinworld.runtracker.domain.audio

import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.UserSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AudioCueSchedulerTest {

    @Test
    fun `distance mode interpolates exact split pace across boundary overshoots`() {
        val scheduler = AudioCueScheduler(
            UserSettings(
                audioCuesEnabled = true,
                cueTriggerMode = CueTriggerMode.DISTANCE,
                cueDistanceIntervalMeters = 500,
            ),
        )

        assertNull(scheduler.onProgress(CueProgressSnapshot(0.0, 0L)))
        assertNull(scheduler.onProgress(CueProgressSnapshot(490.0, 147_000L)))

        // Overshoot to 510m @ 153s (constant 5:00/km = 300 sec/km)
        val cue1 = scheduler.onProgress(
            CueProgressSnapshot(
                cumulativeDistanceMeters = 510.0,
                movingTimeMs = 153_000L,
                currentPaceSecPerKm = 300.0,
                elevationGainMeters = 12.0,
            ),
        )
        assertNotNull(cue1)
        assertEquals(510.0, cue1!!.distanceMeters, 0.0)
        assertEquals(153_000L, cue1.durationMs)
        assertEquals(300.0, cue1.intervalPaceSecPerKm!!, 0.1)
        assertEquals(300.0, cue1.avgPaceSecPerKm!!, 0.1)
        assertEquals(12.0, cue1.elevationGainMeters, 0.0)

        // Duplicate stationary ping at same distance does not re-trigger
        assertNull(scheduler.onProgress(CueProgressSnapshot(510.0, 153_000L)))

        // Faster second 500m split: 510m@153s -> 1005m@271.8s (495m in 118.8s = 240 sec/km = 4:00/km)
        // At 1000m boundary: crossedMovingTimeMs = 153s + (490/495)*118.8s = 270.6s -> 120.6s for 500m = 241.2s?
        // Wait: at constant 4:00/km from 500m@150s -> 510m@152.4s, let's test from 510m@153s -> 1005m@271.8s:
        // 490m/495m * 118_800ms = 117_600ms -> boundary @ 270_600ms -> delta = 120_600ms / 0.5km = 241.2 sec/km
        val cue2 = scheduler.onProgress(CueProgressSnapshot(1005.0, 271_800L))
        assertNotNull(cue2)
        assertEquals(241.2, cue2!!.intervalPaceSecPerKm!!, 0.1)
    }

    @Test
    fun `distance mode handles large GPS jump without rapid-fire duplicate cues`() {
        val scheduler = AudioCueScheduler(
            UserSettings(
                audioCuesEnabled = true,
                cueTriggerMode = CueTriggerMode.DISTANCE,
                cueDistanceIntervalMeters = 500,
            ),
        )

        assertNull(scheduler.onProgress(CueProgressSnapshot(0.0, 0L)))
        // Jump from 0m to 1200m at 360s (5:00/km across 2 boundaries: 500m & 1000m)
        val cue = scheduler.onProgress(CueProgressSnapshot(1200.0, 360_000L))
        assertNotNull(cue)
        // Pace over 1000m spanned (300s / 1.0km) = 300.0 sec/km
        assertEquals(300.0, cue!!.intervalPaceSecPerKm!!, 0.1)

        // Next update at 1400m must NOT fire (next trigger advanced past 1200m to 1500m!)
        assertNull(scheduler.onProgress(CueProgressSnapshot(1400.0, 420_000L)))
        // Crossing 1500m triggers cleanly
        val nextCue = scheduler.onProgress(CueProgressSnapshot(1510.0, 453_000L))
        assertNotNull(nextCue)
        assertEquals(300.0, nextCue!!.intervalPaceSecPerKm!!, 0.2)
    }

    @Test
    fun `time mode interpolates distance over N moving seconds and ignores paused updates`() {
        val scheduler = AudioCueScheduler(
            UserSettings(
                audioCuesEnabled = true,
                cueTriggerMode = CueTriggerMode.TIME,
                cueTimeIntervalSeconds = 120,
            ),
        )

        assertNull(scheduler.onProgress(CueProgressSnapshot(0.0, 0L, isMoving = true)))
        assertNull(scheduler.onProgress(CueProgressSnapshot(40.0, 10_000L, isMoving = true)))
        // Auto-paused at 120s moving time? No, isMoving = false must not trigger
        assertNull(scheduler.onProgress(CueProgressSnapshot(40.0, 10_000L, isMoving = false)))

        // Cross 120s moving time at 122s @ 488m (steady 4.0 m/s -> 250.0 sec/km)
        val cue = scheduler.onProgress(CueProgressSnapshot(488.0, 122_000L, isMoving = true))
        assertNotNull(cue)
        assertEquals(CueTriggerMode.TIME, cue!!.triggerMode)
        // Interpolated start at 2_000ms = 8.0m -> 480m in 120s -> 250.0 sec/km
        assertEquals(250.0, cue.intervalPaceSecPerKm!!, 0.2)

        // Jump to 370s moving time (crosses 240s and 360s) emits single cue and advances to 480s
        val jumpCue = scheduler.onProgress(CueProgressSnapshot(1480.0, 370_000L, isMoving = true))
        assertNotNull(jumpCue)
        assertNull(scheduler.onProgress(CueProgressSnapshot(1600.0, 400_000L, isMoving = true)))
    }

    @Test
    fun `live settings updates resynchronize without firing stale backlog cues`() {
        val scheduler = AudioCueScheduler(
            UserSettings(
                audioCuesEnabled = false,
                cueTriggerMode = CueTriggerMode.DISTANCE,
                cueDistanceIntervalMeters = 500,
            ),
        )

        // Progress to 1200m while cues are disabled
        assertNull(scheduler.onProgress(CueProgressSnapshot(0.0, 0L)))
        assertNull(scheduler.onProgress(CueProgressSnapshot(1200.0, 360_000L)))

        // Enable cues mid-run: must NOT fire stale 500m/1000m cues immediately!
        scheduler.updateSettings(
            UserSettings(
                audioCuesEnabled = true,
                cueTriggerMode = CueTriggerMode.DISTANCE,
                cueDistanceIntervalMeters = 500,
            ),
        )
        assertNull(scheduler.onProgress(CueProgressSnapshot(1300.0, 390_000L)))

        // Crossing 1500m triggers cleanly with pace from 1200m -> 1500m
        val cue = scheduler.onProgress(CueProgressSnapshot(1500.0, 450_000L))
        assertNotNull(cue)
        assertEquals(300.0, cue!!.intervalPaceSecPerKm!!, 0.2)

        // Switching to OFF disables periodic cues
        scheduler.updateSettings(UserSettings(audioCuesEnabled = true, cueTriggerMode = CueTriggerMode.OFF))
        assertNull(scheduler.onProgress(CueProgressSnapshot(2500.0, 750_000L)))
    }

    @Test
    fun `fails closed on invalid negative NaN or non-monotonic inputs`() {
        val scheduler = AudioCueScheduler(
            UserSettings(cueDistanceIntervalMeters = 0, cueTimeIntervalSeconds = -10),
        )
        assertNull(scheduler.onProgress(CueProgressSnapshot(Double.NaN, 1_000L)))
        assertNull(scheduler.onProgress(CueProgressSnapshot(-5.0, 1_000L)))
        assertNull(scheduler.onProgress(CueProgressSnapshot(50.0, -1L)))

        assertNotNull(scheduler.onProgress(CueProgressSnapshot(10.0, 3_000L))) // interval clamped to 1m
        // Regressing distance or moving time returns null cleanly
        assertNull(scheduler.onProgress(CueProgressSnapshot(5.0, 4_000L)))
        assertNull(scheduler.onProgress(CueProgressSnapshot(12.0, 2_000L)))
    }

    @Test
    fun `restore in DISTANCE and TIME modes avoids re-firing passed milestones and computes accurate post-restore pace`() {
        val distSettings = UserSettings(
            audioCuesEnabled = true,
            cueTriggerMode = CueTriggerMode.DISTANCE,
            cueDistanceIntervalMeters = 500,
        )
        val distScheduler = AudioCueScheduler(distSettings)
        // Restored at 600m in 150s (steady 4.0 m/s -> 250 sec/km)
        distScheduler.restore(distanceMeters = 600.0, movingTimeMs = 150_000L, newSettings = distSettings)

        // Passed 500m milestone must NOT re-fire
        assertNull(distScheduler.onProgress(CueProgressSnapshot(700.0, 175_000L)))
        // Next milestone at 1000m fires with accurate ~250 sec/km pace
        val distCue = distScheduler.onProgress(CueProgressSnapshot(1_020.0, 255_000L))
        assertNotNull(distCue)
        assertEquals(250.0, distCue!!.intervalPaceSecPerKm!!, 0.2)

        val timeSettings = UserSettings(
            audioCuesEnabled = true,
            cueTriggerMode = CueTriggerMode.TIME,
            cueTimeIntervalSeconds = 120,
        )
        val timeScheduler = AudioCueScheduler(timeSettings)
        timeScheduler.restore(distanceMeters = 600.0, movingTimeMs = 150_000L, newSettings = timeSettings)

        // Passed 120s milestone must NOT re-fire
        assertNull(timeScheduler.onProgress(CueProgressSnapshot(720.0, 180_000L, isMoving = true)))
        // Crossing 240s at 960m computes 120s window (120s=480m -> 240s=960m => 480m/120s = 250 sec/km)
        val timeCue = timeScheduler.onProgress(CueProgressSnapshot(960.0, 240_000L, isMoving = true))
        assertNotNull(timeCue)
        assertEquals(250.0, timeCue!!.intervalPaceSecPerKm!!, 0.2)
    }

    @Test
    fun `handles extreme distance and time values without Long overflow re-firing`() {
        val distSettings = UserSettings(
            audioCuesEnabled = true,
            cueTriggerMode = CueTriggerMode.DISTANCE,
            cueDistanceIntervalMeters = 1,
        )
        val distScheduler = AudioCueScheduler(distSettings)
        // dist / interval > Long.MAX_VALUE (~9.22e18)
        distScheduler.restore(distanceMeters = 1e20, movingTimeMs = 10_000L, newSettings = distSettings)
        assertNull(distScheduler.onProgress(CueProgressSnapshot(1e20, 11_000L)))

        val timeSettings = UserSettings(
            audioCuesEnabled = true,
            cueTriggerMode = CueTriggerMode.TIME,
            cueTimeIntervalSeconds = 1,
        )
        val timeScheduler = AudioCueScheduler(timeSettings)
        timeScheduler.restore(distanceMeters = 100.0, movingTimeMs = Long.MAX_VALUE - 500L, newSettings = timeSettings)
        assertNull(timeScheduler.onProgress(CueProgressSnapshot(105.0, Long.MAX_VALUE, isMoving = true)))
    }
}
