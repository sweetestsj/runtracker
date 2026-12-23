package com.robinworld.runtracker.domain.export

import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.prefs.CueMusicBehavior
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.data.prefs.VoiceGender
import com.robinworld.runtracker.data.prefs.VoiceTone
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.weather.WeatherSnapshot
import com.robinworld.runtracker.domain.weather.WindEffectCalculator

data class BackupShoe(
    val id: Long,
    val name: String,
    val brand: String = "",
    val initialDistanceMeters: Double = 0.0,
    val maxDistanceMeters: Double = 650_000.0,
    val isDefault: Boolean = false,
    val isRetired: Boolean = false,
    val createdAtMs: Long,
)

data class BackupRun(
    val id: Long,
    val status: RunStatus,
    val title: String,
    val notes: String,
    val runType: RunType,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val elapsedTimeMs: Long,
    val movingTimeMs: Long,
    val distanceMeters: Double,
    val elevationGainMeters: Double,
    val elevationLossMeters: Double,
    val avgPaceSecPerKm: Double?,
    val ngpSecPerKm: Double?,
    val rtss: Double?,
    val shoeId: Long?,
    val encodedPolyline: String?,
    val weatherTempC: Double? = null,
    val weatherFeelsLikeC: Double? = null,
    val weatherHumidityPct: Int? = null,
    val weatherWindSpeedKmh: Double? = null,
    val weatherWindGustsKmh: Double? = null,
    val weatherWindDirectionDeg: Double? = null,
    val weatherCode: Int? = null,
)

data class BackupTrackPoint(
    val id: Long,
    val runId: Long,
    val sequenceIndex: Int,
    val segmentIndex: Int,
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double?,
    val accuracyMeters: Float?,
    val speedMps: Float?,
    val cumulativeDistanceMeters: Double,
    val isMoving: Boolean,
)

data class BackupSplit(
    val id: Long,
    val runId: Long,
    val unitType: DistanceUnit,
    val splitNumber: Int,
    val distanceMeters: Double,
    val durationMs: Long,
    val elevationGainMeters: Double,
    val elevationLossMeters: Double,
    val avgGradeAdjustedPaceSecPerKm: Double?,
)

data class BackupPersonalRecord(
    val id: Long,
    val distanceKey: String,
    val targetDistanceMeters: Double,
    val runId: Long,
    val durationMs: Long,
    val achievedAtMs: Long,
    val startPointIndex: Int,
    val endPointIndex: Int,
    val isCurrentBest: Boolean,
)

data class BackupPayload(
    val schemaVersion: Int = BackupCodec.CURRENT_SCHEMA_VERSION,
    val exportedAtMs: Long,
    val shoes: List<BackupShoe>,
    val runs: List<BackupRun>,
    val trackPoints: List<BackupTrackPoint>,
    val splits: List<BackupSplit>,
    val personalRecords: List<BackupPersonalRecord>,
    val userSettings: UserSettings,
)

data class BackupManifest(
    val schemaVersion: Int,
    val exportedAtMs: Long,
    val shoeCount: Int,
    val runCount: Int,
    val trackPointCount: Int,
    val splitCount: Int,
    val personalRecordCount: Int,
)

sealed interface BackupParseResult {
    data class Success(val payload: BackupPayload) : BackupParseResult
    data class Error(val reason: String) : BackupParseResult
}

object BackupCodec {
    const val CURRENT_SCHEMA_VERSION = 1

    fun encode(payload: BackupPayload): String {
        val root = linkedMapOf<String, JsonValue>(
            "schemaVersion" to PureJson.numInt(CURRENT_SCHEMA_VERSION),
            "exportedAtMs" to PureJson.numLong(payload.exportedAtMs.coerceAtLeast(0L)),
            "shoes" to JsonValue.Arr(payload.shoes.map(::encodeShoe)),
            "runs" to JsonValue.Arr(payload.runs.map(::encodeRun)),
            "trackPoints" to JsonValue.Arr(payload.trackPoints.map(::encodeTrackPoint)),
            "splits" to JsonValue.Arr(payload.splits.map(::encodeSplit)),
            "personalRecords" to JsonValue.Arr(payload.personalRecords.map(::encodePersonalRecord)),
            "userSettings" to encodeUserSettings(UserSettingsMapper.sanitize(payload.userSettings)),
        )
        return PureJson.encode(JsonValue.Obj(root))
    }

    fun encodeManifest(manifest: BackupManifest): String {
        val obj = linkedMapOf<String, JsonValue>(
            "schemaVersion" to PureJson.numInt(manifest.schemaVersion),
            "exportedAtMs" to PureJson.numLong(manifest.exportedAtMs.coerceAtLeast(0L)),
            "shoeCount" to PureJson.numInt(manifest.shoeCount.coerceAtLeast(0)),
            "runCount" to PureJson.numInt(manifest.runCount.coerceAtLeast(0)),
            "trackPointCount" to PureJson.numInt(manifest.trackPointCount.coerceAtLeast(0)),
            "splitCount" to PureJson.numInt(manifest.splitCount.coerceAtLeast(0)),
            "personalRecordCount" to PureJson.numInt(manifest.personalRecordCount.coerceAtLeast(0)),
        )
        return PureJson.encode(JsonValue.Obj(obj))
    }

