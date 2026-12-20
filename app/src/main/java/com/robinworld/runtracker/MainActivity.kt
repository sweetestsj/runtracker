package com.robinworld.runtracker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import com.robinworld.runtracker.data.map.LocalMapTileLoader
import com.robinworld.runtracker.data.map.MapTileLoader
import com.robinworld.runtracker.ui.navigation.RunTrackerNavShell
import com.robinworld.runtracker.ui.theme.RunTrackerTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var mapTileLoader: MapTileLoader

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CompositionLocalProvider(LocalMapTileLoader provides mapTileLoader) {
                RunTrackerTheme {
                    RunTrackerNavShell()
                }
            }
        }
    }
}
