package com.ourspace.app

import com.ourspace.app.data.AdminRegMember
import com.ourspace.app.data.AdminRegStats
import com.ourspace.app.data.SpaceAdmin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceAdminTest {

    /** 与网页版 core.js 的 C.spaceNo 必须完全一致（同一 spaceId 两端显示同一个编号） */
    @Test
    fun spaceNoMatchesWebImplementation() {
        assertEquals("4635 2322", SpaceAdmin.spaceNo("a65cca372edb3fe08bb75c7a8bc482c6"))
        assertEquals("5773 5378", SpaceAdmin.spaceNo("abcdef0123456789abcdef0123456789"))
        assertEquals("2001 2610", SpaceAdmin.spaceNo(""))
        val no = SpaceAdmin.spaceNo(com.ourspace.app.core.Crypto.genSpaceId())
        assertTrue(Regex("^\\d{4} \\d{4}$").matches(no))
    }

    @Test
    fun adminKeyMatchesWebVector() {
        // core.js: await C.adminKey('test1234') -> 9bb61fc4...
        assertEquals(
            "9bb61fc48c707d3ce493cb5dff855c56d0b3f25d5b713cf951692e2663c0c2c4",
            com.ourspace.app.core.Crypto.hex(SpaceAdmin.keyOf("test1234"))
        )
    }

    @Test
    fun registrationRoundTripsWithSamePasswordOnly() {
        val info = SpaceAdmin.buildRegInfo(
            spaceId = "abcdef0123456789abcdef0123456789",
            spaceKeyB64 = "a2V5LWJhc2U2NC11cmw",
            spaceName = "我们的星河小屋",
            boundAt = 1730000000000L,
            members = listOf(AdminRegMember("u1", "小星", "bunny"), AdminRegMember("u2", "小猫", "cat")),
            stats = AdminRegStats(photos = 3, msgs = 5, annivs = 1, events = 2, places = 4),
            regAt = 1730000001234L
        )
        val enc = SpaceAdmin.encryptReg(info, "test1234")
        val back = SpaceAdmin.decryptReg("test1234", enc)
        assertNotNull(back)
        assertEquals(info.spaceId, back!!.spaceId)
        assertEquals("5773 5378", back.spaceNo)
        assertEquals("key-base64-url", java.lang.String(
            java.util.Base64.getUrlDecoder().decode(back.key), Charsets.UTF_8))
        assertEquals(2, back.members.size)
        assertEquals(3, back.stats.photos)
        // 口令不对时解不开
        assertNull(SpaceAdmin.decryptReg("wrong-pwd", enc))
    }
}
