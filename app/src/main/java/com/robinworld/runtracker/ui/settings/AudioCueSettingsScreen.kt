package com.robinworld.runtracker.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.robinworld.runtracker.data.audio.InstalledVoicePack
import com.robinworld.runtracker.data.prefs.CueMusicBehavior
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.data.prefs.VoiceGender
import com.robinworld.runtracker.data.prefs.VoiceTone
import com.robinworld.runtracker.domain.audio.CuePhraseFormatter
import com.robinworld.runtracker.domain.audio.CueVolumePolicy
import com.robinworld.runtracker.service.VoiceCueSpeaker
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class AudioCueSettingsCallbacks(
    val onAudioCuesEnabledChanged: (Boolean) -> Unit = {},
    val onTriggerModeSelected: (CueTriggerMode) -> Unit = {},
    val onDistancePresetSelected: (Int) -> Unit = {},
    val onCustomDistanceChanged: (String) -> Unit = {},
    val onTimePresetSelected: (Int) -> Unit = {},
    val onCustomTimeChanged: (String) -> Unit = {},
    val onSpeakDistanceChanged: (Boolean) -> Unit = {},
    val onSpeakDurationChanged: (Boolean) -> Unit = {},
    val onSpeakIntervalPaceChanged: (Boolean) -> Unit = {},
    val onSpeakAvgPaceChanged: (Boolean) -> Unit = {},
    val onSpeakCurrentPaceChanged: (Boolean) -> Unit = {},
    val onSpeakElevationGainChanged: (Boolean) -> Unit = {},
    val onSpeakRunEventsChanged: (Boolean) -> Unit = {},
    val onSpeechRateChanged: (Float) -> Unit = {},
    val onCueVolumeChanged: (Float) -> Unit = {},
    val onMusicBehaviorSelected: (CueMusicBehavior) -> Unit = {},
    val onVoiceGenderSelected: (VoiceGender) -> Unit = {},
    val onVoiceToneSelected: (VoiceTone) -> Unit = {},
    val onWarmupRampEnabledChanged: (Boolean) -> Unit = {},
    val onImportVoicePackClick: () -> Unit = {},
    val onSelectVoicePack: (String?) -> Unit = {},
    val onDeleteVoicePack: (String) -> Unit = {},
    val onDismissVoicePackFeedback: () -> Unit = {},
    val onTestCueClicked: () -> Unit = {},
)

