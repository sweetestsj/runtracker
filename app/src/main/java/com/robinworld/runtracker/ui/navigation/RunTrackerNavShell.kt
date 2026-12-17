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
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.robinworld.runtracker.data.prefs.UserSettings
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.domain.analytics.TrainingLoadAnalytics
import com.robinworld.runtracker.ui.analytics.AnalyticsCallbacks
import com.robinworld.runtracker.ui.analytics.AnalyticsRoute
import com.robinworld.runtracker.ui.analytics.AnalyticsScreen
import com.robinworld.runtracker.ui.analytics.AnalyticsUiState
import com.robinworld.runtracker.ui.dashboard.DashboardCallbacks
import com.robinworld.runtracker.ui.dashboard.DashboardRoute
import com.robinworld.runtracker.ui.dashboard.DashboardScreen
import com.robinworld.runtracker.ui.dashboard.DashboardUiState
import com.robinworld.runtracker.ui.detail.RUN_DETAIL_ARG_ID
import com.robinworld.runtracker.ui.detail.RunDetailCallbacks
import com.robinworld.runtracker.ui.detail.RunDetailLoadState
import com.robinworld.runtracker.ui.detail.RunDetailRoute
import com.robinworld.runtracker.ui.detail.RunDetailScreen
import com.robinworld.runtracker.ui.detail.RunDetailUiState
import com.robinworld.runtracker.ui.gear.ShoesRoute
import com.robinworld.runtracker.ui.gear.ShoesScreen
import com.robinworld.runtracker.ui.gear.ShoesScreenCallbacks
import com.robinworld.runtracker.ui.gear.ShoesUiState
import com.robinworld.runtracker.ui.history.HistoryRoute
import com.robinworld.runtracker.ui.history.HistoryScreen
import com.robinworld.runtracker.ui.history.HistoryScreenCallbacks
import com.robinworld.runtracker.ui.history.HistoryUiState
import com.robinworld.runtracker.ui.record.RecordRoute
import com.robinworld.runtracker.ui.record.RecordScreen
import com.robinworld.runtracker.ui.record.RecordScreenCallbacks
import com.robinworld.runtracker.ui.record.RecordUiState
import com.robinworld.runtracker.ui.screens.MoreScreen
import com.robinworld.runtracker.ui.settings.AudioCueSettingsCallbacks
import com.robinworld.runtracker.ui.settings.AudioCueSettingsRoute
import com.robinworld.runtracker.ui.settings.AudioCueSettingsScreen
import com.robinworld.runtracker.ui.settings.AudioCueSettingsUiState
import com.robinworld.runtracker.ui.settings.DataBackupCallbacks
import com.robinworld.runtracker.ui.settings.DataBackupRoute
import com.robinworld.runtracker.ui.settings.DataBackupScreen
import com.robinworld.runtracker.ui.settings.DataBackupUiState
import com.robinworld.runtracker.ui.settings.GeneralSettingsCallbacks
import com.robinworld.runtracker.ui.settings.GeneralSettingsRoute
import com.robinworld.runtracker.ui.settings.GeneralSettingsScreen
import com.robinworld.runtracker.ui.settings.GeneralSettingsUiState
import dagger.hilt.internal.GeneratedComponentManager

const val AUDIO_CUE_SETTINGS_ROUTE = "audio_cue_settings"
const val GENERAL_SETTINGS_ROUTE = "general_settings"
const val DATA_BACKUP_ROUTE = "data_backup"
const val SHOES_ROUTE = "shoes"
const val RUN_DETAIL_ROUTE_BASE = "run_detail"
const val RUN_DETAIL_ROUTE = "$RUN_DETAIL_ROUTE_BASE/{$RUN_DETAIL_ARG_ID}"

fun runDetailRoute(runId: Long): String = "$RUN_DETAIL_ROUTE_BASE/$runId"

