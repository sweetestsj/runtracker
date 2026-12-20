package com.robinworld.runtracker.data.weather

import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.domain.weather.OpenMeteoParser
import com.robinworld.runtracker.domain.weather.WeatherSnapshot
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface WeatherClient {
    suspend fun fetchCurrentWeather(latitude: Double, longitude: Double): WeatherSnapshot?
}

@Singleton
class OpenMeteoWeatherClient(
    private val baseUrl: String,
    private val connectTimeoutMs: Int,
    private val readTimeoutMs: Int,
) : WeatherClient {

    @Inject
    constructor() : this(
        baseUrl = DEFAULT_BASE_URL,
        connectTimeoutMs = DEFAULT_TIMEOUT_MS,
        readTimeoutMs = DEFAULT_TIMEOUT_MS,
    )

    override suspend fun fetchCurrentWeather(
        latitude: Double,
        longitude: Double,
    ): WeatherSnapshot? = withContext(Dispatchers.IO) {
        if (!GeoMath.isValidCoordinate(latitude, longitude)) return@withContext null
        var connection: HttpURLConnection? = null
        try {
            val requestUrl = buildRequestUrl(baseUrl, latitude, longitude)
            val url = URL(requestUrl)
            if (url.protocol != "https" && url.protocol != "http") return@withContext null
            connection = (url.openConnection() as? HttpURLConnection) ?: return@withContext null
            connection.requestMethod = "GET"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.useCaches = false
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "application/json")

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext null
            }

            val body = connection.inputStream.use { stream ->
                readBoundedUtf8(stream, MAX_RESPONSE_BYTES)
            } ?: return@withContext null

            OpenMeteoParser.parseCurrentWeather(body)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun readBoundedUtf8(
        stream: java.io.InputStream,
        maxBytes: Int,
    ): String? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(2048)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return String(out.toByteArray(), StandardCharsets.UTF_8)
    }

    companion object {
        const val DEFAULT_BASE_URL: String = "https://api.open-meteo.com/v1/forecast"
        const val DEFAULT_TIMEOUT_MS: Int = 5_000
        const val MAX_RESPONSE_BYTES: Int = 64 * 1024

        fun buildRequestUrl(
            baseUrl: String = DEFAULT_BASE_URL,
            latitude: Double,
            longitude: Double,
        ): String {
            return String.format(
                Locale.ROOT,
                "%s?latitude=%.5f&longitude=%.5f&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,wind_direction_10m,wind_gusts_10m,weather_code&wind_speed_unit=kmh&temperature_unit=celsius",
                baseUrl.trimEnd('?'),
                latitude,
                longitude,
            )
        }
    }
}
