package com.ourspace.app.media

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * B 站视频解析：通过 B 站公开网页接口（view / playurl）获取普通视频的播放地址。
 * 仅支持公开可播放的视频；需要登录、大会员、付费或地区限制的内容会原样返回失败原因，不做任何绕过。
 */
object Bili {
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    const val REFERER = "https://www.bilibili.com/"
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Info(
        val bvid: String,
        val cid: Long,
        val title: String,
        val owner: String,
        val durationSec: Long,
        val playUrl: String = "",
        val mpdXml: String = "",
        val quality: String = "",
        val canonicalUrl: String = ""
    )

    sealed class Result {
        data class Ok(val info: Info) : Result()
        data class Fail(val reason: String) : Result()
    }

    fun extractUrl(text: String): String? =
        Regex("https?://[A-Za-z0-9._~:/?#@!$&'()*+,;=%\\[\\]-]+").find(text)?.value
            ?.trimEnd('.', ',', '，', '。', ')', '）', '!', '！')

    fun isBiliUrl(text: String): Boolean {
        val s = text.lowercase()
        return s.contains("bilibili.com") || s.contains("b23.tv") || s.contains("bili2233.cn")
    }

    fun extractBvid(text: String): String? = Regex("BV[0-9A-Za-z]{10}").find(text)?.value

