package com.ourspace.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.ourspace.app.App
import com.ourspace.app.MainActivity
import com.ourspace.app.R
import com.ourspace.app.data.ConnState
import com.ourspace.app.data.LocalStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 情侣专属桌面小组件（真·系统 AppWidget）。
 * 版式照 组件.jpg 的原始设计：顶部「我 / Together / TA」、中间大天数「在一起 ♡」、
 * 左右两颗星球角色（自绘像素画）、底部三栏信息（我的城市天气 / 距离见面 / TA 城市天气）。
 * 小 / 中 / 大三种尺寸自动切换布局；数据全部是真实同步来的，拿不到就留空，不编假数据。
 */
class OurSpaceWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id -> updateWidget(context, appWidgetManager, id) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: android.os.Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateWidget(context, appWidgetManager, appWidgetId)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH -> updateAll(context)
            ACTION_TOUCH -> {
                val kind = intent.getStringExtra(EXTRA_KIND) ?: TouchKinds.HEART
                val pending = goAsync()
                val repo = (context.applicationContext as? App)?.repoOrNull()
                if (repo == null) {
                    pending.finish()
                    return
                }
                repo.scope.launch {
                    try {
                        var waited = 0
                        while (repo.connState.value != ConnState.ONLINE && waited < 8000) {
                            delay(300)
                            waited += 300
                        }
                        repo.sendTouch(kind)
                        if (repo.connState.value == ConnState.ONLINE) repo.toasts.tryEmit("已${TouchKinds.label(kind)} 💗")
                        delay(500)
                        updateAll(context)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.ourspace.app.WIDGET_REFRESH"
        const val ACTION_TOUCH = "com.ourspace.app.WIDGET_TOUCH"
        const val EXTRA_KIND = "kind"

        fun updateAll(context: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(context) ?: return
                val ids = mgr.getAppWidgetIds(ComponentName(context, OurSpaceWidgetProvider::class.java))
                ids.forEach { id -> updateWidget(context, mgr, id) }
                LocalStore(context).widgetLastRefreshAt = System.currentTimeMillis()
            } catch (_: Exception) {
            }
        }

        private fun updateWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            try {
                val store = LocalStore(context)
                val s = WidgetData.snapshot(context)
                val layout = when (WidgetData.sizeOf(context, mgr, widgetId)) {
                    "large" -> R.layout.widget_large
                    "medium" -> R.layout.widget_ourspace
                    else -> R.layout.widget_small
                }
                val v = RemoteViews(context.packageName, layout)

                val daysText = s.daysTogether?.toString() ?: "♡"
                v.setTextViewText(R.id.widget_days, daysText)

                val meetText = when (val d = s.nextMeetDays) {
                    null -> "--"
                    else -> "$d 天"
                }
                val myCol = listOf(s.meCity.ifBlank { "我的城市" }, s.myTemp).filter { it.isNotBlank() }.joinToString(" ")
                val taCol = listOf(s.taCity.ifBlank { s.taName }, s.taTemp).filter { it.isNotBlank() }.joinToString(" ")

                // 大尺寸（4x4）
                runCatching {
                    v.setTextViewText(R.id.w_me_pill, "我 · " + s.meName)
                    v.setTextViewText(R.id.w_ta_pill, s.taName + " · TA")
                    v.setTextViewText(R.id.widget_together, "Together")
                    v.setTextViewText(R.id.w_together_sub, "在一起 ♡")
                    v.setTextViewText(R.id.w_me_city, s.meCity.ifBlank { "我的城市" })
                    v.setTextViewText(R.id.w_me_weather, s.myTemp)
                    v.setTextViewText(R.id.w_me_desc, s.myDesc)
                    v.setTextViewText(R.id.w_meet_label, "距离见面")
                    v.setTextViewText(R.id.w_meet, meetText)
                    v.setTextViewText(R.id.w_mid_sub, if (s.distanceText.isNotBlank()) s.distanceText else "")
                    v.setTextViewText(R.id.w_ta_city, s.taCity.ifBlank { s.taName })
                    v.setTextViewText(R.id.w_ta_weather, s.taTemp)
                    v.setTextViewText(R.id.w_ta_desc, s.taDesc)
                }
                // 中尺寸（4x2）
                runCatching {
                    v.setTextViewText(R.id.w_me_pill, s.meName)
                    v.setTextViewText(R.id.w_ta_pill, s.taName)
                    v.setTextViewText(R.id.widget_together, "Together")
                    v.setTextViewText(
                        R.id.w_summary,
                        listOf(s.meetLabel, s.distanceText).filter { it.isNotBlank() }.joinToString(" · ")
                    )
                    v.setTextViewText(R.id.w_me_col, myCol)
                    v.setTextViewText(R.id.w_meet, meetText)
                    v.setTextViewText(R.id.w_ta_col, taCol)
                }
                // 小尺寸（2x2）
                runCatching {
                    v.setTextViewText(R.id.w_summary, s.meetLabel.ifBlank { "在一起 ♡" })
                }

                // 点整块 → 打开 App
                val open = PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                v.setOnClickPendingIntent(R.id.widget_root, open)
                // 三个信息栏各自是一个轻互动 / 回到 App（互不遮挡）
                bindClick(context, v, R.id.col_me, ACTION_TOUCH, TouchKinds.HEADPAT)
                bindClick(context, v, R.id.col_mid, ACTION_TOUCH, TouchKinds.MISS)
                bindClick(context, v, R.id.col_ta, ACTION_TOUCH, TouchKinds.HUG)
                bindClick(context, v, R.id.w_me_col, ACTION_TOUCH, TouchKinds.HEADPAT)
                bindClick(context, v, R.id.w_meet, ACTION_TOUCH, TouchKinds.MISS)
                bindClick(context, v, R.id.w_ta_col, ACTION_TOUCH, TouchKinds.HUG)
                mgr.updateAppWidget(widgetId, v)
            } catch (_: Exception) {
            }
        }

        private fun bindClick(context: Context, v: RemoteViews, viewId: Int, action: String, kind: String) {
            try {
                val intent = Intent(context, OurSpaceWidgetProvider::class.java)
                    .setAction(action)
                    .putExtra(EXTRA_KIND, kind)
                val pi = PendingIntent.getBroadcast(
                    context, 7000 + viewId + (kind.hashCode() and 0x3F), intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                v.setOnClickPendingIntent(viewId, pi)
            } catch (_: Exception) {
            }
        }
    }
}
