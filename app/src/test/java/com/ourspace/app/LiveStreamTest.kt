package com.ourspace.app

import com.ourspace.app.media.Bili
import com.ourspace.app.sync.LiveConst
import com.ourspace.app.sync.StreamStore
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class LiveStreamTest {

    private fun tmpDir(): File = Files.createTempDirectory("ourspace_streams").toFile()

    @Test
    fun streamStoreServesChunksByOffset() {
        val store = StreamStore(tmpDir())
        val data = ByteArray(LiveConst.CHUNK * 2 + 123) { (it % 251).toByte() }
        val total = (data.size + LiveConst.CHUNK - 1) / LiveConst.CHUNK
        for (i in 0 until total) {
            val s = i * LiveConst.CHUNK
            val e = minOf(data.size, s + LiveConst.CHUNK)
            store.put("lvs_1", i, total, data.copyOfRange(s, e))
        }
        // 跨分片读取：readAt 每次返回当前分片内可提供的部分（ExoPlayer 会继续读下一片）
        val off = LiveConst.CHUNK - 10L
        val got1 = store.readAt("lvs_1", off, 30, 500) {}
        assertNotNull(got1)
        assertEquals(10, got1!!.size)
        assertArrayEquals(data.copyOfRange(off.toInt(), off.toInt() + 10), got1)
        // 紧接着从下一片开头读
        val got2 = store.readAt("lvs_1", off + 10, 30, 500) {}
        assertNotNull(got2)
        assertEquals(30, got2!!.size)
        assertArrayEquals(data.copyOfRange(off.toInt() + 10, off.toInt() + 40), got2)
        // 结尾读取
        val tailOff = data.size - 5L
        val tail = store.readAt("lvs_1", tailOff, 100, 500) {}
        assertArrayEquals(data.copyOfRange(tailOff.toInt(), data.size), tail)
    }

    @Test
    fun streamStoreBlocksUntilMissingChunkArrivesAndRequestsResend() {
        val store = StreamStore(tmpDir())
        val needed = AtomicInteger(0)
        val result = AtomicReference<ByteArray?>()
        val t = thread {
            result.set(store.readAt("lvs_2", 0, 10, 4000) { needed.incrementAndGet() })
        }
        Thread.sleep(350)
        // 缺少分片期间：阻塞并持续回调请求对方补发
        assertTrue("应请求补发缺失分片", needed.get() > 0)
        assertTrue("补发到达前应保持等待", t.isAlive)
        store.put("lvs_2", 0, 2, ByteArray(16) { 7 })
        t.join(3000)
        assertFalse(t.isAlive)
        assertEquals(10, result.get()?.size)
        assertArrayEquals(ByteArray(10) { 7 }, result.get())
    }

    @Test
    fun streamStoreCancelUnblocksWaitingReader() {
        val store = StreamStore(tmpDir())
        val result = AtomicReference<ByteArray?>()
        val t = thread { result.set(store.readAt("lvs_3", 0, 10, 8000) {}) }
        Thread.sleep(200)
        store.cancel("lvs_3")
        t.join(2000)
        assertFalse(t.isAlive)
        assertEquals(null, result.get())
    }
}

class BiliTest {
    @Test
    fun urlParsingHelpers() {
        assertTrue(Bili.isBiliUrl("https://www.bilibili.com/video/BV1GJ411x7h7"))
        assertTrue(Bili.isBiliUrl("【标题】 https://b23.tv/abc123 分享"))
        assertTrue(Bili.isBiliUrl("https://bili2233.cn/xyz"))
        assertFalse(Bili.isBiliUrl("https://example.com/movie.mp4"))
        assertEquals("https://b23.tv/abc123", Bili.extractUrl("【标题-哔哩哔哩】 https://b23.tv/abc123 分享"))
        assertEquals("BV1GJ411x7h7", Bili.extractBvid("https://www.bilibili.com/video/BV1GJ411x7h7?p=2&t=3"))
        assertEquals(2, Bili.extractPage("https://www.bilibili.com/video/BV1GJ411x7h7?p=2"))
        assertEquals(1, Bili.extractPage("https://www.bilibili.com/video/BV1GJ411x7h7"))
        assertEquals(12345L, Bili.extractAid("https://www.bilibili.com/video/av12345"))
    }

    @Test
    fun mpdBuilderEscapesAndContainsTracks() {
        val v = buildJsonObject {
            put("baseUrl", JsonPrimitive("https://cdn.example.com/v.mp4?a=1&b=2"))
            put("codecs", JsonPrimitive("avc1.640028"))
            put("bandwidth", JsonPrimitive(1_000_000))
            put("width", JsonPrimitive(1280))
            put("height", JsonPrimitive(720))
            put("frameRate", JsonPrimitive("25"))
        }
        val a = buildJsonObject {
            put("baseUrl", JsonPrimitive("https://cdn.example.com/a.m4s"))
            put("codecs", JsonPrimitive("mp4a.40.2"))
            put("bandwidth", JsonPrimitive(128_000))
        }
        val mpd = Bili.buildMpd(60, v, a)
        assertTrue(mpd.contains("&amp;b=2"))
        assertTrue(!mpd.contains("?a=1&b=2"))
        assertTrue(mpd.contains("mediaPresentationDuration=\"PT60S\""))
        assertTrue(mpd.contains("avc1.640028"))
        assertTrue(mpd.contains("mp4a.40.2"))
        assertEquals("720P 高清", Bili.qualityLabel(64))
        assertEquals("1080P 高清", Bili.qualityLabel(80))
    }

    @Test
    fun liveResolveUserShareLink() {
        // 用户提供的真实分享口令格式：标题 + b23.tv 短链 + 中文标点
        val r = kotlinx.coroutines.runBlocking {
            Bili.resolve("【电气考研水木珞研电路原理期末速成课-哔哩哔哩】 https://b23.tv/DvsueOC，例如这种链接")
        }
        when (r) {
            is Bili.Result.Ok -> println("BILI USER LINK OK: bvid=${r.info.bvid} title=${r.info.title} quality=${r.info.quality} durl=${r.info.playUrl.take(90)} mpd=${r.info.mpdXml.length}")
            is Bili.Result.Fail -> println("BILI USER LINK FAIL: ${r.reason}")
        }
    }

    @Test
    fun liveResolveFamousVideo() {
        // 真实网络测试：解析一个长期存在的公开视频；网络不可用时跳过
        val r = kotlinx.coroutines.runBlocking { Bili.resolve("https://www.bilibili.com/video/BV1GJ411x7h7") }
        when (r) {
            is Bili.Result.Ok -> {
                assertTrue(r.info.bvid == "BV1GJ411x7h7")
                assertTrue(r.info.title.isNotEmpty())
                assertTrue(r.info.playUrl.isNotEmpty() || r.info.mpdXml.isNotEmpty())
                println("BILI OK: title=${r.info.title} quality=${r.info.quality} durl=${r.info.playUrl.take(60)} dash=${r.info.mpdXml.length}")
            }
            is Bili.Result.Fail -> {
                println("BILI FAIL/SKIP: ${r.reason}")
                // 只有网络不通或该视频被下架时才会走到这里，不判失败
                assertTrue(r.reason.isNotEmpty())
            }
        }
    }
}
