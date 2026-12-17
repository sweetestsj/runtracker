package com.robinworld.runtracker.ui.navigation

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.ui.record.RecordRoute
import com.robinworld.runtracker.ui.record.RecordScreen
import com.robinworld.runtracker.ui.record.RecordScreenCallbacks
import com.robinworld.runtracker.ui.record.RecordUiState
import com.robinworld.runtracker.ui.screens.HomeScreen
import com.robinworld.runtracker.ui.screens.MoreScreen
import com.robinworld.runtracker.ui.screens.RunsScreen
import com.robinworld.runtracker.ui.screens.TrendsScreen
import com.robinworld.runtracker.ui.settings.AudioCueSettingsCallbacks
import com.robinworld.runtracker.ui.settings.AudioCueSettingsRoute
import com.robinworld.runtracker.ui.settings.AudioCueSettingsScreen
import com.robinworld.runtracker.ui.settings.AudioCueSettingsUiState
import dagger.hilt.internal.GeneratedComponentManager

const val AUDIO_CUE_SETTINGS_ROUTE = "audio_cue_settings"

@Composable
fun RunTrackerNavShell(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val isTopLevel = currentDestination?.route != AUDIO_CUE_SETTINGS_ROUTE
    val hasHilt = LocalContext.current.hasHiltComponentManager()

    val navigateToAudioCueSettings = {
        navController.navigate(AUDIO_CUE_SETTINGS_ROUTE) {
            launchSingleTop = true
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        bottomBar = {
            if (isTopLevel) {
                NavigationBar {
                    TopLevelDestination.entries.forEach { destination ->
                        val selected = currentDestination?.hierarchy?.any {
                            it.route == destination.route
                        } == true
                        NavigationBarItem(
                            modifier = Modifier.testTag(destination.tabTestTag),
                            selected = selected,
                            onClick = {
                                if (currentDestination?.route != destination.route) {
                                    navController.navigate(destination.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = destination.icon,
                                    contentDescription = destination.label,
                                )
                            },
                            label = {
                                Text(
                                    text = destination.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = TopLevelDestination.HOME.route,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            composable(TopLevelDestination.HOME.route) {
                HomeScreen()
            }
            composable(TopLevelDestination.RUNS.route) {
                RunsScreen()
            }
            composable(TopLevelDestination.TRACK.route) {
                if (hasHilt) {
                    RecordRoute(onOpenAudioCueSettings = navigateToAudioCueSettings)
                } else {
                    RecordScreen(
                        uiState = RecordUiState(),
                        callbacks = RecordScreenCallbacks(
                            onOpenFullAudioSettings = navigateToAudioCueSettings,
                        ),
                    )
                }
            }
            composable(TopLevelDestination.TRENDS.route) {
                TrendsScreen()
            }
            composable(TopLevelDestination.MORE.route) {
                MoreScreen(onOpenAudioCueSettings = navigateToAudioCueSettings)
            }
            composable(AUDIO_CUE_SETTINGS_ROUTE) {
                if (hasHilt) {
                    AudioCueSettingsRoute(
                        onNavigateBack = { navController.popBackStack() },
                    )
                } else {
                    AudioCueSettingsScreen(
                        uiState = AudioCueSettingsUiState(
                            loadState = UserSettingsLoadState.Ready(UserSettings()),
                        ),
                        callbacks = AudioCueSettingsCallbacks(),
                        onNavigateBack = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}

private tailrec fun Context.hasHiltComponentManager(): Boolean = when (this) {
    is GeneratedComponentManager<*> -> true
    is ContextWrapper -> baseContext.hasHiltComponentManager()
    else -> false
}
