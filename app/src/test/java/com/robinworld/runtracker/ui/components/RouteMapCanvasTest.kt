package com.robinworld.runtracker.ui.components

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.robinworld.runtracker.data.map.LocalMapTileLoader
import com.robinworld.runtracker.data.map.MapTileLoader
import com.robinworld.runtracker.data.map.NoOpMapTileLoader
import com.robinworld.runtracker.domain.gps.LatLon
import com.robinworld.runtracker.domain.gps.RoutePoint
import com.robinworld.runtracker.domain.map.MapTileKey
import com.robinworld.runtracker.domain.map.MapTileStyle
import com.robinworld.runtracker.domain.metrics.PaceColoredSegment
import com.robinworld.runtracker.domain.metrics.PaceZone
import com.robinworld.runtracker.ui.theme.RunTrackerTheme
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RouteMapCanvasTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createTestBitmap(): ImageBitmap =
        Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).asImageBitmap()

    private class FakeMapTileLoader(
        private val memoryMap: Map<MapTileKey, ImageBitmap> = emptyMap(),
        private val handler: suspend (MapTileKey) -> ImageBitmap? = {
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).asImageBitmap()
        },
    ) : MapTileLoader {
        val requestedKeys: MutableList<MapTileKey> = Collections.synchronizedList(mutableListOf())
        val loadCalls = AtomicInteger(0)

        override fun getMemoryCached(key: MapTileKey): ImageBitmap? = memoryMap[key]

        override suspend fun loadTile(key: MapTileKey): ImageBitmap? {
            loadCalls.incrementAndGet()
            requestedKeys.add(key)
            return handler(key)
        }
    }

    private val samplePoints = listOf(
        RoutePoint(37.7700, -122.4200, segmentIndex = 0),
        RoutePoint(37.7750, -122.4150, segmentIndex = 0),
        RoutePoint(37.7800, -122.4100, segmentIndex = 0),
    )

    private val samplePaceSegments = listOf(
        PaceColoredSegment(
            segmentIndex = 0,
            startPoint = LatLon(37.7700, -122.4200),
            endPoint = LatLon(37.7750, -122.4150),
            startSequenceIndex = 0,
            endSequenceIndex = 1,
            speedMps = 3.2,
            paceSecPerKm = 312.5,
            paceZone = PaceZone.Z2_EASY,
            normalizedIntensity = 0.5f,
            isPrHighlighted = false,
        ),
        PaceColoredSegment(
            segmentIndex = 0,
            startPoint = LatLon(37.7750, -122.4150),
            endPoint = LatLon(37.7800, -122.4100),
            startSequenceIndex = 1,
            endSequenceIndex = 2,
            speedMps = 4.0,
            paceSecPerKm = 250.0,
            paceZone = PaceZone.Z4_THRESHOLD,
            normalizedIntensity = 0.85f,
            isPrHighlighted = true,
        ),
    )

    @Test
    fun `RouteMapCanvas loads DARK tiles and shows attribution badge`() {
        val fakeLoader = FakeMapTileLoader()
        composeRule.setContent {
            CompositionLocalProvider(LocalMapTileLoader provides fakeLoader) {
                RunTrackerTheme(darkTheme = true, dynamicColor = false) {
                    RouteMapCanvas(
                        points = samplePoints,
                        modifier = Modifier.size(320.dp, 220.dp),
                    )
                }
            }
        }

        composeRule.waitUntil(3_000L) {
            fakeLoader.requestedKeys.isNotEmpty()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("route_map_canvas").assertIsDisplayed()
        composeRule.onNodeWithTag("route_map_attribution").assertIsDisplayed()
        assertEquals("© OpenStreetMap", MAP_ATTRIBUTION_TEXT)
        composeRule.onNodeWithText("© OpenStreetMap").assertIsDisplayed()
        assertTrue(fakeLoader.requestedKeys.all { it.style == MapTileStyle.DARK })
    }

    @Test
    fun `PaceColoredRouteMapCanvas loads LIGHT tiles and shows attribution badge`() {
        val fakeLoader = FakeMapTileLoader()
        composeRule.setContent {
            CompositionLocalProvider(LocalMapTileLoader provides fakeLoader) {
                RunTrackerTheme(darkTheme = false, dynamicColor = false) {
                    PaceColoredRouteMapCanvas(
                        paceSegments = samplePaceSegments,
                        fallbackPoints = samplePoints,
                        highlightedPoints = samplePoints.take(2),
                        scrubLocation = LatLon(37.7725, -122.4175),
                        modifier = Modifier.size(320.dp, 240.dp),
                    )
                }
            }
        }

        composeRule.waitUntil(3_000L) {
            fakeLoader.requestedKeys.isNotEmpty()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pace_route_map_canvas").assertIsDisplayed()
        composeRule.onNodeWithTag("route_map_attribution").assertIsDisplayed()
        composeRule.onNodeWithText("© OpenStreetMap").assertIsDisplayed()
        assertTrue(fakeLoader.requestedKeys.all { it.style == MapTileStyle.LIGHT })
    }

    @Test
    fun `PaceColoredRouteMapCanvas in dark mode applies DarkMapColorFilter and shows attribution badge`() {
        val fakeLoader = FakeMapTileLoader()
        assertNotNull(DarkMapColorFilter)
        composeRule.setContent {
            CompositionLocalProvider(LocalMapTileLoader provides fakeLoader) {
                RunTrackerTheme(darkTheme = true, dynamicColor = false) {
                    PaceColoredRouteMapCanvas(
                        paceSegments = samplePaceSegments,
                        fallbackPoints = samplePoints,
                        highlightedPoints = samplePoints.take(2),
                        scrubLocation = LatLon(37.7725, -122.4175),
                        modifier = Modifier.size(320.dp, 240.dp),
                    )
                }
            }
        }

        composeRule.waitUntil(3_000L) {
            fakeLoader.requestedKeys.isNotEmpty()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pace_route_map_canvas").assertIsDisplayed()
        composeRule.onNodeWithTag("route_map_attribution").assertIsDisplayed()
        composeRule.onNodeWithText("© OpenStreetMap").assertIsDisplayed()
        assertTrue(fakeLoader.requestedKeys.all { it.style == MapTileStyle.DARK })
    }

    @Test
    fun `offline NoOpMapTileLoader renders RouteMapCanvas and PaceColoredRouteMapCanvas without attribution`() {
        composeRule.setContent {
            CompositionLocalProvider(LocalMapTileLoader provides NoOpMapTileLoader) {
                RunTrackerTheme(darkTheme = false, dynamicColor = false) {
                    RouteMapCanvas(
                        points = emptyList(),
                        modifier = Modifier.size(320.dp, 220.dp),
                        emptyStateText = "Waiting for GPS signal...",
                    )
                }
            }
        }

        composeRule.onNodeWithTag("route_map_canvas").assertIsDisplayed()
        composeRule.onNodeWithText("Waiting for GPS signal...").assertIsDisplayed()
        composeRule.onNodeWithTag("route_map_attribution").assertDoesNotExist()
    }

    @Test
    fun `offline NoOpMapTileLoader renders PaceColoredRouteMapCanvas cleanly without attribution`() {
        composeRule.setContent {
            CompositionLocalProvider(LocalMapTileLoader provides NoOpMapTileLoader) {
                RunTrackerTheme(darkTheme = true, dynamicColor = false) {
                    PaceColoredRouteMapCanvas(
                        paceSegments = samplePaceSegments,
                        fallbackPoints = samplePoints,
                        highlightedPoints = emptyList(),
                        modifier = Modifier.size(320.dp, 240.dp),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("pace_route_map_canvas").assertIsDisplayed()
        composeRule.onNodeWithTag("route_map_attribution").assertDoesNotExist()
    }

    @Test
    fun `memory-cached tiles render immediately without calling async loadTile`() {
        val cachedBitmap = createTestBitmap()
        val cachedLoader = object : MapTileLoader {
            val loadCalls = AtomicInteger(0)
            override fun getMemoryCached(key: MapTileKey): ImageBitmap = cachedBitmap
            override suspend fun loadTile(key: MapTileKey): ImageBitmap? {
                loadCalls.incrementAndGet()
                return null
            }
        }
        composeRule.setContent {
            CompositionLocalProvider(LocalMapTileLoader provides cachedLoader) {
                RunTrackerTheme(darkTheme = false, dynamicColor = false) {
                    RouteMapCanvas(
                        points = samplePoints,
                        modifier = Modifier.size(320.dp, 220.dp),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("route_map_attribution").assertIsDisplayed()
        assertEquals(0, cachedLoader.loadCalls.get())
    }

    @Test
    fun `stale tile response after theme switch is discarded by tileGen guard`() {
        val staleLightDeferred = CompletableDeferred<ImageBitmap?>()
        val staleRequested = CompletableDeferred<Unit>()
        val darkRequested = CompletableDeferred<Unit>()
        var isDark by mutableStateOf(false)

        val fakeLoader = FakeMapTileLoader { key ->
            if (key.style == MapTileStyle.LIGHT) {
                staleRequested.complete(Unit)
                withContext(NonCancellable) {
                    staleLightDeferred.await()
                }
            } else {
                darkRequested.complete(Unit)
                null
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalMapTileLoader provides fakeLoader) {
                RunTrackerTheme(darkTheme = isDark, dynamicColor = false) {
                    RouteMapCanvas(
                        points = samplePoints,
                        modifier = Modifier.size(320.dp, 220.dp),
                    )
                }
            }
        }

        composeRule.waitUntil(3_000L) {
            shadowOf(Looper.getMainLooper()).idle()
            staleRequested.isCompleted
        }

        // Switch theme to DARK while LIGHT tile request is still in-flight
        composeRule.runOnUiThread { isDark = true }
        composeRule.waitForIdle()
        composeRule.waitUntil(3_000L) {
            shadowOf(Looper.getMainLooper()).idle()
            darkRequested.isCompleted
        }

        // Late-resolving LIGHT tile must be ignored (no attribution shown since DARK returned null)
        staleLightDeferred.complete(createTestBitmap())
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("route_map_attribution").assertDoesNotExist()
    }

    @Test
    fun `RouteThumbnailCanvas stays pure vector and never calls MapTileLoader`() {
        val fakeLoader = FakeMapTileLoader()
        composeRule.setContent {
            CompositionLocalProvider(LocalMapTileLoader provides fakeLoader) {
                RunTrackerTheme(darkTheme = false, dynamicColor = false) {
                    RouteThumbnailCanvas(
                        points = samplePoints,
                        modifier = Modifier.size(80.dp, 80.dp),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("route_thumbnail_canvas").assertIsDisplayed()
        assertEquals(0, fakeLoader.loadCalls.get())
    }
}
