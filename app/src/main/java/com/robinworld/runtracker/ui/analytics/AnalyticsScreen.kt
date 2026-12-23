package com.robinworld.runtracker.ui.analytics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.robinworld.runtracker.data.db.PersonalRecordDistance
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.analytics.FormStatus
import com.robinworld.runtracker.domain.analytics.PmcRange
import com.robinworld.runtracker.domain.analytics.PmcSummary
import com.robinworld.runtracker.domain.analytics.PrWallItem
import com.robinworld.runtracker.domain.analytics.TrainingLoadSnapshot
import com.robinworld.runtracker.domain.analytics.WeeklyPaceZoneBucket
import com.robinworld.runtracker.domain.metrics.PaceZone
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.domain.training.PmcDayPoint
import com.robinworld.runtracker.ui.components.paceZoneColor
import com.robinworld.runtracker.ui.navigation.TopLevelDestination
import kotlin.math.roundToLong

data class AnalyticsCallbacks(
    val onPmcRangeSelected: (PmcRange) -> Unit = {},
    val onOpenPrHistory: (PersonalRecordDistance) -> Unit = {},
    val onClosePrHistory: () -> Unit = {},
    val onRunClick: (Long) -> Unit = {},
)

@Composable
fun AnalyticsRoute(
    onRunClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AnalyticsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    AnalyticsScreen(
        uiState = uiState,
        callbacks = AnalyticsCallbacks(
            onPmcRangeSelected = viewModel::onPmcRangeSelected,
            onOpenPrHistory = viewModel::onOpenPrHistory,
            onClosePrHistory = viewModel::onClosePrHistory,
            onRunClick = onRunClick,
        ),
        modifier = modifier,
    )
}

@Composable
fun AnalyticsScreen(
    uiState: AnalyticsUiState,
    callbacks: AnalyticsCallbacks,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag(TopLevelDestination.ANALYTICS.screenTestTag),
    ) {
        when (val settingsState = uiState.settingsState) {
            UserSettingsLoadState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("analytics_loading"),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            is UserSettingsLoadState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                        .testTag("analytics_settings_error"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Unable to load unit and threshold settings.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            is UserSettingsLoadState.Ready -> {
                val snapshot = uiState.snapshot
                if (snapshot == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("analytics_loading"),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    AnalyticsContent(
                        snapshot = snapshot,
                        unit = settingsState.settings.distanceUnit,
                        selectedRange = uiState.selectedPmcRange,
                        callbacks = callbacks,
                    )
                }
            }
        }
    }

    val historyItem = uiState.selectedHistoryItem
    val activeUnit = uiState.activeUnit
    if (historyItem != null && activeUnit != null) {
        PrHistoryDialog(
            item = historyItem,
            unit = activeUnit,
            onDismiss = callbacks.onClosePrHistory,
            onSelectRun = { runId ->
                callbacks.onClosePrHistory()
                callbacks.onRunClick(runId)
            },
        )
    }
}

@Composable
private fun AnalyticsContent(
    snapshot: TrainingLoadSnapshot,
    unit: DistanceUnit,
    selectedRange: PmcRange,
    callbacks: AnalyticsCallbacks,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("analytics_content"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "Analytics",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )

        PersonalRecordsWallSection(
            prWall = snapshot.prWall,
            unit = unit,
            onRunClick = callbacks.onRunClick,
            onOpenPrHistory = callbacks.onOpenPrHistory,
        )

        TrainingLoadPmcCard(
            selectedRange = selectedRange,
            pmcPoints = snapshot.pmcPoints,
            pmcSummary = snapshot.pmcSummary,
            onRangeSelected = callbacks.onPmcRangeSelected,
        )

        WeeklyPaceZonesCard(
            buckets = snapshot.weeklyPaceZones,
        )
    }
}