    fun decode(json: String): BackupParseResult {
        val rootVal = when (val parsed = PureJson.parse(json)) {
            is JsonParseResult.Error -> return BackupParseResult.Error(parsed.reason)
            is JsonParseResult.Success -> parsed.value
        }
        val root = (rootVal as? JsonValue.Obj)?.fields
            ?: return BackupParseResult.Error("Backup root must be a JSON object")

        val schemaVersion = root["schemaVersion"]?.asIntOrNull()
            ?: return BackupParseResult.Error("Missing or invalid schemaVersion")
        if (schemaVersion < 1 || schemaVersion > CURRENT_SCHEMA_VERSION) {
            return BackupParseResult.Error("Unsupported backup schemaVersion: $schemaVersion")
        }

        val exportedAtMs = root["exportedAtMs"]?.asLongOrNull()?.takeIf { it >= 0L }
            ?: return BackupParseResult.Error("Missing or invalid exportedAtMs")

        val shoesArr = (root["shoes"] as? JsonValue.Arr)?.items
            ?: return BackupParseResult.Error("Missing or invalid 'shoes' array")
        val runsArr = (root["runs"] as? JsonValue.Arr)?.items
            ?: return BackupParseResult.Error("Missing or invalid 'runs' array")
        val pointsArr = (root["trackPoints"] as? JsonValue.Arr)?.items
            ?: return BackupParseResult.Error("Missing or invalid 'trackPoints' array")
        val splitsArr = (root["splits"] as? JsonValue.Arr)?.items
            ?: return BackupParseResult.Error("Missing or invalid 'splits' array")
        val prsArr = (root["personalRecords"] as? JsonValue.Arr)?.items
            ?: return BackupParseResult.Error("Missing or invalid 'personalRecords' array")
        val settingsMap = (root["userSettings"] as? JsonValue.Obj)?.fields
            ?: return BackupParseResult.Error("Missing or invalid 'userSettings' object")

        val decodedShoes = ArrayList<BackupShoe>(shoesArr.size)
        val shoeIds = HashSet<Long>(shoesArr.size)
        var foundDefaultShoe = false
        for ((index, item) in shoesArr.withIndex()) {
            val shoe = decodeShoe(item, index) ?: return BackupParseResult.Error("Invalid shoe at index $index")
            if (!shoeIds.add(shoe.id)) {
                return BackupParseResult.Error("Duplicate shoe id ${shoe.id}")
            }
            val normalizedDefault = shoe.isDefault && !shoe.isRetired && !foundDefaultShoe
            if (normalizedDefault) foundDefaultShoe = true
            decodedShoes.add(shoe.copy(isDefault = normalizedDefault))
        }

        val decodedRuns = ArrayList<BackupRun>(runsArr.size)
        val runIds = HashSet<Long>(runsArr.size)
        for ((index, item) in runsArr.withIndex()) {
            val run = decodeRun(item, index, shoeIds)
                ?: return BackupParseResult.Error("Invalid run or broken shoeId FK at index $index")
            if (!runIds.add(run.id)) {
                return BackupParseResult.Error("Duplicate run id ${run.id}")
            }
            decodedRuns.add(run)
        }

        val decodedPoints = ArrayList<BackupTrackPoint>(pointsArr.size)
        val seenSeqByRun = HashSet<Pair<Long, Int>>(pointsArr.size)
        val seenPointIds = HashSet<Long>(pointsArr.size)
        for ((index, item) in pointsArr.withIndex()) {
            val pt = decodeTrackPoint(item, runIds)
                ?: return BackupParseResult.Error("Invalid trackPoint or broken runId FK at index $index")
            if (!seenPointIds.add(pt.id)) {
                return BackupParseResult.Error("Duplicate trackPoint id ${pt.id}")
            }
            if (!seenSeqByRun.add(pt.runId to pt.sequenceIndex)) {
                return BackupParseResult.Error("Duplicate trackPoint (runId=${pt.runId}, sequenceIndex=${pt.sequenceIndex})")
            }
            decodedPoints.add(pt)
        }

        val decodedSplits = ArrayList<BackupSplit>(splitsArr.size)
        val seenSplitIds = HashSet<Long>(splitsArr.size)
        for ((index, item) in splitsArr.withIndex()) {
            val split = decodeSplit(item, runIds)
                ?: return BackupParseResult.Error("Invalid split or broken runId FK at index $index")
            if (!seenSplitIds.add(split.id)) {
                return BackupParseResult.Error("Duplicate split id ${split.id}")
            }
            decodedSplits.add(split)
        }

        val decodedPrsRaw = ArrayList<BackupPersonalRecord>(prsArr.size)
        val seenPrIds = HashSet<Long>(prsArr.size)
        for ((index, item) in prsArr.withIndex()) {
            val result = decodePersonalRecord(item, runIds)
            if (result == null) {
                return BackupParseResult.Error("Invalid personalRecord or broken runId FK at index $index")
            }
            if (result.skippedUnknownDistance) continue
            val pr = result.record!!
            if (!seenPrIds.add(pr.id)) {
                return BackupParseResult.Error("Duplicate personalRecord id ${pr.id}")
            }
            decodedPrsRaw.add(pr)
        }
        val normalizedPrs = normalizePersonalRecordBests(decodedPrsRaw)

        val userSettings = decodeUserSettings(settingsMap)
            ?: return BackupParseResult.Error("Invalid userSettings field values")

        return BackupParseResult.Success(
            BackupPayload(
                schemaVersion = schemaVersion,
                exportedAtMs = exportedAtMs,
                shoes = decodedShoes,
                runs = decodedRuns,
                trackPoints = decodedPoints,
                splits = decodedSplits,
                personalRecords = normalizedPrs,
                userSettings = userSettings,
            ),
        )
    }

