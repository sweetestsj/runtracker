package com.robinworld.runtracker.data.weather

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpenMeteoWeatherClientTest {

    private lateinit var serverSocket: ServerSocket
    private val executor = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(true)
    private val lastRequestLine = AtomicReference<String>("")
    private val requestCount = AtomicInteger(0)
    private val responseStatus = AtomicInteger(200)
    private val responseBody = AtomicReference<String>("")
    private val responseDelayLatch = AtomicReference<CountDownLatch?>(null)

    @Before
    fun setUp() {
        serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        executor.execute {
            while (running.get()) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: SocketException) {
                    break
                }
                socket.use { client ->
                    val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))
                    val requestLine = reader.readLine() ?: return@use
                    lastRequestLine.set(requestLine)
                    requestCount.incrementAndGet()
                    // Drain request headers
                    while (true) {
                        val line = reader.readLine()
                        if (line.isNullOrEmpty()) break
                    }
                    responseDelayLatch.get()?.await(2, TimeUnit.SECONDS)
                    val status = responseStatus.get()
                    val reason = if (status == 200) "OK" else "Error"
                    val bodyBytes = responseBody.get().toByteArray(StandardCharsets.UTF_8)
                    val headers = "HTTP/1.1 $status $reason\r\n" +
                        "Content-Type: application/json\r\n" +
                        "Content-Length: ${bodyBytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    runCatching {
                        val out = client.getOutputStream()
                        out.write(headers.toByteArray(StandardCharsets.UTF_8))
                        out.write(bodyBytes)
                        out.flush()
                    }
                }
            }
        }
    }

    @After
    fun tearDown() {
        running.set(false)
        responseDelayLatch.getAndSet(null)?.countDown()
        runCatching { serverSocket.close() }
        executor.shutdownNow()
    }

    private fun baseUrl(): String = "http://127.0.0.1:${serverSocket.localPort}/v1/forecast"

    @Test
    fun `queries Open-Meteo endpoint with kmh and celsius and parses valid weather response`() = runTest {
        responseStatus.set(200)
        responseBody.set(
            """
            {
              "current": {
                "temperature_2m": 17.5,
                "apparent_temperature": 16.0,
                "relative_humidity_2m": 58,
                "wind_speed_10m": 19.2,
                "wind_gusts_10m": 28.5,
                "wind_direction_10m": 295.0,
                "weather_code": 1
              }
            }
            """.trimIndent(),
        )

        val client = OpenMeteoWeatherClient(
            baseUrl = baseUrl(),
            connectTimeoutMs = 2_000,
            readTimeoutMs = 2_000,
        )
        val result = client.fetchCurrentWeather(37.7749, -122.4194)
        assertNotNull(result)
        assertEquals(17.5, result!!.temperatureC, 1e-9)
        assertEquals(19.2, result.windSpeedKmh, 1e-9)
        assertEquals(28.5, result.windGustsKmh!!, 1e-9)
        assertEquals(295.0, result.windDirectionDeg, 1e-9)
        assertEquals(1, result.weatherCode)

        val requestLine = lastRequestLine.get()
        assertTrue("Unexpected request line: $requestLine", requestLine.contains("latitude=37.77490"))
        assertTrue(requestLine.contains("longitude=-122.41940"))
        assertTrue(requestLine.contains("wind_speed_unit=kmh"))
        assertTrue(requestLine.contains("temperature_unit=celsius"))
        assertTrue(requestLine.contains("wind_gusts_10m"))
    }

    @Test
    fun `fails closed to null on HTTP error malformed JSON oversized body and invalid coords`() = runTest {
        val client = OpenMeteoWeatherClient(
            baseUrl = baseUrl(),
            connectTimeoutMs = 2_000,
            readTimeoutMs = 2_000,
        )

        // Invalid coordinates must fail closed without making a network request
        assertNull(client.fetchCurrentWeather(95.0, -122.0))
        assertNull(client.fetchCurrentWeather(Double.NaN, -122.0))
        assertEquals(0, requestCount.get())

        // HTTP 429 Too Many Requests
        responseStatus.set(429)
        responseBody.set("rate limited")
        assertNull(client.fetchCurrentWeather(37.77, -122.42))

        // HTTP 500
        responseStatus.set(500)
        responseBody.set("error")
        assertNull(client.fetchCurrentWeather(37.77, -122.42))

        // Malformed JSON
        responseStatus.set(200)
        responseBody.set("{broken")
        assertNull(client.fetchCurrentWeather(37.77, -122.42))

        // Oversized response (> 64 KB)
        responseStatus.set(200)
        responseBody.set(" ".repeat(OpenMeteoWeatherClient.MAX_RESPONSE_BYTES + 100))
        assertNull(client.fetchCurrentWeather(37.77, -122.42))
    }

    @Test
    fun `read timeout fails closed to null without throwing`() = runTest {
        val gate = CountDownLatch(1)
        responseDelayLatch.set(gate)
        responseStatus.set(200)
        responseBody.set(
            """{"current":{"temperature_2m":18.0,"wind_speed_10m":10.0,"wind_direction_10m":90.0,"weather_code":0}}""",
        )

        val timeoutClient = OpenMeteoWeatherClient(
            baseUrl = baseUrl(),
            connectTimeoutMs = 500,
            readTimeoutMs = 100,
        )
        try {
            assertNull(timeoutClient.fetchCurrentWeather(37.77, -122.42))
        } finally {
            gate.countDown()
            responseDelayLatch.set(null)
        }
    }
}
