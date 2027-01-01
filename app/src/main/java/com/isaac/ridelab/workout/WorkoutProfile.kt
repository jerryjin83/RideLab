package com.isaac.ridelab.workout

/** One duration-weighted silhouette block in the structured-workout chart. */
data class WorkoutProfileBlock(
    val weight: Float,
    val startIntensity: Float,
    val endIntensity: Float,
)

/**
 * Shared geometry for the Compose profile chart and the home-screen widget bitmap.
 * Built-in relative targets and absolute watts are normalized the same way as the
 * historical workout preview; ramp tests append their five test stages.
 */
fun workoutProfileBlocks(definition: WorkoutDefinition): List<WorkoutProfileBlock> {
    val base = definition.steps.map { step ->
        val (s, e) = when (val t = step.target) {
            is WorkoutTarget.FtpPercent -> t.fraction to t.fraction
            is WorkoutTarget.Ramp -> t.startFraction to t.endFraction
            is WorkoutTarget.AbsolutePower -> {
                val v = (t.watts / 220.0).coerceIn(0.35, 1.15)
                v to v
            }
            WorkoutTarget.FreeRide -> 0.55 to 0.55
        }
        WorkoutProfileBlock(step.durationSeconds.toFloat(), s.toFloat(), e.toFloat())
    }.toMutableList()
    if (definition.rampTest) {
        listOf(0.75f, 0.90f, 1.05f, 1.20f, 1.35f).forEach { level ->
            base.add(WorkoutProfileBlock(90f, level, level))
        }
    }
    return base
}

/** Duration-weighted course profile in watts, when the FTP-dependent targets can be resolved. */
fun workoutPowerProfileBlocks(
    definition: WorkoutDefinition,
    ftpWatts: Int?,
): List<WorkoutProfileBlock>? {
    val ftp = ftpWatts?.takeIf { it > 0 }
    val base = definition.steps.map { step ->
        val (start, end) = when (val target = step.target) {
            is WorkoutTarget.FtpPercent -> {
                val value = ftp ?: return null
                value * target.fraction to value * target.fraction
            }
            is WorkoutTarget.Ramp -> {
                val value = ftp ?: return null
                value * target.startFraction to value * target.endFraction
            }
            is WorkoutTarget.AbsolutePower -> target.watts.toFloat() to target.watts.toFloat()
            WorkoutTarget.FreeRide -> {
                val value = ftp ?: return null
                value * 0.55f to value * 0.55f
            }
        }
        WorkoutProfileBlock(step.durationSeconds.toFloat(), start.toFloat(), end.toFloat())
    }.toMutableList()

    if (definition.rampTest) {
        repeat(5) { stage ->
            val watts = definition.fixedRamp?.let {
                it.startWatts + it.incrementWatts * stage
            } ?: (ftp ?: return null) * (1f + 0.06f * stage)
            base += WorkoutProfileBlock(90f, watts.toFloat(), watts.toFloat())
        }
    }
    return base
}
