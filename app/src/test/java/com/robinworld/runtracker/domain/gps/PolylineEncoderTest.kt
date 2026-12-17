package com.robinworld.runtracker.domain.gps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolylineEncoderTest {

    @Test
    fun `encodes and decodes Google official polyline test vector identically`() {
        val points = listOf(
            LatLon(38.5, -120.2),
            LatLon(40.7, -120.95),
            LatLon(43.252, -126.453),
        )
        val expected = "_p~iF~ps|U_ulLnnqC_mqNvxq`@"

        assertEquals(expected, PolylineEncoder.encode(points))

        val decoded = PolylineEncoder.decode(expected)
        assertEquals(3, decoded.size)
        for (i in points.indices) {
            assertEquals(points[i].latitude, decoded[i].latitude, 1e-5)
            assertEquals(points[i].longitude, decoded[i].longitude, 1e-5)
        }
    }

    @Test
    fun `round-trip preserves negative and high-precision coordinates`() {
        val points = listOf(
            LatLon(-33.86882, 151.20929),
            LatLon(-33.86514, 151.20990),
            LatLon(51.50735, -0.12776),
        )
        val decoded = PolylineEncoder.decode(PolylineEncoder.encode(points))
        assertEquals(points.size, decoded.size)
        for (i in points.indices) {
            assertEquals(points[i].latitude, decoded[i].latitude, 1e-5)
            assertEquals(points[i].longitude, decoded[i].longitude, 1e-5)
        }
    }

    @Test
    fun `fails closed on empty corrupted truncated or out-of-range polylines`() {
        assertTrue(PolylineEncoder.decode("").isEmpty())
        assertTrue(PolylineEncoder.decode("_p~iF").isEmpty()) // Missing lon
        assertTrue(PolylineEncoder.decode("_p~iF~ps|").isEmpty()) // Truncated chunk
        assertTrue(PolylineEncoder.decode("!!!invalid!!!").isEmpty()) // ASCII < 63
        assertTrue(PolylineEncoder.decode("~~~~~~~~~~~~~~~~~~~~").isEmpty()) // Overflowing shift
        assertEquals("", PolylineEncoder.encode(emptyList()))
        assertEquals("", PolylineEncoder.encode(listOf(LatLon(95.0, 0.0), LatLon(Double.NaN, 0.0))))
    }

    @Test
    fun `simplify reduces collinear intermediate points while preserving corners`() {
        val route = listOf(
            LatLon(37.0000, -122.0000),
            LatLon(37.0050, -122.0000), // Collinear
            LatLon(37.0100, -122.0000), // Sharp 90-deg corner
            LatLon(37.0100, -121.9950), // Collinear
            LatLon(37.0100, -121.9900),
        )
        val simplified = PolylineEncoder.simplify(route, toleranceMeters = 5.0)
        assertEquals(3, simplified.size)
        assertEquals(route[0], simplified[0])
        assertEquals(route[2], simplified[1])
        assertEquals(route[4], simplified[2])
    }
}
