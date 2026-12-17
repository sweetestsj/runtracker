package com.robinworld.runtracker.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.robinworld.runtracker.data.prefs.DistanceUnit

@Entity(
    tableName = "splits",
    foreignKeys = [
        ForeignKey(
            entity = RunEntity::class,
            parentColumns = ["id"],
            childColumns = ["runId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["runId"]),
    ],
)
data class SplitEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val runId: Long,
    val unitType: DistanceUnit,
    val splitNumber: Int,
    val distanceMeters: Double,
    val durationMs: Long,
    val elevationGainMeters: Double = 0.0,
    val elevationLossMeters: Double = 0.0,
    val avgGradeAdjustedPaceSecPerKm: Double? = null,
)
