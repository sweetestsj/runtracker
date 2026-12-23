package com.robinworld.runtracker.ui.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.analytics.DashboardAnalytics
import com.robinworld.runtracker.domain.analytics.DashboardSnapshot
import com.robinworld.runtracker.domain.analytics.FormStatus
import com.robinworld.runtracker.domain.analytics.HeatmapDay
import com.robinworld.runtracker.domain.analytics.PmcSummary
import com.robinworld.runtracker.domain.analytics.StreakSummary
import com.robinworld.runtracker.domain.analytics.VolumeBucket
import com.robinworld.runtracker.domain.analytics.VolumeRange
import com.robinworld.runtracker.domain.analytics.WeeklySummary
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.ui.components.RouteThumbnailCanvas
import com.robinworld.runtracker.ui.history.HistoryFilterControls
import com.robinworld.runtracker.ui.history.HistoryRunCard
import com.robinworld.runtracker.ui.history.HistoryScreenCallbacks
import com.robinworld.runtracker.ui.history.HistoryUiState
import com.robinworld.runtracker.ui.history.HistoryViewModel
import com.robinworld.runtracker.ui.navigation.TopLevelDestination
import kotlin.math.roundToLong

const val DEFAULT_VISIBLE_RECENT_RUNS = 5

data class DashboardCallbacks(
    val onVolumeRangeSelected: (VolumeRange) -> Unit = {},
    val onVolumeBucketSelected: (Int?) -> Unit = {},
    val onRunClick: (Long) -> Unit = {},
    val onOpenAnalytics: () -> Unit = {},
    val onOpenTrack: () -> Unit = {},
)

@Composable
fun DashboardRoute(
    onRunClick: (Long) -> Unit,
    onOpenAnalytics: () -> Unit,
    onOpenTrack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DashboardViewModel = hiltViewModel(),
    historyViewModel: HistoryViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val historyUiState by historyViewModel.uiState.collectAsStateWithLifecycle()
    DashboardScreen(
        uiState = uiState,
        callbacks = DashboardCallbacks(
            onVolumeRangeSelected = viewModel::onVolumeRangeSelected,
            onVolumeBucketSelected = viewModel::onVolumeBucketSelected,
            onRunClick = onRunClick,
            onOpenAnalytics = onOpenAnalytics,
            onOpenTrack = onOpenTrack,
        ),
        historyUiState = historyUiState,
        historyCallbacks = HistoryScreenCallbacks(
            onSearchQueryChanged = historyViewModel::onSearchQueryChanged,
            onRunTypeFilterToggled = historyViewModel::onRunTypeFilterToggled,
            onShoeFilterToggled = historyViewModel::onShoeFilterToggled,
            onOnlyWithPrsToggled = historyViewModel::onOnlyWithPrsToggled,
            onClearFilters = historyViewModel::onClearFilters,
        ),
        modifier = modifier,
    )
}

@Composable
fun DashboardScreen(
    uiState: DashboardUiState,
    callbacks: DashboardCallbacks,
    modifier: Modifier = Modifier,
    historyUiState: HistoryUiState? = null,
    historyCallbacks: HistoryScreenCallbacks = HistoryScreenCallbacks(),
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag(TopLevelDestination.RUNS.screenTestTag),
    ) {
        val settingsState = uiState.settingsState
        val historySettingsState = historyUiState?.settingsState
        when {
            settingsState is UserSettingsLoadState.Loading ||
                historySettingsState is UserSettingsLoadState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("dashboard_loading"),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            settingsState is UserSettingsLoadState.Error ||
                historySettingsState is UserSettingsLoadState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                        .testTag("dashboard_settings_error"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Unable to load unit and goal settings.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            settingsState is UserSettingsLoadState.Ready -> {
                val unit = settingsState.settings.distanceUnit
                val snapshot = uiState.snapshot
                val noCompletedRuns = !uiState.hasAnyCompletedRuns ||
                    (historyUiState != null && historyUiState.totalCompletedRunsCount == 0)
                if (snapshot == null || noCompletedRuns) {
                    DashboardEmptyState(
                        weeklyGoalMeters = settingsState.settings.weeklyDistanceGoalMeters,
                        unit = unit,
                        onStartRunClick = callbacks.onOpenTrack,
                    )
                } else {
                    DashboardContent(
                        snapshot = snapshot,
                        unit = unit,
                        selectedRange = uiState.selectedRange,
                        selectedBucketIndex = uiState.selectedVolumeBucketIndex,
                        recentRuns = uiState.recentRuns,
                        callbacks = callbacks,
                        historyUiState = historyUiState,
                        historyCallbacks = historyCallbacks,
                    )
                }
            }
        }
    }
}

