package com.robinworld.runtracker.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.ShowChart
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
    TRACK(
        route = "track",
        label = "Track",
        icon = Icons.Rounded.PlayArrow,
        tabTestTag = "nav_tab_track",
        screenTestTag = "screen_track",
    ),
    RUNS(
        route = "runs",
        label = "Runs",
        icon = Icons.AutoMirrored.Rounded.DirectionsRun,
        tabTestTag = "nav_tab_runs",
        screenTestTag = "screen_runs",
    ),
    ANALYTICS(
        route = "analytics",
        label = "Analytics",
        icon = Icons.AutoMirrored.Rounded.ShowChart,
        tabTestTag = "nav_tab_analytics",
        screenTestTag = "screen_analytics",
    ),
    MORE(
        route = "more",
        label = "More",
        icon = Icons.Rounded.MoreHoriz,
        tabTestTag = "nav_tab_more",
        screenTestTag = "screen_more",
    ),
}
