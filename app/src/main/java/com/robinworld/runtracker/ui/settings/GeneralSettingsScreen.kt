package com.robinworld.runtracker.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.service.BatteryOptimizationHelper
import java.util.Locale
import kotlin.math.roundToInt

data class GeneralSettingsCallbacks(
    val onDistanceUnitSelected: (DistanceUnit) -> Unit = {},
    val onThresholdPaceChanged: (String) -> Unit = {},
    val onEstimateThresholdFromPrs: () -> Unit = {},
    val onWeeklyGoalPresetSelected: (Double) -> Unit = {},
    val onWeeklyGoalChanged: (String) -> Unit = {},
    val onAutoPauseEnabledChanged: (Boolean) -> Unit = {},
    val onAutoPauseSpeedSelected: (Float) -> Unit = {},
    val onKeepScreenOnChanged: (Boolean) -> Unit = {},
    val onOpenBatterySettings: () -> Unit = {},
)

@Composable
fun GeneralSettingsRoute(
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: GeneralSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    fun refreshBattery() {
        viewModel.refreshBatteryOptimizationStatus(
            BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context),
        )
    }

    LaunchedEffect(Unit) {
        refreshBattery()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshBattery()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    GeneralSettingsScreen(
        uiState = uiState,
        callbacks = GeneralSettingsCallbacks(
            onDistanceUnitSelected = viewModel::setDistanceUnit,
            onThresholdPaceChanged = viewModel::onThresholdPaceInputChanged,
            onEstimateThresholdFromPrs = viewModel::estimateThresholdFromPrs,
            onWeeklyGoalPresetSelected = viewModel::selectWeeklyGoalPreset,
            onWeeklyGoalChanged = viewModel::onWeeklyGoalInputChanged,
            onAutoPauseEnabledChanged = viewModel::setAutoPauseEnabled,
            onAutoPauseSpeedSelected = viewModel::setAutoPauseSpeedThresholdMps,
            onKeepScreenOnChanged = viewModel::setKeepScreenOnWhileRecording,
            onOpenBatterySettings = {
                BatteryOptimizationHelper.launchBatteryOptimizationSettings(context)
            },
        ),
        onNavigateBack = onNavigateBack,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeneralSettingsScreen(
    uiState: GeneralSettingsUiState,
    callbacks: GeneralSettingsCallbacks,
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_general_settings"),
        topBar = {
            TopAppBar(
                title = { Text("General Settings") },
                navigationIcon = {
                    if (onNavigateBack != null) {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("general_settings_back_btn"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        when (val loadState = uiState.loadState) {
            UserSettingsLoadState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .testTag("general_settings_loading"),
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
                        .testTag("general_settings_error"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Unable to load general settings.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            is UserSettingsLoadState.Ready -> {
                GeneralSettingsBody(
                    settings = loadState.settings,
                    uiState = uiState,
                    callbacks = callbacks,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeneralSettingsBody(
    settings: UserSettings,
    uiState: GeneralSettingsUiState,
    callbacks: GeneralSettingsCallbacks,
    modifier: Modifier = Modifier,
) {
    val unit = settings.distanceUnit
    val unitLabel = UnitFormatter.unitLabel(unit)

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("general_settings_content"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Units Toggle
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Distance & Pace Units",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = unit == DistanceUnit.KM,
                    onClick = { callbacks.onDistanceUnitSelected(DistanceUnit.KM) },
                    label = { Text("Kilometers (km, min/km)") },
                    modifier = Modifier.testTag("general_unit_km"),
                )
                FilterChip(
                    selected = unit == DistanceUnit.MILE,
                    onClick = { callbacks.onDistanceUnitSelected(DistanceUnit.MILE) },
                    label = { Text("Miles (mi, min/mi)") },
                    modifier = Modifier.testTag("general_unit_mile"),
                )
            }
        }

        HorizontalDivider()

        // Threshold Pace
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Threshold Pace (/${unitLabel})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "Used for Z1–Z5 pace zones and rTSS training stress.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = uiState.thresholdPaceInput,
                onValueChange = callbacks.onThresholdPaceChanged,
                label = { Text("Threshold pace (mm:ss /$unitLabel)") },
                isError = uiState.thresholdPaceError != null,
                supportingText = uiState.thresholdPaceError?.let { err -> { Text(err) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("general_threshold_pace_input"),
            )
            OutlinedButton(
                onClick = callbacks.onEstimateThresholdFromPrs,
                modifier = Modifier.testTag("general_estimate_threshold_btn"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Text("Estimate from PRs")
            }
            val estimateHelperText = uiState.thresholdEstimateMessage ?: uiState.thresholdEstimate?.let { est ->
                "Available suggestion: ${UnitFormatter.formatPaceWithUnit(est.thresholdPaceSecPerKm, unit)} " +
                    "from ${UnitFormatter.formatPrDistanceLabel(est.sourceDistanceKey)} PR"
            } ?: "No qualifying PRs yet (1K or longer needed)"
            Text(
                text = estimateHelperText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("general_threshold_estimate_helper"),
            )
        }

        HorizontalDivider()

        // Weekly Distance Goal
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Weekly Distance Goal ($unitLabel)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            val presets = when (unit) {
                DistanceUnit.KM -> GeneralSettingsViewModel.WEEKLY_GOAL_PRESETS_KM
                DistanceUnit.MILE -> GeneralSettingsViewModel.WEEKLY_GOAL_PRESETS_MILE
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                presets.forEach { preset ->
                    val presetInt = preset.roundToInt()
                    FilterChip(
                        selected = uiState.weeklyGoalInput.trim().toDoubleOrNull()?.let {
                            kotlin.math.abs(it - preset) < 0.05
                        } == true,
                        onClick = { callbacks.onWeeklyGoalPresetSelected(preset) },
                        label = { Text("$presetInt $unitLabel") },
                        modifier = Modifier.testTag("general_goal_preset_${presetInt}"),
                    )
                }
            }
            OutlinedTextField(
                value = uiState.weeklyGoalInput,
                onValueChange = callbacks.onWeeklyGoalChanged,
                label = { Text("Weekly goal ($unitLabel)") },
                isError = uiState.weeklyGoalError != null,
                supportingText = uiState.weeklyGoalError?.let { err -> { Text(err) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("general_weekly_goal_input"),
            )
        }

        HorizontalDivider()

        // Auto-Pause
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto-Pause",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Automatically pause recording when stopped",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.autoPauseEnabled,
                    onCheckedChange = callbacks.onAutoPauseEnabledChanged,
                    modifier = Modifier.testTag("general_auto_pause_switch"),
                )
            }

            Text(
                text = "Auto-Pause Speed Threshold",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GeneralSettingsViewModel.AUTO_PAUSE_SPEED_PRESETS_MPS.forEach { speed ->
                    val tagSuffix = String.format(Locale.ROOT, "%.1f", speed).replace('.', '_')
                    FilterChip(
                        enabled = settings.autoPauseEnabled,
                        selected = kotlin.math.abs(settings.autoPauseSpeedThresholdMps - speed) < 0.05f,
                        onClick = { callbacks.onAutoPauseSpeedSelected(speed) },
                        label = { Text(String.format(Locale.ROOT, "%.1f m/s", speed)) },
                        modifier = Modifier.testTag("general_auto_pause_speed_$tagSuffix"),
                    )
                }
            }
        }

        HorizontalDivider()

        // Keep Screen On While Recording
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Keep Screen On While Recording",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Prevent display sleep during active runs",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = settings.keepScreenOnWhileRecording,
                onCheckedChange = callbacks.onKeepScreenOnChanged,
                modifier = Modifier.testTag("general_keep_screen_on_switch"),
            )
        }

        HorizontalDivider()

        // Battery Optimization Check
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (uiState.isIgnoringBatteryOptimizations) {
                    MaterialTheme.colorScheme.surfaceContainerLow
                } else {
                    MaterialTheme.colorScheme.tertiaryContainer
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("general_battery_card"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = if (uiState.isIgnoringBatteryOptimizations) {
                        Icons.Rounded.BatteryChargingFull
                    } else {
                        Icons.Rounded.BatteryAlert
                    },
                    contentDescription = null,
                    tint = if (uiState.isIgnoringBatteryOptimizations) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    },
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (uiState.isIgnoringBatteryOptimizations) {
                            "Battery Optimization: Unrestricted"
                        } else {
                            "Battery Optimization: Optimized"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (uiState.isIgnoringBatteryOptimizations) {
                            "Background GPS is unrestricted for reliable long runs."
                        } else {
                            "Allow unrestricted battery usage so Android doesn't pause GPS."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = callbacks.onOpenBatterySettings,
                    modifier = Modifier.testTag("general_battery_opt_btn"),
                ) {
                    Text(if (uiState.isIgnoringBatteryOptimizations) "Review" else "Allow")
                }
            }
        }
    }
}
