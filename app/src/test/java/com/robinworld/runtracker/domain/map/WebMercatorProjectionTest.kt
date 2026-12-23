package com.robinworld.runtracker.domain.map

import com.robinworld.runtracker.domain.gps.LatLon
import kotlin.math.abs
import kotlin.math.floor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebMercatorProjectionTest {

    @Test
    fun `latLonToWorldPx matches known EPSG 3857 coordinates and clamps latitude`() {
        // Equator / prime meridian sits at exact center of world
        val (eqX, eqY) = WebMercatorProjection.latLonToWorldPx(0.0, 0.0, zoom = 2)
        assertEquals(512.0, eqX, 1e-6)
        assertEquals(512.0, eqY, 1e-6)

        // NYC (40.7128, -74.0060) at zoom 12 -> standard OSM tile (1205, 1540)
        val (nycX, nycY) = WebMercatorProjection.latLonToWorldPx(40.7128, -74.0060, zoom = 12)
        assertEquals(1205, floor(nycX / WebMercatorProjection.TILE_SIZE).toInt())
        assertEquals(1540, floor(nycY / WebMercatorProjection.TILE_SIZE).toInt())

        // London (51.5074, -0.1278) at zoom 10 -> tile (511, 340)
        val (lonX, lonY) = WebMercatorProjection.latLonToWorldPx(51.5074, -0.1278, zoom = 10)
        assertEquals(511, floor(lonX / WebMercatorProjection.TILE_SIZE).toInt())
        assertEquals(340, floor(lonY / WebMercatorProjection.TILE_SIZE).toInt())

        // Tokyo (35.6762, 139.6503) at zoom 10 -> tile (909, 403)
        val (tokX, tokY) = WebMercatorProjection.latLonToWorldPx(35.6762, 139.6503, zoom = 10)
        assertEquals(909, floor(tokX / WebMercatorProjection.TILE_SIZE).toInt())
        assertEquals(403, floor(tokY / WebMercatorProjection.TILE_SIZE).toInt())

        // North/south pole latitude clamp matches ±MAX_LATITUDE
        val (_, northMaxY) = WebMercatorProjection.latLonToWorldPx(WebMercatorProjection.MAX_LATITUDE, 0.0, zoom = 4)
        val (_, northPoleY) = WebMercatorProjection.latLonToWorldPx(90.0, 0.0, zoom = 4)
        assertEquals(northMaxY, northPoleY, 1e-6)
        assertTrue(northPoleY >= 0.0 && northPoleY < 1.0)

        val worldSizeZ4 = WebMercatorProjection.TILE_SIZE * (1 shl 4)
        val (_, southMaxY) = WebMercatorProjection.latLonToWorldPx(-WebMercatorProjection.MAX_LATITUDE, 0.0, zoom = 4)
        val (_, southPoleY) = WebMercatorProjection.latLonToWorldPx(-90.0, 0.0, zoom = 4)
        assertEquals(southMaxY, southPoleY, 1e-6)
        assertTrue(southPoleY <= worldSizeZ4 && southPoleY > worldSizeZ4 - 1.0)

        // Longitude wrapping and -0.0 normalization
        val (westWrapX, _) = WebMercatorProjection.latLonToWorldPx(0.0, -180.0, zoom = 2)
        val (eastWrapX, _) = WebMercatorProjection.latLonToWorldPx(0.0, 180.0, zoom = 2)
        val (plus360X, _) = WebMercatorProjection.latLonToWorldPx(0.0, 190.0, zoom = 2)
        val (neg170X, _) = WebMercatorProjection.latLonToWorldPx(0.0, -170.0, zoom = 2)
        val (negZeroX, negZeroY) = WebMercatorProjection.latLonToWorldPx(-0.0, -0.0, zoom = 2)
        assertEquals(0.0, westWrapX, 1e-6)
        assertEquals(0.0, eastWrapX, 1e-6)
        assertEquals(neg170X, plus360X, 1e-6)
        assertEquals(512.0, negZeroX, 1e-6)
        assertEquals(512.0, negZeroY, 1e-6)

        // Non-finite inputs fail closed without throwing
        assertEquals(0.0 to 0.0, WebMercatorProjection.latLonToWorldPx(Double.NaN, 0.0, zoom = 10))
        assertEquals(0.0 to 0.0, WebMercatorProjection.latLonToWorldPx(0.0, Double.POSITIVE_INFINITY, zoom = 10))
        assertEquals(0.0 to 0.0, WebMercatorProjection.latLonToWorldPx(Double.NEGATIVE_INFINITY, 10.0, zoom = 10))
    }

    @Test
    fun `single-point and identical-point viewports center at default zoom and respect zoomMultiplier`() {
        val sf = LatLon(37.7749, -122.4194)
        val single = WebMercatorProjection.computeFitViewport(
            points = listOf(sf),
            widthPx = 600f,
            heightPx = 400f,
        )
        assertNotNull(single)
        assertEquals(WebMercatorProjection.DEFAULT_SINGLE_POINT_ZOOM, single!!.zoom)
        assertEquals(1.0, single.scaleFactor, 1e-6)

        val projected = WebMercatorProjection.projectPoint(sf.latitude, sf.longitude, single)
        assertNotNull(projected)
        assertEquals(300f, projected!!.first, 0.01f)
        assertEquals(200f, projected.second, 0.01f)

        val identical = WebMercatorProjection.computeFitViewport(
            points = listOf(sf, sf, LatLon(Double.NaN, 0.0)),
            widthPx = 600f,
            heightPx = 400f,
            zoomMultiplier = 2f,
        )
        assertNotNull(identical)
        assertEquals(WebMercatorProjection.DEFAULT_SINGLE_POINT_ZOOM + 1, identical!!.zoom)
        assertEquals(1.0, identical.scaleFactor, 1e-6)

        val clampedHigh = WebMercatorProjection.computeFitViewport(
            points = listOf(sf),
            widthPx = 600f,
            heightPx = 400f,
            zoomMultiplier = 1024f,
        )
        assertEquals(WebMercatorProjection.MAX_ZOOM, clampedHigh!!.zoom)

        val clampedLow = WebMercatorProjection.computeFitViewport(
            points = listOf(sf),
            widthPx = 600f,
            heightPx = 400f,
            zoomMultiplier = 0.00001f,
        )
        assertEquals(WebMercatorProjection.MIN_ZOOM, clampedLow!!.zoom)
    }

    @Test
    fun `multi-point route fits inside padded viewport and panOffset shifts pixels exactly`() {
        val route = listOf(
            LatLon(37.7700, -122.4300),
            LatLon(37.7850, -122.4100),
            LatLon(37.7950, -122.4000),
        )
        val viewport = WebMercatorProjection.computeFitViewport(
            points = route,
            widthPx = 500f,
            heightPx = 400f,
            paddingFraction = 0.14f,
        )
        assertNotNull(viewport)
        assertTrue(viewport!!.zoom in WebMercatorProjection.MIN_ZOOM..WebMercatorProjection.MAX_ZOOM)
        assertTrue(viewport.scaleFactor in 0.5..2.0)

        for (pt in route) {
            val px = WebMercatorProjection.projectPoint(pt.latitude, pt.longitude, viewport)
            assertNotNull(px)
            assertTrue("x=${px!!.first} out of bounds", px.first in 69f..431f)
            assertTrue("y=${px.second} out of bounds", px.second in 55f..345f)
        }

        // Pan shifts screen coordinates by exact panOffset delta
        val panned = WebMercatorProjection.computeFitViewport(
            points = route,
            widthPx = 500f,
            heightPx = 400f,
            paddingFraction = 0.14f,
            panOffsetX = 42f,
            panOffsetY = -28f,
        )!!
        val basePx = WebMercatorProjection.projectPoint(route[0].latitude, route[0].longitude, viewport)!!
        val pannedPx = WebMercatorProjection.projectPoint(route[0].latitude, route[0].longitude, panned)!!
        assertEquals(42f, pannedPx.first - basePx.first, 0.05f)
        assertEquals(-28f, pannedPx.second - basePx.second, 0.05f)
    }

    @Test
    fun `projectPoint aligns pixel-for-pixel with visibleTiles including fractional scaleFactor`() {
        val route = listOf(
            LatLon(40.7100, -74.0100),
            LatLon(40.7350, -73.9800),
        )
        val viewport = WebMercatorProjection.computeFitViewport(
            points = route,
            widthPx = 720f,
            heightPx = 480f,
            zoomMultiplier = 1.37f,
            panOffsetX = -19.5f,
            panOffsetY = 12.25f,
        )!!
        val tiles = WebMercatorProjection.visibleTiles(viewport, MapTileStyle.DARK)
        assertTrue(tiles.isNotEmpty())

        val worldSize = WebMercatorProjection.TILE_SIZE * (1 shl viewport.zoom)
        val tileCount = 1 shl viewport.zoom

        // Check that each tile's top-left corner projects back to exact (drawLeftPx, drawTopPx)
        for (spec in tiles) {
            val worldCornerX = spec.key.x * WebMercatorProjection.TILE_SIZE
            val worldCornerY = spec.key.y * WebMercatorProjection.TILE_SIZE
            val lon = (worldCornerX / worldSize) * 360.0 - 180.0
            val n = Math.PI - 2.0 * Math.PI * (worldCornerY / worldSize)
            val lat = Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(n)))
            val projected = WebMercatorProjection.projectPoint(lat, lon, viewport)!!

            assertEquals(
                "Tile X mismatch for ${spec.key}",
                spec.drawLeftPx,
                projected.first,
                0.05f,
            )
            assertEquals(
                "Tile Y mismatch for ${spec.key}",
                spec.drawTopPx,
                projected.second,
                0.05f,
            )
            assertTrue(spec.key.x in 0 until tileCount)
            assertTrue(spec.key.y in 0 until tileCount)
            assertEquals((WebMercatorProjection.TILE_SIZE * viewport.scaleFactor).toFloat(), spec.drawSizePx, 0.01f)
        }
    }

    @Test
    fun `antimeridian route wraps X tiles seamlessly and stays centered near 180 degrees`() {
        val points = listOf(
            LatLon(0.0, 179.9),
            LatLon(0.0, -179.9),
        )
        val viewport = WebMercatorProjection.computeFitViewport(
            points = points,
            widthPx = 600f,
            heightPx = 400f,
        )!!
        val tiles = WebMercatorProjection.visibleTiles(viewport, MapTileStyle.LIGHT)
        val maxTileIndex = (1 shl viewport.zoom) - 1
        assertTrue(tiles.any { it.key.x == maxTileIndex })
        assertTrue(tiles.any { it.key.x == 0 })
        assertTrue(tiles.all { it.key.x in 0..maxTileIndex && it.key.y in 0..maxTileIndex })

        val leftPt = WebMercatorProjection.projectPoint(0.0, 179.9, viewport)!!
        val rightPt = WebMercatorProjection.projectPoint(0.0, -179.9, viewport)!!
        assertTrue("179.9 should appear left of -179.9 across antimeridian", leftPt.first < rightPt.first)
        assertTrue(abs((leftPt.first + rightPt.first) / 2f - 300f) < 1f)
    }

    @Test
    fun `visibleTiles caps at MAX_VISIBLE_TILES and keeps center tiles`() {
        val viewport = MapViewport(
            centerWorldX = 2048.0,
            centerWorldY = 2048.0,
            zoom = 4,
            scaleFactor = 1.0,
            widthPx = 10_000f,
            heightPx = 10_000f,
        )
        val tiles = WebMercatorProjection.visibleTiles(viewport, MapTileStyle.DARK)
        assertEquals(WebMercatorProjection.MAX_VISIBLE_TILES, tiles.size)
        assertTrue("Center tile (8, 8) must be preserved", tiles.any { it.key.x == 8 && it.key.y == 8 })
    }

    @Test
    fun `non-finite and invalid inputs fail closed cleanly`() {
        val valid = listOf(LatLon(37.77, -122.42))
        assertNull(WebMercatorProjection.computeFitViewport(emptyList(), 400f, 300f))
        assertNull(WebMercatorProjection.computeFitViewport(listOf(LatLon(95.0, 0.0)), 400f, 300f))
        assertNull(WebMercatorProjection.computeFitViewport(valid, Float.NaN, 300f))
        assertNull(WebMercatorProjection.computeFitViewport(valid, 400f, Float.POSITIVE_INFINITY))
        assertNull(WebMercatorProjection.computeFitViewport(valid, 0f, 300f))
        assertNull(WebMercatorProjection.computeFitViewport(valid, 400f, 1f))
        assertNull(WebMercatorProjection.computeFitViewport(valid, 400f, 300f, paddingFraction = Float.NaN))
        assertNull(WebMercatorProjection.computeFitViewport(valid, 400f, 300f, zoomMultiplier = 0f))
        assertNull(WebMercatorProjection.computeFitViewport(valid, 400f, 300f, zoomMultiplier = -1f))
        assertNull(WebMercatorProjection.computeFitViewport(valid, 400f, 300f, zoomMultiplier = Float.NaN))
        assertNull(WebMercatorProjection.computeFitViewport(valid, 400f, 300f, panOffsetX = Float.NaN))
        assertNull(WebMercatorProjection.computeFitViewport(valid, 400f, 300f, panOffsetY = Float.NEGATIVE_INFINITY))

        val badViewport = MapViewport(Double.NaN, 0.0, 10, 1.0, 400f, 300f)
        assertNull(WebMercatorProjection.projectPoint(37.77, -122.42, badViewport))
        assertTrue(WebMercatorProjection.visibleTiles(badViewport, MapTileStyle.DARK).isEmpty())

        val okViewport = WebMercatorProjection.computeFitViewport(valid, 400f, 300f)!!
        assertNull(WebMercatorProjection.projectPoint(Double.NaN, -122.42, okViewport))
        assertNull(WebMercatorProjection.projectPoint(37.77, Double.POSITIVE_INFINITY, okViewport))
    }

    @Test
    fun `tile URLs use zero-key OpenStreetMap primary and mirror fallback for both styles`() {
        val k0 = MapTileKey(MapTileStyle.DARK, zoom = 14, x = 2620, y = 6332)
        val k1 = MapTileKey(MapTileStyle.LIGHT, zoom = 14, x = 2621, y = 6332)
        val k2 = MapTileKey(MapTileStyle.DARK, zoom = 14, x = 2622, y = 6332)
        val k3 = MapTileKey(MapTileStyle.LIGHT, zoom = 14, x = 2623, y = 6332)

        assertEquals("https://tile.openstreetmap.org/14/2620/6332.png", WebMercatorProjection.tileUrl(k0))
        assertEquals("https://tile.openstreetmap.org/14/2621/6332.png", WebMercatorProjection.tileUrl(k1))
        assertEquals("https://tile.openstreetmap.org/14/2622/6332.png", WebMercatorProjection.tileUrl(k2))
        assertEquals("https://tile.openstreetmap.org/14/2623/6332.png", WebMercatorProjection.tileUrl(k3))
        assertEquals(
            WebMercatorProjection.tileUrl(k0),
            WebMercatorProjection.tileUrl(k0.copy(style = MapTileStyle.LIGHT)),
        )
        assertEquals(
            "https://tile.openstreetmap.de/14/2620/6332.png",
            WebMercatorProjection.fallbackTileUrl(k0),
        )
        assertFalse(WebMercatorProjection.tileUrl(k0).contains("cartocdn.com"))
        assertFalse(WebMercatorProjection.tileUrl(k1).contains("cartocdn.com"))
        assertFalse(WebMercatorProjection.fallbackTileUrl(k0).contains("cartocdn.com"))

        assertTrue(WebMercatorProjection.isValidTileKey(k0))
        assertFalse(WebMercatorProjection.isValidTileKey(MapTileKey(MapTileStyle.DARK, zoom = -1, x = 0, y = 0)))
        assertFalse(WebMercatorProjection.isValidTileKey(MapTileKey(MapTileStyle.DARK, zoom = 1, x = 0, y = 0)))
        assertFalse(WebMercatorProjection.isValidTileKey(MapTileKey(MapTileStyle.DARK, zoom = 19, x = 0, y = 0)))
        assertFalse(WebMercatorProjection.isValidTileKey(MapTileKey(MapTileStyle.DARK, zoom = 22, x = 0, y = 0)))
        assertFalse(WebMercatorProjection.isValidTileKey(MapTileKey(MapTileStyle.DARK, zoom = 4, x = -1, y = 0)))
        assertFalse(WebMercatorProjection.isValidTileKey(MapTileKey(MapTileStyle.DARK, zoom = 4, x = 0, y = -1)))
        assertFalse(WebMercatorProjection.isValidTileKey(MapTileKey(MapTileStyle.DARK, zoom = 4, x = 1 shl 4, y = 0)))
        assertFalse(WebMercatorProjection.isValidTileKey(MapTileKey(MapTileStyle.DARK, zoom = 4, x = 0, y = 1 shl 4)))
    }
}
