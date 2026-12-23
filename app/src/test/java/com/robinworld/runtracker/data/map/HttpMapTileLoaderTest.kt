package com.robinworld.runtracker.data.map

import com.robinworld.runtracker.domain.map.MapTileKey
import com.robinworld.runtracker.domain.map.MapTileStyle
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HttpMapTileLoaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var serverSocket: ServerSocket
    private val executor = Executors.newCachedThreadPool()
    private val running = AtomicBoolean(true)
    private val requestCount = AtomicInteger(0)
    private val requestedPaths = Collections.synchronizedList(mutableListOf<String>())
    private val capturedUserAgent = AtomicReference<String>("")
    private val capturedAccept = AtomicReference<String>("")
    private val handler = AtomicReference<(String) -> HttpReply>()
    private val validPng: ByteArray = createMinimalPng()

    private data class HttpReply(
        val status: Int,
        val contentType: String = "image/png",
        val body: ByteArray,
        val gate: CountDownLatch? = null,
        val location: String? = null,
    )

    @Before
    fun setUp() {
        handler.set { HttpReply(200, body = validPng) }
        serverSocket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        executor.execute {
            while (running.get()) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: SocketException) {
                    break
                }
                executor.execute {
                    socket.use { client ->
                        val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))
                        val requestLine = reader.readLine() ?: return@use
                        val path = requestLine.split(" ").getOrNull(1).orEmpty()
                        while (true) {
                            val line = reader.readLine()
                            if (line.isNullOrEmpty()) break
                            if (line.startsWith("User-Agent:", ignoreCase = true)) {
                                capturedUserAgent.set(line.substringAfter(':').trim())
                            } else if (line.startsWith("Accept:", ignoreCase = true)) {
                                capturedAccept.set(line.substringAfter(':').trim())
                            }
                        }
                        requestedPaths.add(path)
                        requestCount.incrementAndGet()
                        val reply = handler.get().invoke(path)
                        reply.gate?.await(3, TimeUnit.SECONDS)
                        val reason = if (reply.status == 200) "OK" else "Error"
                        val locationHeader = reply.location?.let { "Location: $it\r\n" }.orEmpty()
                        val headers = "HTTP/1.1 ${reply.status} $reason\r\n" +
                            "Content-Type: ${reply.contentType}\r\n" +
                            locationHeader +
                            "Content-Length: ${reply.body.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        runCatching {
                            val out = client.getOutputStream()
                            out.write(headers.toByteArray(StandardCharsets.UTF_8))
                            out.write(reply.body)
                            out.flush()
                        }
                    }
                }
            }
        }
    }

    @After
    fun tearDown() {
        running.set(false)
        runCatching { serverSocket.close() }
        executor.shutdownNow()
    }

    private fun serverBase(): String = "http://127.0.0.1:${serverSocket.localPort}"

    @Test
    fun `downloads valid PNG with User-Agent caches in memory and persists across instances offline`() = runBlocking {
        val cacheDir = tempFolder.newFolder("cache")
        val key = MapTileKey(MapTileStyle.DARK, zoom = 14, x = 2620, y = 6332)
        val loader1 = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("${serverBase()}/dark/${it.zoom}/${it.x}/${it.y}.png") },
        )

        val first = loader1.loadTile(key)
        assertNotNull(first)
        assertEquals(1, requestCount.get())
        assertEquals(HttpMapTileLoader.USER_AGENT, capturedUserAgent.get())
        assertEquals("image/png", capturedAccept.get())

        // Memory cache hit: exact same instance, 0 extra requests
        assertSame(first, loader1.getMemoryCached(key))
        assertSame(first, loader1.loadTile(key))
        assertEquals(1, requestCount.get())

        // Disk file persisted at expected osm_v2 location with zero leftover temp files
        val expectedFile = File(cacheDir, "map_tiles/osm_v2/14_2620_6332.png")
        assertTrue("Expected cached tile at ${expectedFile.path}", expectedFile.isFile)
        val leftoverTemps = expectedFile.parentFile!!.listFiles().orEmpty().filter { it.extension == "tmp" }
        assertTrue("Unexpected temp files: $leftoverTemps", leftoverTemps.isEmpty())

        // Close server completely and verify a brand-new loader serves from disk with 0 network calls
        running.set(false)
        serverSocket.close()
        val loader2 = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("http://127.0.0.1:1/unreachable.png") },
        )
        assertNull(loader2.getMemoryCached(key))
        val fromDisk = loader2.loadTile(key)
        assertNotNull(fromDisk)
        assertNotNull(loader2.getMemoryCached(key))
        assertEquals(1, requestCount.get())
    }

    @Test
    fun `falls back to secondary URL when primary returns HTTP 500`() = runBlocking {
        val cacheDir = tempFolder.newFolder("fallback_cache")
        val key = MapTileKey(MapTileStyle.LIGHT, zoom = 12, x = 100, y = 200)
        handler.set { path ->
            if (path.startsWith("/primary/")) {
                HttpReply(500, contentType = "text/plain", body = "boom".toByteArray())
            } else {
                HttpReply(200, body = validPng)
            }
        }

        val loader = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = {
                listOf(
                    "${serverBase()}/primary/${it.zoom}/${it.x}/${it.y}.png",
                    "${serverBase()}/fallback/${it.zoom}/${it.x}/${it.y}.png",
                )
            },
        )

        val tile = loader.loadTile(key)
        assertNotNull(tile)
        assertEquals(2, requestCount.get())
        assertTrue(requestedPaths.any { it.startsWith("/primary/") })
        assertTrue(requestedPaths.any { it.startsWith("/fallback/") })
        assertTrue(File(cacheDir, "map_tiles/osm_v2/12_100_200.png").isFile)
    }

    @Test
    fun `fails closed to null on 404 corrupt bytes oversized body timeout invalid key and non-http scheme`() = runBlocking {
        val cacheDir = tempFolder.newFolder("fail_closed_cache")
        val loader = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("${serverBase()}/tile/${it.x}.png") },
            connectTimeoutMs = 500,
            readTimeoutMs = 120,
            maxTileBytes = 256,
        )

        // Invalid key -> zero requests
        assertNull(loader.loadTile(MapTileKey(MapTileStyle.DARK, zoom = 1, x = 0, y = 0)))
        assertEquals(0, requestCount.get())

        // HTTP 404
        handler.set { HttpReply(404, contentType = "text/plain", body = "missing".toByteArray()) }
        val k404 = MapTileKey(MapTileStyle.DARK, zoom = 10, x = 1, y = 1)
        assertNull(loader.loadTile(k404))
        assertFalse(File(cacheDir, "map_tiles/osm_v2/10_1_1.png").exists())

        // Corrupt non-PNG bytes with HTTP 200
        handler.set { HttpReply(200, contentType = "image/png", body = "<html>not a png at all</html>".toByteArray()) }
        val kCorrupt = MapTileKey(MapTileStyle.DARK, zoom = 10, x = 2, y = 1)
        assertNull(loader.loadTile(kCorrupt))
        assertFalse(File(cacheDir, "map_tiles/osm_v2/10_2_1.png").exists())

        // Oversized response (> maxTileBytes)
        val oversized = validPng + ByteArray(512)
        handler.set { HttpReply(200, body = oversized) }
        val kBig = MapTileKey(MapTileStyle.DARK, zoom = 10, x = 3, y = 1)
        assertNull(loader.loadTile(kBig))
        assertFalse(File(cacheDir, "map_tiles/osm_v2/10_3_1.png").exists())

        // Read timeout
        val timeoutGate = CountDownLatch(1)
        handler.set { HttpReply(200, body = validPng, gate = timeoutGate) }
        try {
            assertNull(loader.loadTile(MapTileKey(MapTileStyle.DARK, zoom = 10, x = 4, y = 1)))
        } finally {
            timeoutGate.countDown()
        }

        // Disallowed URL scheme (file://)
        val fileSchemeLoader = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("file:///etc/passwd") },
        )
        assertNull(fileSchemeLoader.loadTile(MapTileKey(MapTileStyle.DARK, zoom = 10, x = 5, y = 1)))
    }

    @Test
    fun `ten concurrent requests for same tile deduplicate to a single HTTP request`() = runBlocking {
        val cacheDir = tempFolder.newFolder("dedup_cache")
        val key = MapTileKey(MapTileStyle.DARK, zoom = 15, x = 5240, y = 12664)
        val firstHitLatch = CountDownLatch(1)
        val releaseGate = CountDownLatch(1)

        handler.set {
            firstHitLatch.countDown()
            HttpReply(200, body = validPng, gate = releaseGate)
        }

        val loader = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("${serverBase()}/dedup/${it.zoom}/${it.x}/${it.y}.png") },
        )

        val jobs = List(10) {
            async(Dispatchers.Default) {
                loader.loadTile(key)
            }
        }

        assertTrue("First HTTP request never arrived", firstHitLatch.await(3, TimeUnit.SECONDS))
        releaseGate.countDown()
        val results = jobs.awaitAll()

        assertEquals(1, requestCount.get())
        assertTrue("All 10 callers must receive decoded ImageBitmap", results.all { it != null })
        assertTrue(results.all { it === results.first() })
    }

    @Test
    fun `disk cache evicts oldest PNG tiles when exceeding maxDiskBytes`() = runBlocking {
        val cacheDir = tempFolder.newFolder("evict_cache")
        val oneTileSize = validPng.size.toLong()
        val loader = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("${serverBase()}/evict/${it.x}.png") },
            maxMemoryTiles = 1,
            maxDiskBytes = oneTileSize * 2L,
        )

        val k1 = MapTileKey(MapTileStyle.DARK, zoom = 10, x = 1, y = 1)
        val k2 = MapTileKey(MapTileStyle.DARK, zoom = 10, x = 2, y = 1)
        val k3 = MapTileKey(MapTileStyle.DARK, zoom = 10, x = 3, y = 1)

        assertNotNull(loader.loadTile(k1))
        File(cacheDir, "map_tiles/osm_v2/10_1_1.png").setLastModified(1_000L)

        assertNotNull(loader.loadTile(k2))
        File(cacheDir, "map_tiles/osm_v2/10_2_1.png").setLastModified(2_000L)

        assertNotNull(loader.loadTile(k3))
        val remaining = File(cacheDir, "map_tiles/osm_v2").listFiles().orEmpty()
            .filter { it.extension == "png" }
            .map { it.name }
            .toSet()

        assertEquals(2, remaining.size)
        assertFalse("Oldest tile must be evicted", "10_1_1.png" in remaining)
        assertTrue("10_2_1.png" in remaining)
        assertTrue("10_3_1.png" in remaining)
    }

    @Test
    fun `cancelling first caller does not poison shared in-flight tile fetch for second caller`() = runBlocking {
        val cacheDir = tempFolder.newFolder("cancel_isolation_cache")
        val key = MapTileKey(MapTileStyle.DARK, zoom = 15, x = 5241, y = 12664)
        val firstHitLatch = CountDownLatch(1)
        val releaseGate = CountDownLatch(1)

        handler.set {
            firstHitLatch.countDown()
            HttpReply(200, body = validPng, gate = releaseGate)
        }

        val loader = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("${serverBase()}/cancel/${it.zoom}/${it.x}/${it.y}.png") },
        )

        val caller1 = async(Dispatchers.Default) { loader.loadTile(key) }
        assertTrue("First HTTP request never arrived", firstHitLatch.await(3, TimeUnit.SECONDS))

        val caller2 = async(Dispatchers.Default) { loader.loadTile(key) }
        caller1.cancel()
        caller1.join()
        assertTrue(caller1.isCancelled)

        releaseGate.countDown()
        val result2 = caller2.await()

        assertNotNull("Caller 2 must receive decoded ImageBitmap after Caller 1 cancels", result2)
        assertSame(result2, loader.getMemoryCached(key))
        assertEquals(1, requestCount.get())
    }

    @Test
    fun `corrupt and oversized disk cache files are deleted and re-fetched when online`() = runBlocking {
        val cacheDir = tempFolder.newFolder("corrupt_disk_cache")
        val styleDir = File(cacheDir, "map_tiles/osm_v2").apply { mkdirs() }

        // 1. Corrupt PNG on disk while online -> deleted & re-fetched
        val onlineKey = MapTileKey(MapTileStyle.DARK, zoom = 11, x = 10, y = 20)
        val onlineFile = File(styleDir, "11_10_20.png")
        onlineFile.writeBytes("corrupt-not-a-valid-png-payload-12345".toByteArray())

        val loader = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("${serverBase()}/refetch/${it.x}.png") },
            maxTileBytes = 256,
        )
        val refetched = loader.loadTile(onlineKey)
        assertNotNull(refetched)
        assertEquals(1, requestCount.get())
        assertTrue(onlineFile.isFile)
        assertTrue(HttpMapTileLoader.hasValidPngHeader(onlineFile.readBytes()))

        // 2. Corrupt PNG & oversized file on disk while offline -> deleted and returns null
        running.set(false)
        serverSocket.close()
        val offlineLoader = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("http://127.0.0.1:1/unreachable.png") },
            maxTileBytes = 256,
        )

        val offlineCorruptKey = MapTileKey(MapTileStyle.DARK, zoom = 11, x = 11, y = 20)
        val offlineCorruptFile = File(styleDir, "11_11_20.png")
        offlineCorruptFile.writeBytes("<html>broken cached tile</html>".toByteArray())
        assertNull(offlineLoader.loadTile(offlineCorruptKey))
        assertFalse("Corrupt offline cache file must be deleted", offlineCorruptFile.exists())

        val offlineOversizedKey = MapTileKey(MapTileStyle.DARK, zoom = 11, x = 12, y = 20)
        val offlineOversizedFile = File(styleDir, "11_12_20.png")
        offlineOversizedFile.writeBytes(validPng + ByteArray(512))
        assertNull(offlineLoader.loadTile(offlineOversizedKey))
        assertFalse("Oversized offline cache file must be deleted", offlineOversizedFile.exists())
        assertEquals(1, requestCount.get())
    }

    @Test
    fun `unwritable cacheDir still downloads and caches tile in memory without throwing`() = runBlocking {
        // Using a regular file as cacheDir deterministically prevents directory creation even as root
        val notADirectory = tempFolder.newFile("unwritable_cache_file")
        val key = MapTileKey(MapTileStyle.LIGHT, zoom = 13, x = 1310, y = 3166)
        val loader = HttpMapTileLoader(
            cacheDir = notADirectory,
            baseUrlProvider = { listOf("${serverBase()}/memonly/${it.x}.png") },
        )

        val tile = loader.loadTile(key)
        assertNotNull(tile)
        assertSame(tile, loader.getMemoryCached(key))
        assertSame(tile, loader.loadTile(key))
        assertEquals(1, requestCount.get())
    }

    @Test
    fun `HTTP 301 and 302 redirects to file scheme fail closed to null`() = runBlocking {
        val cacheDir = tempFolder.newFolder("redirect_cache")
        val loader = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("${serverBase()}/redir/${it.x}") },
        )

        handler.set {
            HttpReply(301, contentType = "text/plain", body = ByteArray(0), location = "file:///etc/passwd")
        }
        assertNull(loader.loadTile(MapTileKey(MapTileStyle.DARK, zoom = 10, x = 1, y = 2)))
        assertFalse(File(cacheDir, "map_tiles/osm_v2/10_1_2.png").exists())

        handler.set {
            HttpReply(302, contentType = "text/plain", body = ByteArray(0), location = "file:///etc/passwd")
        }
        assertNull(loader.loadTile(MapTileKey(MapTileStyle.DARK, zoom = 10, x = 2, y = 2)))
        assertFalse(File(cacheDir, "map_tiles/osm_v2/10_2_2.png").exists())
    }

    @Test
    fun `DARK and LIGHT share osm_v2 disk cache and bypass legacy dark or light directories`() = runBlocking {
        val cacheDir = tempFolder.newFolder("osm_v2_shared_cache")
        val legacyDarkFile = File(cacheDir, "map_tiles/dark/14_2620_6332.png").apply {
            parentFile!!.mkdirs()
            writeBytes(validPng)
        }
        val legacyLightFile = File(cacheDir, "map_tiles/light/14_2620_6332.png").apply {
            parentFile!!.mkdirs()
            writeBytes(validPng)
        }
        assertTrue(legacyDarkFile.isFile)
        assertTrue(legacyLightFile.isFile)

        val darkKey = MapTileKey(MapTileStyle.DARK, zoom = 14, x = 2620, y = 6332)
        val lightKey = MapTileKey(MapTileStyle.LIGHT, zoom = 14, x = 2620, y = 6332)

        val loader1 = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("${serverBase()}/osm/${it.zoom}/${it.x}/${it.y}.png") },
        )

        // Legacy CARTO directories are ignored, so first load hits network and writes osm_v2
        assertNotNull(loader1.loadTile(darkKey))
        assertEquals(1, requestCount.get())
        assertTrue(File(cacheDir, "map_tiles/osm_v2/14_2620_6332.png").isFile)

        // Shut down network and verify LIGHT style reuses the shared osm_v2 tile offline
        running.set(false)
        serverSocket.close()
        val offlineLoader = HttpMapTileLoader(
            cacheDir = cacheDir,
            baseUrlProvider = { listOf("http://127.0.0.1:1/unreachable.png") },
        )
        assertNotNull(offlineLoader.loadTile(lightKey))
        assertEquals(1, requestCount.get())
    }

    private companion object {
        fun createMinimalPng(): ByteArray {
            val out = ByteArrayOutputStream()
            // PNG signature
            out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

            // IHDR: 1x1, 8-bit RGBA
            val ihdr = ByteArrayOutputStream()
            DataOutputStream(ihdr).use { dos ->
                dos.writeInt(1)
                dos.writeInt(1)
                dos.writeByte(8) // bit depth
                dos.writeByte(6) // color type RGBA
                dos.writeByte(0) // compression
                dos.writeByte(0) // filter
                dos.writeByte(0) // interlace
            }
            writeChunk(out, "IHDR", ihdr.toByteArray())

            // IDAT: filter byte 0 + 1 RGBA pixel (opaque emerald)
            val rawScanline = byteArrayOf(0, 0x1B, 0x9E.toByte(), 0x5A, 0xFF.toByte())
            val deflater = Deflater()
            deflater.setInput(rawScanline)
            deflater.finish()
            val idatOut = ByteArrayOutputStream()
            val buf = ByteArray(64)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                idatOut.write(buf, 0, count)
            }
            deflater.end()
            writeChunk(out, "IDAT", idatOut.toByteArray())

            // IEND
            writeChunk(out, "IEND", ByteArray(0))
            return out.toByteArray()
        }

        fun writeChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
            val typeBytes = type.toByteArray(StandardCharsets.US_ASCII)
            val dos = DataOutputStream(out)
            dos.writeInt(data.size)
            dos.write(typeBytes)
            dos.write(data)
            val crc = CRC32()
            crc.update(typeBytes)
            crc.update(data)
            dos.writeInt(crc.value.toInt())
        }
    }
}
