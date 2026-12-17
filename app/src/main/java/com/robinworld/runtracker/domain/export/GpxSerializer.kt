package com.robinworld.runtracker.domain.export

import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.tracking.RunFormatters
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

data class GpxRunInput(
    val title: String,
    val notes: String = "",
    val runType: RunType = RunType.EASY,
    val startedAtMs: Long,
)

data class GpxTrackPointInput(
    val segmentIndex: Int = 0,
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double? = null,
)

object GpxSerializer {
    private const val MIN_EPOCH_MS = 0L
    private const val MAX_EPOCH_MS = 4_102_444_800_000L // 2100-01-01T00:00:00Z
    private const val MAX_FILENAME_SLUG_LEN = 40

    private val isoUtcFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT)
            .withZone(ZoneOffset.UTC)

    private val filenameDateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT)
            .withZone(ZoneOffset.UTC)

    fun serialize(
        run: GpxRunInput,
        trackPoints: List<GpxTrackPointInput>,
    ): String {
        val safeStartMs = run.startedAtMs.coerceIn(MIN_EPOCH_MS, MAX_EPOCH_MS)
        val rawTitle = stripIllegalXmlChars(run.title).trim()
        val safeTitle = rawTitle.ifBlank {
            RunFormatters.generateDefaultRunTitle(safeStartMs, ZoneOffset.UTC)
        }
        val safeNotes = stripIllegalXmlChars(run.notes).trim()
        val safeType = stripIllegalXmlChars(run.runType.name).trim().ifBlank { RunType.EASY.name }
        val startIso = formatIsoUtc(safeStartMs)

        val sb = StringBuilder(2048)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"RunTracker\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        sb.append("  <metadata>\n")
        sb.append("    <name>").append(escapeXml(safeTitle)).append("</name>\n")
        sb.append("    <time>").append(startIso).append("</time>\n")
        sb.append("  </metadata>\n")
        sb.append("  <trk>\n")
        sb.append("    <name>").append(escapeXml(safeTitle)).append("</name>\n")
        if (safeNotes.isNotEmpty()) {
            sb.append("    <desc>").append(escapeXml(safeNotes)).append("</desc>\n")
        }
        sb.append("    <type>").append(escapeXml(safeType)).append("</type>\n")

        var currentSegmentIndex: Int? = null
        for (pt in trackPoints) {
            if (!GeoMath.isValidCoordinate(pt.latitude, pt.longitude)) continue
            if (currentSegmentIndex == null || pt.segmentIndex != currentSegmentIndex) {
                if (currentSegmentIndex != null) {
                    sb.append("    </trkseg>\n")
                }
                sb.append("    <trkseg>\n")
                currentSegmentIndex = pt.segmentIndex
            }
            val cleanLat = if (pt.latitude == 0.0) 0.0 else pt.latitude
            val cleanLon = if (pt.longitude == 0.0) 0.0 else pt.longitude
            val latStr = String.format(Locale.ROOT, "%.6f", cleanLat)
            val lonStr = String.format(Locale.ROOT, "%.6f", cleanLon)
            sb.append("      <trkpt lat=\"").append(latStr).append("\" lon=\"").append(lonStr).append("\">\n")

            val alt = pt.altitudeMeters
            if (alt != null && alt.isFinite()) {
                val cleanAlt = if (alt == 0.0) 0.0 else alt
                sb.append("        <ele>")
                    .append(String.format(Locale.ROOT, "%.2f", cleanAlt))
                    .append("</ele>\n")
            }

            sb.append("        <time>")
                .append(formatIsoUtc(pt.timestampMs))
                .append("</time>\n")
            sb.append("      </trkpt>\n")
        }

        if (currentSegmentIndex != null) {
            sb.append("    </trkseg>\n")
        }

        sb.append("  </trk>\n")
        sb.append("</gpx>\n")
        return sb.toString()
    }

    fun formatIsoUtc(epochMs: Long): String {
        val safeMs = epochMs.coerceIn(MIN_EPOCH_MS, MAX_EPOCH_MS)
        return isoUtcFormatter.format(Instant.ofEpochMilli(safeMs))
    }

    fun suggestedFilename(
        title: String,
        startedAtMs: Long,
    ): String {
        val safeMs = startedAtMs.coerceIn(MIN_EPOCH_MS, MAX_EPOCH_MS)
        val datePart = filenameDateFormatter.format(Instant.ofEpochMilli(safeMs))
        val slugBuilder = StringBuilder(MAX_FILENAME_SLUG_LEN)
        var lastUnderscore = false
        for (ch in title.lowercase(Locale.ROOT)) {
            if (ch in 'a'..'z' || ch in '0'..'9') {
                slugBuilder.append(ch)
                lastUnderscore = false
            } else if (!lastUnderscore && slugBuilder.isNotEmpty()) {
                slugBuilder.append('_')
                lastUnderscore = true
            }
            if (slugBuilder.length >= MAX_FILENAME_SLUG_LEN) break
        }
        val slug = slugBuilder.toString().trim('_').ifEmpty { "run" }
        return "runtracker_${slug}_$datePart.gpx"
    }

    internal fun stripIllegalXmlChars(input: String): String {
        if (input.isEmpty()) return ""
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (Character.isHighSurrogate(ch)) {
                if (i + 1 < input.length && Character.isLowSurrogate(input[i + 1])) {
                    val cp = Character.toCodePoint(ch, input[i + 1])
                    if (isValidXmlCodePoint(cp)) {
                        sb.appendCodePoint(cp)
                    }
                    i += 2
                } else {
                    i += 1
                }
            } else if (Character.isLowSurrogate(ch)) {
                i += 1
            } else {
                val cp = ch.code
                if (isValidXmlCodePoint(cp)) {
                    sb.append(ch)
                }
                i += 1
            }
        }
        return sb.toString()
    }

    private fun isValidXmlCodePoint(cp: Int): Boolean =
        cp == 0x9 ||
            cp == 0xA ||
            cp == 0xD ||
            (cp in 0x20..0xD7FF) ||
            (cp in 0xE000..0xFFFD) ||
            (cp in 0x10000..0x10FFFF)

    internal fun escapeXml(input: String): String {
        val clean = stripIllegalXmlChars(input)
        val sb = StringBuilder(clean.length + 16)
        for (ch in clean) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}
