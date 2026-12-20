package com.robinworld.runtracker.domain.map

import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.gps.LatLon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

enum class MapTileStyle {
    DARK,
    LIGHT,
}

data class MapTileKey(
    val style: MapTileStyle,
    val zoom: Int,
    val x: Int,
    val y: Int,
)

data class TileDrawSpec(
    val key: MapTileKey,
    val drawLeftPx: Float,
    val drawTopPx: Float,
    val drawSizePx: Float,
)

data class MapViewport(
    val centerWorldX: Double,
    val centerWorldY: Double,
    val zoom: Int,
    val scaleFactor: Double,
    val widthPx: Float,
    val heightPx: Float,
)

/**
 * Pure-Kotlin EPSG:3857 (Web Mercator) projection, viewport fitting, visible-tile
 * computation, and tile URL generation with zero Android framework dependencies.
 */
object WebMercatorProjection {
    const val TILE_SIZE: Double = 256.0
    const val MIN_ZOOM: Int = 2
    const val MAX_ZOOM: Int = 18
    const val DEFAULT_SINGLE_POINT_ZOOM: Int = 15
    const val MAX_LATITUDE: Double = 85.05112878
    const val MAX_VISIBLE_TILES: Int = 64

    private const val MIN_PADDING_FRACTION: Double = 0.0
    private const val MAX_PADDING_FRACTION: Double = 0.45
    private const val MIN_SCALE_FACTOR: Double = 0.5
    private const val MAX_SCALE_FACTOR: Double = 2.0
    private const val EPSILON_SPAN: Double = 1e-10
    private const val BOUNDARY_EPSILON: Double = 1e-9
    private val CARTO_SUBDOMAINS: CharArray = charArrayOf('a', 'b', 'c', 'd')

    /**
     * Converts `(lat, lon)` to global Web Mercator pixel coordinates at [zoom].
     *
     * Latitude is clamped to `[-MAX_LATITUDE, MAX_LATITUDE]` and longitude is wrapped
     * into `[-180.0, 180.0)`. Fails closed to `0.0 to 0.0` on non-finite inputs; callers
     * needing rejection semantics should check [GeoMath.isValidCoordinate] or call [projectPoint].
     */
    fun latLonToWorldPx(lat: Double, lon: Double, zoom: Int): Pair<Double, Double> {
        if (!lat.isFinite() || !lon.isFinite()) return 0.0 to 0.0
        val safeZoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val worldSize = worldSizePx(safeZoom)
        val unitX = (normalizeLongitude(lon) + 180.0) / 360.0
        val unitY = latToUnitY(lat)
        val wx = (unitX * worldSize).coerceIn(0.0, worldSize)
        val wy = (unitY * worldSize).coerceIn(0.0, worldSize)
        return (if (abs(wx) == 0.0) 0.0 else wx) to (if (abs(wy) == 0.0) 0.0 else wy)
    }

