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
}
