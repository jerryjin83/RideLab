package com.isaac.ridelab.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.isaac.ridelab.MainActivity
import com.isaac.ridelab.R
import com.isaac.ridelab.data.model.LiveRideData
import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.locale.AppLocale
import com.isaac.ridelab.service.RidePhase
import com.isaac.ridelab.service.RideState
import com.isaac.ridelab.workout.WorkoutDefinition
import com.isaac.ridelab.workout.WorkoutId
import com.isaac.ridelab.workout.WorkoutPhase
import com.isaac.ridelab.workout.WorkoutState
import com.isaac.ridelab.workout.WorkoutStepType
import com.isaac.ridelab.workout.WorkoutTarget
import java.util.Locale

/** Immutable snapshot pushed by the ride service. Process-local: a killed ride never
 * leaves a persistent "active" flag behind for a newly created process to misread. */
data class RideWidgetSnapshot(
    val ride: RideState,
    val powerWatts: Int?,
    val heartRateBpm: Int?,
    val cadenceRpm: Double?,
    val workout: WorkoutState?,
    val route: SimulatedRoute? = null,
)

object RideWidgetUpdater {
    @Volatile private var snapshot: RideWidgetSnapshot? = null
    @Volatile private var lastPublishedAt = 0L
    private data class ChartKey(val definition: WorkoutDefinition, val stepIndex: Int?, val fractionThousandths: Int)
    private var chartKey: ChartKey? = null
    private var chartBitmap: Bitmap? = null
    private data class RouteChartKey(val route: SimulatedRoute, val distanceBucket: Int)
    private var routeChartKey: RouteChartKey? = null
    private var routeMapBitmap: Bitmap? = null
    private var routeElevationBitmap: Bitmap? = null

