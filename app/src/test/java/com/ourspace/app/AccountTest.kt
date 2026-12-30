package com.ourspace.app

import com.ourspace.app.core.Account
import com.ourspace.app.core.AccountProfile
import com.ourspace.app.core.AccountVault
import com.ourspace.app.core.Crypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 账号体系：算法必须与网页版 core.js 逐字节一致（向量由 core.js 生成，见 web/core.js 账号段）。
 */
class AccountTest {

    private val salt = "000102030405060708090a0b0c0d0e0f"
    private val rcSalt = "ffeeddccbbaa99887766554433221100"
    private val rcCode = "K7QM-2XPF-9RTA"

    private fun vault() = AccountVault(
        account = "OS-123456",
        userId = "aabbccddeeff0011",
        spaceId = "00112233445566778899aabbccddeeff",
        spaceKey = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8",
        profile = AccountProfile("小星", "bunny", "hi"),
        updatedAt = 1700000000000
    )

    @Test
    fun accountFormatNormalizesLikeWeb() {
        assertEquals("OS-123456", Account.normalizeAccount("123456"))
        assertEquals("OS-123456", Account.normalizeAccount("os-123456"))
        assertEquals("OS-123456", Account.normalizeAccount("OS123456"))
        assertEquals("OS-123456", Account.normalizeAccount(" OS-123 456 "))
        assertTrue(Account.isAccount("123456"))
        assertFalse(Account.isAccount("OS-12345"))
        val gen = Account.genAccount()
        assertTrue(gen, gen.matches(Regex("^OS-\\d{6}$")))
    }

    @Test
    fun topicAndKeyDerivationMatchWebVectors() {
        assertEquals("os/v1/acct/224276e7dd91f41a0484dcba4f60", Account.accountTopic("OS-123456"))
        assertEquals("os/v1/acct/224276e7dd91f41a0484dcba4f60/rc", Account.accountRcTopic("OS-123456"))

        val key = Account.pbkdf2("ourspace2026", salt)
        assertEquals("cbb2dc17aa2c70df428f9158a8d1cafb28c2e18223b28d6de1c1e4a8499a65f9", Crypto.hex(key))
        assertEquals("2b9fe18fe2e500bb5ebc8231c572d8536bbdc65c807901cb8a1c94ef8046a859", Account.pwCheck(key))
    }

    @Test
    fun vaultSealOpenRoundTripAndWrongPassword() {
        val key = Account.pwKey("ourspace2026", salt)
        val envelope = Account.sealVault(key, vault(), salt)
        assertTrue(envelope.contains("\"salt\":\"$salt\""))
        val back = Account.openVault(key, envelope)
        assertNotNull(back)
        assertEquals("OS-123456", back!!.account)
        assertEquals("小星", back.profile.nickname)
        assertNull(Account.openVault(Account.pwKey("wrongpass", salt), envelope))
    }

    @Test
    fun opensEnvelopeCreatedByWeb() {
        // 这段信封由网页版 core.js sealVault(ourspace2026) 生成，用来确保 App 能解开网页写上去的凭证包
        val envelope = "{\"v\":1,\"salt\":\"000102030405060708090a0b0c0d0e0f\",\"ct\":" +
            "\"AXE8ncaw6utqftzJxY5wk-0CJ6mkUZqKu1Kh-Rbdt2QjYT__Gkvm_wwQU9E0mG_hlLTW6D98yoAIWf-8KPvKlAbpYOVLU0C_GH2reMSK_4SKRqX_" +
            "rzKvH5ck2w5Si4gFv8VCE-fN4vFpOxBkJW7X2x2oA5nSKbZcGk0wfJBjy6u0S7gqYXooMCjuAIracR-aR_3XMUyLqp7-7v8RLwIH0UzNqBjzAYRW_QuDeSenqXh" +
            "AnrAF0onxwVSBg3xlrbYxC834ow4YQKo4RffcBR15s8_nMtftsaRIT0SFaY0qlcIS5Y8WHT-8r_p0YAdgXOxxDFUveSJkcZT3m6R3_3S_S5y3UN0i2DyP" +
            "8f--96kUZqwXL4ouN76UWzxIQ-8dJUg4Hbvv0Eqs6Cstyrrw4kkCyOAVSitPnqfGxqdMlCcBAhFDzJqkgUl0EwP6yvzpq4SYxMZABU0WdKQzJkfHb5ZyjE" +
            "ibPFTbTC-Xu6EWBLSAOjUD3f1A\"}"
        val key = Account.pbkdf2("ourspace2026", salt)
        val v = Account.openVault(key, envelope)
        assertNotNull(v)
        assertEquals("OS-123456", v!!.account)
        assertEquals("aabbccddeeff0011", v.userId)
        assertEquals("00112233445566778899aabbccddeeff", v.spaceId)
        assertEquals("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8", v.spaceKey)
        assertEquals("小星", v.profile.nickname)
    }

    @Test
    fun recoveryCodeSealOpenRoundTrip() {
        val code = Account.genRecoveryCode()
        assertTrue(code, code.matches(Regex("^[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$")))
        assertEquals("K7QM2XPF9RTA", Account.normalizeRecoveryCode("k7qm-2xpf-9rta"))

        val env = Account.sealRecovery(rcCode, vault(), rcSalt)
        assertNotNull(Account.openRecovery("k7qm2xpf9rta", env))
        assertNull(Account.openRecovery("AAAA-BBBB-CCCC", env))
        // 恢复包用的是另一把 AAD/密钥，不能拿密码信封的 key 解开
        assertNull(Account.openVault(Account.pbkdf2("ourspace2026", rcSalt), env))
    }

    @Test
    fun passwordRuleIsNormalStrength() {
        assertNotNull(Account.passwordProblem("1234567"))
        assertNull(Account.passwordProblem("12345678"))
        assertNull(Account.passwordProblem("ourspace2026"))
        assertEquals("强度：强 👍", Account.passwordHint("ourspace2026"))
    }
}
