package com.ourspace.app

import com.ourspace.app.widget.TouchKinds
import com.ourspace.app.widget.WidgetData
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetDataTest {

    @Test
    fun sizeOfPicksLayoutByWidgetCells() {
        assertEquals("small", WidgetData.sizeOf(180, 80))
        assertEquals("medium", WidgetData.sizeOf(260, 110))
        assertEquals("medium", WidgetData.sizeOf(180, 220))
        assertEquals("large", WidgetData.sizeOf(300, 260))
    }

    @Test
    fun batteryTextCoversChargingLowAndUnknown() {
        assertEquals("电量未知", WidgetData.batteryText(-1, false))
        assertEquals("🔌 100% 满电", WidgetData.batteryText(100, true))
        assertEquals("🔌 充电中 42%", WidgetData.batteryText(42, true))
        assertEquals("🪫 低电量 12%", WidgetData.batteryText(12, false))
        assertEquals("🔋 68%", WidgetData.batteryText(68, false))
    }

    @Test
    fun countdownTextNeverFakeNumbers() {
        assertEquals("还没设置见面日", WidgetData.countdownText(null))
        assertEquals("还有 5 天见面", WidgetData.countdownText(5))
        assertEquals("明天就能见面啦", WidgetData.countdownText(1))
        assertEquals("今天见面！", WidgetData.countdownText(0))
        assertEquals("见面日已过 3 天", WidgetData.countdownText(-3))
    }

    @Test
    fun avatarMoodFollowsBatteryAndTime() {
        assertEquals("⚡", WidgetData.avatarMood(80, true, 14))
        assertEquals("🥺", WidgetData.avatarMood(10, false, 14))
        assertEquals("😴", WidgetData.avatarMood(30, false, 14))
        assertEquals("☀️", WidgetData.avatarMood(80, false, 13))
        assertEquals("🌙", WidgetData.avatarMood(80, false, 21))
        assertEquals("⭐", WidgetData.avatarMood(80, false, 2))
    }

    @Test
    fun touchKindsLabelBothBuiltinAndCustom() {
        assertEquals("摸头", TouchKinds.label(TouchKinds.HEADPAT))
        assertEquals("抱抱", TouchKinds.label(TouchKinds.HUG))
        assertEquals("想你了", TouchKinds.label(TouchKinds.MISS))
        assertEquals("给你倒杯水", TouchKinds.label("给你倒杯水"))
        assertEquals("互动", TouchKinds.label(""))
    }
}
