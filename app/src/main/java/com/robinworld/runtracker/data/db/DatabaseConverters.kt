package com.robinworld.runtracker.data.db

import androidx.room.TypeConverter
import com.robinworld.runtracker.data.prefs.DistanceUnit

class DatabaseConverters {
    @TypeConverter
    fun fromRunStatus(status: RunStatus): String = status.name

    @TypeConverter
    fun toRunStatus(raw: String?): RunStatus = RunStatus.fromStorage(raw)

    @TypeConverter
    fun fromRunType(type: RunType): String = type.name

    @TypeConverter
    fun toRunType(raw: String?): RunType = RunType.fromStorage(raw)

    @TypeConverter
    fun fromDistanceUnit(unit: DistanceUnit): String = unit.name

    @TypeConverter
    fun toDistanceUnit(raw: String?): DistanceUnit = DistanceUnit.fromStorage(raw)
}
