package com.robinworld.runtracker.domain.weather

import com.robinworld.runtracker.data.prefs.DistanceUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WindEffectCalculatorTest {

    @Test
    fun `normalizes degrees and computes 16-point and 8-point compass directions`() {
        assertEquals(0.0, WindEffectCalculator.normalizeDegrees(0.0)!!, 0.0)
        assertEquals(0.0, WindEffectCalculator.normalizeDegrees(-0.0)!!, 0.0)
        assertEquals(0.0, WindEffectCalculator.normalizeDegrees(360.0)!!, 0.0)
        assertEquals(315.0, WindEffectCalculator.normalizeDegrees(-45.0)!!, 1e-9)
        assertEquals(5.0, WindEffectCalculator.normalizeDegrees(725.0)!!, 1e-9)
        assertNull(WindEffectCalculator.normalizeDegrees(Double.NaN))
        assertNull(WindEffectCalculator.normalizeDegrees(Double.POSITIVE_INFINITY))

        assertEquals("N", WindEffectCalculator.compassDirection16(0.0))
        assertEquals("N", WindEffectCalculator.compassDirection16(348.75))
        assertEquals("N", WindEffectCalculator.compassDirection16(359.9))
        assertEquals("NNE", WindEffectCalculator.compassDirection16(22.5))
        assertEquals("NE", WindEffectCalculator.compassDirection16(45.0))
        assertEquals("E", WindEffectCalculator.compassDirection16(90.0))
        assertEquals("SE", WindEffectCalculator.compassDirection16(135.0))
        assertEquals("S", WindEffectCalculator.compassDirection16(180.0))
        assertEquals("SW", WindEffectCalculator.compassDirection16(225.0))
        assertEquals("W", WindEffectCalculator.compassDirection16(270.0))
        assertEquals("NW", WindEffectCalculator.compassDirection16(315.0))
        assertEquals("NNW", WindEffectCalculator.compassDirection16(337.5))
        assertNull(WindEffectCalculator.compassDirection16(Double.NaN))

        assertEquals("N", WindEffectCalculator.compassDirection8(0.0))
        assertEquals("N", WindEffectCalculator.compassDirection8(359.0))
        assertEquals("NE", WindEffectCalculator.compassDirection8(45.0))
        assertEquals("E", WindEffectCalculator.compassDirection8(90.0))
        assertEquals("SE", WindEffectCalculator.compassDirection8(135.0))
        assertEquals("S", WindEffectCalculator.compassDirection8(180.0))
        assertEquals("SW", WindEffectCalculator.compassDirection8(225.0))
        assertEquals("W", WindEffectCalculator.compassDirection8(270.0))
        assertEquals("NW", WindEffectCalculator.compassDirection8(315.0))
        assertNull(WindEffectCalculator.compassDirection8(Double.NEGATIVE_INFINITY))
    }

    @Test
    fun `windFlowBearingDeg points opposite meteorological windFromDeg`() {
        assertEquals(180.0, WindEffectCalculator.windFlowBearingDeg(0.0)!!, 1e-9)
        assertEquals(0.0, WindEffectCalculator.windFlowBearingDeg(180.0)!!, 1e-9)
        assertEquals(135.0, WindEffectCalculator.windFlowBearingDeg(315.0)!!, 1e-9)
        assertEquals(270.0, WindEffectCalculator.windFlowBearingDeg(90.0)!!, 1e-9)
        assertNull(WindEffectCalculator.windFlowBearingDeg(Double.NaN))
    }

    @Test
    fun `maps WMO weather codes cleanly with Unknown fallback`() {
        assertEquals("Clear", WindEffectCalculator.wmoWeatherLabel(0))
        assertEquals("Mainly Clear", WindEffectCalculator.wmoWeatherLabel(1))
        assertEquals("Partly Cloudy", WindEffectCalculator.wmoWeatherLabel(2))
        assertEquals("Overcast", WindEffectCalculator.wmoWeatherLabel(3))
        assertEquals("Fog", WindEffectCalculator.wmoWeatherLabel(45))
        assertEquals("Drizzle", WindEffectCalculator.wmoWeatherLabel(53))
        assertEquals("Rain", WindEffectCalculator.wmoWeatherLabel(63))
        assertEquals("Snow", WindEffectCalculator.wmoWeatherLabel(71))
        assertEquals("Showers", WindEffectCalculator.wmoWeatherLabel(80))
        assertEquals("Snow Showers", WindEffectCalculator.wmoWeatherLabel(85))
        assertEquals("Thunderstorm", WindEffectCalculator.wmoWeatherLabel(95))
        assertEquals("Unknown", WindEffectCalculator.wmoWeatherLabel(999))
        assertEquals("Unknown", WindEffectCalculator.wmoWeatherLabel(-1))
    }

    @Test
    fun `computes cardinal forward bearings and fails closed on invalid or identical points`() {
        assertEquals(0.0, WindEffectCalculator.computeRunBearingDeg(0.0, 0.0, 1.0, 0.0)!!, 1e-4)
        assertEquals(90.0, WindEffectCalculator.computeRunBearingDeg(0.0, 0.0, 0.0, 1.0)!!, 1e-4)
        assertEquals(180.0, WindEffectCalculator.computeRunBearingDeg(1.0, 0.0, 0.0, 0.0)!!, 1e-4)
        assertEquals(270.0, WindEffectCalculator.computeRunBearingDeg(0.0, 1.0, 0.0, 0.0)!!, 1e-4)

        assertNull(WindEffectCalculator.computeRunBearingDeg(37.0, -122.0, 37.0, -122.0))
        assertNull(WindEffectCalculator.computeRunBearingDeg(95.0, 0.0, 0.0, 0.0))
        assertNull(WindEffectCalculator.computeRunBearingDeg(0.0, 0.0, Double.NaN, 1.0))
    }

    @Test
    fun `classifies headwind tailwind crosswind symmetrically and calm below 5 kmh`() {
        // Calm threshold works even when bearing/wind direction are null
        val calm = WindEffectCalculator.classifyWindEffect(null, null, 4.9)
        assertNotNull(calm)
        assertEquals("Calm", calm!!.label)
        assertEquals(0.0, calm.headwindComponentKmh, 0.0)

        // Running North (0°) with wind FROM North (0°) -> Headwind (+20)
        val head = WindEffectCalculator.classifyWindEffect(0.0, 0.0, 20.0)!!
        assertEquals("Headwind", head.label)
        assertEquals(20.0, head.headwindComponentKmh, 1e-6)

        // Running North (0°) with wind FROM South (180°) -> Tailwind (-20)
        val tail = WindEffectCalculator.classifyWindEffect(0.0, 180.0, 20.0)!!
        assertEquals("Tailwind", tail.label)
        assertEquals(-20.0, tail.headwindComponentKmh, 1e-6)

        // Crosswind symmetry: East (90°) and West (270°)
        val crossE = WindEffectCalculator.classifyWindEffect(0.0, 90.0, 20.0)!!
        val crossW = WindEffectCalculator.classifyWindEffect(0.0, 270.0, 20.0)!!
        assertEquals("Crosswind", crossE.label)
        assertEquals("Crosswind", crossW.label)
        assertEquals(0.0, crossE.headwindComponentKmh, 1e-6)
        assertEquals(0.0, crossW.headwindComponentKmh, 1e-6)

        // Boundary wraparound symmetry: 10° vs 350° with 0° heading
        val headLeft = WindEffectCalculator.classifyWindEffect(0.0, 350.0, 15.0)!!
        val headRight = WindEffectCalculator.classifyWindEffect(0.0, 10.0, 15.0)!!
        assertEquals("Headwind", headLeft.label)
        assertEquals("Headwind", headRight.label)
        assertEquals(headLeft.headwindComponentKmh, headRight.headwindComponentKmh, 1e-6)

        // Exact 45° / 315° -> Headwind, 135° / 225° -> Tailwind
        assertEquals("Headwind", WindEffectCalculator.classifyWindEffect(0.0, 45.0, 10.0)!!.label)
        assertEquals("Headwind", WindEffectCalculator.classifyWindEffect(0.0, 315.0, 10.0)!!.label)
        assertEquals("Tailwind", WindEffectCalculator.classifyWindEffect(0.0, 135.0, 10.0)!!.label)
        assertEquals("Tailwind", WindEffectCalculator.classifyWindEffect(0.0, 225.0, 10.0)!!.label)

        // Fail closed
        assertNull(WindEffectCalculator.classifyWindEffect(null, 90.0, 10.0))
        assertNull(WindEffectCalculator.classifyWindEffect(90.0, null, 10.0))
        assertNull(WindEffectCalculator.classifyWindEffect(0.0, 0.0, -2.0))
        assertNull(WindEffectCalculator.classifyWindEffect(0.0, 0.0, Double.NaN))
    }

    @Test
    fun `formats temperature wind speed direction and humidity in KM and MILE using Locale ROOT`() {
        assertEquals("18°C", WindEffectCalculator.formatTemperature(18.2, DistanceUnit.KM))
        assertEquals("65°F", WindEffectCalculator.formatTemperature(18.2, DistanceUnit.MILE))
        assertEquals("0°C", WindEffectCalculator.formatTemperature(0.0, DistanceUnit.KM))
        assertEquals("32°F", WindEffectCalculator.formatTemperature(0.0, DistanceUnit.MILE))
        assertEquals("--", WindEffectCalculator.formatTemperature(Double.NaN, DistanceUnit.KM))

        assertEquals("16 km/h", WindEffectCalculator.formatWindSpeed(16.09, DistanceUnit.KM))
        assertEquals("10 mph", WindEffectCalculator.formatWindSpeed(16.09, DistanceUnit.MILE))
        assertEquals("--", WindEffectCalculator.formatWindSpeed(-1.0, DistanceUnit.KM))

        assertEquals("NW 315°", WindEffectCalculator.formatWindDirection(315.0))
        assertEquals("N 0°", WindEffectCalculator.formatWindDirection(359.8))
        assertEquals("--", WindEffectCalculator.formatWindDirection(null))

        assertEquals("62%", WindEffectCalculator.formatHumidity(62))
        assertEquals("--", WindEffectCalculator.formatHumidity(101))
        assertEquals("--", WindEffectCalculator.formatHumidity(-5))
        assertEquals("--", WindEffectCalculator.formatHumidity(null))
    }
}