    /**
     * Computes a Web Mercator [MapViewport] fitting all valid coordinates in [points]
     * inside `(widthPx, heightPx)` with [paddingFraction], then applies [zoomMultiplier]
     * and `(panOffsetX, panOffsetY)`.
     *
     * Fails closed to `null` on non-finite/non-positive dimensions, non-finite padding,
     * non-finite/non-positive zoom multiplier, non-finite pan offsets, or empty valid points.
     */
    fun computeFitViewport(
        points: List<LatLon>,
        widthPx: Float,
        heightPx: Float,
        paddingFraction: Float = 0.14f,
        zoomMultiplier: Float = 1f,
        panOffsetX: Float = 0f,
        panOffsetY: Float = 0f,
    ): MapViewport? {
        if (!widthPx.isFinite() || !heightPx.isFinite() || widthPx <= 1f || heightPx <= 1f) {
            return null
        }
        if (!paddingFraction.isFinite() ||
            !zoomMultiplier.isFinite() ||
            zoomMultiplier <= 0f ||
            !panOffsetX.isFinite() ||
            !panOffsetY.isFinite()
        ) {
            return null
        }

        val validPoints = points.filter { GeoMath.isValidCoordinate(it) }
        if (validPoints.isEmpty()) return null

        val unitXs = DoubleArray(validPoints.size)
        var minUnitY = Double.POSITIVE_INFINITY
        var maxUnitY = Double.NEGATIVE_INFINITY
        for (i in validPoints.indices) {
            val pt = validPoints[i]
            val ux = (normalizeLongitude(pt.longitude) + 180.0) / 360.0
            val uy = latToUnitY(pt.latitude)
            unitXs[i] = ux
            if (uy < minUnitY) minUnitY = uy
            if (uy > maxUnitY) maxUnitY = uy
        }

        val (centerUnitX, spanUnitX) = computeMinimalLongitudeSpan(unitXs)
        val centerUnitY = (minUnitY + maxUnitY) / 2.0
        val spanUnitY = (maxUnitY - minUnitY).coerceAtLeast(0.0)

        val safePadding = paddingFraction.toDouble().coerceIn(MIN_PADDING_FRACTION, MAX_PADDING_FRACTION)
        val usableWidth = widthPx.toDouble() * (1.0 - 2.0 * safePadding)
        val usableHeight = heightPx.toDouble() * (1.0 - 2.0 * safePadding)
        if (!usableWidth.isFinite() || !usableHeight.isFinite() || usableWidth <= 0.0 || usableHeight <= 0.0) {
            return null
        }

        val zoomDelta = log2(zoomMultiplier.toDouble())
        val isSinglePoint = spanUnitX <= EPSILON_SPAN && spanUnitY <= EPSILON_SPAN
        val exactZoom = if (isSinglePoint) {
            DEFAULT_SINGLE_POINT_ZOOM.toDouble() + zoomDelta
        } else {
            val targetWorldWidth = if (spanUnitX > EPSILON_SPAN) usableWidth / spanUnitX else Double.POSITIVE_INFINITY
            val targetWorldHeight = if (spanUnitY > EPSILON_SPAN) usableHeight / spanUnitY else Double.POSITIVE_INFINITY
            val targetWorldSize = minOf(targetWorldWidth, targetWorldHeight)
            if (!targetWorldSize.isFinite() || targetWorldSize <= 0.0) {
                DEFAULT_SINGLE_POINT_ZOOM.toDouble() + zoomDelta
            } else {
                log2(targetWorldSize / TILE_SIZE) + zoomDelta
            }
        }
        if (!exactZoom.isFinite()) return null

        val clampedZoom = exactZoom.roundToInt().coerceIn(MIN_ZOOM, MAX_ZOOM)
        val scaleFactor = 2.0.pow(exactZoom - clampedZoom).coerceIn(MIN_SCALE_FACTOR, MAX_SCALE_FACTOR)
        val worldSize = worldSizePx(clampedZoom)

        val baseCenterWorldX = centerUnitX * worldSize
        val baseCenterWorldY = centerUnitY * worldSize
        val shiftedX = baseCenterWorldX - panOffsetX.toDouble() / scaleFactor
        val shiftedY = baseCenterWorldY - panOffsetY.toDouble() / scaleFactor
        if (!shiftedX.isFinite() || !shiftedY.isFinite()) return null

        val wrappedCenterX = wrapUnit(shiftedX / worldSize) * worldSize
        val clampedCenterY = shiftedY.coerceIn(0.0, worldSize)

        return MapViewport(
            centerWorldX = if (abs(wrappedCenterX) == 0.0) 0.0 else wrappedCenterX,
            centerWorldY = if (abs(clampedCenterY) == 0.0) 0.0 else clampedCenterY,
            zoom = clampedZoom,
            scaleFactor = scaleFactor,
            widthPx = widthPx,
            heightPx = heightPx,
        )
    }

    /**
     * Projects `(lat, lon)` into pixel coordinates within [viewport], aligned pixel-for-pixel
     * with the tile positions emitted by [visibleTiles]. Fails closed to `null` on invalid inputs.
     */
    fun projectPoint(lat: Double, lon: Double, viewport: MapViewport): Pair<Float, Float>? {
        if (!lat.isFinite() || !lon.isFinite() || !isValidViewport(viewport)) return null
        val safeZoom = viewport.zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val worldSize = worldSizePx(safeZoom)
        val (wx, wy) = latLonToWorldPx(lat, lon, safeZoom)

        var dx = wx - viewport.centerWorldX
        val halfWorld = worldSize / 2.0
        if (dx > halfWorld) {
            dx -= worldSize
        } else if (dx < -halfWorld) {
            dx += worldSize
        }

        val px = (viewport.widthPx.toDouble() / 2.0 + dx * viewport.scaleFactor).toFloat()
        val py = (viewport.heightPx.toDouble() / 2.0 + (wy - viewport.centerWorldY) * viewport.scaleFactor).toFloat()
        return if (px.isFinite() && py.isFinite()) px to py else null
    }

