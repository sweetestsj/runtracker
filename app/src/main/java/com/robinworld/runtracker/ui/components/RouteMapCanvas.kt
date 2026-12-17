package com.robinworld.runtracker.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.domain.metrics.PaceColoredSegment
import com.robinworld.runtracker.domain.metrics.PaceZone
import kotlin.math.cos
import kotlin.math.max

data class ProjectedRouteGeometry(
    val segments: List<List<Offset>>,
    val polylineOffsets: List<Offset>,
    val startOffset: Offset?,
    val currentOffset: Offset?,
)

data class ProjectedPaceSegment(
    val start: Offset,
    val end: Offset,
    val paceZone: PaceZone,
    val isPrHighlighted: Boolean,
)

data class ProjectedPaceRouteGeometry(
    val paceSegments: List<ProjectedPaceSegment>,
    val highlightPaths: List<List<Offset>>,
    val fallbackRouteSegments: List<List<Offset>>,
    val startOffset: Offset?,
    val endOffset: Offset?,
    val scrubOffset: Offset?,
)

fun paceZoneColor(zone: PaceZone): Color = when (zone) {
    PaceZone.Z1_RECOVERY -> Color(0xFF4A90D9)
    PaceZone.Z2_EASY -> Color(0xFF1B9E5A)
    PaceZone.Z3_TEMPO -> Color(0xFFE5A100)
    PaceZone.Z4_THRESHOLD -> Color(0xFFEF6C00)
    PaceZone.Z5_INTERVAL -> Color(0xFFD9383A)
}

object RouteMapProjection {
    private data class ViewportTransform(
        val centerLat: Double,
        val centerLon: Double,
        val cosLat: Double,
        val scale: Double,
        val safeZoom: Float,
        val canvasCenterX: Float,
        val canvasCenterY: Float,
    ) {
        fun toOffset(lat: Double, lon: Double): Offset? {
            val dx = (lon - centerLon) * cosLat * scale * safeZoom
            val dy = (lat - centerLat) * scale * safeZoom
            val px = (canvasCenterX + dx).toFloat()
            val py = (canvasCenterY - dy).toFloat()
            return if (px.isFinite() && py.isFinite()) Offset(px, py) else null
        }
    }

    private fun computeTransform(
        coords: List<LatLon>,
        widthPx: Float,
        heightPx: Float,
        paddingFraction: Float,
        zoom: Float,
        panOffset: Offset,
    ): ViewportTransform? {
        if (!widthPx.isFinite() || !heightPx.isFinite() || widthPx <= 1f || heightPx <= 1f) {
            return null
        }
        if (coords.isEmpty()) return null

        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        for (c in coords) {
            if (c.latitude < minLat) minLat = c.latitude
            if (c.latitude > maxLat) maxLat = c.latitude
            if (c.longitude < minLon) minLon = c.longitude
            if (c.longitude > maxLon) maxLon = c.longitude
        }

        val centerLat = (minLat + maxLat) / 2.0
        val centerLon = (minLon + maxLon) / 2.0
        val cosLat = cos(Math.toRadians(centerLat)).coerceAtLeast(0.1)

        val spanX = (maxLon - minLon) * cosLat
        val spanY = (maxLat - minLat)

        val safePadding = if (paddingFraction.isFinite()) paddingFraction.coerceIn(0.02f, 0.35f) else 0.14f
        val usableWidth = widthPx * (1f - 2f * safePadding)
        val usableHeight = heightPx * (1f - 2f * safePadding)
        val safeZoom = if (zoom.isFinite()) zoom.coerceIn(0.5f, 12f) else 1f
        val safePanX = if (panOffset.x.isFinite()) panOffset.x else 0f
        val safePanY = if (panOffset.y.isFinite()) panOffset.y else 0f

        val scale = if (spanX <= 1e-8 && spanY <= 1e-8) {
            1.0
        } else {
            val scaleX = if (spanX > 1e-8) usableWidth / spanX else Double.POSITIVE_INFINITY
            val scaleY = if (spanY > 1e-8) usableHeight / spanY else Double.POSITIVE_INFINITY
            minOf(scaleX, scaleY)
        }
        if (!scale.isFinite()) return null

        return ViewportTransform(
            centerLat = centerLat,
            centerLon = centerLon,
            cosLat = cosLat,
            scale = scale,
            safeZoom = safeZoom,
            canvasCenterX = widthPx / 2f + safePanX,
            canvasCenterY = heightPx / 2f + safePanY,
        )
    }

