package com.robinworld.runtracker.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "shoes")
data class ShoeEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val brand: String = "",
    val initialDistanceMeters: Double = 0.0,
    val maxDistanceMeters: Double = DEFAULT_MAX_DISTANCE_METERS,
    val isDefault: Boolean = false,
    val isRetired: Boolean = false,
    val createdAtMs: Long,
) {
    companion object {
        const val DEFAULT_MAX_DISTANCE_METERS: Double = 650_000.0
    }
}
