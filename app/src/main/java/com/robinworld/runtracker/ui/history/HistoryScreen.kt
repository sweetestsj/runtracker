package com.robinworld.runtracker.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.ui.components.RouteThumbnailCanvas
import com.robinworld.runtracker.ui.navigation.TopLevelDestination

data class HistoryScreenCallbacks(
    val onSearchQueryChanged: (String) -> Unit = {},
    val onRunTypeFilterToggled: (RunType) -> Unit = {},
    val onShoeFilterToggled: (Long) -> Unit = {},
    val onOnlyWithPrsToggled: () -> Unit = {},
    val onClearFilters: () -> Unit = {},
)

@Composable
fun HistoryRoute(
    onRunClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    HistoryScreen(
        uiState = uiState,
        callbacks = HistoryScreenCallbacks(
            onSearchQueryChanged = viewModel::onSearchQueryChanged,
            onRunTypeFilterToggled = viewModel::onRunTypeFilterToggled,
            onShoeFilterToggled = viewModel::onShoeFilterToggled,
            onOnlyWithPrsToggled = viewModel::onOnlyWithPrsToggled,
            onClearFilters = viewModel::onClearFilters,
        ),
        onRunClick = onRunClick,
        modifier = modifier,
    )
}

@Composable
fun HistoryScreen(
    uiState: HistoryUiState,
    callbacks: HistoryScreenCallbacks,
    onRunClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(TopLevelDestination.RUNS.screenTestTag),
    ) {
        when (val settingsState = uiState.settingsState) {
            UserSettingsLoadState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("history_loading"),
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
                        .testTag("history_settings_error"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Unable to load display unit settings.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            is UserSettingsLoadState.Ready -> {
                val unit = settingsState.settings.distanceUnit
                HistoryContent(
                    uiState = uiState,
                    unit = unit,
                    callbacks = callbacks,
                    onRunClick = onRunClick,
                )
            }
        }
    }
}

@Composable
private fun HistoryContent(
    uiState: HistoryUiState,
    unit: DistanceUnit,
    callbacks: HistoryScreenCallbacks,
    onRunClick: (Long) -> Unit,
) {
    val criteria = uiState.filterCriteria

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Runs",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            if (criteria.hasActiveFilters) {
                TextButton(
                    onClick = callbacks.onClearFilters,
                    modifier = Modifier.testTag("history_clear_filters_btn"),
                ) {
                    Text("Clear filters")
                }
            }
        }

        HistoryFilterControls(
            criteria = criteria,
            availableShoes = uiState.availableShoes,
            callbacks = callbacks,
            horizontalPadding = 16.dp,
            showClearButton = false,
        )

        Spacer(modifier = Modifier.height(8.dp))

        when {
            uiState.totalCompletedRunsCount == 0 -> {
                EmptyRunsState(
                    title = "No runs recorded yet",
                    subtitle = "Head to Track to record your first outdoor run.",
                    showClearFilters = false,
                    onClearFilters = {},
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("history_empty_no_runs"),
                )
            }

            uiState.runs.isEmpty() -> {
                EmptyRunsState(
                    title = "No matching runs",
                    subtitle = "Try clearing your search or filter chips.",
                    showClearFilters = true,
                    onClearFilters = callbacks.onClearFilters,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("history_empty_no_matches"),
                )
            }

            else -> {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("history_runs_list"),
                ) {
                    items(uiState.runs, key = { it.id }) { run ->
                        HistoryRunCard(
                            run = run,
                            unit = unit,
                            onClick = { onRunClick(run.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun HistoryFilterControls(
    criteria: com.robinworld.runtracker.domain.metrics.RunFilterCriteria,
    availableShoes: List<com.robinworld.runtracker.data.db.ShoeEntity>,
    callbacks: HistoryScreenCallbacks,
    modifier: Modifier = Modifier,
    horizontalPadding: androidx.compose.ui.unit.Dp = 0.dp,
    showClearButton: Boolean = true,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = criteria.searchQuery,
            onValueChange = callbacks.onSearchQueryChanged,
            placeholder = { Text("Search title or notes") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                )
            },
            trailingIcon = {
                if (criteria.searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { callbacks.onSearchQueryChanged("") },
                        modifier = Modifier.testTag("history_search_clear_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Clear,
                            contentDescription = "Clear search",
                        )
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding)
                .padding(top = if (horizontalPadding > 0.dp) 8.dp else 0.dp)
                .testTag("history_search_input"),
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("history_filter_row"),
        ) {
            item(key = "filter_pr") {
                FilterChip(
                    selected = criteria.onlyWithPrs,
                    onClick = callbacks.onOnlyWithPrsToggled,
                    label = { Text("PRs") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.EmojiEvents,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.testTag("history_filter_pr"),
                )
            }
            items(RunType.entries, key = { "type_${it.name}" }) { type ->
                FilterChip(
                    selected = criteria.runType == type,
                    onClick = { callbacks.onRunTypeFilterToggled(type) },
                    label = { Text(UnitFormatter.formatRunTypeLabel(type)) },
                    modifier = Modifier.testTag("history_filter_type_${type.name}"),
                )
            }
            items(availableShoes, key = { "shoe_${it.id}" }) { shoe ->
                FilterChip(
                    selected = criteria.shoeId == shoe.id,
                    onClick = { callbacks.onShoeFilterToggled(shoe.id) },
                    label = {
                        Text(
                            text = if (shoe.isRetired) "${shoe.name} (Retired)" else shoe.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier.testTag("history_filter_shoe_${shoe.id}"),
                )
            }
        }

        if (showClearButton && criteria.hasActiveFilters) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = callbacks.onClearFilters,
                    modifier = Modifier.testTag("history_clear_filters_btn"),
                ) {
                    Text("Clear filters")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HistoryRunCard(
    run: HistoryRunCardUiModel,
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
            .testTag("history_run_card_${run.id}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RouteThumbnailCanvas(
                    points = run.routePoints,
                    modifier = Modifier.size(84.dp),
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = run.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Text(
                                text = UnitFormatter.formatRunTypeLabel(run.runType),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }

                    Text(
                        text = UnitFormatter.formatRunDateTime(run.startedAtMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        HistoryMetricCell(
                            label = "Dist",
                            value = UnitFormatter.formatDistanceWithUnit(run.distanceMeters, unit),
                            modifier = Modifier.weight(1f),
                        )
                        HistoryMetricCell(
                            label = "Time",
                            value = UnitFormatter.formatDurationClock(run.movingTimeMs),
                            modifier = Modifier.weight(1f),
                        )
                        HistoryMetricCell(
                            label = "Pace",
                            value = UnitFormatter.formatPaceWithUnit(run.avgPaceSecPerKm, unit),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Elev ${UnitFormatter.formatElevationGain(run.elevationGainMeters, unit)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                run.shoeName?.let { shoeName ->
                    Text(
                        text = shoeName,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (run.prBadges.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.testTag("history_run_pr_badges_${run.id}"),
                ) {
                    run.prBadges.forEach { badge ->
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.testTag("history_pr_badge_${run.id}_${badge.distanceKey}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.EmojiEvents,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = badge.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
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
private fun HistoryMetricCell(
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
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EmptyRunsState(
    title: String,
    subtitle: String,
    showClearFilters: Boolean,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.DirectionsRun,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(48.dp),
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (showClearFilters) {
            Spacer(modifier = Modifier.height(12.dp))
            AssistChip(
                onClick = onClearFilters,
                label = { Text("Clear Filters") },
                modifier = Modifier.testTag("history_empty_clear_filters_btn"),
            )
        }
    }
}