@Composable
fun AudioCueSettingsRoute(
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: AudioCueSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val importVoicePackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importVoicePack { context.contentResolver.openInputStream(uri) }
        }
    }

    AudioCueSettingsScreen(
        uiState = uiState,
        callbacks = AudioCueSettingsCallbacks(
            onAudioCuesEnabledChanged = viewModel::setAudioCuesEnabled,
            onTriggerModeSelected = viewModel::setCueTriggerMode,
            onDistancePresetSelected = viewModel::selectDistancePreset,
            onCustomDistanceChanged = viewModel::onCustomDistanceInputChanged,
            onTimePresetSelected = viewModel::selectTimePreset,
            onCustomTimeChanged = viewModel::onCustomTimeInputChanged,
            onSpeakDistanceChanged = viewModel::setCueSpeakDistance,
            onSpeakDurationChanged = viewModel::setCueSpeakDuration,
            onSpeakIntervalPaceChanged = viewModel::setCueSpeakIntervalPace,
            onSpeakAvgPaceChanged = viewModel::setCueSpeakAvgPace,
            onSpeakCurrentPaceChanged = viewModel::setCueSpeakCurrentPace,
            onSpeakElevationGainChanged = viewModel::setCueSpeakElevationGain,
            onSpeakRunEventsChanged = viewModel::setCueSpeakRunEvents,
            onSpeechRateChanged = viewModel::setCueSpeechRate,
            onCueVolumeChanged = viewModel::setCueVolume,
            onMusicBehaviorSelected = viewModel::setCueMusicBehavior,
            onVoiceGenderSelected = viewModel::setCueVoiceGender,
            onVoiceToneSelected = viewModel::setCueVoiceTone,
            onWarmupRampEnabledChanged = viewModel::setCueWarmupRampEnabled,
            onImportVoicePackClick = {
                importVoicePackLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
            },
            onSelectVoicePack = viewModel::selectVoicePack,
            onDeleteVoicePack = viewModel::deleteVoicePack,
            onDismissVoicePackFeedback = viewModel::clearVoicePackFeedback,
            onTestCueClicked = viewModel::testCue,
        ),
        onNavigateBack = onNavigateBack,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AudioCueSettingsScreen(
    uiState: AudioCueSettingsUiState,
    callbacks: AudioCueSettingsCallbacks,
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.voicePackMessage, uiState.voicePackError) {
        val text = uiState.voicePackError ?: uiState.voicePackMessage
        if (text != null) {
            snackbarHostState.showSnackbar(text)
            callbacks.onDismissVoicePackFeedback()
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_audio_cue_settings"),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Audio Cue Settings") },
                navigationIcon = {
                    if (onNavigateBack != null) {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("audio_cue_back_btn"),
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
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.testTag("audio_cue_loading"))
                }
            }
            is UserSettingsLoadState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Unable to load audio cue settings.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            is UserSettingsLoadState.Ready -> {
                AudioCueSettingsContent(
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
private fun AudioCueSettingsContent(
    settings: UserSettings,
    uiState: AudioCueSettingsUiState,
    callbacks: AudioCueSettingsCallbacks,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Master toggle
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Voice Audio Cues",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Spoken distance, pace, and run event updates",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.audioCuesEnabled,
                    onCheckedChange = callbacks.onAudioCuesEnabledChanged,
                    modifier = Modifier.testTag("audio_cue_master_switch"),
                )
            }
        }

        // Trigger mode
        Text(
            text = "Trigger Cadence",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = settings.cueTriggerMode == CueTriggerMode.DISTANCE,
                onClick = { callbacks.onTriggerModeSelected(CueTriggerMode.DISTANCE) },
                enabled = settings.audioCuesEnabled,
                label = { Text("Every N meters") },
                modifier = Modifier.testTag("cue_mode_distance"),
            )
            FilterChip(
                selected = settings.cueTriggerMode == CueTriggerMode.TIME,
                onClick = { callbacks.onTriggerModeSelected(CueTriggerMode.TIME) },
                enabled = settings.audioCuesEnabled,
                label = { Text("Every N seconds") },
                modifier = Modifier.testTag("cue_mode_time"),
            )
            FilterChip(
                selected = settings.cueTriggerMode == CueTriggerMode.OFF,
                onClick = { callbacks.onTriggerModeSelected(CueTriggerMode.OFF) },
                enabled = settings.audioCuesEnabled,
                label = { Text("Off") },
                modifier = Modifier.testTag("cue_mode_off"),
            )
        }

        if (settings.audioCuesEnabled && settings.cueTriggerMode == CueTriggerMode.DISTANCE) {
            Text(
                text = "Distance Interval (meters)",
                style = MaterialTheme.typography.labelLarge,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AudioCueSettingsViewModel.DISTANCE_PRESETS_METERS.forEach { preset ->
                    FilterChip(
                        selected = settings.cueDistanceIntervalMeters == preset,
                        onClick = { callbacks.onDistancePresetSelected(preset) },
                        label = { Text("${preset}m") },
                        modifier = Modifier.testTag("cue_distance_preset_$preset"),
                    )
                }
            }
            OutlinedTextField(
                value = uiState.customDistanceInput,
                onValueChange = callbacks.onCustomDistanceChanged,
                label = { Text("Custom interval (meters)") },
                isError = uiState.customDistanceError != null,
                supportingText = uiState.customDistanceError?.let { err -> { Text(err) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cue_custom_distance_input"),
            )
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = settings.audioCuesEnabled) {
                            callbacks.onWarmupRampEnabledChanged(!settings.cueWarmupRampEnabled)
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "First 500m Pacing Ramp",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = "Report at 0.1, 0.2, 0.3, 0.4, 0.5 km, then every ${settings.cueDistanceIntervalMeters}m",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("cue_warmup_ramp_subtitle"),
                        )
                    }
                    Switch(
                        checked = settings.cueWarmupRampEnabled,
                        onCheckedChange = callbacks.onWarmupRampEnabledChanged,
                        enabled = settings.audioCuesEnabled,
                        modifier = Modifier.testTag("cue_warmup_ramp_switch"),
                    )
                }
            }
        } else if (settings.audioCuesEnabled && settings.cueTriggerMode == CueTriggerMode.TIME) {
            Text(
                text = "Time Interval (seconds)",
                style = MaterialTheme.typography.labelLarge,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AudioCueSettingsViewModel.TIME_PRESETS_SECONDS.forEach { preset ->
                    FilterChip(
                        selected = settings.cueTimeIntervalSeconds == preset,
                        onClick = { callbacks.onTimePresetSelected(preset) },
                        label = { Text("${preset}s") },
                        modifier = Modifier.testTag("cue_time_preset_$preset"),
                    )
                }
            }
            OutlinedTextField(
                value = uiState.customTimeInput,
                onValueChange = callbacks.onCustomTimeChanged,
                label = { Text("Custom interval (seconds)") },
                isError = uiState.customTimeError != null,
                supportingText = uiState.customTimeError?.let { err -> { Text(err) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cue_custom_time_input"),
            )
        }

        HorizontalDivider()

        // Spoken fields
        Text(
            text = "Spoken Fields",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )

        SpokenFieldCheckboxRow(
            label = "Distance",
            checked = settings.cueSpeakDistance,
            enabled = settings.audioCuesEnabled,
            testTag = "cue_field_distance",
            onCheckedChange = callbacks.onSpeakDistanceChanged,
        )
        SpokenFieldCheckboxRow(
            label = "Duration",
            checked = settings.cueSpeakDuration,
            enabled = settings.audioCuesEnabled,
            testTag = "cue_field_duration",
            onCheckedChange = callbacks.onSpeakDurationChanged,
        )
        SpokenFieldCheckboxRow(
            label = "Interval Pace",
            checked = settings.cueSpeakIntervalPace,
            enabled = settings.audioCuesEnabled,
            testTag = "cue_field_interval_pace",
            onCheckedChange = callbacks.onSpeakIntervalPaceChanged,
        )
        SpokenFieldCheckboxRow(
            label = "Average Pace",
            checked = settings.cueSpeakAvgPace,
            enabled = settings.audioCuesEnabled,
            testTag = "cue_field_avg_pace",
            onCheckedChange = callbacks.onSpeakAvgPaceChanged,
        )
        SpokenFieldCheckboxRow(
            label = "Current Pace",
            checked = settings.cueSpeakCurrentPace,
            enabled = settings.audioCuesEnabled,
            testTag = "cue_field_current_pace",
            onCheckedChange = callbacks.onSpeakCurrentPaceChanged,
        )
        SpokenFieldCheckboxRow(
            label = "Elevation Gain",
            checked = settings.cueSpeakElevationGain,
            enabled = settings.audioCuesEnabled,
            testTag = "cue_field_elevation_gain",
            onCheckedChange = callbacks.onSpeakElevationGainChanged,
        )
        SpokenFieldCheckboxRow(
            label = "Run Events (Start / Pause / Resume / Finish)",
            checked = settings.cueSpeakRunEvents,
            enabled = settings.audioCuesEnabled,
            testTag = "cue_field_run_events",
            onCheckedChange = callbacks.onSpeakRunEventsChanged,
        )

        HorizontalDivider()

        // Voice & Tone card
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("cue_voice_tone_card"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Voice & Tone",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )

                Text(
                    text = "Voice",
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VoiceGender.entries.forEach { gender ->
                        FilterChip(
                            selected = settings.cueVoiceGender == gender,
                            onClick = { callbacks.onVoiceGenderSelected(gender) },
                            enabled = settings.audioCuesEnabled,
                            label = { Text(gender.displayLabel()) },
                            modifier = Modifier.testTag("cue_voice_gender_${gender.name.lowercase(Locale.ROOT)}"),
                        )
                    }
                }

                Text(
                    text = "Tone",
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VoiceTone.entries.forEach { tone ->
                        FilterChip(
                            selected = settings.cueVoiceTone == tone,
                            onClick = { callbacks.onVoiceToneSelected(tone) },
                            enabled = settings.audioCuesEnabled,
                            label = { Text(tone.displayLabel()) },
                            modifier = Modifier.testTag("cue_voice_tone_${tone.name.lowercase(Locale.ROOT)}"),
                        )
                    }
                }
                Text(
                    text = settings.cueVoiceTone.helperSubtitle(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("cue_voice_tone_subtitle"),
                )
            }
        }

        // Custom Voice Packs (Offline) card
        CustomVoicePacksCard(
            activePackId = settings.cueVoicePackId,
            installedPacks = uiState.installedVoicePacks,
            busy = uiState.voicePackBusy,
            enabled = settings.audioCuesEnabled,
            onImportClick = callbacks.onImportVoicePackClick,
            onSelectPack = callbacks.onSelectVoicePack,
            onDeletePack = callbacks.onDeleteVoicePack,
        )

        // Speech Rate slider
        val rateFormatted = String.format(Locale.ROOT, "%.2fx", settings.cueSpeechRate)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Speech Rate",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = rateFormatted,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.testTag("cue_speech_rate_value"),
            )
        }
        Slider(
            value = settings.cueSpeechRate,
            onValueChange = callbacks.onSpeechRateChanged,
            valueRange = UserSettingsMapper.MIN_CUE_SPEECH_RATE..UserSettingsMapper.MAX_CUE_SPEECH_RATE,
            enabled = settings.audioCuesEnabled,
            modifier = Modifier.testTag("cue_speech_rate_slider"),
        )

        // Cue Volume & Boost + Music Behavior card
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("cue_volume_music_card"),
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
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Cue Volume & Boost",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = formatCueVolumeLabel(settings.cueVolume),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.testTag("cue_volume_value"),
                    )
                }
                Slider(
                    value = settings.cueVolume,
                    onValueChange = { raw ->
                        val snapped = ((raw * 10f).roundToInt() / 10f)
                            .coerceIn(UserSettingsMapper.MIN_CUE_VOLUME, UserSettingsMapper.MAX_CUE_VOLUME)
                        callbacks.onCueVolumeChanged(snapped)
                    },
                    valueRange = UserSettingsMapper.MIN_CUE_VOLUME..UserSettingsMapper.MAX_CUE_VOLUME,
                    steps = 14,
                    enabled = settings.audioCuesEnabled,
                    modifier = Modifier.testTag("cue_volume_slider"),
                )

                Text(
                    text = "While Music Is Playing",
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CueMusicBehavior.entries.forEach { behavior ->
                        FilterChip(
                            selected = settings.cueMusicBehavior == behavior,
                            onClick = { callbacks.onMusicBehaviorSelected(behavior) },
                            enabled = settings.audioCuesEnabled,
                            label = { Text(behavior.displayLabel()) },
                            modifier = Modifier.testTag("cue_music_behavior_${behavior.name.lowercase(Locale.ROOT)}"),
                        )
                    }
                }
                Text(
                    text = settings.cueMusicBehavior.helperSubtitle(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("cue_music_behavior_subtitle"),
                )
            }
        }

        // Live Spoken Phrase Preview card
        val previewSegments = CuePhraseFormatter.formatSegments(
            announcement = VoiceCueSpeaker.sampleCueAnnouncement(settings),
            settings = settings,
        )
        val livePreviewText = CuePhraseFormatter.formatPreview(previewSegments).ifBlank {
            if (settings.cueSpeakRunEvents) "Run started." else "Audio cue preview."
        }
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("cue_live_phrase_preview_card"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Spoken Phrase Preview",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "\"$livePreviewText\"",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("cue_live_phrase_preview_text"),
                )
            }
        }

        // Test Cue button + preview
        Button(
            onClick = callbacks.onTestCueClicked,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("cue_test_button"),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                contentDescription = null,
                modifier = Modifier.padding(end = 8.dp),
            )
            Text("Test Cue")
        }

        uiState.lastTestCuePhrase?.let { phrase ->
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cue_test_preview_card"),
            ) {
                Text(
                    text = "Spoken preview: \"$phrase\"",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun CustomVoicePacksCard(
    activePackId: String?,
    installedPacks: List<InstalledVoicePack>,
    busy: Boolean,
    enabled: Boolean,
    onImportClick: () -> Unit,
    onSelectPack: (String?) -> Unit,
    onDeletePack: (String) -> Unit,
) {
    var pendingDeletePack by remember { mutableStateOf<InstalledVoicePack?>(null) }

    pendingDeletePack?.let { pack ->
        AlertDialog(
            onDismissRequest = { pendingDeletePack = null },
            title = { Text("Delete voice pack?") },
            text = {
                Text(
                    "Remove \"${pack.manifest.displayName}\" (${pack.manifest.personName}) and wipe all offline clips from this device?",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeletePack = null
                        onDeletePack(pack.manifest.packId)
                    },
                    modifier = Modifier.testTag("cue_voice_pack_delete_confirm"),
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePack = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cue_voice_packs_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Custom Voice Packs (Offline)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "Play pre-synthesized offline clips locally. Falls back to Android TTS when Duration or Elevation Gain cues are enabled or a clip is missing.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedButton(
                onClick = onImportClick,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cue_import_voice_pack_btn"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FileUpload,
                    contentDescription = null,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Text("Import Voice Pack (.zip)")
            }

            if (activePackId != null) {
                FilterChip(
                    selected = false,
                    onClick = { onSelectPack(null) },
                    enabled = enabled && !busy,
                    label = { Text("Use Android TTS") },
                    modifier = Modifier.testTag("cue_use_android_tts_btn"),
                )
            }

            if (installedPacks.isEmpty()) {
                Text(
                    text = "No custom voice packs imported yet. Generate or download a .zip pack from the Companion Web portal.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("cue_voice_packs_empty"),
                )
            } else {
                installedPacks.forEach { pack ->
                    val isSelected = activePackId == pack.manifest.packId
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cue_voice_pack_row_${pack.manifest.packId}"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = pack.manifest.displayName,
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = "${pack.manifest.personName} • ${pack.availableClipKeys.size} clips",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { onSelectPack(if (isSelected) null else pack.manifest.packId) },
                                    enabled = enabled && !busy,
                                    label = { Text(if (isSelected) "Active" else "Use") },
                                    modifier = Modifier.testTag("cue_voice_pack_select_${pack.manifest.packId}"),
                                )
                                IconButton(
                                    onClick = { pendingDeletePack = pack },
                                    enabled = !busy,
                                    modifier = Modifier.testTag("cue_voice_pack_delete_${pack.manifest.packId}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = "Delete ${pack.manifest.displayName}",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun VoiceGender.displayLabel(): String = when (this) {
    VoiceGender.DEFAULT -> "System"
    VoiceGender.FEMALE -> "Female"
    VoiceGender.MALE -> "Male"
}

private fun VoiceTone.displayLabel(): String = when (this) {
    VoiceTone.NEUTRAL -> "Neutral"
    VoiceTone.ENERGETIC -> "Energetic"
    VoiceTone.CALM -> "Calm"
    VoiceTone.DEEP_COACH -> "Deep Coach"
    VoiceTone.CRISP -> "Crisp"
}

private fun VoiceTone.helperSubtitle(): String = when (this) {
    VoiceTone.NEUTRAL -> "Balanced pitch and natural cadence."
    VoiceTone.ENERGETIC -> "Brighter pitch and brisk coaching pace."
    VoiceTone.CALM -> "Softer, relaxed pitch and unhurried delivery."
    VoiceTone.DEEP_COACH -> "Lower, steady pitch with measured cadence."
    VoiceTone.CRISP -> "Higher, clear articulation for noisy streets."
}

private fun CueMusicBehavior.displayLabel(): String = when (this) {
    CueMusicBehavior.PAUSE_MUSIC -> "Pause Music"
    CueMusicBehavior.DUCK_MUSIC -> "Duck Music"
    CueMusicBehavior.MIX -> "Mix"
}

private fun CueMusicBehavior.helperSubtitle(): String = when (this) {
    CueMusicBehavior.PAUSE_MUSIC -> "Pauses music or podcasts during cues, then resumes automatically."
    CueMusicBehavior.DUCK_MUSIC -> "Temporarily lowers music volume while cues play."
    CueMusicBehavior.MIX -> "Plays cues over music without requesting audio focus."
}

internal fun formatCueVolumeLabel(cueVolume: Float): String {
    val clean = CueVolumePolicy.sanitizeVolume(cueVolume)
    val pct = (clean * 100f).roundToInt()
    val gain = CueVolumePolicy.resolve(clean)
    return if (gain.loudnessBoostMb > 0) {
        val roundedDb = gain.boostDb.roundToInt()
        if (abs(gain.boostDb - roundedDb) < 0.05) {
            String.format(Locale.ROOT, "%d%% (+%d dB boost)", pct, roundedDb)
        } else {
            String.format(Locale.ROOT, "%d%% (+%.1f dB boost)", pct, gain.boostDb)
        }
    } else {
        String.format(Locale.ROOT, "%d%%", pct)
    }
}

@Composable
private fun SpokenFieldCheckboxRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.testTag(testTag),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
