package com.robinworld.runtracker.domain.gps

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(
    val latitude: Double,
    val longitude: Double,
)

data class RoutePoint(
    val latitude: Double,
    val longitude: Double,
    val segmentIndex: Int = 0,
) {
    fun toLatLon(): LatLon = LatLon(latitude, longitude)
}

object GeoMath {
    const val EARTH_RADIUS_METERS: Double = 6_371_000.0
    const val METERS_PER_KM: Double = 1_000.0
    const val METERS_PER_MILE: Double = 1_609.344

    fun isValidCoordinate(latitude: Double, longitude: Double): Boolean {
        return latitude.isFinite() &&
            longitude.isFinite() &&
            latitude in -90.0..90.0 &&
            longitude in -180.0..180.0
    }

    fun isValidCoordinate(point: LatLon): Boolean {
        return isValidCoordinate(point.latitude, point.longitude)
    }

    fun isValidCoordinate(point: RoutePoint): Boolean {
        return isValidCoordinate(point.latitude, point.longitude)
    }

    fun haversineDistanceMeters(a: LatLon, b: LatLon): Double {
        return haversineDistanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
    }

    fun haversineDistanceMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double {
        if (!isValidCoordinate(lat1, lon1) || !isValidCoordinate(lat2, lon2)) {
            return 0.0
        }
        if (lat1 == lat2 && lon1 == lon2) {
            return 0.0
        }

        val lat1Rad = Math.toRadians(lat1)
        val lat2Rad = Math.toRadians(lat2)
        val deltaLat = Math.toRadians(lat2 - lat1)
        val deltaLon = Math.toRadians(lon2 - lon1)

        val sinHalfLat = sin(deltaLat / 2.0)
        val sinHalfLon = sin(deltaLon / 2.0)
        val a = (sinHalfLat * sinHalfLat) +
            cos(lat1Rad) * cos(lat2Rad) * (sinHalfLon * sinHalfLon)
        val clampedA = a.coerceIn(0.0, 1.0)
        val c = 2.0 * atan2(sqrt(clampedA), sqrt(1.0 - clampedA))
        val distance = EARTH_RADIUS_METERS * c
        return if (distance.isFinite() && distance >= 0.0) distance else 0.0
    }
}
