package com.robinworld.runtracker.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.domain.metrics.IntervalSplit
import com.robinworld.runtracker.domain.metrics.UnitFormatter

private val FasterGreenLight = Color(0xFF1B8A4E)
private val FasterGreenDark = Color(0xFF66BB6A)
private val SlowerAmberLight = Color(0xFFC75B00)
private val SlowerAmberDark = Color(0xFFFFB74D)

@Composable
fun IntervalSplitsCard(
    splits: List<IntervalSplit>,
    unit: DistanceUnit,
    modifier: Modifier = Modifier,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("post_run_500m_splits_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Every 500m Splits",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            IntervalSplitsTableContent(
                splits = splits,
                unit = unit,
            )
        }
    }
}

@Composable
fun IntervalSplitsTableContent(
    splits: List<IntervalSplit>,
    unit: DistanceUnit,
    modifier: Modifier = Modifier,
) {
    if (splits.isEmpty()) {
        Text(
            text = "Not enough distance for 500m interval splits.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.testTag("interval_splits_empty"),
        )
        return
    }

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val fasterColor = if (isDark) FasterGreenDark else FasterGreenLight
    val slowerColor = if (isDark) SlowerAmberDark else SlowerAmberLight

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Dist",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(0.9f),
            )
            Text(
                text = "Pace",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(0.95f),
            )
            Text(
                text = "Split",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(0.85f),
            )
            Text(
                text = "Total",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(0.95f),
            )
            Text(
                text = "vs Avg",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(0.95f),
            )
            Text(
                text = "Elev",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(0.9f),
            )
        }
        HorizontalDivider()

        splits.forEach { split ->
            val delta = split.paceDeltaVsAvgSecPerKm
            val roundedDeltaSec = UnitFormatter.roundedPaceDeltaSeconds(delta, unit)
            val deltaColor = when {
                roundedDeltaSec == null || roundedDeltaSec == 0L -> MaterialTheme.colorScheme.onSurfaceVariant
                roundedDeltaSec < 0L -> fasterColor
                else -> slowerColor
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .testTag("interval_split_row_${split.intervalIndex}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = UnitFormatter.formatIntervalDistance(
                        endDistanceMeters = split.endDistanceMeters,
                        isPartial = split.isPartial,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(0.9f)
                        .testTag("interval_split_dist_${split.intervalIndex}"),
                )
                Text(
                    text = UnitFormatter.formatPace(split.paceSecPerKm, unit),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(0.95f)
                        .testTag("interval_split_pace_${split.intervalIndex}"),
                )
                Text(
                    text = UnitFormatter.formatDurationClock(split.durationMs),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(0.85f)
                        .testTag("interval_split_split_${split.intervalIndex}"),
                )
                Text(
                    text = UnitFormatter.formatDurationClock(split.cumulativeDurationMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(0.95f)
                        .testTag("interval_split_total_${split.intervalIndex}"),
                )
                Text(
                    text = UnitFormatter.formatPaceDelta(delta, unit),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = deltaColor,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(0.95f)
                        .testTag("interval_split_delta_${split.intervalIndex}"),
                )
                Text(
                    text = UnitFormatter.formatCompactElevationDelta(
                        gainMeters = split.elevationGainMeters,
                        lossMeters = split.elevationLossMeters,
                        unit = unit,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(0.9f)
                        .testTag("interval_split_elev_${split.intervalIndex}"),
                )
            }
        }
    }
}