@Composable
private fun TrainingLoadPmcCard(
    selectedRange: PmcRange,
    pmcPoints: List<PmcDayPoint>,
    pmcSummary: PmcSummary,
    onRangeSelected: (PmcRange) -> Unit,
) {
    val ctlColor = Color(0xFF2B6CB0)
    val atlColor = Color(0xFFE0533C)
    val tsbColor = Color(0xFF1B9E5A)
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    val badgeColor = when (pmcSummary.formStatus) {
        FormStatus.FRESH -> MaterialTheme.colorScheme.primaryContainer
        FormStatus.OPTIMAL -> MaterialTheme.colorScheme.secondaryContainer
        FormStatus.PRODUCTIVE -> MaterialTheme.colorScheme.tertiaryContainer
        FormStatus.FATIGUED -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
        FormStatus.OVERREACHING -> MaterialTheme.colorScheme.errorContainer
        FormStatus.NO_DATA -> MaterialTheme.colorScheme.surfaceVariant
    }
    val badgeTextColor = when (pmcSummary.formStatus) {
        FormStatus.FRESH -> MaterialTheme.colorScheme.onPrimaryContainer
        FormStatus.OPTIMAL -> MaterialTheme.colorScheme.onSecondaryContainer
        FormStatus.PRODUCTIVE -> MaterialTheme.colorScheme.onTertiaryContainer
        FormStatus.FATIGUED, FormStatus.OVERREACHING -> MaterialTheme.colorScheme.onErrorContainer
        FormStatus.NO_DATA -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("analytics_pmc_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Training Load (PMC)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Surface(
                    color = badgeColor,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.testTag("analytics_pmc_status"),
                ) {
                    Text(
                        text = pmcSummary.formStatus.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeTextColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PmcRange.entries.forEach { range ->
                    FilterChip(
                        selected = selectedRange == range,
                        onClick = { onRangeSelected(range) },
                        label = { Text(range.label) },
                        modifier = Modifier.testTag("analytics_pmc_range_${range.name}"),
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                PmcMetricCell(
                    label = "Fitness (CTL)",
                    value = if (pmcSummary.hasData) "${pmcSummary.ctl.roundToLong()}" else "--",
                    color = ctlColor,
                    testTag = "analytics_pmc_ctl",
                    modifier = Modifier.weight(1f),
                )
                PmcMetricCell(
                    label = "Fatigue (ATL)",
                    value = if (pmcSummary.hasData) "${pmcSummary.atl.roundToLong()}" else "--",
                    color = atlColor,
                    testTag = "analytics_pmc_atl",
                    modifier = Modifier.weight(1f),
                )
                PmcMetricCell(
                    label = "Form (TSB)",
                    value = if (pmcSummary.hasData) {
                        val r = pmcSummary.tsb.roundToLong()
                        if (r > 0L) "+$r" else r.toString()
                    } else {
                        "--"
                    },
                    color = tsbColor,
                    testTag = "analytics_pmc_tsb",
                    modifier = Modifier.weight(1f),
                )
            }

            if (!pmcSummary.hasData || pmcPoints.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .testTag("analytics_pmc_chart"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Log runs to chart Fitness, Fatigue, and Form.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 8.dp, vertical = 10.dp)
                        .testTag("analytics_pmc_chart"),
                ) {
                    val w = size.width
                    val h = size.height
                    if (w <= 1f || h <= 1f) return@Canvas

                    var minVal = 0.0
                    var maxVal = 0.0
                    for (pt in pmcPoints) {
                        minVal = minOf(minVal, pt.ctl, pt.atl, pt.tsb)
                        maxVal = maxOf(maxVal, pt.ctl, pt.atl, pt.tsb)
                    }
                    val span = (maxVal - minVal).coerceAtLeast(10.0)
                    val paddedMin = minVal - span * 0.08
                    val paddedMax = maxVal + span * 0.08
                    val totalSpan = (paddedMax - paddedMin).coerceAtLeast(1.0)

                    fun mapY(v: Double): Float {
                        val norm = ((v - paddedMin) / totalSpan).toFloat().coerceIn(0f, 1f)
                        return (1f - norm) * h
                    }

                    // Zero reference line
                    val zeroY = mapY(0.0)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, zeroY),
                        end = Offset(w, zeroY),
                        strokeWidth = 2f,
                    )

                    if (pmcPoints.size == 1) {
                        val cx = w / 2f
                        val pt = pmcPoints.first()
                        drawCircle(color = ctlColor, radius = 5f, center = Offset(cx, mapY(pt.ctl)))
                        drawCircle(color = atlColor, radius = 5f, center = Offset(cx, mapY(pt.atl)))
                        drawCircle(color = tsbColor, radius = 5f, center = Offset(cx, mapY(pt.tsb)))
                        return@Canvas
                    }

                    val ctlPath = Path()
                    val atlPath = Path()
                    val tsbPath = Path()

                    pmcPoints.forEachIndexed { idx, pt ->
                        val x = (idx.toFloat() / pmcPoints.lastIndex) * w
                        val ctlY = mapY(pt.ctl)
                        val atlY = mapY(pt.atl)
                        val tsbY = mapY(pt.tsb)
                        if (idx == 0) {
                            ctlPath.moveTo(x, ctlY)
                            atlPath.moveTo(x, atlY)
                            tsbPath.moveTo(x, tsbY)
                        } else {
                            ctlPath.lineTo(x, ctlY)
                            atlPath.lineTo(x, atlY)
                            tsbPath.lineTo(x, tsbY)
                        }
                    }

                    drawPath(
                        path = ctlPath,
                        color = ctlColor,
                        style = Stroke(width = 4.5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawPath(
                        path = atlPath,
                        color = atlColor,
                        style = Stroke(width = 4.5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawPath(
                        path = tsbPath,
                        color = tsbColor,
                        style = Stroke(
                            width = 3.5f,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f),
                        ),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    ChartLegendItem("CTL Fitness", ctlColor)
                    ChartLegendItem("ATL Fatigue", atlColor)
                    ChartLegendItem("TSB Form", tsbColor)
                }
            }
        }
    }
}

@Composable
private fun PmcMetricCell(
    label: String,
    value: String,
    color: Color,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = color,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun ChartLegendItem(
    label: String,
    color: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeeklyPaceZonesCard(
    buckets: List<WeeklyPaceZoneBucket>,
) {
    val emptyBarColor = MaterialTheme.colorScheme.surfaceVariant
    val hasAnyTime = buckets.any { it.totalMovingMs > 0L }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("analytics_pace_zones_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Weekly Pace Zones",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Last 8 weeks",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!hasAnyTime) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .testTag("analytics_pace_zones_chart"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Complete runs in the last 8 weeks to view pace zones.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 8.dp, vertical = 10.dp)
                        .testTag("analytics_pace_zones_chart"),
                ) {
                    val w = size.width
                    val h = size.height
                    if (w <= 1f || h <= 1f || buckets.isEmpty()) return@Canvas

                    val slotWidth = w / buckets.size
                    val barWidth = (slotWidth * 0.58f).coerceAtLeast(6f)

                    buckets.forEachIndexed { idx, bucket ->
                        val left = idx * slotWidth + (slotWidth - barWidth) / 2f
                        if (bucket.totalMovingMs <= 0L) {
                            drawRect(
                                color = emptyBarColor,
                                topLeft = Offset(left, h - 4f),
                                size = Size(barWidth, 4f),
                            )
                        } else {
                            var bottomY = h
                            for (slice in bucket.slices) {
                                val segHeight = (slice.fraction.coerceIn(0f, 1f) * h)
                                if (segHeight <= 0.5f) continue
                                val topY = (bottomY - segHeight).coerceAtLeast(0f)
                                drawRect(
                                    color = paceZoneColor(slice.zone),
                                    topLeft = Offset(left, topY),
                                    size = Size(barWidth, bottomY - topY),
                                )
                                bottomY = topY
                            }
                        }
                    }
                }

                if (buckets.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        buckets.forEachIndexed { idx, bucket ->
                            if (idx % 2 == 0 || idx == buckets.lastIndex) {
                                Text(
                                    text = bucket.weekLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("analytics_pace_zones_legend"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PaceZone.entries.forEach { zone ->
                        ChartLegendItem("Z${zone.zoneNumber} ${zone.label}", paceZoneColor(zone))
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonalRecordsWallSection(
    prWall: List<PrWallItem>,
    unit: DistanceUnit,
    onRunClick: (Long) -> Unit,
    onOpenPrHistory: (PersonalRecordDistance) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("analytics_pr_wall_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Personal Records Wall",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        prWall.forEach { item ->
            val best = item.currentBest
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("analytics_pr_card_${item.distance.key}")
                    .then(
                        if (best != null) {
                            Modifier.clickable { onRunClick(best.runId) }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        color = if (best != null) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.EmojiEvents,
                                contentDescription = null,
                                tint = if (best != null) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = item.displayLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (best != null) {
                            Text(
                                text = "${UnitFormatter.formatDurationClock(best.durationMs)} • " +
                                    UnitFormatter.formatPaceWithUnit(best.avgPaceSecPerKm, unit),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = UnitFormatter.formatRunDate(best.achievedAtMs) +
                                    if (best.runTitle.isNotBlank()) " • ${best.runTitle}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                text = "Not yet achieved",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("analytics_pr_empty_${item.distance.key}"),
                            )
                        }
                    }

                    if (item.history.isNotEmpty()) {
                        TextButton(
                            onClick = { onOpenPrHistory(item.distance) },
                            modifier = Modifier.testTag("analytics_pr_history_btn_${item.distance.key}"),
                        ) {
                            Text("History (${item.history.size})")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrHistoryDialog(
    item: PrWallItem,
    unit: DistanceUnit,
    onDismiss: () -> Unit,
    onSelectRun: (Long) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("analytics_pr_history_dialog"),
        title = { Text("${item.displayLabel} PR History") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item.history.forEachIndexed { idx, entry ->
                    if (idx > 0) HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectRun(entry.runId) }
                            .padding(vertical = 6.dp)
                            .testTag("analytics_pr_history_row_${entry.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = UnitFormatter.formatDurationClock(entry.durationMs),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = UnitFormatter.formatPaceWithUnit(entry.avgPaceSecPerKm, unit),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (entry.isCurrentBest) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = MaterialTheme.shapes.small,
                                    ) {
                                        Text(
                                            text = "Best",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = UnitFormatter.formatRunDate(entry.achievedAtMs) +
                                    if (entry.runTitle.isNotBlank()) " • ${entry.runTitle}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = "Open run",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("analytics_pr_history_close_btn"),
            ) {
                Text("Close")
            }
        },
    )
}
