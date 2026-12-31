package com.isaac.ridelab.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.isaac.ridelab.R
import com.isaac.ridelab.data.model.LiveRideData
import com.isaac.ridelab.ui.ride.LiveTrendState
import com.isaac.ridelab.workout.*
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.abs

@Composable
internal fun EInkWorkoutRideScreen(
    workout: WorkoutState,
    live: LiveRideData,
    liveTrend: LiveTrendState,
    noData: String,
    flipped: Boolean,
    onFlipChanged: (Boolean) -> Unit,
    onTargetDispatchChanged: (Boolean) -> Unit,
    pauseWorkout: () -> Unit,
    resumeWorkout: () -> Unit,
    endWorkout: () -> Unit,
    powerMeter1Connected: Boolean,
    powerMeter2Connected: Boolean,
    modifier: Modifier = Modifier,
) {
    var showControls by rememberSaveable { mutableStateOf(false) }
    val definition = workout.definition ?: return
    val intervalTime = stringResource(
        R.string.ride_elapsed,
        workout.remainingMs / 3_600_000,
        workout.remainingMs / 60_000 % 60,
        workout.remainingMs / 1_000 % 60,
    )
    val totalRemainingMs = (definition.totalDurationSeconds * 1_000L - workout.elapsedMs).coerceAtLeast(0)
    val totalTime = if (definition.rampTest) noData else stringResource(
        R.string.ride_elapsed,
        totalRemainingMs / 3_600_000,
        totalRemainingMs / 60_000 % 60,
        totalRemainingMs / 1_000 % 60,
    )
    val intervalCount = if (definition.rampTest) {
        stringResource(R.string.eink_ramp_interval_count, workout.stepIndex + 1)
    } else {
        stringResource(R.string.eink_interval_count, workout.stepIndex + 1, definition.steps.size)
    }
    val targetRange = workout.targetWatts?.let(::workoutTargetDisplayRange)
    val targetValue = targetRange?.let { stringResource(R.string.eink_power_range, it.first, it.last) } ?: noData
    val averagePower = liveTrend.trainerPower3SecondAverageWatts?.toString() ?: noData
    val externalPowerReadings = buildList {
        if (powerMeter1Connected) {
            add(R.string.eink_power_meter_1_label to (live.externalPowerWatts?.toString() ?: noData))
        }
        if (powerMeter2Connected) {
            add(R.string.eink_power_meter_2_label to (live.externalPowerWatts2?.toString() ?: noData))
        }
    }
    val cadence = live.cadenceRpm?.let { stringResource(R.string.eink_cadence_number, it) } ?: noData
    val heartRate = live.heartRateBpm?.toString() ?: noData
    val speed = live.speedKph?.let { stringResource(R.string.eink_speed_number, it) } ?: noData

    val controlsDescription = stringResource(R.string.eink_open_controls)
    val screenInteractionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = screenInteractionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = stringResource(R.string.eink_open_controls),
                onClick = { showControls = true },
            )
            .semantics { contentDescription = controlsDescription },
    ) {
        Column(Modifier.fillMaxWidth().weight(0.70f)) {
            EInkWorkoutMetricRow(
                R.string.eink_target_power_label, targetValue,
                R.string.eink_power_3s_average_label, averagePower,
                leftTarget = true,
                rightSecondaryReadings = externalPowerReadings,
                modifier = Modifier.weight(if (externalPowerReadings.isEmpty()) 1f else 1.25f),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
            EInkWorkoutMetricRow(
                R.string.eink_cadence_label, cadence,
                R.string.eink_heart_rate_label, heartRate,
                modifier = Modifier.weight(1f),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
            EInkWorkoutMetricRow(
                R.string.eink_interval_remaining_label, intervalTime,
                R.string.eink_interval_count_label, intervalCount,
                leftTime = true,
                modifier = Modifier.weight(1f),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
            EInkWorkoutMetricRow(
                R.string.eink_total_remaining_label, totalTime,
                R.string.eink_speed_label, speed,
                leftTime = true,
                modifier = Modifier.weight(1f),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
        EInkWorkoutCourseOverview(
            workout = workout,
            modifier = Modifier.fillMaxWidth().weight(0.30f),
        )
    }

    if (showControls) {
        EInkWorkoutControlsDialog(
            workout = workout,
            flipped = flipped,
            onFlipChanged = onFlipChanged,
            onTargetDispatchChanged = onTargetDispatchChanged,
            pauseWorkout = pauseWorkout,
            resumeWorkout = resumeWorkout,
            endWorkout = endWorkout,
            onDismiss = { showControls = false },
        )
    }
}

@Composable
private fun EInkWorkoutMetricRow(
    leftLabel: Int,
    leftValue: String,
    rightLabel: Int,
    rightValue: String,
    modifier: Modifier = Modifier,
    leftTarget: Boolean = false,
    leftTime: Boolean = false,
    rightSecondaryReadings: List<Pair<Int, String>> = emptyList(),
) {
    Row(modifier.fillMaxWidth()) {
        EInkWorkoutMetricCell(
            leftLabel,
            leftValue,
            when {
                leftTarget -> 23.sp
                leftTime -> 25.sp
                else -> 31.sp
            },
            Modifier.weight(1f),
        )
        Box(
            Modifier.width(1.dp).fillMaxHeight()
                .padding(vertical = 8.dp)
                .background(MaterialTheme.colorScheme.onSurface),
        )
        EInkWorkoutMetricCell(
            rightLabel,
            rightValue,
            if (leftTime) 27.sp else 32.sp,
            Modifier.weight(1f),
            rightSecondaryReadings,
        )
    }
}

@Composable
private fun EInkWorkoutMetricCell(
    label: Int,
    value: String,
    valueSize: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier,
    secondaryReadings: List<Pair<Int, String>> = emptyList(),
) {
    Column(
        modifier.fillMaxHeight().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.End,
    ) {
        Text(
            stringResource(label),
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
        )
        Text(
            value,
            modifier = Modifier.fillMaxWidth(),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = valueSize,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            textAlign = TextAlign.End,
        )
        secondaryReadings.forEach { (readingLabel, readingValue) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(readingLabel),
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    readingValue,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    fontSize = 10.sp,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun EInkWorkoutCourseOverview(workout: WorkoutState, modifier: Modifier = Modifier) {
    val definition = workout.definition ?: return
    val stepDurationMs = (workout.step?.durationSeconds ?: 1) * 1_000L
    val stepFraction = (1f - workout.remainingMs.toFloat() / stepDurationMs.coerceAtLeast(1)).coerceIn(0f, 1f)
    val blocksCount = definition.steps.size + if (definition.rampTest) 5 else 0
    val activeIndex = if (workout.phase in setOf(WorkoutPhase.ACTIVE, WorkoutPhase.PAUSED))
        workout.stepIndex.coerceAtMost((blocksCount - 1).coerceAtLeast(0)) else null
    val markers = remember(definition, workout.ftpSnapshot, workout.stepIndex, workout.targetWatts) {
        workoutCoursePowerMarkers(workout)
    }
    Column(modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.eink_course_overview),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                workoutDisplayName(definition),
                modifier = Modifier.weight(1f),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
            )
        }
        WorkoutProfileBar(
            definition = definition,
            modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 4.dp),
            activeStepIndex = activeIndex,
            activeStepFraction = stepFraction,
        )
        BoxWithConstraints(Modifier.fillMaxWidth().height(17.dp)) {
            markers.forEach { marker ->
                val markerWidth = 52.dp
                val x = (maxWidth * marker.position - markerWidth / 2)
                    .coerceIn(0.dp, (maxWidth - markerWidth).coerceAtLeast(0.dp))
                Text(
                    stringResource(R.string.power_value, marker.watts),
                    modifier = Modifier.offset(x = x).width(markerWidth),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private data class WorkoutPowerMarker(val position: Float, val watts: Int)

private fun workoutCoursePowerMarkers(workout: WorkoutState): List<WorkoutPowerMarker> {
    val definition = workout.definition ?: return emptyList()
    val steps = definition.steps
    if (steps.isEmpty()) return emptyList()
    val totalDuration = steps.sumOf { it.durationSeconds }.coerceAtLeast(1)
    var elapsed = 0
    val positions = steps.map { step ->
        ((elapsed + step.durationSeconds / 2f) / totalDuration)
            .also { elapsed += step.durationSeconds }
    }
    val selectedIndices = listOf(0.10f, 0.35f, 0.65f, 0.90f).mapNotNull { fraction ->
        positions.indices.minByOrNull { abs(positions[it] - fraction) }
    }.distinct().sorted()
    return selectedIndices.mapNotNull { index ->
        val step = steps[index]
        val position = positions[index]
        val watts = if (index == workout.stepIndex) workout.targetWatts else
            workoutWatts(step.target, workout.ftpSnapshot, com.isaac.ridelab.ble.fec.ThinkRiderX2MaxProfile)
        watts?.let { WorkoutPowerMarker(position.coerceIn(0f, 1f), it) }
    }
}

@Composable
private fun EInkWorkoutControlsDialog(
    workout: WorkoutState,
    flipped: Boolean,
    onFlipChanged: (Boolean) -> Unit,
    onTargetDispatchChanged: (Boolean) -> Unit,
    pauseWorkout: () -> Unit,
    resumeWorkout: () -> Unit,
    endWorkout: () -> Unit,
    onDismiss: () -> Unit,
) {
    var confirmingEnd by rememberSaveable { mutableStateOf(false) }
    val endLabel = if (workout.definition?.rampTest == true) R.string.workout_end_test else R.string.workout_end
    AlertDialog(
        onDismissRequest = {
            confirmingEnd = false
            onDismiss()
        },
        title = {
            Text(stringResource(if (confirmingEnd) endLabel else R.string.eink_workout_controls))
        },
        text = {
            if (confirmingEnd) {
                Text(stringResource(R.string.workout_end_note))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    EInkControlSwitch(
                        title = R.string.eink_target_dispatch_title,
                        description = R.string.eink_target_dispatch_note,
                        checked = workout.targetDispatchEnabled,
                        onCheckedChange = onTargetDispatchChanged,
                    )
                    HorizontalDivider()
                    EInkControlSwitch(
                        title = R.string.eink_flip_screen,
                        checked = flipped,
                        onCheckedChange = onFlipChanged,
                    )
                    Button(
                        onClick = {
                            if (workout.phase == WorkoutPhase.PAUSED) resumeWorkout() else pauseWorkout()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(if (workout.phase == WorkoutPhase.PAUSED) R.string.workout_resume else R.string.workout_pause))
                    }
                    OutlinedButton(
                        onClick = { confirmingEnd = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(endLabel))
                    }
                }
            }
        },
        confirmButton = {
            if (confirmingEnd) {
                TextButton(onClick = { confirmingEnd = false; endWorkout(); onDismiss() }) {
                    Text(stringResource(endLabel))
                }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.erg_cancel)) }
            }
        },
        dismissButton = if (confirmingEnd) {
            { TextButton(onClick = { confirmingEnd = false }) { Text(stringResource(R.string.erg_cancel)) } }
        } else null,
    )
}

@Composable
private fun EInkControlSwitch(
    title: Int,
    description: Int? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(
            role = Role.Switch,
            onClick = { onCheckedChange(!checked) },
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            description?.let {
                Text(
                    stringResource(it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

internal fun workoutTargetDisplayRange(targetWatts: Int): IntRange {
    val lower = floor(targetWatts.coerceAtLeast(0) * 0.95).toInt()
    val upper = ceil(targetWatts.coerceAtLeast(0) * 1.05).toInt()
    return lower..upper
}
