package com.robinworld.runtracker.domain.export

import com.robinworld.runtracker.data.db.RunType
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZoneOffset
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class GpxSerializerTest {

    private fun parseXml(xml: String): org.w3c.dom.Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newDocumentBuilder()
            .parse(ByteArrayInputStream(xml.toByteArray(StandardCharsets.UTF_8)))
    }

    @Test
    fun `serializes valid GPX 1_1 XML with multi-segment breaks UTC ISO-8601 times and optional ele`() {
        val startMs = LocalDate.of(2025, 4, 10).atTime(6, 30, 15).toInstant(ZoneOffset.UTC).toEpochMilli()
        val gpx = GpxSerializer.serialize(
            run = GpxRunInput(
                title = "Morning Tempo",
                notes = "Strong finish",
                runType = RunType.TEMPO,
                startedAtMs = startMs,
            ),
            trackPoints = listOf(
                GpxTrackPointInput(segmentIndex = 0, timestampMs = startMs, latitude = 37.774900, longitude = -122.419400, altitudeMeters = 12.345),
                GpxTrackPointInput(segmentIndex = 0, timestampMs = startMs + 10_000L, latitude = 37.775500, longitude = -122.419000, altitudeMeters = null),
                // Pause gap -> segmentIndex increments to 1
                GpxTrackPointInput(segmentIndex = 1, timestampMs = startMs + 60_000L, latitude = 37.776000, longitude = -122.418500, altitudeMeters = -0.0),
                GpxTrackPointInput(segmentIndex = 1, timestampMs = startMs + 70_000L, latitude = -0.0, longitude = -0.0, altitudeMeters = Double.NaN),
            ),
        )

        val doc = parseXml(gpx)
        val root = doc.documentElement
        assertEquals("gpx", root.localName)
        assertEquals("1.1", root.getAttribute("version"))
        assertEquals("RunTracker", root.getAttribute("creator"))
        assertEquals("http://www.topografix.com/GPX/1/1", root.namespaceURI)

        val metadata = root.getElementsByTagName("metadata").item(0) as Element
        assertEquals("Morning Tempo", metadata.getElementsByTagName("name").item(0).textContent)
        assertEquals("2025-04-10T06:30:15Z", metadata.getElementsByTagName("time").item(0).textContent)

        val trk = root.getElementsByTagName("trk").item(0) as Element
        assertEquals("Morning Tempo", trk.getElementsByTagName("name").item(0).textContent)
        assertEquals("Strong finish", trk.getElementsByTagName("desc").item(0).textContent)
        assertEquals("TEMPO", trk.getElementsByTagName("type").item(0).textContent)

        val trksegs = trk.getElementsByTagName("trkseg")
        assertEquals(2, trksegs.length)

        val seg0Pts = (trksegs.item(0) as Element).getElementsByTagName("trkpt")
        assertEquals(2, seg0Pts.length)
        val pt0 = seg0Pts.item(0) as Element
        assertEquals("37.774900", pt0.getAttribute("lat"))
        assertEquals("-122.419400", pt0.getAttribute("lon"))
        assertEquals("12.35", pt0.getElementsByTagName("ele").item(0).textContent)
        assertEquals("2025-04-10T06:30:15Z", pt0.getElementsByTagName("time").item(0).textContent)

        val pt1 = seg0Pts.item(1) as Element
        assertEquals(0, pt1.getElementsByTagName("ele").length)
        assertEquals("2025-04-10T06:30:25Z", pt1.getElementsByTagName("time").item(0).textContent)

        val seg1Pts = (trksegs.item(1) as Element).getElementsByTagName("trkpt")
        assertEquals(2, seg1Pts.length)
        val pt2 = seg1Pts.item(0) as Element
        assertEquals("0.00", pt2.getElementsByTagName("ele").item(0).textContent)
        val pt3 = seg1Pts.item(1) as Element
        assertEquals("0.000000", pt3.getAttribute("lat"))
        assertEquals("0.000000", pt3.getAttribute("lon"))
        assertEquals(0, pt3.getElementsByTagName("ele").length)
    }

    @Test
    fun `escapes XML entities strips illegal XML 1_0 control chars and filters invalid coordinates`() {
        val startMs = LocalDate.of(2025, 1, 2).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val hostileTitle = "Hills & <Speed> \"Test\" 'A'\u0000\u0007\u001F\uD800"
        val hostileNotes = "Note <1> & '2'\u000B\u000C"

        val gpx = GpxSerializer.serialize(
            run = GpxRunInput(
                title = hostileTitle,
                notes = hostileNotes,
                runType = RunType.TRAIL,
                startedAtMs = startMs,
            ),
            trackPoints = listOf(
                GpxTrackPointInput(0, startMs, Double.NaN, -122.0, 10.0),
                GpxTrackPointInput(0, startMs + 1000L, 95.0, 10.0, 10.0), // invalid lat > 90
                GpxTrackPointInput(0, startMs + 2000L, 45.0, 190.0, 10.0), // invalid lon > 180
                GpxTrackPointInput(0, startMs + 3000L, 37.77, -122.42, Double.POSITIVE_INFINITY),
            ),
        )

        val doc = parseXml(gpx)
        val trk = doc.documentElement.getElementsByTagName("trk").item(0) as Element
        assertEquals("Hills & <Speed> \"Test\" 'A'", trk.getElementsByTagName("name").item(0).textContent)
        assertEquals("Note <1> & '2'", trk.getElementsByTagName("desc").item(0).textContent)
        assertTrue(gpx.contains("&amp;"))
        assertTrue(gpx.contains("&lt;Speed&gt;"))
        assertTrue(gpx.contains("&quot;Test&quot;"))
        assertTrue(gpx.contains("&apos;A&apos;"))

        val trkpts = trk.getElementsByTagName("trkpt")
        assertEquals(1, trkpts.length)
        assertEquals(0, (trkpts.item(0) as Element).getElementsByTagName("ele").length)
    }

    @Test
    fun `suggestedFilename fails closed to safe ASCII filenames`() {
        val ms = LocalDate.of(2025, 4, 10).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals("runtracker_morning_run_20250410.gpx", GpxSerializer.suggestedFilename("Morning Run", ms))
        assertEquals("runtracker_bad_path_file_20250410.gpx", GpxSerializer.suggestedFilename("../../bad/path\\file!", ms))
        assertEquals("runtracker_run_20250410.gpx", GpxSerializer.suggestedFilename("   !!!   ", ms))
        val longName = GpxSerializer.suggestedFilename("A".repeat(80), ms)
        assertFalse(longName.contains(".."))
        assertTrue(longName.endsWith("_20250410.gpx"))
        assertTrue(longName.length <= 65)
    }

    @Test
    fun `handles CDATA terminator escaping valid surrogate pairs empty or invalid tracks non-contiguous segments and timestamp clamping`() {
        val ms = LocalDate.of(2025, 4, 10).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

        // 1. ]]> escaping & valid surrogate pair (\uD83C\uDFC3) + non-contiguous segments (0, 2, 5 with invalid segment 1)
        val gpxSegments = GpxSerializer.serialize(
            run = GpxRunInput(
                title = "Run \uD83C\uDFC3 ]]> End",
                notes = "Finish ]]> strong \uD83C\uDFC3",
                runType = RunType.INTERVALS,
                startedAtMs = ms,
            ),
            trackPoints = listOf(
                GpxTrackPointInput(segmentIndex = 0, timestampMs = ms, latitude = 37.77, longitude = -122.42, altitudeMeters = 10.0),
                // Segment 1 contains only invalid coordinates -> must NOT emit empty <trkseg>!
                GpxTrackPointInput(segmentIndex = 1, timestampMs = ms + 1000L, latitude = Double.NaN, longitude = -122.42),
                GpxTrackPointInput(segmentIndex = 2, timestampMs = ms + 2000L, latitude = 37.78, longitude = -122.41),
                GpxTrackPointInput(segmentIndex = 5, timestampMs = ms + 3000L, latitude = 37.79, longitude = -122.40),
            ),
        )
        assertTrue(gpxSegments.contains("]]&gt;"))
        assertFalse(gpxSegments.contains("]]>"))
        val segDoc = parseXml(gpxSegments)
        val segTrk = segDoc.documentElement.getElementsByTagName("trk").item(0) as Element
        assertEquals("Run \uD83C\uDFC3 ]]> End", segTrk.getElementsByTagName("name").item(0).textContent)
        assertEquals("Finish ]]> strong \uD83C\uDFC3", segTrk.getElementsByTagName("desc").item(0).textContent)
        assertEquals(3, segTrk.getElementsByTagName("trkseg").length)

        // 2. Empty & all-invalid trackPoints produce 0 <trkseg> blocks; blank title & extreme timestamps clamp safely
        val minTimeGpx = GpxSerializer.serialize(
            run = GpxRunInput(title = "  \t\n ", notes = "", runType = RunType.EASY, startedAtMs = Long.MIN_VALUE),
            trackPoints = emptyList(),
        )
        val minDoc = parseXml(minTimeGpx)
        assertEquals("1970-01-01T00:00:00Z", minDoc.documentElement.getElementsByTagName("time").item(0).textContent)
        assertTrue(minDoc.documentElement.getElementsByTagName("name").item(0).textContent.isNotBlank())
        assertEquals(0, minDoc.documentElement.getElementsByTagName("trkseg").length)

        val maxTimeGpx = GpxSerializer.serialize(
            run = GpxRunInput(title = "", runType = RunType.RECOVERY, startedAtMs = Long.MAX_VALUE),
            trackPoints = listOf(GpxTrackPointInput(0, Long.MAX_VALUE, -91.0, 0.0)),
        )
        val maxDoc = parseXml(maxTimeGpx)
        assertEquals("2100-01-01T00:00:00Z", maxDoc.documentElement.getElementsByTagName("time").item(0).textContent)
        assertEquals(0, maxDoc.documentElement.getElementsByTagName("trkseg").length)
    }
}
