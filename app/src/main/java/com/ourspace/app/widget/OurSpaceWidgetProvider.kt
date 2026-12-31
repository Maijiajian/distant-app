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
import com.ourspace.app.ui.components.Stickers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 情侣专属桌面小组件（只有一个 4×4，版式照 组件.jpg）：
 * 顶部「我 · 昵称 / Together / TA · 昵称」，中间大天数 + 在一起，
 * 左右两个角色站在星球上，底部三栏（我的城市天气 / 距离见面 / TA 城市天气）。
 * 数据全靠同步，拿不到就留空，不编假数据。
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
        // 小米澎湃小部件曝光刷新走的是私有 action，super 不认，这里自己接
        if (intent.action == ACTION_MIUI_UPDATE) {
            updateAll(context)
            return
        }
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
        const val ACTION_MIUI_UPDATE = "miui.appwidget.action.APPWIDGET_UPDATE"

        fun component(context: Context): ComponentName = ComponentName(context, OurSpaceWidgetProvider::class.java)

        fun count(context: Context): Int = try {
            AppWidgetManager.getInstance(context)?.getAppWidgetIds(component(context))?.size ?: 0
        } catch (_: Throwable) {
            0
        }

        fun updateAll(context: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(context) ?: return
                mgr.getAppWidgetIds(component(context)).forEach { id -> updateWidget(context, mgr, id) }
                LocalStore(context).widgetLastRefreshAt = System.currentTimeMillis()
            } catch (_: Throwable) {
            }
        }

        private fun updateWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            try {
                mgr.updateAppWidget(widgetId, buildViews(context))
            } catch (_: Throwable) {
            }
        }

        /** 把小组件要显示的内容全部填进 RemoteViews（桌面组件和 App 内预览用的是同一份） */
        fun buildViews(context: Context): RemoteViews {
            val s = WidgetData.snapshot(context)
            val v = RemoteViews(context.packageName, R.layout.widget_card)

            v.setTextViewText(R.id.w_me_pill, if (s.meName.isBlank() || s.meName == "我") "我" else "我 · ${s.meName}")
            v.setTextViewText(R.id.w_ta_pill, if (s.taName.isBlank() || s.taName == "TA") "TA" else "TA · ${s.taName}")
            v.setTextViewText(R.id.w_title, "Together")
            v.setTextViewText(R.id.w_days, s.daysTogether?.toString() ?: "—")
            v.setTextViewText(R.id.w_days_unit, "天")
            v.setTextViewText(R.id.w_together_sub, "在一起")
            runCatching { v.setImageViewResource(R.id.w_me_avatar, avatarRes(s.meAvatar)) }
            runCatching { v.setImageViewResource(R.id.w_ta_avatar, avatarRes(s.taAvatar)) }

            v.setTextViewText(R.id.w_me_city, s.meCity.ifBlank { "我的城市" })
            v.setTextViewText(R.id.w_me_weather, s.myTemp)
            v.setTextViewText(R.id.w_me_desc, s.myDesc)
            v.setTextViewText(R.id.w_meet_label, "距离见面")
            v.setTextViewText(R.id.w_meet, s.nextMeetDays?.let { "$it 天" } ?: "—")
            v.setTextViewText(R.id.w_mid_sub, s.distanceText)
            v.setTextViewText(R.id.w_ta_city, s.taCity.ifBlank { s.taName })
            v.setTextViewText(R.id.w_ta_weather, s.taTemp)
            v.setTextViewText(R.id.w_ta_desc, s.taDesc)

            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            v.setOnClickPendingIntent(R.id.widget_root, open)
            bindClick(context, v, R.id.w_me_col, TouchKinds.HEADPAT)
            bindClick(context, v, R.id.w_mid_col, TouchKinds.MISS)
            bindClick(context, v, R.id.w_ta_col, TouchKinds.HUG)
            return v
        }

        /** App 内预览：直接渲染真正的 RemoteViews，保证「预览 = 桌面」 */
        fun previewView(context: Context): android.view.View =
            buildViews(context).apply(context, null)

        /** 小组件专用的小尺寸头像（96px，intrinsic 大约 48dp，就算桌面渲染器不认 scaleType 也不会撑爆） */
        private fun avatarRes(key: String): Int = when (key) {
            "bunny" -> R.drawable.widget_avatar_bunny
            "cat" -> R.drawable.widget_avatar_cat
            "bear" -> R.drawable.widget_avatar_bear
            "chick" -> R.drawable.widget_avatar_chick
            "frog" -> R.drawable.widget_avatar_frog
            "fox" -> R.drawable.widget_avatar_fox
            else -> R.drawable.widget_avatar_cat
        }

        private fun bindClick(context: Context, v: RemoteViews, viewId: Int, kind: String) {
            try {
                val intent = Intent(context, OurSpaceWidgetProvider::class.java)
                    .setAction(ACTION_TOUCH)
                    .putExtra(EXTRA_KIND, kind)
                val pi = PendingIntent.getBroadcast(
                    context, 7000 + viewId, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                v.setOnClickPendingIntent(viewId, pi)
            } catch (_: Throwable) {
            }
        }
    }
}
