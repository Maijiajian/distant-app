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
 * 情侣专属桌面小组件：小 / 中 / 大三种尺寸，数据全部来自真实同步状态；
 * 拿不到的（比如没授权位置、对方没上报电量）就留空，不编假数据。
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
                        // 等同步连接就绪再发（最多 8 秒），发完顺手刷新桌面
                        var waited = 0
                        while (repo.connState.value != ConnState.ONLINE && waited < 8000) {
                            delay(300)
                            waited += 300
                        }
                        repo.sendTouch(kind)
                        if (repo.connState.value == ConnState.ONLINE) repo.toasts.tryEmit("已${TouchKinds.label(kind)} 💗")
                        delay(600)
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

        private fun emojiOf(key: String): String = when (key) {
            "bunny" -> "🐰"
            "cat" -> "🐱"
            "bear" -> "🐻"
            "chick" -> "🐤"
            "frog" -> "🐸"
            "fox" -> "🦊"
            else -> "💗"
        }

        private fun updateWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            try {
                val store = LocalStore(context)
                val s = WidgetData.snapshot(context)
                val size = WidgetData.sizeOf(context, mgr, widgetId)
                val layout = when (size) {
                    "large" -> R.layout.widget_large
                    "medium" -> R.layout.widget_ourspace
                    else -> R.layout.widget_small
                }
                val v = RemoteViews(context.packageName, layout)
                val hour = WidgetData.hourNow()
                val taAvatar = store.widgetPartnerAvatar.ifBlank { s.taAvatar }

                v.setTextViewText(R.id.widget_days, s.daysTogether?.let { "在一起 $it 天" } ?: "OurSpace 💗")
                v.setTextViewText(R.id.w_me_avatar, emojiOf(s.meAvatar) + WidgetData.avatarMood(s.meBattery, s.meCharging, hour))
                v.setTextViewText(R.id.w_ta_avatar, emojiOf(taAvatar) + WidgetData.avatarMood(s.taBattery, s.taCharging, hour))

                val meet = WidgetData.countdownText(s.nextMeetDays)
                val place = listOf(s.meCity, s.taCity).filter { it.isNotBlank() }.joinToString(" ↔ ")
                val dist = if (store.widgetShowDistance) s.distanceText else ""
                val line = listOf(place, dist).filter { it.isNotBlank() }.joinToString(" · ")
                val weather = if (store.widgetShowWeather && s.weatherTemp.isNotBlank()) s.weatherEmoji + " " + s.weatherTemp else ""
                val batteryLine = if (store.widgetShowBattery) {
                    "我 " + WidgetData.batteryText(s.meBattery, s.meCharging) + "    TA " + WidgetData.batteryText(s.taBattery, s.taCharging)
                } else ""
                val touch = if (store.widgetShowTouch && s.lastTouch.isNotBlank()) "💞 " + s.lastTouch else ""

                if (layout == R.layout.widget_small) {
                    v.setTextViewText(
                        R.id.widget_sub,
                        listOf(meet, line, weather).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "点一下进来看看 💗" }
                    )
                }
                runCatching { v.setTextViewText(R.id.w_me_name, s.meName) }
                runCatching { v.setTextViewText(R.id.w_ta_name, s.taName) }
                runCatching { v.setTextViewText(R.id.w_meet, meet) }
                runCatching { v.setTextViewText(R.id.w_line, listOf(line, weather).filter { it.isNotBlank() }.joinToString(" · ")) }
                runCatching { v.setTextViewText(R.id.widget_title, s.spaceName) }
                runCatching { v.setTextViewText(R.id.widget_clock, WidgetData.clockText()) }
                runCatching { v.setTextViewText(R.id.widget_weather, weather) }
                runCatching { v.setTextViewText(R.id.w_battery, batteryLine) }
                runCatching { v.setTextViewText(R.id.w_touch, touch.ifBlank { "💞 轻触下面按钮互动一下" }) }
                // 点整块进 App
                val open = PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                v.setOnClickPendingIntent(R.id.widget_root, open)
                // 大尺寸上的轻互动按钮 + 刷新
                bindTouch(context, v, R.id.btn_headpat, TouchKinds.HEADPAT)
                bindTouch(context, v, R.id.btn_heart, TouchKinds.HEART)
                bindTouch(context, v, R.id.btn_hug, TouchKinds.HUG)
                bindTouch(context, v, R.id.btn_miss, TouchKinds.MISS)
                runCatching {
                    v.setOnClickPendingIntent(
                        R.id.btn_refresh,
                        PendingIntent.getBroadcast(
                            context, 9000, Intent(context, OurSpaceWidgetProvider::class.java).setAction(ACTION_REFRESH),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                    )
                }
                mgr.updateAppWidget(widgetId, v)
            } catch (_: Exception) {
            }
        }

        private fun bindTouch(context: Context, v: RemoteViews, viewId: Int, kind: String) {
            try {
                val intent = Intent(context, OurSpaceWidgetProvider::class.java).setAction(ACTION_TOUCH).putExtra(EXTRA_KIND, kind)
                val pi = PendingIntent.getBroadcast(
                    context, 8000 + (kind.hashCode() and 0xFF), intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                v.setOnClickPendingIntent(viewId, pi)
            } catch (_: Exception) {
            }
        }
    }
}
