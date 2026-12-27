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
