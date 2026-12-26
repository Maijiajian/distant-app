package com.ourspace.app.sync

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 基于 OkHttp WebSocket 的 MQTT 3.1.1 客户端：
 * - QoS0 发布 / 订阅 / 保留消息 / 遗嘱消息
 * - 心跳（PINGREQ / PINGRESP）与断线自动重连
 * - 重连后自动恢复订阅
 */
class MqttClient(
    private val url: String,
    private val clientId: String,
    private val willTopic: String? = null,
    private val willPayload: ByteArray? = null,
    private val willRetain: Boolean = true,
    private val keepAliveSec: Int = 45
) {
    interface Listener {
        fun onConnected()
        fun onDisconnected(reason: String)
        fun onMessage(topic: String, payload: ByteArray, retained: Boolean)
    }

    @Volatile
    var listener: Listener? = null

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val sched: ScheduledExecutorService = Executors.newScheduledThreadPool(2)
    private val lock = Any()
    private val topics = Collections.synchronizedSet(LinkedHashSet<String>())
    private val subsByPacketId = HashMap<Int, MutableList<String>>()
    private val packetIdGen = AtomicInteger(1)
    private val reader = MqttCodec.PacketReader()

    @Volatile private var ws: WebSocket? = null
    @Volatile private var connected = false
    @Volatile private var stopped = true
    @Volatile private var attempt = 0
    @Volatile private var lastPingResp = 0L
    private var reconnectTask: java.util.concurrent.ScheduledFuture<*>? = null

    fun start() {
        synchronized(lock) {
            if (!stopped) return
            stopped = false
            attempt = 0
            openSocket()
        }
    }

    fun stop() {
        synchronized(lock) {
            stopped = true
            reconnectTask?.cancel(false)
            reconnectTask = null
            connected = false
            try {
                ws?.send(MqttCodec.encodeDisconnect().toByteString())
                ws?.close(1000, "bye")
            } catch (_: Exception) {
            }
            ws = null
        }
    }

    fun isConnected(): Boolean = connected

    fun subscribe(topicsToAdd: Collection<String>) {
        synchronized(lock) {
            topics.addAll(topicsToAdd)
            if (connected) sendSubscribe(topicsToAdd.toList())
        }
    }

    fun unsubscribe(topicsToRemove: Collection<String>) {
        synchronized(lock) {
            topics.removeAll(topicsToRemove.toSet())
            val s = ws
            if (connected && s != null) {
                val pid = nextPacketId()
                s.send(MqttCodec.encodeUnsubscribe(pid, topicsToRemove.toList()).toByteString())
            }
        }
    }

    fun publish(topic: String, payload: ByteArray, retain: Boolean = false): Boolean {
        val s = ws ?: return false
        if (!connected) return false
        return try {
            s.send(MqttCodec.encodePublish(topic, payload, retain).toByteString())
        } catch (e: Exception) {
            false
        }
    }

    private fun nextPacketId(): Int {
        val id = packetIdGen.getAndIncrement()
        return (id and 0x7FFF).coerceAtLeast(1)
    }

    private fun sendSubscribe(list: List<String>) {
        val s = ws ?: return
        if (list.isEmpty()) return
        val pid = nextPacketId()
        synchronized(lock) { subsByPacketId[pid] = list.toMutableList() }
        s.send(MqttCodec.encodeSubscribe(pid, list).toByteString())
    }

    private fun openSocket() {
        val req = Request.Builder().url(url).header("Sec-WebSocket-Protocol", "mqtt").build()
        val sock = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(lock) {
                    if (stopped || ws !== webSocket) {
                        webSocket.close(1000, null)
                        return
                    }
                    val connect = MqttCodec.encodeConnect(
                        clientId = clientId,
                        keepAliveSec = keepAliveSec,
                        willTopic = willTopic,
                        willPayload = willPayload,
                        willRetain = willRetain
                    )
                    webSocket.send(connect.toByteString())
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                // MQTT over WS 应为二进制帧，忽略文本帧
            }

            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                if (ws !== webSocket) return
                val packets = reader.feed(bytes.toByteArray())
                for (p in packets) handlePacket(p)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (ws === webSocket) handleDrop("连接已关闭($code)")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (ws === webSocket) handleDrop("连接失败: ${t.javaClass.simpleName} ${t.message.orEmpty()}")
            }
        })
        synchronized(lock) { ws = sock }
    }

    private fun handlePacket(p: MqttCodec.InPacket) {
        when (p) {
            is MqttCodec.InPacket.ConnAck -> {
                if (p.returnCode == 0) {
                    connected = true
                    attempt = 0
                    lastPingResp = System.currentTimeMillis()
                    synchronized(lock) {
                        val all = topics.toList()
                        if (all.isNotEmpty()) sendSubscribe(all)
                    }
                    pingTicker?.cancel(false)
                    pingTicker = sched.scheduleAtFixedRate({
                        try {
                            pingLoop()
                        } catch (_: Exception) {
                        }
                    }, keepAliveSec * 500L, keepAliveSec * 500L, TimeUnit.MILLISECONDS)
                    listener?.onConnected()
                } else {
                    handleDrop("Broker 拒绝连接 code=${p.returnCode}")
                }
            }
            is MqttCodec.InPacket.Publish -> listener?.onMessage(p.topic, p.payload, p.retain)
            is MqttCodec.InPacket.PingResp -> lastPingResp = System.currentTimeMillis()
            is MqttCodec.InPacket.SubAck -> synchronized(lock) { subsByPacketId.remove(p.packetId) }
            else -> {}
        }
    }

    private var pingTicker: java.util.concurrent.ScheduledFuture<*>? = null

    private fun pingLoop() {
        if (!connected) {
            pingTicker?.cancel(false)
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastPingResp > keepAliveSec * 2200L) {
            handleDrop("心跳超时")
            return
        }
        val s = ws ?: return
        try {
            s.send(MqttCodec.encodePingreq().toByteString())
        } catch (_: Exception) {
        }
    }

    private fun handleDrop(reason: String) {
        val shouldNotify: Boolean
        synchronized(lock) {
            if (ws == null && !connected) return
            shouldNotify = connected || ws != null
            connected = false
            try {
                ws?.cancel()
            } catch (_: Exception) {
            }
            ws = null
            pingTicker?.cancel(false)
            if (!stopped && reconnectTask == null) {
                attempt++
                val delay = minOf(15_000L, 1000L * (1L shl minOf(attempt - 1, 4)))
                reconnectTask = sched.schedule({
                    synchronized(lock) {
                        reconnectTask = null
                        if (!stopped) openSocket()
                    }
                }, delay, TimeUnit.MILLISECONDS)
            }
        }
        if (shouldNotify) listener?.onDisconnected(reason)
    }
}
