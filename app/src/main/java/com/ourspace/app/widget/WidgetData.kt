package com.ourspace.app.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Bundle
import com.ourspace.app.App
import com.ourspace.app.core.Dates
import com.ourspace.app.core.Geo
import com.ourspace.app.data.AppJson
import com.ourspace.app.data.LocalStore
import com.ourspace.app.data.Presence
import com.ourspace.app.data.SharedState
import com.ourspace.app.media.WeatherInfo
import com.ourspace.app.media.WeatherRepo
import java.io.File
import java.util.Calendar

/** 桌面小组件里的轻互动类型（和网页 / App 里发的房间消息 touch 一致） */
object TouchKinds {
    const val HEADPAT = "headpat"
    const val HEART = "heart"
    const val HUG = "hug"
    const val POKE = "poke"
    const val MISS = "miss"

    val ALL = listOf(HEADPAT to "摸头", HEART to "爱心", HUG to "抱抱", POKE to "戳一戳", MISS to "想你了")

    fun label(kind: String): String = when {
        kind.isEmpty() -> "互动"
        kind.length <= 12 && ALL.none { it.first == kind } && kind.any { it.code > 127 } -> kind
        else -> ALL.firstOrNull { it.first == kind }?.second ?: kind
    }
}

/** 桌面小组件一次性要展示的全部数据（拿不到的就是 null，不要编假数据） */
data class WidgetSnapshot(
    val spaceName: String = "OurSpace",
    val meName: String = "我",
    val taName: String = "TA",
    val meAvatar: String = "bunny",
    val taAvatar: String = "cat",
    val daysTogether: Int? = null,
    val nextMeetDays: Int? = null,
    val meCity: String = "",
    val taCity: String = "",
    val distanceText: String = "",
    val meBattery: Int = -1,
    val meCharging: Boolean = false,
    val taBattery: Int = -1,
    val taCharging: Boolean = false,
    val weatherEmoji: String = "",
    val weatherTemp: String = "",
    val weatherCity: String = "",
    val lastTouch: String = "",
    /** 中尺寸那一行小字，例如「还有 37 天见面」 */
    val meetLabel: String = "",
    val lastUpdated: Long = 0,
    /** 我所在城市的天气（温度 / 描述） */
    val myTemp: String = "",
    val myDesc: String = "",
    /** 对方城市的天气 */
    val taTemp: String = "",
    val taDesc: String = "",
    /** 双方城市天气的 emoji（☀️🌧️ 这种） */
    val meEmoji: String = "",
    val taEmoji: String = "",
    /** TA 的状态（在线 / 学习中 / 自定义状态文字），拿不到就空着 */
    val taStatus: String = ""
)

object WidgetData {
    /** 根据桌面给的实际尺寸挑布局：小 / 中 / 大三种 */
    fun sizeOf(widthDp: Int, heightDp: Int): String = when {
        widthDp >= 250 && heightDp >= 200 -> "large"
        widthDp >= 250 -> "medium"
        heightDp >= 200 -> "medium"
        else -> "small"
    }

