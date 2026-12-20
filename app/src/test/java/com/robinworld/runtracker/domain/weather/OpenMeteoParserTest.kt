package com.robinworld.runtracker.domain.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OpenMeteoParserTest {

    @Test
    fun `parses full Open-Meteo current payload and normalizes wind direction and negative zero`() {
        val json = """
            {
              "latitude": 37.77,
              "longitude": -122.42,
              "current_units": {
                "temperature_2m": "°C",
                "wind_speed_10m": "km/h"
              },
              "current": {
                "time": "2026-12-20T18:00",
                "temperature_2m": -0.0,
                "apparent_temperature": -2.5,
                "relative_humidity_2m": 67.6,
                "wind_speed_10m": 18.4,
                "wind_gusts_10m": 29.1,
                "wind_direction_10m": 360.0,
                "weather_code": 2
              }
            }
        """.trimIndent()

        val snapshot = OpenMeteoParser.parseCurrentWeather(json)
        assertNotNull(snapshot)
        assertEquals(0.0, snapshot!!.temperatureC, 0.0)
        assertEquals(0L, java.lang.Double.doubleToRawLongBits(snapshot.temperatureC))
        assertEquals(-2.5, snapshot.feelsLikeC!!, 1e-9)
        assertEquals(68, snapshot.humidityPct)
        assertEquals(18.4, snapshot.windSpeedKmh, 1e-9)
        assertEquals(29.1, snapshot.windGustsKmh!!, 1e-9)
        assertEquals(0.0, snapshot.windDirectionDeg, 0.0)
        assertEquals(2, snapshot.weatherCode)
    }

    @Test
    fun `parses minimal required current fields leaving optional fields null`() {
        val json = """
            {
              "current": {
                "temperature_2m": 14.2,
                "wind_speed_10m": 8.0,
                "wind_direction_10m": -45.0,
                "weather_code": 0
              }
            }
        """.trimIndent()

        val snapshot = OpenMeteoParser.parseCurrentWeather(json)
        assertNotNull(snapshot)
        assertEquals(14.2, snapshot!!.temperatureC, 1e-9)
        assertNull(snapshot.feelsLikeC)
        assertNull(snapshot.humidityPct)
        assertEquals(8.0, snapshot.windSpeedKmh, 1e-9)
        assertNull(snapshot.windGustsKmh)
        assertEquals(315.0, snapshot.windDirectionDeg, 1e-9)
        assertEquals(0, snapshot.weatherCode)
    }

    @Test
    fun `accepts explicit null optional fields and exact float weather code`() {
        val json = """
            {
              "current": {
                "temperature_2m": 21.5,
                "apparent_temperature": null,
                "relative_humidity_2m": null,
                "wind_speed_10m": 0.0,
                "wind_gusts_10m": null,
                "wind_direction_10m": 180,
                "weather_code": 61.0
              }
            }
        """.trimIndent()

        val snapshot = OpenMeteoParser.parseCurrentWeather(json)
        assertNotNull(snapshot)
        assertEquals(61, snapshot!!.weatherCode)
        assertNull(snapshot.feelsLikeC)
        assertNull(snapshot.humidityPct)
        assertNull(snapshot.windGustsKmh)
    }

    @Test
    fun `fails closed to null on malformed missing non-finite wrong-type or out-of-range inputs`() {
        val invalidPayloads = listOf(
            "",
            "   ",
            "not json",
            "[]",
            "{}",
            """{"current": null}""",
            """{"current": []}""",
            // Missing required fields
            """{"current": {"wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "wind_speed_10m": 10, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "wind_speed_10m": 10, "wind_direction_10m": 90}}""",
            // Wrong types
            """{"current": {"temperature_2m": "15", "wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "apparent_temperature": "cold", "wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "relative_humidity_2m": "50%", "wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "wind_speed_10m": 10, "wind_gusts_10m": true, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": 2.5}}""",
            // Non-finite
            """{"current": {"temperature_2m": NaN, "wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 1e309, "wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "wind_speed_10m": Infinity, "wind_direction_10m": 90, "weather_code": 0}}""",
            // Out of range
            """{"current": {"temperature_2m": 99.0, "wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "apparent_temperature": -150, "wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "relative_humidity_2m": 105, "wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "wind_speed_10m": -1, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "wind_speed_10m": 10, "wind_gusts_10m": -5, "wind_direction_10m": 90, "weather_code": 0}}""",
            """{"current": {"temperature_2m": 15, "wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": -1}}""",
            """{"current": {"temperature_2m": 15, "wind_speed_10m": 10, "wind_direction_10m": 90, "weather_code": 100}}""",
        )

        for (payload in invalidPayloads) {
            assertNull("Expected null for invalid payload: $payload", OpenMeteoParser.parseCurrentWeather(payload))
        }
    }
}
