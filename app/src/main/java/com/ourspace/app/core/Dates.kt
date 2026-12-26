package com.ourspace.app.core

import java.text.SimpleDateFormat
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

object Dates {
    val ISO: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    val CN: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy年M月d日")

    fun today(): LocalDate = LocalDate.now()
    fun todayStr(): String = today().format(ISO)

    fun parse(s: String): LocalDate? = try {
        if (s.isBlank()) null else LocalDate.parse(s.trim(), ISO)
    } catch (e: Exception) {
        null
    }

    fun daysSince(dateStr: String): Long? {
        val d = parse(dateStr) ?: return null
        return java.time.temporal.ChronoUnit.DAYS.between(d, today())
    }

    fun hoursSince(dateStr: String): Long? {
        val d = parse(dateStr) ?: return null
        return Duration.between(d.atStartOfDay(), ZonedDateTime.now()).toHours()
    }

    /** 距离下一次周年还有多少天（含今天=0），以及是第几周年 */
    fun nextAnniversary(dateStr: String): Pair<Long, Int>? {
        val d = parse(dateStr) ?: return null
        if (d > today()) {
            return java.time.temporal.ChronoUnit.DAYS.between(today(), d) to 1
        }
        var next = d.plusYears(1)
        while (next.isBefore(today())) next = next.plusYears(1)
        val days = java.time.temporal.ChronoUnit.DAYS.between(today(), next)
        return days to (d.until(next).years)
    }

    /** 距离指定日期还有多少天（负数=已过） */
    fun daysUntil(dateStr: String): Long? {
        val d = parse(dateStr) ?: return null
        return java.time.temporal.ChronoUnit.DAYS.between(today(), d)
    }

    fun timeInZone(tzId: String, now: Instant = Instant.now()): String {
        return try {
            val zdt = now.atZone(ZoneId.of(tzId))
            zdt.format(DateTimeFormatter.ofPattern("HH:mm:ss"))
        } catch (e: Exception) {
            "--:--:--"
        }
    }

    fun timeHMInZone(tzId: String, now: Instant = Instant.now()): String {
        return try {
            Instant.now().atZone(ZoneId.of(tzId)).format(DateTimeFormatter.ofPattern("HH:mm"))
        } catch (e: Exception) {
            "--:--"
        }
    }

    fun dateInZone(tzId: String, now: Instant = Instant.now()): String {
        return try {
            now.atZone(ZoneId.of(tzId)).format(DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA))
        } catch (e: Exception) {
            ""
        }
    }

    fun safeZone(tz: String): ZoneId = try {
        ZoneId.of(tz)
    } catch (e: Exception) {
        ZoneId.systemDefault()
    }

    /** 时区偏移描述，如 UTC+8（含夏令时） */
    fun offsetLabel(tz: String, now: Instant = Instant.now()): String {
        return try {
            val offset = safeZone(tz).rules.getOffset(now)
            val total = offset.totalSeconds / 60
            val sign = if (total >= 0) "+" else "-"
            val h = kotlin.math.abs(total) / 60
            val m = kotlin.math.abs(total) % 60
            "UTC$sign$h" + if (m > 0) ":%02d".format(m) else ""
        } catch (e: Exception) {
            ""
        }
    }

    /** 两个时区当前的分钟差（a - b，考虑夏令时） */
    fun offsetDiffMinutes(tzA: String, tzB: String, now: Instant = Instant.now()): Int {
        val oa = safeZone(tzA).rules.getOffset(now).totalSeconds / 60
        val ob = safeZone(tzB).rules.getOffset(now).totalSeconds / 60
        return oa - ob
    }

    fun isDaytime(tz: String, now: Instant = Instant.now()): Boolean {
        val h = try {
            now.atZone(safeZone(tz)).hour
        } catch (e: Exception) {
            12
        }
        return h in 6..18
    }

    fun hourInZone(tz: String, now: Instant = Instant.now()): Int = try {
        now.atZone(safeZone(tz)).hour
    } catch (e: Exception) {
        12
    }

    fun greeting(hour: Int): Pair<String, String> = when (hour) {
        in 5..10 -> "早上好" to "今天也要元气满满哦 ☀️"
        in 11..13 -> "中午好" to "记得好好吃饭呀 🍱"
        in 14..17 -> "下午好" to "累了就休息一下吧 🍵"
        in 18..22 -> "晚上好" to "今天也辛苦啦 🌙"
        else -> "夜深了" to "愿你今晚有个甜甜的好梦 💤"
    }

    fun fullDateTime(ts: Long): String =
        SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.CHINA).format(Date(ts))

    fun dateTimeShort(ts: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ts))

    fun dateOnly(ts: Long): String =
        SimpleDateFormat("M月d日", Locale.CHINA).format(Date(ts))

    fun yearMonthDay(ts: Long): String =
        SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(Date(ts))

    fun timeHM(ts: Long): String = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(ts))
}
