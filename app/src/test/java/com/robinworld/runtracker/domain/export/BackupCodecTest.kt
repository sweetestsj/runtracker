package com.robinworld.runtracker.domain.export

import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.prefs.CueMusicBehavior
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.VoiceGender
import com.robinworld.runtracker.data.prefs.VoiceTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCodecTest {

    private fun samplePayload(): BackupPayload = BackupPayload(
        schemaVersion = BackupCodec.CURRENT_SCHEMA_VERSION,
        exportedAtMs = 1_700_000_500_000L,
        shoes = listOf(
            BackupShoe(
                id = 1L,
                name = "Pegasus 41",
                brand = "Nike",
                initialDistanceMeters = 10_000.0,
                maxDistanceMeters = 650_000.0,
                isDefault = true,
                isRetired = false,
                createdAtMs = 1_690_000_000_000L,
            ),
            BackupShoe(
                id = 2L,
                name = "Legacy \"Trainer\"\nSpecial",
                brand = "Brooks\\Test",
                initialDistanceMeters = 0.0,
                maxDistanceMeters = 500_000.0,
                isDefault = false,
                isRetired = true,
                createdAtMs = 1_680_000_000_000L,
            ),
        ),
        runs = listOf(
            BackupRun(
                id = 10L,
                status = RunStatus.COMPLETED,
                title = "Morning \"Tempo\" Run",
                notes = "Line 1\nLine 2 & unicode café",
                runType = RunType.TEMPO,
                startedAtMs = 1_700_000_000_000L,
                endedAtMs = 1_700_000_600_000L,
                elapsedTimeMs = 600_000L,
                movingTimeMs = 580_000L,
                distanceMeters = 2_400.0,
                elevationGainMeters = 35.5,
                elevationLossMeters = 28.0,
                avgPaceSecPerKm = 241.66,
                ngpSecPerKm = 238.5,
                rtss = 42.3,
                shoeId = 1L,
                encodedPolyline = "_p~iF~ps|U_ulLnnqC",
            ),
        ),
        trackPoints = listOf(
            BackupTrackPoint(
                id = 100L,
                runId = 10L,
                sequenceIndex = 0,
                segmentIndex = 0,
                timestampMs = 1_700_000_000_000L,
                latitude = 37.7749,
                longitude = -122.4194,
                altitudeMeters = 15.2,
                accuracyMeters = 4.5f,
                speedMps = 4.1f,
                cumulativeDistanceMeters = 0.0,
                isMoving = true,
            ),
            BackupTrackPoint(
                id = 101L,
                runId = 10L,
                sequenceIndex = 1,
                segmentIndex = 1,
                timestampMs = 1_700_000_580_000L,
                latitude = 37.7850,
                longitude = -122.4100,
                altitudeMeters = null,
                accuracyMeters = null,
                speedMps = null,
                cumulativeDistanceMeters = 2_400.0,
                isMoving = true,
            ),
        ),
        splits = listOf(
            BackupSplit(
                id = 200L,
                runId = 10L,
                unitType = DistanceUnit.MILE,
                splitNumber = 1,
                distanceMeters = 1_609.344,
                durationMs = 390_000L,
                elevationGainMeters = 20.0,
                elevationLossMeters = 15.0,
                avgGradeAdjustedPaceSecPerKm = 239.0,
            ),
        ),
        personalRecords = listOf(
            BackupPersonalRecord(
                id = 300L,
                distanceKey = PersonalRecordDistance.DIST_1K.key,
                targetDistanceMeters = 1_000.0,
                runId = 10L,
                durationMs = 240_000L,
                achievedAtMs = 1_700_000_240_000L,
                startPointIndex = 0,
                endPointIndex = 1,
                isCurrentBest = true,
            ),
        ),
        userSettings = UserSettings(
            distanceUnit = DistanceUnit.MILE,
            thresholdPaceSecPerKm = 285.0,
            autoPauseEnabled = false,
            autoPauseSpeedThresholdMps = 1.1f,
            weeklyDistanceGoalMeters = 48_280.0,
            keepScreenOnWhileRecording = true,
            audioCuesEnabled = true,
            cueTriggerMode = CueTriggerMode.TIME,
            cueDistanceIntervalMeters = 1_000,
            cueTimeIntervalSeconds = 90,
            cueSpeakDistance = true,
            cueSpeakDuration = false,
            cueSpeakIntervalPace = true,
            cueSpeakAvgPace = false,
            cueSpeakCurrentPace = true,
            cueSpeakElevationGain = true,
            cueSpeakRunEvents = false,
            cueSpeechRate = 1.25f,
            cueVoiceGender = VoiceGender.FEMALE,
            cueVoiceTone = VoiceTone.CRISP,
            cueWarmupRampEnabled = false,
            cueVoicePackId = "alex-coach",
            cueVolume = 1.8f,
            cueMusicBehavior = CueMusicBehavior.DUCK_MUSIC,
        ),
    )

    @Test
    fun `round-trips full database and user settings losslessly`() {
        val original = samplePayload()
        val json = BackupCodec.encode(original)
        val result = BackupCodec.decode(json)

        assertTrue("Expected Success, got $result", result is BackupParseResult.Success)
        val decoded = (result as BackupParseResult.Success).payload
        assertEquals(original, decoded)

        val manifestJson = BackupCodec.encodeManifest(
            BackupManifest(
                schemaVersion = 1,
                exportedAtMs = original.exportedAtMs,
                shoeCount = 2,
                runCount = 1,
                trackPointCount = 2,
                splitCount = 1,
                personalRecordCount = 1,
            ),
        )
        assertTrue(manifestJson.contains("\"schemaVersion\":1"))
        assertTrue(manifestJson.contains("\"runCount\":1"))
    }

    @Test
    fun `round-trips empty database cleanly`() {
        val empty = BackupPayload(
            schemaVersion = BackupCodec.CURRENT_SCHEMA_VERSION,
            exportedAtMs = 0L,
            shoes = emptyList(),
            runs = emptyList(),
            trackPoints = emptyList(),
            splits = emptyList(),
            personalRecords = emptyList(),
            userSettings = UserSettings(),
        )
        val result = BackupCodec.decode(BackupCodec.encode(empty))
        assertTrue(result is BackupParseResult.Success)
        assertEquals(empty, (result as BackupParseResult.Success).payload)
    }

    @Test
    fun `rejects malformed JSON deep nesting future schema version and missing sections without throwing`() {
        val deepNesting = "[".repeat(120) + "0" + "]".repeat(120)
        val invalidInputs = listOf(
            "",
            "   ",
            "{",
            "[1, 2, 3]",
            "{\"schemaVersion\":1} trailing",
            deepNesting,
            "{\"schemaVersion\":0,\"exportedAtMs\":1,\"shoes\":[],\"runs\":[],\"trackPoints\":[],\"splits\":[],\"personalRecords\":[],\"userSettings\":{}}",
            "{\"schemaVersion\":99,\"exportedAtMs\":1,\"shoes\":[],\"runs\":[],\"trackPoints\":[],\"splits\":[],\"personalRecords\":[],\"userSettings\":{}}",
            "{\"schemaVersion\":1,\"exportedAtMs\":1,\"shoes\":[],\"runs\":[],\"trackPoints\":[],\"splits\":[],\"personalRecords\":[]}",
        )

        invalidInputs.forEach { bad ->
            val res = BackupCodec.decode(bad)
            assertTrue("Expected Error for '$bad'", res is BackupParseResult.Error)
        }
    }

    @Test
    fun `rejects broken foreign keys non-finite overflow and duplicate trackpoint sequence`() {
        // Broken run.shoeId FK
        val badShoeFk = """
            {
              "schemaVersion": 1,
              "exportedAtMs": 1000,
              "shoes": [],
              "runs": [{"id": 1, "status": "COMPLETED", "title": "R", "notes": "", "runType": "EASY", "startedAtMs": 100, "endedAtMs": 200, "elapsedTimeMs": 100, "movingTimeMs": 100, "distanceMeters": 500.0, "elevationGainMeters": 0.0, "elevationLossMeters": 0.0, "shoeId": 999}],
              "trackPoints": [],
              "splits": [],
              "personalRecords": [],
              "userSettings": {}
            }
        """.trimIndent()
        assertTrue(BackupCodec.decode(badShoeFk) is BackupParseResult.Error)

        // Broken trackPoint.runId FK
        val badPointFk = """
            {
              "schemaVersion": 1,
              "exportedAtMs": 1000,
              "shoes": [],
              "runs": [],
              "trackPoints": [{"id": 1, "runId": 999, "sequenceIndex": 0, "segmentIndex": 0, "timestampMs": 100, "latitude": 37.0, "longitude": -122.0, "cumulativeDistanceMeters": 0.0, "isMoving": true}],
              "splits": [],
              "personalRecords": [],
              "userSettings": {}
            }
        """.trimIndent()
        assertTrue(BackupCodec.decode(badPointFk) is BackupParseResult.Error)

        // Overflow Double 1e309 in run.distanceMeters
        val overflowJson = """
            {
              "schemaVersion": 1,
              "exportedAtMs": 1000,
              "shoes": [],
              "runs": [{"id": 1, "status": "COMPLETED", "title": "R", "notes": "", "runType": "EASY", "startedAtMs": 100, "endedAtMs": 200, "elapsedTimeMs": 100, "movingTimeMs": 100, "distanceMeters": 1e309, "elevationGainMeters": 0.0, "elevationLossMeters": 0.0}],
              "trackPoints": [],
              "splits": [],
              "personalRecords": [],
              "userSettings": {}
            }
        """.trimIndent()
        assertTrue(BackupCodec.decode(overflowJson) is BackupParseResult.Error)

        // Duplicate (runId, sequenceIndex)
        val dupSeqJson = """
            {
              "schemaVersion": 1,
              "exportedAtMs": 1000,
              "shoes": [],
              "runs": [{"id": 1, "status": "COMPLETED", "title": "R", "notes": "", "runType": "EASY", "startedAtMs": 100, "endedAtMs": 200, "elapsedTimeMs": 100, "movingTimeMs": 100, "distanceMeters": 100.0, "elevationGainMeters": 0.0, "elevationLossMeters": 0.0}],
              "trackPoints": [
                {"id": 1, "runId": 1, "sequenceIndex": 0, "segmentIndex": 0, "timestampMs": 100, "latitude": 37.0, "longitude": -122.0, "cumulativeDistanceMeters": 0.0, "isMoving": true},
                {"id": 2, "runId": 1, "sequenceIndex": 0, "segmentIndex": 0, "timestampMs": 101, "latitude": 37.0, "longitude": -122.0, "cumulativeDistanceMeters": 0.0, "isMoving": true}
              ],
              "splits": [],
              "personalRecords": [],
              "userSettings": {}
            }
        """.trimIndent()
        assertTrue(BackupCodec.decode(dupSeqJson) is BackupParseResult.Error)
    }

    @Test
    fun `handles corrupted enums and normalizes duplicate default shoes and PR best flags cleanly`() {
        val json = """
            {
              "schemaVersion": 1,
              "exportedAtMs": 1000,
              "shoes": [
                {"id": 1, "name": "Retired Def", "brand": "", "initialDistanceMeters": -0.0, "maxDistanceMeters": 650000.0, "isDefault": true, "isRetired": true, "createdAtMs": 1},
                {"id": 2, "name": "Active 1", "brand": "", "initialDistanceMeters": 0.0, "maxDistanceMeters": 650000.0, "isDefault": true, "isRetired": false, "createdAtMs": 2},
                {"id": 3, "name": "Active 2", "brand": "", "initialDistanceMeters": 0.0, "maxDistanceMeters": 650000.0, "isDefault": true, "isRetired": false, "createdAtMs": 3}
              ],
              "runs": [
                {"id": 10, "status": "BOGUS_STATUS", "title": "R", "notes": "", "runType": "ULTRA_ALIEN", "startedAtMs": 100, "endedAtMs": 200, "elapsedTimeMs": 100, "movingTimeMs": 500, "distanceMeters": 5000.0, "elevationGainMeters": 0.0, "elevationLossMeters": 0.0, "shoeId": 2}
              ],
              "trackPoints": [],
              "splits": [
                {"id": 20, "runId": 10, "unitType": "FURLONG", "splitNumber": 1, "distanceMeters": 1000.0, "durationMs": 300000, "elevationGainMeters": 0.0, "elevationLossMeters": 0.0}
              ],
              "personalRecords": [
                {"id": 30, "distanceKey": "5K", "targetDistanceMeters": 5000.0, "runId": 10, "durationMs": 1500000, "achievedAtMs": 100, "startPointIndex": 0, "endPointIndex": 1, "isCurrentBest": true},
                {"id": 31, "distanceKey": "5K", "targetDistanceMeters": 5000.0, "runId": 10, "durationMs": 1200000, "achievedAtMs": 200, "startPointIndex": 0, "endPointIndex": 1, "isCurrentBest": true},
                {"id": 32, "distanceKey": "UNKNOWN_DIST", "targetDistanceMeters": 9999.0, "runId": 10, "durationMs": 1000, "achievedAtMs": 200, "startPointIndex": 0, "endPointIndex": 1, "isCurrentBest": true}
              ],
              "userSettings": {
                "distance_unit": "PARSEC",
                "cue_trigger_mode": "TELEPATHY",
                "cue_voice_gender": "CYBORG",
                "cue_voice_tone": "MONOTONE",
                "cue_music_behavior": "SILENCE_ALL",
                "cue_volume": 9.0,
                "threshold_pace_sec_per_km": -50.0,
                "cue_speech_rate": 5.0
              }
            }
        """.trimIndent()

        val res = BackupCodec.decode(json)
        assertTrue(res is BackupParseResult.Success)
        val payload = (res as BackupParseResult.Success).payload

        // Retired shoe cannot stay default, and only first active default wins
        assertFalse(payload.shoes[0].isDefault)
        assertTrue(payload.shoes[1].isDefault)
        assertFalse(payload.shoes[2].isDefault)
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(payload.shoes[0].initialDistanceMeters))

        // Corrupted enums & movingTimeMs clamped cleanly
        assertEquals(RunStatus.COMPLETED, payload.runs.single().status)
        assertEquals(RunType.EASY, payload.runs.single().runType)
        assertEquals(100L, payload.runs.single().movingTimeMs)
        assertEquals(DistanceUnit.KM, payload.splits.single().unitType)

        // Unknown PR skipped and fastest 5K normalized as single isCurrentBest
        assertEquals(2, payload.personalRecords.size)
        assertFalse(payload.personalRecords.first { it.id == 30L }.isCurrentBest)
        assertTrue(payload.personalRecords.first { it.id == 31L }.isCurrentBest)

        // Corrupted settings sanitized via UserSettingsMapper
        assertEquals(DistanceUnit.KM, payload.userSettings.distanceUnit)
        assertEquals(CueTriggerMode.DISTANCE, payload.userSettings.cueTriggerMode)
        assertEquals(VoiceGender.DEFAULT, payload.userSettings.cueVoiceGender)
        assertEquals(VoiceTone.NEUTRAL, payload.userSettings.cueVoiceTone)
        assertEquals(CueMusicBehavior.PAUSE_MUSIC, payload.userSettings.cueMusicBehavior)
        assertEquals(2.0f, payload.userSettings.cueVolume, 0.001f)
        assertEquals(UserSettings.DEFAULT_THRESHOLD_PACE_SEC_PER_KM, payload.userSettings.thresholdPaceSecPerKm, 0.01)
        assertEquals(1.5f, payload.userSettings.cueSpeechRate, 0.001f)
    }

    @Test
    fun `rejects truncated strings invalid unicode escapes unescaped control chars NaN Infinity negative schemaVersion broken FKs and duplicate or zero IDs`() {
        val invalidPayloads = listOf(
            // Truncated string literal
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[{"id":1,"name":"unterminated""",
            // Invalid \uXXXX unicode escapes (short, non-hex, signed + / -)
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[{"id":1,"name":"bad\u12","brand":"","initialDistanceMeters":0.0,"maxDistanceMeters":650000.0,"isDefault":false,"isRetired":false,"createdAtMs":1}],"runs":[],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}""",
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[{"id":1,"name":"bad\u12XZ","brand":"","initialDistanceMeters":0.0,"maxDistanceMeters":650000.0,"isDefault":false,"isRetired":false,"createdAtMs":1}],"runs":[],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}""",
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[{"id":1,"name":"bad\u+041","brand":"","initialDistanceMeters":0.0,"maxDistanceMeters":650000.0,"isDefault":false,"isRetired":false,"createdAtMs":1}],"runs":[],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}""",
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[{"id":1,"name":"bad\u-001","brand":"","initialDistanceMeters":0.0,"maxDistanceMeters":650000.0,"isDefault":false,"isRetired":false,"createdAtMs":1}],"runs":[],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}""",
            // Unescaped control char inside string
            "{\"schemaVersion\":1,\"exportedAtMs\":1,\"shoes\":[{\"id\":1,\"name\":\"bad\u0007name\",\"brand\":\"\",\"initialDistanceMeters\":0.0,\"maxDistanceMeters\":650000.0,\"isDefault\":false,\"isRetired\":false,\"createdAtMs\":1}],\"runs\":[],\"trackPoints\":[],\"splits\":[],\"personalRecords\":[],\"userSettings\":{}}",
            // Unquoted NaN / Infinity / -Infinity literals
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":NaN,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}""",
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":Infinity,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}""",
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":-Infinity,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}""",
            // Negative schemaVersion
            """{"schemaVersion":-1,"exportedAtMs":1,"shoes":[],"runs":[],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}""",
            // Broken split.runId FK
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[],"trackPoints":[],"splits":[{"id":1,"runId":999,"unitType":"KM","splitNumber":1,"distanceMeters":1000.0,"durationMs":300000,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"personalRecords":[],"userSettings":{}}""",
            // Broken personalRecord.runId FK
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[],"trackPoints":[],"splits":[],"personalRecords":[{"id":1,"distanceKey":"5K","targetDistanceMeters":5000.0,"runId":999,"durationMs":1200000,"achievedAtMs":200,"startPointIndex":0,"endPointIndex":1,"isCurrentBest":true}],"userSettings":{}}""",
            // Duplicate shoe id
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[{"id":1,"name":"A","brand":"","initialDistanceMeters":0.0,"maxDistanceMeters":650000.0,"isDefault":false,"isRetired":false,"createdAtMs":1},{"id":1,"name":"B","brand":"","initialDistanceMeters":0.0,"maxDistanceMeters":650000.0,"isDefault":false,"isRetired":false,"createdAtMs":2}],"runs":[],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}""",
            // Duplicate run id
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R1","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":100.0,"elevationGainMeters":0.0,"elevationLossMeters":0.0},{"id":1,"status":"COMPLETED","title":"R2","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":100.0,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[],"splits":[],"personalRecords":[],"userSettings":{}}""",
            // Duplicate trackPoint id
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":100.0,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[{"id":5,"runId":1,"sequenceIndex":0,"segmentIndex":0,"timestampMs":100,"latitude":37.0,"longitude":-122.0,"cumulativeDistanceMeters":0.0,"isMoving":true},{"id":5,"runId":1,"sequenceIndex":1,"segmentIndex":0,"timestampMs":110,"latitude":37.1,"longitude":-122.1,"cumulativeDistanceMeters":100.0,"isMoving":true}],"splits":[],"personalRecords":[],"userSettings":{}}""",
            // Duplicate split id
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":100.0,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[],"splits":[{"id":7,"runId":1,"unitType":"KM","splitNumber":1,"distanceMeters":500.0,"durationMs":100,"elevationGainMeters":0.0,"elevationLossMeters":0.0},{"id":7,"runId":1,"unitType":"KM","splitNumber":2,"distanceMeters":500.0,"durationMs":100,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"personalRecords":[],"userSettings":{}}""",
            // Duplicate personalRecord id
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":100.0,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[],"splits":[],"personalRecords":[{"id":9,"distanceKey":"1K","targetDistanceMeters":1000.0,"runId":1,"durationMs":240000,"achievedAtMs":200,"startPointIndex":0,"endPointIndex":1,"isCurrentBest":true},{"id":9,"distanceKey":"5K","targetDistanceMeters":5000.0,"runId":1,"durationMs":1200000,"achievedAtMs":200,"startPointIndex":0,"endPointIndex":1,"isCurrentBest":true}],"userSettings":{}}""",
            // Zero IDs across child tables (must reject id=0 to prevent SQLite autoGenerate PK collision)
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":100.0,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[{"id":0,"runId":1,"sequenceIndex":0,"segmentIndex":0,"timestampMs":100,"latitude":37.0,"longitude":-122.0,"cumulativeDistanceMeters":0.0,"isMoving":true}],"splits":[],"personalRecords":[],"userSettings":{}}""",
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":100.0,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[],"splits":[{"id":0,"runId":1,"unitType":"KM","splitNumber":1,"distanceMeters":500.0,"durationMs":100,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"personalRecords":[],"userSettings":{}}""",
            """{"schemaVersion":1,"exportedAtMs":1,"shoes":[],"runs":[{"id":1,"status":"COMPLETED","title":"R","notes":"","runType":"EASY","startedAtMs":100,"endedAtMs":200,"elapsedTimeMs":100,"movingTimeMs":100,"distanceMeters":100.0,"elevationGainMeters":0.0,"elevationLossMeters":0.0}],"trackPoints":[],"splits":[],"personalRecords":[{"id":0,"distanceKey":"5K","targetDistanceMeters":5000.0,"runId":1,"durationMs":1200000,"achievedAtMs":200,"startPointIndex":0,"endPointIndex":1,"isCurrentBest":true}],"userSettings":{}}""",
        )
        invalidPayloads.forEach { bad ->
            val res = BackupCodec.decode(bad)
            assertTrue("Expected Error for payload: $bad", res is BackupParseResult.Error)
        }
    }

    @Test
    fun `normalizes negative zero across Run TrackPoint Split UserSettings and handles duplicate JSON keys`() {
        val json = """
            {
              "schemaVersion": 1,
              "exportedAtMs": 1000,
              "exportedAtMs": 2000,
              "shoes": [],
              "runs": [
                {
                  "id": 1,
                  "status": "COMPLETED",
                  "title": "First",
                  "title": "Updated",
                  "notes": "",
                  "runType": "EASY",
                  "startedAtMs": 100,
                  "endedAtMs": 200,
                  "elapsedTimeMs": 100,
                  "movingTimeMs": 100,
                  "distanceMeters": -0.0,
                  "elevationGainMeters": -0.0,
                  "elevationLossMeters": -0.0,
                  "rtss": -0.0
                }
              ],
              "trackPoints": [
                {
                  "id": 10,
                  "runId": 1,
                  "sequenceIndex": 0,
                  "segmentIndex": 0,
                  "timestampMs": 100,
                  "latitude": -0.0,
                  "longitude": -0.0,
                  "altitudeMeters": -0.0,
                  "accuracyMeters": -0.0,
                  "speedMps": -0.0,
                  "cumulativeDistanceMeters": -0.0,
                  "isMoving": true
                }
              ],
              "splits": [
                {
                  "id": 20,
                  "runId": 1,
                  "unitType": "KM",
                  "splitNumber": 1,
                  "distanceMeters": -0.0,
                  "durationMs": 0,
                  "elevationGainMeters": -0.0,
                  "elevationLossMeters": -0.0
                }
              ],
              "personalRecords": [],
              "userSettings": {
                "auto_pause_speed_threshold_mps": -0.0,
                "weekly_distance_goal_meters": -0.0
              }
            }
        """.trimIndent()

        val res = BackupCodec.decode(json)
        assertTrue(res is BackupParseResult.Success)
        val payload = (res as BackupParseResult.Success).payload
        assertEquals(2000L, payload.exportedAtMs)
        assertEquals("Updated", payload.runs.single().title)

        val run = payload.runs.single()
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(run.distanceMeters))
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(run.elevationGainMeters))
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(run.elevationLossMeters))
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(run.rtss!!))

        val pt = payload.trackPoints.single()
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(pt.latitude))
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(pt.longitude))
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(pt.altitudeMeters!!))
        assertEquals(0, java.lang.Float.floatToRawIntBits(pt.accuracyMeters!!))
        assertEquals(0, java.lang.Float.floatToRawIntBits(pt.speedMps!!))
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(pt.cumulativeDistanceMeters))

        val split = payload.splits.single()
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(split.distanceMeters))
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(split.elevationGainMeters))
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(split.elevationLossMeters))

        assertEquals(0, java.lang.Float.floatToRawIntBits(payload.userSettings.autoPauseSpeedThresholdMps))
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(payload.userSettings.weeklyDistanceGoalMeters))
    }

    @Test
    fun `legacy v1 backup without weather keys decodes with null weather and weather fields round-trip cleanly`() {
        // Legacy v1 run JSON has zero weather keys
        val legacyJson = """
            {
              "schemaVersion": 1,
              "exportedAtMs": 1700000000000,
              "shoes": [],
              "runs": [
                {
                  "id": 1,
                  "status": "COMPLETED",
                  "title": "Legacy Run",
                  "notes": "",
                  "runType": "EASY",
                  "startedAtMs": 1700000000000,
                  "endedAtMs": 1700000300000,
                  "elapsedTimeMs": 300000,
                  "movingTimeMs": 300000,
                  "distanceMeters": 1000.0,
                  "elevationGainMeters": 10.0,
                  "elevationLossMeters": 10.0,
                  "avgPaceSecPerKm": 300.0,
                  "ngpSecPerKm": 298.0,
                  "rtss": 12.0,
                  "shoeId": null,
                  "encodedPolyline": null
                }
              ],
              "trackPoints": [],
              "splits": [],
              "personalRecords": [],
              "userSettings": {}
            }
        """.trimIndent()

        val legacyDecoded = BackupCodec.decode(legacyJson)
        assertTrue(legacyDecoded is BackupParseResult.Success)
        val legacyRun = (legacyDecoded as BackupParseResult.Success).payload.runs.single()
        assertEquals(null, legacyRun.weatherTempC)
        assertEquals(null, legacyRun.weatherFeelsLikeC)
        assertEquals(null, legacyRun.weatherHumidityPct)
        assertEquals(null, legacyRun.weatherWindSpeedKmh)
        assertEquals(null, legacyRun.weatherWindGustsKmh)
        assertEquals(null, legacyRun.weatherWindDirectionDeg)
        assertEquals(null, legacyRun.weatherCode)

        // New payload with weather fields round-trips cleanly
        val basePayload = samplePayload()
        val withWeather = basePayload.copy(
            runs = listOf(
                basePayload.runs.single().copy(
                    weatherTempC = 16.5,
                    weatherFeelsLikeC = 15.0,
                    weatherHumidityPct = 64,
                    weatherWindSpeedKmh = 18.2,
                    weatherWindGustsKmh = 27.5,
                    weatherWindDirectionDeg = 315.0,
                    weatherCode = 2,
                ),
            ),
        )
        val encoded = BackupCodec.encode(withWeather)
        val roundTripped = BackupCodec.decode(encoded)
        assertTrue(roundTripped is BackupParseResult.Success)
        val run = (roundTripped as BackupParseResult.Success).payload.runs.single()
        assertEquals(16.5, run.weatherTempC!!, 1e-9)
        assertEquals(15.0, run.weatherFeelsLikeC!!, 1e-9)
        assertEquals(64, run.weatherHumidityPct)
        assertEquals(18.2, run.weatherWindSpeedKmh!!, 1e-9)
        assertEquals(27.5, run.weatherWindGustsKmh!!, 1e-9)
        assertEquals(315.0, run.weatherWindDirectionDeg!!, 1e-9)
        assertEquals(2, run.weatherCode)

        // Wrong type on weather field fails closed; out-of-range degrades to null; 360° normalizes to 0°
        val wrongType = legacyJson.replace(
            """"encodedPolyline": null""",
            """"encodedPolyline": null, "weatherTempC": "hot"""",
        )
        assertTrue(BackupCodec.decode(wrongType) is BackupParseResult.Error)

        val outOfRange = legacyJson.replace(
            """"encodedPolyline": null""",
            """"encodedPolyline": null, "weatherTempC": 999.0, "weatherHumidityPct": 150, "weatherWindDirectionDeg": 360.0, "weatherCode": 500""",
        )
        val oorRes = BackupCodec.decode(outOfRange)
        assertTrue(oorRes is BackupParseResult.Success)
        val oorRun = (oorRes as BackupParseResult.Success).payload.runs.single()
        assertEquals(null, oorRun.weatherTempC)
        assertEquals(null, oorRun.weatherHumidityPct)
        assertEquals(0.0, oorRun.weatherWindDirectionDeg!!, 0.0)
        assertEquals(null, oorRun.weatherCode)

        // Legacy v1 userSettings without voice gender/tone, warmup ramp, voice pack, volume, or music behavior keys decode cleanly to defaults
        val legacySettings = (legacyDecoded as BackupParseResult.Success).payload.userSettings
        assertEquals(VoiceGender.DEFAULT, legacySettings.cueVoiceGender)
        assertEquals(VoiceTone.NEUTRAL, legacySettings.cueVoiceTone)
        assertTrue(legacySettings.cueWarmupRampEnabled)
        assertEquals(null, legacySettings.cueVoicePackId)
        assertEquals(1.5f, legacySettings.cueVolume, 0.0f)
        assertEquals(CueMusicBehavior.PAUSE_MUSIC, legacySettings.cueMusicBehavior)

        // Wrong type on new userSettings keys fails closed
        val badGenderType = legacyJson.replace(""""userSettings": {}""", """"userSettings": {"cue_voice_gender": 123}""")
        assertTrue(BackupCodec.decode(badGenderType) is BackupParseResult.Error)
        val badToneType = legacyJson.replace(""""userSettings": {}""", """"userSettings": {"cue_voice_tone": true}""")
        assertTrue(BackupCodec.decode(badToneType) is BackupParseResult.Error)
        val badRampType = legacyJson.replace(""""userSettings": {}""", """"userSettings": {"cue_warmup_ramp_enabled": "yes"}""")
        assertTrue(BackupCodec.decode(badRampType) is BackupParseResult.Error)
        val badPackType = legacyJson.replace(""""userSettings": {}""", """"userSettings": {"cue_voice_pack_id": 42}""")
        assertTrue(BackupCodec.decode(badPackType) is BackupParseResult.Error)
        val badVolumeType = legacyJson.replace(""""userSettings": {}""", """"userSettings": {"cue_volume": "loud"}""")
        assertTrue(BackupCodec.decode(badVolumeType) is BackupParseResult.Error)
        val badVolumeOverflow = legacyJson.replace(""""userSettings": {}""", """"userSettings": {"cue_volume": 1e309}""")
        assertTrue(BackupCodec.decode(badVolumeOverflow) is BackupParseResult.Error)
        val badMusicBehaviorType = legacyJson.replace(""""userSettings": {}""", """"userSettings": {"cue_music_behavior": 42}""")
        assertTrue(BackupCodec.decode(badMusicBehaviorType) is BackupParseResult.Error)
    }
}
