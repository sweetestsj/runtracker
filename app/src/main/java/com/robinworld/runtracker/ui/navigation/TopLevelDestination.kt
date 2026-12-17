package com.robinworld.runtracker.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.ui.graphics.vector.ImageVector

enum class TopLevelDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val tabTestTag: String,
    val screenTestTag: String,
) {
    HOME(
        route = "home",
        label = "Home",
        icon = Icons.Rounded.Home,
        tabTestTag = "nav_tab_home",
        screenTestTag = "screen_home",
    ),
    RUNS(
        route = "runs",
        label = "Runs",
        icon = Icons.AutoMirrored.Rounded.DirectionsRun,
        tabTestTag = "nav_tab_runs",
        screenTestTag = "screen_runs",
    ),
    TRACK(
        route = "track",
        label = "Track",
        icon = Icons.Rounded.PlayArrow,
        tabTestTag = "nav_tab_track",
        screenTestTag = "screen_track",
    ),
    TRENDS(
        route = "trends",
        label = "Trends",
        icon = Icons.AutoMirrored.Rounded.ShowChart,
        tabTestTag = "nav_tab_trends",
        screenTestTag = "screen_trends",
    ),
    MORE(
        route = "more",
        label = "More",
        icon = Icons.Rounded.MoreHoriz,
        tabTestTag = "nav_tab_more",
        screenTestTag = "screen_more",
    ),
}
