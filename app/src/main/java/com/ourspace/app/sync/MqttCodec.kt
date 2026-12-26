package com.ourspace.app.sync

import java.io.ByteArrayOutputStream

/**
 * 极简 MQTT 3.1.1 报文编解码（仅 QoS0 + 保留消息 + 遗嘱消息），用于通过 WebSocket 连接公共 MQTT Broker。
 * 只实现本项目需要的报文，避免引入重型 MQTT 库。
 */
object MqttCodec {
    private const val TYPE_CONNECT = 1
    private const val TYPE_CONNACK = 2
    private const val TYPE_PUBLISH = 3
    private const val TYPE_SUBSCRIBE = 8
    private const val TYPE_SUBACK = 9
    private const val TYPE_UNSUBSCRIBE = 10
    private const val TYPE_UNSUBACK = 11
    private const val TYPE_PINGREQ = 12
    private const val TYPE_PINGRESP = 13
    private const val TYPE_DISCONNECT = 14

    sealed class InPacket {
        data class ConnAck(val returnCode: Int, val sessionPresent: Boolean) : InPacket()
        data class Publish(val topic: String, val payload: ByteArray, val retain: Boolean) : InPacket()
        data class SubAck(val packetId: Int, val codes: List<Int>) : InPacket()
        data class UnsubAck(val packetId: Int) : InPacket()
        object PingResp : InPacket()
        data class Other(val type: Int) : InPacket()
    }

    private fun writeString(out: ByteArrayOutputStream, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        out.write((b.size shr 8) and 0xFF)
        out.write(b.size and 0xFF)
        out.write(b)
    }

    private fun writeRemainingLength(out: ByteArrayOutputStream, len: Int) {
        var x = len
        do {
            var b = x and 0x7F
            x = x ushr 7
            if (x > 0) b = b or 0x80
            out.write(b)
        } while (x > 0)
    }

    private fun packet(type: Int, flags: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(body.size + 5)
        out.write((type shl 4) or (flags and 0x0F))
        writeRemainingLength(out, body.size)
        out.write(body)
        return out.toByteArray()
    }

    fun encodeConnect(
        clientId: String,
        keepAliveSec: Int,
        willTopic: String? = null,
        willPayload: ByteArray? = null,
        willRetain: Boolean = false,
        username: String? = null,
        password: String? = null
    ): ByteArray {
        val body = ByteArrayOutputStream()
        writeString(body, "MQTT")
        body.write(4) // protocol level 3.1.1
        var flags = 0x02 // clean session
        if (willTopic != null && willPayload != null) {
            flags = flags or 0x04
            if (willRetain) flags = flags or 0x20
        }
        if (username != null) flags = flags or 0x80
        if (password != null) flags = flags or 0x40
        body.write(flags)
        body.write((keepAliveSec shr 8) and 0xFF)
        body.write(keepAliveSec and 0xFF)
        writeString(body, clientId)
        if (willTopic != null && willPayload != null) {
            writeString(body, willTopic)
            body.write((willPayload.size shr 8) and 0xFF)
            body.write(willPayload.size and 0xFF)
            body.write(willPayload)
        }
        if (username != null) writeString(body, username)
        if (password != null) writeString(body, password)
        return packet(TYPE_CONNECT, 0, body.toByteArray())
    }

    fun encodePublish(topic: String, payload: ByteArray, retain: Boolean = false): ByteArray {
        val body = ByteArrayOutputStream()
        writeString(body, topic)
        body.write(payload)
        return packet(TYPE_PUBLISH, if (retain) 0x01 else 0x00, body.toByteArray())
    }

    fun encodeSubscribe(packetId: Int, topics: List<String>): ByteArray {
        val body = ByteArrayOutputStream()
        body.write((packetId shr 8) and 0xFF)
        body.write(packetId and 0xFF)
        topics.forEach { t ->
            writeString(body, t)
            body.write(0) // QoS 0
        }
        return packet(TYPE_SUBSCRIBE, 0x02, body.toByteArray())
    }

    fun encodeUnsubscribe(packetId: Int, topics: List<String>): ByteArray {
        val body = ByteArrayOutputStream()
        body.write((packetId shr 8) and 0xFF)
        body.write(packetId and 0xFF)
        topics.forEach { writeString(body, it) }
        return packet(TYPE_UNSUBSCRIBE, 0x02, body.toByteArray())
    }

    fun encodePingreq(): ByteArray = byteArrayOf(((TYPE_PINGREQ shl 4)).toByte(), 0)
    fun encodeDisconnect(): ByteArray = byteArrayOf(((TYPE_DISCONNECT shl 4)).toByte(), 0)

    private fun readString(buf: ByteArray, pos: Int): Pair<String, Int> {
        val len = ((buf[pos].toInt() and 0xFF) shl 8) or (buf[pos + 1].toInt() and 0xFF)
        val s = String(buf, pos + 2, len, Charsets.UTF_8)
        return s to (pos + 2 + len)
    }

    /** 增量解析：喂入 WebSocket 帧（可能含半个或多个报文），返回完整报文列表 */
    class PacketReader {
        private var buf = ByteArray(0)

        fun feed(data: ByteArray): List<InPacket> {
            buf += data
            val out = ArrayList<InPacket>()
            var offset = 0
            while (true) {
                if (buf.size - offset < 2) break
                val type = (buf[offset].toInt() shr 4) and 0x0F
                val flags = buf[offset].toInt() and 0x0F
                var multiplier = 1
                var remLen = 0
                var p = offset + 1
                var complete = false
                while (p < buf.size && p - offset <= 5) {
                    val b = buf[p].toInt() and 0xFF
                    remLen += (b and 0x7F) * multiplier
                    multiplier *= 128
                    p++
                    if (b and 0x80 == 0) {
                        complete = true
                        break
                    }
                }
                if (!complete) break
                val total = (p - offset) + remLen
                if (buf.size - offset < total) break
                val body = buf.copyOfRange(p, p + remLen)
                parse(type, flags, body)?.let { out.add(it) }
                offset += total
            }
            if (offset > 0) buf = buf.copyOfRange(offset, buf.size)
            return out
        }

        private fun parse(type: Int, flags: Int, body: ByteArray): InPacket? {
            return when (type) {
                TYPE_CONNACK -> InPacket.ConnAck(
                    returnCode = if (body.size >= 2) body[1].toInt() and 0xFF else 0xFF,
                    sessionPresent = body.isNotEmpty() && (body[0].toInt() and 0x01) == 1
                )
                TYPE_PUBLISH -> {
                    if (body.size < 2) return null
                    val (topic, pos) = readString(body, 0)
                    val qos = (flags shr 1) and 0x03
                    var payloadStart = pos
                    if (qos > 0) payloadStart += 2
                    if (payloadStart > body.size) return null
                    InPacket.Publish(
                        topic = topic,
                        payload = body.copyOfRange(payloadStart, body.size),
                        retain = (flags and 0x01) == 1
                    )
                }
                TYPE_SUBACK -> {
                    if (body.size < 3) return null
                    val pid = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
                    val codes = body.copyOfRange(2, body.size).map { it.toInt() and 0xFF }
                    InPacket.SubAck(pid, codes)
                }
                TYPE_UNSUBACK -> {
                    if (body.size < 2) return null
                    InPacket.UnsubAck(((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF))
                }
                TYPE_PINGRESP -> InPacket.PingResp
                else -> InPacket.Other(type)
            }
        }
    }
}
