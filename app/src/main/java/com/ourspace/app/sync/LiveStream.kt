package com.ourspace.app.sync

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.ourspace.app.data.FilmRoomState
import com.ourspace.app.data.SpaceRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object LiveConst {
    const val CHUNK = 96 * 1024
    const val PREFIX = "lvs_"
}

data class LivePlayback(val posMs: Long, val durMs: Long, val playing: Boolean)

/**
 * 接收端的实时分片缓存：
 * - 发送端边播放边把本地视频切成 96KB 分片加密发出；
 * - 接收端按需读取：缺哪个分片就阻塞等待并回调 onNeed 请对方补发；
 * - ExoPlayer 通过 LiveStreamDataSource 直接读取它，因此无需等整部视频传完，也看不到“下载”。
 */
class StreamStore(private val rootDir: File) {
    private class Stream(var total: Int) {
        val bitmap = java.util.BitSet()
        val lock = ReentrantLock()
        val cond = lock.newCondition()
        @Volatile var cancelled = false
    }

    private val streams = java.util.concurrent.ConcurrentHashMap<String, Stream>()

    fun dir(id: String): File = File(rootDir, id)

    fun put(id: String, idx: Int, total: Int, data: ByteArray): Boolean {
        if (idx < 0 || total <= 0 || idx >= total) return false
        val st = streams.computeIfAbsent(id) { Stream(total) }
        if (st.total != total) st.total = total
        val dir = dir(id).apply { mkdirs() }
        val tmp = File(dir, "$idx.tmp")
        val f = File(dir, "$idx")
        try {
            tmp.writeBytes(data)
            if (f.exists()) f.delete()
            tmp.renameTo(f)
        } catch (e: Exception) {
            return false
        }
        st.lock.withLock {
            st.bitmap.set(idx)
            st.cond.signalAll()
        }
        return true
    }

