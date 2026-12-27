package com.isaac.ridelab.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.isaac.ridelab.data.model.SimulatedRoute
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Small RemoteViews-safe bitmaps for simulated-route widgets.
 * Map = a north-up route polyline in a fitted aspect-preserving viewport;
 * elevation = a distance-aligned profile with the current distance marker.
 */
object RouteWidgetChart {
    private const val WIDTH = 420
    private const val HEIGHT = 176
    private const val ACCENT = 0xFF35D0BA.toInt()
    private const val TEXT = 0xFFF1F5F7.toInt()

    fun renderMap(route: SimulatedRoute, distanceMeters: Double?): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawBackground(canvas)
        val points = route.points
        if (points.size < 2) return bitmap
        val meanLat = points.sumOf { it.lat } / points.size
        val cosLat = cos(Math.toRadians(meanLat)).coerceAtLeast(0.2)
        val minLng = points.minOf { it.lng } * cosLat
        val maxLng = points.maxOf { it.lng } * cosLat
        val minLat = points.minOf { it.lat }
        val maxLat = points.maxOf { it.lat }
        val rangeX = (maxLng - minLng).coerceAtLeast(1e-9)
        val rangeY = (maxLat - minLat).coerceAtLeast(1e-9)
        val pad = 18f
        val scale = min((WIDTH - 2 * pad) / rangeX, (HEIGHT - 2 * pad) / rangeY)
        val usedW = (rangeX * scale).toFloat()
        val usedH = (rangeY * scale).toFloat()
        val offsetX = ((WIDTH - usedW) / 2f).toFloat()
        val offsetY = ((HEIGHT - usedH) / 2f).toFloat()
        fun px(lng: Double) = (offsetX + ((lng * cosLat - minLng) * scale)).toFloat()
        fun py(lat: Double) = (offsetY + ((maxLat - lat) * scale)).toFloat()

        val path = Path()
        points.forEachIndexed { index, point ->
            if (index == 0) path.moveTo(px(point.lng), py(point.lat))
            else path.lineTo(px(point.lng), py(point.lat))
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 12f
        paint.color = 0xC0091017.toInt()
        canvas.drawPath(path, paint)
        paint.strokeWidth = 5f
        paint.color = ACCENT
        canvas.drawPath(path, paint)

        // Start/finish are subtle anchors; the current position is the strong marker.
        paint.style = Paint.Style.FILL
        paint.color = 0xAA8F9BA8.toInt()
        canvas.drawCircle(px(points.first().lng), py(points.first().lat), 5f, paint)
        paint.color = 0xCCF1F5F7.toInt()
        canvas.drawCircle(px(points.last().lng), py(points.last().lat), 5f, paint)

        val current = route.positionAt(distanceMeters ?: 0.0) ?: return bitmap
        val cx = px(current.lng)
        val cy = py(current.lat)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF0A1017.toInt()
        canvas.drawCircle(cx, cy, 15f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        paint.color = ACCENT
        canvas.drawCircle(cx, cy, 12f, paint)
        paint.style = Paint.Style.FILL
        paint.color = TEXT
        canvas.drawCircle(cx, cy, 6f, paint)
        return bitmap
    }

    fun renderElevation(route: SimulatedRoute, distanceMeters: Double?): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawBackground(canvas)
        val total = route.totalDistanceMeters.coerceAtLeast(1.0)
        val elevationPoints = route.points.mapNotNull { point ->
            point.elevationM?.takeIf { it.isFinite() }?.let { point.distanceMeters to it }
        }
        if (elevationPoints.size < 2) return bitmap
        val minElevation = elevationPoints.minOf { it.second }
        val maxElevation = elevationPoints.maxOf { it.second }
        val range = (maxElevation - minElevation).coerceAtLeast(10.0)
        val padX = 12f
        val top = HEIGHT * 0.20f
        val bottom = HEIGHT * 0.86f
        val usableH = bottom - top
        fun x(distance: Double) = (padX + (distance.coerceIn(0.0, total) / total * (WIDTH - 2 * padX))).toFloat()
        fun y(elevation: Double) = (bottom - ((elevation - minElevation) / range * usableH)).toFloat()

        val line = Path()
        elevationPoints.forEachIndexed { index, (distance, elevation) ->
            if (index == 0) line.moveTo(x(distance), y(elevation))
            else line.lineTo(x(distance), y(elevation))
        }
        val area = Path(line).apply {
            lineTo(x(elevationPoints.last().first), bottom)
            lineTo(x(elevationPoints.first().first), bottom)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.FILL
        paint.color = 0x3335D0BA
        canvas.drawPath(area, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 5f
        paint.color = ACCENT
        canvas.drawPath(line, paint)

        val currentDistance = (distanceMeters ?: 0.0).coerceIn(0.0, total)
        val current = route.positionAt(currentDistance)
        if (current?.elevationM != null) {
            val cx = x(currentDistance)
            val cy = y(current.elevationM)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f
            paint.color = 0xDDF1F5F7.toInt()
            canvas.drawLine(cx, top - 6f, cx, bottom + 4f, paint)
            paint.style = Paint.Style.FILL
            paint.color = 0xFF0A1017.toInt()
            canvas.drawCircle(cx, cy, 13f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 5f
            paint.color = TEXT
            canvas.drawCircle(cx, cy, 10f, paint)
        }
        return bitmap
    }

    private fun drawBackground(canvas: Canvas) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF0B131B.toInt()
        canvas.drawRoundRect(RectF(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat()), 18f, 18f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = 0xFF22303C.toInt()
        canvas.drawRoundRect(RectF(1.5f, 1.5f, WIDTH - 1.5f, HEIGHT - 1.5f), 17f, 17f, paint)
    }
}
