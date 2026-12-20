package com.robinworld.runtracker.ui.settings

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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsMapper
import com.robinworld.runtracker.data.prefs.VoiceGender
import com.robinworld.runtracker.data.prefs.VoiceTone
import com.robinworld.runtracker.domain.audio.CuePhraseFormatter
import com.robinworld.runtracker.service.VoiceCueSpeaker
import java.util.Locale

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
    val onVoiceGenderSelected: (VoiceGender) -> Unit = {},
    val onVoiceToneSelected: (VoiceTone) -> Unit = {},
    val onWarmupRampEnabledChanged: (Boolean) -> Unit = {},
    val onTestCueClicked: () -> Unit = {},
)

@Composable
fun AudioCueSettingsRoute(
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: AudioCueSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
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
            onVoiceGenderSelected = viewModel::setCueVoiceGender,
            onVoiceToneSelected = viewModel::setCueVoiceTone,
            onWarmupRampEnabledChanged = viewModel::setCueWarmupRampEnabled,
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
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_audio_cue_settings"),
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
