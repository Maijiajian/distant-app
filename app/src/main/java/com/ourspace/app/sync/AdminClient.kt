package com.ourspace.app.sync

import android.util.Log
import com.ourspace.app.core.Crypto
import com.ourspace.app.core.Topics
import com.ourspace.app.data.AdminRegInfo
import com.ourspace.app.data.AppJson
import com.ourspace.app.data.RoomMsg
import com.ourspace.app.data.SharedState
import com.ourspace.app.data.SpaceAdmin
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * App 端的管理后台：自己单独连一条 MQTT 连接
 * - 订阅 os/v1/admin/reg/+ 拿所有登记过的空间（用管理口令解密）
 * - 选中某个空间后订阅它的 state（保留消息）与 b/# 照片分片
 * - 照片本体不在服务器上：向空间发 blobreq，等在线设备发来分片再解密
 */
class AdminClient(private val cacheDir: File) {
    val connected = MutableStateFlow(false)
    val spaces = MutableStateFlow<Map<String, AdminRegInfo>>(emptyMap())
    val states = MutableStateFlow<Map<String, SharedState>>(emptyMap())
    val photos = MutableStateFlow<Map<String, File>>(emptyMap())
    val regFail = MutableStateFlow(0)
    val selected = MutableStateFlow<String?>(null)

    private var client: MqttClient? = null
    private var pwd: String = ""
    private val asm = HashMap<String, Asm>()
    private val reqAt = ConcurrentHashMap<String, Long>()
    private val subscribed = HashSet<String>()

    private class Asm(val total: Int) {
        val parts = arrayOfNulls<ByteArray>(total)
        var have = 0
    }

    fun connect(brokerUrl: String, password: String) {
        stop()
        pwd = password
        spaces.value = emptyMap()
        states.value = emptyMap()
        photos.value = emptyMap()
        regFail.value = 0
        selected.value = null
        val c = MqttClient(url = brokerUrl, clientId = "os_admin_" + Crypto.hex(Crypto.randomBytes(4)))
        c.subscribe(listOf(SpaceAdmin.REG_TOPIC_WILDCARD))
        c.listener = object : MqttClient.Listener {
            override fun onConnected() { connected.value = true }
            override fun onDisconnected(reason: String) { connected.value = false }
            override fun onMessage(topic: String, payload: ByteArray, retained: Boolean) { handle(topic, payload) }
        }
        client = c
        c.start()
    }

    fun stop() {
        try { client?.stop() } catch (_: Exception) { }
        client = null
        connected.value = false
        subscribed.clear()
        synchronized(asm) { asm.clear() }
    }

    fun select(sid: String) {
        selected.value = sid
        val info = spaces.value[sid] ?: return
        ensureSubscribed(sid)
        requestMissing()
        info.let { }
    }

    private fun ensureSubscribed(sid: String) {
        if (sid.isEmpty()) return
        val list = listOf(Topics.state(sid), "os/v1/s/$sid/b/#")
        val toAdd = list.filter { subscribed.add(it) }
        if (toAdd.isNotEmpty()) client?.subscribe(toAdd)
    }

    /** 把选中空间里还没拿到的照片向在线设备要一遍（调用方可以每几秒调一次） */
    fun requestMissing() {
        val sid = selected.value ?: return
        val info = spaces.value[sid] ?: return
        val st = states.value[sid] ?: return
        val key = try { Crypto.b64d(info.key) } catch (e: Exception) { return }
        val c = client ?: return
        if (!c.isConnected()) return
        val now = System.currentTimeMillis()
        st.photos.filter { !it.deleted }.forEach { p ->
            val pk = "$sid|${p.id}"
            if (photos.value.containsKey(pk)) return@forEach
            if (now - (reqAt[pk] ?: 0L) < 5_000L) return@forEach
            reqAt[pk] = now
            val msg = RoomMsg(type = "blobreq", from = "admin", ts = now, text = "", extra = p.id)
            val enc = Crypto.encrypt(key, AppJson.encodeToString(RoomMsg.serializer(), msg).toByteArray(), "room")
            c.publish(Topics.room(sid), enc, retain = false)
        }
    }

    private fun handle(topic: String, payload: ByteArray) {
        try {
            if (topic.startsWith("os/v1/admin/reg/")) {
                val sid = topic.removePrefix("os/v1/admin/reg/")
                if (sid.isEmpty() || sid.contains('/')) return
                val info = SpaceAdmin.decryptReg(pwd, payload)
                if (info == null) {
                    regFail.value = regFail.value + 1
                    return
                }
                val id = info.spaceId.ifEmpty { sid }
                spaces.value = spaces.value + (id to info)
                regFail.value = 0
                ensureSubscribed(id)
                return
            }
            val m = SBLOB.find(topic) ?: return
            val sid = m.groupValues[1]
            val info = spaces.value[sid] ?: return
            val key = try { Crypto.b64d(info.key) } catch (e: Exception) { return }
            if (m.groupValues[2] == "state") {
                val plain = Crypto.decrypt(key, payload, "state") ?: return
                val st = try {
                    AppJson.decodeFromString(SharedState.serializer(), plain.toString(Charsets.UTF_8))
                } catch (e: Exception) { return }
                states.value = states.value + (sid to st)
                if (selected.value == sid) requestMissing()
                return
            }
            val blobId = m.groupValues[3]
            val idx = m.groupValues[4].toIntOrNull() ?: return
            val pk = "$sid|$blobId"
            if (photos.value.containsKey(pk)) return
            val dec = Crypto.decrypt(key, payload, "blob|$blobId|$idx") ?: return
            if (dec.size < 3) return
            val total = ((dec[0].toInt() and 0xFF) shl 8) or (dec[1].toInt() and 0xFF)
            if (total <= 0 || total > 60000) return
            val data = dec.copyOfRange(2, dec.size)
            val a = synchronized(asm) {
                val cur = asm[pk]
                if (cur == null || cur.total != total) Asm(total).also { asm[pk] = it } else cur
            }
            synchronized(a) {
                if (a.parts[idx] == null) {
                    a.parts[idx] = data
                    a.have++
                }
            }
            if (a.have == a.total) {
                val out = ByteArrayOutputStream()
                for (i in 0 until a.total) out.write(a.parts[i] ?: ByteArray(0))
                val f = File(cacheDir, "adm_$blobId.jpg")
                f.parentFile?.mkdirs()
                f.writeBytes(out.toByteArray())
                synchronized(asm) { asm.remove(pk) }
                photos.value = photos.value + (pk to f)
            }
        } catch (e: Exception) {
            Log.w("AdminClient", "handle $topic", e)
        }
    }

    private companion object {
        val SBLOB = Regex("^os/v1/s/([^/]+)/(state|b/([^/]+)/(\\d+))$")
    }
}
