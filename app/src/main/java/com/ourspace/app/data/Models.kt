package com.ourspace.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.TimeZone

val AppJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = true
}

@Serializable
data class Profile(
    val userId: String = "",
    val nickname: String = "",
    val avatar: String = "bunny",
    val birthday: String = "",
    val city: String = "",
    val tz: String = TimeZone.getDefault().id,
    val signature: String = "",
    val status: String = "online",
    val statusText: String = "",
    val favColor: String = "#FF9EBB",
    val updatedAt: Long = 0
)

@Serializable
data class Anniv(
    val id: String = "",
    val title: String = "",
    val date: String = "", // yyyy-MM-dd
    val yearly: Boolean = true,
    val from: String = "",
    val ts: Long = 0,
    val updatedAt: Long = 0,
    val deleted: Boolean = false
)

@Serializable
data class Msg(
    val id: String = "",
    val from: String = "",
    val ts: Long = 0,
    val type: String = "text", // text / poke / photo / film / checkin / system
    val text: String = "",
    val extra: String = ""
)

@Serializable
data class PhotoMeta(
    val id: String = "",
    val from: String = "",
    val ts: Long = 0,
    val title: String = "",
    val desc: String = "",
    val takenDate: String = "",
    val place: String = "",
    val category: String = "日常",
    val x: Float = 0f,
    val y: Float = 0f,
    val rot: Float = 0f,
    val scale: Float = 1f,
    val z: Int = 0,
    val w: Int = 0,
    val h: Int = 0,
    val hash: String = "",
    val updatedAt: Long = 0,
    val deleted: Boolean = false
)

@Serializable
data class Place(
    val id: String = "",
    val name: String = "",
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val note: String = "",
    val date: String = "",
    val category: String = "其他",
    val photoId: String = "",
    val from: String = "",
    val ts: Long = 0,
    val updatedAt: Long = 0,
    val deleted: Boolean = false
)

@Serializable
data class TimelineEvent(
    val id: String = "",
    val ts: Long = 0,
    val title: String = "",
    val note: String = "",
    val photoId: String = "",
    val from: String = "",
    val updatedAt: Long = 0,
    val deleted: Boolean = false
)

@Serializable
data class Checkin(
    val id: String = "",
    val userId: String = "",
    val date: String = "", // yyyy-MM-dd
    val ts: Long = 0
)

@Serializable
data class GeoPoint(
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val acc: Float = 0f,
    val ts: Long = 0,
    val city: String = "",
    val tz: String = ""
)

@Serializable
data class LocationShare(
    val userId: String = "",
    val mode: String = "off", // off / city / exact
    val until: Long = 0,
    val point: GeoPoint? = null,
    val updatedAt: Long = 0
)

@Serializable
data class FilmRoomState(
    val active: Boolean = false,
    val title: String = "",
    val url: String = "",
    val kind: String = "url", // url / local / bili
    val fileSig: String = "",
    val videoId: String = "",
    val videoHash: String = "",
    val videoSize: Long = 0,
    val videoOwner: String = "",
    val playing: Boolean = false,
    val posMs: Long = 0,
    val anchorTs: Long = 0,
    val speed: Float = 1f,
    val version: Long = 0,
    val actor: String = "",
    val waiting: Boolean = false,
    val waitingUser: String = "",
    val ended: Boolean = false,
    // 谁点了「看完了」：单调增长集合，合并时做并集，双方都在里面才算这次一起看完
    val endedBy: List<String> = emptyList(),
    val updatedAt: Long = 0
)

@Serializable
data class FilmRecord(
    val id: String = "",
    val title: String = "",
    val url: String = "",
    val date: String = "",
    val durationSec: Long = 0,
    // 双方都看完才写记录；老记录缺省 false
    val watchedBoth: Boolean = false,
    val watchedSec: Long = 0,
    val scores: Map<String, Int> = emptyMap(),
    val notes: Map<String, String> = emptyMap(),
    /** 纪念卡用的那一帧画面（blob id），两边共用同一张，纪念卡才会一致 */
    val frame: String = "",
    val from: String = "",
    val ts: Long = 0,
    val updatedAt: Long = 0,
    val deleted: Boolean = false
)

@Serializable
data class SharedMeta(
    val spaceName: String = "我们的星河小屋",
    val togetherSince: String = "", // yyyy-MM-dd
    val metSince: String = "",
    val nextMeet: String = "",
    val coverPhotoId: String = "",
    val updatedAt: Long = 0
)

@Serializable
data class QuickPref(
    val order: List<String> = emptyList(),
    val updatedAt: Long = 0
)

/** 删除墓碑：保证离线设备合并时不会让已删除的内容“复活” */
@Serializable
data class Tombstone(
    val key: String = "", // 例如 photo:<id> / place:<id> / event:<id> / anniv:<id>
    val updatedAt: Long = 0
)

@Serializable
data class SharedState(
    val meta: SharedMeta = SharedMeta(),
    val profiles: Map<String, Profile> = emptyMap(),
    val anniversaries: List<Anniv> = emptyList(),
    val messages: List<Msg> = emptyList(),
    val photos: List<PhotoMeta> = emptyList(),
    val places: List<Place> = emptyList(),
    val events: List<TimelineEvent> = emptyList(),
    val checkins: List<Checkin> = emptyList(),
    val locations: Map<String, LocationShare> = emptyMap(),
    val filmRoom: FilmRoomState = FilmRoomState(),
    val filmHistory: List<FilmRecord> = emptyList(),
    val quickPrefs: Map<String, QuickPref> = emptyMap(),
    val tombstones: List<Tombstone> = emptyList(),
    val unbound: Boolean = false,
    val unboundAt: Long = 0,
    /** 已经退出这个空间的成员（两人都退出后空间自动消失：清掉中转节点上的保留消息） */
    val leftUsers: List<String> = emptyList()
)

@Serializable
data class Presence(
    val userId: String = "",
    val online: Boolean = false,
    val status: String = "online",
    val statusText: String = "",
    val tz: String = "",
    val city: String = "",
    val ts: Long = 0,
    /** 手机电量（0-100），-1 表示这台设备没上报（网页/旧版） */
    val battery: Int = -1,
    val charging: Boolean = false
)

/** 绑定握手：加入方发出的请求（仅在邀请码派生的主题上短暂出现） */
@Serializable
data class JoinRequest(
    val v: Int = 1,
    val userId: String = "",
    val nickname: String = "",
    val avatar: String = "bunny",
    val signature: String = "",
    val ecdhPub: String = "",
    val nonce: String = "",
    val ts: Long = 0
)

@Serializable
data class JoinResponse(
    val v: Int = 1,
    val ok: Boolean = false,
    val reason: String = "",
    val ecdhPub: String = "",
    val nonce: String = "",
    val payload: String = ""
)

@Serializable
data class BindPayload(
    val spaceId: String = "",
    val spaceKey: String = "",
    val inviter: Profile = Profile(),
    val meta: SharedMeta = SharedMeta(),
    val ts: Long = 0
)

/** 影院房间的实时短消息（弹幕 / 互动 / 缓冲状态 / 请求补发照片） */
@Serializable
data class RoomMsg(
    val type: String = "", // danmaku / poke / buffering / blobreq / needwait
    val from: String = "",
    val ts: Long = 0,
    val text: String = "",
    val extra: String = ""
)

@Serializable
data class BlobAck(
    val from: String = "",
    val photoId: String = "",
    val ts: Long = 0
)
