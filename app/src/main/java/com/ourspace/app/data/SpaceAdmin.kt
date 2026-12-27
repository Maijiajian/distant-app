package com.ourspace.app.data

import com.ourspace.app.core.Crypto
import kotlinx.serialization.Serializable

@Serializable
data class AdminRegMember(val id: String = "", val nick: String = "", val av: String = "bunny")

@Serializable
data class AdminRegStats(
    val photos: Int = 0,
    val msgs: Int = 0,
    val annivs: Int = 0,
    val events: Int = 0,
    val places: Int = 0
)

/** 登记到管理后台的空间信息（用管理口令加密后保留发布到 os/v1/admin/reg/{spaceId}） */
@Serializable
data class AdminRegInfo(
    val v: Int = 1,
    val spaceId: String = "",
    val spaceNo: String = "",
    val key: String = "",
    val name: String = "",
    val boundAt: Long = 0,
    val regAt: Long = 0,
    val device: String = "app",
    val members: List<AdminRegMember> = emptyList(),
    val stats: AdminRegStats = AdminRegStats()
)

/** 空间编号 / 管理口令 / 后台登记：算法与网页版 core.js 保持一致。 */
object SpaceAdmin {
    private const val AAD = "admin-reg"

    /** 由 spaceId 派生的 8 位编号，显示为 4+4（例如「4821 7390」）；两端算出来完全一致 */
    fun spaceNo(spaceId: String): String {
        val h = Crypto.sha256(spaceId.toByteArray(Charsets.UTF_8))
        val n = ((h[0].toLong() and 0xFF) shl 24) or ((h[1].toLong() and 0xFF) shl 16) or
            ((h[2].toLong() and 0xFF) shl 8) or (h[3].toLong() and 0xFF)
        val s = "%08d".format(n % 100_000_000L)
        return s.substring(0, 4) + " " + s.substring(4)
    }

    fun keyOf(pwd: String): ByteArray = Crypto.sha256("os-admin-v1|$pwd".toByteArray(Charsets.UTF_8))

    fun regTopic(spaceId: String): String = "os/v1/admin/reg/$spaceId"

    const val REG_TOPIC_WILDCARD = "os/v1/admin/reg/+"

    fun encryptReg(info: AdminRegInfo, pwd: String): ByteArray =
        Crypto.encrypt(keyOf(pwd), AppJson.encodeToString(AdminRegInfo.serializer(), info).toByteArray(Charsets.UTF_8), AAD)

    fun decryptReg(pwd: String, payload: ByteArray): AdminRegInfo? {
        val plain = Crypto.decrypt(keyOf(pwd), payload, AAD) ?: return null
        return try {
            AppJson.decodeFromString(AdminRegInfo.serializer(), plain.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    fun buildRegInfo(
        spaceId: String, spaceKeyB64: String, spaceName: String, boundAt: Long,
        members: List<AdminRegMember>, stats: AdminRegStats, device: String = "app", regAt: Long = System.currentTimeMillis()
    ): AdminRegInfo = AdminRegInfo(
        spaceId = spaceId, spaceNo = spaceNo(spaceId), key = spaceKeyB64, name = spaceName,
        boundAt = boundAt, regAt = regAt, device = device, members = members, stats = stats
    )
}
