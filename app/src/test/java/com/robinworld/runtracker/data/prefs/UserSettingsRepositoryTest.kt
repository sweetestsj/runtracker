package com.robinworld.runtracker.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UserSettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `anti-flash startup emits Loading and null before resolved settings`() = runTest {
        val file = File(tempFolder.newFolder(), "settings.preferences_pb")
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { file },
            )
            val repo = UserSettingsRepository(dataStore)

            val stateEmissions = repo.settingsState.take(2).toList()
            assertEquals(UserSettingsLoadState.Loading, stateEmissions[0])
            assertEquals(UserSettingsLoadState.Ready(UserSettings()), stateEmissions[1])

            val nullableEmissions = repo.settingsOrNull.take(2).toList()
            assertNull(nullableEmissions[0])
            assertEquals(UserSettings(), nullableEmissions[1])
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun `settings persist to real DataStore file and reload across repository instances`() =
        runTest {
            val file = File(tempFolder.newFolder(), "persisted.preferences_pb")

            val job1 = SupervisorJob()
            val scope1 = CoroutineScope(job1 + Dispatchers.IO)
            try {
                val ds1 = PreferenceDataStoreFactory.create(
                    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                    scope = scope1,
                    produceFile = { file },
                )
                val repo1 = UserSettingsRepository(ds1)

                repo1.setDistanceUnit(DistanceUnit.MILE)
                repo1.setThresholdPaceSecPerKm(255.0)
                repo1.setAutoPauseEnabled(false)
                repo1.setAutoPauseSpeedThresholdMps(1.1f)
                repo1.setWeeklyDistanceGoalMeters(48_000.0)
                repo1.setKeepScreenOnWhileRecording(true)
                repo1.setAudioCuesEnabled(false)
                repo1.setCueTriggerMode(CueTriggerMode.TIME)
                repo1.setCueDistanceIntervalMeters(1_609)
                repo1.setCueTimeIntervalSeconds(180)
                repo1.setCueSpeakDistance(false)
                repo1.setCueSpeakDuration(false)
                repo1.setCueSpeakIntervalPace(false)
                repo1.setCueSpeakAvgPace(false)
                repo1.setCueSpeakCurrentPace(true)
                repo1.setCueSpeakElevationGain(true)
                repo1.setCueSpeakRunEvents(false)
                repo1.setCueSpeechRate(1.25f)
                repo1.setCueVoiceGender(VoiceGender.MALE)
                repo1.setCueVoiceTone(VoiceTone.ENERGETIC)
                repo1.setCueWarmupRampEnabled(false)
                repo1.setCueVoicePackId("alex-coach")
                repo1.setCueVolume(1.9f)
                repo1.setCueMusicBehavior(CueMusicBehavior.DUCK_MUSIC)
            } finally {
                job1.cancelAndJoin()
            }

            val job2 = SupervisorJob()
            val scope2 = CoroutineScope(job2 + Dispatchers.IO)
            try {
                val ds2 = PreferenceDataStoreFactory.create(
                    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                    scope = scope2,
                    produceFile = { file },
                )
                val repo2 = UserSettingsRepository(ds2)
                val reloaded = repo2.settings.first()

                assertEquals(DistanceUnit.MILE, reloaded.distanceUnit)
                assertEquals(255.0, reloaded.thresholdPaceSecPerKm, 0.0)
                assertFalse(reloaded.autoPauseEnabled)
                assertEquals(1.1f, reloaded.autoPauseSpeedThresholdMps, 0.0f)
                assertEquals(48_000.0, reloaded.weeklyDistanceGoalMeters, 0.0)
                assertTrue(reloaded.keepScreenOnWhileRecording)
                assertFalse(reloaded.audioCuesEnabled)
                assertEquals(CueTriggerMode.TIME, reloaded.cueTriggerMode)
                assertEquals(1_609, reloaded.cueDistanceIntervalMeters)
                assertEquals(180, reloaded.cueTimeIntervalSeconds)
                assertFalse(reloaded.cueSpeakDistance)
                assertFalse(reloaded.cueSpeakDuration)
                assertFalse(reloaded.cueSpeakIntervalPace)
                assertFalse(reloaded.cueSpeakAvgPace)
                assertTrue(reloaded.cueSpeakCurrentPace)
                assertTrue(reloaded.cueSpeakElevationGain)
                assertFalse(reloaded.cueSpeakRunEvents)
                assertEquals(1.25f, reloaded.cueSpeechRate, 0.0f)
                assertEquals(VoiceGender.MALE, reloaded.cueVoiceGender)
                assertEquals(VoiceTone.ENERGETIC, reloaded.cueVoiceTone)
                assertFalse(reloaded.cueWarmupRampEnabled)
                assertEquals("alex-coach", reloaded.cueVoicePackId)
                assertEquals(1.9f, reloaded.cueVolume, 0.0f)
                assertEquals(CueMusicBehavior.DUCK_MUSIC, reloaded.cueMusicBehavior)
                repo2.setCueVoicePackId(null)
                assertNull(repo2.settings.first().cueVoicePackId)
            } finally {
                job2.cancelAndJoin()
            }
        }

    @Test
    fun `setters clamp invalid inputs and fail closed without throwing`() = runTest {
        val file = File(tempFolder.newFolder(), "clamping.preferences_pb")
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { file },
            )
            val repo = UserSettingsRepository(dataStore)

            repo.setCueDistanceIntervalMeters(-10)
            repo.setCueTimeIntervalSeconds(0)
            repo.setCueSpeechRate(2.2f)
            repo.setThresholdPaceSecPerKm(-50.0)
            repo.setWeeklyDistanceGoalMeters(-200.0)
            repo.setAutoPauseSpeedThresholdMps(-0.5f)

            val afterLow = repo.settings.first()
            assertEquals(1, afterLow.cueDistanceIntervalMeters)
            assertEquals(1, afterLow.cueTimeIntervalSeconds)
            assertEquals(1.5f, afterLow.cueSpeechRate, 0.0f)
            assertEquals(300.0, afterLow.thresholdPaceSecPerKm, 0.0)
            assertEquals(0.0, afterLow.weeklyDistanceGoalMeters, 0.0)
            assertEquals(0.0f, afterLow.autoPauseSpeedThresholdMps, 0.0f)

            repo.setCueSpeechRate(0.2f)
            assertEquals(0.75f, repo.settings.first().cueSpeechRate, 0.0f)

            repo.setCueSpeechRate(Float.NaN)
            assertEquals(1.0f, repo.settings.first().cueSpeechRate, 0.0f)

            repo.setCueVolume(3.0f)
            assertEquals(2.0f, repo.settings.first().cueVolume, 0.0f)
            repo.setCueVolume(0.1f)
            assertEquals(0.5f, repo.settings.first().cueVolume, 0.0f)
            repo.setCueVolume(Float.NaN)
            assertEquals(1.5f, repo.settings.first().cueVolume, 0.0f)

            repo.resetToDefaults()
            assertEquals(UserSettings(), repo.settings.first())
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun `corrupted protobuf file recovers safely to defaults`() = runTest {
        val file = File(tempFolder.newFolder(), "corrupt.preferences_pb")
        file.writeBytes(byteArrayOf(0x00, 0x7F, 0xFF.toByte(), 0x13, 0x55, 0x22))

        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { file },
            )
            val repo = UserSettingsRepository(dataStore)

            assertEquals(UserSettings(), repo.settings.first())
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun `invalid raw DataStore values including wrong key types fail closed`() = runTest {
        val file = File(tempFolder.newFolder(), "bad_raw.preferences_pb")
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { file },
            )

            dataStore.edit { prefs ->
                prefs[stringPreferencesKey(UserSettingsMapper.KEY_DISTANCE_UNIT)] = "FURLONGS"
                prefs[stringPreferencesKey(UserSettingsMapper.KEY_CUE_TRIGGER_MODE)] = "UNKNOWN"
                prefs[doublePreferencesKey(UserSettingsMapper.KEY_THRESHOLD_PACE_SEC_PER_KM)] =
                    Double.NaN
                prefs[intPreferencesKey(UserSettingsMapper.KEY_CUE_DISTANCE_INTERVAL_METERS)] = -5
                prefs[floatPreferencesKey(UserSettingsMapper.KEY_CUE_SPEECH_RATE)] = 99f
                prefs[stringPreferencesKey(UserSettingsMapper.KEY_CUE_VOICE_GENDER)] = "ALIEN"
                prefs[stringPreferencesKey(UserSettingsMapper.KEY_CUE_VOICE_TONE)] = "SCREAMING"
                prefs[stringPreferencesKey(UserSettingsMapper.KEY_CUE_WARMUP_RAMP_ENABLED)] = "nope"
                prefs[stringPreferencesKey(UserSettingsMapper.KEY_CUE_VOICE_PACK_ID)] = "../evil"
                prefs[stringPreferencesKey(UserSettingsMapper.KEY_CUE_VOLUME)] = "loud"
                prefs[stringPreferencesKey(UserSettingsMapper.KEY_CUE_MUSIC_BEHAVIOR)] = "MUTE_ALL"
                // Write String under a Boolean key to verify immunity to ClassCastException
                prefs[stringPreferencesKey(UserSettingsMapper.KEY_AUTO_PAUSE_ENABLED)] = "corrupt"
            }

            val repo = UserSettingsRepository(dataStore)
            val loaded = repo.settings.first()

            assertEquals(DistanceUnit.KM, loaded.distanceUnit)
            assertEquals(CueTriggerMode.DISTANCE, loaded.cueTriggerMode)
            assertEquals(300.0, loaded.thresholdPaceSecPerKm, 0.0)
            assertEquals(1, loaded.cueDistanceIntervalMeters)
            assertEquals(1.5f, loaded.cueSpeechRate, 0.0f)
            assertEquals(VoiceGender.DEFAULT, loaded.cueVoiceGender)
            assertEquals(VoiceTone.NEUTRAL, loaded.cueVoiceTone)
            assertTrue(loaded.cueWarmupRampEnabled)
            assertNull(loaded.cueVoicePackId)
            assertEquals(1.5f, loaded.cueVolume, 0.0f)
            assertEquals(CueMusicBehavior.PAUSE_MUSIC, loaded.cueMusicBehavior)
            assertTrue(loaded.autoPauseEnabled)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun `IOException does not emit bogus defaults in settingsState settingsOrNull or settings`() =
        runTest {
            val ioError = IOException("Simulated disk read error")
            val failingStore = object : DataStore<Preferences> {
                override val data: Flow<Preferences> = flow { throw ioError }

                override suspend fun updateData(
                    transform: suspend (t: Preferences) -> Preferences,
                ): Preferences {
                    throw ioError
                }
            }

            val repo = UserSettingsRepository(failingStore)

            val states = repo.settingsState.toList()
            assertEquals(2, states.size)
            assertEquals(UserSettingsLoadState.Loading, states[0])
            assertTrue(states[1] is UserSettingsLoadState.Error)

            val nullableStates = repo.settingsOrNull.toList()
            assertEquals(listOf(null, null), nullableStates)

            var caughtIo = false
            try {
                repo.settings.first()
            } catch (e: IOException) {
                caughtIo = true
            }
            assertTrue("Expected IOException to propagate instead of emitting defaults", caughtIo)
        }

    @Test
    fun `updateSettings performs atomic read-modify-write and sanitizes invalid fields`() =
        runTest {
            val file = File(tempFolder.newFolder(), "update_settings.preferences_pb")
            val job = SupervisorJob()
            val scope = CoroutineScope(job + Dispatchers.IO)
            try {
                val dataStore = PreferenceDataStoreFactory.create(
                    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                    scope = scope,
                    produceFile = { file },
                )
                val repo = UserSettingsRepository(dataStore)

                repo.setDistanceUnit(DistanceUnit.MILE)
                repo.setCueSpeakCurrentPace(true)

                repo.updateSettings { current ->
                    current.copy(
                        thresholdPaceSecPerKm = Double.NaN,
                        autoPauseSpeedThresholdMps = -0.0f,
                        weeklyDistanceGoalMeters = -0.0,
                        cueDistanceIntervalMeters = 0,
                        cueTimeIntervalSeconds = -5,
                        cueSpeechRate = 4.0f,
                    )
                }

                val updated = repo.settings.first()
                // Untouched previously saved fields remain intact
                assertEquals(DistanceUnit.MILE, updated.distanceUnit)
                assertTrue(updated.cueSpeakCurrentPace)
                // Invalid values clamped/normalized cleanly
                assertEquals(300.0, updated.thresholdPaceSecPerKm, 0.0)
                assertEquals(0, java.lang.Float.floatToRawIntBits(updated.autoPauseSpeedThresholdMps))
                assertEquals(0L, java.lang.Double.doubleToRawLongBits(updated.weeklyDistanceGoalMeters))
                assertEquals(1, updated.cueDistanceIntervalMeters)
                assertEquals(1, updated.cueTimeIntervalSeconds)
                assertEquals(1.5f, updated.cueSpeechRate, 0.0f)
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun `setters handle NaN Infinity and negative zero across numeric preferences`() = runTest {
        val file = File(tempFolder.newFolder(), "nonfinite_setters.preferences_pb")
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { file },
            )
            val repo = UserSettingsRepository(dataStore)

            repo.setThresholdPaceSecPerKm(250.0)
            repo.setThresholdPaceSecPerKm(Double.NaN)
            assertEquals(300.0, repo.settings.first().thresholdPaceSecPerKm, 0.0)

            repo.setThresholdPaceSecPerKm(Double.POSITIVE_INFINITY)
            assertEquals(300.0, repo.settings.first().thresholdPaceSecPerKm, 0.0)

            repo.setWeeklyDistanceGoalMeters(Double.NEGATIVE_INFINITY)
            assertEquals(30_000.0, repo.settings.first().weeklyDistanceGoalMeters, 0.0)

            repo.setWeeklyDistanceGoalMeters(-0.0)
            assertEquals(
                0L,
                java.lang.Double.doubleToRawLongBits(repo.settings.first().weeklyDistanceGoalMeters),
            )

            repo.setAutoPauseSpeedThresholdMps(Float.POSITIVE_INFINITY)
            assertEquals(0.8f, repo.settings.first().autoPauseSpeedThresholdMps, 0.0f)

            repo.setAutoPauseSpeedThresholdMps(-0.0f)
            assertEquals(
                0,
                java.lang.Float.floatToRawIntBits(repo.settings.first().autoPauseSpeedThresholdMps),
            )
        } finally {
            job.cancelAndJoin()
        }
    }
}
