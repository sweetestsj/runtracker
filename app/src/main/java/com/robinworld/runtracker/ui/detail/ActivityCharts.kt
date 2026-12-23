package com.robinworld.runtracker.ui.detail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.domain.metrics.ActivityChartSeries
import com.robinworld.runtracker.domain.metrics.ChartSamplePoint
import com.robinworld.runtracker.domain.metrics.IntervalSplit
import com.robinworld.runtracker.domain.metrics.PaceZoneBreakdownRow
import com.robinworld.runtracker.domain.metrics.ScrubSample
import com.robinworld.runtracker.domain.metrics.SplitDisplayRow
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.ui.components.IntervalSplitsTableContent
import com.robinworld.runtracker.ui.components.paceZoneColor

@Composable
fun ActivityChartsSection(
    chartSeries: ActivityChartSeries,
    unit: DistanceUnit,
    scrubFraction: Float?,
    scrubSample: ScrubSample?,
    onScrubFractionChanged: (Float?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (scrubSample != null) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("detail_chart_scrub_readout"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "At ${UnitFormatter.formatDistanceWithUnit(scrubSample.distanceMeters, unit)}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        val elevLabel = UnitFormatter.formatAltitude(scrubSample.elevationMeters, unit)
                        val paceLabel = UnitFormatter.formatPaceWithUnit(scrubSample.paceSecPerKm, unit)
                        Text(
                            text = "Elev $elevLabel • Pace $paceLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    TextButton(
                        onClick = { onScrubFractionChanged(null) },
                        modifier = Modifier.testTag("detail_chart_scrub_clear_btn"),
                    ) {
                        Text("Clear")
                    }
                }
            }
        }

        ScrubbableMetricChartCard(
            title = "Elevation Profile",
            samples = chartSeries.elevationSamples,
            minLabel = UnitFormatter.formatAltitude(chartSeries.minElevationMeters, unit),
            maxLabel = UnitFormatter.formatAltitude(chartSeries.maxElevationMeters, unit),
            lineColor = Color(0xFF1B9E5A),
            invertY = false,
            scrubFraction = scrubFraction,
            scrubValue = scrubSample?.elevationMeters,
            emptyText = "No elevation data available",
            testTag = "detail_elevation_chart",
            onScrub = onScrubFractionChanged,
        )

        ScrubbableMetricChartCard(
            title = "Pace Profile",
            samples = chartSeries.paceSamples,
            minLabel = UnitFormatter.formatPaceWithUnit(chartSeries.maxPaceSecPerKm, unit),
            maxLabel = UnitFormatter.formatPaceWithUnit(chartSeries.minPaceSecPerKm, unit),
            lineColor = MaterialTheme.colorScheme.primary,
            invertY = true,
            scrubFraction = scrubFraction,
            scrubValue = scrubSample?.paceSecPerKm,
            emptyText = "No pace data available",
            testTag = "detail_pace_chart",
            onScrub = onScrubFractionChanged,
        )
    }
}