    fun project(
        points: List<RoutePoint>,
        currentLocation: LatLon?,
        widthPx: Float,
        heightPx: Float,
        paddingFraction: Float = 0.14f,
        zoom: Float = 1f,
        panOffset: Offset = Offset.Zero,
    ): ProjectedRouteGeometry {
        val validRoute = points.filter { GeoMath.isValidCoordinate(it) }
        val validCurrent = currentLocation?.takeIf { GeoMath.isValidCoordinate(it) }

        val allCoords = ArrayList<LatLon>(validRoute.size + 1)
        for (pt in validRoute) {
            allCoords.add(pt.toLatLon())
        }
        if (validCurrent != null) {
            allCoords.add(validCurrent)
        }

        val transform = computeTransform(
            coords = allCoords,
            widthPx = widthPx,
            heightPx = heightPx,
            paddingFraction = paddingFraction,
            zoom = zoom,
            panOffset = panOffset,
        ) ?: return ProjectedRouteGeometry(emptyList(), emptyList(), null, null)

        val groupedSegments = groupRouteSegments(validRoute, transform::toOffset)
        val flatOffsets = groupedSegments.flatten()
        val startOffset = flatOffsets.firstOrNull()
        val endOrCurrentOffset = validCurrent?.let { transform.toOffset(it.latitude, it.longitude) }
            ?: flatOffsets.lastOrNull()

        return ProjectedRouteGeometry(
            segments = groupedSegments,
            polylineOffsets = flatOffsets,
            startOffset = startOffset,
            currentOffset = endOrCurrentOffset,
        )
    }

    fun projectPaceSegments(
        paceSegments: List<PaceColoredSegment>,
        fallbackPoints: List<RoutePoint>,
        highlightedPoints: List<RoutePoint>,
        scrubLocation: LatLon? = null,
        widthPx: Float,
        heightPx: Float,
        paddingFraction: Float = 0.14f,
        zoom: Float = 1f,
        panOffset: Offset = Offset.Zero,
    ): ProjectedPaceRouteGeometry {
        val validFallback = fallbackPoints.filter { GeoMath.isValidCoordinate(it) }
        val validScrub = scrubLocation?.takeIf { GeoMath.isValidCoordinate(it) }

        val allCoords = ArrayList<LatLon>(paceSegments.size * 2 + validFallback.size + 1)
        for (seg in paceSegments) {
            if (GeoMath.isValidCoordinate(seg.startPoint)) allCoords.add(seg.startPoint)
            if (GeoMath.isValidCoordinate(seg.endPoint)) allCoords.add(seg.endPoint)
        }
        for (pt in validFallback) {
            allCoords.add(pt.toLatLon())
        }
        if (validScrub != null) {
            allCoords.add(validScrub)
        }

        val transform = computeTransform(
            coords = allCoords,
            widthPx = widthPx,
            heightPx = heightPx,
            paddingFraction = paddingFraction,
            zoom = zoom,
            panOffset = panOffset,
        ) ?: return ProjectedPaceRouteGeometry(
            paceSegments = emptyList(),
            highlightPaths = emptyList(),
            fallbackRouteSegments = emptyList(),
            startOffset = null,
            endOffset = null,
            scrubOffset = null,
        )

        val projectedPace = paceSegments.mapNotNull { seg ->
            if (!GeoMath.isValidCoordinate(seg.startPoint) || !GeoMath.isValidCoordinate(seg.endPoint)) {
                return@mapNotNull null
            }
            val start = transform.toOffset(seg.startPoint.latitude, seg.startPoint.longitude)
                ?: return@mapNotNull null
            val end = transform.toOffset(seg.endPoint.latitude, seg.endPoint.longitude)
                ?: return@mapNotNull null
            ProjectedPaceSegment(
                start = start,
                end = end,
                paceZone = seg.paceZone,
                isPrHighlighted = seg.isPrHighlighted,
            )
        }

        val validHighlight = highlightedPoints.filter { GeoMath.isValidCoordinate(it) }
        val highlightPaths = groupRouteSegments(validHighlight, transform::toOffset)
        val fallbackSegments = groupRouteSegments(validFallback, transform::toOffset)

        val startOffset = projectedPace.firstOrNull()?.start
            ?: fallbackSegments.firstOrNull()?.firstOrNull()
        val endOffset = projectedPace.lastOrNull()?.end
            ?: fallbackSegments.lastOrNull()?.lastOrNull()
        val scrubOffset = validScrub?.let { transform.toOffset(it.latitude, it.longitude) }

        return ProjectedPaceRouteGeometry(
            paceSegments = projectedPace,
            highlightPaths = highlightPaths,
            fallbackRouteSegments = fallbackSegments,
            startOffset = startOffset,
            endOffset = endOffset,
            scrubOffset = scrubOffset,
        )
    }

