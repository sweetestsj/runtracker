package com.robinworld.runtracker.domain.weather

data class WeatherSnapshot(
    val temperatureC: Double,
    val feelsLikeC: Double? = null,
    val humidityPct: Int? = null,
    val windSpeedKmh: Double,
    val windGustsKmh: Double? = null,
    val windDirectionDeg: Double,
    val weatherCode: Int,
) {
    companion object {
        const val MIN_TEMP_C: Double = -90.0
        const val MAX_TEMP_C: Double = 65.0
        const val MIN_FEELS_LIKE_C: Double = -100.0
        const val MAX_FEELS_LIKE_C: Double = 80.0
        const val MAX_WIND_KMH: Double = 500.0
        const val MAX_GUST_KMH: Double = 600.0
        const val MIN_WMO_CODE: Int = 0
        const val MAX_WMO_CODE: Int = 99

        fun createValidated(
            temperatureC: Double,
            feelsLikeC: Double? = null,
            humidityPct: Int? = null,
            windSpeedKmh: Double,
            windGustsKmh: Double? = null,
            windDirectionDeg: Double,
            weatherCode: Int,
        ): WeatherSnapshot? {
            if (!temperatureC.isFinite() || temperatureC !in MIN_TEMP_C..MAX_TEMP_C) return null
            if (!windSpeedKmh.isFinite() || windSpeedKmh !in 0.0..MAX_WIND_KMH) return null
            val normDir = WindEffectCalculator.normalizeDegrees(windDirectionDeg) ?: return null
            if (weatherCode !in MIN_WMO_CODE..MAX_WMO_CODE) return null

            val cleanFeelsLike = feelsLikeC
                ?.takeIf { it.isFinite() && it in MIN_FEELS_LIKE_C..MAX_FEELS_LIKE_C }
                ?.let(::normalizeZero)
            val cleanHumidity = humidityPct?.takeIf { it in 0..100 }
            val cleanGusts = windGustsKmh
                ?.takeIf { it.isFinite() && it in 0.0..MAX_GUST_KMH }
                ?.let(::normalizeZero)

            return WeatherSnapshot(
                temperatureC = normalizeZero(temperatureC),
                feelsLikeC = cleanFeelsLike,
                humidityPct = cleanHumidity,
                windSpeedKmh = normalizeZero(windSpeedKmh),
                windGustsKmh = cleanGusts,
                windDirectionDeg = normDir,
                weatherCode = weatherCode,
            )
        }

        private fun normalizeZero(value: Double): Double = if (value == 0.0) 0.0 else value
    }
}

sealed interface WeatherLoadState {
    data object Idle : WeatherLoadState
    data object Loading : WeatherLoadState
    data class Loaded(val snapshot: WeatherSnapshot) : WeatherLoadState
    data object Unavailable : WeatherLoadState
}
