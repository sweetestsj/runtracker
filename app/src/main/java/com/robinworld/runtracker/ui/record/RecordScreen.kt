package com.robinworld.runtracker.ui.record

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.robinworld.runtracker.data.db.RunType
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.domain.metrics.UnitFormatter
import com.robinworld.runtracker.domain.tracking.RunFormatters
import com.robinworld.runtracker.domain.tracking.RunSessionState
import com.robinworld.runtracker.domain.weather.WeatherLoadState
import com.robinworld.runtracker.service.BatteryOptimizationHelper
import com.robinworld.runtracker.service.GpsLockStatus
import com.robinworld.runtracker.service.PostRunSummaryUiState
import com.robinworld.runtracker.service.RecoverableRunPrompt
import com.robinworld.runtracker.ui.components.IntervalSplitsCard
import com.robinworld.runtracker.ui.components.MetricInfoDialog
import com.robinworld.runtracker.ui.components.MetricInfoType
import com.robinworld.runtracker.ui.components.MetricLabelWithInfo
import com.robinworld.runtracker.ui.components.RouteMapCanvas
import com.robinworld.runtracker.ui.components.WeatherWindCard
import com.robinworld.runtracker.ui.navigation.TopLevelDestination
import com.robinworld.runtracker.ui.settings.AudioCueSettingsViewModel
import java.util.Locale
import kotlin.math.roundToInt

data class RecordScreenCallbacks(
    val onStartRun: () -> Unit = {},
    val onPauseRun: () -> Unit = {},
    val onResumeRun: () -> Unit = {},
    val onFinishRun: () -> Unit = {},
    val onToggleMuteAudioCues: () -> Unit = {},
    val onAutoPauseChanged: (Boolean) -> Unit = {},
    val onSelectPreRunShoe: (Long?) -> Unit = {},
    val onApplyQuickCueConfig: (CueTriggerMode, Int?, Int?) -> Unit = { _, _, _ -> },
    val onOpenFullAudioSettings: () -> Unit = {},
    val onResumeRecoveredRun: (Long) -> Unit = {},
    val onFinishRecoveredRun: (Long) -> Unit = {},
    val onDiscardRecoveredRun: (Long) -> Unit = {},
    val onPostRunTitleChanged: (String) -> Unit = {},
    val onPostRunTypeSelected: (RunType) -> Unit = {},
    val onPostRunShoeSelected: (Long?) -> Unit = {},
    val onPostRunNotesChanged: (String) -> Unit = {},
    val onSaveRun: () -> Unit = {},
    val onDiscardRun: () -> Unit = {},
    val onRequestPermissions: () -> Unit = {},
    val onOpenBatterySettings: () -> Unit = {},
)