    private fun encodeShoe(shoe: BackupShoe): JsonValue = JsonValue.Obj(
        linkedMapOf(
            "id" to PureJson.numLong(shoe.id),
            "name" to JsonValue.Str(shoe.name),
            "brand" to JsonValue.Str(shoe.brand),
            "initialDistanceMeters" to PureJson.numDouble(shoe.initialDistanceMeters),
            "maxDistanceMeters" to PureJson.numDouble(shoe.maxDistanceMeters),
            "isDefault" to JsonValue.Bool(shoe.isDefault),
            "isRetired" to JsonValue.Bool(shoe.isRetired),
            "createdAtMs" to PureJson.numLong(shoe.createdAtMs),
        ),
    )

    private fun encodeRun(run: BackupRun): JsonValue = JsonValue.Obj(
        linkedMapOf(
            "id" to PureJson.numLong(run.id),
            "status" to JsonValue.Str(run.status.name),
            "title" to JsonValue.Str(run.title),
            "notes" to JsonValue.Str(run.notes),
            "runType" to JsonValue.Str(run.runType.name),
            "startedAtMs" to PureJson.numLong(run.startedAtMs),
            "endedAtMs" to (run.endedAtMs?.let { PureJson.numLong(it) } ?: JsonValue.Null),
            "elapsedTimeMs" to PureJson.numLong(run.elapsedTimeMs),
            "movingTimeMs" to PureJson.numLong(run.movingTimeMs),
            "distanceMeters" to PureJson.numDouble(run.distanceMeters),
            "elevationGainMeters" to PureJson.numDouble(run.elevationGainMeters),
            "elevationLossMeters" to PureJson.numDouble(run.elevationLossMeters),
            "avgPaceSecPerKm" to PureJson.numDouble(run.avgPaceSecPerKm),
            "ngpSecPerKm" to PureJson.numDouble(run.ngpSecPerKm),
            "rtss" to PureJson.numDouble(run.rtss),
            "shoeId" to (run.shoeId?.let { PureJson.numLong(it) } ?: JsonValue.Null),
            "encodedPolyline" to PureJson.strOrNull(run.encodedPolyline),
            "weatherTempC" to PureJson.numDouble(run.weatherTempC),
            "weatherFeelsLikeC" to PureJson.numDouble(run.weatherFeelsLikeC),
            "weatherHumidityPct" to (run.weatherHumidityPct?.let { PureJson.numInt(it) } ?: JsonValue.Null),
            "weatherWindSpeedKmh" to PureJson.numDouble(run.weatherWindSpeedKmh),
            "weatherWindGustsKmh" to PureJson.numDouble(run.weatherWindGustsKmh),
            "weatherWindDirectionDeg" to PureJson.numDouble(run.weatherWindDirectionDeg),
            "weatherCode" to (run.weatherCode?.let { PureJson.numInt(it) } ?: JsonValue.Null),
        ),
    )

    private fun encodeTrackPoint(pt: BackupTrackPoint): JsonValue = JsonValue.Obj(
        linkedMapOf(
            "id" to PureJson.numLong(pt.id),
            "runId" to PureJson.numLong(pt.runId),
            "sequenceIndex" to PureJson.numInt(pt.sequenceIndex),
            "segmentIndex" to PureJson.numInt(pt.segmentIndex),
            "timestampMs" to PureJson.numLong(pt.timestampMs),
            "latitude" to PureJson.numDouble(pt.latitude),
            "longitude" to PureJson.numDouble(pt.longitude),
            "altitudeMeters" to PureJson.numDouble(pt.altitudeMeters),
            "accuracyMeters" to PureJson.numFloat(pt.accuracyMeters),
            "speedMps" to PureJson.numFloat(pt.speedMps),
            "cumulativeDistanceMeters" to PureJson.numDouble(pt.cumulativeDistanceMeters),
            "isMoving" to JsonValue.Bool(pt.isMoving),
        ),
    )

    private fun encodeSplit(split: BackupSplit): JsonValue = JsonValue.Obj(
        linkedMapOf(
            "id" to PureJson.numLong(split.id),
            "runId" to PureJson.numLong(split.runId),
            "unitType" to JsonValue.Str(split.unitType.name),
            "splitNumber" to PureJson.numInt(split.splitNumber),
            "distanceMeters" to PureJson.numDouble(split.distanceMeters),
            "durationMs" to PureJson.numLong(split.durationMs),
            "elevationGainMeters" to PureJson.numDouble(split.elevationGainMeters),
            "elevationLossMeters" to PureJson.numDouble(split.elevationLossMeters),
            "avgGradeAdjustedPaceSecPerKm" to PureJson.numDouble(split.avgGradeAdjustedPaceSecPerKm),
        ),
    )

