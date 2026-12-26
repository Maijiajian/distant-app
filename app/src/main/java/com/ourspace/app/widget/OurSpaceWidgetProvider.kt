package com.ourspace.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.ourspace.app.MainActivity
import com.ourspace.app.R
import com.ourspace.app.core.Dates
import com.ourspace.app.data.LocalStore
import java.util.TimeZone

class OurSpaceWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id -> updateWidget(context, appWidgetManager, id) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) updateAll(context)
    }

    companion object {
        const val ACTION_REFRESH = "com.ourspace.app.WIDGET_REFRESH"

        fun updateAll(context: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(context) ?: return
                val ids = mgr.getAppWidgetIds(ComponentName(context, OurSpaceWidgetProvider::class.java))
                ids.forEach { id -> updateWidget(context, mgr, id) }
            } catch (_: Exception) {
            }
        }

        private fun updateWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            try {
                val store = LocalStore(context)
                val days = Dates.daysSince(store.togetherSince)?.coerceAtLeast(0)
                val myTz = TimeZone.getDefault().id
                val partnerTz = store.partnerTz
                val me = store.nickname.ifEmpty { "我" }
                val ta = store.partnerName.ifEmpty { "TA" }
                val v = RemoteViews(context.packageName, R.layout.widget_ourspace)
                v.setTextViewText(R.id.widget_title, store.spaceName.ifBlank { "OurSpace" })
                v.setTextViewText(
                    R.id.widget_days,
                    if (days != null) "我们已经在一起 ${days} 天 💗" else "OurSpace · 两个人的小空间 💗"
                )
                v.setTextViewText(
                    R.id.widget_clocks,
                    if (partnerTz.isNotEmpty()) "我 ${Dates.timeHMInZone(myTz)}  ·  $ta ${Dates.timeHMInZone(partnerTz)}"
                    else "$me ${Dates.timeHMInZone(myTz)}"
                )
                val pi = PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                v.setOnClickPendingIntent(R.id.widget_root, pi)
                mgr.updateAppWidget(widgetId, v)
            } catch (_: Exception) {
            }
        }
    }
}