    fun publish(
        context: Context,
        ride: RideState,
        live: LiveRideData,
        workout: WorkoutState? = null,
        route: SimulatedRoute? = null,
        force: Boolean = false,
    ) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastPublishedAt < 500L) return
        lastPublishedAt = now
        snapshot = RideWidgetSnapshot(ride, live.trainerPowerWatts, live.heartRateBpm,
            live.cadenceRpm, workout, route)
        updateAll(context.applicationContext)
    }

    fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, RideLabWidgetProvider::class.java))
        if (ids.isEmpty()) return
        for (id in ids) updateWidget(context, manager, id)
    }

    internal fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
        manager.updateAppWidget(widgetId, views(context, snapshot))
    }

    /** Used by AppWidgetProvider callbacks (widget added / launcher refresh). */
    internal fun views(context: Context, state: RideWidgetSnapshot?): RemoteViews {
        val localized = AppLocale.activityContext(context)
        val ride = state?.ride
        val phase = ride?.phase ?: RidePhase.IDLE
        val ongoing = phase == RidePhase.ACTIVE || phase == RidePhase.PAUSED
        val workout = state?.workout?.takeIf {
            ongoing && it.definition != null &&
                it.phase in setOf(WorkoutPhase.PREPARING, WorkoutPhase.ACTIVE, WorkoutPhase.PAUSED)
        }
        if (workout != null) return workoutViews(localized, state, phase, workout)
        val route = state?.route?.takeIf { ongoing && it.points.size >= 2 }
        if (route != null) return routeViews(localized, state, phase, route)
        val views = RemoteViews(localized.packageName, R.layout.widget_ridelab)
        val now = SystemClock.elapsedRealtime()

        views.setTextViewText(R.id.widget_status, localized.getString(when (phase) {
            RidePhase.ACTIVE -> R.string.widget_status_active
            RidePhase.PAUSED -> R.string.widget_status_paused
            else -> R.string.widget_status_idle
        }))
        if (ongoing && ride != null) {
            views.setTextViewText(R.id.widget_primary, state.powerWatts?.takeIf { it >= 0 }?.let {
                localized.getString(R.string.widget_power, it)
            } ?: localized.getString(R.string.widget_no_power))
            val metrics = buildList {
                ride.virtualSpeedKph?.let { add(localized.getString(R.string.widget_speed, it)) }
                ride.virtualDistanceMeters?.let {
                    add(localized.getString(R.string.widget_distance, it / 1000.0))
                }
            }.joinToString(" · ")
            views.setTextViewText(R.id.widget_secondary,
                metrics.ifEmpty { localized.getString(R.string.widget_waiting) })
            views.setTextViewText(R.id.widget_elapsed, formatElapsed(ride.elapsedMs(now)))
            views.setViewVisibility(R.id.widget_elapsed, View.VISIBLE)
        } else {
            views.setTextViewText(R.id.widget_primary, localized.getString(R.string.widget_primary_idle))
            views.setTextViewText(R.id.widget_secondary, localized.getString(R.string.widget_secondary_idle))
            views.setViewVisibility(R.id.widget_elapsed, View.GONE)
        }
        views.setOnClickPendingIntent(R.id.widget_root, openPendingIntent(context))
        return views
    }

    private fun workoutViews(localized: Context, state: RideWidgetSnapshot,
                            phase: RidePhase, workout: WorkoutState): RemoteViews {
        val views = RemoteViews(localized.packageName, R.layout.widget_ridelab_workout)
        val definition = workout.definition ?: return views
        views.setTextViewText(R.id.widget_workout_title, workoutTitle(localized, definition))
        views.setTextViewText(R.id.widget_workout_status, localized.getString(
            if (phase == RidePhase.PAUSED) R.string.widget_status_paused else R.string.widget_status_active))
        val step = workout.step
        val stepFraction = step?.let { current ->
            (workout.stepElapsedMs.toFloat() / (current.durationSeconds * 1000f)).coerceIn(0f, 1f)
        } ?: 0f
        views.setImageViewBitmap(R.id.widget_workout_chart,
            chartFor(definition, step?.let { workout.stepIndex }, stepFraction))
        views.setTextViewText(R.id.widget_workout_step, workoutStepText(localized, workout))
        setMetricValues(views, localized, state, R.id.widget_workout_power,
            R.id.widget_workout_hr, R.id.widget_workout_cadence)
        views.setOnClickPendingIntent(R.id.widget_workout_root, openPendingIntent(localized))
        return views
    }

    /** Simulated-route card: route map + elevation profile with a live position marker,
     * then the same compact power / heart-rate / cadence row as a workout card. */
    private fun routeViews(localized: Context, state: RideWidgetSnapshot,
                           phase: RidePhase, route: SimulatedRoute): RemoteViews {
        val views = RemoteViews(localized.packageName, R.layout.widget_ridelab_route)
        views.setTextViewText(R.id.widget_route_title, route.summary.name)
        views.setTextViewText(R.id.widget_route_status, localized.getString(
            if (phase == RidePhase.PAUSED) R.string.widget_status_paused else R.string.widget_status_active))
        val distance = state.ride.virtualDistanceMeters ?: 0.0
        val chartDistance = ((distance.coerceAtLeast(0.0) / 25.0).toInt() * 25.0).toFloat()
        val key = RouteChartKey(route, (chartDistance / 25.0).toInt())
        var map = routeMapBitmap
        var elevation = routeElevationBitmap
        if (key != routeChartKey || map == null || elevation == null) {
            map = RouteWidgetChart.renderMap(route, chartDistance.toDouble())
            elevation = RouteWidgetChart.renderElevation(route, chartDistance.toDouble())
            routeChartKey = key
            routeMapBitmap = map
            routeElevationBitmap = elevation
        }
        views.setImageViewBitmap(R.id.widget_route_map, map)
        views.setImageViewBitmap(R.id.widget_route_elevation, elevation)
        setMetricValues(views, localized, state, R.id.widget_route_power,
            R.id.widget_route_hr, R.id.widget_route_cadence)
        views.setOnClickPendingIntent(R.id.widget_route_root, openPendingIntent(localized))
        return views
    }

    private fun setMetricValues(views: RemoteViews, localized: Context, state: RideWidgetSnapshot,
                                powerId: Int, heartRateId: Int, cadenceId: Int) {
        views.setTextViewText(powerId, state.powerWatts?.takeIf { it >= 0 }?.let {
            localized.getString(R.string.widget_power, it)
        } ?: "--")
        views.setTextViewText(heartRateId, state.heartRateBpm?.takeIf { it >= 0 }?.let {
            localized.getString(R.string.widget_heart_rate, it)
        } ?: "--")
        views.setTextViewText(cadenceId, state.cadenceRpm?.takeIf { it.isFinite() && it >= 0.0 }?.let {
            localized.getString(R.string.widget_cadence, it)
        } ?: "--")
    }

    private fun chartFor(definition: WorkoutDefinition, stepIndex: Int?, fraction: Float): Bitmap {
        val key = ChartKey(definition, stepIndex, (fraction * 1000f).toInt())
        if (key == chartKey) chartBitmap?.let { return it }
        val rendered = WorkoutWidgetChart.render(definition, stepIndex, fraction)
        chartKey = key
        chartBitmap = rendered
        return rendered
    }

    private fun workoutTitle(localized: Context, definition: WorkoutDefinition): String =
        definition.customName?.takeIf { it.isNotBlank() } ?: definition.id?.let {
            localized.getString(when (it) {
                WorkoutId.RECOVERY_30 -> R.string.workout_recovery
                WorkoutId.ENDURANCE_45 -> R.string.workout_endurance
                WorkoutId.SWEET_SPOT -> R.string.workout_sweet_spot
                WorkoutId.FTP_RAMP -> R.string.workout_ftp_ramp
                WorkoutId.INITIAL_FTP_RAMP -> R.string.workout_initial_ftp
            })
        } ?: localized.getString(R.string.workout_library)

    private fun workoutStepText(localized: Context, workout: WorkoutState): String {
        val step = workout.step ?: return localized.getString(R.string.workout_library)
        val parts = ArrayList<String>(5)
        parts.add(localized.getString(when (step.type) {
            WorkoutStepType.WARMUP -> R.string.workout_warmup
            WorkoutStepType.WORK -> R.string.workout_work
            WorkoutStepType.RECOVERY -> R.string.workout_recovery_step
            WorkoutStepType.COOLDOWN -> R.string.workout_cooldown
            WorkoutStepType.RAMP -> R.string.workout_ramp_step
            WorkoutStepType.FREE_RIDE -> R.string.workout_free_ride
        }))
        if (step.target !is WorkoutTarget.FreeRide) {
            workout.targetWatts?.let { parts.add(localized.getString(R.string.widget_workout_target, it)) }
            step.targetCadence?.let { parts.add(localized.getString(R.string.widget_workout_cadence_target, it)) }
        }
        parts.add(localized.getString(R.string.widget_workout_remaining, formatElapsed(workout.remainingMs)))
        return parts.joinToString(" · ")
    }

    private fun openPendingIntent(context: Context) = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    internal fun formatElapsed(millis: Long): String {
        val totalSeconds = (millis.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
    }
}