    private fun encodePersonalRecord(pr: BackupPersonalRecord): JsonValue = JsonValue.Obj(
        linkedMapOf(
            "id" to PureJson.numLong(pr.id),
            "distanceKey" to JsonValue.Str(pr.distanceKey),
            "targetDistanceMeters" to PureJson.numDouble(pr.targetDistanceMeters),
            "runId" to PureJson.numLong(pr.runId),
            "durationMs" to PureJson.numLong(pr.durationMs),
            "achievedAtMs" to PureJson.numLong(pr.achievedAtMs),
            "startPointIndex" to PureJson.numInt(pr.startPointIndex),
            "endPointIndex" to PureJson.numInt(pr.endPointIndex),
            "isCurrentBest" to JsonValue.Bool(pr.isCurrentBest),
        ),
    )

    private fun encodeUserSettings(settings: UserSettings): JsonValue = JsonValue.Obj(
        linkedMapOf(
            UserSettingsMapper.KEY_DISTANCE_UNIT to JsonValue.Str(settings.distanceUnit.name),
            UserSettingsMapper.KEY_THRESHOLD_PACE_SEC_PER_KM to PureJson.numDouble(settings.thresholdPaceSecPerKm),
            UserSettingsMapper.KEY_AUTO_PAUSE_ENABLED to JsonValue.Bool(settings.autoPauseEnabled),
            UserSettingsMapper.KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS to PureJson.numFloat(settings.autoPauseSpeedThresholdMps),
            UserSettingsMapper.KEY_WEEKLY_DISTANCE_GOAL_METERS to PureJson.numDouble(settings.weeklyDistanceGoalMeters),
            UserSettingsMapper.KEY_KEEP_SCREEN_ON_WHILE_RECORDING to JsonValue.Bool(settings.keepScreenOnWhileRecording),
            UserSettingsMapper.KEY_AUDIO_CUES_ENABLED to JsonValue.Bool(settings.audioCuesEnabled),
            UserSettingsMapper.KEY_CUE_TRIGGER_MODE to JsonValue.Str(settings.cueTriggerMode.name),
            UserSettingsMapper.KEY_CUE_DISTANCE_INTERVAL_METERS to PureJson.numInt(settings.cueDistanceIntervalMeters),
            UserSettingsMapper.KEY_CUE_TIME_INTERVAL_SECONDS to PureJson.numInt(settings.cueTimeIntervalSeconds),
            UserSettingsMapper.KEY_CUE_SPEAK_DISTANCE to JsonValue.Bool(settings.cueSpeakDistance),
            UserSettingsMapper.KEY_CUE_SPEAK_DURATION to JsonValue.Bool(settings.cueSpeakDuration),
            UserSettingsMapper.KEY_CUE_SPEAK_INTERVAL_PACE to JsonValue.Bool(settings.cueSpeakIntervalPace),
            UserSettingsMapper.KEY_CUE_SPEAK_AVG_PACE to JsonValue.Bool(settings.cueSpeakAvgPace),
            UserSettingsMapper.KEY_CUE_SPEAK_CURRENT_PACE to JsonValue.Bool(settings.cueSpeakCurrentPace),
            UserSettingsMapper.KEY_CUE_SPEAK_ELEVATION_GAIN to JsonValue.Bool(settings.cueSpeakElevationGain),
            UserSettingsMapper.KEY_CUE_SPEAK_RUN_EVENTS to JsonValue.Bool(settings.cueSpeakRunEvents),
            UserSettingsMapper.KEY_CUE_SPEECH_RATE to PureJson.numFloat(settings.cueSpeechRate),
            UserSettingsMapper.KEY_CUE_VOICE_GENDER to JsonValue.Str(settings.cueVoiceGender.name),
            UserSettingsMapper.KEY_CUE_VOICE_TONE to JsonValue.Str(settings.cueVoiceTone.name),
            UserSettingsMapper.KEY_CUE_WARMUP_RAMP_ENABLED to JsonValue.Bool(settings.cueWarmupRampEnabled),
            UserSettingsMapper.KEY_CUE_VOICE_PACK_ID to PureJson.strOrNull(settings.cueVoicePackId),
            UserSettingsMapper.KEY_CUE_VOLUME to PureJson.numFloat(settings.cueVolume),
            UserSettingsMapper.KEY_CUE_MUSIC_BEHAVIOR to JsonValue.Str(settings.cueMusicBehavior.name),
        ),
    )

