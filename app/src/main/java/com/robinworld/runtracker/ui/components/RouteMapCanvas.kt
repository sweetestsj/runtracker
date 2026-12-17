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
import kotlin.math.cos
import kotlin.math.max

data class ProjectedRouteGeometry(
    val polylineOffsets: List<Offset>,
    val startOffset: Offset?,
    val currentOffset: Offset?,
)

object RouteMapProjection {
    fun project(
        points: List<LatLon>,
        currentLocation: LatLon?,
        widthPx: Float,
        heightPx: Float,
        paddingFraction: Float = 0.14f,
        zoom: Float = 1f,
        panOffset: Offset = Offset.Zero,
    ): ProjectedRouteGeometry {
        if (widthPx <= 1f || heightPx <= 1f) {
            return ProjectedRouteGeometry(emptyList(), null, null)
        }

        val validRoute = points.filter { GeoMath.isValidCoordinate(it) }
        val validCurrent = currentLocation?.takeIf { GeoMath.isValidCoordinate(it) }

        val allCoords = ArrayList<LatLon>(validRoute.size + 1)
        allCoords.addAll(validRoute)
        if (validCurrent != null) {
            allCoords.add(validCurrent)
        }
        if (allCoords.isEmpty()) {
            return ProjectedRouteGeometry(emptyList(), null, null)
        }

        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        for (c in allCoords) {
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

        val safePadding = paddingFraction.coerceIn(0.02f, 0.35f)
        val usableWidth = widthPx * (1f - 2f * safePadding)
        val usableHeight = heightPx * (1f - 2f * safePadding)
        val safeZoom = if (zoom.isFinite()) zoom.coerceIn(0.5f, 12f) else 1f

        val scale = if (spanX <= 1e-8 && spanY <= 1e-8) {
            1.0
        } else {
            val scaleX = if (spanX > 1e-8) usableWidth / spanX else Double.POSITIVE_INFINITY
            val scaleY = if (spanY > 1e-8) usableHeight / spanY else Double.POSITIVE_INFINITY
            minOf(scaleX, scaleY)
        }

        val canvasCenterX = widthPx / 2f + panOffset.x
        val canvasCenterY = heightPx / 2f + panOffset.y

        fun toOffset(coord: LatLon): Offset {
            val dx = (coord.longitude - centerLon) * cosLat * scale * safeZoom
            val dy = (coord.latitude - centerLat) * scale * safeZoom
            val px = (canvasCenterX + dx).toFloat()
            val py = (canvasCenterY - dy).toFloat()
            return Offset(px, py)
        }

        val projectedRoute = validRoute.map(::toOffset)
        val startOffset = projectedRoute.firstOrNull()
        val endOrCurrentOffset = validCurrent?.let(::toOffset) ?: projectedRoute.lastOrNull()

        return ProjectedRouteGeometry(
            polylineOffsets = projectedRoute,
            startOffset = startOffset,
            currentOffset = endOrCurrentOffset,
        )
    }
}

@Composable
fun RouteMapCanvas(
    points: List<LatLon>,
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
                            val nextZoom = (zoom * gestureZoom).coerceIn(0.8f, 8f)
                            zoom = nextZoom
                            panOffset = Offset(
                                x = (panOffset.x + pan.x).coerceIn(-size.width.toFloat(), size.width.toFloat()),
                                y = (panOffset.y + pan.y).coerceIn(-size.height.toFloat(), size.height.toFloat()),
                            )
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

            if (projected.polylineOffsets.size >= 2) {
                val path = Path().apply {
                    val first = projected.polylineOffsets.first()
                    moveTo(first.x, first.y)
                    for (i in 1 until projected.polylineOffsets.size) {
                        val pt = projected.polylineOffsets[i]
                        lineTo(pt.x, pt.y)
                    }
                }
                drawPath(
                    path = path,
                    color = routeCasingColor,
                    style = Stroke(
                        width = 14f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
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