    /** 阻塞读取：最多等待 timeoutMs；缺失分片时回调 onNeed(idx) 请求对方补发 */
    fun readAt(id: String, offset: Long, want: Int, timeoutMs: Long, onNeed: (Int) -> Unit): ByteArray? {
        val chunk = LiveConst.CHUNK
        val idx = (offset / chunk).toInt()
        val inChunk = (offset % chunk).toInt()
        val st = streams.computeIfAbsent(id) { Stream(0) }
        val deadline = System.currentTimeMillis() + timeoutMs
        var nextNeed = 0L
        while (System.currentTimeMillis() < deadline) {
            if (st.cancelled) return null
            val have = st.lock.withLock { st.bitmap.get(idx) }
            if (have) {
                val f = File(dir(id), "$idx")
                if (!f.exists()) {
                    st.lock.withLock { st.bitmap.clear(idx) }
                    continue
                }
                val bytes = try {
                    f.readBytes()
                } catch (e: Exception) {
                    return null
                }
                if (inChunk >= bytes.size) return null
                val n = minOf(want, bytes.size - inChunk)
                return bytes.copyOfRange(inChunk, inChunk + n)
            }
            val now = System.currentTimeMillis()
            if (now >= nextNeed) {
                nextNeed = now + 600
                try {
                    onNeed(idx)
                } catch (_: Exception) {
                }
            }
            st.lock.withLock {
                try {
                    st.cond.await(120, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                }
            }
        }
        return null
    }

    fun cancel(id: String) {
        streams[id]?.let { st ->
            st.cancelled = true
            st.lock.withLock {
                try {
                    st.cond.signalAll()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun clear(id: String) {
        streams.remove(id)
        try {
            dir(id).deleteRecursively()
        } catch (_: Exception) {
        }
    }

    /** 清理除 keepId 外的所有分片目录与缓存 */
    fun clearAllExcept(keepId: String?) {
        streams.keys.filter { it != keepId }.forEach { streams.remove(it) }
        try {
            rootDir.listFiles()?.forEach { f ->
                if (f.isDirectory && f.name != keepId) f.deleteRecursively()
            }
        } catch (_: Exception) {
        }
    }
}

/** 发送端分片读取器：通过 content URI 随机读取 96KB 分片 */
class LiveChunkReader(private val ctx: Context, private val uri: Uri, private val fileSize: Long) {
    private var pfd: ParcelFileDescriptor? = null
    private var fis: FileInputStream? = null

    @Synchronized
    private fun ensureOpen(): Boolean {
        if (fis != null) return true
        return try {
            val d = ctx.contentResolver.openFileDescriptor(uri, "r") ?: return false
            pfd = d
            fis = FileInputStream(d.fileDescriptor)
            true
        } catch (e: Exception) {
            false
        }
    }

    @Synchronized
    fun readChunk(idx: Int): ByteArray? {
        if (!ensureOpen()) return null
        return try {
            val ch = fis!!.channel
            val off = idx.toLong() * LiveConst.CHUNK
            if (off >= fileSize) return null
            val len = minOf(LiveConst.CHUNK.toLong(), fileSize - off).toInt()
            if (len <= 0) return null
            ch.position(off)
            val buf = ByteBuffer.allocate(len)
            var read = 0
            while (read < len) {
                val n = ch.read(buf)
                if (n <= 0) break
                read += n
            }
            if (read <= 0) null else buf.array().copyOf(read)
        } catch (e: Exception) {
            null
        }
    }

    @Synchronized
    fun close() {
        try {
            fis?.close()
        } catch (_: Exception) {
        }
        try {
            pfd?.close()
        } catch (_: Exception) {
        }
        fis = null
        pfd = null
    }
}

/** ExoPlayer 的“实时同看”数据源：从分片缓存按偏移读取，数据没到时阻塞等待对方补发 */
@OptIn(UnstableApi::class)
class LiveStreamDataSource(private val repo: SpaceRepository) : BaseDataSource(false) {
    private var uri: Uri? = null
    private var pos = 0L
    private var end = Long.MAX_VALUE
    private var streamId = ""
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val room = repo.state.value.filmRoom
        streamId = room.videoId
        pos = dataSpec.position
        val size = room.videoSize
        end = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() && dataSpec.length > 0 -> dataSpec.position + dataSpec.length
            size > 0 -> size
            else -> Long.MAX_VALUE
        }
        opened = true
        bytesTransferred(0)
        return if (end == Long.MAX_VALUE) C.LENGTH_UNSET.toLong() else (end - pos)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!opened) return C.RESULT_END_OF_INPUT
        if (pos >= end) return C.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), end - pos, 128L * 1024L).toInt()
        val data = repo.streamReadAt(streamId, pos, want)
            ?: throw IOException("live-stream-timeout")
        System.arraycopy(data, 0, buffer, offset, data.size)
        pos += data.size
        bytesTransferred(data.size)
        return data.size
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        opened = false
    }
}

/**
 * 发送端：边播放边把本地视频按分片加密推给对方。
 * - 开头 + 结尾分片先发（mp4 的 moov 元数据常在末尾，提前发给对方才能立即解码）
 * - 之后跟随自己的播放进度保持约 15 秒的“预读量”
 * - 对方通过 lvneed / lvmiss 请求的分片优先补发
 */
