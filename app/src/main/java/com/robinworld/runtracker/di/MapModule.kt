package com.robinworld.runtracker.di

import android.content.Context
import com.robinworld.runtracker.data.map.HttpMapTileLoader
import com.robinworld.runtracker.data.map.MapTileLoader
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object MapModule {

    @Provides
    @Singleton
    fun provideMapTileLoader(
        @ApplicationContext context: Context,
    ): MapTileLoader = HttpMapTileLoader(cacheDir = context.cacheDir)
}
