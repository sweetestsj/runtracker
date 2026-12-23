package com.robinworld.runtracker.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.robinworld.runtracker.data.audio.VoicePackRepository
import com.robinworld.runtracker.data.prefs.CueMusicBehavior
import com.robinworld.runtracker.data.prefs.CueTriggerMode
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.prefs.VoiceGender
import com.robinworld.runtracker.data.prefs.VoiceTone
import com.robinworld.runtracker.domain.audio.CueSpeechSegment
import com.robinworld.runtracker.service.AudioFocusController
import com.robinworld.runtracker.service.TtsEngine
import com.robinworld.runtracker.service.UtteranceListener
import com.robinworld.runtracker.service.VoiceCueSpeaker
import com.robinworld.runtracker.ui.theme.RunTrackerTheme
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioCueSettingsTest {

    @get:Rule(order = 0)
    val tempFolder = TemporaryFolder()

    @get:Rule(order = 1)
    val composeRule = createComposeRule()

    private class FakeTtsEngine : TtsEngine {
        var listener: UtteranceListener? = null
        val spoken = ArrayList<String>()
        val spokenSegments = ArrayList<List<CueSpeechSegment>>()
        var lastRate: Float? = null
        var lastCueVolume: Float? = null
        var lastVoiceGender: VoiceGender? = null
        var lastVoiceTone: VoiceTone? = null

        override fun setOnUtteranceCompletedListener(listener: UtteranceListener) {
            this.listener = listener
        }

        override fun setSpeechRate(rate: Float) {
            lastRate = rate
        }

        override fun setVolume(cueVolume: Float) {
            lastCueVolume = cueVolume
        }

        override fun applyVoiceProfile(
            gender: VoiceGender,
            tone: VoiceTone,
            baseSpeechRate: Float,
        ) {
            lastVoiceGender = gender
            lastVoiceTone = tone
            lastRate = baseSpeechRate * tone.rateMultiplier
        }

        override fun setLanguage(locale: Locale): Boolean = true

        override fun speak(text: String, utteranceId: String): Boolean {
            return speakSegments(listOf(CueSpeechSegment(text)), utteranceId)
        }

        override fun speakSegments(segments: List<CueSpeechSegment>, utteranceId: String): Boolean {
            spokenSegments.add(segments)
            spoken.add(segments.joinToString(" ") { it.text })
            listener?.onDone(utteranceId)
            return true
        }

        override fun stop() = Unit
        override fun shutdown() = Unit
    }

    private class NoopFocusController : AudioFocusController {
        val requestedBehaviors = ArrayList<CueMusicBehavior>()
        override fun requestTransientDuckFocus(): Boolean = true
        override fun requestFocus(behavior: CueMusicBehavior): Boolean {
            requestedBehaviors.add(behavior)
            return true
        }
        override fun abandonFocus() = Unit
    }

    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var repo: UserSettingsRepository
    private lateinit var fakeTts: FakeTtsEngine
    private lateinit var focusController: NoopFocusController
    private lateinit var speaker: VoiceCueSpeaker
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var viewModel: AudioCueSettingsViewModel

    private lateinit var voicePackRepo: VoicePackRepository

    @Before
    fun setUp() {
        val file = File(tempFolder.newFolder(), "audio_settings.preferences_pb")
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = dataStoreScope,
            produceFile = { file },
        )
        repo = UserSettingsRepository(dataStore)
        voicePackRepo = VoicePackRepository(tempFolder.newFolder("voice_packs"), repo)
        fakeTts = FakeTtsEngine()
        focusController = NoopFocusController()
        speaker = VoiceCueSpeaker(fakeTts, focusController)
        viewModelStore = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return AudioCueSettingsViewModel(repo, speaker, voicePackRepo) as T
            }
        }
        viewModel = ViewModelProvider(viewModelStore, factory)[AudioCueSettingsViewModel::class.java]
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        dataStoreScope.cancel()
    }

    @Test
    fun `AudioCueSettingsScreen persists trigger mode presets custom integer validation spoken fields and Test Cue preview`() {
        composeRule.setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            RunTrackerTheme(dynamicColor = false) {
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
                        onSelectVoicePack = viewModel::selectVoicePack,
                        onDeleteVoicePack = viewModel::deleteVoicePack,
                        onDismissVoicePackFeedback = viewModel::clearVoicePackFeedback,
                        onTestCueClicked = viewModel::testCue,
                    ),
                )
            }
        }

        // Wait for real DataStore to emit Ready
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching {
                composeRule.onNodeWithTag("audio_cue_master_switch").assertIsOn()
                true
            }.getOrDefault(false)
        }

        // Select 250m preset
        composeRule.onNodeWithTag("cue_distance_preset_250").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueDistanceIntervalMeters == 250
        }
        assertEquals(250, runBlocking { repo.settings.first().cueDistanceIntervalMeters })

        // Invalid custom distance ("0") shows validation error and does NOT overwrite 250m
        composeRule.onNodeWithTag("cue_custom_distance_input").performScrollTo().performTextReplacement("0")
        composeRule.onNodeWithText("Enter an integer >= 1").assertIsDisplayed()
        assertEquals(250, runBlocking { repo.settings.first().cueDistanceIntervalMeters })

        // Valid custom distance ("750") clears error and persists; ramp subtitle updates dynamically
        composeRule.onNodeWithTag("cue_custom_distance_input").performTextReplacement("750")
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueDistanceIntervalMeters == 750
        }
        assertEquals(750, runBlocking { repo.settings.first().cueDistanceIntervalMeters })
        composeRule.onNodeWithText("First 500m Pacing Ramp").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Report at 0.1, 0.2, 0.3, 0.4, 0.5 km, then every 750m").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("cue_warmup_ramp_switch").performScrollTo().assertIsOn()
        composeRule.onNodeWithTag("cue_warmup_ramp_switch").performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueWarmupRampEnabled == false
        }
        assertEquals(false, runBlocking { repo.settings.first().cueWarmupRampEnabled })
        composeRule.onNodeWithTag("cue_warmup_ramp_switch").assertIsOff()

        // Switch to TIME mode and click 60s preset
        composeRule.onNodeWithTag("cue_mode_time").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueTriggerMode == CueTriggerMode.TIME
        }
        composeRule.onNodeWithTag("cue_warmup_ramp_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("cue_time_preset_60").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueTimeIntervalSeconds == 60
        }
        assertEquals(60, runBlocking { repo.settings.first().cueTimeIntervalSeconds })

        // Toggle Current Pace ON
        composeRule.onNodeWithTag("cue_field_current_pace").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueSpeakCurrentPace == true
        }
        assertTrue(runBlocking { repo.settings.first().cueSpeakCurrentPace })

        // Select Female voice & Deep Coach tone -> persists to DataStore and updates helper subtitle
        composeRule.onNodeWithTag("cue_voice_gender_female").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueVoiceGender == VoiceGender.FEMALE
        }
        assertEquals(VoiceGender.FEMALE, runBlocking { repo.settings.first().cueVoiceGender })

        composeRule.onNodeWithTag("cue_voice_tone_deep_coach").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueVoiceTone == VoiceTone.DEEP_COACH
        }
        assertEquals(VoiceTone.DEEP_COACH, runBlocking { repo.settings.first().cueVoiceTone })
        composeRule.onNodeWithText("Lower, steady pitch with measured cadence.").performScrollTo().assertIsDisplayed()

        // Live Spoken Phrase Preview updates dynamically with (pause) and new phrasing
        composeRule.onNodeWithTag("cue_live_phrase_preview_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(
            "\"Point 25 kilometers in. (pause) Split pace: 4 minutes 58 seconds per kilometer. Average pace: 5 minutes 1 second per kilometer. Time 1 minute 15 seconds. Current pace: 4 minutes 55 seconds per kilometer.\"",
        ).performScrollTo().assertIsDisplayed()

        // Switching unit to MILE updates live preview immediately
        runBlocking { repo.setDistanceUnit(DistanceUnit.MILE) }
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.distanceUnit == DistanceUnit.MILE
        }
        composeRule.onNodeWithText("per mile", substring = true).performScrollTo().assertIsDisplayed()
        runBlocking { repo.setDistanceUnit(DistanceUnit.KM) }
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.distanceUnit == DistanceUnit.KM
        }

        // Cue Volume & Boost default label ("150% (+6 dB boost)") and music behavior chips
        composeRule.onNodeWithTag("cue_volume_value").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("150% (+6 dB boost)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("cue_volume_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Pauses music or podcasts during cues, then resumes automatically.").performScrollTo().assertIsDisplayed()
        assertEquals("80%", formatCueVolumeLabel(0.8f))
        assertEquals("100%", formatCueVolumeLabel(1.0f))
        assertEquals("110% (+1.2 dB boost)", formatCueVolumeLabel(1.1f))
        assertEquals("200% (+12 dB boost)", formatCueVolumeLabel(2.0f))

        viewModel.setCueVolume(1.8f)
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueVolume == 1.8f
        }
        assertEquals(1.8f, runBlocking { repo.settings.first().cueVolume }, 0.0f)
        composeRule.onNodeWithText("180% (+9.6 dB boost)").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("cue_music_behavior_duck_music").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueMusicBehavior == CueMusicBehavior.DUCK_MUSIC
        }
        assertEquals(CueMusicBehavior.DUCK_MUSIC, runBlocking { repo.settings.first().cueMusicBehavior })
        composeRule.onNodeWithText("Temporarily lowers music volume while cues play.").performScrollTo().assertIsDisplayed()

        // Test Cue button speaks formatted segments with selected voice gender/tone, cueVolume, and musicBehavior
        composeRule.onNodeWithTag("cue_test_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("cue_test_preview_card").performScrollTo().assertIsDisplayed()
        assertTrue(fakeTts.spoken.isNotEmpty())
        assertTrue(fakeTts.spoken.last().contains("Current pace:"))
        assertEquals(VoiceGender.FEMALE, fakeTts.lastVoiceGender)
        assertEquals(VoiceTone.DEEP_COACH, fakeTts.lastVoiceTone)
        assertEquals(1.8f, fakeTts.lastCueVolume!!, 0.0f)
        assertEquals(CueMusicBehavior.DUCK_MUSIC, focusController.requestedBehaviors.last())
        assertEquals(350L, fakeTts.spokenSegments.last().first().pauseAfterMs)

        // Switching to Mix updates helper subtitle and persists
        composeRule.onNodeWithTag("cue_music_behavior_mix").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueMusicBehavior == CueMusicBehavior.MIX
        }
        composeRule.onNodeWithText("Plays cues over music without requesting audio focus.").performScrollTo().assertIsDisplayed()
        val requestsBeforeMixTest = focusController.requestedBehaviors.size
        composeRule.onNodeWithTag("cue_test_button").performScrollTo().performClick()
        assertEquals(requestsBeforeMixTest, focusController.requestedBehaviors.size)

        // Master switch OFF disables and persists
        composeRule.onNodeWithTag("audio_cue_master_switch").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.audioCuesEnabled == false
        }
        composeRule.onNodeWithTag("audio_cue_master_switch").assertIsOff()
    }

    @Test
    fun `rapid multi-digit custom cadence typing and negative empty overflow inputs validate cleanly in DISTANCE and TIME modes`() {
        composeRule.setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            RunTrackerTheme(dynamicColor = false) {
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
                        onSelectVoicePack = viewModel::selectVoicePack,
                        onDeleteVoicePack = viewModel::deleteVoicePack,
                        onDismissVoicePackFeedback = viewModel::clearVoicePackFeedback,
                        onTestCueClicked = viewModel::testCue,
                    ),
                )
            }
        }

        // Wait for Ready
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull != null
        }

        // Rapid multi-digit typing "2" -> "25" -> "250" must never overwrite mid-typing
        val distInput = composeRule.onNodeWithTag("cue_custom_distance_input").performScrollTo()
        distInput.performTextReplacement("2")
        distInput.performTextReplacement("25")
        distInput.performTextReplacement("250")
        assertEquals("250", viewModel.uiState.value.customDistanceInput)

        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueDistanceIntervalMeters == 250
        }
        assertEquals("250", viewModel.uiState.value.customDistanceInput)
        assertEquals(250, runBlocking { repo.settings.first().cueDistanceIntervalMeters })

        // Negative, empty, and overflow inputs in DISTANCE mode show error and preserve 250m
        listOf("-5", "", "999999999999").forEach { invalid ->
            distInput.performTextReplacement(invalid)
            composeRule.onNodeWithText("Enter an integer >= 1").assertIsDisplayed()
            assertEquals(250, runBlocking { repo.settings.first().cueDistanceIntervalMeters })
        }

        // Switch to TIME mode and verify rapid multi-digit typing ("4" -> "45" -> "450") + invalid inputs
        composeRule.onNodeWithTag("cue_mode_time").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueTriggerMode == CueTriggerMode.TIME
        }

        val timeInput = composeRule.onNodeWithTag("cue_custom_time_input").performScrollTo()
        timeInput.performTextReplacement("4")
        timeInput.performTextReplacement("45")
        timeInput.performTextReplacement("450")
        assertEquals("450", viewModel.uiState.value.customTimeInput)

        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueTimeIntervalSeconds == 450
        }
        assertEquals("450", viewModel.uiState.value.customTimeInput)
        assertEquals(450, runBlocking { repo.settings.first().cueTimeIntervalSeconds })

        listOf("0", "-5", "", "999999999999").forEach { invalid ->
            timeInput.performTextReplacement(invalid)
            composeRule.onNodeWithText("Enter an integer >= 1").assertIsDisplayed()
            assertEquals(450, runBlocking { repo.settings.first().cueTimeIntervalSeconds })
        }
    }

    @Test
    fun `custom voice packs card imports selects switches to Android TTS and deletes with confirmation`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            val manifest = """
                {
                  "schemaVersion": 1,
                  "packId": "alex-coach",
                  "displayName": "Coach Alex",
                  "personId": "alex-kim",
                  "personName": "Alex Kim",
                  "clips": { "run_started": "run_started.wav" }
                }
            """.trimIndent()
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifest.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("run_started.wav"))
            zos.write(byteArrayOf(0x52, 0x49, 0x46, 0x46))
            zos.closeEntry()
        }
        val zipBytes = out.toByteArray()

        composeRule.setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            RunTrackerTheme(dynamicColor = false) {
                AudioCueSettingsScreen(
                    uiState = uiState,
                    callbacks = AudioCueSettingsCallbacks(
                        onImportVoicePackClick = { viewModel.importVoicePack { ByteArrayInputStream(zipBytes) } },
                        onSelectVoicePack = viewModel::selectVoicePack,
                        onDeleteVoicePack = viewModel::deleteVoicePack,
                        onDismissVoicePackFeedback = viewModel::clearVoicePackFeedback,
                    ),
                )
            }
        }

        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull != null
        }

        composeRule.onNodeWithTag("cue_voice_packs_empty").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("cue_import_voice_pack_btn").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.installedVoicePacks.size == 1 &&
                viewModel.uiState.value.settingsOrNull?.cueVoicePackId == "alex-coach"
        }

        composeRule.onNodeWithTag("cue_voice_pack_row_alex-coach").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Coach Alex").assertIsDisplayed()
        composeRule.onNodeWithText("Alex Kim • 1 clips").assertIsDisplayed()
        composeRule.onNodeWithTag("cue_use_android_tts_btn").performScrollTo().performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.settingsOrNull?.cueVoicePackId == null
        }

        composeRule.onNodeWithTag("cue_voice_pack_delete_alex-coach").performScrollTo().performClick()
        composeRule.onNodeWithTag("cue_voice_pack_delete_confirm").performClick()
        composeRule.waitUntil(3_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            viewModel.uiState.value.installedVoicePacks.isEmpty()
        }
        composeRule.onNodeWithTag("cue_voice_packs_empty").performScrollTo().assertIsDisplayed()
    }
}
