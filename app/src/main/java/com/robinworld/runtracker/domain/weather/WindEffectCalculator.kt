package com.robinworld.runtracker.domain.weather

import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.domain.gps.GeoMath
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

data class WindEffect(
    val label: String,
    val headwindComponentKmh: Double,
)

object WindEffectCalculator {
    const val CALM_THRESHOLD_KMH: Double = 5.0
    const val KMH_TO_MPH: Double = 0.621371192237334

    private val COMPASS_16 = arrayOf(
        "N", "NNE", "NE", "ENE",
        "E", "ESE", "SE", "SSE",
        "S", "SSW", "SW", "WSW",
        "W", "WNW", "NW", "NNW",
    )

    private val COMPASS_8 = arrayOf(
        "N", "NE", "E", "SE",
        "S", "SW", "W", "NW",
    )

    fun normalizeDegrees(degrees: Double): Double? {
        if (!degrees.isFinite()) return null
        val mod = ((degrees % 360.0) + 360.0) % 360.0
        return if (mod >= 360.0 || mod == 0.0) 0.0 else mod
    }

    /**
     * Meteorological wind direction represents where wind blows FROM.
     * The downwind flow vector (where the arrow points) is opposite (+180°).
     */
    fun windFlowBearingDeg(windFromDeg: Double): Double? {
        if (!windFromDeg.isFinite()) return null
        return normalizeDegrees(windFromDeg + 180.0)
    }

    fun compassDirection16(degrees: Double): String? {
        val norm = normalizeDegrees(degrees) ?: return null
        val index = ((norm + 11.25) / 22.5).toInt() % COMPASS_16.size
        return COMPASS_16[index]
    }

    fun compassDirection8(degrees: Double): String? {
        val norm = normalizeDegrees(degrees) ?: return null
        val index = ((norm + 22.5) / 45.0).toInt() % COMPASS_8.size
        return COMPASS_8[index]
    }

    fun wmoWeatherLabel(weatherCode: Int): String = when (weatherCode) {
        0 -> "Clear"
        1 -> "Mainly Clear"
        2 -> "Partly Cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing Drizzle"
        61, 63, 65 -> "Rain"
        66, 67 -> "Freezing Rain"
        71, 73, 75 -> "Snow"
        77 -> "Snow Grains"
        80, 81, 82 -> "Showers"
        85, 86 -> "Snow Showers"
        95, 96, 99 -> "Thunderstorm"
        else -> "Unknown"
    }

    /**
     * Initial spherical forward azimuth from start to end in `[0.0, 360.0)`.
     * Fails closed to `null` on invalid coordinates or identical/near-zero distance (< 1m).
     */
    fun computeRunBearingDeg(
        startLat: Double,
        startLon: Double,
        endLat: Double,
        endLon: Double,
    ): Double? {
        if (!GeoMath.isValidCoordinate(startLat, startLon) ||
            !GeoMath.isValidCoordinate(endLat, endLon)
        ) {
            return null
        }
        val distanceMeters = GeoMath.haversineDistanceMeters(startLat, startLon, endLat, endLon)
        if (!distanceMeters.isFinite() || distanceMeters < 1.0) return null

        val lat1 = Math.toRadians(startLat)
        val lat2 = Math.toRadians(endLat)
        val dLon = Math.toRadians(endLon - startLon)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        if (!x.isFinite() || !y.isFinite() || (x == 0.0 && y == 0.0)) return null
        return normalizeDegrees(Math.toDegrees(atan2(y, x)))
    }

    /**
     * Classifies wind effect relative to a runner's heading.
     * Meteorological `windFromDeg` is where wind blows **FROM**:
     * - `windFromDeg == runBearingDeg` -> running directly into a Headwind (`+windSpeedKmh`).
     * - `180°` opposite -> running with a Tailwind (`-windSpeedKmh`).
     * - `~90°` perpendicular -> Crosswind (`~0.0`).
     * - `< 5 km/h` -> Calm (`0.0`), even if bearing is unavailable.
     */
    fun classifyWindEffect(
        runBearingDeg: Double?,
        windFromDeg: Double?,
        windSpeedKmh: Double,
    ): WindEffect? {
        if (!windSpeedKmh.isFinite() || windSpeedKmh < 0.0) return null
        if (windSpeedKmh < CALM_THRESHOLD_KMH) {
            return WindEffect(label = "Calm", headwindComponentKmh = 0.0)
        }
        val normBearing = runBearingDeg?.let { normalizeDegrees(it) } ?: return null
        val normWindFrom = windFromDeg?.let { normalizeDegrees(it) } ?: return null

        val signedDiff = ((normWindFrom - normBearing + 540.0) % 360.0) - 180.0
        val absDiff = abs(signedDiff)
        val rawHeadwind = windSpeedKmh * cos(Math.toRadians(signedDiff))
        val cleanHeadwind = if (!rawHeadwind.isFinite() || abs(rawHeadwind) < 1e-9) 0.0 else rawHeadwind

        val label = when {
            absDiff <= 45.0 -> "Headwind"
            absDiff >= 135.0 -> "Tailwind"
            else -> "Crosswind"
        }
        return WindEffect(label = label, headwindComponentKmh = cleanHeadwind)
    }

    fun formatTemperature(tempC: Double?, unit: DistanceUnit): String {
        if (tempC == null || !tempC.isFinite()) return "--"
        return when (unit) {
            DistanceUnit.KM -> "${tempC.roundToInt()}°C"
            DistanceUnit.MILE -> "${((tempC * 9.0 / 5.0) + 32.0).roundToInt()}°F"
        }
    }

    fun windSpeedUnitLabel(unit: DistanceUnit): String = when (unit) {
        DistanceUnit.KM -> "km/h"
        DistanceUnit.MILE -> "mph"
    }

    fun formatWindSpeedValue(speedKmh: Double?, unit: DistanceUnit): String {
        if (speedKmh == null || !speedKmh.isFinite() || speedKmh < 0.0) return "--"
        val converted = when (unit) {
            DistanceUnit.KM -> speedKmh
            DistanceUnit.MILE -> speedKmh * KMH_TO_MPH
        }
        return String.format(Locale.ROOT, "%d", converted.roundToLong().coerceAtLeast(0L))
    }

    fun formatWindSpeed(speedKmh: Double?, unit: DistanceUnit): String {
        val value = formatWindSpeedValue(speedKmh, unit)
        return if (value == "--") "--" else "$value ${windSpeedUnitLabel(unit)}"
    }

    fun formatWindDirection(degrees: Double?): String {
        if (degrees == null || !degrees.isFinite()) return "--"
        val norm = normalizeDegrees(degrees) ?: return "--"
        val compass = compassDirection16(norm) ?: return "--"
        val roundedDeg = norm.roundToInt() % 360
        return String.format(Locale.ROOT, "%s %d°", compass, roundedDeg)
    }

    fun formatHumidity(humidityPct: Int?): String {
        if (humidityPct == null || humidityPct !in 0..100) return "--"
        return String.format(Locale.ROOT, "%d%%", humidityPct)
    }
}
