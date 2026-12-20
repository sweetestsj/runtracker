package com.robinworld.runtracker.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.domain.weather.WeatherLoadState
import com.robinworld.runtracker.domain.weather.WeatherSnapshot
import com.robinworld.runtracker.domain.weather.WindEffectCalculator

@Composable
fun WeatherWindCard(
    weatherState: WeatherLoadState,
    unit: DistanceUnit,
    runBearingDeg: Double?,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
) {
    when (weatherState) {
        WeatherLoadState.Idle -> Unit
        WeatherLoadState.Loading -> {
            WeatherContainer(embedded = embedded, modifier = modifier.testTag("weather_loading")) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Loading weather & wind...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        WeatherLoadState.Unavailable -> {
            WeatherContainer(embedded = embedded, modifier = modifier.testTag("weather_unavailable")) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Weather unavailable offline",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        is WeatherLoadState.Loaded -> {
            WeatherContainer(embedded = embedded, modifier = modifier.testTag("weather_wind_card")) {
                WeatherWindContent(
                    weather = weatherState.snapshot,
                    unit = unit,
                    runBearingDeg = runBearingDeg,
                )
            }
        }
    }
}

@Composable
private fun WeatherContainer(
    embedded: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (embedded) {
        Column(modifier = modifier.fillMaxWidth()) {
            content()
        }
    } else {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            modifier = modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
            ) {
                content()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeatherWindContent(
    weather: WeatherSnapshot,
    unit: DistanceUnit,
    runBearingDeg: Double?,
) {
    val windEffect = WindEffectCalculator.classifyWindEffect(
        runBearingDeg = runBearingDeg,
        windFromDeg = weather.windDirectionDeg,
        windSpeedKmh = weather.windSpeedKmh,
    )
    val flowBearingDeg = WindEffectCalculator.windFlowBearingDeg(weather.windDirectionDeg) ?: 0.0
    val flowCompass = WindEffectCalculator.compassDirection16(flowBearingDeg) ?: ""
    val fromCompassLabel = WindEffectCalculator.formatWindDirection(weather.windDirectionDeg)
    val hasGusts = weather.windGustsKmh != null && weather.windGustsKmh > weather.windSpeedKmh + 0.5
    val conditionLabel = WindEffectCalculator.wmoWeatherLabel(weather.weatherCode)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Prominent Wind Speed, Gusts, Direction Arrow, and Headwind/Tailwind/Crosswind chip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Air,
                    contentDescription = "Wind",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = WindEffectCalculator.formatWindSpeed(weather.windSpeedKmh, unit),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("weather_wind_speed"),
                        )
                        Icon(
                            imageVector = Icons.Rounded.Navigation,
                            contentDescription = if (flowCompass.isNotBlank()) {
                                "Wind blowing toward $flowCompass"
                            } else {
                                "Wind direction"
                            },
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .size(18.dp)
                                .graphicsLayer {
                                    rotationZ = flowBearingDeg.toFloat()
                                }
                                .testTag("weather_wind_arrow"),
                        )
                        Text(
                            text = fromCompassLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("weather_wind_direction"),
                        )
                    }
                    if (hasGusts) {
                        Text(
                            text = "Gusts ${WindEffectCalculator.formatWindSpeed(weather.windGustsKmh, unit)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("weather_wind_gusts"),
                        )
                    }
                }
            }

            if (windEffect != null) {
                val (containerColor, contentColor) = when (windEffect.label) {
                    "Headwind" -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
                    "Tailwind" -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                }
                Surface(
                    color = containerColor,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .semantics(mergeDescendants = true) {}
                        .testTag("weather_wind_effect_chip"),
                ) {
                    Text(
                        text = windEffect.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        // Secondary ambient weather line: Temp, Feels-Like, Condition, Humidity
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Thermostat,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
                val tempText = buildString {
                    append(WindEffectCalculator.formatTemperature(weather.temperatureC, unit))
                    weather.feelsLikeC?.let { feels ->
                        append(" (feels ")
                        append(WindEffectCalculator.formatTemperature(feels, unit))
                        append(")")
                    }
                }
                Text(
                    text = tempText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("weather_temperature"),
                )
            }

            Text(
                text = conditionLabel,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("weather_condition"),
            )

            weather.humidityPct?.let { humidity ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WaterDrop,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = WindEffectCalculator.formatHumidity(humidity),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("weather_humidity"),
                    )
                }
            }
        }
    }
}
