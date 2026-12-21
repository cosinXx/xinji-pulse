package com.focusflow.app.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object TimeUtils {

    private data class DayBounds(
        val zone: ZoneId,
        val epochDay: Long,
        val startMs: Long,
        val endMs: Long
    )

    /** 最近一次计算的「本地自然日边界」缓存：tick / UI 每秒高频调用 epochDay 时免去时区与日期对象分配 */
    @Volatile
    private var dayBoundsCache: DayBounds? = null

    private fun dayBounds(now: Long, zone: ZoneId): DayBounds {
        val cached = dayBoundsCache
        if (cached != null && cached.zone == zone && now >= cached.startMs && now < cached.endMs) {
            return cached
        }
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val bounds = DayBounds(zone, date.toEpochDay(), start, end)
        dayBoundsCache = bounds
        return bounds
    }

    fun startOfDay(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        dayBounds(now, zone).startMs

    fun daysAgoStart(days: Int, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(days.toLong())
            .atStartOfDay(zone).toInstant().toEpochMilli()

    fun epochDay(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        dayBounds(now, zone).epochDay

    /** HH:MM:SS 正向计时（手写拼接，避免每秒格式化器开销） */
    fun formatStopwatch(ms: Long): String {
        val totalSec = ms.coerceAtLeast(0) / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        val sb = StringBuilder(8)
        if (h < 10) sb.append('0')
        sb.append(h).append(':')
        if (m < 10) sb.append('0')
        sb.append(m).append(':')
        if (s < 10) sb.append('0')
        sb.append(s)
        return sb.toString()
    }

    /** MM:SS（倒计时常用） */
    fun formatMinSec(ms: Long): String {
        val totalSec = ms.coerceAtLeast(0) / 1000
        val m = totalSec / 60
        val s = totalSec % 60
        val sb = StringBuilder(5)
        if (m < 10) sb.append('0')
        sb.append(m).append(':')
        if (s < 10) sb.append('0')
        sb.append(s)
        return sb.toString()
    }

    /** 人类可读时长：x 小时 y 分 / y 分钟 / z 秒 */
    fun formatDurationHuman(ms: Long): String {
        val totalMin = ms.coerceAtLeast(0) / 60000
        if (totalMin < 1) return "${ms.coerceAtLeast(0) / 1000} 秒"
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h > 0 && m > 0 -> "${h} 小时 ${m} 分"
            h > 0 -> "${h} 小时"
            else -> "${m} 分钟"
        }
    }

    private val CLOCK_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun formatClockTime(timestamp: Long): String {
        val t = LocalTime.ofInstant(Instant.ofEpochMilli(timestamp), ZoneId.systemDefault())
        return t.format(CLOCK_FORMATTER)
    }

    fun formatDateHeader(now: Long): String {
        val date = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        val weekday = when (date.dayOfWeek) {
            DayOfWeek.MONDAY -> "周一"
            DayOfWeek.TUESDAY -> "周二"
            DayOfWeek.WEDNESDAY -> "周三"
            DayOfWeek.THURSDAY -> "周四"
            DayOfWeek.FRIDAY -> "周五"
            DayOfWeek.SATURDAY -> "周六"
            DayOfWeek.SUNDAY -> "周日"
        }
        return "${date.monthValue}月${date.dayOfMonth}日 · $weekday"
    }

    fun greeting(now: Long): String {
        val hour = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).hour
        return when {
            hour < 5 -> "夜深了"
            hour < 9 -> "早上好"
            hour < 12 -> "上午好"
            hour < 14 -> "中午好"
            hour < 18 -> "下午好"
            else -> "晚上好"
        }
    }

    /** 日期显示：yyyy年M月d日 */
    fun formatEpochDay(epochDay: Long): String {
        val date = LocalDate.ofEpochDay(epochDay)
        return "${date.year}年${date.monthValue}月${date.dayOfMonth}日"
    }

    fun daysUntil(epochDay: Long, now: Long = System.currentTimeMillis()): Long =
        epochDay - epochDay(now)

    fun toLocalDateTime(ts: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(ts), ZoneId.systemDefault())
}
