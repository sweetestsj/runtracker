package com.robinworld.runtracker.ui.gear

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.gear.ShoeStats
import com.robinworld.runtracker.domain.gear.ShoeWearWarning
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.domain.tracking.RunFormatters

data class ShoesScreenCallbacks(
    val onAddShoe: (
        name: String,
        brand: String,
        initialDistanceRaw: String,
        maxDistanceRaw: String,
        setAsDefault: Boolean,
        onSuccess: () -> Unit,
    ) -> Unit = { _, _, _, _, _, _ -> },
    val onSetDefaultShoe: (Long) -> Unit = {},
    val onToggleRetireShoe: (Long, Boolean) -> Unit = { _, _ -> },
    val onViewShoeRuns: (Long) -> Unit = {},
    val onDismissShoeRuns: () -> Unit = {},
    val onRunClick: (Long) -> Unit = {},
    val onDismissError: () -> Unit = {},
)

@Composable
fun ShoesRoute(
    onNavigateBack: () -> Unit,
    onRunClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ShoesViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ShoesScreen(
        uiState = uiState,
        callbacks = ShoesScreenCallbacks(
            onAddShoe = viewModel::addShoe,
            onSetDefaultShoe = viewModel::setDefaultShoe,
            onToggleRetireShoe = viewModel::toggleRetireShoe,
            onViewShoeRuns = viewModel::openRunsForShoe,
            onDismissShoeRuns = viewModel::closeRunsForShoe,
            onRunClick = onRunClick,
            onDismissError = viewModel::clearError,
        ),
        onNavigateBack = onNavigateBack,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShoesScreen(
    uiState: ShoesUiState,
    callbacks: ShoesScreenCallbacks,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showAddDialog by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.errorMessage) {
        val msg = uiState.errorMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            callbacks.onDismissError()
        }
    }

    val activeUnit = uiState.activeUnit

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_shoes"),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Shoes") },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("shoes_back_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            if (activeUnit != null) {
                FloatingActionButton(
                    onClick = { showAddDialog = true },
                    modifier = Modifier.testTag("shoes_add_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Add Shoe",
                    )
                }
            }
        },
    ) { innerPadding ->
        when (val settingsState = uiState.settingsState) {
            UserSettingsLoadState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .testTag("shoes_loading"),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            is UserSettingsLoadState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp)
                        .testTag("shoes_error"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Unable to load display unit settings.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            is UserSettingsLoadState.Ready -> {
                val unit = settingsState.settings.distanceUnit
                if (uiState.activeShoes.isEmpty() && uiState.retiredShoes.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(32.dp)
                            .testTag("shoes_empty_state"),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "No shoes in your rotation",
                            style = MaterialTheme.typography.titleLarge,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Track mileage on your running shoes and get alerts before cushioning wears out.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = { showAddDialog = true },
                            modifier = Modifier.testTag("shoes_empty_add_btn"),
                        ) {
                            Text("Add Shoe")
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                            .testTag("shoes_content"),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (uiState.activeShoes.isNotEmpty()) {
                            Text(
                                text = "Active Shoes",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.testTag("shoes_active_section"),
                            )
                            uiState.activeShoes.forEach { stats ->
                                ShoeCard(
                                    stats = stats,
                                    unit = unit,
                                    isMutating = uiState.isMutating,
                                    onSetDefault = { callbacks.onSetDefaultShoe(stats.shoe.id) },
                                    onToggleRetire = { callbacks.onToggleRetireShoe(stats.shoe.id, true) },
                                    onViewRuns = { callbacks.onViewShoeRuns(stats.shoe.id) },
                                )
                            }
                        }

                        if (uiState.retiredShoes.isNotEmpty()) {
                            Text(
                                text = "Retired Shoes",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.testTag("shoes_retired_section"),
                            )
                            uiState.retiredShoes.forEach { stats ->
                                ShoeCard(
                                    stats = stats,
                                    unit = unit,
                                    isMutating = uiState.isMutating,
                                    onSetDefault = {},
                                    onToggleRetire = { callbacks.onToggleRetireShoe(stats.shoe.id, false) },
                                    onViewRuns = { callbacks.onViewShoeRuns(stats.shoe.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog && activeUnit != null) {
        AddShoeDialog(
            unit = activeUnit,
            isMutating = uiState.isMutating,
            onDismiss = { showAddDialog = false },
            onConfirm = { name, brand, initialRaw, maxRaw, setDefault ->
                callbacks.onAddShoe(name, brand, initialRaw, maxRaw, setDefault) {
                    showAddDialog = false
                }
            },
        )
    }

    val selectedStats = uiState.selectedShoeForRuns
    if (selectedStats != null && activeUnit != null) {
        ShoeRunsDialog(
            shoeStats = selectedStats,
            runs = uiState.runsForSelectedShoe,
            unit = activeUnit,
            onDismiss = callbacks.onDismissShoeRuns,
            onSelectRun = { runId ->
                callbacks.onDismissShoeRuns()
                callbacks.onRunClick(runId)
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShoeCard(
    stats: ShoeStats,
    unit: DistanceUnit,
    isMutating: Boolean,
    onSetDefault: () -> Unit,
    onToggleRetire: () -> Unit,
    onViewRuns: () -> Unit,
) {
    val shoe = stats.shoe
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("shoe_card_${shoe.id}"),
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = shoe.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (shoe.brand.isNotBlank()) {
                        Text(
                            text = shoe.brand,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (shoe.isDefault && !shoe.isRetired) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {}
                            .testTag("shoe_default_badge_${shoe.id}"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "Default",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val distLabel = UnitFormatter.formatDistanceWithUnit(stats.totalDistanceMeters, unit)
                val maxLabel = if (stats.maxDistanceMeters > 0.0) {
                    " / ${UnitFormatter.formatDistanceWithUnit(stats.maxDistanceMeters, unit)}"
                } else {
                    ""
                }
                Text(
                    text = "$distLabel$maxLabel",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("shoe_mileage_${shoe.id}"),
                )
                val runCountLabel = if (stats.loggedRunCount == 1) "1 run" else "${stats.loggedRunCount} runs"
                Text(
                    text = "${stats.wearPercent}% • $runCountLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (stats.maxDistanceMeters > 0.0) {
                val progressColor = when (stats.warningLevel) {
                    ShoeWearWarning.RETIRE_RECOMMENDED -> MaterialTheme.colorScheme.error
                    ShoeWearWarning.APPROACHING_RETIREMENT -> MaterialTheme.colorScheme.tertiary
                    ShoeWearWarning.NONE -> MaterialTheme.colorScheme.primary
                }
                LinearProgressIndicator(
                    progress = { stats.wearProgressFraction },
                    color = progressColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
            }

            if (stats.warningLevel != ShoeWearWarning.NONE) {
                val (warnText, containerColor, contentColor) = when (stats.warningLevel) {
                    ShoeWearWarning.RETIRE_RECOMMENDED -> Triple(
                        "Retire recommended (100%+ mileage)",
                        MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer,
                    )
                    ShoeWearWarning.APPROACHING_RETIREMENT -> Triple(
                        "Approaching retirement (80%+ mileage)",
                        MaterialTheme.colorScheme.tertiaryContainer,
                        MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    ShoeWearWarning.NONE -> Triple("", MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurface)
                }
                Surface(
                    color = containerColor,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .semantics(mergeDescendants = true) {}
                        .testTag("shoe_warning_${shoe.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = warnText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!shoe.isRetired && !shoe.isDefault) {
                    OutlinedButton(
                        onClick = onSetDefault,
                        enabled = !isMutating,
                        modifier = Modifier.testTag("shoe_set_default_${shoe.id}"),
                    ) {
                        Text("Set Default")
                    }
                }
                OutlinedButton(
                    onClick = onToggleRetire,
                    enabled = !isMutating,
                    modifier = Modifier.testTag("shoe_retire_toggle_${shoe.id}"),
                ) {
                    Text(if (shoe.isRetired) "Unretire" else "Retire")
                }
                TextButton(
                    onClick = onViewRuns,
                    modifier = Modifier.testTag("shoe_view_runs_${shoe.id}"),
                ) {
                    Text("View Runs")
                }
            }
        }
    }
}

@Composable
private fun AddShoeDialog(
    unit: DistanceUnit,
    isMutating: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (name: String, brand: String, initialRaw: String, maxRaw: String, setAsDefault: Boolean) -> Unit,
) {
    val unitLabel = UnitFormatter.unitLabel(unit)
    var name by remember { mutableStateOf("") }
    var brand by remember { mutableStateOf("") }
    var initialDist by remember { mutableStateOf("0") }
    var maxDist by remember(unit) { mutableStateOf(AddShoeValidator.defaultMaxDistanceInput(unit)) }
    var setAsDefault by remember { mutableStateOf(false) }

    var nameError by remember { mutableStateOf<String?>(null) }
    var initialError by remember { mutableStateOf<String?>(null) }
    var maxError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("add_shoe_dialog"),
        title = { Text("Add Shoe") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = null
                    },
                    label = { Text("Shoe Name *") },
                    isError = nameError != null,
                    supportingText = nameError?.let { err -> { Text(err) } },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shoe_add_name_input"),
                )
                OutlinedTextField(
                    value = brand,
                    onValueChange = { brand = it },
                    label = { Text("Brand (optional)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shoe_add_brand_input"),
                )
                OutlinedTextField(
                    value = initialDist,
                    onValueChange = {
                        initialDist = it
                        initialError = null
                    },
                    label = { Text("Initial Distance ($unitLabel)") },
                    isError = initialError != null,
                    supportingText = initialError?.let { err -> { Text(err) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shoe_add_initial_input"),
                )
                OutlinedTextField(
                    value = maxDist,
                    onValueChange = {
                        maxDist = it
                        maxError = null
                    },
                    label = { Text("Retirement Limit ($unitLabel)") },
                    isError = maxError != null,
                    supportingText = maxError?.let { err -> { Text(err) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shoe_add_max_input"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = setAsDefault,
                            role = Role.Checkbox,
                            onValueChange = { setAsDefault = it },
                        )
                        .padding(vertical = 4.dp)
                        .testTag("shoe_add_default_checkbox"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = setAsDefault,
                        onCheckedChange = null,
                    )
                    Text(
                        text = "Set as default shoe",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isMutating,
                onClick = {
                    val result = AddShoeValidator.validate(
                        name = name,
                        brand = brand,
                        initialDistanceRaw = initialDist,
                        maxDistanceRaw = maxDist,
                        unit = unit,
                    )
                    nameError = result.nameError
                    initialError = result.initialDistanceError
                    maxError = result.maxDistanceError
                    if (result.isValid) {
                        onConfirm(name, brand, initialDist, maxDist, setAsDefault)
                    }
                },
                modifier = Modifier.testTag("shoe_add_confirm_btn"),
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("shoe_add_cancel_btn"),
            ) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun ShoeRunsDialog(
    shoeStats: ShoeStats,
    runs: List<RunEntity>,
    unit: DistanceUnit,
    onDismiss: () -> Unit,
    onSelectRun: (Long) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("shoe_runs_dialog"),
        title = { Text("Runs in ${shoeStats.shoe.name}") },
        text = {
            if (runs.isEmpty()) {
                Text(
                    text = "No completed runs logged on this shoe yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("shoe_runs_empty"),
                )
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    runs.forEachIndexed { idx, run ->
                        if (idx > 0) HorizontalDivider()
                        val displayTitle = run.title.trim().ifBlank {
                            RunFormatters.generateDefaultRunTitle(run.startedAtMs)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectRun(run.id) }
                                .padding(vertical = 6.dp)
                                .testTag("shoe_run_row_${run.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = displayTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${UnitFormatter.formatRunDate(run.startedAtMs)} • " +
                                        "${UnitFormatter.formatDistanceWithUnit(run.distanceMeters, unit)} • " +
                                        UnitFormatter.formatDurationClock(run.movingTimeMs),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("shoe_runs_close_btn"),
            ) {
                Text("Close")
            }
        },
    )
}
