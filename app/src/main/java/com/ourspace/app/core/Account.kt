package com.ourspace.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** 账号体系里随凭证包一起走的一台设备 */
@Serializable
data class AccountDevice(
    val id: String = "",
    val name: String = "",
    val platform: String = "android",
    val lastSeenAt: Long = 0
)

@Serializable
data class AccountProfile(
    val nickname: String = "",
    val avatar: String = "",
    val signature: String = ""
)

/**
 * 凭证包（AccountVault）：明文只在内存里出现，上网/落盘前一定用 pwKey 加密。
 * 它替代「服务端账号库」：用账号 + 密码解出来，就能拿回 userId / spaceId / spaceKey。
 */
@Serializable
data class AccountVault(
    val v: Int = 1,
    val account: String = "",
    val userId: String = "",
    val spaceId: String = "",
    val spaceKey: String = "",
    val profile: AccountProfile = AccountProfile(),
    val devices: List<AccountDevice> = emptyList(),
    val updatedAt: Long = 0
)

/** 发布到 MQTT 保留主题上的信封：盐是公开的（登录时要用它派生密钥），密文只有密码能解 */
@Serializable
data class VaultEnvelope(
    val v: Int = 1,
    val salt: String = "",
    val ct: String = ""
)

/**
 * 账号规则（App 与网页版必须完全一致，改这里就要同步改 web/core.js）：
 *  - 账号：`OS-` + 6 位数字，只做索引；访问必须靠密码
 *  - pwKey = PBKDF2-HMAC-SHA256(密码, salt, 210000, 32B)
 *  - pwCheck = sha256Hex("os-pw-v1|" + hex(pwKey))，只用来本地校验旧密码
 *  - 凭证包：AES-256-GCM(pwKey, AAD="acct-vault")，信封 JSON {v,salt,ct(b64url)}
 *  - 恢复码：12 位（4-4-4），rcKey = PBKDF2(恢复码, salt2)，信封同格式，AAD="acct-rc"
 *  - 主题：os/v1/acct/{sha256Hex("os-acct-v1|" + 账号) 前 28 位}，恢复包挂在 .../rc
 */
object Account {
    const val PREFIX = "OS-"
    const val ITERATIONS = 210_000
    const val AAD_VAULT = "acct-vault"
    const val AAD_RECOVERY = "acct-rc"
    const val RC_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val RC_LEN = 12

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun genAccount(): String {
        val r = Crypto.randomBytes(6)
        return PREFIX + r.joinToString("") { ((it.toInt() and 0xFF) % 10).toString() }
    }

    /** 把用户随手输入的账号规范成 `OS-123456`（网页版同逻辑） */
    fun normalizeAccount(raw: String): String {
        var t = raw.trim().uppercase().replace(" ", "").replace("－", "-")
        if (t.startsWith("OS-")) return t
        if (t.startsWith("OS")) return PREFIX + t.removePrefix("OS").trimStart('-')
        return if (t.length == 6 && t.all { it.isDigit() }) PREFIX + t else t
    }

    fun isAccount(s: String): Boolean = Regex("^OS-\\d{6}$").matches(normalizeAccount(s))

    fun accountTopic(account: String): String =
        "os/v1/acct/" + Crypto.sha256Hex("os-acct-v1|" + normalizeAccount(account)).take(28)

    fun accountRcTopic(account: String): String = accountTopic(account) + "/rc"

    fun genSalt(): String = Crypto.hex(Crypto.randomBytes(16))

    fun pbkdf2(password: String, saltHex: String, iterations: Int = ITERATIONS): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), Crypto.unhex(saltHex), iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun pwKey(password: String, saltHex: String): ByteArray = pbkdf2(password, saltHex)

    fun pwCheck(pwKey: ByteArray): String = Crypto.sha256Hex("os-pw-v1|" + Crypto.hex(pwKey))

    /** 密码要求：正常强度——至少 8 位；不强制大小写/符号 */
    fun passwordProblem(password: String): String? = when {
        password.length < 8 -> "密码至少 8 位"
        password.length > 64 -> "密码太长了（64 位以内）"
        else -> null
    }

    fun passwordHint(password: String): String = when {
        password.length >= 12 && password.any { it.isDigit() } && password.any { !it.isDigit() } -> "强度：强 👍"
        password.length >= 8 && password.any { it.isDigit() } && password.any { !it.isDigit() } -> "强度：还可以"
        password.length >= 8 -> "强度：一般（建议加数字/字母混合）"
        else -> "至少 8 位"
    }

    fun genRecoveryCode(): String {
        val r = Crypto.randomBytes(RC_LEN)
        val s = r.joinToString("") { RC_ALPHABET[((it.toInt() and 0xFF) % RC_ALPHABET.length)].toString() }
        return s.chunked(4).joinToString("-")
    }

    fun normalizeRecoveryCode(raw: String): String =
        raw.trim().uppercase().filter { RC_ALPHABET.contains(it) }

    fun rcKey(code: String, saltHex: String): ByteArray = pbkdf2(normalizeRecoveryCode(code), saltHex)

    fun sealVault(pwKey: ByteArray, vault: AccountVault, saltHex: String, aad: String = AAD_VAULT): String {
        val ct = Crypto.encrypt(pwKey, json.encodeToString(vault).toByteArray(Charsets.UTF_8), aad)
        return json.encodeToString(VaultEnvelope(1, saltHex, Crypto.b64(ct)))
    }

    fun openVault(pwKey: ByteArray, envelopeJson: String, aad: String = AAD_VAULT): AccountVault? {
        val env = runCatching { json.decodeFromString<VaultEnvelope>(envelopeJson) }.getOrNull() ?: return null
        if (env.ct.isEmpty()) return null
        val pt = Crypto.decrypt(pwKey, Crypto.b64d(env.ct), aad) ?: return null
        return runCatching { json.decodeFromString<AccountVault>(String(pt, Charsets.UTF_8)) }.getOrNull()
    }

    fun sealRecovery(code: String, vault: AccountVault, rcSaltHex: String): String =
        sealVault(rcKey(code, rcSaltHex), vault, rcSaltHex, AAD_RECOVERY)

    fun openRecovery(code: String, envelopeJson: String): AccountVault? {
        val env = runCatching { json.decodeFromString<VaultEnvelope>(envelopeJson) }.getOrNull() ?: return null
        if (env.ct.isEmpty()) return null
        return openVault(rcKey(code, env.salt), envelopeJson, AAD_RECOVERY)
    }

    fun toJson(vault: AccountVault): String = json.encodeToString(vault)
    fun vaultFromJson(s: String): AccountVault? = runCatching { json.decodeFromString<AccountVault>(s) }.getOrNull()
}