    /**
     * Returns all Web Mercator tiles covering `[0..widthPx, 0..heightPx]` for [viewport],
     * wrapping X modulo `2^zoom`, clamping Y to `[0, 2^zoom - 1]`, and capping at [MAX_VISIBLE_TILES]
     * (keeping the tiles closest to the viewport center when capped).
     */
    fun visibleTiles(viewport: MapViewport, style: MapTileStyle): List<TileDrawSpec> {
        if (!isValidViewport(viewport)) return emptyList()
        val safeZoom = viewport.zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val tileCount = 1 shl safeZoom
        val worldSize = TILE_SIZE * tileCount.toDouble()
        val scale = viewport.scaleFactor

        val halfWWorld = (viewport.widthPx.toDouble() / 2.0) / scale
        val halfHWorld = (viewport.heightPx.toDouble() / 2.0) / scale
        if (!halfWWorld.isFinite() || !halfHWorld.isFinite()) return emptyList()

        val leftWorld = viewport.centerWorldX - halfWWorld
        val rightWorld = viewport.centerWorldX + halfWWorld
        val topWorld = viewport.centerWorldY - halfHWorld
        val bottomWorld = viewport.centerWorldY + halfHWorld
        if (!leftWorld.isFinite() || !rightWorld.isFinite() || !topWorld.isFinite() || !bottomWorld.isFinite()) {
            return emptyList()
        }
        if (bottomWorld <= 0.0 || topWorld >= worldSize) return emptyList()

        val centerTileX = floor(viewport.centerWorldX / TILE_SIZE).toLong()
        val centerTileY = floor(viewport.centerWorldY / TILE_SIZE).toLong()
        val maxTileRadius = MAX_VISIBLE_TILES.toLong()

        val rawMinTileX = floor(leftWorld / TILE_SIZE).toLong()
        val rawMaxTileX = maxOf(rawMinTileX, floor((rightWorld - BOUNDARY_EPSILON) / TILE_SIZE).toLong())
        val rawMinTileY = floor(topWorld / TILE_SIZE).toLong().coerceIn(0L, (tileCount - 1).toLong())
        val rawMaxTileY = maxOf(
            rawMinTileY,
            floor((bottomWorld - BOUNDARY_EPSILON) / TILE_SIZE).toLong().coerceIn(0L, (tileCount - 1).toLong()),
        )

        val minTileX = maxOf(rawMinTileX, centerTileX - maxTileRadius)
        val maxTileX = minOf(rawMaxTileX, centerTileX + maxTileRadius)
        val minTileY = maxOf(rawMinTileY, centerTileY - maxTileRadius)
        val maxTileY = minOf(rawMaxTileY, centerTileY + maxTileRadius)

        val drawSizePx = (TILE_SIZE * scale).toFloat()
        if (!drawSizePx.isFinite() || drawSizePx <= 0f) return emptyList()

        val halfWidthPx = viewport.widthPx.toDouble() / 2.0
        val halfHeightPx = viewport.heightPx.toDouble() / 2.0

        data class CandidateTile(
            val spec: TileDrawSpec,
            val distSq: Double,
            val ty: Long,
            val tx: Long,
        )

        val candidates = ArrayList<CandidateTile>()
        for (ty in minTileY..maxTileY) {
            val drawTopPx = (halfHeightPx + (ty * TILE_SIZE - viewport.centerWorldY) * scale).toFloat()
            val dyCenter = (ty + 0.5) * TILE_SIZE - viewport.centerWorldY
            for (tx in minTileX..maxTileX) {
                val wrappedX = Math.floorMod(tx.toInt(), tileCount)
                val drawLeftPx = (halfWidthPx + (tx * TILE_SIZE - viewport.centerWorldX) * scale).toFloat()
                if (!drawLeftPx.isFinite() || !drawTopPx.isFinite()) continue
                val dxCenter = (tx + 0.5) * TILE_SIZE - viewport.centerWorldX
                candidates.add(
                    CandidateTile(
                        spec = TileDrawSpec(
                            key = MapTileKey(
                                style = style,
                                zoom = safeZoom,
                                x = wrappedX,
                                y = ty.toInt(),
                            ),
                            drawLeftPx = drawLeftPx,
                            drawTopPx = drawTopPx,
                            drawSizePx = drawSizePx,
                        ),
                        distSq = dxCenter * dxCenter + dyCenter * dyCenter,
                        ty = ty,
                        tx = tx,
                    ),
                )
            }
        }

        if (candidates.size <= MAX_VISIBLE_TILES) {
            return candidates.map { it.spec }
        }

        return candidates
            .sortedWith(compareBy<CandidateTile>({ it.distSq }, { it.ty }, { it.tx }))
            .take(MAX_VISIBLE_TILES)
            .map { it.spec }
    }

