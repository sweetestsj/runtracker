package com.robinworld.runtracker.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

@Singleton
class UserSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    /**
     * Anti-flash state stream: starts with [UserSettingsLoadState.Loading], resolves to
     * [UserSettingsLoadState.Ready], and surfaces [UserSettingsLoadState.Error] on [IOException]
     * without emitting bogus default settings.
     */
    val settingsState: Flow<UserSettingsLoadState> = dataStore.data
        .map<Preferences, UserSettingsLoadState> { preferences ->
            UserSettingsLoadState.Ready(mapPreferences(preferences))
        }
        .onStart { emit(UserSettingsLoadState.Loading) }
        .catch { throwable ->
            if (throwable is IOException) {
                emit(UserSettingsLoadState.Error(throwable))
            } else {
                throw throwable
            }
        }

    /**
     * Nullable anti-flash stream: emits `null` while loading or if an [IOException] occurs,
     * never flashing or falling back to bogus default values on I/O errors.
     */
    val settingsOrNull: Flow<UserSettings?> = settingsState.map { state ->
        (state as? UserSettingsLoadState.Ready)?.settings
    }

    /**
     * Direct settings stream that resolves only when DataStore succeeds.
     * Does not emit bogus defaults if an [IOException] occurs.
     */
    val settings: Flow<UserSettings> = dataStore.data.map { preferences ->
        mapPreferences(preferences)
    }

    suspend fun updateSettings(transform: (UserSettings) -> UserSettings) {
        dataStore.edit { preferences ->
            val current = mapPreferences(preferences)
            val sanitized = UserSettingsMapper.sanitize(transform(current))
            writeSettings(preferences, sanitized)
        }
    }

    suspend fun setDistanceUnit(unit: DistanceUnit) {
        dataStore.edit { it[KEY_DISTANCE_UNIT] = unit.name }
    }

    suspend fun setThresholdPaceSecPerKm(paceSecPerKm: Double) {
        val sanitized = UserSettingsMapper.sanitizeThresholdPaceSecPerKm(paceSecPerKm)
        dataStore.edit { it[KEY_THRESHOLD_PACE_SEC_PER_KM] = sanitized }
    }

    suspend fun setAutoPauseEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_PAUSE_ENABLED] = enabled }
    }

    suspend fun setAutoPauseSpeedThresholdMps(speedMps: Float) {
        val sanitized = UserSettingsMapper.sanitizeAutoPauseSpeedThresholdMps(speedMps)
        dataStore.edit { it[KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS] = sanitized }
    }

    suspend fun setWeeklyDistanceGoalMeters(goalMeters: Double) {
        val sanitized = UserSettingsMapper.sanitizeWeeklyDistanceGoalMeters(goalMeters)
        dataStore.edit { it[KEY_WEEKLY_DISTANCE_GOAL_METERS] = sanitized }
    }

    suspend fun setKeepScreenOnWhileRecording(keepOn: Boolean) {
        dataStore.edit { it[KEY_KEEP_SCREEN_ON_WHILE_RECORDING] = keepOn }
    }

    suspend fun setAudioCuesEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_AUDIO_CUES_ENABLED] = enabled }
    }

    suspend fun setCueTriggerMode(mode: CueTriggerMode) {
        dataStore.edit { it[KEY_CUE_TRIGGER_MODE] = mode.name }
    }

    suspend fun setCueDistanceIntervalMeters(meters: Int) {
        val sanitized = UserSettingsMapper.sanitizeCueDistanceIntervalMeters(meters)
        dataStore.edit { it[KEY_CUE_DISTANCE_INTERVAL_METERS] = sanitized }
    }

    suspend fun setCueTimeIntervalSeconds(seconds: Int) {
        val sanitized = UserSettingsMapper.sanitizeCueTimeIntervalSeconds(seconds)
        dataStore.edit { it[KEY_CUE_TIME_INTERVAL_SECONDS] = sanitized }
    }

    suspend fun setCueSpeakDistance(speak: Boolean) {
        dataStore.edit { it[KEY_CUE_SPEAK_DISTANCE] = speak }
    }

    suspend fun setCueSpeakDuration(speak: Boolean) {
        dataStore.edit { it[KEY_CUE_SPEAK_DURATION] = speak }
    }

    suspend fun setCueSpeakIntervalPace(speak: Boolean) {
        dataStore.edit { it[KEY_CUE_SPEAK_INTERVAL_PACE] = speak }
    }

    suspend fun setCueSpeakAvgPace(speak: Boolean) {
        dataStore.edit { it[KEY_CUE_SPEAK_AVG_PACE] = speak }
    }

    suspend fun setCueSpeakCurrentPace(speak: Boolean) {
        dataStore.edit { it[KEY_CUE_SPEAK_CURRENT_PACE] = speak }
    }

    suspend fun setCueSpeakElevationGain(speak: Boolean) {
        dataStore.edit { it[KEY_CUE_SPEAK_ELEVATION_GAIN] = speak }
    }

    suspend fun setCueSpeakRunEvents(speak: Boolean) {
        dataStore.edit { it[KEY_CUE_SPEAK_RUN_EVENTS] = speak }
    }

    suspend fun setCueSpeechRate(rate: Float) {
        val sanitized = UserSettingsMapper.sanitizeCueSpeechRate(rate)
        dataStore.edit { it[KEY_CUE_SPEECH_RATE] = sanitized }
    }

    suspend fun setCueVoiceGender(gender: VoiceGender) {
        dataStore.edit { it[KEY_CUE_VOICE_GENDER] = gender.name }
    }

    suspend fun setCueVoiceTone(tone: VoiceTone) {
        dataStore.edit { it[KEY_CUE_VOICE_TONE] = tone.name }
    }

    suspend fun setCueWarmupRampEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_CUE_WARMUP_RAMP_ENABLED] = enabled }
    }

    suspend fun setCueVoicePackId(packId: String?) {
        val clean = UserSettingsMapper.sanitizeCueVoicePackId(packId)
        dataStore.edit { preferences ->
            if (clean == null) {
                preferences.remove(KEY_CUE_VOICE_PACK_ID)
            } else {
                preferences[KEY_CUE_VOICE_PACK_ID] = clean
            }
        }
    }

    suspend fun setCueVolume(volume: Float) {
        val sanitized = UserSettingsMapper.sanitizeCueVolume(volume)
        dataStore.edit { it[KEY_CUE_VOLUME] = sanitized }
    }

    suspend fun setCueMusicBehavior(behavior: CueMusicBehavior) {
        dataStore.edit { it[KEY_CUE_MUSIC_BEHAVIOR] = behavior.name }
    }

    suspend fun resetToDefaults() {
        dataStore.edit { preferences ->
            preferences.clear()
            writeSettings(preferences, UserSettings())
        }
    }

    private fun mapPreferences(preferences: Preferences): UserSettings {
        val rawByName = HashMap<String, Any?>(preferences.asMap().size)
        for ((key, value) in preferences.asMap()) {
            rawByName[key.name] = value
        }
        return UserSettingsMapper.fromMap(rawByName)
    }

    private fun writeSettings(preferences: MutablePreferences, settings: UserSettings) {
        preferences[KEY_DISTANCE_UNIT] = settings.distanceUnit.name
        preferences[KEY_THRESHOLD_PACE_SEC_PER_KM] = settings.thresholdPaceSecPerKm
        preferences[KEY_AUTO_PAUSE_ENABLED] = settings.autoPauseEnabled
        preferences[KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS] = settings.autoPauseSpeedThresholdMps
        preferences[KEY_WEEKLY_DISTANCE_GOAL_METERS] = settings.weeklyDistanceGoalMeters
        preferences[KEY_KEEP_SCREEN_ON_WHILE_RECORDING] = settings.keepScreenOnWhileRecording
        preferences[KEY_AUDIO_CUES_ENABLED] = settings.audioCuesEnabled
        preferences[KEY_CUE_TRIGGER_MODE] = settings.cueTriggerMode.name
        preferences[KEY_CUE_DISTANCE_INTERVAL_METERS] = settings.cueDistanceIntervalMeters
        preferences[KEY_CUE_TIME_INTERVAL_SECONDS] = settings.cueTimeIntervalSeconds
        preferences[KEY_CUE_SPEAK_DISTANCE] = settings.cueSpeakDistance
        preferences[KEY_CUE_SPEAK_DURATION] = settings.cueSpeakDuration
        preferences[KEY_CUE_SPEAK_INTERVAL_PACE] = settings.cueSpeakIntervalPace
        preferences[KEY_CUE_SPEAK_AVG_PACE] = settings.cueSpeakAvgPace
        preferences[KEY_CUE_SPEAK_CURRENT_PACE] = settings.cueSpeakCurrentPace
        preferences[KEY_CUE_SPEAK_ELEVATION_GAIN] = settings.cueSpeakElevationGain
        preferences[KEY_CUE_SPEAK_RUN_EVENTS] = settings.cueSpeakRunEvents
        preferences[KEY_CUE_SPEECH_RATE] = settings.cueSpeechRate
        preferences[KEY_CUE_VOICE_GENDER] = settings.cueVoiceGender.name
        preferences[KEY_CUE_VOICE_TONE] = settings.cueVoiceTone.name
        preferences[KEY_CUE_WARMUP_RAMP_ENABLED] = settings.cueWarmupRampEnabled
        val cleanPackId = UserSettingsMapper.sanitizeCueVoicePackId(settings.cueVoicePackId)
        if (cleanPackId == null) {
            preferences.remove(KEY_CUE_VOICE_PACK_ID)
        } else {
            preferences[KEY_CUE_VOICE_PACK_ID] = cleanPackId
        }
        preferences[KEY_CUE_VOLUME] = settings.cueVolume
        preferences[KEY_CUE_MUSIC_BEHAVIOR] = settings.cueMusicBehavior.name
    }

    companion object {
        val KEY_DISTANCE_UNIT = stringPreferencesKey(UserSettingsMapper.KEY_DISTANCE_UNIT)
        val KEY_THRESHOLD_PACE_SEC_PER_KM =
            doublePreferencesKey(UserSettingsMapper.KEY_THRESHOLD_PACE_SEC_PER_KM)
        val KEY_AUTO_PAUSE_ENABLED =
            booleanPreferencesKey(UserSettingsMapper.KEY_AUTO_PAUSE_ENABLED)
        val KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS =
            floatPreferencesKey(UserSettingsMapper.KEY_AUTO_PAUSE_SPEED_THRESHOLD_MPS)
        val KEY_WEEKLY_DISTANCE_GOAL_METERS =
            doublePreferencesKey(UserSettingsMapper.KEY_WEEKLY_DISTANCE_GOAL_METERS)
        val KEY_KEEP_SCREEN_ON_WHILE_RECORDING =
            booleanPreferencesKey(UserSettingsMapper.KEY_KEEP_SCREEN_ON_WHILE_RECORDING)
        val KEY_AUDIO_CUES_ENABLED =
            booleanPreferencesKey(UserSettingsMapper.KEY_AUDIO_CUES_ENABLED)
        val KEY_CUE_TRIGGER_MODE = stringPreferencesKey(UserSettingsMapper.KEY_CUE_TRIGGER_MODE)
        val KEY_CUE_DISTANCE_INTERVAL_METERS =
            intPreferencesKey(UserSettingsMapper.KEY_CUE_DISTANCE_INTERVAL_METERS)
        val KEY_CUE_TIME_INTERVAL_SECONDS =
            intPreferencesKey(UserSettingsMapper.KEY_CUE_TIME_INTERVAL_SECONDS)
        val KEY_CUE_SPEAK_DISTANCE =
            booleanPreferencesKey(UserSettingsMapper.KEY_CUE_SPEAK_DISTANCE)
        val KEY_CUE_SPEAK_DURATION =
            booleanPreferencesKey(UserSettingsMapper.KEY_CUE_SPEAK_DURATION)
        val KEY_CUE_SPEAK_INTERVAL_PACE =
            booleanPreferencesKey(UserSettingsMapper.KEY_CUE_SPEAK_INTERVAL_PACE)
        val KEY_CUE_SPEAK_AVG_PACE =
            booleanPreferencesKey(UserSettingsMapper.KEY_CUE_SPEAK_AVG_PACE)
        val KEY_CUE_SPEAK_CURRENT_PACE =
            booleanPreferencesKey(UserSettingsMapper.KEY_CUE_SPEAK_CURRENT_PACE)
        val KEY_CUE_SPEAK_ELEVATION_GAIN =
            booleanPreferencesKey(UserSettingsMapper.KEY_CUE_SPEAK_ELEVATION_GAIN)
        val KEY_CUE_SPEAK_RUN_EVENTS =
            booleanPreferencesKey(UserSettingsMapper.KEY_CUE_SPEAK_RUN_EVENTS)
        val KEY_CUE_SPEECH_RATE = floatPreferencesKey(UserSettingsMapper.KEY_CUE_SPEECH_RATE)
        val KEY_CUE_VOICE_GENDER = stringPreferencesKey(UserSettingsMapper.KEY_CUE_VOICE_GENDER)
        val KEY_CUE_VOICE_TONE = stringPreferencesKey(UserSettingsMapper.KEY_CUE_VOICE_TONE)
        val KEY_CUE_WARMUP_RAMP_ENABLED =
            booleanPreferencesKey(UserSettingsMapper.KEY_CUE_WARMUP_RAMP_ENABLED)
        val KEY_CUE_VOICE_PACK_ID =
            stringPreferencesKey(UserSettingsMapper.KEY_CUE_VOICE_PACK_ID)
        val KEY_CUE_VOLUME = floatPreferencesKey(UserSettingsMapper.KEY_CUE_VOLUME)
        val KEY_CUE_MUSIC_BEHAVIOR =
            stringPreferencesKey(UserSettingsMapper.KEY_CUE_MUSIC_BEHAVIOR)
    }
}