    private fun decodeShoe(value: JsonValue, @Suppress("UNUSED_PARAMETER") index: Int): BackupShoe? {
        val obj = (value as? JsonValue.Obj)?.fields ?: return null
        val id = obj["id"]?.asLongOrNull()?.takeIf { it > 0L } ?: return null
        val name = obj["name"]?.asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val brand = obj["brand"]?.asOptionalStringOrNull()?.trim() ?: ""
        val initial = obj["initialDistanceMeters"]?.asDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { if (it == 0.0) 0.0 else it }
            ?: return null
        val maxDist = obj["maxDistanceMeters"]?.asDoubleOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?: return null
        val isDefault = obj["isDefault"]?.asBooleanOrNull() ?: return null
        val isRetired = obj["isRetired"]?.asBooleanOrNull() ?: return null
        val createdAtMs = obj["createdAtMs"]?.asLongOrNull()?.takeIf { it >= 0L } ?: return null

        return BackupShoe(
            id = id,
            name = name,
            brand = brand,
            initialDistanceMeters = initial,
            maxDistanceMeters = maxDist,
            isDefault = isDefault,
            isRetired = isRetired,
            createdAtMs = createdAtMs,
        )
    }

    private fun decodeRun(
        value: JsonValue,
        @Suppress("UNUSED_PARAMETER") index: Int,
        validShoeIds: Set<Long>,
    ): BackupRun? {
        val obj = (value as? JsonValue.Obj)?.fields ?: return null
        val id = obj["id"]?.asLongOrNull()?.takeIf { it > 0L } ?: return null
        val statusRaw = obj["status"]?.asOptionalStringOrNull()
        val status = RunStatus.fromStorage(statusRaw)
        val title = obj["title"]?.asOptionalStringOrNull() ?: ""
        val notes = obj["notes"]?.asOptionalStringOrNull() ?: ""
        val runType = RunType.fromStorage(obj["runType"]?.asOptionalStringOrNull())
        val startedAtMs = obj["startedAtMs"]?.asLongOrNull()?.takeIf { it >= 0L } ?: return null
        val endedAtMs = when (val rawEnd = obj["endedAtMs"]) {
            null, JsonValue.Null -> null
            else -> rawEnd.asLongOrNull()?.takeIf { it >= 0L } ?: return null
        }
        val elapsedTimeMs = obj["elapsedTimeMs"]?.asLongOrNull()?.takeIf { it >= 0L } ?: return null
        val rawMovingTimeMs = obj["movingTimeMs"]?.asLongOrNull()?.takeIf { it >= 0L } ?: return null
        val movingTimeMs = if (elapsedTimeMs > 0L) rawMovingTimeMs.coerceAtMost(elapsedTimeMs) else rawMovingTimeMs
        val distanceMeters = obj["distanceMeters"]?.asDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { if (it == 0.0) 0.0 else it }
            ?: return null
        val elevGain = obj["elevationGainMeters"]?.asDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { if (it == 0.0) 0.0 else it }
            ?: return null
        val elevLoss = obj["elevationLossMeters"]?.asDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { if (it == 0.0) 0.0 else it }
            ?: return null
        val avgPace = decodeOptionalPositiveDouble(obj["avgPaceSecPerKm"]) ?: return null
        val ngp = decodeOptionalPositiveDouble(obj["ngpSecPerKm"]) ?: return null
        val rtss = decodeOptionalNonNegativeDouble(obj["rtss"]) ?: return null

        val shoeId = when (val rawShoe = obj["shoeId"]) {
            null, JsonValue.Null -> null
            else -> {
                val parsedId = rawShoe.asLongOrNull() ?: return null
                if (parsedId !in validShoeIds) return null
                parsedId
            }
        }
        val encodedPolyline = when (val rawPoly = obj["encodedPolyline"]) {
            null, JsonValue.Null -> null
            else -> rawPoly.asStringOrNull() ?: return null
        }

        val weatherTempC = decodeOptionalBoundedDouble(
            obj["weatherTempC"],
            WeatherSnapshot.MIN_TEMP_C,
            WeatherSnapshot.MAX_TEMP_C,
        ) ?: return null
        val weatherFeelsLikeC = decodeOptionalBoundedDouble(
            obj["weatherFeelsLikeC"],
            WeatherSnapshot.MIN_FEELS_LIKE_C,
            WeatherSnapshot.MAX_FEELS_LIKE_C,
        ) ?: return null
        val weatherHumidityPct = decodeOptionalBoundedInt(obj["weatherHumidityPct"], 0, 100) ?: return null
        val weatherWindSpeedKmh = decodeOptionalBoundedDouble(
            obj["weatherWindSpeedKmh"],
            0.0,
            WeatherSnapshot.MAX_WIND_KMH,
        ) ?: return null
        val weatherWindGustsKmh = decodeOptionalBoundedDouble(
            obj["weatherWindGustsKmh"],
            0.0,
            WeatherSnapshot.MAX_GUST_KMH,
        ) ?: return null
        val weatherWindDirectionDeg = decodeOptionalNormalizedDegrees(obj["weatherWindDirectionDeg"]) ?: return null
        val weatherCode = decodeOptionalBoundedInt(
            obj["weatherCode"],
            WeatherSnapshot.MIN_WMO_CODE,
            WeatherSnapshot.MAX_WMO_CODE,
        ) ?: return null

        return BackupRun(
            id = id,
            status = status,
            title = title,
            notes = notes,
            runType = runType,
            startedAtMs = startedAtMs,
            endedAtMs = endedAtMs,
            elapsedTimeMs = elapsedTimeMs,
            movingTimeMs = movingTimeMs,
            distanceMeters = distanceMeters,
            elevationGainMeters = elevGain,
            elevationLossMeters = elevLoss,
            avgPaceSecPerKm = avgPace.value,
            ngpSecPerKm = ngp.value,
            rtss = rtss.value,
            shoeId = shoeId,
            encodedPolyline = encodedPolyline,
            weatherTempC = weatherTempC.value,
            weatherFeelsLikeC = weatherFeelsLikeC.value,
            weatherHumidityPct = weatherHumidityPct.value,
            weatherWindSpeedKmh = weatherWindSpeedKmh.value,
            weatherWindGustsKmh = weatherWindGustsKmh.value,
            weatherWindDirectionDeg = weatherWindDirectionDeg.value,
            weatherCode = weatherCode.value,
        )
    }

