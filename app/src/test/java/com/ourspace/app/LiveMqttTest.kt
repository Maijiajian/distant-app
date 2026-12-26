package com.ourspace.app

import com.ourspace.app.core.Crypto
import com.ourspace.app.core.Topics
import com.ourspace.app.data.AppJson
import com.ourspace.app.data.Msg
import com.ourspace.app.data.SharedState
import com.ourspace.app.data.Merge
import com.ourspace.app.sync.MqttClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 真实网络集成测试：通过公共 EMQX 节点，用两个独立等价的设备对象完成
 * 「A 发布加密状态 → B 收到并解密 → B 合并后回写 → A 收到合并结果」的完整回路。
 * 运行环境没有外网时会被自动跳过（不阻塞本地构建）。
 */
class LiveMqttTest {
    private val broker = "wss://broker.emqx.io:8084/mqtt"

    private fun waitConnected(c: MqttClient, timeoutMs: Long = 20000): Boolean {
        c.start()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (c.isConnected()) return true
            Thread.sleep(150)
        }
        return false
    }

    @Test
    fun twoDevicesSyncEncryptedStateThroughRealBroker() {
        val spaceId = Crypto.genSpaceId()
        val key = Crypto.genSpaceKey()
        val topic = Topics.state(spaceId)
        val run = Crypto.hex(Crypto.randomBytes(4))

        val a = MqttClient(broker, "os_test_a_$run")
        val b = MqttClient(broker, "os_test_b_$run")
        try {
            val bGot = CountDownLatch(1)
            val aGotMerged = CountDownLatch(1)
            val bStateRef = AtomicReference<SharedState?>(null)
            val aMergedRef = AtomicReference<SharedState?>(null)

            b.subscribe(listOf(topic))
            a.subscribe(listOf(topic))

            if (!waitConnected(a) || !waitConnected(b)) {
                println("SKIP: 当前网络无法连接公共 MQTT 节点，跳过集成测试")
                return
            }

            // A 本地状态：有消息 m1
            val stateA = SharedState(messages = listOf(Msg(id = "m1", from = "A", ts = 1, text = "想你了")))
            val encA = Crypto.encrypt(key, AppJson.encodeToString(SharedState.serializer(), stateA).toByteArray(), "state")

            // B 收到后解密 + 合并自己的 m2 → 回写
            b.listener = object : MqttClient.Listener {
                override fun onConnected() {}
                override fun onDisconnected(reason: String) {}
                override fun onMessage(t: String, payload: ByteArray, retained: Boolean) {
                    if (t != topic) return
                    val plain = Crypto.decrypt(key, payload, "state") ?: return
                    val remote = AppJson.decodeFromString(SharedState.serializer(), plain.toString(Charsets.UTF_8))
                    val mine = SharedState(messages = listOf(Msg(id = "m2", from = "B", ts = 2, text = "我也想你")))
                    val merged = Merge.merge(mine, remote)
                    bStateRef.set(merged)
                    bGot.countDown()
                    val encB = Crypto.encrypt(key, AppJson.encodeToString(SharedState.serializer(), merged).toByteArray(), "state")
                    b.publish(topic, encB, retain = false)
                }
            }
            a.listener = object : MqttClient.Listener {
                override fun onConnected() {}
                override fun onDisconnected(reason: String) {}
                override fun onMessage(t: String, payload: ByteArray, retained: Boolean) {
                    if (t != topic) return
                    val plain = Crypto.decrypt(key, payload, "state") ?: return
                    val remote = AppJson.decodeFromString(SharedState.serializer(), plain.toString(Charsets.UTF_8))
                    val merged = Merge.merge(stateA, remote)
                    if (merged.messages.size == 2) {
                        aMergedRef.set(merged)
                        aGotMerged.countDown()
                    }
                }
            }

            // 给订阅生效一点时间，然后 A 发布
            Thread.sleep(800)
            a.publish(topic, encA, retain = false)

            assertTrue("B 应该收到 A 的状态", bGot.await(15, TimeUnit.SECONDS))
            assertEquals(listOf("m1", "m2"), bStateRef.get()!!.messages.map { it.id }.sorted())

            assertTrue("A 应该收到 B 合并后的状态", aGotMerged.await(15, TimeUnit.SECONDS))
            val finalA = aMergedRef.get()!!
            assertEquals(2, finalA.messages.size)
            assertEquals(finalA, Merge.merge(finalA, bStateRef.get()!!)) // 两端收敛

            // 没有密钥的旁观者只能看到密文
            assertNotNull(encA)
            assertEquals(null, Crypto.decrypt(Crypto.genSpaceKey(), encA, "state"))
            // 清理保留消息
            a.publish(topic, Crypto.encrypt(key, "{}".toByteArray(), "state"), retain = true)
        } finally {
            a.stop()
            b.stop()
        }
    }
}
