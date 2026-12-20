package com.robinworld.runtracker.data.map

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.robinworld.runtracker.domain.map.MapTileKey
import com.robinworld.runtracker.domain.map.WebMercatorProjection
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface MapTileLoader {
    suspend fun loadTile(key: MapTileKey): ImageBitmap?
    fun getMemoryCached(key: MapTileKey): ImageBitmap?
}

object NoOpMapTileLoader : MapTileLoader {
    override suspend fun loadTile(key: MapTileKey): ImageBitmap? = null
    override fun getMemoryCached(key: MapTileKey): ImageBitmap? = null
}

val LocalMapTileLoader = staticCompositionLocalOf<MapTileLoader> { NoOpMapTileLoader }

/**
 * Two-tier (in-memory LRU + atomic disk cache) async HTTP map tile loader.
 *
 * Stores cached PNG tiles at `<cacheDir>/map_tiles/<style>/<z>_<x>_<y>.png`, deduplicates
 * concurrent in-flight requests per [MapTileKey], enforces timeouts and response-size caps,
 * tries primary then fallback URLs, and fails closed to `null` on any error.
 */
class HttpMapTileLoader(
    private val cacheDir: File,
    private val baseUrlProvider: ((MapTileKey) -> List<String>)? = null,
    private val connectTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val maxTileBytes: Int = DEFAULT_MAX_TILE_BYTES,
    maxMemoryTiles: Int = DEFAULT_MAX_MEMORY_TILES,
    private val maxDiskBytes: Long = DEFAULT_MAX_DISK_BYTES,
) : MapTileLoader {

    private val safeConnectTimeoutMs: Int =
        if (connectTimeoutMs > 0) connectTimeoutMs else DEFAULT_TIMEOUT_MS
    private val safeReadTimeoutMs: Int =
        if (readTimeoutMs > 0) readTimeoutMs else DEFAULT_TIMEOUT_MS
    private val safeMaxTileBytes: Int =
        if (maxTileBytes > 0) maxTileBytes else DEFAULT_MAX_TILE_BYTES
    private val safeMaxDiskBytes: Long =
        if (maxDiskBytes > 0L) maxDiskBytes else DEFAULT_MAX_DISK_BYTES

    private val tilesRootDir: File = File(cacheDir, TILES_DIR_NAME)
    private val memoryCache: LruCache<MapTileKey, ImageBitmap> =
        LruCache(maxMemoryTiles.coerceAtLeast(1))
    private val inFlight: ConcurrentHashMap<MapTileKey, CompletableDeferred<ImageBitmap?>> =
        ConcurrentHashMap()
    private val diskLock = Any()

    override fun getMemoryCached(key: MapTileKey): ImageBitmap? {
        if (!WebMercatorProjection.isValidTileKey(key)) return null
        return memoryCache.get(key)
    }

    override suspend fun loadTile(key: MapTileKey): ImageBitmap? {
        if (!WebMercatorProjection.isValidTileKey(key)) return null

        memoryCache.get(key)?.let { return it }

        val newDeferred = CompletableDeferred<ImageBitmap?>()
        val existing = inFlight.putIfAbsent(key, newDeferred)
        if (existing != null) {
            return existing.await()
        }

        return try {
            memoryCache.get(key)?.let { cached ->
                newDeferred.complete(cached)
                return cached
            }
            val loaded = withContext(Dispatchers.IO) {
                loadFromDisk(key) ?: downloadAndCache(key)
            }
            newDeferred.complete(loaded)
            loaded
        } catch (ce: CancellationException) {
            newDeferred.complete(null)
            throw ce
        } catch (_: Throwable) {
            newDeferred.complete(null)
            null
        } finally {
            inFlight.remove(key, newDeferred)
        }
    }

    private fun tileFile(key: MapTileKey): File {
        val styleDir = File(tilesRootDir, key.style.name.lowercase(Locale.ROOT))
        return File(styleDir, "${key.zoom}_${key.x}_${key.y}.png")
    }

    private fun loadFromDisk(key: MapTileKey): ImageBitmap? {
        return try {
            val file = tileFile(key)
            if (!file.isFile) return null
            val fileLen = file.length()
            if (fileLen < MIN_PNG_BYTES || fileLen > safeMaxTileBytes) return null
            val bytes = file.readBytes()
            val image = decodeValidatedPng(bytes) ?: return null
            memoryCache.put(key, image)
            image
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun downloadAndCache(key: MapTileKey): ImageBitmap? {
        val candidateUrls = try {
            baseUrlProvider?.invoke(key)
                ?: listOf(
                    WebMercatorProjection.tileUrl(key),
                    WebMercatorProjection.fallbackTileUrl(key),
                )
        } catch (_: Throwable) {
            return null
        }

        for (rawUrl in candidateUrls) {
            val bytes = fetchTileBytes(rawUrl) ?: continue
            val image = decodeValidatedPng(bytes) ?: continue
            writeDiskCacheAtomically(key, bytes)
            memoryCache.put(key, image)
            return image
        }
        return null
    }

    private fun fetchTileBytes(rawUrl: String): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(rawUrl)
            if (url.protocol != "https" && url.protocol != "http") return null
            connection = (url.openConnection() as? HttpURLConnection) ?: return null
            connection.requestMethod = "GET"
            connection.connectTimeout = safeConnectTimeoutMs
            connection.readTimeout = safeReadTimeoutMs
            connection.useCaches = false
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept", "image/png")

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                return null
            }

            val contentLength = connection.contentLength
            if (contentLength > safeMaxTileBytes) {
                return null
            }

            connection.inputStream.use { stream ->
                readBoundedBytes(stream, safeMaxTileBytes)
            }
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Throwable) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_SIZE_BYTES)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return if (total >= MIN_PNG_BYTES) out.toByteArray() else null
    }

    private fun decodeValidatedPng(bytes: ByteArray): ImageBitmap? {
        if (!hasValidPngHeader(bytes)) return null
        return try {
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            if (bitmap.width <= 0 || bitmap.height <= 0) return null
            bitmap.asImageBitmap()
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun writeDiskCacheAtomically(key: MapTileKey, bytes: ByteArray) {
        synchronized(diskLock) {
            var tempFile: File? = null
            try {
                val target = tileFile(key)
                val parent = target.parentFile ?: return
                if (!parent.exists() && !parent.mkdirs()) return
                tempFile = File.createTempFile("tile_", ".tmp", parent)
                tempFile.outputStream().use { out ->
                    out.write(bytes)
                    out.flush()
                }
                if (!tempFile.renameTo(target)) {
                    tempFile.delete()
                } else {
                    tempFile = null
                    trimDiskCacheLocked()
                }
            } catch (_: Throwable) {
                // Disk caching is best-effort; memory cache still serves the decoded bitmap.
            } finally {
                tempFile?.delete()
            }
        }
    }

    private fun trimDiskCacheLocked() {
        try {
            if (!tilesRootDir.isDirectory) return
            val pngFiles = tilesRootDir.walkTopDown()
                .filter { it.isFile && it.extension == "png" }
                .toList()
            var totalBytes = pngFiles.sumOf { it.length() }
            if (totalBytes <= safeMaxDiskBytes) return

            val oldestFirst = pngFiles.sortedWith(compareBy<File>({ it.lastModified() }, { it.name }))
            for (file in oldestFirst) {
                if (totalBytes <= safeMaxDiskBytes) break
                val size = file.length()
                if (file.delete()) {
                    totalBytes -= size
                }
            }
        } catch (_: Throwable) {
            // Best-effort eviction; never fail tile loads.
        }
    }

    companion object {
        const val USER_AGENT: String = "RunTracker/1.0 (Android; com.robinworld.runtracker)"
        const val TILES_DIR_NAME: String = "map_tiles"
        const val DEFAULT_TIMEOUT_MS: Int = 5_000
        const val DEFAULT_MAX_TILE_BYTES: Int = 512 * 1024
        const val DEFAULT_MAX_MEMORY_TILES: Int = 64
        const val DEFAULT_MAX_DISK_BYTES: Long = 32L * 1024L * 1024L

        private const val BUFFER_SIZE_BYTES: Int = 4096
        private const val MIN_PNG_BYTES: Int = 24
        private val PNG_SIGNATURE: ByteArray = byteArrayOf(
            0x89.toByte(),
            0x50,
            0x4E,
            0x47,
            0x0D,
            0x0A,
            0x1A,
            0x0A,
        )
        private val IHDR_TAG: ByteArray = byteArrayOf(
            'I'.code.toByte(),
            'H'.code.toByte(),
            'D'.code.toByte(),
            'R'.code.toByte(),
        )

        internal fun hasValidPngHeader(bytes: ByteArray): Boolean {
            if (bytes.size < MIN_PNG_BYTES) return false
            for (i in PNG_SIGNATURE.indices) {
                if (bytes[i] != PNG_SIGNATURE[i]) return false
            }
            for (i in IHDR_TAG.indices) {
                if (bytes[12 + i] != IHDR_TAG[i]) return false
            }
            return true
        }
    }
}
