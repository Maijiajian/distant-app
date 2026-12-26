package com.ourspace.app

import com.ourspace.app.core.Crypto
import com.ourspace.app.data.AppJson
import com.ourspace.app.data.BindPayload
import com.ourspace.app.data.JoinResponse
import com.ourspace.app.data.Profile
import com.ourspace.app.data.SharedMeta
import com.ourspace.app.data.SharedState
import com.ourspace.app.data.Msg
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test
import java.io.File
import java.security.KeyFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

/**
 * 生成「Java(Android 端) 加密 → JS(网页端) 解密」的互通测试向量，
 * 供 Node 脚本 web-interop-test.js 验证网页版的 WebCrypto 实现与 App 完全兼容。
 * 输出到 E:\异地软件\web\interop-vector.json
 */
class WebInteropVectorTest {
    private fun b64u(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

    @Test
    fun generateVectorForWeb() {
        // 1) 状态加密向量
        val stateKey = Crypto.genSpaceKey()
        val state = SharedState(
            meta = SharedMeta(spaceName = "互通测试的小屋", togetherSince = "2024-05-20", updatedAt = 1),
            messages = listOf(Msg(id = "m1", from = "A", ts = 1, text = "来自 Android 的问候 你好 🐰")),
            profiles = mapOf("A" to Profile(userId = "A", nickname = "兔兔", updatedAt = 1))
        )
        val statePlain = AppJson.encodeToString(SharedState.serializer(), state).toByteArray()
        val stateCipher = Crypto.encrypt(stateKey, statePlain, "state")

        // 2) 绑定握手向量：模拟「JS 作为加入方生成 ECDH 密钥（这里用 Java 生成等价密钥对）→ Android 邀请方 approveJoin → JS 解密」
        val joiner = Crypto.genEcKey()
        val inviter = Crypto.genEcKey()
        val shared = Crypto.ecdh(inviter.priv, joiner.pub)
        val respNonce = Crypto.randomBytes(16)
        val sessionKey = Crypto.hkdf(shared, respNonce, "ourspace-bind-v1", 32)
        val bind = BindPayload(
            spaceId = Crypto.genSpaceId(),
            spaceKey = b64u(Crypto.genSpaceKey()),
            inviter = Profile(userId = "INVITER1", nickname = "猫猫", avatar = "cat", updatedAt = 5),
            meta = SharedMeta(spaceName = "互通小屋", togetherSince = "2024-05-20", updatedAt = 5),
            ts = 123456789
        )
        val bindPlain = AppJson.encodeToString(BindPayload.serializer(), bind).toByteArray()
        val bindCipher = Crypto.encrypt(sessionKey, bindPlain, "bind-v1")
        val resp = JoinResponse(ok = true, ecdhPub = b64u(inviter.pub), nonce = b64u(respNonce), payload = b64u(bindCipher))

        val vec = buildJsonObject {
            put("stateKeyB64", b64u(stateKey))
            put("stateCipherB64", b64u(stateCipher))
            put("joinerPrivPkcs8B64", b64u(joiner.priv.encoded))
            put("inviterPubSpkiB64", b64u(inviter.pub))
            put("respNonceB64", b64u(respNonce))
            put("respJson", AppJson.encodeToString(JoinResponse.serializer(), resp))
            put("expectSpaceId", bind.spaceId)
            put("expectSpaceKeyB64", bind.spaceKey)
            put("expectInviterNick", bind.inviter.nickname)
        }
        val out = File("E:/异地软件/web/interop-vector.json")
        out.parentFile?.mkdirs()
        out.writeText(vec.toString())
        println("VECTOR WRITTEN: ${out.absolutePath}")
    }
}