@Composable
fun RunTrackerNavShell(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val isTopLevel = TopLevelDestination.entries.any { it.route == currentDestination?.route }
    val hasHilt = LocalContext.current.hasHiltComponentManager()

    val navigateToTopLevel: (TopLevelDestination) -> Unit = { destination ->
        if (currentDestination?.route != destination.route) {
            navController.navigate(destination.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val navigateToAudioCueSettings = {
        navController.navigate(AUDIO_CUE_SETTINGS_ROUTE) {
            launchSingleTop = true
        }
    }

    val navigateToGeneralSettings = {
        navController.navigate(GENERAL_SETTINGS_ROUTE) {
            launchSingleTop = true
        }
    }

    val navigateToShoes = {
        navController.navigate(SHOES_ROUTE) {
            launchSingleTop = true
        }
    }

    val navigateToDataBackup = {
        navController.navigate(DATA_BACKUP_ROUTE) {
            launchSingleTop = true
        }
    }

    val navigateToRunDetail: (Long) -> Unit = { runId ->
        navController.navigate(runDetailRoute(runId)) {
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
                            onClick = { navigateToTopLevel(destination) },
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
                if (hasHilt) {
                    DashboardRoute(
                        onRunClick = navigateToRunDetail,
                        onOpenTrends = { navigateToTopLevel(TopLevelDestination.TRENDS) },
                        onOpenTrack = { navigateToTopLevel(TopLevelDestination.TRACK) },
                    )
                } else {
                    DashboardScreen(
                        uiState = DashboardUiState(
                            settingsState = UserSettingsLoadState.Ready(UserSettings()),
                        ),
                        callbacks = DashboardCallbacks(
                            onRunClick = navigateToRunDetail,
                            onOpenTrends = { navigateToTopLevel(TopLevelDestination.TRENDS) },
                            onOpenTrack = { navigateToTopLevel(TopLevelDestination.TRACK) },
                        ),
                    )
                }
            }
            composable(TopLevelDestination.RUNS.route) {
                if (hasHilt) {
                    HistoryRoute(
                        onRunClick = navigateToRunDetail,
                    )
                } else {
                    HistoryScreen(
                        uiState = HistoryUiState(
                            settingsState = UserSettingsLoadState.Ready(UserSettings()),
                        ),
                        callbacks = HistoryScreenCallbacks(),
                        onRunClick = navigateToRunDetail,
                    )
                }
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
                if (hasHilt) {
                    AnalyticsRoute(
                        onRunClick = navigateToRunDetail,
                    )
                } else {
                    val defaults = UserSettings()
                    AnalyticsScreen(
                        uiState = AnalyticsUiState(
                            settingsState = UserSettingsLoadState.Ready(defaults),
                            snapshot = TrainingLoadAnalytics.compute(
                                runs = emptyList(),
                                personalRecords = emptyList(),
                                thresholdPaceSecPerKm = defaults.thresholdPaceSecPerKm,
                                todayEpochDay = 20_000L,
                            ),
                        ),
                        callbacks = AnalyticsCallbacks(
                            onRunClick = navigateToRunDetail,
                        ),
                    )
                }
            }
            composable(TopLevelDestination.MORE.route) {
                MoreScreen(
                    onOpenAudioCueSettings = navigateToAudioCueSettings,
                    onOpenGeneralSettings = navigateToGeneralSettings,
                    onOpenShoes = navigateToShoes,
                    onOpenDataBackup = navigateToDataBackup,
                )
            }
            composable(SHOES_ROUTE) {
                if (hasHilt) {
                    ShoesRoute(
                        onNavigateBack = { navController.popBackStack() },
                        onRunClick = navigateToRunDetail,
                    )
                } else {
                    ShoesScreen(
                        uiState = ShoesUiState(
                            settingsState = UserSettingsLoadState.Ready(UserSettings()),
                        ),
                        callbacks = ShoesScreenCallbacks(
                            onRunClick = navigateToRunDetail,
                        ),
                        onNavigateBack = { navController.popBackStack() },
                    )
                }
            }
            composable(
                route = RUN_DETAIL_ROUTE,
                arguments = listOf(
                    navArgument(RUN_DETAIL_ARG_ID) { type = NavType.StringType },
                ),
            ) {
                if (hasHilt) {
                    RunDetailRoute(
                        onNavigateBack = { navController.popBackStack() },
                    )
                } else {
                    RunDetailScreen(
                        uiState = RunDetailUiState(loadState = RunDetailLoadState.NotFound),
                        callbacks = RunDetailCallbacks(),
                        onNavigateBack = { navController.popBackStack() },
                    )
                }
            }
            composable(GENERAL_SETTINGS_ROUTE) {
                if (hasHilt) {
                    GeneralSettingsRoute(
                        onNavigateBack = { navController.popBackStack() },
                    )
                } else {
                    GeneralSettingsScreen(
                        uiState = GeneralSettingsUiState(
                            loadState = UserSettingsLoadState.Ready(UserSettings()),
                        ),
                        callbacks = GeneralSettingsCallbacks(),
                        onNavigateBack = { navController.popBackStack() },
                    )
                }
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
            composable(DATA_BACKUP_ROUTE) {
                if (hasHilt) {
                    DataBackupRoute(
                        onNavigateBack = { navController.popBackStack() },
                    )
                } else {
                    DataBackupScreen(
                        uiState = DataBackupUiState(),
                        callbacks = DataBackupCallbacks(),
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
