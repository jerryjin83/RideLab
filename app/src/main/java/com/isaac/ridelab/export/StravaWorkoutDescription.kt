package com.isaac.ridelab.export

import android.content.Context
import com.isaac.ridelab.R
import com.isaac.ridelab.ble.fec.ThinkRiderX2MaxProfile
import com.isaac.ridelab.ble.fec.TrainerErgProfile
import com.isaac.ridelab.ui.screen.stepName
import com.isaac.ridelab.ui.screen.workoutName
import com.isaac.ridelab.workout.WorkoutDefinition
import com.isaac.ridelab.workout.WorkoutStepType
import com.isaac.ridelab.workout.WorkoutTarget
import com.isaac.ridelab.workout.workoutWatts
import java.util.Locale
import kotlin.math.roundToInt

/** Localizable templates for the text-only course summary sent with Strava uploads. */
internal data class StravaWorkoutLabels(
    val header: String,
    val total: String,
    val step: String,
    val ftpTarget: String,
    val wattsTarget: String,
    val rampTarget: String,
    val ftpTargetOnly: String,
    val rampTargetOnly: String,
    val freeRide: String,
    val rampAfterPercent: String,
    val rampAfterFixed: String,
    val truncated: String,
)

/**
 * Builds the Strava activity description for a structured workout. The snapshot is
 * persisted when the course starts, because Strava upload happens later from history.
 * Targets use the same X2 profile that WorkoutController uses for its actual targets.
 */
object StravaWorkoutDescription {
    const val MAX_CHARS = 1000
    private const val RAMP_START_PERCENT = 100
    private const val RAMP_INCREMENT_PERCENT = 6

    fun fromContext(
        context: Context,
        definition: WorkoutDefinition,
        ftpSnapshot: Int?,
        profile: TrainerErgProfile = ThinkRiderX2MaxProfile,
    ): String {
        val name = courseName(context, definition)
        val labels = StravaWorkoutLabels(
            header = context.getString(R.string.strava_workout_header),
            total = context.getString(R.string.strava_workout_total),
            step = context.getString(R.string.strava_workout_step),
            ftpTarget = context.getString(R.string.strava_workout_target_ftp),
            wattsTarget = context.getString(R.string.strava_workout_target_watts),
            rampTarget = context.getString(R.string.strava_workout_target_ramp),
            ftpTargetOnly = context.getString(R.string.strava_workout_target_percent),
            rampTargetOnly = context.getString(R.string.strava_workout_target_ramp_percent),
            freeRide = context.getString(R.string.workout_free_ride),
            rampAfterPercent = context.getString(R.string.strava_workout_ramp_after_percent),
            rampAfterFixed = context.getString(R.string.strava_workout_ramp_after_fixed),
            truncated = context.getString(R.string.strava_workout_truncated),
        )
        return format(name, definition, ftpSnapshot, profile, labels,
            stepTypeLabel = { context.getString(stepName(it)) })
    }

    /** Localized course name shared by the Strava description and the history snapshot. */
    fun courseName(context: Context, definition: WorkoutDefinition): String =
        definition.customName?.trim()?.takeIf { it.isNotEmpty() }
            ?: definition.id?.let { context.getString(workoutName(it)) }
            ?: context.getString(R.string.workout_library)

    /** Pure formatter kept separate from Android resources for JVM regression tests. */
    internal fun format(
        courseName: String,
        definition: WorkoutDefinition,
        ftpSnapshot: Int?,
        profile: TrainerErgProfile,
        labels: StravaWorkoutLabels,
        stepTypeLabel: (WorkoutStepType) -> String,
        maxChars: Int = MAX_CHARS,
    ): String {
        val lines = ArrayList<String>()
        lines += labels.header.format(Locale.ROOT, courseName)
        if (!definition.rampTest) {
            lines += labels.total.format(Locale.ROOT, duration(definition.totalDurationSeconds))
        }
        definition.steps.forEachIndexed { index, step ->
            lines += labels.step.format(
                Locale.ROOT,
                index + 1,
                stepTypeLabel(step.type),
                duration(step.durationSeconds),
                targetText(step.target, ftpSnapshot, profile, labels),
            )
        }
        if (definition.rampTest) {
            lines += definition.fixedRamp?.let { ramp ->
                labels.rampAfterFixed.format(Locale.ROOT, ramp.startWatts, ramp.incrementWatts)
            } ?: labels.rampAfterPercent.format(
                Locale.ROOT, RAMP_START_PERCENT, RAMP_INCREMENT_PERCENT
            )
        }
        val joined = lines.joinToString("\n")
        if (joined.length <= maxChars) return joined
        val suffix = "\n" + labels.truncated
        val available = (maxChars - suffix.length).coerceAtLeast(1)
        val cut = joined.lastIndexOf('\n', available).takeIf { it > 0 } ?: available
        return joined.substring(0, cut) + suffix
    }

    private fun targetText(
        target: WorkoutTarget,
        ftp: Int?,
        profile: TrainerErgProfile,
        labels: StravaWorkoutLabels,
    ): String = when (target) {
        is WorkoutTarget.FtpPercent -> {
            val pct = (target.fraction * 100).roundToInt()
            val watts = ftp?.takeIf { it > 0 }?.let { workoutWatts(target, it, profile) }
            if (watts != null) labels.ftpTarget.format(Locale.ROOT, watts, pct)
            else labels.ftpTargetOnly.format(Locale.ROOT, pct)
        }
        is WorkoutTarget.AbsolutePower -> {
            val watts = workoutWatts(target, ftp, profile)
            if (watts != null) labels.wattsTarget.format(Locale.ROOT, watts)
            else labels.wattsTarget.format(Locale.ROOT, target.watts)
        }
        is WorkoutTarget.Ramp -> {
            val startPct = (target.startFraction * 100).roundToInt()
            val endPct = (target.endFraction * 100).roundToInt()
            val start = ftp?.takeIf { it > 0 }?.let { workoutWatts(target, it, profile, 0.0) }
            val end = ftp?.takeIf { it > 0 }?.let { workoutWatts(target, it, profile, 1.0) }
            if (start != null && end != null) labels.rampTarget.format(Locale.ROOT, start, end, startPct, endPct)
            else labels.rampTargetOnly.format(Locale.ROOT, startPct, endPct)
        }
        WorkoutTarget.FreeRide -> labels.freeRide
    }

    private fun duration(seconds: Int): String {
        val total = seconds.coerceAtLeast(0)
        val hours = total / 3600
        val minutes = total / 60 % 60
        val secs = total % 60
        return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, secs)
        else String.format(Locale.ROOT, "%02d:%02d", minutes, secs)
    }
}