    private inline fun groupRouteSegments(
        validRoute: List<RoutePoint>,
        toOffset: (Double, Double) -> Offset?,
    ): List<List<Offset>> {
        val groupedSegments = ArrayList<List<Offset>>()
        var currentSegmentIndex: Int? = null
        var currentSegment = ArrayList<Offset>()
        for (pt in validRoute) {
            val offset = toOffset(pt.latitude, pt.longitude) ?: continue
            if (currentSegmentIndex == null || pt.segmentIndex == currentSegmentIndex) {
                currentSegmentIndex = pt.segmentIndex
                currentSegment.add(offset)
            } else {
                if (currentSegment.isNotEmpty()) {
                    groupedSegments.add(currentSegment)
                }
                currentSegmentIndex = pt.segmentIndex
                currentSegment = ArrayList<Offset>().apply { add(offset) }
            }
        }
        if (currentSegment.isNotEmpty()) {
            groupedSegments.add(currentSegment)
        }
        return groupedSegments
    }
}

@Composable
fun RouteMapCanvas(
    points: List<RoutePoint>,
    modifier: Modifier = Modifier,
    currentLocation: LatLon? = null,
    interactive: Boolean = true,
    showGrid: Boolean = true,
    emptyStateText: String = "Waiting for GPS signal...",
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    val colorScheme = MaterialTheme.colorScheme
    val surfaceBg = colorScheme.surfaceContainerLow
    val gridColor = colorScheme.outlineVariant.copy(alpha = 0.35f)
    val routeCasingColor = colorScheme.surface
    val routeColor = colorScheme.primary
    val startMarkerColor = Color(0xFF1B9E5A)
    val currentMarkerColor = colorScheme.tertiary
    val currentHaloColor = colorScheme.primary.copy(alpha = 0.22f)

    val hasAnyCoord = points.any { GeoMath.isValidCoordinate(it) } ||
        (currentLocation != null && GeoMath.isValidCoordinate(currentLocation))

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(surfaceBg)
            .testTag("route_map_canvas")
            .then(
                if (interactive) {
                    Modifier.pointerInput(Unit) {
                        detectTransformGestures { _, pan, gestureZoom, _ ->
                            if (gestureZoom.isFinite() && gestureZoom > 0f) {
                                zoom = (zoom * gestureZoom).coerceIn(0.8f, 8f)
                            }
                            if (pan.x.isFinite() && pan.y.isFinite()) {
                                panOffset = Offset(
                                    x = (panOffset.x + pan.x).coerceIn(-size.width.toFloat(), size.width.toFloat()),
                                    y = (panOffset.y + pan.y).coerceIn(-size.height.toFloat(), size.height.toFloat()),
                                )
                            }
                        }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (showGrid) {
                val step = max(36f, size.minDimension / 6f)
                var x = step
                while (x < size.width) {
                    drawLine(
                        color = gridColor,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1f,
                    )
                    x += step
                }
                var y = step
                while (y < size.height) {
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1f,
                    )
                    y += step
                }
            }

            val projected = RouteMapProjection.project(
                points = points,
                currentLocation = currentLocation,
                widthPx = size.width,
                heightPx = size.height,
                zoom = zoom,
                panOffset = panOffset,
            )

            val segmentPaths = projected.segments.mapNotNull { segmentOffsets ->
                if (segmentOffsets.size >= 2) {
                    Path().apply {
                        val first = segmentOffsets.first()
                        moveTo(first.x, first.y)
                        for (i in 1 until segmentOffsets.size) {
                            val pt = segmentOffsets[i]
                            lineTo(pt.x, pt.y)
                        }
                    }
                } else {
                    null
                }
            }
            for (path in segmentPaths) {
                drawPath(
                    path = path,
                    color = routeCasingColor,
                    style = Stroke(
                        width = 14f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
            for (path in segmentPaths) {
                drawPath(
                    path = path,
                    color = routeColor,
                    style = Stroke(
                        width = 8f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
            for (segmentOffsets in projected.segments) {
                if (segmentOffsets.size == 1) {
                    val pt = segmentOffsets.first()
                    drawCircle(
                        color = routeCasingColor,
                        radius = 7f,
                        center = pt,
                    )
                    drawCircle(
                        color = routeColor,
                        radius = 4f,
                        center = pt,
                    )
                }
            }

            projected.startOffset?.let { start ->
                drawCircle(
                    color = routeCasingColor,
                    radius = 12f,
                    center = start,
                )
                drawCircle(
                    color = startMarkerColor,
                    radius = 8f,
                    center = start,
                )
            }

            projected.currentOffset?.let { current ->
                drawCircle(
                    color = currentHaloColor,
                    radius = 22f,
                    center = current,
                )
                drawCircle(
                    color = routeCasingColor,
                    radius = 12f,
                    center = current,
                )
                drawCircle(
                    color = currentMarkerColor,
                    radius = 8f,
                    center = current,
                )
            }
        }

        if (!hasAnyCoord) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colorScheme.surface.copy(alpha = 0.9f),
                ) {
                    Text(
                        text = emptyStateText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }

        if (interactive && (zoom != 1f || panOffset != Offset.Zero)) {
            FilledTonalIconButton(
                onClick = {
                    zoom = 1f
                    panOffset = Offset.Zero
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .testTag("route_map_recenter_btn"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MyLocation,
                    contentDescription = "Recenter route",
                )
            }
        }
    }
}

@Composable
fun RouteThumbnailCanvas(
    points: List<RoutePoint>,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val bgColor = colorScheme.surfaceContainerHigh
    val strokeColor = colorScheme.primary
    val startColor = Color(0xFF1B9E5A)
    val endColor = colorScheme.tertiary
    val hasValidCoords = points.any { GeoMath.isValidCoordinate(it) }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .testTag("route_thumbnail_canvas"),
        contentAlignment = Alignment.Center,
    ) {
        if (hasValidCoords) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val projected = RouteMapProjection.project(
                    points = points,
                    currentLocation = null,
                    widthPx = size.width,
                    heightPx = size.height,
                    paddingFraction = 0.16f,
                )
                for (seg in projected.segments) {
                    if (seg.size >= 2) {
                        val path = Path().apply {
                            moveTo(seg.first().x, seg.first().y)
                            for (i in 1 until seg.size) {
                                lineTo(seg[i].x, seg[i].y)
                            }
                        }
                        drawPath(
                            path = path,
                            color = strokeColor,
                            style = Stroke(
                                width = 5f,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    } else if (seg.size == 1) {
                        drawCircle(
                            color = strokeColor,
                            radius = 4f,
                            center = seg.first(),
                        )
                    }
                }
                projected.startOffset?.let {
                    drawCircle(color = startColor, radius = 4.5f, center = it)
                }
                projected.currentOffset?.let {
                    drawCircle(color = endColor, radius = 4.5f, center = it)
                }
            }
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.DirectionsRun,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            )
        }
    }
}

@Composable
fun PaceColoredRouteMapCanvas(
    paceSegments: List<PaceColoredSegment>,
    fallbackPoints: List<RoutePoint>,
    highlightedPoints: List<RoutePoint>,
    modifier: Modifier = Modifier,
    scrubLocation: LatLon? = null,
    emptyStateText: String = "No GPS route recorded",
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    val colorScheme = MaterialTheme.colorScheme
    val surfaceBg = colorScheme.surfaceContainerLow
    val gridColor = colorScheme.outlineVariant.copy(alpha = 0.35f)
    val routeCasingColor = colorScheme.surface
    val fallbackStrokeColor = colorScheme.primary
    val highlightHaloColor = Color(0xFFFFD600)
    val startMarkerColor = Color(0xFF1B9E5A)
    val endMarkerColor = colorScheme.error
    val scrubMarkerColor = colorScheme.onSurface

    val hasAnyCoord = paceSegments.isNotEmpty() || fallbackPoints.any { GeoMath.isValidCoordinate(it) }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(surfaceBg)
            .testTag("pace_route_map_canvas")
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    if (gestureZoom.isFinite() && gestureZoom > 0f) {
                        zoom = (zoom * gestureZoom).coerceIn(0.8f, 8f)
                    }
                    if (pan.x.isFinite() && pan.y.isFinite()) {
                        panOffset = Offset(
                            x = (panOffset.x + pan.x).coerceIn(-size.width.toFloat(), size.width.toFloat()),
                            y = (panOffset.y + pan.y).coerceIn(-size.height.toFloat(), size.height.toFloat()),
                        )
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val step = max(36f, size.minDimension / 6f)
            var x = step
            while (x < size.width) {
                drawLine(
                    color = gridColor,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1f,
                )
                x += step
            }
            var y = step
            while (y < size.height) {
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f,
                )
                y += step
            }

            val projected = RouteMapProjection.projectPaceSegments(
                paceSegments = paceSegments,
                fallbackPoints = fallbackPoints,
                highlightedPoints = highlightedPoints,
                scrubLocation = scrubLocation,
                widthPx = size.width,
                heightPx = size.height,
                zoom = zoom,
                panOffset = panOffset,
            )

            // Draw casing under route segments or fallback segments
            if (projected.paceSegments.isNotEmpty()) {
                for (seg in projected.paceSegments) {
                    drawLine(
                        color = routeCasingColor,
                        start = seg.start,
                        end = seg.end,
                        strokeWidth = 14f,
                        cap = StrokeCap.Round,
                    )
                }
                for (seg in projected.paceSegments) {
                    drawLine(
                        color = paceZoneColor(seg.paceZone),
                        start = seg.start,
                        end = seg.end,
                        strokeWidth = 8f,
                        cap = StrokeCap.Round,
                    )
                }
            } else {
                for (segOffsets in projected.fallbackRouteSegments) {
                    if (segOffsets.size >= 2) {
                        val path = Path().apply {
                            moveTo(segOffsets.first().x, segOffsets.first().y)
                            for (i in 1 until segOffsets.size) {
                                lineTo(segOffsets[i].x, segOffsets[i].y)
                            }
                        }
                        drawPath(
                            path = path,
                            color = routeCasingColor,
                            style = Stroke(width = 14f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                        drawPath(
                            path = path,
                            color = fallbackStrokeColor,
                            style = Stroke(width = 8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    } else if (segOffsets.size == 1) {
                        drawCircle(color = routeCasingColor, radius = 7f, center = segOffsets.first())
                        drawCircle(color = fallbackStrokeColor, radius = 4f, center = segOffsets.first())
                    }
                }
            }

            // PR highlight overlay
            for (highlightSeg in projected.highlightPaths) {
                if (highlightSeg.size >= 2) {
                    val path = Path().apply {
                        moveTo(highlightSeg.first().x, highlightSeg.first().y)
                        for (i in 1 until highlightSeg.size) {
                            lineTo(highlightSeg[i].x, highlightSeg[i].y)
                        }
                    }
                    drawPath(
                        path = path,
                        color = highlightHaloColor.copy(alpha = 0.45f),
                        style = Stroke(width = 22f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawPath(
                        path = path,
                        color = highlightHaloColor,
                        style = Stroke(width = 10f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }

            projected.startOffset?.let { start ->
                drawCircle(color = routeCasingColor, radius = 12f, center = start)
                drawCircle(color = startMarkerColor, radius = 8f, center = start)
            }

            projected.endOffset?.let { end ->
                drawCircle(color = routeCasingColor, radius = 12f, center = end)
                drawCircle(color = endMarkerColor, radius = 8f, center = end)
            }

            projected.scrubOffset?.let { scrub ->
                drawCircle(color = colorScheme.primary.copy(alpha = 0.28f), radius = 20f, center = scrub)
                drawCircle(color = routeCasingColor, radius = 11f, center = scrub)
                drawCircle(color = scrubMarkerColor, radius = 7f, center = scrub)
            }
        }

        if (!hasAnyCoord) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colorScheme.surface.copy(alpha = 0.9f),
                ) {
                    Text(
                        text = emptyStateText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }

        if (zoom != 1f || panOffset != Offset.Zero) {
            FilledTonalIconButton(
                onClick = {
                    zoom = 1f
                    panOffset = Offset.Zero
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .testTag("pace_route_map_recenter_btn"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MyLocation,
                    contentDescription = "Recenter route",
                )
            }
        }
    }
}
