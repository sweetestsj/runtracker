package com.robinworld.runtracker

import android.content.Context
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LauncherIconResourceTest {

    @Test
    fun `manifest application icon and roundIcon resolve to custom adaptive icon with monochrome layer`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appInfo = context.applicationInfo

        assertEquals(R.mipmap.ic_launcher, appInfo.icon)

        val launcherDrawable = ContextCompat.getDrawable(context, R.mipmap.ic_launcher)
        assertNotNull(launcherDrawable)
        assertTrue(
            "Expected AdaptiveIconDrawable for ic_launcher, got ${launcherDrawable?.javaClass?.name}",
            launcherDrawable is AdaptiveIconDrawable,
        )
        val adaptiveLauncher = launcherDrawable as AdaptiveIconDrawable
        assertNotNull(adaptiveLauncher.background)
        assertNotNull(adaptiveLauncher.foreground)
        assertNotNull(adaptiveLauncher.monochrome)

        val roundDrawable = ContextCompat.getDrawable(context, R.mipmap.ic_launcher_round)
        assertNotNull(roundDrawable)
        assertTrue(
            "Expected AdaptiveIconDrawable for ic_launcher_round, got ${roundDrawable?.javaClass?.name}",
            roundDrawable is AdaptiveIconDrawable,
        )
        val adaptiveRound = roundDrawable as AdaptiveIconDrawable
        assertNotNull(adaptiveRound.background)
        assertNotNull(adaptiveRound.foreground)
        assertNotNull(adaptiveRound.monochrome)
    }

    @Test
    fun `option C Voice Pace vector drawables use expected viewport and palette colors`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val res = context.resources

        fun readDrawableColors(resId: Int, visited: MutableSet<Int> = mutableSetOf()): Pair<Pair<Float?, Float?>, Set<String>> {
            val colors = mutableSetOf<String>()
            var vw: Float? = null
            var vh: Float? = null
            if (!visited.add(resId)) return (vw to vh) to colors
            res.getXml(resId).use { parser ->
                var event = parser.eventType
                while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    if (event == org.xmlpull.v1.XmlPullParser.START_TAG) {
                        for (i in 0 until parser.attributeCount) {
                            val name = parser.getAttributeName(i)
                            when (name) {
                                "viewportWidth" -> vw = parser.getAttributeFloatValue(i, -1f)
                                "viewportHeight" -> vh = parser.getAttributeFloatValue(i, -1f)
                                "fillColor", "strokeColor", "color" -> {
                                    val nestedResId = parser.getAttributeResourceValue(i, 0)
                                    val raw = parser.getAttributeValue(i)
                                    when {
                                        nestedResId != 0 -> {
                                            val nested = readDrawableColors(nestedResId, visited).second
                                            colors.addAll(nested)
                                        }
                                        raw != null && raw.startsWith("#") -> {
                                            val normalized = raw.uppercase()
                                            if (normalized != "#0" && normalized != "#000" && normalized != "#0000" && normalized != "#00000000") {
                                                colors.add(normalized)
                                            }
                                        }
                                        else -> {
                                            val colorInt = parser.getAttributeIntValue(i, 0)
                                            if (colorInt != 0) {
                                                colors.add(String.format(java.util.Locale.ROOT, "#%08X", colorInt))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    event = parser.next()
                }
            }
            return (vw to vh) to colors
        }

        val (bgViewport, bgColors) = readDrawableColors(R.drawable.ic_launcher_background)
        assertEquals(108f to 108f, bgViewport)
        assertTrue("Expected deep carbon #FF0B1220 in background, got $bgColors", "#FF0B1220" in bgColors)

        val (fgViewport, fgColors) = readDrawableColors(R.drawable.ic_launcher_foreground)
        assertEquals(108f to 108f, fgViewport)
        assertTrue("Expected white #FFF8FAFC shoe in foreground, got $fgColors", "#FFF8FAFC" in fgColors)
        assertTrue("Expected mint-cyan #FF2DD4BF soundwave in foreground, got $fgColors", "#FF2DD4BF" in fgColors)
        assertTrue("Expected teal #FF14B8A6 outer bars in foreground, got $fgColors", "#FF14B8A6" in fgColors)

        val (monoViewport, monoColors) = readDrawableColors(R.drawable.ic_launcher_monochrome)
        assertEquals(108f to 108f, monoViewport)
        assertEquals(setOf("#FFFFFFFF"), monoColors)
    }
}