@Composable
private fun DashboardEmptyState(
    weeklyGoalMeters: Double,
    unit: DistanceUnit,
    onStartRunClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("dashboard_empty_state"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Runs",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.DirectionsRun,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(48.dp),
                )
                Text(
                    text = "No completed runs yet",
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                )
                val goalText = if (weeklyGoalMeters.isFinite() && weeklyGoalMeters > 0.0) {
                    "Weekly goal: ${UnitFormatter.formatDistanceWithUnit(weeklyGoalMeters, unit)}"
                } else {
                    "Record your first run to track weekly mileage, streaks, and form."
                }
                Text(
                    text = goalText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = onStartRunClick,
                    modifier = Modifier.testTag("dashboard_start_run_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    Text("Start a Run")
                }
            }
        }
    }
}

@Composable
private fun DashboardContent(
    snapshot: DashboardSnapshot,
    unit: DistanceUnit,
    selectedRange: VolumeRange,
    selectedBucketIndex: Int?,
    recentRuns: List<DashboardRecentRunUiModel>,
    callbacks: DashboardCallbacks,
    historyUiState: HistoryUiState?,
    historyCallbacks: HistoryScreenCallbacks,
) {
    var isExpanded by rememberSaveable { mutableStateOf(false) }
    var showSearchFilters by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("dashboard_content"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "Runs",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )

        // 1. Recent Runs (5 visible by default + Show More / Show Less + collapsible Search & Filter)
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dashboard_recent_runs_section"),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Recent Runs",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (historyUiState != null) {
                    val hasActiveFilters = historyUiState.filterCriteria.hasActiveFilters
                    FilterChip(
                        selected = showSearchFilters || hasActiveFilters,
                        onClick = { showSearchFilters = !showSearchFilters },
                        label = {
                            Text(
                                text = "Search & Filter",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.FilterList,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        modifier = Modifier.testTag("runs_search_filter_toggle"),
                    )
                }
            }

            if (historyUiState != null) {
                if (showSearchFilters) {
                    HistoryFilterControls(
                        criteria = historyUiState.filterCriteria,
                        availableShoes = historyUiState.availableShoes,
                        callbacks = historyCallbacks,
                        horizontalPadding = 0.dp,
                        showClearButton = true,
                    )
                }

                val matchingRuns = historyUiState.runs
                if (matchingRuns.isEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("history_empty_no_matches"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "No matching runs",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Try clearing your search or filter chips.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            if (historyUiState.filterCriteria.hasActiveFilters) {
                                AssistChip(
                                    onClick = historyCallbacks.onClearFilters,
                                    label = { Text("Clear Filters") },
                                    modifier = Modifier.testTag("history_empty_clear_filters_btn"),
                                )
                            }
                        }
                    }
                } else {
                    val visibleRuns = if (isExpanded) {
                        matchingRuns
                    } else {
                        matchingRuns.take(DEFAULT_VISIBLE_RECENT_RUNS)
                    }
                    val hiddenCount = (matchingRuns.size - DEFAULT_VISIBLE_RECENT_RUNS).coerceAtLeast(0)

                    visibleRuns.forEach { run ->
                        HistoryRunCard(
                            run = run,
                            unit = unit,
                            onClick = { callbacks.onRunClick(run.id) },
                        )
                    }

                    if (hiddenCount > 0) {
                        OutlinedButton(
                            onClick = { isExpanded = !isExpanded },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("runs_show_more_btn"),
                        ) {
                            Icon(
                                imageVector = if (isExpanded) {
                                    Icons.Rounded.ExpandLess
                                } else {
                                    Icons.Rounded.ExpandMore
                                },
                                contentDescription = null,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                            Text(
                                text = if (isExpanded) {
                                    "Show Less"
                                } else {
                                    "Show More ($hiddenCount more)"
                                },
                            )
                        }
                    }
                }
            } else if (recentRuns.isNotEmpty()) {
                val visibleFallback = if (isExpanded) {
                    recentRuns
                } else {
                    recentRuns.take(DEFAULT_VISIBLE_RECENT_RUNS)
                }
                visibleFallback.forEach { run ->
                    RecentRunCard(
                        run = run,
                        unit = unit,
                        onClick = { callbacks.onRunClick(run.id) },
                    )
                }
            }
        }

        // 2. Activity Heatmap
        ActivityHeatmapCard(
            heatmapDays = snapshot.heatmapDays,
            totalRunCount = snapshot.totalRunCount,
        )

        // 3. This Week goal & streak
        WeeklyGoalProgressCard(
            weekly = snapshot.weeklySummary,
            streak = snapshot.streak,
            unit = unit,
        )

        // 4. Volume (4W / 12W / 1Y)
        VolumeBarChartCard(
            selectedRange = selectedRange,
            buckets = snapshot.volumeBuckets,
            selectedBucketIndex = selectedBucketIndex,
            unit = unit,
            onRangeSelected = callbacks.onVolumeRangeSelected,
            onBucketSelected = callbacks.onVolumeBucketSelected,
        )

        // 5. Fitness / Fatigue / Form (PMC) summary linking to Analytics tab
        PmcSummaryCard(
            pmc = snapshot.pmcSummary,
            onOpenAnalytics = callbacks.onOpenAnalytics,
        )
    }
}

