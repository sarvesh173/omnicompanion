package com.personal.omnicompanion.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.personal.omnicompanion.R
import com.personal.omnicompanion.core.PermissionRegistry
import com.personal.omnicompanion.ui.MainActivity

class OmniWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val (granted, total) = PermissionRegistry.grantedCount(context)
        val pi = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        for (id in appWidgetIds) {
            val rv = RemoteViews(context.packageName, R.layout.widget_omni)
            rv.setTextViewText(R.id.widget_title, "OmniCompanion")
            rv.setTextViewText(R.id.widget_blurb, "103 tools at your fingertips")
            rv.setTextViewText(R.id.widget_perms, "$granted/$total permissions granted")
            rv.setOnClickPendingIntent(R.id.widget_root, pi)
            appWidgetManager.updateAppWidget(id, rv)
        }
    }
}