    private fun decodeTrackPoint(
        value: JsonValue,
        validRunIds: Set<Long>,
    ): BackupTrackPoint? {
        val obj = (value as? JsonValue.Obj)?.fields ?: return null
        val id = obj["id"]?.asLongOrNull()?.takeIf { it > 0L } ?: return null
        val runId = obj["runId"]?.asLongOrNull()?.takeIf { it in validRunIds } ?: return null
        val sequenceIndex = obj["sequenceIndex"]?.asIntOrNull()?.takeIf { it >= 0 } ?: return null
        val segmentIndex = obj["segmentIndex"]?.asIntOrNull()?.takeIf { it >= 0 } ?: return null
        val timestampMs = obj["timestampMs"]?.asLongOrNull()?.takeIf { it >= 0L } ?: return null
        val lat = obj["latitude"]?.asDoubleOrNull() ?: return null
        val lon = obj["longitude"]?.asDoubleOrNull() ?: return null
        if (!GeoMath.isValidCoordinate(lat, lon)) return null
        val cleanLat = if (lat == 0.0) 0.0 else lat
        val cleanLon = if (lon == 0.0) 0.0 else lon

        val alt = decodeOptionalFiniteDouble(obj["altitudeMeters"]) ?: return null
        val acc = decodeOptionalNonNegativeFloat(obj["accuracyMeters"]) ?: return null
        val speed = decodeOptionalNonNegativeFloat(obj["speedMps"]) ?: return null
        val cumDist = obj["cumulativeDistanceMeters"]?.asDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { if (it == 0.0) 0.0 else it }
            ?: return null
        val isMoving = obj["isMoving"]?.asBooleanOrNull() ?: return null

        return BackupTrackPoint(
            id = id,
            runId = runId,
            sequenceIndex = sequenceIndex,
            segmentIndex = segmentIndex,
            timestampMs = timestampMs,
            latitude = cleanLat,
            longitude = cleanLon,
            altitudeMeters = alt.value,
            accuracyMeters = acc.value,
            speedMps = speed.value,
            cumulativeDistanceMeters = cumDist,
            isMoving = isMoving,
        )
    }

    private fun decodeSplit(
        value: JsonValue,
        validRunIds: Set<Long>,
    ): BackupSplit? {
        val obj = (value as? JsonValue.Obj)?.fields ?: return null
        val id = obj["id"]?.asLongOrNull()?.takeIf { it > 0L } ?: return null
        val runId = obj["runId"]?.asLongOrNull()?.takeIf { it in validRunIds } ?: return null
        val unitType = DistanceUnit.fromStorage(obj["unitType"]?.asOptionalStringOrNull())
        val splitNumber = obj["splitNumber"]?.asIntOrNull()?.takeIf { it >= 1 } ?: return null
        val distanceMeters = obj["distanceMeters"]?.asDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { if (it == 0.0) 0.0 else it }
            ?: return null
        val durationMs = obj["durationMs"]?.asLongOrNull()?.takeIf { it >= 0L } ?: return null
        val elevGain = obj["elevationGainMeters"]?.asDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { if (it == 0.0) 0.0 else it }
            ?: return null
        val elevLoss = obj["elevationLossMeters"]?.asDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { if (it == 0.0) 0.0 else it }
            ?: return null
        val avgGap = decodeOptionalPositiveDouble(obj["avgGradeAdjustedPaceSecPerKm"]) ?: return null

        return BackupSplit(
            id = id,
            runId = runId,
            unitType = unitType,
            splitNumber = splitNumber,
            distanceMeters = distanceMeters,
            durationMs = durationMs,
            elevationGainMeters = elevGain,
            elevationLossMeters = elevLoss,
            avgGradeAdjustedPaceSecPerKm = avgGap.value,
        )
    }

    private data class DecodedPrResult(
        val skippedUnknownDistance: Boolean,
        val record: BackupPersonalRecord? = null,
    )

