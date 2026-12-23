package com.robinworld.runtracker.ui.detail

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.domain.metrics.PaceZone
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.domain.weather.WeatherLoadState
import com.robinworld.runtracker.ui.components.MetricInfoDialog
import com.robinworld.runtracker.ui.components.MetricInfoType
import com.robinworld.runtracker.ui.components.MetricLabelWithInfo
import com.robinworld.runtracker.ui.components.PaceColoredRouteMapCanvas
import com.robinworld.runtracker.ui.components.WeatherWindCard
import com.robinworld.runtracker.ui.components.paceZoneColor
import kotlinx.coroutines.launch

data class RunDetailCallbacks(
    val onSelectPrHighlight: (Long) -> Unit = {},
    val onScrubChart: (Float?) -> Unit = {},
    val onSaveMetadata: (title: String, notes: String, runType: RunType, shoeId: Long?) -> Unit = { _, _, _, _ -> },
    val onDeleteRun: () -> Unit = {},
    val onDismissStatus: () -> Unit = {},
    val onDismissError: () -> Unit = {},
    val onExportGpx: ((Long) -> Unit)? = null,
)

@Composable
fun RunDetailRoute(
    onNavigateBack: () -> Unit,
    onExportGpx: ((Long) -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: RunDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val createGpxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/gpx+xml"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportGpx { context.contentResolver.openOutputStream(uri) }
        }
    }

    LaunchedEffect(uiState.loadState) {
        if (uiState.loadState is RunDetailLoadState.Deleted) {
            onNavigateBack()
        }
    }

    RunDetailScreen(
        uiState = uiState,
        callbacks = RunDetailCallbacks(
            onSelectPrHighlight = viewModel::selectPrHighlight,
            onScrubChart = viewModel::onScrubChart,
            onSaveMetadata = viewModel::updateMetadata,
            onDeleteRun = viewModel::deleteRun,
            onDismissStatus = viewModel::clearStatus,
            onDismissError = viewModel::clearError,
            onExportGpx = onExportGpx ?: { _ ->
                val filename = viewModel.suggestedGpxFilename() ?: "runtracker_run.gpx"
                createGpxLauncher.launch(filename)
            },
        ),
        onNavigateBack = onNavigateBack,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RunDetailScreen(
    uiState: RunDetailUiState,
    callbacks: RunDetailCallbacks,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showEditDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            callbacks.onDismissStatus()
        }
    }

    LaunchedEffect(uiState.errorMessage) {
        val message = uiState.errorMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            callbacks.onDismissError()
        }
    }

    val readyContent = (uiState.loadState as? RunDetailLoadState.Ready)?.content

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_run_detail"),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = readyContent?.displayTitle ?: "Activity Detail",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        readyContent?.let { content ->
                            Text(
                                text = UnitFormatter.formatRunDateTime(content.run.startedAtMs),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("detail_back_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
                actions = {
                    if (readyContent != null) {
                        IconButton(
                            onClick = {
                                val handler = callbacks.onExportGpx
                                if (handler != null) {
                                    handler(readyContent.run.id)
                                } else {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("GPX export unavailable")
                                    }
                                }
                            },
                            enabled = !uiState.isExportingGpx && !uiState.isDeleting,
                            modifier = Modifier.testTag("detail_export_gpx_btn"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.IosShare,
                                contentDescription = "Export GPX",
                            )
                        }
                        IconButton(
                            onClick = { showEditDialog = true },
                            modifier = Modifier.testTag("detail_edit_btn"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "Edit run metadata",
                            )
                        }
                        IconButton(
                            onClick = { showDeleteDialog = true },
                            enabled = !uiState.isDeleting,
                            modifier = Modifier.testTag("detail_delete_btn"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = "Delete run",
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        when (val loadState = uiState.loadState) {
            RunDetailLoadState.Loading, RunDetailLoadState.Deleted -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .testTag("detail_loading"),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            RunDetailLoadState.NotFound -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp)
                        .testTag("detail_not_found"),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Run not found",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "This activity may have been deleted or the ID is invalid.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("detail_not_found_back_btn"),
                    ) {
                        Text("Back to Runs")
                    }
                }
            }

            is RunDetailLoadState.SettingsError -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp)
                        .testTag("detail_settings_error"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Unable to load unit preferences.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            is RunDetailLoadState.Ready -> {
                RunDetailBody(
                    content = loadState.content,
                    callbacks = callbacks,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
            }
        }
    }

    if (showEditDialog && readyContent != null) {
        EditRunMetadataDialog(
            initialTitle = readyContent.displayTitle,
            initialNotes = readyContent.run.notes,
            initialRunType = readyContent.run.runType,
            initialShoeId = readyContent.run.shoeId,
            shoes = readyContent.editableShoes,
            onDismiss = { showEditDialog = false },
            onSave = { title, notes, runType, shoeId ->
                callbacks.onSaveMetadata(title, notes, runType, shoeId)
                showEditDialog = false
            },
        )
    }

    if (showDeleteDialog && readyContent != null) {
        DeleteRunConfirmDialog(
            runTitle = readyContent.displayTitle,
            onDismiss = { showDeleteDialog = false },
            onConfirm = {
                showDeleteDialog = false
                callbacks.onDeleteRun()
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunDetailBody(
    content: RunDetailContent,
    callbacks: RunDetailCallbacks,
    modifier: Modifier = Modifier,
) {
    val run = content.run
    val unit = content.unit
    var activeMetricInfo by remember { mutableStateOf<MetricInfoType?>(null) }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("detail_content"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Summary Metrics Grid (at very top)
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("detail_metrics_card"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(
                            text = UnitFormatter.formatRunTypeLabel(run.runType),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag("detail_run_type_badge"),
                        )
                    }
                    Text(
                        text = content.shoeName ?: "No shoe",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("detail_shoe_label"),
                    )
                }

                Row(modifier = Modifier.fillMaxWidth()) {
                    DetailMetricCell(
                        label = "Distance",
                        value = UnitFormatter.formatDistanceWithUnit(run.distanceMeters, unit),
                        testTag = "detail_metric_distance",
                        modifier = Modifier.weight(1f),
                    )
                    DetailMetricCell(
                        label = "Moving Time",
                        value = UnitFormatter.formatDurationClock(run.movingTimeMs),
                        testTag = "detail_metric_moving_time",
                        modifier = Modifier.weight(1f),
                    )
                    DetailMetricCell(
                        label = "Elapsed Time",
                        value = UnitFormatter.formatDurationClock(run.elapsedTimeMs),
                        testTag = "detail_metric_elapsed_time",
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(modifier = Modifier.fillMaxWidth()) {
                    DetailMetricCell(
                        label = "Avg Pace",
                        value = UnitFormatter.formatPaceWithUnit(run.avgPaceSecPerKm, unit),
                        testTag = "detail_metric_avg_pace",
                        modifier = Modifier.weight(1f),
                    )
                    DetailMetricCellWithInfo(
                        label = "NGP",
                        value = UnitFormatter.formatPaceWithUnit(run.ngpSecPerKm, unit),
                        testTag = "detail_metric_ngp",
                        infoTestTag = "detail_ngp_info_btn",
                        onInfoClick = { activeMetricInfo = MetricInfoType.NGP },
                        modifier = Modifier.weight(1f),
                    )
                    DetailMetricCellWithInfo(
                        label = "rTSS",
                        value = UnitFormatter.formatRtss(run.rtss),
                        testTag = "detail_metric_rtss",
                        infoTestTag = "detail_rtss_info_btn",
                        onInfoClick = { activeMetricInfo = MetricInfoType.RTSS },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(modifier = Modifier.fillMaxWidth()) {
                    DetailMetricCell(
                        label = "Elev Gain",
                        value = UnitFormatter.formatElevationGain(run.elevationGainMeters, unit),
                        testTag = "detail_metric_elev_gain",
                        modifier = Modifier.weight(1f),
                    )
                    DetailMetricCell(
                        label = "Elev Loss",
                        value = UnitFormatter.formatElevationLoss(run.elevationLossMeters, unit),
                        testTag = "detail_metric_elev_loss",
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.weight(1f))
                }

                if (run.notes.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Notes",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = run.notes,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("detail_notes_text"),
                        )
                    }
                }
            }
        }

        // 2. Weather & Wind Card (when available)
        content.weather?.let { weather ->
            WeatherWindCard(
                weatherState = WeatherLoadState.Loaded(weather),
                unit = unit,
                runBearingDeg = content.runBearingDeg,
            )
        }

        // 3. Splits Table (defaults to 500m when interval splits are available)
        SplitsTableCard(
            splits = content.splits,
            unit = unit,
            splits500m = content.splits500m,
        )

        // 4. Real Street Map + Pace Zone Legend + Personal Records
        PaceColoredRouteMapCanvas(
            paceSegments = content.paceSegments,
            fallbackPoints = content.fallbackRoutePoints,
            highlightedPoints = content.highlightedRoutePoints,
            scrubLocation = content.scrubLocation,
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp),
        )

        // Pace Legend
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PaceZone.entries.forEach { zone ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(paceZoneColor(zone)),
                    )
                    Text(
                        text = "Z${zone.zoneNumber}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (content.prs.isNotEmpty()) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.testTag("detail_pr_section"),
            ) {
                Text(
                    text = "Personal Records (tap to highlight segment)",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    content.prs.forEach { pr ->
                        val selected = content.selectedPrId == pr.id
                        val bestSuffix = if (pr.isCurrentBest) " • Best" else ""
                        FilterChip(
                            selected = selected,
                            onClick = { callbacks.onSelectPrHighlight(pr.id) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.EmojiEvents,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = {
                                Text(
                                    "${pr.label}: ${UnitFormatter.formatDurationClock(pr.durationMs)}$bestSuffix",
                                )
                            },
                            modifier = Modifier.testTag("detail_pr_chip_${pr.distanceKey}"),
                        )
                    }
                }
            }
        }

        // 5. Elevation Profile & Pace Profile touch-scrubbing charts
        ActivityChartsSection(
            chartSeries = content.chartSeries,
            unit = unit,
            scrubFraction = content.scrubFraction,
            scrubSample = content.scrubSample,
            onScrubFractionChanged = callbacks.onScrubChart,
        )

        // 6. Pace Zones breakdown card
        PaceZoneBreakdownCard(
            zones = content.paceZones,
        )
    }

    activeMetricInfo?.let { infoType ->
        MetricInfoDialog(
            infoType = infoType,
            onDismiss = { activeMetricInfo = null },
        )
    }
}

@Composable
private fun DetailMetricCell(
    label: String,
    value: String,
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
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun DetailMetricCellWithInfo(
    label: String,
    value: String,
    testTag: String,
    infoTestTag: String,
    onInfoClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        MetricLabelWithInfo(
            label = label,
            labelStyle = MaterialTheme.typography.labelSmall,
            onInfoClick = onInfoClick,
            infoTestTag = infoTestTag,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditRunMetadataDialog(
    initialTitle: String,
    initialNotes: String,
    initialRunType: RunType,
    initialShoeId: Long?,
    shoes: List<ShoeEntity>,
    onDismiss: () -> Unit,
    onSave: (title: String, notes: String, runType: RunType, shoeId: Long?) -> Unit,
) {
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    var notes by remember(initialNotes) { mutableStateOf(initialNotes) }
    var runType by remember(initialRunType) { mutableStateOf(initialRunType) }
    var shoeId by remember(initialShoeId) { mutableStateOf(initialShoeId) }
    var showShoeMenu by remember { mutableStateOf(false) }

    val selectedShoeName = shoes.firstOrNull { it.id == shoeId }?.let { shoe ->
        if (shoe.isRetired) "${shoe.name} (Retired)" else shoe.name
    } ?: "No shoe"

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("detail_edit_dialog"),
        title = { Text("Edit Activity") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("detail_edit_title_input"),
                )

                Text(
                    text = "Run Type",
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RunType.entries.forEach { type ->
                        FilterChip(
                            selected = runType == type,
                            onClick = { runType = type },
                            label = { Text(UnitFormatter.formatRunTypeLabel(type)) },
                            modifier = Modifier.testTag("detail_edit_type_${type.name}"),
                        )
                    }
                }

                Box {
                    OutlinedButton(
                        onClick = { showShoeMenu = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("detail_edit_shoe_selector"),
                    ) {
                        Text("Shoe: $selectedShoeName")
                    }
                    DropdownMenu(
                        expanded = showShoeMenu,
                        onDismissRequest = { showShoeMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("No shoe") },
                            onClick = {
                                shoeId = null
                                showShoeMenu = false
                            },
                            modifier = Modifier.testTag("detail_edit_shoe_option_none"),
                        )
                        shoes.forEach { shoe ->
                            val label = if (shoe.isRetired) "${shoe.name} (Retired)" else shoe.name
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    shoeId = shoe.id
                                    showShoeMenu = false
                                },
                                modifier = Modifier.testTag("detail_edit_shoe_option_${shoe.id}"),
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("detail_edit_notes_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, notes, runType, shoeId) },
                modifier = Modifier.testTag("detail_edit_save_btn"),
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("detail_edit_cancel_btn"),
            ) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun DeleteRunConfirmDialog(
    runTitle: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("detail_delete_dialog"),
        title = { Text("Delete Run?") },
        text = {
            Text(
                text = "Delete \"$runTitle\"? This removes all route trackpoints and splits, and updates shoe mileage and personal records.",
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.testTag("detail_delete_confirm_btn"),
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("detail_delete_cancel_btn"),
            ) {
                Text("Cancel")
            }
        },
    )
}
