package com.robinworld.runtracker.domain.audio

import com.robinworld.runtracker.domain.export.JsonParseResult
import com.robinworld.runtracker.domain.export.JsonValue
import com.robinworld.runtracker.domain.export.PureJson

/**
 * Canonical clip keys expected inside offline RunTracker Voice Packs.
 * Zero android.* / androidx.* imports; deterministic and pure Kotlin.
 */
object CanonicalVoiceClipKeys {
    val NUMBER_KEYS: List<String> = (0..59).map { "num_$it" }

    const val POINT = "point"
    const val KILOMETER_IN = "kilometer_in"
    const val KILOMETERS_IN = "kilometers_in"
    const val MILE_IN = "mile_in"
    const val MILES_IN = "miles_in"
    const val SPLIT_PACE = "split_pace"
    const val AVERAGE_PACE = "average_pace"
    const val CURRENT_PACE = "current_pace"
    const val MINUTE = "minute"
    const val MINUTES = "minutes"
    const val SECOND = "second"
    const val SECONDS = "seconds"
    const val PER_KILOMETER = "per_kilometer"
    const val PER_MILE = "per_mile"
    const val RUN_STARTED = "run_started"
    const val RUN_PAUSED = "run_paused"
    const val RUN_RESUMED = "run_resumed"
    const val AUTO_PAUSED = "auto_paused"
    const val RESUMED = "resumed"
    const val RUN_COMPLETED = "run_completed"

    val ALL_KEYS: Set<String> = buildSet {
        addAll(NUMBER_KEYS)
        add(POINT)
        add(KILOMETER_IN)
        add(KILOMETERS_IN)
        add(MILE_IN)
        add(MILES_IN)
        add(SPLIT_PACE)
        add(AVERAGE_PACE)
        add(CURRENT_PACE)
        add(MINUTE)
        add(MINUTES)
        add(SECOND)
        add(SECONDS)
        add(PER_KILOMETER)
        add(PER_MILE)
        add(RUN_STARTED)
        add(RUN_PAUSED)
        add(RUN_RESUMED)
        add(AUTO_PAUSED)
        add(RESUMED)
        add(RUN_COMPLETED)
    }

    fun numberKey(value: Int): String? = if (value in 0..59) "num_$value" else null

    fun numberKey(value: Long): String? = if (value in 0L..59L) "num_$value" else null
}

data class VoicePackManifest(
    val schemaVersion: Int,
    val packId: String,
    val displayName: String,
    val personId: String,
    val personName: String,
    val createdAtIso: String?,
    val clips: Map<String, String>,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_MANIFEST_BYTES = 256 * 1024
        const val MAX_CLIPS_COUNT = 256
        const val MAX_LABEL_LENGTH = 120

        private val SLUG_REGEX = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")
        private val CLIP_KEY_REGEX = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")
        private val CLIP_FILENAME_REGEX = Regex("^[a-zA-Z0-9._-]+\\.(wav|mp3|ogg|m4a)$")

        fun isSafeSlug(raw: String?): Boolean {
            return raw != null && SLUG_REGEX.matches(raw)
        }

        fun sanitizePackId(raw: String?): String? {
            val trimmed = raw?.trim() ?: return null
            return if (isSafeSlug(trimmed)) trimmed else null
        }

        fun isSafeClipKey(raw: String?): Boolean {
            return raw != null && CLIP_KEY_REGEX.matches(raw)
        }

        fun isSafeClipFilename(raw: String?): Boolean {
            if (raw == null || raw.length !in 5..128) return false
            if (raw.startsWith(".") || raw.contains("..") || raw.contains('/') || raw.contains('\\')) {
                return false
            }
            if (raw.contains('\u0000')) return false
            return CLIP_FILENAME_REGEX.matches(raw)
        }

        fun parse(json: String): VoicePackManifest? {
            if (json.isBlank() || json.length > MAX_MANIFEST_BYTES) return null

            val rootVal = when (val parsed = PureJson.parse(json)) {
                is JsonParseResult.Success -> parsed.value
                is JsonParseResult.Error -> return null
            }
            val root = (rootVal as? JsonValue.Obj)?.fields ?: return null

            val schemaVersion = (root["schemaVersion"] as? JsonValue.Num)?.raw?.toIntOrNull()
                ?: return null
            if (schemaVersion != CURRENT_SCHEMA_VERSION) return null

            val packId = (root["packId"] as? JsonValue.Str)?.value?.takeIf(::isSafeSlug)
                ?: return null
            val personId = (root["personId"] as? JsonValue.Str)?.value?.takeIf(::isSafeSlug)
                ?: return null
            val displayName = (root["displayName"] as? JsonValue.Str)?.value?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_LABEL_LENGTH }
                ?: return null
            val personName = (root["personName"] as? JsonValue.Str)?.value?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_LABEL_LENGTH }
                ?: return null

            val createdAtIso = when (val rawCreated = root["createdAtIso"]) {
                null, JsonValue.Null -> null
                is JsonValue.Str -> rawCreated.value.trim()
                    .takeIf { it.isNotEmpty() && it.length <= 64 }
                    ?: return null
                else -> return null
            }

            val clipsObj = (root["clips"] as? JsonValue.Obj)?.fields ?: return null
            if (clipsObj.isEmpty() || clipsObj.size > MAX_CLIPS_COUNT) return null

            val validatedClips = LinkedHashMap<String, String>(clipsObj.size)
            for ((key, value) in clipsObj) {
                if (!isSafeClipKey(key)) return null
                val filename = (value as? JsonValue.Str)?.value ?: return null
                if (!isSafeClipFilename(filename)) return null
                validatedClips[key] = filename
            }

            return VoicePackManifest(
                schemaVersion = schemaVersion,
                packId = packId,
                displayName = displayName,
                personId = personId,
                personName = personName,
                createdAtIso = createdAtIso,
                clips = validatedClips,
            )
        }
    }
}
