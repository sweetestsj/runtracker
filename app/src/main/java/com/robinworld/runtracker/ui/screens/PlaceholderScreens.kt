package com.robinworld.runtracker.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.robinworld.runtracker.ui.navigation.TopLevelDestination

@Composable
fun HomeScreen(modifier: Modifier = Modifier) {
    PlaceholderScreen(
        title = "Home",
        subtitle = "Weekly goal, recent activity, and training summary.",
        testTag = TopLevelDestination.HOME.screenTestTag,
        modifier = modifier,
    )
}

@Composable
fun RunsScreen(modifier: Modifier = Modifier) {
    PlaceholderScreen(
        title = "Runs",
        subtitle = "Completed runs, splits, and route history.",
        testTag = TopLevelDestination.RUNS.screenTestTag,
        modifier = modifier,
    )
}

@Composable
fun TrackScreen(modifier: Modifier = Modifier) {
    PlaceholderScreen(
        title = "Track",
        subtitle = "Live GPS run recording and audio cues.",
        testTag = TopLevelDestination.TRACK.screenTestTag,
        modifier = modifier,
    )
}

@Composable
fun TrendsScreen(modifier: Modifier = Modifier) {
    PlaceholderScreen(
        title = "Trends",
        subtitle = "Fitness, fatigue, form, and personal records.",
        testTag = TopLevelDestination.TRENDS.screenTestTag,
        modifier = modifier,
    )
}

@Composable
fun MoreScreen(
    onOpenAudioCueSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .testTag(TopLevelDestination.MORE.screenTestTag),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "More",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Card(
            onClick = onOpenAudioCueSettings,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("more_audio_cues_item"),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Audio Cue Settings",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Trigger cadence, spoken stats, speech rate & test preview",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Shoes & Training Preferences",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Units, threshold pace, weekly goal, and shoe rotation.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PlaceholderScreen(
    title: String,
    subtitle: String,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp)
            .testTag(testTag),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
