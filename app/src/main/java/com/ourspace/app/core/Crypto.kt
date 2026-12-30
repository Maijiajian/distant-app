package com.ourspace.app.core

import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 端到端加密工具：AES-256-GCM / ECDH(P-256) / HKDF-SHA256。全部使用标准 JCA，无第三方加密库。 */
object Crypto {
    private val rnd = SecureRandom()
    private const val NONCE_LEN = 12
    private const val TAG_BITS = 128
    private const val INVITE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { rnd.nextBytes(it) }

    fun b64(e: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(e)
    fun b64d(s: String): ByteArray = Base64.getUrlDecoder().decode(s)

    fun sha256(d: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(d)
    fun sha256Hex(s: String): String = hex(sha256(s.toByteArray(Charsets.UTF_8)))
    fun hex(d: ByteArray): String = d.joinToString("") { "%02x".format(it) }
    fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { i ->
        ((Character.digit(s[i * 2], 16) shl 4) or Character.digit(s[i * 2 + 1], 16)).toByte()
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(data)
    }

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, len: Int = 32): ByteArray {
        val prk = hmacSha256(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        val out = ByteArray(len)
        var t = ByteArray(0)
        var i = 1
        var pos = 0
        while (pos < len) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info.toByteArray(Charsets.UTF_8))
            mac.update(i.toByte())
            t = mac.doFinal()
            val n = minOf(len - pos, t.size)
            System.arraycopy(t, 0, out, pos, n)
            pos += n
            i++
        }
        return out
    }

    /** 密文格式：ver(1)=0x01 | nonce(12) | ciphertext+GCM tag */
    fun encrypt(key: ByteArray, plain: ByteArray, aad: String): ByteArray {
        val nonce = randomBytes(NONCE_LEN)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        c.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val ct = c.doFinal(plain)
        return ByteArray(1 + NONCE_LEN + ct.size).also {
            it[0] = 1
            System.arraycopy(nonce, 0, it, 1, NONCE_LEN)
            System.arraycopy(ct, 0, it, 1 + NONCE_LEN, ct.size)
        }
    }

    fun decrypt(key: ByteArray, blob: ByteArray, aad: String): ByteArray? {
        if (blob.size < 1 + NONCE_LEN + 16 || blob[0].toInt() != 1) return null
        return try {
            val nonce = blob.copyOfRange(1, 1 + NONCE_LEN)
            val ct = blob.copyOfRange(1 + NONCE_LEN, blob.size)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            c.updateAAD(aad.toByteArray(Charsets.UTF_8))
            c.doFinal(ct)
        } catch (e: Exception) {
            null
        }
    }

    class EcKey(val pub: ByteArray, val priv: PrivateKey)

    fun genEcKey(): EcKey {
        val g = KeyPairGenerator.getInstance("EC")
        g.initialize(ECGenParameterSpec("secp256r1"), rnd)
        val kp = g.generateKeyPair()
        return EcKey(kp.public.encoded, kp.private)
    }

    fun ecdh(priv: PrivateKey, peerPubX509: ByteArray): ByteArray {
        val kf = KeyFactory.getInstance("EC")
        val pub = kf.generatePublic(X509EncodedKeySpec(peerPubX509))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(priv)
        ka.doPhase(pub, true)
        return ka.generateSecret()
    }

    /** 8 位邀请码，显示为 XXXX-XXXX。字符集去掉了 0/O/1/I/L 等易混字符。 */
    fun genInviteCode(): String {
        val sb = StringBuilder()
        repeat(8) { sb.append(INVITE_ALPHABET[rnd.nextInt(INVITE_ALPHABET.length)]) }
        return sb.substring(0, 4) + "-" + sb.substring(4)
    }

    fun normalizeInviteCode(raw: String): String =
        raw.uppercase().filter { it in INVITE_ALPHABET }

    private val INVITE_PAIR = Regex("([2-9A-HJ-NP-Z]{4})[\\s\\-]?([2-9A-HJ-NP-Z]{4})")

    /**
     * 从各种粘贴内容里提取 8 位邀请码：
     * 支持纯邀请码、带横杠的邀请码、网页邀请链接（?invite=XXXX-XXXX / ?code=）、
     * 分享文案里夹带的邀请码（如「输入：ABCD-EFGH（24 小时内有效）」）。
     */
    fun extractInviteCode(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        val marked = when {
            s.contains("invite=", ignoreCase = true) -> s.substringAfter("invite=", "").substringBefore('&').substringBefore('#')
            s.contains("code=", ignoreCase = true) -> s.substringAfter("code=", "").substringBefore('&').substringBefore('#')
            else -> null
        }
        val src = (marked ?: s).uppercase()
        val m = INVITE_PAIR.find(src)
        if (m != null) return m.groupValues[1] + m.groupValues[2]
        return normalizeInviteCode(marked ?: s)
    }

    fun formatInviteCode(raw: String): String {
        val n = normalizeInviteCode(raw)
        return if (n.length > 4 && n.length <= 8) n.substring(0, 4) + "-" + n.substring(4) else n
    }

    fun genUserId(): String = hex(randomBytes(8))
    fun genSpaceId(): String = hex(randomBytes(16))
    fun genSpaceKey(): ByteArray = randomBytes(32)
    fun genId(): String = hex(randomBytes(8))
}

object Topics {
    private const val P = "os/v1"

    fun invite(code: String): String =
        "$P/i/" + Crypto.sha256Hex("os-invite-v1|" + Crypto.normalizeInviteCode(code)).take(28)

    fun inviteResp(code: String, toUser: String): String = invite(code) + "/r/" + toUser
    fun state(spaceId: String): String = "$P/s/$spaceId/state"
    fun presence(spaceId: String, userId: String): String = "$P/s/$spaceId/p/$userId"
    fun blob(spaceId: String, photoId: String, index: Int): String = "$P/s/$spaceId/b/$photoId/$index"
    fun room(spaceId: String): String = "$P/s/$spaceId/room"
    fun ack(spaceId: String): String = "$P/s/$spaceId/ack"
}