    private fun decodePersonalRecord(
        value: JsonValue,
        validRunIds: Set<Long>,
    ): DecodedPrResult? {
        val obj = (value as? JsonValue.Obj)?.fields ?: return null
        val id = obj["id"]?.asLongOrNull()?.takeIf { it > 0L } ?: return null
        val runId = obj["runId"]?.asLongOrNull()?.takeIf { it in validRunIds } ?: return null
        val rawKey = obj["distanceKey"]?.asStringOrNull() ?: return null
        val prDist = PersonalRecordDistance.fromKey(rawKey)
            ?: return DecodedPrResult(skippedUnknownDistance = true)
        val durationMs = obj["durationMs"]?.asLongOrNull()?.takeIf { it > 0L } ?: return null
        val achievedAtMs = obj["achievedAtMs"]?.asLongOrNull()?.takeIf { it >= 0L } ?: return null
        val startIdx = obj["startPointIndex"]?.asIntOrNull()?.takeIf { it >= 0 } ?: return null
        val endIdx = obj["endPointIndex"]?.asIntOrNull()?.takeIf { it >= startIdx } ?: return null
        val isCurrentBest = obj["isCurrentBest"]?.asBooleanOrNull() ?: false

        return DecodedPrResult(
            skippedUnknownDistance = false,
            record = BackupPersonalRecord(
                id = id,
                distanceKey = prDist.key,
                targetDistanceMeters = prDist.targetDistanceMeters,
                runId = runId,
                durationMs = durationMs,
                achievedAtMs = achievedAtMs,
                startPointIndex = startIdx,
                endPointIndex = endIdx,
                isCurrentBest = isCurrentBest,
            ),
        )
    }

    private fun normalizePersonalRecordBests(records: List<BackupPersonalRecord>): List<BackupPersonalRecord> {
        if (records.isEmpty()) return emptyList()
        val winnerIdsByKey = HashMap<String, Int>()
        val groupedIndices = HashMap<String, MutableList<Int>>()
        records.forEachIndexed { idx, pr ->
            groupedIndices.getOrPut(pr.distanceKey) { ArrayList() }.add(idx)
        }
        val comparator = Comparator<Int> { a, b ->
            val pa = records[a]
            val pb = records[b]
            compareValuesBy(pa, pb, { it.durationMs }, { it.achievedAtMs }, { it.id })
        }
        for ((key, indices) in groupedIndices) {
            val bestIdx = indices.minWithOrNull(comparator)
            if (bestIdx != null) {
                winnerIdsByKey[key] = bestIdx
            }
        }
        return records.mapIndexed { idx, pr ->
            pr.copy(isCurrentBest = winnerIdsByKey[pr.distanceKey] == idx)
        }
    }

    private fun decodeUserSettings(fields: Map<String, JsonValue>): UserSettings? {
        val rawMap = HashMap<String, Any?>(fields.size)
        for ((key, value) in fields) {
            when (key) {
                UserSettingsMapper.KEY_DISTANCE_UNIT -> {
                    val str = value.asOptionalStringOrNull() ?: if (value != JsonValue.Null) return null else null
                    rawMap[key] = DistanceUnit.fromStorage(str).name
                }
                UserSettingsMapper.KEY_CUE_TRIGGER_MODE -> {
                    val str = value.asOptionalStringOrNull() ?: if (value != JsonValue.Null) return null else null
                    rawMap[key] = CueTriggerMode.fromStorage(str).name
                }
                UserSettingsMapper.KEY_CUE_VOICE_GENDER -> {
                    val str = value.asOptionalStringOrNull() ?: if (value != JsonValue.Null) return null else null
                    rawMap[key] = VoiceGender.fromStorage(str).name
                }
                UserSettingsMapper.KEY_CUE_VOICE_TONE -> {
                    val str = value.asOptionalStringOrNull() ?: if (value != JsonValue.Null) return null else null
                    rawMap[key] = VoiceTone.fromStorage(str).name
                }
                UserSettingsMapper.KEY_CUE_MUSIC_BEHAVIOR -> {
                    val str = value.asOptionalStringOrNull() ?: if (value != JsonValue.Null) return null else null
                    rawMap[key] = CueMusicBehavior.fromStorage(str).name
                }
                UserSettingsMapper.KEY_CUE_VOICE_PACK_ID -> {
                    if (value != JsonValue.Null) {
                        val str = value.asStringOrNull() ?: return null
                        rawMap[key] = UserSettingsMapper.sanitizeCueVoicePackId(str)
                    }
                }
                UserSettingsMapper.KEY_THRESHOLD_PACE_SEC_PER_KM,
                UserSettingsMapper.KEY_WEEKLY_DISTANCE_GOAL_METERS,
                -> {
                    if (value != JsonValue.Null) {
                        val d = value.asDoubleOrNull() ?: return null
                        rawMap[key] = d
                    }
                }
                UserSettingsMapper.KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS,
                UserSettingsMapper.KEY_CUE_SPEECH_RATE,
                UserSettingsMapper.KEY_CUE_VOLUME,
                -> {
                    if (value != JsonValue.Null) {
                        val f = value.asFloatOrNull() ?: return null
                        rawMap[key] = f
                    }
                }
                UserSettingsMapper.KEY_CUE_DISTANCE_INTERVAL_METERS,
                UserSettingsMapper.KEY_CUE_TIME_INTERVAL_SECONDS,
                -> {
                    if (value != JsonValue.Null) {
                        val i = value.asIntOrNull() ?: return null
                        rawMap[key] = i
                    }
                }
                UserSettingsMapper.KEY_AUTO_PAUSE_ENABLED,
                UserSettingsMapper.KEY_KEEP_SCREEN_ON_WHILE_RECORDING,
                UserSettingsMapper.KEY_AUDIO_CUES_ENABLED,
                UserSettingsMapper.KEY_CUE_SPEAK_DISTANCE,
                UserSettingsMapper.KEY_CUE_SPEAK_DURATION,
                UserSettingsMapper.KEY_CUE_SPEAK_INTERVAL_PACE,
                UserSettingsMapper.KEY_CUE_SPEAK_AVG_PACE,
                UserSettingsMapper.KEY_CUE_SPEAK_CURRENT_PACE,
                UserSettingsMapper.KEY_CUE_SPEAK_ELEVATION_GAIN,
                UserSettingsMapper.KEY_CUE_SPEAK_RUN_EVENTS,
                UserSettingsMapper.KEY_CUE_WARMUP_RAMP_ENABLED,
                -> {
                    if (value != JsonValue.Null) {
                        val b = value.asBooleanOrNull() ?: return null
                        rawMap[key] = b
                    }
                }
            }
        }
        return UserSettingsMapper.fromMap(rawMap)
    }

