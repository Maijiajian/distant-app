package com.ourspace.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.RemoteViews
import com.ourspace.app.App
import com.ourspace.app.MainActivity
import com.ourspace.app.R
import com.ourspace.app.data.ConnState
import com.ourspace.app.data.LocalStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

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

            // 头像：自己上传的图片就用图片，没有才退回内置角色
            renderAvatar(context, v, R.id.w_me_avatar, s.meAvatar)
            renderAvatar(context, v, R.id.w_ta_avatar, s.taAvatar)

            // 双方电量
            v.setTextViewText(R.id.w_me_batt, batteryLabel(s.meBattery, s.meCharging))
            v.setTextViewText(R.id.w_ta_batt, batteryLabel(s.taBattery, s.taCharging))

            // 底部三栏（一行装下）：我的城市天气（带 emoji）/ TA 的状态 / TA 的城市天气（带 emoji）
            val myCol = listOf(s.meEmoji, s.meCity, s.myTemp).filter { it.isNotBlank() }.joinToString(" ")
                .ifBlank { s.meCity.ifBlank { "我的城市" } }
            val taCol = listOf(s.taEmoji, s.taCity.ifBlank { s.taName }, s.taTemp).filter { it.isNotBlank() }.joinToString(" ")
            v.setTextViewText(R.id.w_me_col, myCol)
            v.setTextViewText(R.id.w_mid_col, s.taStatus.ifBlank { "TA 状态未同步" })
            v.setTextViewText(R.id.w_ta_col, taCol.ifBlank { "TA 的城市" })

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

        private fun batteryLabel(level: Int, charging: Boolean): String = when {
            level < 0 -> ""
            charging -> "$level% 充电中"
            else -> "$level%"
        }

        /** 头像：`p:xxx` 是我们自己上传的图片（本地 blob 文件），其它是内置角色 */
        private fun renderAvatar(context: Context, v: RemoteViews, viewId: Int, avatar: String) {
            val bmp = if (avatar.startsWith("p:")) {
                val id = avatar.removePrefix("p:")
                loadBlobBitmap(File(File(context.filesDir, "space"), "blobs/$id.jpg"))
            } else null
            if (bmp != null) {
                runCatching { v.setImageViewBitmap(viewId, bmp) }
            } else {
                runCatching { v.setImageViewResource(viewId, avatarRes(avatar)) }
            }
        }

        private fun loadBlobBitmap(f: File): Bitmap? {
            return try {
                if (!f.exists()) {
                    null
                } else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f.path, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 200 || bounds.outHeight / sample > 200) sample *= 2
                    BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            } catch (_: Throwable) {
                null
            }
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
