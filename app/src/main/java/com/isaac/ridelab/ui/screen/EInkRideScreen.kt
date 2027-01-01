package com.isaac.ridelab.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import com.isaac.ridelab.ui.theme.InkActionButton
import com.isaac.ridelab.ui.theme.RideAlertDialog as AlertDialog
import com.isaac.ridelab.service.RidePhase
import com.isaac.ridelab.service.RideState
import com.isaac.ridelab.workout.*
import kotlin.math.ceil
import kotlin.math.floor

@Composable
internal fun EInkRideScreen(
    ride: RideState,
    rideElapsed: String,
    trainerConnected: Boolean,
    rideControlsReady: Boolean,
    workout: WorkoutState,
    live: LiveRideData,
    liveTrend: LiveTrendState,
    noData: String,
    flipped: Boolean,
    onFlipChanged: (Boolean) -> Unit,
    onTargetDispatchChanged: (Boolean) -> Unit,
    controlsVisible: Boolean,
    onControlsVisibleChanged: (Boolean) -> Unit,
    rideChromeVisible: Boolean,
    onRideChromeVisibilityChanged: (Boolean) -> Unit,
    pauseWorkout: () -> Unit,
    resumeWorkout: () -> Unit,
    endWorkout: () -> Unit,
    pauseRide: () -> Unit,
    resumeRide: () -> Unit,
    endRide: () -> Unit,
    powerMeter1Connected: Boolean,
    powerMeter2Connected: Boolean,
    modifier: Modifier = Modifier,
) {
    val definition = workout.definition
    val structuredWorkout = isStructuredWorkoutDisplay(
        phase = workout.phase,
        hasDefinition = definition != null,
    )
    val intervalTime = definition?.let {
        stringResource(
            R.string.ride_elapsed,
            workout.remainingMs / 3_600_000,
            workout.remainingMs / 60_000 % 60,
            workout.remainingMs / 1_000 % 60,
        )
    } ?: noData
    val totalRemainingMs = definition?.let {
        (it.totalDurationSeconds * 1_000L - workout.elapsedMs).coerceAtLeast(0)
    } ?: 0L
    val totalTime = definition?.let {
        if (it.rampTest) noData else stringResource(
            R.string.ride_elapsed,
            totalRemainingMs / 3_600_000,
            totalRemainingMs / 60_000 % 60,
            totalRemainingMs / 1_000 % 60,
        )
    } ?: noData
    val intervalCount = definition?.let {
        if (it.rampTest) stringResource(R.string.eink_ramp_interval_count, workout.stepIndex + 1)
        else stringResource(R.string.eink_interval_count, workout.stepIndex + 1, it.steps.size)
    } ?: noData
    val targetRange = if (structuredWorkout) workout.targetWatts?.let(::workoutTargetDisplayRange) else null
    val targetValue = targetRange?.let { stringResource(R.string.eink_power_range, it.first, it.last) } ?: noData
    val currentPower = live.trainerPowerWatts?.toString() ?: noData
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
    val speed = (ride.virtualSpeedKph ?: live.speedKph)
        ?.let { stringResource(R.string.eink_speed_number, it) } ?: noData
    val distance = ride.virtualDistanceMeters?.let {
        stringResource(R.string.detail_km, it / 1_000.0)
    } ?: noData
    val rideStatus = stringResource(
        when {
            structuredWorkout && workout.phase == WorkoutPhase.PAUSED -> R.string.workout_paused
            structuredWorkout -> R.string.workout_active
            ride.phase == RidePhase.PAUSED -> R.string.ride_paused
            else -> R.string.ride_active
        },
    )
    val screenTitle = if (structuredWorkout && definition != null) {
        workoutDisplayName(definition)
    } else stringResource(R.string.eink_free_ride_title)
    val controlsDescription = stringResource(
        if (structuredWorkout) R.string.eink_open_controls else R.string.eink_show_ride_controls,
    )
    val screenInteractionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = screenInteractionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = controlsDescription,
                onClick = {
                    if (rideChromeVisible && !controlsVisible) {
                        onRideChromeVisibilityChanged(false)
                    } else {
                        onRideChromeVisibilityChanged(true)
                        onControlsVisibleChanged(true)
                    }
                },
            )
            .semantics { contentDescription = controlsDescription },
    ) {
        Row(
            Modifier.fillMaxWidth().weight(0.06f).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                screenTitle,
                modifier = Modifier.weight(1f),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                rideStatus,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        HorizontalDivider(color = Color.Black, thickness = 1.5.dp)
        Column(Modifier.fillMaxWidth().weight(0.64f)) {
            if (structuredWorkout && definition != null) {
                EInkRideMetricRow(
                    R.string.eink_target_power_label, targetValue,
                    R.string.eink_power_3s_average_label, averagePower,
                    leftUnit = R.string.ui_watts,
                    rightUnit = R.string.ui_watts,
                    leftTarget = true,
                    rightSecondaryReadings = externalPowerReadings,
                    modifier = Modifier.weight(if (externalPowerReadings.isEmpty()) 1f else 1.25f),
                )
                HorizontalDivider(color = Color.Black, thickness = 1.5.dp)
                EInkRideMetricRow(
                    R.string.eink_cadence_label, cadence,
                    R.string.eink_heart_rate_label, heartRate,
                    leftUnit = R.string.eink_unit_rpm,
                    rightUnit = R.string.eink_unit_bpm,
                    modifier = Modifier.weight(1f),
                )
                HorizontalDivider(color = Color.Black, thickness = 1.5.dp)
                EInkRideMetricRow(
                    R.string.eink_interval_remaining_label, intervalTime,
                    R.string.eink_interval_count_label, intervalCount,
                    leftTime = true,
                    modifier = Modifier.weight(1f),
                )
                HorizontalDivider(color = Color.Black, thickness = 1.5.dp)
                EInkRideMetricRow(
                    R.string.eink_total_remaining_label, totalTime,
                    R.string.eink_speed_label, speed,
                    rightUnit = R.string.eink_unit_kmh,
                    leftTime = true,
                    modifier = Modifier.weight(1f),
                )
            } else {
                EInkRideMetricRow(
                    R.string.eink_current_power_label, currentPower,
                    R.string.eink_power_3s_average_label, averagePower,
                    leftUnit = R.string.ui_watts,
                    rightUnit = R.string.ui_watts,
                    rightSecondaryReadings = externalPowerReadings,
                    modifier = Modifier.weight(1f),
                )
                HorizontalDivider(color = Color.Black, thickness = 1.5.dp)
                EInkRideMetricRow(
                    R.string.eink_cadence_label, cadence,
                    R.string.eink_heart_rate_label, heartRate,
                    leftUnit = R.string.eink_unit_rpm,
                    rightUnit = R.string.eink_unit_bpm,
                    modifier = Modifier.weight(1f),
                )
                HorizontalDivider(color = Color.Black, thickness = 1.5.dp)
                EInkRideMetricRow(
                    R.string.eink_distance_label, distance,
                    R.string.eink_speed_label, speed,
                    rightUnit = R.string.eink_unit_kmh,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        HorizontalDivider(color = Color.Black, thickness = 1.5.dp)
        if (structuredWorkout && definition != null) {
            EInkWorkoutCourseOverview(
                workout = workout,
                modifier = Modifier.fillMaxWidth().weight(0.30f),
            )
        } else {
            EInkFreeRideSummary(
                rideElapsed = rideElapsed,
                trainerConnected = trainerConnected,
                modifier = Modifier.fillMaxWidth().weight(0.30f),
            )
        }
    }

    if (controlsVisible) {
        if (structuredWorkout && definition != null) {
            EInkWorkoutControlsDialog(
                workout = workout,
                flipped = flipped,
                onFlipChanged = onFlipChanged,
                onTargetDispatchChanged = onTargetDispatchChanged,
                pauseWorkout = pauseWorkout,
                resumeWorkout = resumeWorkout,
                endWorkout = endWorkout,
                onDismiss = { onControlsVisibleChanged(false) },
            )
        } else {
            EInkRideControlsDialog(
                state = ride,
                ready = rideControlsReady,
                pause = pauseRide,
                resume = resumeRide,
                end = endRide,
                onDismiss = { onControlsVisibleChanged(false) },
            )
        }
    }
}

internal fun isStructuredWorkoutDisplay(phase: WorkoutPhase, hasDefinition: Boolean): Boolean =
    hasDefinition && phase in setOf(WorkoutPhase.ACTIVE, WorkoutPhase.PAUSED)

@Composable
private fun EInkRideMetricRow(
    leftLabel: Int,
    leftValue: String,
    rightLabel: Int,
    rightValue: String,
    modifier: Modifier = Modifier,
    leftUnit: Int? = null,
    rightUnit: Int? = null,
    leftTarget: Boolean = false,
    leftTime: Boolean = false,
    rightSecondaryReadings: List<Pair<Int, String>> = emptyList(),
) {
    Row(modifier.fillMaxWidth()) {
        EInkRideMetricCell(
            leftLabel,
            leftValue,
            leftUnit,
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
        EInkRideMetricCell(
            rightLabel,
            rightValue,
            rightUnit,
            if (leftTime) 27.sp else 32.sp,
            Modifier.weight(1f),
            rightSecondaryReadings,
        )
    }
}

@Composable
private fun EInkRideMetricCell(
    label: Int,
    value: String,
    unit: Int?,
    valueSize: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier,
    secondaryReadings: List<Pair<Int, String>> = emptyList(),
) {
    Column(
        modifier.fillMaxHeight().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(label),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (unit != null) {
                Spacer(Modifier.width(5.dp))
                Text(
                    stringResource(unit),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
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
                    stringResource(R.string.ui_watts),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(4.dp))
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
private fun EInkFreeRideSummary(
    rideElapsed: String,
    trainerConnected: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
        Row(
            Modifier.fillMaxWidth().weight(0.28f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.eink_ride_summary_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        Row(Modifier.fillMaxWidth().weight(0.72f)) {
            EInkRideMetricCell(
                R.string.eink_ride_elapsed_label,
                rideElapsed,
                null,
                24.sp,
                Modifier.weight(1f),
            )
            Box(
                Modifier.width(1.dp).fillMaxHeight()
                    .padding(vertical = 8.dp)
                    .background(Color.Black),
            )
            EInkRideMetricCell(
                R.string.role_trainer,
                stringResource(if (trainerConnected) R.string.ui_connected else R.string.ui_disconnected),
                null,
                21.sp,
                Modifier.weight(1f),
            )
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
    val powerProfile = remember(definition, workout.ftpSnapshot) {
        workoutPowerProfileBlocks(definition, workout.ftpSnapshot)
    }
    val maxCourseWatts = powerProfile?.maxOfOrNull { maxOf(it.startIntensity, it.endIntensity) }
        ?.let { ceil(it).toInt() }
    val powerAxis = maxCourseWatts?.let(::workoutPowerAxis)
    val elapsedTime = workoutTime(workout.elapsedMs)
    val totalTime = workoutTime(definition.totalDurationSeconds * 1_000L)
    Column(modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
        Row(
            Modifier.fillMaxWidth().weight(0.16f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.eink_course_overview),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        Row(
            Modifier.fillMaxWidth()
                .weight(0.72f)
                .padding(vertical = 3.dp)
                .background(Color.White)
                .border(1.5.dp, Color.Black)
                .padding(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WorkoutProfileBar(
                definition = definition,
                modifier = Modifier.weight(1f).fillMaxHeight().padding(vertical = 7.dp),
                activeStepIndex = activeIndex,
                activeStepFraction = stepFraction,
                profileBlocks = powerProfile,
                powerAxisMaxWatts = powerAxis?.maxWatts,
            )
            powerAxis?.let { axis ->
                BoxWithConstraints(Modifier.width(44.dp).fillMaxHeight()) {
                    val labelHeight = 14.dp
                    val labelRange = (maxHeight - labelHeight).coerceAtLeast(0.dp)
                    Canvas(Modifier.width(6.dp).fillMaxHeight()) {
                        val inset = labelHeight.toPx() / 2f
                        val top = inset
                        val bottom = (size.height - inset).coerceAtLeast(top)
                        val axisX = size.width / 2f
                        drawLine(Color.Black, Offset(axisX, top), Offset(axisX, bottom), 1.dp.toPx())
                        axis.tickWatts.asReversed().forEachIndexed { index, _ ->
                            val y = if (axis.tickWatts.size <= 1) top else
                                top + (bottom - top) * index / axis.tickWatts.lastIndex
                            drawLine(Color.Black, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                        }
                    }
                    axis.tickWatts.asReversed().forEachIndexed { index, watts ->
                        val y = if (axis.tickWatts.size <= 1) 0.dp else
                            labelRange * index / axis.tickWatts.lastIndex
                        Text(
                            stringResource(R.string.power_value, watts),
                            modifier = Modifier.offset(x = 6.dp, y = y)
                                .width(38.dp)
                                .height(labelHeight),
                            color = Color.Black,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
        }
        Text(
            stringResource(R.string.eink_course_time_summary, elapsedTime, totalTime),
            modifier = Modifier.fillMaxWidth().weight(0.12f),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Start,
        )
    }
}

internal data class WorkoutPowerAxis(val maxWatts: Int, val tickWatts: List<Int>)

internal fun workoutPowerAxis(maxCourseWatts: Int): WorkoutPowerAxis? {
    if (maxCourseWatts <= 0) return null
    val minimumStep = ceil(maxCourseWatts / 4f).toInt().coerceAtLeast(1)
    val stepWatts = ((minimumStep + 49) / 50 * 50).coerceAtLeast(50)
    val axisMax = ((maxCourseWatts + stepWatts - 1) / stepWatts) * stepWatts
    return WorkoutPowerAxis(axisMax, (0..axisMax step stepWatts).toList())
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
                    InkActionButton(
                        onClick = {
                            if (workout.phase == WorkoutPhase.PAUSED) resumeWorkout() else pauseWorkout()
                        },
                        filled = false,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(if (workout.phase == WorkoutPhase.PAUSED) R.string.workout_resume else R.string.workout_pause))
                    }
                    InkActionButton(
                        onClick = { confirmingEnd = true },
                        filled = false,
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
