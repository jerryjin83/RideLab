package com.isaac.ridelab.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.isaac.ridelab.workout.WorkoutDefinition
import com.isaac.ridelab.workout.workoutProfileBlocks
import kotlin.math.abs

/**
 * Small RemoteViews-compatible bitmap of the structured workout profile: bars are
 * height = target intensity and width = step duration, colored by power zone.
 * The active step stays bright, future steps dim, and a white cursor marks the
 * current position inside the active step.
 */
object WorkoutWidgetChart {
    private const val WIDTH = 640
    private const val HEIGHT = 96
    private val ZONE_COLORS = intArrayOf(
        0xFF8FA3B5.toInt(), 0xFF4FA3F7.toInt(), 0xFF3CC57A.toInt(), 0xFFF2C744.toInt(),
        0xFFF59244.toInt(), 0xFFF2545B.toInt(), 0xFFB37CF0.toInt(),
    )

    fun render(definition: WorkoutDefinition, activeStepIndex: Int?, activeStepFraction: Float): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val blocks = workoutProfileBlocks(definition)
        if (blocks.isEmpty()) return bitmap
        val totalWeight = blocks.sumOf { it.weight.toDouble() }.toFloat().coerceAtLeast(1f)
        val maxIntensity = maxOf(1.1f, blocks.maxOfOrNull { maxOf(it.startIntensity, it.endIntensity) } ?: 1.1f)
        val gap = if (blocks.size > 40) 1.5f else 4.5f
        val usable = (WIDTH - gap * (blocks.size - 1).coerceAtLeast(0)).coerceAtLeast(1f)
        val radius = 6f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF()
        var x = 0f
        var cursorX: Float? = null

        blocks.forEachIndexed { index, block ->
            val width = (block.weight / totalWeight * usable).coerceAtLeast(3f)
            val startHeight = (block.startIntensity / maxIntensity).coerceIn(0.2f, 1f) * HEIGHT
            val endHeight = (block.endIntensity / maxIntensity).coerceIn(0.2f, 1f) * HEIGHT
            val average = (block.startIntensity + block.endIntensity) / 2f
            val zone = when {
                average < 0.55f -> 0
                average < 0.75f -> 1
                average < 0.90f -> 2
                average < 1.05f -> 3
                average < 1.20f -> 4
                else -> 5
            }
            val alpha = when {
                activeStepIndex == null -> 0.86f
                index < activeStepIndex -> 0.95f
                index == activeStepIndex -> 1f
                else -> 0.35f
            }
            // Subtle track so the shape remains readable for short recovery steps.
            paint.color = Color.WHITE
            paint.alpha = 15
            rect.set(x, 0f, x + width, HEIGHT.toFloat())
            canvas.drawRoundRect(rect, radius, radius, paint)

            paint.color = ZONE_COLORS.getOrElse(zone) { ZONE_COLORS.last() }
            paint.alpha = (alpha * 255f).toInt()
            if (abs(startHeight - endHeight) < 1f) {
                rect.set(x, HEIGHT - startHeight, x + width, HEIGHT.toFloat())
                canvas.drawRoundRect(rect, radius, radius, paint)
            } else {
                val path = Path().apply {
                    moveTo(x, HEIGHT.toFloat())
                    lineTo(x, HEIGHT - startHeight)
                    lineTo(x + width, HEIGHT - endHeight)
                    lineTo(x + width, HEIGHT.toFloat())
                    close()
                }
                canvas.drawPath(path, paint)
            }
            if (activeStepIndex == index) {
                cursorX = x + width * activeStepFraction.coerceIn(0f, 1f)
            }
            x += width + gap
        }

        cursorX?.let { cx ->
            paint.alpha = 255
            paint.color = Color.rgb(241, 245, 247)
            paint.strokeWidth = 4f
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            canvas.drawLine(cx, 2f, cx, HEIGHT - 2f, paint)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(cx, 7f, 6f, paint)
        }
        return bitmap
    }
}
