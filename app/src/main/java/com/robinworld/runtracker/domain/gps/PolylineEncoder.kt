package com.robinworld.runtracker.domain.gps

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sqrt

object PolylineEncoder {
    private const val PRECISION_FACTOR = 1e5

    fun encode(points: List<LatLon>): String {
        if (points.isEmpty()) return ""
        val validPoints = points.filter { GeoMath.isValidCoordinate(it) }
        if (validPoints.isEmpty()) return ""

        val out = StringBuilder(validPoints.size * 8)
        var prevLatE5 = 0L
        var prevLonE5 = 0L

        for (point in validPoints) {
            val latE5 = (point.latitude * PRECISION_FACTOR).roundToLong()
            val lonE5 = (point.longitude * PRECISION_FACTOR).roundToLong()
            encodeSignedValue(latE5 - prevLatE5, out)
            encodeSignedValue(lonE5 - prevLonE5, out)
            prevLatE5 = latE5
            prevLonE5 = lonE5
        }
        return out.toString()
    }

    fun decode(encoded: String): List<LatLon> {
        if (encoded.isEmpty()) return emptyList()
        val result = ArrayList<LatLon>()
        var index = 0
        var latE5 = 0L
        var lonE5 = 0L

        while (index < encoded.length) {
            val deltaLat = decodeSignedValue(encoded, index) ?: return emptyList()
            index = deltaLat.nextIndex
            if (index >= encoded.length) return emptyList()

            val deltaLon = decodeSignedValue(encoded, index) ?: return emptyList()
            index = deltaLon.nextIndex

            latE5 += deltaLat.value
            lonE5 += deltaLon.value

            val lat = latE5 / PRECISION_FACTOR
            val lon = lonE5 / PRECISION_FACTOR
            if (!GeoMath.isValidCoordinate(lat, lon)) {
                return emptyList()
            }
            result.add(LatLon(latitude = lat, longitude = lon))
        }
        return result
    }

    fun simplify(points: List<LatLon>, toleranceMeters: Double = 10.0): List<LatLon> {
        val validPoints = points.filter { GeoMath.isValidCoordinate(it) }
        if (validPoints.size <= 2) return validPoints
        if (!toleranceMeters.isFinite() || toleranceMeters <= 0.0) return validPoints

        val keep = BooleanArray(validPoints.size)
        keep[0] = true
        keep[validPoints.lastIndex] = true

        // Iterative Douglas-Peucker stack avoids StackOverflow on very long routes
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to validPoints.lastIndex)

        while (stack.isNotEmpty()) {
            val (startIdx, endIdx) = stack.removeLast()
            if (endIdx - startIdx <= 1) continue

            var maxDist = -1.0
            var maxIdx = -1
            val a = validPoints[startIdx]
            val b = validPoints[endIdx]

            for (i in (startIdx + 1) until endIdx) {
                val d = perpendicularDistanceMeters(validPoints[i], a, b)
                if (d > maxDist) {
                    maxDist = d
                    maxIdx = i
                }
            }

            if (maxDist > toleranceMeters && maxIdx != -1) {
                keep[maxIdx] = true
                stack.addLast(startIdx to maxIdx)
                stack.addLast(maxIdx to endIdx)
            }
        }

        val simplified = ArrayList<LatLon>(validPoints.size)
        for (i in validPoints.indices) {
            if (keep[i]) simplified.add(validPoints[i])
        }
        return simplified
    }

    fun encodeSimplified(points: List<LatLon>, toleranceMeters: Double = 10.0): String {
        return encode(simplify(points, toleranceMeters))
    }

    private fun encodeSignedValue(value: Long, out: StringBuilder) {
        var v = if (value < 0L) (value shl 1).inv() else (value shl 1)
        while (v >= 0x20L) {
            val chunk = ((0x20L or (v and 0x1fL)) + 63L).toInt()
            out.append(chunk.toChar())
            v = v ushr 5
        }
        out.append((v + 63L).toInt().toChar())
    }

    private data class DecodedInt(
        val value: Long,
        val nextIndex: Int,
    )

    private fun decodeSignedValue(encoded: String, startIndex: Int): DecodedInt? {
        var index = startIndex
        var result = 0L
        var shift = 0

        while (index < encoded.length) {
            val rawChar = encoded[index].code
            if (rawChar < 63 || rawChar > 126) return null
            val b = rawChar - 63
            index++
            if (shift >= 35) return null
            result = result or ((b and 0x1f).toLong() shl shift)
            shift += 5
            if (b < 0x20) {
                val signed = if ((result and 1L) != 0L) (result ushr 1).inv() else (result ushr 1)
                return DecodedInt(value = signed, nextIndex = index)
            }
        }
        return null
    }

    private fun perpendicularDistanceMeters(p: LatLon, a: LatLon, b: LatLon): Double {
        if (a == b) return GeoMath.haversineDistanceMeters(p, a)
        val refLatRad = Math.toRadians((a.latitude + b.latitude) / 2.0)
        val metersPerDegLat = 111_320.0
        val metersPerDegLon = 111_320.0 * cos(refLatRad).coerceAtLeast(1e-6)

        val ax = a.longitude * metersPerDegLon
        val ay = a.latitude * metersPerDegLat
        val bx = b.longitude * metersPerDegLon
        val by = b.latitude * metersPerDegLat
        val px = p.longitude * metersPerDegLon
        val py = p.latitude * metersPerDegLat

        val dx = bx - ax
        val dy = by - ay
        val lengthSq = dx * dx + dy * dy
        if (lengthSq <= 1e-9) return GeoMath.haversineDistanceMeters(p, a)
        val cross = abs(dy * px - dx * py + bx * ay - by * ax)
        return cross / sqrt(lengthSq)
    }
}
