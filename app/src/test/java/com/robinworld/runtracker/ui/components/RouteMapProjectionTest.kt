package com.robinworld.runtracker.ui.components

import com.robinworld.runtracker.domain.gps.LatLon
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
        assertTrue(projected.polylineOffsets.isEmpty())
        assertNull(projected.startOffset)
        assertNull(projected.currentOffset)
    }

    @Test
    fun `single coordinate or identical coordinates center cleanly without NaN`() {
        val point = LatLon(37.7749, -122.4194)
        val projected = RouteMapProjection.project(
            points = listOf(point, point),
            currentLocation = point,
            widthPx = 400f,
            heightPx = 300f,
        )
        assertEquals(2, projected.polylineOffsets.size)
        assertEquals(200f, projected.startOffset!!.x, 0.1f)
        assertEquals(150f, projected.startOffset!!.y, 0.1f)
        assertEquals(200f, projected.currentOffset!!.x, 0.1f)
        assertEquals(150f, projected.currentOffset!!.y, 0.1f)
    }

    @Test
    fun `multi-point route auto-fits inside padded viewport and filters invalid coordinates`() {
        val points = listOf(
            LatLon(37.7700, -122.4200),
            LatLon(95.0, Double.NaN), // invalid coordinate ignored
            LatLon(37.7800, -122.4100),
            LatLon(37.7850, -122.4050),
        )
        val projected = RouteMapProjection.project(
            points = points,
            currentLocation = null,
            widthPx = 500f,
            heightPx = 400f,
            paddingFraction = 0.14f,
        )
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
}
