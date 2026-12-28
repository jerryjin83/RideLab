package com.isaac.ridelab.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.isaac.ridelab.R
import com.isaac.ridelab.data.model.RideSession
import com.isaac.ridelab.ui.theme.RideLabCard
import com.isaac.ridelab.workout.WorkoutStructureCodec
import java.util.Locale

/** Course rides are identified by the snapshot written when their workout started. */
internal fun RideSession.isCourseTraining(): Boolean =
    !workoutStructureJson.isNullOrBlank() || !workoutDescription.isNullOrBlank()

@Composable
internal fun HistoryWorkoutStructureCard(session: RideSession, modifier: Modifier = Modifier) {
    val snapshot = remember(session.workoutStructureJson) {
        WorkoutStructureCodec.decode(session.workoutStructureJson)
    }
    RideLabCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.history_course_training),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.history_training_structure),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (snapshot != null) {
                Text(snapshot.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(
                    stringResource(R.string.history_training_structure_steps, snapshot.definition.steps.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                WorkoutProfileBar(snapshot.definition, Modifier.fillMaxWidth().height(72.dp))
                val totalSeconds = snapshot.definition.totalDurationSeconds
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatWorkoutClock(0), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatWorkoutClock(totalSeconds), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (snapshot.definition.rampTest) {
                    Text(stringResource(R.string.history_training_structure_ramp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                // Sessions recorded before the structured snapshot existed still
                // retain their textual course summary.
                session.workoutDescription?.takeIf { it.isNotBlank() }?.let { text ->
                    Text(text, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}

private fun formatWorkoutClock(seconds: Int): String {
    val total = seconds.coerceAtLeast(0)
    return if (total >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60)
    else String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)
}
