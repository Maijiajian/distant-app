package com.ourspace.app

import com.ourspace.app.core.Crypto
import com.ourspace.app.core.Geo
import com.ourspace.app.core.Topics
import com.ourspace.app.data.Anniv
import com.ourspace.app.data.FilmRecord
import com.ourspace.app.data.FilmRoomState
import com.ourspace.app.data.Merge
import com.ourspace.app.data.Msg
import com.ourspace.app.data.Profile
import com.ourspace.app.data.SharedMeta
import com.ourspace.app.data.SharedState
import com.ourspace.app.sync.MqttCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {

    // ---------------- 加密 ----------------

    @Test
    fun aesGcmRoundTripAndTamperDetection() {
        val key = Crypto.genSpaceKey()
        val plain = "你好 OurSpace 💗".toByteArray()
        val enc = Crypto.encrypt(key, plain, "state")
        assertArrayEquals(plain, Crypto.decrypt(key, enc, "state"))
        // 错误的 AAD 必须解密失败
        assertNull(Crypto.decrypt(key, enc, "presence"))
        // 篡改密文必须失败
        val tampered = enc.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 1).toByte()
        assertNull(Crypto.decrypt(key, tampered, "state"))
        // 错误密钥必须失败
        assertNull(Crypto.decrypt(Crypto.genSpaceKey(), enc, "state"))
    }

    @Test
    fun bindHandshakeDerivesSameSessionKey() {
        // 模拟绑定握手：加入方 B 生成临时 ECDH 密钥 → A 用自己临时密钥 + B 公钥算共享密钥 → B 用自己私钥 + A 公钥算共享密钥
        val bKey = Crypto.genEcKey()
        val aKey = Crypto.genEcKey()
        val bNonce = Crypto.randomBytes(16)
        val aSession = Crypto.hkdf(Crypto.ecdh(aKey.priv, bKey.pub), bNonce, "ourspace-bind-v1", 32)
        val bSession = Crypto.hkdf(Crypto.ecdh(bKey.priv, aKey.pub), bNonce, "ourspace-bind-v1", 32)
        assertArrayEquals(aSession, bSession)

        val payload = "{\"spaceId\":\"abc\",\"spaceKey\":\"xxx\"}".toByteArray()
        val cipher = Crypto.encrypt(aSession, payload, "bind-v1")
        assertArrayEquals(payload, Crypto.decrypt(bSession, cipher, "bind-v1"))

        // 第三方（不知道 ECDH 私钥）无法解出 payload
        val eve = Crypto.genEcKey()
        val eveSession = Crypto.hkdf(Crypto.ecdh(eve.priv, aKey.pub), bNonce, "ourspace-bind-v1", 32)
        assertNull(Crypto.decrypt(eveSession, cipher, "bind-v1"))
    }

    @Test
    fun inviteCodeNormalizationAndTopics() {
        val code = Crypto.genInviteCode()
        assertEquals("XXXX-XXXX".length, code.length)
        val norm = Crypto.normalizeInviteCode(code)
        assertEquals(8, norm.length)
        // 大小写、横杠、空格都能归一化成同一个码
        assertEquals(norm, Crypto.normalizeInviteCode(code.lowercase().replace("-", " ")))
        // 邀请主题只由归一化后的码决定，且不能从主题反推出邀请码
        assertEquals(Topics.invite(code), Topics.invite(norm))
        assertFalse(Topics.invite(code).contains(norm))
        assertNotEquals(Topics.invite(code), Topics.invite(Crypto.genInviteCode()))
    }

    @Test
    fun extractInviteCodeFromLinkAndShareText() {
        val code = "ABCD-EFGH"
        val norm = "ABCDEFGH"
        // 纯邀请码 / 小写 / 无横杠
        assertEquals(norm, Crypto.extractInviteCode(code))
        assertEquals(norm, Crypto.extractInviteCode("abcdefgh"))
        // 网页邀请链接（?invite=）与 App 二维码链接（?code=）
        assertEquals(norm, Crypto.extractInviteCode("https://maijiajian.github.io/distant-app/?invite=ABCD-EFGH"))
        assertEquals(norm, Crypto.extractInviteCode("ourspace://invite?code=ABCDEFGH"))
        // 微信式分享文案里夹带的邀请码
        assertEquals(norm, Crypto.extractInviteCode("打开 App 选「我有邀请码」输入：ABCD-EFGH （24 小时内有效哦）"))
        // 非法内容返回空/不足 8 位（不会被链接里的其他字母干扰）
        assertEquals("", Crypto.extractInviteCode(""))
        assertEquals(norm, Crypto.extractInviteCode("https://example.com/x?invite=abcd efgh"))
    }

    // ---------------- 状态合并（CRDT） ----------------

    private fun base() = SharedState(
        meta = SharedMeta(spaceName = "小屋", togetherSince = "2024-01-01", updatedAt = 10),
        profiles = mapOf("A" to Profile(userId = "A", nickname = "兔兔", updatedAt = 10)),
        messages = listOf(Msg(id = "m1", from = "A", ts = 100, text = "早")),
        anniversaries = listOf(Anniv(id = "a1", title = "生日", date = "05-20", updatedAt = 10)),
        filmRoom = FilmRoomState(version = 1, title = "电影1", active = true)
    )

    @Test
    fun filmEndedByMergesAsUnion() {
        // 各看各的「看完了」：并发合并后两人的 id 都要保留，否则永远等不到「双方都看完」
        val a = base().copy(filmRoom = FilmRoomState(active = true, version = 5, updatedAt = 100, ended = true, endedBy = listOf("A")))
        val b = base().copy(filmRoom = FilmRoomState(active = true, version = 4, updatedAt = 90, ended = true, endedBy = listOf("B")))
        val ab = Merge.merge(a, b)
        assertEquals(listOf("A", "B"), ab.filmRoom.endedBy)
        assertEquals(ab, Merge.merge(b, a))
        assertEquals(ab.filmRoom.endedBy, Merge.merge(b, a).filmRoom.endedBy)
        // 重复合并同一份状态不会把 id 加两遍
        assertEquals(listOf("A", "B"), Merge.merge(ab, b).filmRoom.endedBy.sorted())
    }

    @Test
    fun mergeIsCommutativeAndIdempotent() {
        val a = base().copy(
            messages = listOf(Msg(id = "m1", from = "A", ts = 100, text = "早"), Msg(id = "m2", from = "A", ts = 200, text = "晚安")),
            profiles = mapOf("A" to Profile(userId = "A", nickname = "兔兔A", updatedAt = 20)),
            filmRoom = FilmRoomState(version = 3, title = "电影1", playing = true, posMs = 5000, anchorTs = 999, actor = "A")
        )
        val b = base().copy(
            messages = listOf(Msg(id = "m1", from = "A", ts = 100, text = "早"), Msg(id = "m3", from = "B", ts = 300, text = "早安")),
            profiles = mapOf("B" to Profile(userId = "B", nickname = "猫猫", updatedAt = 15)),
            filmRoom = FilmRoomState(version = 2, title = "电影1", playing = false, posMs = 1000, actor = "B")
        )
        val ab = Merge.merge(a, b)
        val ba = Merge.merge(b, a)
        assertEquals(ab, ba) // 交换律：两个设备任意顺序合并结果一致
        assertEquals(Merge.merge(ab, a), ab) // 幂等律
        assertEquals(listOf("m1", "m2", "m3"), ab.messages.map { it.id })
        assertEquals("兔兔A", ab.profiles["A"]?.nickname)
        assertEquals("猫猫", ab.profiles["B"]?.nickname)
        // 观影房间取 version 更高的
        assertEquals(3, ab.filmRoom.version)
        assertTrue(ab.filmRoom.playing)
        assertEquals("A", ab.filmRoom.actor)
    }

    @Test
    fun mergeRespectsTombstonesAndLww() {
        val old = base().copy(photos = emptyList(), anniversaries = listOf(Anniv(id = "x", title = "旧", updatedAt = 10)))
        val deleted = old.copy(
            anniversaries = listOf(Anniv(id = "x", title = "旧", updatedAt = 50, deleted = true)),
            tombstones = listOf(com.ourspace.app.data.Tombstone("anniv:x", 50))
        )
        val merged = Merge.merge(old, deleted)
        assertTrue(merged.anniversaries.isEmpty()) // 删除标记生效
        val resurrect = Merge.merge(merged, old)
        assertTrue(resurrect.anniversaries.isEmpty()) // 旧数据不会让已删除的东西复活

        val metaNew = base().copy(meta = SharedMeta(spaceName = "新名字", updatedAt = 99))
        assertEquals("新名字", Merge.merge(base(), metaNew).meta.spaceName)
        assertEquals("新名字", Merge.merge(metaNew, base()).meta.spaceName) // 参数顺序反过来，仍然是更新的赢
    }

    @Test
    fun unbindFlagIsSticky() {
        val unbound = base().copy(unbound = true, unboundAt = 1000)
        val merged = Merge.merge(base(), unbound)
        assertTrue(merged.unbound)
        assertEquals(1000, merged.unboundAt)
        assertTrue(Merge.merge(unbound, base()).unbound)
    }

    @Test
    fun filmRatingsFromBothSidesSurviveMerge() {
        // 同一天同一部片：两边各自打分，谁的 updatedAt 新都不能把对方的分盖掉
        val fromA = base().copy(filmHistory = listOf(FilmRecord(
            id = "fh_1", title = "一起看的片", date = "2027-01-01", ts = 10, updatedAt = 100,
            scores = mapOf("A" to 5), notes = mapOf("A" to "超好看"), frame = "frm_fh_1", watchedBoth = true
        )))
        val fromB = base().copy(filmHistory = listOf(FilmRecord(
            id = "fh_1", title = "一起看的片", date = "2027-01-01", ts = 10, updatedAt = 200,
            scores = mapOf("B" to 3), notes = mapOf("B" to "有点长")
        )))
        for (merged in listOf(Merge.merge(fromA, fromB), Merge.merge(fromB, fromA))) {
            val rec = merged.filmHistory.single()
            assertEquals(5, rec.scores["A"])
            assertEquals(3, rec.scores["B"])
            assertEquals("超好看", rec.notes["A"])
            assertEquals("有点长", rec.notes["B"])
            assertEquals("frm_fh_1", rec.frame)
            assertTrue(rec.watchedBoth)
        }
    }

    @Test
    fun messageListIsBounded() {
        val many = (1..400).map { Msg(id = "id$it", from = "A", ts = it.toLong(), text = "t$it") }
        val merged = Merge.merge(base(), base().copy(messages = many))
        assertEquals(Merge.MAX_MESSAGES, merged.messages.size)
        assertEquals("id400", merged.messages.last().id)
    }

    // ---------------- MQTT 报文编解码 ----------------

    @Test
    fun mqttCodecEncodesAndParsesPublish() {
        val payload = ByteArray(300) { it.toByte() }
        val packet = MqttCodec.encodePublish("os/v1/s/abc/state", payload, retain = true)
        val reader = MqttCodec.PacketReader()
        // 模拟分片到达
        val p1 = reader.feed(packet.copyOfRange(0, 10))
        val p2 = reader.feed(packet.copyOfRange(10, packet.size))
        val all = p1 + p2
        assertEquals(1, all.size)
        val pub = all[0] as MqttCodec.InPacket.Publish
        assertEquals("os/v1/s/abc/state", pub.topic)
        assertTrue(pub.retain)
        assertArrayEquals(payload, pub.payload)
    }

    @Test
    fun mqttCodecParsesConnAckAndSubAck() {
        val reader = MqttCodec.PacketReader()
        val connack = reader.feed(byteArrayOf(0x20, 0x02, 0x00, 0x00))
        assertEquals(0, (connack[0] as MqttCodec.InPacket.ConnAck).returnCode)
        val suback = reader.feed(byteArrayOf(0x90.toByte(), 0x03, 0x00, 0x07, 0x00))
        val s = suback[0] as MqttCodec.InPacket.SubAck
        assertEquals(7, s.packetId)
        assertEquals(listOf(0), s.codes)
    }

    @Test
    fun connectPacketPrettyStable() {
        val c = MqttCodec.encodeConnect(
            clientId = "os_test", keepAliveSec = 45,
            willTopic = "os/v1/s/x/p/u", willPayload = byteArrayOf(1, 2, 3), willRetain = true
        )
        assertEquals(1, (c[0].toInt() shr 4) and 0x0F)
        assertTrue(c.size > 20)
    }

    // ---------------- 距离 ----------------

    @Test
    fun haversineDistanceIsReasonable() {
        // 北京 → 上海 约 1067 km
        val d = Geo.distanceKm(39.9042, 116.4074, 31.2304, 121.4737)
        assertTrue("distance=$d", d in 1050.0..1090.0)
        assertEquals(0.0, Geo.distanceKm(30.0, 120.0, 30.0, 120.0), 0.0001)
    }
}
