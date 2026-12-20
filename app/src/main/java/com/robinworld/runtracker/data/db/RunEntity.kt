package com.robinworld.runtracker.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.robinworld.runtracker.domain.weather.WeatherSnapshot

@Entity(
    tableName = "runs",
    foreignKeys = [
        ForeignKey(
            entity = ShoeEntity::class,
            parentColumns = ["id"],
            childColumns = ["shoeId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["shoeId"]),
        Index(value = ["startedAtMs"]),
        Index(value = ["status"]),
    ],
)
data class RunEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val status: RunStatus = RunStatus.IN_PROGRESS,
    val title: String = "",
    val notes: String = "",
    val runType: RunType = RunType.EASY,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val elapsedTimeMs: Long = 0L,
    val movingTimeMs: Long = 0L,
    val distanceMeters: Double = 0.0,
    val elevationGainMeters: Double = 0.0,
    val elevationLossMeters: Double = 0.0,
    val avgPaceSecPerKm: Double? = null,
    val ngpSecPerKm: Double? = null,
    val rtss: Double? = null,
    val shoeId: Long? = null,
    val encodedPolyline: String? = null,
    val weatherTempC: Double? = null,
    val weatherFeelsLikeC: Double? = null,
    val weatherHumidityPct: Int? = null,
    val weatherWindSpeedKmh: Double? = null,
    val weatherWindGustsKmh: Double? = null,
    val weatherWindDirectionDeg: Double? = null,
    val weatherCode: Int? = null,
)

fun RunEntity.toWeatherSnapshot(): WeatherSnapshot? {
    val tempC = weatherTempC ?: return null
    val windSpeed = weatherWindSpeedKmh ?: return null
    val windDir = weatherWindDirectionDeg ?: return null
    val code = weatherCode ?: return null
    return WeatherSnapshot.createValidated(
        temperatureC = tempC,
        feelsLikeC = weatherFeelsLikeC,
        humidityPct = weatherHumidityPct,
        windSpeedKmh = windSpeed,
        windGustsKmh = weatherWindGustsKmh,
        windDirectionDeg = windDir,
        weatherCode = code,
    )
}