@Composable
fun RecordRoute(
    onOpenAudioCueSettings: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RecordViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    fun refreshEnvironment() {
        viewModel.refreshEnvironmentStatus(
            hasLocationPermission = hasLocationPermissions(context),
            hasNotificationPermission = hasNotificationPermission(context),
            isIgnoringBatteryOptimizations = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context),
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshEnvironment()
    }

    LaunchedEffect(Unit) {
        refreshEnvironment()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshEnvironment()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    RecordScreen(
        uiState = uiState,
        callbacks = RecordScreenCallbacks(
            onStartRun = {
                if (hasLocationPermissions(context)) {
                    viewModel.startRun()
                } else {
                    permissionLauncher.launch(requiredTrackingPermissions())
                }
            },
            onPauseRun = viewModel::pauseRun,
            onResumeRun = viewModel::resumeRun,
            onFinishRun = viewModel::finishRun,
            onToggleMuteAudioCues = viewModel::toggleMuteAudioCues,
            onAutoPauseChanged = viewModel::setAutoPauseEnabled,
            onSelectPreRunShoe = viewModel::selectPreRunShoe,
            onApplyQuickCueConfig = viewModel::applyQuickCueConfig,
            onOpenFullAudioSettings = onOpenAudioCueSettings,
            onResumeRecoveredRun = { runId ->
                if (hasLocationPermissions(context)) {
                    viewModel.resumeRecoveredRun(runId)
                } else {
                    permissionLauncher.launch(requiredTrackingPermissions())
                }
            },
            onFinishRecoveredRun = viewModel::finishRecoveredRun,
            onDiscardRecoveredRun = viewModel::discardRecoveredRun,
            onPostRunTitleChanged = viewModel::onPostRunTitleChanged,
            onPostRunTypeSelected = viewModel::onPostRunTypeSelected,
            onPostRunShoeSelected = viewModel::onPostRunShoeSelected,
            onPostRunNotesChanged = viewModel::onPostRunNotesChanged,
            onSaveRun = viewModel::saveRun,
            onDiscardRun = viewModel::discardRun,
            onRequestPermissions = { permissionLauncher.launch(requiredTrackingPermissions()) },
            onOpenBatterySettings = {
                BatteryOptimizationHelper.launchBatteryOptimizationSettings(context)
            },
        ),
        modifier = modifier,
    )
}

@Composable
fun RecordScreen(
    uiState: RecordUiState,
    callbacks: RecordScreenCallbacks,
    modifier: Modifier = Modifier,
) {
    val live = uiState.live
    val view = LocalView.current
    val isActivelyRecording = live.sessionState == RunSessionState.RECORDING ||
        live.sessionState == RunSessionState.PAUSED ||
        live.sessionState == RunSessionState.AUTO_PAUSED

    DisposableEffect(isActivelyRecording, live.settings.keepScreenOnWhileRecording, view) {
        view.keepScreenOn = isActivelyRecording && live.settings.keepScreenOnWhileRecording
        onDispose {
            view.keepScreenOn = false
        }
    }

    var showQuickCuePicker by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag(TopLevelDestination.TRACK.screenTestTag),
    ) {
        val postRun = live.postRunSummary
        when {
            postRun != null -> {
                PostRunSaveView(
                    postRun = postRun,
                    uiState = uiState,
                    callbacks = callbacks,
                )
            }
            isActivelyRecording -> {
                ActiveRecordingView(
                    uiState = uiState,
                    callbacks = callbacks,
                )
            }
            else -> {
                PreRunView(
                    uiState = uiState,
                    callbacks = callbacks,
                    onOpenQuickCuePicker = { showQuickCuePicker = true },
                )
            }
        }

        val recoverable = live.recoverableRun
        if (recoverable != null && !isActivelyRecording && postRun == null) {
            CrashRecoveryDialog(
                prompt = recoverable,
                unit = live.settings.distanceUnit,
                onResume = { callbacks.onResumeRecoveredRun(recoverable.runId) },
                onFinishAndSave = { callbacks.onFinishRecoveredRun(recoverable.runId) },
                onDiscard = { callbacks.onDiscardRecoveredRun(recoverable.runId) },
            )
        }

        if (showQuickCuePicker) {
            AudioCueQuickPickerDialog(
                settings = live.settings,
                onDismiss = { showQuickCuePicker = false },
                onApply = { mode, dist, time ->
                    callbacks.onApplyQuickCueConfig(mode, dist, time)
                    showQuickCuePicker = false
                },
                onOpenFullSettings = {
                    showQuickCuePicker = false
                    callbacks.onOpenFullAudioSettings()
                },
            )
        }
    }
}