class LiveVideoSender(
    private val repo: SpaceRepository,
    private val sendChunk: suspend (streamId: String, idx: Int, total: Int, data: ByteArray) -> Unit
) {
    private var job: Job? = null
    @Volatile var streamId: String = ""
        private set
    private var reader: LiveChunkReader? = null
    private var total = 0
    private var fileSize = 0L
    private val sentAt = HashMap<Int, Long>()
    private val urgent = ConcurrentLinkedQueue<Int>()
    private var seqNext = 0

    fun isActive(): Boolean = job?.isActive == true

    fun start(room: FilmRoomState) {
        if (isActive() && streamId == room.videoId) return
        stop()
        val ctx = repo.app
        val uri = try {
            Uri.parse(room.url)
        } catch (e: Exception) {
            repo.toasts.tryEmit("本地视频地址无效，请重新选择")
            return
        }
        val size = if (room.videoSize > 0) room.videoSize else try {
            ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
        } catch (e: Exception) {
            0L
        }
        if (size <= 0) {
            repo.toasts.tryEmit("本地视频无法读取，请重新选择")
            return
        }
        fileSize = size
        total = ((size + LiveConst.CHUNK - 1) / LiveConst.CHUNK).toInt()
        streamId = room.videoId
        reader = LiveChunkReader(ctx, uri, size)
        seqNext = 0
        synchronized(sentAt) { sentAt.clear() }
        urgent.clear()
        job = repo.scope.launch { runLoop() }
    }

    fun stop() {
        job?.cancel()
        job = null
        reader?.close()
        reader = null
        streamId = ""
        urgent.clear()
    }

    fun request(idx: Int) {
        if (streamId.isNotEmpty() && idx in 0 until total) urgent.add(idx)
    }

    fun requestRange(from: Int, to: Int) {
        if (streamId.isEmpty() || total <= 0) return
        val a = from.coerceIn(0, total - 1)
        val b = to.coerceIn(a, minOf(total - 1, a + 24))
        for (i in a..b) urgent.add(i)
    }

    private suspend fun sendIdx(idx: Int) {
        val r = reader ?: return
        val data = r.readChunk(idx) ?: return
        synchronized(sentAt) { sentAt[idx] = System.currentTimeMillis() }
        try {
            sendChunk(streamId, idx, total, data)
        } catch (_: Exception) {
        }
    }

    private suspend fun runLoop() {
        // 首包：开头 + 结尾（让对方的解码器尽快拿到 moov 并出第一帧）
        val head = (0 until minOf(6, total)).toList()
        val tail = ((total - 6).coerceAtLeast(0) until total).toList()
        for (i in (head + tail).distinct()) {
            sendIdx(i)
            delay(20)
        }
        seqNext = minOf(head.size, total)

        // 令牌桶限速：公共免费节点吃不下 4MB/s（以前 96KB/22ms），超了就丢包 → 对方卡 30 秒。
        // 起步 1.1MB/s（≈9Mbps），对方一直在催（urgent 多）就提速，长时间没人催就降速。
        var budget = 1_100_000.0
        var credit = 0.0
        var lastTick = System.currentTimeMillis()
        var lastUrgentAt = lastTick
        var lastProgressAt = lastTick
        while (job?.isActive == true) {
            val now = System.currentTimeMillis()
            credit += budget * (now - lastTick) / 1000.0
            lastTick = now
            credit = minOf(credit, budget * 0.35)   // 最多攒 350ms 的额度，避免一阵猛发

            // 1) 对方急需的分片（起播 / 拖动 / 丢包补发）：优先且不占预算
            var urgentSent = 0
            while (urgentSent < 6) {
                val i = urgent.poll() ?: break
                sendIdx(i)
                urgentSent++
                lastUrgentAt = now
            }
            if (urgentSent > 0) credit -= LiveConst.CHUNK * urgentSent / 2

            // 2) 跟随自己的播放进度做预读（并发度受令牌桶约束 → 平滑，不再「发一阵停一下」）
            if (credit >= LiveConst.CHUNK) {
                val pb = repo.livePlayback
                val posMs = pb?.posMs ?: 0L
                val durMs = pb?.durMs ?: 0L
                val playing = pb?.playing ?: false
                val bps = if (durMs > 0) fileSize * 1000.0 / durMs else 350_000.0
                val aheadMs = if (playing) 8_000L else 2_500L
                val targetIdx = (((posMs + aheadMs) / 1000.0 * bps) / LiveConst.CHUNK).toInt().coerceIn(0, total - 1)
                var sent = 0
                while (seqNext <= targetIdx && credit >= LiveConst.CHUNK && sent < 4) {
                    val i = seqNext
                    val last = synchronized(sentAt) { sentAt[i] ?: 0L }
                    if (last == 0L || now - last > 20_000) {
                        sendIdx(i)
                        credit -= LiveConst.CHUNK
                        sent++
                        lastProgressAt = now
                    }
                    seqNext++
                }
            }

            // 3) 自适应：被催得频繁 → 提速；长时间没人催 → 慢慢降速（把带宽让给照片/别的）
            if (now - lastUrgentAt < 2_000 && now - lastProgressAt < 2_000) {
                budget = minOf(budget * 1.06, 2_000_000.0)
            } else if (now - lastUrgentAt > 6_000) {
                budget = maxOf(budget * 0.94, 600_000.0)
            }
            delay(25)
        }
    }
}