@Composable
private fun WeeklyGoalProgressCard(
    weekly: WeeklySummary,
    streak: StreakSummary,
    unit: DistanceUnit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_weekly_goal_card"),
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
                    text = "This Week",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .semantics(mergeDescendants = true) {}
                        .testTag("dashboard_streak_badge"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocalFireDepartment,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "${streak.currentStreakDays}d streak • Best ${streak.longestStreakDays}d",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column {
                    Text(
                        text = UnitFormatter.formatDistanceWithUnit(weekly.weeklyDistanceMeters, unit),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("dashboard_weekly_distance"),
                    )
                    val goalSubtitle = if (weekly.weeklyGoalMeters > 0.0) {
                        "of ${UnitFormatter.formatDistanceWithUnit(weekly.weeklyGoalMeters, unit)} goal"
                    } else {
                        "No weekly goal set"
                    }
                    Text(
                        text = goalSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (weekly.weeklyGoalMeters > 0.0) {
                    Text(
                        text = "${weekly.goalProgressPercent}%",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("dashboard_weekly_goal_pct"),
                    )
                }
            }

            if (weekly.weeklyGoalMeters > 0.0) {
                LinearProgressIndicator(
                    progress = { weekly.goalProgressFraction.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "Time: ${UnitFormatter.formatDurationClock(weekly.weeklyMovingTimeMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val runLabel = if (weekly.weeklyRunCount == 1) "1 run" else "${weekly.weeklyRunCount} runs"
                Text(
                    text = runLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun VolumeBarChartCard(
    selectedRange: VolumeRange,
    buckets: List<VolumeBucket>,
    selectedBucketIndex: Int?,
    unit: DistanceUnit,
    onRangeSelected: (VolumeRange) -> Unit,
    onBucketSelected: (Int?) -> Unit,
) {
    val activeIdx = selectedBucketIndex?.takeIf { it in buckets.indices }
        ?: buckets.indexOfLast { it.isCurrentPeriod }.takeIf { it >= 0 }
        ?: buckets.lastIndex.takeIf { it >= 0 }
    val activeBucket = activeIdx?.let { buckets[it] }

    val primaryColor = MaterialTheme.colorScheme.primary
    val inactiveBarColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.38f)
    val zeroBarColor = MaterialTheme.colorScheme.surfaceVariant
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_volume_card"),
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
                    text = "Volume",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        VolumeRange.W4 to "4W",
                        VolumeRange.W12 to "12W",
                        VolumeRange.Y1 to "1Y",
                    ).forEach { (range, label) ->
                        FilterChip(
                            selected = selectedRange == range,
                            onClick = { onRangeSelected(range) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("dashboard_volume_range_${range.name}"),
                        )
                    }
                }
            }

            activeBucket?.let { bucket ->
                val runsSuffix = if (bucket.runCount == 1) "1 run" else "${bucket.runCount} runs"
                Text(
                    text = "${bucket.label}: ${UnitFormatter.formatDistanceWithUnit(bucket.distanceMeters, unit)} ($runsSuffix)",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("dashboard_volume_selected_summary"),
                )
            }

            if (buckets.isNotEmpty()) {
                val maxMeters = buckets.maxOfOrNull { it.distanceMeters }?.coerceAtLeast(1.0) ?: 1.0
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(124.dp)
                        .testTag("dashboard_volume_chart")
                        .pointerInput(buckets) {
                            detectTapGestures { offset ->
                                if (size.width > 0 && offset.x.isFinite() && buckets.isNotEmpty()) {
                                    val barSlotWidth = size.width.toFloat() / buckets.size
                                    val idx = (offset.x / barSlotWidth).toInt().coerceIn(0, buckets.lastIndex)
                                    onBucketSelected(idx)
                                }
                            }
                        },
                ) {
                    val w = size.width
                    val h = size.height
                    if (w <= 1f || h <= 1f) return@Canvas

                    drawLine(
                        color = gridColor,
                        start = Offset(0f, h - 1f),
                        end = Offset(w, h - 1f),
                        strokeWidth = 2f,
                    )
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, h * 0.5f),
                        end = Offset(w, h * 0.5f),
                        strokeWidth = 1f,
                    )

                    val slotWidth = w / buckets.size
                    val barWidth = (slotWidth * 0.62f).coerceAtLeast(4f)
                    val cornerRadius = (barWidth * 0.25f).coerceAtMost(8f)

                    buckets.forEachIndexed { idx, bucket ->
                        val fraction = (bucket.distanceMeters / maxMeters).toFloat().coerceIn(0f, 1f)
                        val barHeight = if (bucket.distanceMeters > 0.0) {
                            (fraction * (h - 8f)).coerceAtLeast(6f)
                        } else {
                            4f
                        }
                        val left = idx * slotWidth + (slotWidth - barWidth) / 2f
                        val top = h - barHeight
                        val color = when {
                            bucket.distanceMeters <= 0.0 -> zeroBarColor
                            idx == activeIdx -> primaryColor
                            else -> inactiveBarColor
                        }
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(left, top),
                            size = Size(barWidth, barHeight),
                            cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                        )
                    }
                }

                // Compact X-axis labels that never collide on small screens
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val labelIndices = when {
                        buckets.size <= 4 -> buckets.indices.toList()
                        else -> listOf(0, buckets.size / 3, (buckets.size * 2) / 3, buckets.lastIndex).distinct()
                    }
                    labelIndices.forEach { idx ->
                        Text(
                            text = buckets[idx].label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityHeatmapCard(
    heatmapDays: List<HeatmapDay>,
    totalRunCount: Int,
) {
    val isDark = isSystemInDarkTheme()
    val levelColors = if (isDark) {
        listOf(
            Color(0xFF242B27),
            Color(0xFF0E4429),
            Color(0xFF006D32),
            Color(0xFF26A641),
            Color(0xFF39D353),
        )
    } else {
        listOf(
            Color(0xFFE6ECE8),
            Color(0xFF9BE9A8),
            Color(0xFF40C463),
            Color(0xFF30A14E),
            Color(0xFF216E39),
        )
    }
    val futureColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_heatmap_card"),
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
                    text = "Activity Heatmap",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Last 16 weeks ($totalRunCount total)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.height(98.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("M", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("W", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("F", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .height(98.dp)
                        .testTag("dashboard_heatmap_canvas"),
                ) {
                    val cols = DashboardAnalytics.HEATMAP_WEEKS
                    val rows = 7
                    if (size.width <= 1f || size.height <= 1f) return@Canvas
                    val gap = 3.dp.toPx()
                    val cellW = ((size.width - gap * (cols - 1)) / cols).coerceAtLeast(2f)
                    val cellH = ((size.height - gap * (rows - 1)) / rows).coerceAtLeast(2f)
                    val cellSize = minOf(cellW, cellH)
                    val totalGridW = cols * cellSize + (cols - 1) * gap
                    val totalGridH = rows * cellSize + (rows - 1) * gap
                    val offsetX = ((size.width - totalGridW) / 2f).coerceAtLeast(0f)
                    val offsetY = ((size.height - totalGridH) / 2f).coerceAtLeast(0f)
                    val radius = (cellSize * 0.22f).coerceAtLeast(1.5f)

                    for (idx in heatmapDays.indices) {
                        val col = idx / rows
                        val row = idx % rows
                        if (col >= cols) break
                        val day = heatmapDays[idx]
                        val cellColor = if (day.isFuture) {
                            futureColor
                        } else {
                            levelColors[day.intensityLevel.coerceIn(0, 4)]
                        }
                        val left = offsetX + col * (cellSize + gap)
                        val top = offsetY + row * (cellSize + gap)
                        drawRoundRect(
                            color = cellColor,
                            topLeft = Offset(left, top),
                            size = Size(cellSize, cellSize),
                            cornerRadius = CornerRadius(radius, radius),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Less",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.width(6.dp))
                levelColors.forEach { color ->
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 2.dp)
                            .size(10.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(color),
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "More",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PmcSummaryCard(
    pmc: PmcSummary,
    onOpenAnalytics: () -> Unit,
) {
    val badgeColor = when (pmc.formStatus) {
        FormStatus.FRESH -> MaterialTheme.colorScheme.primaryContainer
        FormStatus.OPTIMAL -> MaterialTheme.colorScheme.secondaryContainer
        FormStatus.PRODUCTIVE -> MaterialTheme.colorScheme.tertiaryContainer
        FormStatus.FATIGUED -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
        FormStatus.OVERREACHING -> MaterialTheme.colorScheme.errorContainer
        FormStatus.NO_DATA -> MaterialTheme.colorScheme.surfaceVariant
    }
    val badgeTextColor = when (pmc.formStatus) {
        FormStatus.FRESH -> MaterialTheme.colorScheme.onPrimaryContainer
        FormStatus.OPTIMAL -> MaterialTheme.colorScheme.onSecondaryContainer
        FormStatus.PRODUCTIVE -> MaterialTheme.colorScheme.onTertiaryContainer
        FormStatus.FATIGUED, FormStatus.OVERREACHING -> MaterialTheme.colorScheme.onErrorContainer
        FormStatus.NO_DATA -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        onClick = onOpenAnalytics,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_pmc_card"),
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
                    text = "Fitness & Form",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Surface(
                    color = badgeColor,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.testTag("dashboard_pmc_status"),
                ) {
                    Text(
                        text = pmc.formStatus.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeTextColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                PmcMetricCell(
                    label = "Fitness (CTL)",
                    value = if (pmc.hasData) "${pmc.ctl.roundToLong()}" else "--",
                    modifier = Modifier.weight(1f),
                )
                PmcMetricCell(
                    label = "Fatigue (ATL)",
                    value = if (pmc.hasData) "${pmc.atl.roundToLong()}" else "--",
                    modifier = Modifier.weight(1f),
                )
                PmcMetricCell(
                    label = "Form (TSB)",
                    value = if (pmc.hasData) {
                        val rounded = pmc.tsb.roundToLong()
                        if (rounded > 0L) "+$rounded" else rounded.toString()
                    } else {
                        "--"
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PmcMetricCell(
    label: String,
    value: String,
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
        )
    }
}

@Composable
private fun RecentRunCard(
    run: DashboardRecentRunUiModel,
    unit: DistanceUnit,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_recent_run_${run.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RouteThumbnailCanvas(
                points = run.routePoints,
                modifier = Modifier.size(64.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = run.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = UnitFormatter.formatRunDate(run.startedAtMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "${UnitFormatter.formatDistanceWithUnit(run.distanceMeters, unit)} • " +
                        "${UnitFormatter.formatDurationClock(run.movingTimeMs)} • " +
                        UnitFormatter.formatPaceWithUnit(run.avgPaceSecPerKm, unit),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