@Composable
private fun ScrubbableMetricChartCard(
    title: String,
    samples: List<ChartSamplePoint>,
    minLabel: String,
    maxLabel: String,
    lineColor: Color,
    invertY: Boolean,
    scrubFraction: Float?,
    scrubValue: Double?,
    emptyText: String,
    testTag: String,
    onScrub: (Float?) -> Unit,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val cursorColor = MaterialTheme.colorScheme.onSurface
    val cursorHalo = MaterialTheme.colorScheme.surface

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (samples.size >= 2) {
                    Text(
                        text = "$minLabel – $maxLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (samples.size < 2) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .testTag(testTag),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = emptyText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                val rawMin = samples.minOf { it.value }
                val rawMax = samples.maxOf { it.value }
                val valueSpan = (rawMax - rawMin).let { if (it > 1e-6) it else 1.0 }
                val paddedMin = if (rawMax - rawMin <= 1e-6) rawMin - 1.0 else rawMin - valueSpan * 0.08
                val paddedMax = if (rawMax - rawMin <= 1e-6) rawMax + 1.0 else rawMax + valueSpan * 0.08
                val paddedSpan = (paddedMax - paddedMin).coerceAtLeast(1e-6)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .testTag(testTag)
                        .pointerInput(samples) {
                            detectTapGestures { offset ->
                                if (size.width > 0 && offset.x.isFinite()) {
                                    onScrub((offset.x / size.width.toFloat()).coerceIn(0f, 1f))
                                }
                            }
                        }
                        .pointerInput(samples) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    if (size.width > 0 && offset.x.isFinite()) {
                                        onScrub((offset.x / size.width.toFloat()).coerceIn(0f, 1f))
                                    }
                                },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    val x = change.position.x
                                    if (size.width > 0 && x.isFinite()) {
                                        onScrub((x / size.width.toFloat()).coerceIn(0f, 1f))
                                    }
                                },
                            )
                        },
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                    ) {
                        val w = size.width
                        val h = size.height
                        if (w <= 1f || h <= 1f) return@Canvas

                        for (step in 1..2) {
                            val y = h * (step / 3f)
                            drawLine(
                                color = gridColor,
                                start = Offset(0f, y),
                                end = Offset(w, y),
                                strokeWidth = 1f,
                            )
                        }

                        fun mapY(v: Double): Float {
                            val norm = ((v - paddedMin) / paddedSpan).toFloat().coerceIn(0f, 1f)
                            return if (invertY) {
                                norm * h
                            } else {
                                (1f - norm) * h
                            }
                        }

                        val offsets = samples.map { pt ->
                            Offset(
                                x = pt.fraction.coerceIn(0f, 1f) * w,
                                y = mapY(pt.value),
                            )
                        }

                        val linePath = Path().apply {
                            moveTo(offsets.first().x, offsets.first().y)
                            for (i in 1 until offsets.size) {
                                lineTo(offsets[i].x, offsets[i].y)
                            }
                        }
                        val fillPath = Path().apply {
                            addPath(linePath)
                            lineTo(offsets.last().x, h)
                            lineTo(offsets.first().x, h)
                            close()
                        }

                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    lineColor.copy(alpha = 0.28f),
                                    lineColor.copy(alpha = 0.02f),
                                ),
                            ),
                        )
                        drawPath(
                            path = linePath,
                            color = lineColor,
                            style = Stroke(
                                width = 4.5f,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )

                        if (scrubFraction != null && scrubFraction.isFinite()) {
                            val cursorX = scrubFraction.coerceIn(0f, 1f) * w
                            drawLine(
                                color = cursorColor.copy(alpha = 0.7f),
                                start = Offset(cursorX, 0f),
                                end = Offset(cursorX, h),
                                strokeWidth = 2.5f,
                            )
                            if (scrubValue != null && scrubValue.isFinite()) {
                                val cursorY = mapY(scrubValue)
                                drawCircle(
                                    color = cursorHalo,
                                    radius = 9f,
                                    center = Offset(cursorX, cursorY),
                                )
                                drawCircle(
                                    color = lineColor,
                                    radius = 6f,
                                    center = Offset(cursorX, cursorY),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SplitsTableCard(
    splits: List<SplitDisplayRow>,
    unit: DistanceUnit,
    modifier: Modifier = Modifier,
    splits500m: List<IntervalSplit> = emptyList(),
) {
    var show500m by rememberSaveable(splits500m.isNotEmpty()) {
        mutableStateOf(splits500m.isNotEmpty())
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("detail_splits_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (show500m) {
                        "Splits (500m)"
                    } else {
                        "Splits (${UnitFormatter.unitLabel(unit)})"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("detail_splits_toggle"),
                ) {
                    Row(
                        modifier = Modifier
                            .padding(2.dp)
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SplitsSegmentOption(
                            label = "500m",
                            selected = show500m,
                            onClick = { show500m = true },
                            testTag = "detail_splits_toggle_500m",
                        )
                        SplitsSegmentOption(
                            label = if (unit == DistanceUnit.KM) "1 km" else "1 mi",
                            selected = !show500m,
                            onClick = { show500m = false },
                            testTag = "detail_splits_toggle_unit",
                        )
                    }
                }
            }

            if (show500m) {
                IntervalSplitsTableContent(
                    splits = splits500m,
                    unit = unit,
                )
            } else if (splits.isEmpty()) {
                Text(
                    text = "No split data available for this run.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("detail_splits_empty"),
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "#",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(26.dp),
                    )
                    Text(
                        text = "Dist",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(0.9f),
                    )
                    Text(
                        text = "Pace",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1.3f),
                    )
                    Text(
                        text = "Elev",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "GAP",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(52.dp),
                    )
                }
                HorizontalDivider()

                splits.forEach { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .testTag("detail_split_row_${row.splitNumber}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = row.splitNumber.toString(),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.width(26.dp),
                        )
                        Text(
                            text = UnitFormatter.formatSplitDistance(row.distanceMeters, unit),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(0.9f),
                        )
                        Column(
                            modifier = Modifier
                                .weight(1.3f)
                                .padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = UnitFormatter.formatPaceWithUnit(row.paceSecPerKm, unit),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(row.paceRatioToFastest.coerceIn(0f, 1f))
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                            }
                        }
                        Text(
                            text = UnitFormatter.formatElevationGainLoss(
                                row.elevationGainMeters,
                                row.elevationLossMeters,
                                unit,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = UnitFormatter.formatPace(row.avgGradeAdjustedPaceSecPerKm, unit),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(52.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PaceZoneBreakdownCard(
    zones: List<PaceZoneBreakdownRow>,
    modifier: Modifier = Modifier,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("detail_pace_zones_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Pace Zones",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            zones.forEach { row ->
                val zoneColor = paceZoneColor(row.zone)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("detail_pace_zone_${row.zone.zoneNumber}"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(zoneColor),
                            )
                            Text(
                                text = "Z${row.zone.zoneNumber} ${row.zone.label}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Text(
                            text = "${UnitFormatter.formatDurationClock(row.durationMs)} • ${row.percentage}%",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("detail_pace_zone_pct_${row.zone.zoneNumber}"),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        if (row.fraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(row.fraction.coerceIn(0f, 1f))
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(zoneColor),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SplitsSegmentOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            Color.Transparent
        },
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .testTag(testTag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}