    fun sizeOf(context: Context, mgr: AppWidgetManager, id: Int): String {
        val opts: Bundle = try {
            mgr.getAppWidgetOptions(id)
        } catch (e: Exception) {
            Bundle()
        }
        val w = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 180)
        val h = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 80)
        return sizeOf(w, h)
    }

    fun batteryText(level: Int, charging: Boolean): String = when {
        level < 0 -> "电量未知"
        charging && level >= 100 -> "🔌 100% 满电"
        charging -> "🔌 充电中 $level%"
        level <= 15 -> "🪫 低电量 $level%"
        else -> "🔋 $level%"
    }

    fun countdownText(days: Int?): String = when {
        days == null -> "还没设置见面日"
        days > 1 -> "还有 $days 天见面"
        days == 1 -> "明天就能见面啦"
        days == 0 -> "今天见面！"
        else -> "见面日已过 ${-days} 天"
    }

    /** 角色表情跟着电量和时间变（纯函数，方便单测） */
    fun avatarMood(battery: Int, charging: Boolean, hour: Int): String = when {
        charging -> "⚡"
        battery >= 0 && battery <= 15 -> "🥺"
        battery >= 0 && battery <= 40 -> "😴"
        hour in 5..10 -> "🌅"
        hour in 11..17 -> "☀️"
        hour in 18..22 -> "🌙"
        else -> "⭐"
    }

    fun daysTogether(togetherSince: String): Int? = Dates.daysSince(togetherSince)?.toInt()?.coerceAtLeast(0)

    fun daysUntil(date: String): Int? = Dates.daysUntil(date)?.toInt()

    /** 进程是桌面唤醒起来的（仓库还没初始化）时，直接读本地缓存的 state.json，别显示成空 */
    private fun cachedState(context: Context): SharedState? = try {
        val f = File(File(context.filesDir, "space"), "state.json")
        if (f.exists()) AppJson.decodeFromString(SharedState.serializer(), f.readText(Charsets.UTF_8)) else null
    } catch (_: Throwable) {
        null
    }

    private fun cachedPresence(store: LocalStore): Presence? = try {
        val raw = store.cachedPartnerPresence
        if (raw.isNotEmpty()) AppJson.decodeFromString(Presence.serializer(), raw) else null
    } catch (_: Throwable) {
        null
    }

    fun snapshot(context: Context): WidgetSnapshot {
        val store = LocalStore(context)
        val repo = App.instance?.repoOrNull()
        val state = repo?.state?.value ?: cachedState(context)
        val partnerPresence = repo?.partnerPresence?.value ?: cachedPresence(store)
        val partnerId = store.partnerId ?: ""
        val taName = store.partnerName.ifBlank {
            state?.profiles?.get(partnerId)?.nickname ?: "TA"
        }
        val snap = WidgetSnapshot(
            spaceName = store.spaceName.ifBlank { "OurSpace" },
            meName = store.nickname.ifBlank { "我" },
            taName = taName,
            meAvatar = store.avatar.ifBlank { "bunny" },
            taAvatar = state?.profiles?.get(partnerId)?.avatar?.ifBlank { store.widgetPartnerAvatar } ?: store.widgetPartnerAvatar.ifBlank { "cat" },
            daysTogether = daysTogether(state?.meta?.togetherSince?.ifBlank { store.togetherSince } ?: store.togetherSince),
            nextMeetDays = state?.meta?.nextMeet?.takeIf { it.isNotBlank() }?.let { daysUntil(it) },
            meCity = store.cachedCity.ifBlank { state?.profiles?.get(store.userId)?.city ?: "" },
            taCity = partnerPresence?.city?.ifBlank { state?.profiles?.get(partnerId)?.city ?: "" } ?: "",
            meBattery = repo?.myBatteryLevel() ?: -1,
            meCharging = repo?.myCharging() ?: false,
            taBattery = repo?.partnerBattery() ?: -1,
            taCharging = repo?.partnerCharging() ?: false,
            lastTouch = store.lastTouchText,
            lastUpdated = System.currentTimeMillis()
        )
        // 距离：只有双方都授权共享了精确位置才算，否则留空（不显示假距离）
        val mine = state?.locations?.get(store.userId)
        val theirs = if (partnerId.isNotEmpty()) state?.locations?.get(partnerId) else null
        val a = mine?.point
        val b = theirs?.point
        val distance = if (a != null && b != null && mine.mode == "exact" && theirs.mode == "exact") {
            Geo.formatDistance(Geo.distanceKm(a.lat, a.lon, b.lat, b.lon))
        } else ""
        // 天气：用本地缓存，按城市匹配（我这台 / 对方那台各取各的），没有就留空
        val cache: Map<String, WeatherInfo> = WeatherRepo.cached(store)
        fun weatherFor(city: String): WeatherInfo? {
            if (city.isBlank()) return null
            return cache.entries.firstOrNull { it.key.contains(city) || city.contains(it.key) }?.value
                ?: cache.values.firstOrNull { it.city.isNotBlank() && (city.contains(it.city) || it.city.contains(city)) }
        }
        val mineW = weatherFor(snap.meCity) ?: cache.values.maxByOrNull { it.ts }
        val taW = weatherFor(snap.taCity)
        return snap.copy(
            distanceText = distance,
            meetLabel = snap.nextMeetDays?.let { d ->
                when {
                    d > 1 -> "还有 $d 天见面"
                    d == 1 -> "明天见面"
                    d == 0 -> "今天见面"
                    else -> "见面日已过 ${-d} 天"
                }
            } ?: "",
            weatherEmoji = mineW?.emoji ?: "",
            weatherTemp = mineW?.let { "${it.temp.toInt()}° ${it.desc}" } ?: "",
            weatherCity = mineW?.city ?: "",
            myTemp = mineW?.let { "${it.temp.toInt()}°C" } ?: "",
            myDesc = mineW?.desc ?: "",
            taTemp = taW?.let { "${it.temp.toInt()}°C" } ?: "",
            taDesc = taW?.desc ?: "",
            meEmoji = mineW?.emoji ?: "",
            taEmoji = taW?.emoji ?: "",
            taStatus = partnerStatusLabel(
                partnerPresence,
                state?.profiles?.get(partnerId)?.status ?: "",
                state?.profiles?.get(partnerId)?.statusText ?: ""
            )
        )
    }

    /** TA 的状态文案：只说对方在干嘛（休息中 / 工作中…），不判断在不在线 */
    fun partnerStatusLabel(p: Presence?, profileStatus: String = "", profileText: String = ""): String {
        val status = p?.status?.takeIf { it.isNotBlank() } ?: profileStatus
        val text = (p?.statusText?.takeIf { it.isNotBlank() } ?: profileText).trim()
        if (status.isBlank() && text.isBlank()) return ""
        val st = if (status.isBlank() || status == "online") {
            "\u2728" to "空闲中"
        } else {
            com.ourspace.app.ui.components.Statuses.of(status)
        }
        return st.first + " " + text.ifBlank { st.second }
    }

    fun clockText(): String {
        val c = Calendar.getInstance()
        return String.format("%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }
}