    private data class OptDouble(val value: Double?)
    private data class OptFloat(val value: Float?)
    private data class OptInt(val value: Int?)

    private fun decodeOptionalPositiveDouble(value: JsonValue?): OptDouble? {
        if (value == null || value == JsonValue.Null) return OptDouble(null)
        val parsed = value.asDoubleOrNull() ?: return null
        return if (parsed > 0.0 && parsed.isFinite()) OptDouble(parsed) else OptDouble(null)
    }

    private fun decodeOptionalNonNegativeDouble(value: JsonValue?): OptDouble? {
        if (value == null || value == JsonValue.Null) return OptDouble(null)
        val parsed = value.asDoubleOrNull() ?: return null
        return if (parsed >= 0.0 && parsed.isFinite()) {
            OptDouble(if (parsed == 0.0) 0.0 else parsed)
        } else {
            OptDouble(null)
        }
    }

    private fun decodeOptionalFiniteDouble(value: JsonValue?): OptDouble? {
        if (value == null || value == JsonValue.Null) return OptDouble(null)
        val parsed = value.asDoubleOrNull() ?: return null
        return if (parsed.isFinite()) OptDouble(if (parsed == 0.0) 0.0 else parsed) else null
    }

    private fun decodeOptionalBoundedDouble(
        value: JsonValue?,
        min: Double,
        max: Double,
    ): OptDouble? {
        if (value == null || value == JsonValue.Null) return OptDouble(null)
        val parsed = value.asDoubleOrNull() ?: return null
        return if (parsed.isFinite() && parsed in min..max) {
            OptDouble(if (parsed == 0.0) 0.0 else parsed)
        } else {
            OptDouble(null)
        }
    }

    private fun decodeOptionalNormalizedDegrees(value: JsonValue?): OptDouble? {
        if (value == null || value == JsonValue.Null) return OptDouble(null)
        val parsed = value.asDoubleOrNull() ?: return null
        return OptDouble(WindEffectCalculator.normalizeDegrees(parsed))
    }

    private fun decodeOptionalBoundedInt(
        value: JsonValue?,
        min: Int,
        max: Int,
    ): OptInt? {
        if (value == null || value == JsonValue.Null) return OptInt(null)
        val parsed = value.asIntOrNull() ?: return null
        return if (parsed in min..max) OptInt(parsed) else OptInt(null)
    }

    private fun decodeOptionalNonNegativeFloat(value: JsonValue?): OptFloat? {
        if (value == null || value == JsonValue.Null) return OptFloat(null)
        val parsed = value.asFloatOrNull() ?: return null
        return if (parsed >= 0.0f && parsed.isFinite()) {
            OptFloat(if (parsed == 0.0f) 0.0f else parsed)
        } else {
            OptFloat(null)
        }
    }

    private fun JsonValue.asStringOrNull(): String? = (this as? JsonValue.Str)?.value

    private fun JsonValue.asOptionalStringOrNull(): String? = when (this) {
        JsonValue.Null -> null
        is JsonValue.Str -> value
        else -> null
    }

    private fun JsonValue.asBooleanOrNull(): Boolean? = (this as? JsonValue.Bool)?.value

    private fun JsonValue.asLongOrNull(): Long? = (this as? JsonValue.Num)?.raw?.toLongOrNull()

    private fun JsonValue.asIntOrNull(): Int? = (this as? JsonValue.Num)?.raw?.toIntOrNull()

    private fun JsonValue.asDoubleOrNull(): Double? =
        (this as? JsonValue.Num)?.raw?.toDoubleOrNull()?.takeIf { it.isFinite() }

    private fun JsonValue.asFloatOrNull(): Float? =
        (this as? JsonValue.Num)?.raw?.toFloatOrNull()?.takeIf { it.isFinite() }
}
