package com.robinworld.runtracker.di

import com.robinworld.runtracker.data.audio.VoicePackLookup
import com.robinworld.runtracker.data.audio.VoicePackRepository
import com.robinworld.runtracker.service.AndroidAudioFocusController
import com.robinworld.runtracker.service.AndroidRunServiceBridge
import com.robinworld.runtracker.service.AndroidTtsEngine
import com.robinworld.runtracker.service.AndroidVoiceClipPlayer
import com.robinworld.runtracker.service.AudioFocusController
import com.robinworld.runtracker.service.Clock
import com.robinworld.runtracker.service.FusedLocationClientImpl
import com.robinworld.runtracker.service.LocationClient
import com.robinworld.runtracker.service.RunServiceBridge
import com.robinworld.runtracker.service.SystemClock
import com.robinworld.runtracker.data.weather.OpenMeteoWeatherClient
import com.robinworld.runtracker.data.weather.WeatherClient
import com.robinworld.runtracker.service.TtsEngine
import com.robinworld.runtracker.service.VoiceClipPlayer
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
abstract class TrackingModule {

    @Binds
    @Singleton
    abstract fun bindTtsEngine(impl: AndroidTtsEngine): TtsEngine

    @Binds
    @Singleton
    abstract fun bindAudioFocusController(impl: AndroidAudioFocusController): AudioFocusController

    @Binds
    @Singleton
    abstract fun bindLocationClient(impl: FusedLocationClientImpl): LocationClient

    @Binds
    @Singleton
    abstract fun bindRunServiceBridge(impl: AndroidRunServiceBridge): RunServiceBridge

    @Binds
    @Singleton
    abstract fun bindClock(impl: SystemClock): Clock

    @Binds
    @Singleton
    abstract fun bindWeatherClient(impl: OpenMeteoWeatherClient): WeatherClient

    @Binds
    @Singleton
    abstract fun bindVoicePackLookup(impl: VoicePackRepository): VoicePackLookup

    @Binds
    @Singleton
    abstract fun bindVoiceClipPlayer(impl: AndroidVoiceClipPlayer): VoiceClipPlayer

    companion object {
        @Provides
        @Singleton
        @ApplicationScope
        fun provideApplicationScope(): CoroutineScope =
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}