@Composable
private fun PreRunView(
    uiState: RecordUiState,
    callbacks: RecordScreenCallbacks,
    onOpenQuickCuePicker: () -> Unit,
) {
    val live = uiState.live
    val settings = live.settings
    var showShoeMenu by remember { mutableStateOf(false) }
    val selectedShoeName = uiState.activeShoes
        .firstOrNull { it.id == live.selectedShoeId }
        ?.name
        ?: "No shoe"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("record_pre_run_view"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Record Run",
                style = MaterialTheme.typography.headlineMedium,
            )
            GpsStatusChip(
                status = live.gpsLockStatus,
                accuracyMeters = live.preRunAccuracyMeters,
            )
        }

        if (!uiState.hasLocationPermission || !uiState.hasNotificationPermission) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("permission_banner"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (!uiState.hasLocationPermission) {
                            "Location permission is required to record GPS routes."
                        } else {
                            "Notification permission keeps live run controls visible."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Button(
                        onClick = callbacks.onRequestPermissions,
                        modifier = Modifier.testTag("grant_permissions_btn"),
                    ) {
                        Text("Grant Permissions")
                    }
                }
            }
        }

        if (!uiState.isIgnoringBatteryOptimizations) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("battery_optimization_card"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BatteryAlert,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Background GPS reliability",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            text = "Set battery usage to Unrestricted so Android does not pause GPS.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                    TextButton(
                        onClick = callbacks.onOpenBatterySettings,
                        modifier = Modifier.testTag("battery_opt_btn"),
                    ) {
                        Text("Allow")
                    }
                }
            }
        }

        RouteMapCanvas(
            points = emptyList(),
            currentLocation = live.preRunLocation,
            emptyStateText = when (live.gpsLockStatus) {
                GpsLockStatus.PERMISSION_REQUIRED -> "Grant location permission for GPS preview"
                GpsLockStatus.SEARCHING -> "Acquiring GPS signal..."
                GpsLockStatus.POOR_SIGNAL, GpsLockStatus.READY -> "GPS position locked"
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
        )

        // Audio Cue summary chip + Shoe selector
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssistChip(
                onClick = onOpenQuickCuePicker,
                label = {
                    Text(
                        text = RunFormatters.formatCueSummary(settings),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (settings.audioCuesEnabled && settings.cueTriggerMode != CueTriggerMode.OFF) {
                            Icons.AutoMirrored.Rounded.VolumeUp
                        } else {
                            Icons.AutoMirrored.Rounded.VolumeOff
                        },
                        contentDescription = null,
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("audio_cue_summary_chip"),
            )

            Box {
                AssistChip(
                    onClick = { showShoeMenu = true },
                    label = { Text(selectedShoeName) },
                    modifier = Modifier.testTag("pre_run_shoe_selector"),
                )
                DropdownMenu(
                    expanded = showShoeMenu,
                    onDismissRequest = { showShoeMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("No shoe") },
                        onClick = {
                            callbacks.onSelectPreRunShoe(null)
                            showShoeMenu = false
                        },
                    )
                    uiState.activeShoes.forEach { shoe ->
                        DropdownMenuItem(
                            text = { Text(shoe.name) },
                            onClick = {
                                callbacks.onSelectPreRunShoe(shoe.id)
                                showShoeMenu = false
                            },
                        )
                    }
                }
            }
        }

        Button(
            onClick = callbacks.onStartRun,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .testTag("start_run_btn"),
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                modifier = Modifier.padding(end = 8.dp),
            )
            Text(
                text = "Start Run",
                style = MaterialTheme.typography.titleMedium,
            )
        }

        // Auto-Pause quick toggle
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            modifier = Modifier.testTag("pre_run_auto_pause_card"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto-Pause",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = "Automatically pause when stopped",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.autoPauseEnabled,
                    onCheckedChange = callbacks.onAutoPauseChanged,
                    modifier = Modifier.testTag("pre_run_auto_pause_switch"),
                )
            }
        }
    }
}