    fun isValidTileKey(key: MapTileKey): Boolean {
        if (key.zoom !in MIN_ZOOM..MAX_ZOOM) return false
        val tileCount = 1 shl key.zoom
        return key.x in 0 until tileCount && key.y in 0 until tileCount
    }

    /**
     * Deterministic CARTO basemap tile URL (`dark_all` for [MapTileStyle.DARK],
     * `rastertiles/voyager` for [MapTileStyle.LIGHT]).
     */
    fun tileUrl(key: MapTileKey): String {
        val sub = CARTO_SUBDOMAINS[Math.floorMod(key.x + key.y, CARTO_SUBDOMAINS.size)]
        val layer = when (key.style) {
            MapTileStyle.DARK -> "dark_all"
            MapTileStyle.LIGHT -> "rastertiles/voyager"
        }
        return "https://$sub.basemaps.cartocdn.com/$layer/${key.zoom}/${key.x}/${key.y}.png"
    }

    /**
     * OpenStreetMap fallback tile URL used when primary CARTO tile fetch fails.
     */
    fun fallbackTileUrl(key: MapTileKey): String {
        return "https://tile.openstreetmap.org/${key.zoom}/${key.x}/${key.y}.png"
    }

    private fun worldSizePx(zoom: Int): Double = TILE_SIZE * (1L shl zoom).toDouble()

    private fun normalizeLongitude(lon: Double): Double {
        val wrapped = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        return if (abs(wrapped) == 0.0) 0.0 else wrapped
    }

    private fun wrapUnit(value: Double): Double {
        val wrapped = ((value % 1.0) + 1.0) % 1.0
        return if (abs(wrapped) == 0.0 || wrapped >= 1.0) 0.0 else wrapped
    }

    private fun latToUnitY(lat: Double): Double {
        val clampedLat = lat.coerceIn(-MAX_LATITUDE, MAX_LATITUDE)
        val latRad = Math.toRadians(clampedLat)
        val sinLat = sin(latRad)
        val mercator = 0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * PI)
        return mercator.coerceIn(0.0, 1.0)
    }

    private fun computeMinimalLongitudeSpan(unitXs: DoubleArray): Pair<Double, Double> {
        if (unitXs.size == 1) return wrapUnit(unitXs[0]) to 0.0
        unitXs.sort()
        var maxGap = (unitXs[0] + 1.0) - unitXs[unitXs.lastIndex]
        var gapIndex = unitXs.lastIndex
        for (i in 0 until unitXs.lastIndex) {
            val gap = unitXs[i + 1] - unitXs[i]
            if (gap > maxGap) {
                maxGap = gap
                gapIndex = i
            }
        }
        val span = (1.0 - maxGap).coerceIn(0.0, 1.0)
        val start = if (gapIndex == unitXs.lastIndex) unitXs[0] else unitXs[gapIndex + 1]
        val center = wrapUnit(start + span / 2.0)
        return center to span
    }

    private fun isValidViewport(viewport: MapViewport): Boolean {
        return viewport.centerWorldX.isFinite() &&
            viewport.centerWorldY.isFinite() &&
            viewport.scaleFactor.isFinite() &&
            viewport.scaleFactor > 0.0 &&
            viewport.widthPx.isFinite() &&
            viewport.heightPx.isFinite() &&
            viewport.widthPx > 0f &&
            viewport.heightPx > 0f
    }
}
