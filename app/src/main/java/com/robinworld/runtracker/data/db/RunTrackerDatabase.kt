package com.robinworld.runtracker.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        RunEntity::class,
        TrackPointEntity::class,
        SplitEntity::class,
        ShoeEntity::class,
        PersonalRecordEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
@TypeConverters(DatabaseConverters::class)
abstract class RunTrackerDatabase : RoomDatabase() {
    abstract fun runDao(): RunDao
    abstract fun trackPointDao(): TrackPointDao
    abstract fun splitDao(): SplitDao
    abstract fun shoeDao(): ShoeDao
    abstract fun personalRecordDao(): PersonalRecordDao
}
