package com.robinworld.runtracker.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "personal_records",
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
        Index(value = ["distanceKey"]),
    ],
)
data class PersonalRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val distanceKey: String,
    val targetDistanceMeters: Double,
    val runId: Long,
    val durationMs: Long,
    val achievedAtMs: Long,
    val startPointIndex: Int,
    val endPointIndex: Int,
    val isCurrentBest: Boolean = true,
)
