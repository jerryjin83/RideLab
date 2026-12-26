package com.isaac.ridelab.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.isaac.ridelab.R
import com.isaac.ridelab.analytics.PowerMeterComparison
import com.isaac.ridelab.analytics.PowerSource
import com.isaac.ridelab.ui.theme.RideLabCard

@Composable
private fun sourceName(source: PowerSource): String = stringResource(
    when (source) {
        PowerSource.TRAINER -> R.string.trainer_power
        PowerSource.EXTERNAL_1 -> R.string.role_power_meter_1
        PowerSource.EXTERNAL_2 -> R.string.role_power_meter_2
    }
)

@Composable
private fun DifferenceMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Post-ride power-meter agreement summary. Only same-sample pairs are used;
 * the teacher/primary power metric elsewhere remains unchanged.
 */
@Composable
internal fun PowerMeterComparisonPanel(
    comparison: PowerMeterComparison,
    modifier: Modifier = Modifier,
) {
    val leftName = sourceName(comparison.left)
    val rightName = sourceName(comparison.right)
    RideLabCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(R.string.power_meter_comparison_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                stringResource(R.string.power_meter_comparison_pair, leftName, rightName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DifferenceMetric(
                    stringResource(R.string.power_meter_mean_diff),
                    stringResource(R.string.power_meter_signed_watts, comparison.meanDifferenceW),
                    Modifier.weight(1f),
                )
                DifferenceMetric(
                    stringResource(R.string.power_meter_mean_abs_diff),
                    stringResource(R.string.power_meter_watts, comparison.meanAbsoluteDifferenceW),
                    Modifier.weight(1f),
                )
                DifferenceMetric(
                    stringResource(R.string.power_meter_max_abs_diff),
                    stringResource(R.string.power_meter_int_watts, comparison.maxAbsoluteDifferenceW),
                    Modifier.weight(1f),
                )
            }
            Text(
                stringResource(
                    R.string.power_meter_comparison_means,
                    leftName,
                    comparison.leftMeanW,
                    rightName,
                    comparison.rightMeanW,
                    comparison.meanDifferencePctOfLeft ?: 0.0,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(R.string.power_meter_comparison_samples, comparison.pairedSamples),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.power_meter_comparison_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
