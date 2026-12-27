package com.isaac.ridelab.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context

/** Home-screen widget: read-only live ride card, tap anywhere to open RideLab. */
class RideLabWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val appContext = context.applicationContext
        for (id in appWidgetIds) RideWidgetUpdater.updateWidget(appContext, appWidgetManager, id)
    }

    override fun onEnabled(context: Context) {
        RideWidgetUpdater.updateAll(context.applicationContext)
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager,
                                           appWidgetId: Int, newOptions: android.os.Bundle) {
        RideWidgetUpdater.updateWidget(context.applicationContext, appWidgetManager, appWidgetId)
    }
}