    fun extractAid(text: String): Long? =
        Regex("(?:^|[^A-Za-z0-9])av(\\d+)", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.toLongOrNull()

    fun extractPage(text: String): Int =
        Regex("[?&]p=(\\d+)").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1

    fun qualityLabel(qn: Int, formats: Map<Int, String> = emptyMap()): String =
        formats[qn] ?: when {
            qn >= 120 -> "4K 超清"
            qn >= 116 -> "1080P 60帧"
            qn >= 112 -> "1080P+"
            qn >= 80 -> "1080P 高清"
            qn >= 64 -> "720P 高清"
            qn >= 32 -> "480P 清晰"
            qn >= 16 -> "360P 流畅"
            else -> "自动"
        }

    private suspend fun get(url: String, referer: String = REFERER): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Referer", referer)
                .header("Accept", "application/json, text/plain, */*")
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun resolveShortLink(url: String): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(url).header("User-Agent", UA).build()
            http.newCall(req).execute().use { it.request.url.toString() }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun resolve(input: String): Result {
        val raw = extractUrl(input) ?: input.trim()
        if (raw.isEmpty()) return Result.Fail("请输入 B 站视频链接")

        var url = raw
        if (url.contains("b23.tv") || url.contains("bili2233.cn")) {
            val finalUrl = resolveShortLink(url)
                ?: return Result.Fail("B 站短链接解析失败，请检查网络或粘贴完整链接")
            url = finalUrl
        }

        val bvid = extractBvid(url)
        val aid = extractAid(url)
        if (bvid == null && aid == null) return Result.Fail("没有在链接里找到 BV 号或 av 号")

        val viewUrl = if (bvid != null) "https://api.bilibili.com/x/web-interface/view?bvid=$bvid"
        else "https://api.bilibili.com/x/web-interface/view?aid=$aid"
        val viewBody = get(viewUrl) ?: return Result.Fail("无法连接 B 站接口，请检查网络")
        val viewRoot = try {
            json.parseToJsonElement(viewBody).jsonObject
        } catch (e: Exception) {
            return Result.Fail("B 站返回数据解析失败")
        }
        val viewCode = viewRoot["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (viewCode != 0) {
            val msg = viewRoot["message"]?.jsonPrimitive?.contentOrNull ?: "未知错误"
            return Result.Fail("B 站接口返回：$msg（视频不存在或已被删除）")
        }
        val data = viewRoot["data"]?.jsonObject ?: return Result.Fail("B 站返回数据为空")
        val realBvid = data["bvid"]?.jsonPrimitive?.contentOrNull ?: bvid ?: return Result.Fail("无法获取 BV 号")
        val title = data["title"]?.jsonPrimitive?.contentOrNull ?: "B 站视频"
        val owner = data["owner"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull ?: ""
        val duration = data["duration"]?.jsonPrimitive?.longOrNull ?: 0L
        val pageIndex = extractPage(url)
        val pages = data["pages"] as? JsonArray
        val cid = if (pages != null && pages.isNotEmpty()) {
            val idx = (pageIndex - 1).coerceIn(0, pages.size - 1)
            pages[idx].jsonObject["cid"]?.jsonPrimitive?.longOrNull
                ?: data["cid"]?.jsonPrimitive?.longOrNull ?: 0L
        } else data["cid"]?.jsonPrimitive?.longOrNull ?: 0L
        if (cid == 0L) return Result.Fail("无法获取视频分P信息")

        // 1) 优先渐进式 MP4（durl），单文件带音轨，兼容性最好
        val durlUrl = "https://api.bilibili.com/x/player/playurl?bvid=$realBvid&cid=$cid&qn=80&fnval=1&fnver=0&fourk=0&platform=html5&high_quality=1"
        val durlBody = get(durlUrl)
        var playUrl = ""
        var quality = ""
        if (durlBody != null) {
            try {
                val root = json.parseToJsonElement(durlBody).jsonObject
                if ((root["code"]?.jsonPrimitive?.intOrNull ?: -1) == 0) {
                    val d = root["data"]?.jsonObject
                    if (d != null) {
                        val formats = HashMap<Int, String>()
                        (d["support_formats"] as? JsonArray)?.forEach { f ->
                            val o = f.jsonObject
                            val q = o["quality"]?.jsonPrimitive?.intOrNull
                            val label = o["new_description"]?.jsonPrimitive?.contentOrNull
                                ?: o["display_desc"]?.jsonPrimitive?.contentOrNull
                            if (q != null && !label.isNullOrEmpty()) formats[q] = label
                        }
                        val qn = d["quality"]?.jsonPrimitive?.intOrNull ?: 0
                        quality = qualityLabel(qn, formats)
                        val durl = d["durl"] as? JsonArray
                        if (durl != null && durl.isNotEmpty()) {
                            val first = durl[0].jsonObject
                            playUrl = first["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            if (playUrl.isEmpty()) {
                                playUrl = (first["backup_url"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull.orEmpty()
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        var mpdXml = ""
        // 2) 没有渐进流时尝试 DASH（构建最小 MPD 交给 ExoPlayer）
        if (playUrl.isEmpty()) {
            val dashUrl = "https://api.bilibili.com/x/player/playurl?bvid=$realBvid&cid=$cid&qn=80&fnval=16&fnver=0&fourk=0&platform=html5&high_quality=1"
            val dashBody = get(dashUrl)
            if (dashBody != null) {
                try {
                    val root = json.parseToJsonElement(dashBody).jsonObject
                    val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
                    if (code != 0) {
                        val msg = root["message"]?.jsonPrimitive?.contentOrNull ?: "未知错误"
                        return Result.Fail("B 站返回：$msg（该视频可能需要登录、大会员或受版权/地区限制）")
                    }
                    val d = root["data"]?.jsonObject
                    val dash = d?.get("dash")?.jsonObject
                    if (dash != null) {
                        val videos = dash["video"] as? JsonArray
                        val audios = dash["audio"] as? JsonArray
                        val v = pickBestVideo(videos)
                        val a = pickBestAudio(audios)
                        if (v != null) {
                            val qn = dash["video"]?.let { pickQn(videos) } ?: 0
                            quality = qualityLabel(qn)
                            mpdXml = buildMpd(duration, v, a)
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }

        if (playUrl.isEmpty() && mpdXml.isEmpty()) {
            return Result.Fail("未能获取到可播放地址（该视频可能需要登录、大会员、付费或受地区限制）")
        }
        val canonical = "https://www.bilibili.com/video/$realBvid" + if (pageIndex > 1) "?p=$pageIndex" else ""
        return Result.Ok(Info(realBvid, cid, title, owner, duration, playUrl, mpdXml, quality, canonical))
    }

    private fun str(o: JsonObject, key: String): String =
        o[key]?.jsonPrimitive?.contentOrNull ?: o[key.replace("Url", "_url")]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun pickBestVideo(videos: JsonArray?): JsonObject? {
        if (videos == null || videos.isEmpty()) return null
        val list = videos.mapNotNull { it as? JsonObject }
        // 优先 AVC（兼容性最好），其次 HEVC/AV1
        val avc = list.filter { (it["codecs"]?.jsonPrimitive?.contentOrNull ?: "").startsWith("avc") }
        val pool = if (avc.isNotEmpty()) avc else list
        return pool.maxByOrNull { it["id"]?.jsonPrimitive?.intOrNull ?: 0 }
    }

    private fun pickQn(videos: JsonArray?): Int {
        if (videos == null) return 0
        val list = videos.mapNotNull { it as? JsonObject }
        val avc = list.filter { (it["codecs"]?.jsonPrimitive?.contentOrNull ?: "").startsWith("avc") }
        val pool = if (avc.isNotEmpty()) avc else list
        return pool.maxByOrNull { it["id"]?.jsonPrimitive?.intOrNull ?: 0 }?.get("id")?.jsonPrimitive?.intOrNull ?: 0
    }

    private fun pickBestAudio(audios: JsonArray?): JsonObject? {
        if (audios == null || audios.isEmpty()) return null
        return audios.mapNotNull { it as? JsonObject }.maxByOrNull { it["bandwidth"]?.jsonPrimitive?.longOrNull ?: 0L }
    }

    private fun xmlEscape(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun buildMpd(durationSec: Long, v: JsonObject, a: JsonObject?): String {
        val vUrl = str(v, "baseUrl").ifEmpty { str(v, "base_url") }
        val vCodecs = v["codecs"]?.jsonPrimitive?.contentOrNull ?: "avc1.640028"
        val vBandwidth = v["bandwidth"]?.jsonPrimitive?.longOrNull ?: 1_000_000
        val width = v["width"]?.jsonPrimitive?.intOrNull ?: 1280
        val height = v["height"]?.jsonPrimitive?.intOrNull ?: 720
        val fps = v["frameRate"]?.jsonPrimitive?.contentOrNull ?: "25"
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" type=\"static\" mediaPresentationDuration=\"PT${durationSec}S\" minBufferTime=\"PT2S\" profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\">\n")
        sb.append("  <Period>\n")
        sb.append("    <AdaptationSet contentType=\"video\" segmentAlignment=\"true\" startWithSAP=\"1\" mimeType=\"video/mp4\">\n")
        sb.append("      <Representation id=\"v\" bandwidth=\"$vBandwidth\" codecs=\"$vCodecs\" mimeType=\"video/mp4\" width=\"$width\" height=\"$height\" frameRate=\"$fps\">\n")
        sb.append("        <BaseURL>${xmlEscape(vUrl)}</BaseURL>\n")
        sb.append("      </Representation>\n")
        sb.append("    </AdaptationSet>\n")
        if (a != null) {
            val aUrl = str(a, "baseUrl").ifEmpty { str(a, "base_url") }
            val aBandwidth = a["bandwidth"]?.jsonPrimitive?.longOrNull ?: 128_000
            val aCodecs = a["codecs"]?.jsonPrimitive?.contentOrNull ?: "mp4a.40.2"
            sb.append("    <AdaptationSet contentType=\"audio\" segmentAlignment=\"true\" startWithSAP=\"1\" mimeType=\"audio/mp4\">\n")
            sb.append("      <Representation id=\"a\" bandwidth=\"$aBandwidth\" codecs=\"$aCodecs\" mimeType=\"audio/mp4\" audioSamplingRate=\"44100\">\n")
            sb.append("        <BaseURL>${xmlEscape(aUrl)}</BaseURL>\n")
            sb.append("      </Representation>\n")
            sb.append("    </AdaptationSet>\n")
        }
        sb.append("  </Period>\n")
        sb.append("</MPD>\n")
        return sb.toString()
    }
}
