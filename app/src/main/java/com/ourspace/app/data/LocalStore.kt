package com.ourspace.app.data

import android.content.Context
import android.content.SharedPreferences
import com.ourspace.app.core.Crypto

/** 本地持久化：身份、空间密钥、偏好设置、待发送队列。 */
class LocalStore(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("ourspace", Context.MODE_PRIVATE)

    var userId: String
        get() = sp.getString("userId", null) ?: Crypto.genUserId().also { sp.edit().putString("userId", it).apply() }
        set(v) = sp.edit().putString("userId", v).apply()

    var nickname: String
        get() = sp.getString("nickname", "") ?: ""
        set(v) = sp.edit().putString("nickname", v).apply()

    var avatar: String
        get() = sp.getString("avatar", "bunny") ?: "bunny"
        set(v) = sp.edit().putString("avatar", v).apply()

    var signature: String
        get() = sp.getString("signature", "") ?: ""
        set(v) = sp.edit().putString("signature", v).apply()

    var spaceId: String?
        get() = sp.getString("spaceId", null)
        set(v) = sp.edit().putString("spaceId", v).apply()

    var spaceKeyB64: String?
        get() = sp.getString("spaceKey", null)
        set(v) = sp.edit().putString("spaceKey", v).apply()

    var spaceName: String
        get() = sp.getString("spaceName", "我们的星河小屋") ?: "我们的星河小屋"
        set(v) = sp.edit().putString("spaceName", v).apply()

    var partnerId: String?
        get() = sp.getString("partnerId", null)
        set(v) = sp.edit().putString("partnerId", v).apply()

    var boundAt: Long
        get() = sp.getLong("boundAt", 0)
        set(v) = sp.edit().putLong("boundAt", v).apply()

    var inviteCode: String?
        get() = sp.getString("inviteCode", null)
        set(v) = sp.edit().putString("inviteCode", v).apply()

    var inviteExpiresAt: Long
        get() = sp.getLong("inviteExpiresAt", 0)
        set(v) = sp.edit().putLong("inviteExpiresAt", v).apply()

    var inviteActive: Boolean
        get() = sp.getBoolean("inviteActive", false)
        set(v) = sp.edit().putBoolean("inviteActive", v).apply()

    var brokerUrl: String
        get() = sp.getString("brokerUrl", DEFAULT_BROKER) ?: DEFAULT_BROKER
        set(v) = sp.edit().putString("brokerUrl", v).apply()

    // ---- 外观设置 ----
    var themeId: String
        get() = sp.getString("themeId", "starsea") ?: "starsea"
        set(v) = sp.edit().putString("themeId", v).apply()

    var accentHex: String
        get() = sp.getString("accentHex", "") ?: ""
        set(v) = sp.edit().putString("accentHex", v).apply()

    var reduceMotion: Boolean
        get() = sp.getBoolean("reduceMotion", false)
        set(v) = sp.edit().putBoolean("reduceMotion", v).apply()

    var appDisplayName: String
        get() = sp.getString("appDisplayName", "OurSpace") ?: "OurSpace"
        set(v) = sp.edit().putString("appDisplayName", v).apply()

    var homeBgUri: String
        get() = sp.getString("homeBgUri", "") ?: ""
        set(v) = sp.edit().putString("homeBgUri", v).apply()

    var bgmUri: String
        get() = sp.getString("bgmUri", "") ?: ""
        set(v) = sp.edit().putString("bgmUri", v).apply()

    var bgmName: String
        get() = sp.getString("bgmName", "") ?: ""
        set(v) = sp.edit().putString("bgmName", v).apply()

    // ---- 同步/缓存 ----
    var pendingBlobs: Set<String>
        get() = sp.getStringSet("pendingBlobs", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("pendingBlobs", v).apply()

    var lastSeenMsgTs: Long
        get() = sp.getLong("lastSeenMsgTs", 0)
        set(v) = sp.edit().putLong("lastSeenMsgTs", v).apply()

    var cachedPartnerPresence: String
        get() = sp.getString("partnerPresence", "") ?: ""
        set(v) = sp.edit().putString("partnerPresence", v).apply()

    var cachedWeather: String
        get() = sp.getString("weatherCache", "") ?: ""
        set(v) = sp.edit().putString("weatherCache", v).apply()

    var cachedCity: String
        get() = sp.getString("myCity", "") ?: ""
        set(v) = sp.edit().putString("myCity", v).apply()

    var partnerTz: String
        get() = sp.getString("partnerTz", "") ?: ""
        set(v) = sp.edit().putString("partnerTz", v).apply()

    var partnerName: String
        get() = sp.getString("partnerName", "") ?: ""
        set(v) = sp.edit().putString("partnerName", v).apply()

    var togetherSince: String
        get() = sp.getString("togetherSince", "") ?: ""
        set(v) = sp.edit().putString("togetherSince", v).apply()

    // ---- 地图源：默认高德瓦片（国内可直连），可切回 OpenStreetMap ----
    var mapSource: String
        get() = sp.getString("mapSource", "amap") ?: "amap"
        set(v) = sp.edit().putString("mapSource", v).apply()

    // ---- GitHub 云备份 & 应用更新 ----
    var ghRepo: String
        get() = sp.getString("ghRepo", "Maijiajian/distant-app") ?: "Maijiajian/distant-app"
        set(v) = sp.edit().putString("ghRepo", v).apply()

    var ghBranch: String
        get() = sp.getString("ghBranch", "main") ?: "main"
        set(v) = sp.edit().putString("ghBranch", v).apply()

    var ghToken: String
        get() = sp.getString("ghToken", "") ?: ""
        set(v) = sp.edit().putString("ghToken", v).apply()

    var ghAutoBackup: Boolean
        get() = sp.getBoolean("ghAutoBackup", false)
        set(v) = sp.edit().putBoolean("ghAutoBackup", v).apply()

    var ghBackupPhotos: Boolean
        get() = sp.getBoolean("ghBackupPhotos", true)
        set(v) = sp.edit().putBoolean("ghBackupPhotos", v).apply()

    var ghLastBackupAt: Long
        get() = sp.getLong("ghLastBackupAt", 0)
        set(v) = sp.edit().putLong("ghLastBackupAt", v).apply()

    var ghUploadedPhotos: Set<String>
        get() = sp.getStringSet("ghUploadedPhotos", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("ghUploadedPhotos", v).apply()

    // ---- 管理口令：设置后空间会带着编号登记到管理后台（空间密钥用这个口令加密）----
    var adminPwd: String
        get() = sp.getString("adminPwd", "") ?: ""
        set(v) = sp.edit().putString("adminPwd", v).apply()

    // ---- 还没绑定对方时，是否已经选择「先进入空间逛逛」（记住选择，下次启动直接进空间）----
    var enteredAnyway: Boolean
        get() = sp.getBoolean("enteredAnyway", false)
        set(v) = sp.edit().putBoolean("enteredAnyway", v).apply()

    // ---- 自动更新提醒 ----
    var updateSkippedVersion: String
        get() = sp.getString("updateSkipped", "") ?: ""
        set(v) = sp.edit().putString("updateSkipped", v).apply()

    var updateLastCheckAt: Long
        get() = sp.getLong("updateLastCheckAt", 0)
        set(v) = sp.edit().putLong("updateLastCheckAt", v).apply()

    // ---- 账号（OS-XXXXXX）：只存账号、盐、密码校验值，明文密码永不落盘 ----
    var acctAccount: String
        get() = sp.getString("acctAccount", "") ?: ""
        set(v) = sp.edit().putString("acctAccount", v).apply()

    var acctSalt: String
        get() = sp.getString("acctSalt", "") ?: ""
        set(v) = sp.edit().putString("acctSalt", v).apply()

    var acctPwCheck: String
        get() = sp.getString("acctPwCheck", "") ?: ""
        set(v) = sp.edit().putString("acctPwCheck", v).apply()

    /** 老用户升级提示被「稍后」过 */
    var acctUpgradeSkipped: Boolean
        get() = sp.getBoolean("acctUpgradeSkipped", false)
        set(v) = sp.edit().putBoolean("acctUpgradeSkipped", v).apply()

    // ---- 桌面小组件 ----
    /** 最近一次收到的轻互动（给桌面组件显示） */
    var lastTouchText: String
        get() = sp.getString("lastTouchText", "") ?: ""
        set(v) = sp.edit().putString("lastTouchText", v).apply()

    var widgetTheme: String
        get() = sp.getString("widgetTheme", "starsea") ?: "starsea"
        set(v) = sp.edit().putString("widgetTheme", v).apply()

    var widgetShowWeather: Boolean
        get() = sp.getBoolean("widgetShowWeather", true)
        set(v) = sp.edit().putBoolean("widgetShowWeather", v).apply()

    var widgetShowBattery: Boolean
        get() = sp.getBoolean("widgetShowBattery", true)
        set(v) = sp.edit().putBoolean("widgetShowBattery", v).apply()

    var widgetShowDistance: Boolean
        get() = sp.getBoolean("widgetShowDistance", true)
        set(v) = sp.edit().putBoolean("widgetShowDistance", v).apply()

    var widgetShowTouch: Boolean
        get() = sp.getBoolean("widgetShowTouch", true)
        set(v) = sp.edit().putBoolean("widgetShowTouch", v).apply()

    /** 小组件里的角色（对方那一侧） */
    var widgetPartnerAvatar: String
        get() = sp.getString("widgetPartnerAvatar", "") ?: ""
        set(v) = sp.edit().putString("widgetPartnerAvatar", v).apply()

    var widgetLastRefreshAt: Long
        get() = sp.getLong("widgetLastRefreshAt", 0)
        set(v) = sp.edit().putLong("widgetLastRefreshAt", v).apply()

    fun clearSpace() {
        sp.edit()
            .remove("spaceId").remove("spaceKey").remove("partnerId").remove("boundAt")
            .remove("inviteCode").remove("inviteExpiresAt").remove("inviteActive")
            .remove("pendingBlobs").remove("partnerPresence").remove("spaceName")
            .remove("lastSeenMsgTs").apply()
    }

    companion object {
        const val DEFAULT_BROKER = "wss://broker.emqx.io:8084/mqtt"
        val BROKER_OPTIONS = listOf(
            "wss://broker.emqx.io:8084/mqtt" to "EMQX 公共节点（默认）",
            "wss://broker.hivemq.com:8884/mqtt" to "HiveMQ 公共节点（备用）"
        )
    }
}