@Composable
private fun ActiveRecordingView(
    uiState: RecordUiState,
    callbacks: RecordScreenCallbacks,
) {
    val live = uiState.live
    val snap = live.snapshot
    val unit = live.settings.distanceUnit

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("record_active_view"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (live.sessionState) {
                RunSessionState.AUTO_PAUSED -> {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.testTag("auto_paused_badge"),
                    ) {
                        Text(
                            text = "AUTO-PAUSED",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                RunSessionState.PAUSED -> {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.testTag("paused_badge"),
                    ) {
                        Text(
                            text = "PAUSED",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                else -> {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.testTag("recording_badge"),
                    ) {
                        Text(
                            text = "RECORDING",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = callbacks.onToggleMuteAudioCues,
                modifier = Modifier.testTag("mute_cues_btn"),
            ) {
                Icon(
                    imageVector = if (live.isAudioMuted) {
                        Icons.AutoMirrored.Rounded.VolumeOff
                    } else {
                        Icons.AutoMirrored.Rounded.VolumeUp
                    },
                    contentDescription = null,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Text(if (live.isAudioMuted) "Muted" else "Mute Cues")
            }
        }

        // High-contrast hero metrics
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    HeroMetric(
                        label = "Distance (${RunFormatters.unitLabel(unit)})",
                        value = RunFormatters.formatDistanceValue(snap.distanceMeters, unit),
                        testTag = "active_distance_value",
                        modifier = Modifier.weight(1f),
                    )
                    HeroMetric(
                        label = "Moving Time",
                        value = RunFormatters.formatDurationClock(snap.movingTimeMs),
                        testTag = "active_moving_time_value",
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    SecondaryMetric(
                        label = "Current Pace",
                        value = RunFormatters.formatPaceWithUnit(snap.currentPaceSecPerKm, unit),
                        testTag = "active_current_pace_value",
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryMetric(
                        label = "Avg Pace",
                        value = RunFormatters.formatPaceWithUnit(snap.avgPaceSecPerKm, unit),
                        testTag = "active_avg_pace_value",
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryMetric(
                        label = "Elev Gain",
                        value = RunFormatters.formatElevationGain(snap.elevationGainMeters, unit),
                        testTag = "active_elevation_gain_value",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        RouteMapCanvas(
            points = snap.routePoints,
            currentLocation = snap.lastPoint?.let {
                com.robinworld.runtracker.domain.gps.LatLon(it.latitude, it.longitude)
            },
            emptyStateText = "Waiting for GPS route...",
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val isPaused = live.sessionState == RunSessionState.PAUSED
            Button(
                onClick = if (isPaused) callbacks.onResumeRun else callbacks.onPauseRun,
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .testTag("pause_resume_btn"),
            ) {
                Icon(
                    imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    contentDescription = null,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Text(if (isPaused) "Resume" else "Pause")
            }

            Button(
                onClick = callbacks.onFinishRun,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .testTag("finish_run_btn"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Stop,
                    contentDescription = null,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Text("Finish")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PostRunSaveView(
    postRun: PostRunSummaryUiState,
    uiState: RecordUiState,
    callbacks: RecordScreenCallbacks,
) {
    val unit = uiState.live.settings.distanceUnit
    var showShoeMenu by remember { mutableStateOf(false) }
    var activeMetricInfo by remember { mutableStateOf<MetricInfoType?>(null) }
    val selectedShoeName = uiState.activeShoes
        .firstOrNull { it.id == uiState.draftShoeId }
        ?.name
        ?: "No shoe"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("record_post_run_view"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Run Summary",
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
            )
            Button(
                onClick = callbacks.onSaveRun,
                modifier = Modifier
                    .height(44.dp)
                    .testTag("post_run_save_btn"),
            ) {
                Text("Save Run")
            }
        }

        HorizontalDivider()

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Summary Panel at the very top (including embedded Weather & Wind strip)
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("post_run_summary_panel"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        SecondaryMetric(
                            label = "Distance",
                            value = RunFormatters.formatDistanceWithUnit(postRun.distanceMeters, unit),
                            testTag = "post_run_distance",
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryMetric(
                            label = "Moving Time",
                            value = RunFormatters.formatDurationClock(postRun.movingTimeMs),
                            testTag = "post_run_moving_time",
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryMetric(
                            label = "Avg Pace",
                            value = RunFormatters.formatPaceWithUnit(postRun.avgPaceSecPerKm, unit),
                            testTag = "post_run_avg_pace",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        SecondaryMetric(
                            label = "Elev Gain",
                            value = RunFormatters.formatElevationGain(postRun.elevationGainMeters, unit),
                            testTag = "post_run_elev",
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryMetricWithInfo(
                            label = "NGP",
                            value = RunFormatters.formatPaceWithUnit(postRun.ngpSecPerKm, unit),
                            testTag = "post_run_ngp",
                            infoTestTag = "post_run_ngp_info_btn",
                            onInfoClick = { activeMetricInfo = MetricInfoType.NGP },
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryMetricWithInfo(
                            label = "rTSS",
                            value = UnitFormatter.formatRtss(postRun.rtss),
                            testTag = "post_run_rtss",
                            infoTestTag = "post_run_rtss_info_btn",
                            onInfoClick = { activeMetricInfo = MetricInfoType.RTSS },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (postRun.weatherState != WeatherLoadState.Idle) {
                        HorizontalDivider()
                        WeatherWindCard(
                            weatherState = postRun.weatherState,
                            unit = unit,
                            runBearingDeg = postRun.runBearingDeg,
                            embedded = true,
                        )
                    }
                }
            }

            // 2. Every 500m Stats Panel right below Summary
            IntervalSplitsCard(
                splits = postRun.intervalSplits500m,
                unit = unit,
            )

            // 3. Route Map
            RouteMapCanvas(
                points = postRun.routePoints,
                emptyStateText = "No GPS route recorded",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp),
            )

            // 4. New PRs Banner
            if (postRun.newPrs.isNotEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("post_run_new_prs_banner"),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EmojiEvents,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Column {
                            Text(
                                text = "New Personal Records!",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            val prListText = postRun.newPrs.joinToString(" • ") { pr ->
                                "${pr.distanceKey}: ${RunFormatters.formatDurationClock(pr.durationMs)}"
                            }
                            Text(
                                text = prListText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = uiState.draftTitle,
                onValueChange = callbacks.onPostRunTitleChanged,
                label = { Text("Run Title") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("post_run_title_input"),
            )

            Text(
                text = "Run Type",
                style = MaterialTheme.typography.labelLarge,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RunType.entries.forEach { type ->
                    FilterChip(
                        selected = uiState.draftRunType == type,
                        onClick = { callbacks.onPostRunTypeSelected(type) },
                        label = {
                            Text(
                                type.name.lowercase(Locale.ROOT).replaceFirstChar {
                                    it.titlecase(Locale.ROOT)
                                },
                            )
                        },
                        modifier = Modifier.testTag("post_run_type_${type.name}"),
                    )
                }
            }

            Box {
                OutlinedButton(
                    onClick = { showShoeMenu = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("post_run_shoe_selector"),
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
                            callbacks.onPostRunShoeSelected(null)
                            showShoeMenu = false
                        },
                    )
                    uiState.activeShoes.forEach { shoe ->
                        DropdownMenuItem(
                            text = { Text(shoe.name) },
                            onClick = {
                                callbacks.onPostRunShoeSelected(shoe.id)
                                showShoeMenu = false
                            },
                        )
                    }
                }
            }

            OutlinedTextField(
                value = uiState.draftNotes,
                onValueChange = callbacks.onPostRunNotesChanged,
                label = { Text("Notes") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("post_run_notes_input"),
            )

            OutlinedButton(
                onClick = callbacks.onDiscardRun,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("post_run_discard_btn"),
            ) {
                Text("Discard")
            }
        }
    }

    activeMetricInfo?.let { infoType ->
        MetricInfoDialog(
            infoType = infoType,
            onDismiss = { activeMetricInfo = null },
        )
    }
}

@Composable
private fun CrashRecoveryDialog(
    prompt: RecoverableRunPrompt,
    unit: DistanceUnit,
    onResume: () -> Unit,
    onFinishAndSave: () -> Unit,
    onDiscard: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        modifier = Modifier.testTag("crash_recovery_dialog"),
        title = { Text("Unfinished Run Found") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "We found an unfinished run with " +
                        "${RunFormatters.formatDistanceWithUnit(prompt.distanceMeters, unit)} " +
                        "in ${RunFormatters.formatDurationClock(prompt.movingTimeMs)}.",
                )
                Text(
                    text = "Would you like to resume tracking, finish and save it, or discard it?",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onResume,
                modifier = Modifier.testTag("crash_resume_btn"),
            ) {
                Text("Resume")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = onDiscard,
                    modifier = Modifier.testTag("crash_discard_btn"),
                ) {
                    Text("Discard")
                }
                TextButton(
                    onClick = onFinishAndSave,
                    modifier = Modifier.testTag("crash_finish_save_btn"),
                ) {
                    Text("Finish & Save")
                }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioCueQuickPickerDialog(
    settings: UserSettings,
    onDismiss: () -> Unit,
    onApply: (CueTriggerMode, Int?, Int?) -> Unit,
    onOpenFullSettings: () -> Unit,
) {
    var mode by remember(settings) {
        mutableStateOf(
            if (settings.audioCuesEnabled) settings.cueTriggerMode else CueTriggerMode.OFF,
        )
    }
    var distanceInput by remember(settings) {
        mutableStateOf(settings.cueDistanceIntervalMeters.toString())
    }
    var timeInput by remember(settings) {
        mutableStateOf(settings.cueTimeIntervalSeconds.toString())
    }
    var inputError by remember(settings, mode) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("quick_cue_picker_dialog"),
        title = { Text("Audio Cue Cadence") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = mode == CueTriggerMode.DISTANCE,
                        onClick = {
                            mode = CueTriggerMode.DISTANCE
                            inputError = null
                        },
                        label = { Text("Every N m") },
                        modifier = Modifier.testTag("quick_cue_mode_distance"),
                    )
                    FilterChip(
                        selected = mode == CueTriggerMode.TIME,
                        onClick = {
                            mode = CueTriggerMode.TIME
                            inputError = null
                        },
                        label = { Text("Every N s") },
                        modifier = Modifier.testTag("quick_cue_mode_time"),
                    )
                    FilterChip(
                        selected = mode == CueTriggerMode.OFF,
                        onClick = {
                            mode = CueTriggerMode.OFF
                            inputError = null
                        },
                        label = { Text("Off") },
                        modifier = Modifier.testTag("quick_cue_mode_off"),
                    )
                }

                if (mode == CueTriggerMode.DISTANCE) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioCueSettingsViewModel.DISTANCE_PRESETS_METERS.forEach { preset ->
                            FilterChip(
                                selected = distanceInput == preset.toString(),
                                onClick = {
                                    distanceInput = preset.toString()
                                    inputError = null
                                },
                                label = { Text("${preset}m") },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = distanceInput,
                        onValueChange = {
                            distanceInput = it
                            inputError = null
                        },
                        label = { Text("Meters") },
                        isError = inputError != null,
                        supportingText = inputError?.let { err -> { Text(err) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_cue_custom_input"),
                    )
                } else if (mode == CueTriggerMode.TIME) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioCueSettingsViewModel.TIME_PRESETS_SECONDS.forEach { preset ->
                            FilterChip(
                                selected = timeInput == preset.toString(),
                                onClick = {
                                    timeInput = preset.toString()
                                    inputError = null
                                },
                                label = { Text("${preset}s") },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = timeInput,
                        onValueChange = {
                            timeInput = it
                            inputError = null
                        },
                        label = { Text("Seconds") },
                        isError = inputError != null,
                        supportingText = inputError?.let { err -> { Text(err) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_cue_custom_input"),
                    )
                }

                TextButton(
                    onClick = onOpenFullSettings,
                    modifier = Modifier.testTag("quick_cue_full_settings_btn"),
                ) {
                    Text("Full Audio Cue Settings")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when (mode) {
                        CueTriggerMode.DISTANCE -> {
                            val parsed = distanceInput.trim().toIntOrNull()
                            if (parsed == null || parsed < 1) {
                                inputError = "Enter an integer >= 1"
                            } else {
                                onApply(CueTriggerMode.DISTANCE, parsed, null)
                            }
                        }
                        CueTriggerMode.TIME -> {
                            val parsed = timeInput.trim().toIntOrNull()
                            if (parsed == null || parsed < 1) {
                                inputError = "Enter an integer >= 1"
                            } else {
                                onApply(CueTriggerMode.TIME, null, parsed)
                            }
                        }
                        CueTriggerMode.OFF -> {
                            onApply(CueTriggerMode.OFF, null, null)
                        }
                    }
                },
                modifier = Modifier.testTag("quick_cue_apply_btn"),
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun GpsStatusChip(
    status: GpsLockStatus,
    accuracyMeters: Float?,
) {
    val (label, containerColor, contentColor) = when (status) {
        GpsLockStatus.PERMISSION_REQUIRED -> Triple(
            "No Permission",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        GpsLockStatus.SEARCHING -> Triple(
            "Searching GPS",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        GpsLockStatus.POOR_SIGNAL -> Triple(
            "Weak GPS (±${accuracyMeters?.roundToInt() ?: "?"}m)",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
        )
        GpsLockStatus.READY -> Triple(
            "GPS Ready (±${accuracyMeters?.roundToInt() ?: "?"}m)",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }

    Surface(
        color = containerColor,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .semantics(mergeDescendants = true) {}
            .testTag("gps_status_badge"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.GpsFixed,
                contentDescription = null,
                tint = contentColor,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
            )
        }
    }
}

@Composable
private fun HeroMetric(
    label: String,
    value: String,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun SecondaryMetric(
    label: String,
    value: String,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun SecondaryMetricWithInfo(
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
            labelStyle = MaterialTheme.typography.labelMedium,
            onInfoClick = onInfoClick,
            infoTestTag = infoTestTag,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag(testTag),
        )
    }
}

private fun hasLocationPermissions(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

private fun hasNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED
}

private fun requiredTrackingPermissions(): Array<String> {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
        )
    } else {
        arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }
}
