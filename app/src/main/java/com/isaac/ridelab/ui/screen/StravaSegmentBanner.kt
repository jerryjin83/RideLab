package com.isaac.ridelab.ui.screen

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.isaac.ridelab.R
import com.isaac.ridelab.data.model.StravaRouteSegment
import com.isaac.ridelab.data.model.StravaSegmentLiveStats
import com.isaac.ridelab.ui.theme.RideLabCard

/**
 * Live prompt shown while the rider's virtual distance is inside one of the
 * Strava segments matched to the simulated roadbook.
 */
@Composable
internal fun StravaSegmentBanner(
    segment: StravaRouteSegment,
    currentDistanceMeters: Double,
    stats: StravaSegmentLiveStats,
    modifier: Modifier = Modifier,
) {
    val noData = stringResource(R.string.value_placeholder)
    val current = currentDistanceMeters.coerceAtLeast(0.0)
    val kom = segment.endDistanceMeters.coerceAtLeast(0.0)
    val remaining = (kom - current).coerceAtLeast(0.0)
    RideLabCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    stringResource(R.string.strava_segment_started),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Image(
                        painterResource(R.drawable.ic_strava),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        stringResource(R.string.strava_segment_source),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                segment.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                stringResource(R.string.strava_segment_kom_current, kom / 1000.0, current / 1000.0),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.strava_segment_remaining, remaining / 1000.0),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                segment.averageGradePct?.let { grade ->
                    Text(
                        stringResource(R.string.strava_segment_avg_grade, grade),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            LinearProgressIndicator(
                progress = { stats.progress },
                modifier = Modifier.fillMaxWidth().height(5.dp),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SegmentGapMetric(
                    label = stringResource(R.string.strava_segment_time_gap),
                    value = stats.timeGapSeconds?.let {
                        stringResource(R.string.strava_segment_delta_seconds, it)
                    } ?: noData,
                    modifier = Modifier.weight(1f),
                )
                SegmentGapMetric(
                    label = stringResource(R.string.strava_segment_speed_gap),
                    value = stats.speedGapKph?.let {
                        stringResource(R.string.strava_segment_delta_speed, it)
                    } ?: noData,
                    modifier = Modifier.weight(1f),
                )
                SegmentGapMetric(
                    label = stringResource(R.string.strava_segment_wkg_gap),
                    value = stats.wkgGap?.let {
                        stringResource(R.string.strava_segment_delta_wkg, it)
                    } ?: noData,
                    modifier = Modifier.weight(1f),
                )
            }
            if (!stats.hasKomComparison) {
                Text(
                    stringResource(R.string.strava_segment_kom_gap_unavailable),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val komParts = buildList {
                stats.komAverageSpeedKph?.let {
                    add(stringResource(R.string.strava_segment_kom_average_speed, it))
                }
                segment.komAverageWatts?.let {
                    add(stringResource(R.string.strava_segment_kom_average_power, it))
                }
            }
            if (komParts.isNotEmpty()) {
                Text(
                    komParts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (stats.hasKomComparison) {
                Text(
                    stringResource(R.string.strava_segment_gap_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SegmentGapMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}
