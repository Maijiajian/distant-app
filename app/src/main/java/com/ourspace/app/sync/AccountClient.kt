package com.ourspace.app.sync

import com.ourspace.app.core.Crypto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 账号库的「网络层」：凭证包发布到 MQTT 保留主题 os/v1/acct/{hash}（只有密文），
 * 每次操作开一条短连接，拿到就走，不占用同步连接。
 */
class AccountClient {
    private fun newClient(): MqttClient =
        MqttClient(url = DEFAULT_BROKER, clientId = "os_acct_" + Crypto.hex(Crypto.randomBytes(4)))

    /** 读某个保留主题上的最后一条消息；没有就返回 null */
    suspend fun fetch(topic: String, timeoutMs: Long = 9000): String? = withContext(Dispatchers.IO) {
        val c = newClient()
        val got = CompletableDeferred<String>()
        c.listener = object : MqttClient.Listener {
            override fun onConnected() {
                c.subscribe(listOf(topic))
            }

            override fun onDisconnected(reason: String) {}

            override fun onMessage(t: String, payload: ByteArray, retained: Boolean) {
                if (t == topic && !got.isCompleted) got.complete(String(payload, Charsets.UTF_8))
            }
        }
        try {
            c.start()
            withTimeoutOrNull(timeoutMs) { got.await() }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { c.stop() }
        }
    }

    /** 发布（保留）一条消息：等连上再发，发完等一小会儿确保真的出去了 */
    suspend fun publish(topic: String, payload: String, timeoutMs: Long = 9000): Boolean = withContext(Dispatchers.IO) {
        val c = newClient()
        val up = CompletableDeferred<Boolean>()
        c.listener = object : MqttClient.Listener {
            override fun onConnected() {
                if (!up.isCompleted) up.complete(c.publish(topic, payload.toByteArray(Charsets.UTF_8), retain = true))
            }

            override fun onDisconnected(reason: String) {}

            override fun onMessage(t: String, payload: ByteArray, retained: Boolean) {}
        }
        try {
            c.start()
            val ok = withTimeoutOrNull(timeoutMs) { up.await() } ?: false
            if (ok) delay(400)
            ok
        } catch (e: Exception) {
            false
        } finally {
            runCatching { c.stop() }
        }
    }

    /**
     * 发布并**读回校验**：公共节点偶尔会把保留消息吞掉（发出去 0 报错但节点上没落），
     * 只发一次的话换手机登录就找不到凭证包了。这里发完就订阅回读，不一致就重发，最多试 tries 次。
     */
    suspend fun publishVerified(topic: String, payload: String, tries: Int = 3): Boolean {
        repeat(tries) {
            if (publish(topic, payload)) {
                delay(600)
                val back = fetch(topic, 6000)
                if (back == payload) return true
            }
            delay(900)
        }
        return false
    }

    companion object {
        const val DEFAULT_BROKER = "wss://broker.emqx.io:8084/mqtt"
    }
}
