package com.robinworld.runtracker.ui.components

import androidx.compose.ui.geometry.Offset
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.domain.metrics.PaceColoredSegment
import com.robinworld.runtracker.domain.metrics.PaceZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteMapProjectionTest {

    @Test
    fun `empty route without current location produces empty geometry`() {
        val projected = RouteMapProjection.project(
            points = emptyList(),
            currentLocation = null,
            widthPx = 400f,
            heightPx = 300f,
        )
        assertTrue(projected.segments.isEmpty())
        assertTrue(projected.polylineOffsets.isEmpty())
        assertNull(projected.startOffset)
        assertNull(projected.currentOffset)
    }

    @Test
    fun `single coordinate or identical coordinates center cleanly without NaN`() {
        val point = RoutePoint(37.7749, -122.4194, segmentIndex = 0)
        val projected = RouteMapProjection.project(
            points = listOf(point, point),
            currentLocation = point.toLatLon(),
            widthPx = 400f,
            heightPx = 300f,
        )
        assertEquals(1, projected.segments.size)
        assertEquals(2, projected.polylineOffsets.size)
        assertEquals(200f, projected.startOffset!!.x, 0.1f)
        assertEquals(150f, projected.startOffset!!.y, 0.1f)
        assertEquals(200f, projected.currentOffset!!.x, 0.1f)
        assertEquals(150f, projected.currentOffset!!.y, 0.1f)
    }

    @Test
    fun `multi-point route auto-fits inside padded viewport and filters invalid coordinates`() {
        val points = listOf(
            RoutePoint(37.7700, -122.4200, segmentIndex = 0),
            RoutePoint(95.0, Double.NaN, segmentIndex = 0), // invalid coordinate ignored
            RoutePoint(37.7800, -122.4100, segmentIndex = 0),
            RoutePoint(37.7850, -122.4050, segmentIndex = 0),
        )
        val projected = RouteMapProjection.project(
            points = points,
            currentLocation = null,
            widthPx = 500f,
            heightPx = 400f,
            paddingFraction = 0.14f,
        )
        assertEquals(1, projected.segments.size)
        assertEquals(3, projected.polylineOffsets.size)
        assertNotNull(projected.startOffset)
        assertNotNull(projected.currentOffset)

        for (offset in projected.polylineOffsets) {
            assertTrue(offset.x.isFinite() && offset.y.isFinite())
            assertTrue("x=${offset.x} out of padded bounds", offset.x in 65f..435f)
            assertTrue("y=${offset.y} out of padded bounds", offset.y in 50f..350f)
        }
        // Northward movement has smaller Y on screen
        assertTrue(projected.currentOffset!!.y < projected.startOffset!!.y)
    }

    @Test
    fun `segmentIndex breaks split projected polyline into separate disconnected segments`() {
        val points = listOf(
            RoutePoint(37.7700, -122.4200, segmentIndex = 0),
            RoutePoint(37.7710, -122.4200, segmentIndex = 0),
            RoutePoint(37.7800, -122.4100, segmentIndex = 1),
            RoutePoint(37.7810, -122.4100, segmentIndex = 1),
            RoutePoint(37.7850, -122.4050, segmentIndex = 2),
        )
        val projected = RouteMapProjection.project(
            points = points,
            currentLocation = null,
            widthPx = 400f,
            heightPx = 400f,
        )
        assertEquals(3, projected.segments.size)
        assertEquals(2, projected.segments[0].size)
        assertEquals(2, projected.segments[1].size)
        assertEquals(1, projected.segments[2].size)
        assertEquals(5, projected.polylineOffsets.size)
        assertEquals(projected.segments[0].first(), projected.startOffset)
        assertEquals(projected.segments[2].last(), projected.currentOffset)
    }

    @Test
    fun `non-finite NaN and infinite viewport padding zoom and panOffset fail closed cleanly`() {
        val points = listOf(
            RoutePoint(37.7700, -122.4200, segmentIndex = 0),
            RoutePoint(37.7800, -122.4100, segmentIndex = 0),
        )

        // NaN / Infinite width or height must fail closed with empty geometry
        listOf(
            Float.NaN to 300f,
            400f to Float.NaN,
            Float.POSITIVE_INFINITY to 300f,
            400f to Float.NEGATIVE_INFINITY,
            0f to 300f,
            400f to 1f,
        ).forEach { (w, h) ->
            val badViewport = RouteMapProjection.project(
                points = points,
                currentLocation = LatLon(37.78, -122.41),
                widthPx = w,
                heightPx = h,
            )
            assertTrue("Expected empty segments for ($w, $h)", badViewport.segments.isEmpty())
            assertTrue("Expected empty offsets for ($w, $h)", badViewport.polylineOffsets.isEmpty())
            assertNull(badViewport.startOffset)
            assertNull(badViewport.currentOffset)
        }

        // NaN / Infinite paddingFraction, zoom, and panOffset must sanitize cleanly without NaN offsets
        val sanitized = RouteMapProjection.project(
            points = points,
            currentLocation = LatLon(37.78, -122.41),
            widthPx = 400f,
            heightPx = 300f,
            paddingFraction = Float.NaN,
            zoom = Float.POSITIVE_INFINITY,
            panOffset = Offset(Float.NaN, Float.NEGATIVE_INFINITY),
        )
        assertEquals(1, sanitized.segments.size)
        assertEquals(2, sanitized.polylineOffsets.size)
        sanitized.polylineOffsets.forEach { offset ->
            assertTrue(offset.x.isFinite() && offset.y.isFinite())
        }
        assertTrue(sanitized.startOffset!!.x.isFinite() && sanitized.startOffset!!.y.isFinite())
        assertTrue(sanitized.currentOffset!!.x.isFinite() && sanitized.currentOffset!!.y.isFinite())
    }

    @Test
    fun `projectPaceSegments projects pace colors highlight paths scrub marker and fails closed on NaN viewport`() {
        val paceSegments = listOf(
            PaceColoredSegment(
                segmentIndex = 0,
                startPoint = LatLon(37.770, -122.420),
                endPoint = LatLon(37.775, -122.415),
                startSequenceIndex = 0,
                endSequenceIndex = 1,
                speedMps = 3.0,
                paceSecPerKm = 333.3,
                paceZone = PaceZone.Z2_EASY,
                normalizedIntensity = 0.5f,
                isPrHighlighted = true,
            ),
            PaceColoredSegment(
                segmentIndex = 1,
                startPoint = LatLon(37.780, -122.410),
                endPoint = LatLon(37.785, -122.405),
                startSequenceIndex = 2,
                endSequenceIndex = 3,
                speedMps = 4.0,
                paceSecPerKm = 250.0,
                paceZone = PaceZone.Z5_INTERVAL,
                normalizedIntensity = 1.0f,
                isPrHighlighted = false,
            ),
        )
        val highlightPoints = listOf(
            RoutePoint(37.770, -122.420, segmentIndex = 0),
            RoutePoint(37.775, -122.415, segmentIndex = 0),
        )

        val bad = RouteMapProjection.projectPaceSegments(
            paceSegments = paceSegments,
            fallbackPoints = emptyList(),
            highlightedPoints = highlightPoints,
            scrubLocation = LatLon(37.7725, -122.4175),
            widthPx = Float.NaN,
            heightPx = 300f,
        )
        assertTrue(bad.paceSegments.isEmpty())
        assertNull(bad.scrubOffset)

        val good = RouteMapProjection.projectPaceSegments(
            paceSegments = paceSegments,
            fallbackPoints = emptyList(),
            highlightedPoints = highlightPoints,
            scrubLocation = LatLon(37.7725, -122.4175),
            widthPx = 400f,
            heightPx = 300f,
            zoom = Float.NaN,
            panOffset = Offset(Float.NaN, Float.POSITIVE_INFINITY),
        )
        assertEquals(2, good.paceSegments.size)
        assertEquals(1, good.highlightPaths.size)
        assertNotNull(good.startOffset)
        assertNotNull(good.endOffset)
        assertNotNull(good.scrubOffset)
        assertTrue(good.scrubOffset!!.x.isFinite() && good.scrubOffset!!.y.isFinite())
    }
}
