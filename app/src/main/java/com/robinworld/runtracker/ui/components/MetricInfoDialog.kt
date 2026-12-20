package com.robinworld.runtracker.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

enum class MetricInfoType(
    val title: String,
    val description: String,
) {
    NGP(
        title = "Normalized Graded Pace (NGP)",
        description = "NGP estimates the equivalent flat-ground pace for your run by adjusting " +
            "for uphill and downhill grades using a metabolic energy-cost curve.\n\n" +
            "• Uphills receive credit for harder effort (faster NGP than raw pace)\n" +
            "• Gentle downhills adjust slightly slower\n" +
            "• Lower pace = faster effort, just like average pace",
    ),
    RTSS(
        title = "Running Training Stress Score (rTSS)",
        description = "rTSS measures the total workload of a run by combining duration and " +
            "intensity relative to your threshold pace.\n\n" +
            "• 100 rTSS ≈ 1 hour at threshold pace\n" +
            "• Easy runs: typically 30–60\n" +
            "• Hard workouts / long runs: typically 80–150+\n\n" +
            "Update your threshold pace in Settings → General for accurate scores.",
    ),
}

@Composable
fun MetricLabelWithInfo(
    label: String,
    labelStyle: TextStyle,
    onInfoClick: () -> Unit,
    infoTestTag: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = labelStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = "Learn about $label",
                    onClick = onInfoClick,
                )
                .testTag(infoTestTag),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = "$label info",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
fun MetricInfoDialog(
    infoType: MetricInfoType,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("metric_info_dialog_${infoType.name}"),
        title = { Text(infoType.title) },
        text = {
            Text(
                text = infoType.description,
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("metric_info_dismiss_btn"),
            ) {
                Text("Got it")
            }
        },
    )
}
