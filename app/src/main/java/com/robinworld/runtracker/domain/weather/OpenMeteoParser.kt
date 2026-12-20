package com.robinworld.runtracker.domain.weather

import com.robinworld.runtracker.domain.export.JsonParseResult
import com.robinworld.runtracker.domain.export.JsonValue
import com.robinworld.runtracker.domain.export.PureJson
import kotlin.math.roundToInt

/**
 * Pure-Kotlin Open-Meteo `current` JSON response parser backed by [PureJson]
 * (zero `org.json` / `android.*` imports). Fails closed to `null` on any malformed,
 * missing, out-of-range, or non-finite data.
 */
object OpenMeteoParser {

    fun parseCurrentWeather(json: String): WeatherSnapshot? {
        if (json.isBlank()) return null
        val root = when (val parsed = PureJson.parse(json)) {
            is JsonParseResult.Error -> return null
            is JsonParseResult.Success -> (parsed.value as? JsonValue.Obj)?.fields ?: return null
        }
        val current = (root["current"] as? JsonValue.Obj)?.fields ?: return null

        val tempC = current["temperature_2m"]?.asFiniteDoubleOrNull() ?: return null
        val windSpeedKmh = current["wind_speed_10m"]?.asFiniteDoubleOrNull() ?: return null
        val windDirectionDeg = current["wind_direction_10m"]?.asFiniteDoubleOrNull() ?: return null
        val weatherCode = current["weather_code"]?.asExactIntOrNull() ?: return null

        val feelsLikeC = when (val raw = current["apparent_temperature"]) {
            null, JsonValue.Null -> null
            else -> {
                val parsed = raw.asFiniteDoubleOrNull() ?: return null
                if (parsed !in WeatherSnapshot.MIN_FEELS_LIKE_C..WeatherSnapshot.MAX_FEELS_LIKE_C) {
                    return null
                }
                parsed
            }
        }
        val humidityPct = when (val raw = current["relative_humidity_2m"]) {
            null, JsonValue.Null -> null
            else -> {
                val parsed = raw.asFiniteDoubleOrNull() ?: return null
                if (parsed !in 0.0..100.0) return null
                parsed.roundToInt()
            }
        }
        val windGustsKmh = when (val raw = current["wind_gusts_10m"]) {
            null, JsonValue.Null -> null
            else -> {
                val parsed = raw.asFiniteDoubleOrNull() ?: return null
                if (parsed !in 0.0..WeatherSnapshot.MAX_GUST_KMH) return null
                parsed
            }
        }

        return WeatherSnapshot.createValidated(
            temperatureC = tempC,
            feelsLikeC = feelsLikeC,
            humidityPct = humidityPct,
            windSpeedKmh = windSpeedKmh,
            windGustsKmh = windGustsKmh,
            windDirectionDeg = windDirectionDeg,
            weatherCode = weatherCode,
        )
    }

    private fun JsonValue.asFiniteDoubleOrNull(): Double? {
        val raw = (this as? JsonValue.Num)?.raw ?: return null
        return raw.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun JsonValue.asExactIntOrNull(): Int? {
        val raw = (this as? JsonValue.Num)?.raw ?: return null
        raw.toIntOrNull()?.let { return it }
        val asDouble = raw.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        val rounded = asDouble.roundToInt()
        return if (asDouble == rounded.toDouble()) rounded else null
    }
}
