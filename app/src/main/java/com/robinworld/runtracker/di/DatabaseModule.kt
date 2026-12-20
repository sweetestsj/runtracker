package com.robinworld.runtracker.di

import android.content.Context
import androidx.room.Room
import com.robinworld.runtracker.data.db.PersonalRecordDao
import com.robinworld.runtracker.data.db.RunDao
import com.robinworld.runtracker.data.db.RunTrackerDatabase
import com.robinworld.runtracker.data.db.ShoeDao
import com.robinworld.runtracker.data.db.SplitDao
import com.robinworld.runtracker.data.db.TrackPointDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    private const val DATABASE_NAME = "runtracker.db"

    @Provides
    @Singleton
    fun provideRunTrackerDatabase(
        @ApplicationContext context: Context,
    ): RunTrackerDatabase {
        return Room.databaseBuilder(
            context,
            RunTrackerDatabase::class.java,
            DATABASE_NAME,
        )
            .addMigrations(RunTrackerDatabase.MIGRATION_1_2)
            .build()
    }

    @Provides
    fun provideRunDao(database: RunTrackerDatabase): RunDao = database.runDao()

    @Provides
    fun provideTrackPointDao(database: RunTrackerDatabase): TrackPointDao =
        database.trackPointDao()

    @Provides
    fun provideSplitDao(database: RunTrackerDatabase): SplitDao = database.splitDao()

    @Provides
    fun provideShoeDao(database: RunTrackerDatabase): ShoeDao = database.shoeDao()

    @Provides
    fun providePersonalRecordDao(database: RunTrackerDatabase): PersonalRecordDao =
        database.personalRecordDao()
}
