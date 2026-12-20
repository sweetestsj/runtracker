package com.robinworld.runtracker.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        RunEntity::class,
        TrackPointEntity::class,
        SplitEntity::class,
        ShoeEntity::class,
        PersonalRecordEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
@TypeConverters(DatabaseConverters::class)
abstract class RunTrackerDatabase : RoomDatabase() {
    abstract fun runDao(): RunDao
    abstract fun trackPointDao(): TrackPointDao
    abstract fun splitDao(): SplitDao
    abstract fun shoeDao(): ShoeDao
    abstract fun personalRecordDao(): PersonalRecordDao

    companion object {
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE runs ADD COLUMN weatherTempC REAL")
                db.execSQL("ALTER TABLE runs ADD COLUMN weatherFeelsLikeC REAL")
                db.execSQL("ALTER TABLE runs ADD COLUMN weatherHumidityPct INTEGER")
                db.execSQL("ALTER TABLE runs ADD COLUMN weatherWindSpeedKmh REAL")
                db.execSQL("ALTER TABLE runs ADD COLUMN weatherWindGustsKmh REAL")
                db.execSQL("ALTER TABLE runs ADD COLUMN weatherWindDirectionDeg REAL")
                db.execSQL("ALTER TABLE runs ADD COLUMN weatherCode INTEGER")
            }
        }
    }
}
