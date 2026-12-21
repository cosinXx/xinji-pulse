package com.focusflow.app.usage

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.provider.Settings
import com.focusflow.app.core.TimeUtils
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.ZoneId

/**
 * 手机应用使用行为分析（Android 官方 UsageStatsManager）。
 *
 * 重要边界：
 *  - 必须由用户在系统设置中手动授予「使用情况访问权限」（PACKAGE_USAGE_STATS），
 *    普通运行时权限弹窗无法授予；
 *  - 只读取应用包名、使用时长、前后台切换事件等元数据，
 *    不读取聊天内容、密码、屏幕内容或其他应用内隐私数据；
 *  - 未授权时所有方法返回空 / null，绝不伪造使用记录。
 *
 * 官方文档：https://developer.android.com/reference/android/app/usage/UsageStatsManager
 */
class UsageStatsRepository(
    private val context: Context,
    private val preferences: UsagePreferences
) {
    data class AppUsageInfo(
        val packageName: String,
        val label: String,
        val totalMs: Long,
        val category: AppCategory,
        val isWhitelisted: Boolean,
        val isDistraction: Boolean,
        val focusAttribute: AppFocusAttribute = AppFocusAttribute.NEUTRAL
    )

    data class UsageSummary(
        val apps: List<AppUsageInfo>,
        val switchCount: Int,
        val totalMs: Long,
        val distractionMs: Long,
        val distractionRatio: Float
    )

    /** 单个分心应用统计 */
    data class DistractionAppStat(
        val packageName: String,
        val label: String,
        val category: AppCategory,
        val attribute: AppFocusAttribute,
        val totalMs: Long,
        val distractionMs: Long,
        val enterCount: Int
    )

    /** 指定时间段的分心报告；未授权时 hasAccess=false 且为空报告 */
    data class DistractionReport(
        val apps: List<DistractionAppStat>,
        val totalDistractionMs: Long,
        val distractionCount: Int,
        val trackedTotalMs: Long,
        /** 24 个小时桶（按本地时区小时 0..23）的分心时长 */
        val hourlyDistractionMs: List<Long>,
        /** 24 个小时桶（按本地时区小时 0..23）的已统计应用使用总时长（不含 EXCLUDED） */
        val hourlyTrackedMs: List<Long>,
        val hasAccess: Boolean
    )

    /** 单日分心统计（EXCLUDED 应用不计入） */
    data class DailyDistractionStat(
        val epochDay: Long,
        val distractionMs: Long,
        val trackedMs: Long,
        val distractionCount: Int
    )

    /** 是否已获得「使用情况访问权限」 */
    fun hasUsageAccess(): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    fun openUsageAccessSettings() {
        try {
            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                val fallback = Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
            } catch (_: Exception) {
            }
        }
    }

    /** 今日应用使用时长排名（仅真实数据；未授权返回空列表） */
    suspend fun todayUsage(now: Long = System.currentTimeMillis()): List<AppUsageInfo> {
        if (!hasUsageAccess()) return emptyList()
        val settings = preferences.flow.first()
        val start = TimeUtils.startOfDay(now)
        val stats = try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return emptyList()
            usm.queryAndAggregateUsageStats(start, now)
        } catch (_: Exception) {
            return emptyList()
        }
        return stats.values
            .filter { it.packageName != context.packageName && it.totalTimeInForeground > 0L }
            .map { s -> toInfo(s.packageName, s.totalTimeInForeground, settings) }
            .sortedByDescending { it.totalMs }
    }

    /**
     * 指定时间段内的应用使用统计（基于 UsageEvents 前台/后台事件计算）。
     * 用于「本次学习期间使用了哪些应用、切换了几次、分心应用用了多久」。
     */
    suspend fun usageBetween(from: Long, to: Long): UsageSummary {
        if (!hasUsageAccess() || to <= from) {
            return UsageSummary(emptyList(), 0, 0L, 0L, 0f)
        }
        val settings = preferences.flow.first()
        val events = try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return UsageSummary(emptyList(), 0, 0L, 0L, 0f)
            usm.queryEvents(from, to)
        } catch (_: Exception) {
            return UsageSummary(emptyList(), 0, 0L, 0L, 0f)
        }
        val durations = LinkedHashMap<String, Long>()
        var currentPkg: String? = null
        var currentSince = from
        var switchCount = 0
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            if (pkg == context.packageName) continue
            when (event.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    if (currentPkg != null && currentPkg != pkg) {
                        val end = event.timeStamp.coerceAtMost(to)
                        if (end > currentSince) {
                            durations[currentPkg] = (durations[currentPkg] ?: 0L) + (end - currentSince)
                        }
                    }
                    if (currentPkg != pkg) {
                        switchCount++
                        currentPkg = pkg
                        currentSince = event.timeStamp.coerceAtLeast(from)
                    }
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                    if (currentPkg == pkg) {
                        val end = event.timeStamp.coerceAtMost(to)
                        if (end > currentSince) {
                            durations[pkg] = (durations[pkg] ?: 0L) + (end - currentSince)
                        }
                        currentPkg = null
                    }
                }
                else -> Unit
            }
        }
        if (currentPkg != null && to > currentSince) {
            durations[currentPkg] = (durations[currentPkg] ?: 0L) + (to - currentSince)
        }
        val apps = durations.entries
            .filter { it.value >= 1_000L }
            .map { toInfo(it.key, it.value, settings) }
            .sortedByDescending { it.totalMs }
        val totalMs = apps.sumOf { it.totalMs }
        val distractionMs = apps.filter { it.isDistraction }.sumOf { it.totalMs }
        val ratio = if (totalMs > 0L) distractionMs.toFloat() / totalMs else 0f
        // 应用切换次数：相邻不同应用的前台事件数（粗略反映离开当前任务的频率）
        return UsageSummary(
            apps = apps,
            switchCount = (switchCount - 1).coerceAtLeast(0),
            totalMs = totalMs,
            distractionMs = distractionMs,
            distractionRatio = ratio
        )
    }

    /**
     * 指定时间段的分心报告：
     *  - 只调用一次 queryEvents，按应用聚合时长与进入次数，并按本地小时分桶（24 桶）；
     *  - EXCLUDED（不参与统计）应用不计入 tracked / distraction，也不出现在应用排行中；
     *  - 分心次数 = 进入分心应用（含手动指定分心、默认建议为分心的娱乐/游戏，且不在白名单）的次数；
     *  - 未授权返回 hasAccess=false 的空报告。
     */
    suspend fun distractionReport(from: Long, to: Long): DistractionReport {
        if (!hasUsageAccess()) return emptyDistractionReport(hasAccess = false)
        if (to <= from) return emptyDistractionReport(hasAccess = true)
        val settings = preferences.flow.first()
        return buildDistractionReport(from, to, settings)
    }

    /**
     * 仅统计「专注期间」的分心报告：把使用事件裁剪到给定的专注会话区间内，
     * 只计算这些区间里进入分心应用的次数与停留时长，不把一天里非专注时段的使用算作分心。
     * 区间会自动裁剪到 [from, to] 并合并重叠部分，避免重复计数。
     */
    suspend fun distractionReportWithin(
        intervals: List<LongRange>,
        from: Long,
        to: Long
    ): DistractionReport {
        if (!hasUsageAccess()) return emptyDistractionReport(hasAccess = false)
        if (to <= from) return emptyDistractionReport(hasAccess = true)
        val merged = mergeFocusIntervals(intervals, from, to)
        if (merged.isEmpty()) return emptyDistractionReport(hasAccess = true)
        val settings = preferences.flow.first()
        if (merged.size == 1) {
            val only = merged[0]
            return buildDistractionReport(only.first, only.last + 1, settings)
        }
        val mergedApps = LinkedHashMap<String, DistractionAppStat>()
        var totalDistractionMs = 0L
        var trackedTotalMs = 0L
        var distractionCount = 0
        val hourlyDistraction = LongArray(24)
        val hourlyTracked = LongArray(24)
        for (range in merged) {
            val part = buildDistractionReport(range.first, range.last + 1, settings)
            totalDistractionMs += part.totalDistractionMs
            trackedTotalMs += part.trackedTotalMs
            distractionCount += part.distractionCount
            for (h in 0 until 24) {
                hourlyDistraction[h] += part.hourlyDistractionMs[h]
                hourlyTracked[h] += part.hourlyTrackedMs[h]
            }
            for (app in part.apps) {
                val existing = mergedApps[app.packageName]
                mergedApps[app.packageName] = if (existing == null) {
                    app
                } else {
                    existing.copy(
                        totalMs = existing.totalMs + app.totalMs,
                        distractionMs = existing.distractionMs + app.distractionMs,
                        enterCount = existing.enterCount + app.enterCount
                    )
                }
            }
        }
        return DistractionReport(
            apps = mergedApps.values.sortedWith(
                compareByDescending<DistractionAppStat> { it.distractionMs }
                    .thenByDescending { it.enterCount }
                    .thenBy { it.packageName }
            ),
            totalDistractionMs = totalDistractionMs,
            distractionCount = distractionCount,
            trackedTotalMs = trackedTotalMs,
            hourlyDistractionMs = hourlyDistraction.toList(),
            hourlyTrackedMs = hourlyTracked.toList(),
            hasAccess = true
        )
    }

    private fun buildDistractionReport(from: Long, to: Long, settings: UsageSettings): DistractionReport {
        if (to <= from) return emptyDistractionReport(hasAccess = true)
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyDistractionReport(hasAccess = true)
        val events = try {
            usm.queryEvents(from, to)
        } catch (_: Exception) {
            return emptyDistractionReport(hasAccess = true)
        }
        val zone = ZoneId.systemDefault()
        val hourlyDistraction = LongArray(24)
        val hourlyTracked = LongArray(24)
        var totalDistractionMs = 0L
        var trackedTotalMs = 0L
        var distractionCount = 0

        val resolver = PackageResolver(settings)
        val stats = LinkedHashMap<String, AppAccum>()

        // 解析事件：逐段累计到应用、小时桶与总计
        parseUsageIntervals(
            events = events,
            from = from,
            to = to,
            skipPackage = context.packageName,
            onEnter = { pkg, ts ->
                val info = resolver.resolve(pkg)
                if (info.attribute != AppFocusAttribute.EXCLUDED && info.isDistraction) {
                    distractionCount++
                    val acc = stats.getOrPut(pkg) {
                        AppAccum(info.label, info.category, info.attribute, info.isDistraction)
                    }
                    acc.enterCount++
                } else if (info.attribute != AppFocusAttribute.EXCLUDED) {
                    // 保留非分心应用用于 totalMs 统计（不进入最终排行）
                    stats.getOrPut(pkg) {
                        AppAccum(info.label, info.category, info.attribute, info.isDistraction)
                    }
                }
            },
            onDuration = { pkg, start, end ->
                val info = resolver.resolve(pkg)
                if (info.attribute != AppFocusAttribute.EXCLUDED && end > start) {
                    val acc = stats.getOrPut(pkg) {
                        AppAccum(info.label, info.category, info.attribute, info.isDistraction)
                    }
                    val duration = end - start
                    acc.totalMs += duration
                    if (info.isDistraction) {
                        acc.distractionMs += duration
                        totalDistractionMs += duration
                    }
                    trackedTotalMs += duration
                    var cursor = start
                    while (cursor < end) {
                        val zdt = Instant.ofEpochMilli(cursor).atZone(zone)
                        val nextHour = zdt.truncatedTo(java.time.temporal.ChronoUnit.HOURS)
                            .plusHours(1).toInstant().toEpochMilli()
                        val segEnd = minOf(end, nextHour)
                        if (segEnd <= cursor) break
                        val hour = zdt.hour.coerceIn(0, 23)
                        val seg = segEnd - cursor
                        hourlyTracked[hour] += seg
                        if (info.isDistraction) hourlyDistraction[hour] += seg
                        cursor = segEnd
                    }
                }
            }
        )

        val apps = stats.entries
            .filter { (_, acc) -> acc.isDistraction && (acc.totalMs > 0L || acc.enterCount > 0) }
            .map { (pkg, acc) ->
                DistractionAppStat(
                    packageName = pkg,
                    label = acc.label,
                    category = acc.category,
                    attribute = acc.attribute,
                    totalMs = acc.totalMs,
                    distractionMs = acc.distractionMs,
                    enterCount = acc.enterCount
                )
            }
            .sortedWith(
                compareByDescending<DistractionAppStat> { it.distractionMs }
                    .thenByDescending { it.enterCount }
                    .thenBy { it.packageName }
            )

        return DistractionReport(
            apps = apps,
            totalDistractionMs = totalDistractionMs,
            distractionCount = distractionCount,
            trackedTotalMs = trackedTotalMs,
            hourlyDistractionMs = hourlyDistraction.toList(),
            hourlyTrackedMs = hourlyTracked.toList(),
            hasAccess = true
        )
    }

    /**
     * 按天聚合的「专注期间」分心统计：只统计落在给定专注会话区间内的使用，
     * 覆盖到的每个本地日期都会返回，缺省日期补 0；未授权或区间非法返回空列表。
     */
    suspend fun dailyDistractionWithin(
        intervals: List<LongRange>,
        from: Long,
        to: Long
    ): List<DailyDistractionStat> {
        if (!hasUsageAccess() || to <= from) return emptyList()
        val zone = ZoneId.systemDefault()
        val firstDay = TimeUtils.epochDay(from, zone)
        val lastDay = TimeUtils.epochDay((to - 1L).coerceAtLeast(from), zone)
        if (lastDay < firstDay) return emptyList()
        val trackedByDay = HashMap<Long, Long>()
        val distractionByDay = HashMap<Long, Long>()
        val countByDay = HashMap<Long, Int>()
        val merged = mergeFocusIntervals(intervals, from, to)
        if (merged.isNotEmpty()) {
            val settings = preferences.flow.first()
            for (range in merged) {
                var cursor = range.first
                val endExclusive = range.last + 1
                while (cursor < endExclusive) {
                    val date = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate()
                    val nextDay = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val segEnd = minOf(endExclusive, nextDay)
                    if (segEnd <= cursor) break
                    val part = buildDistractionReport(cursor, segEnd, settings)
                    val day = date.toEpochDay()
                    trackedByDay[day] = (trackedByDay[day] ?: 0L) + part.trackedTotalMs
                    distractionByDay[day] = (distractionByDay[day] ?: 0L) + part.totalDistractionMs
                    countByDay[day] = (countByDay[day] ?: 0) + part.distractionCount
                    cursor = segEnd
                }
            }
        }
        val result = ArrayList<DailyDistractionStat>((lastDay - firstDay + 1).toInt().coerceAtLeast(0))
        var day = firstDay
        while (day <= lastDay) {
            result.add(
                DailyDistractionStat(
                    epochDay = day,
                    distractionMs = distractionByDay[day] ?: 0L,
                    trackedMs = trackedByDay[day] ?: 0L,
                    distractionCount = countByDay[day] ?: 0
                )
            )
            day++
        }
        return result
    }

    /**
     * 按天聚合的分心统计（from..to 毫秒区间，覆盖到的每个本地日期都会返回，缺省日期补 0）。
     * EXCLUDED 应用不计入；未授权或区间非法返回空列表。
     */
    suspend fun dailyDistraction(from: Long, to: Long): List<DailyDistractionStat> {
        if (!hasUsageAccess() || to <= from) return emptyList()
        val settings = preferences.flow.first()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()
        val events = try {
            usm.queryEvents(from, to)
        } catch (_: Exception) {
            return emptyList()
        }
        val zone = ZoneId.systemDefault()
        val trackedByDay = HashMap<Long, Long>()
        val distractionByDay = HashMap<Long, Long>()
        val countByDay = HashMap<Long, Int>()
        val resolver = PackageResolver(settings)

        parseUsageIntervals(
            events = events,
            from = from,
            to = to,
            skipPackage = context.packageName,
            onEnter = { pkg, ts ->
                val info = resolver.resolve(pkg)
                if (info.attribute != AppFocusAttribute.EXCLUDED && info.isDistraction) {
                    val day = TimeUtils.epochDay(ts, zone)
                    countByDay[day] = (countByDay[day] ?: 0) + 1
                }
            },
            onDuration = { pkg, start, end ->
                val info = resolver.resolve(pkg)
                if (info.attribute != AppFocusAttribute.EXCLUDED && end > start) {
                    var cursor = start
                    while (cursor < end) {
                        val date = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate()
                        val nextDay = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                        val segEnd = minOf(end, nextDay)
                        if (segEnd <= cursor) break
                        val day = date.toEpochDay()
                        val seg = segEnd - cursor
                        trackedByDay[day] = (trackedByDay[day] ?: 0L) + seg
                        if (info.isDistraction) {
                            distractionByDay[day] = (distractionByDay[day] ?: 0L) + seg
                        }
                        cursor = segEnd
                    }
                }
            }
        )

        val firstDay = TimeUtils.epochDay(from, zone)
        val lastDay = TimeUtils.epochDay((to - 1L).coerceAtLeast(from), zone)
        if (lastDay < firstDay) return emptyList()
        val result = ArrayList<DailyDistractionStat>((lastDay - firstDay + 1).toInt().coerceAtLeast(0))
        var day = firstDay
        while (day <= lastDay) {
            result.add(
                DailyDistractionStat(
                    epochDay = day,
                    distractionMs = distractionByDay[day] ?: 0L,
                    trackedMs = trackedByDay[day] ?: 0L,
                    distractionCount = countByDay[day] ?: 0
                )
            )
            day++
        }
        return result
    }

    /** 当前前台应用包名（仅用于学习期间的分心检测；未授权返回 null） */
    fun currentForegroundPackage(now: Long = System.currentTimeMillis()): String? {
        if (!hasUsageAccess()) return null
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return null
            val events = usm.queryEvents(now - 120_000L, now)
            val event = UsageEvents.Event()
            var last: String? = null
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND &&
                    event.packageName != null && event.packageName != context.packageName
                ) {
                    last = event.packageName
                }
            }
            last
        } catch (_: Exception) {
            null
        }
    }

    /** 应用名缓存：学习期间每 5 秒轮询前台应用时避免重复 PackageManager IPC */
    private val labelCache = object : LinkedHashMap<String, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 128
    }

    fun labelOf(packageName: String): String {
        synchronized(labelCache) {
            labelCache[packageName]?.let { return it }
        }
        val label = try {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            packageName
        }
        synchronized(labelCache) { labelCache[packageName] = label }
        return label
    }

    fun iconOf(packageName: String): android.graphics.drawable.Drawable? {
        return try {
            context.packageManager.getApplicationIcon(packageName)
        } catch (_: Exception) {
            null
        }
    }

    private fun toInfo(pkg: String, totalMs: Long, settings: UsageSettings): AppUsageInfo {
        val label = labelOf(pkg)
        return AppUsageInfo(
            packageName = pkg,
            label = label,
            totalMs = totalMs,
            category = settings.categoryOf(pkg, label),
            isWhitelisted = settings.isWhitelisted(pkg),
            isDistraction = settings.isDistraction(pkg, label),
            focusAttribute = settings.focusAttributeOf(pkg, label)
        )
    }

    private fun emptyDistractionReport(hasAccess: Boolean): DistractionReport =
        DistractionReport(
            apps = emptyList(),
            totalDistractionMs = 0L,
            distractionCount = 0,
            trackedTotalMs = 0L,
            hourlyDistractionMs = List(24) { 0L },
            hourlyTrackedMs = List(24) { 0L },
            hasAccess = hasAccess
        )

    private data class ResolvedApp(
        val label: String,
        val category: AppCategory,
        val attribute: AppFocusAttribute,
        val isDistraction: Boolean
    )

    private inner class PackageResolver(private val settings: UsageSettings) {
        private val cache = HashMap<String, ResolvedApp>()

        fun resolve(pkg: String): ResolvedApp = cache.getOrPut(pkg) {
            val label = labelOf(pkg)
            ResolvedApp(
                label = label,
                category = settings.categoryOf(pkg, label),
                attribute = settings.focusAttributeOf(pkg, label),
                isDistraction = settings.isDistraction(pkg, label)
            )
        }
    }

    private class AppAccum(
        val label: String,
        val category: AppCategory,
        val attribute: AppFocusAttribute,
        val isDistraction: Boolean
    ) {
        var totalMs: Long = 0L
        var distractionMs: Long = 0L
        var enterCount: Int = 0
    }

    /**
     * 解析 UsageEvents 为「进入应用」与「前台使用区间」回调。
     * 只读取事件类型、包名与时间戳，不读取任何应用内容。
     */
    private fun parseUsageIntervals(
        events: UsageEvents,
        from: Long,
        to: Long,
        skipPackage: String,
        onEnter: (pkg: String, timestamp: Long) -> Unit,
        onDuration: (pkg: String, start: Long, end: Long) -> Unit
    ) {
        if (to <= from) return
        var currentPkg: String? = null
        var currentSince = from
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            val ts = event.timeStamp
            if (pkg == skipPackage) {
                // 切到本应用：结束上一个应用的前台区间，不统计本应用
                if (currentPkg != null) {
                    val end = ts.coerceIn(from, to)
                    if (end > currentSince) onDuration(currentPkg, currentSince, end)
                    currentPkg = null
                }
                continue
            }
            when (event.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    val entryTs = ts.coerceIn(from, to - 1L)
                    if (currentPkg != null && currentPkg != pkg) {
                        if (entryTs > currentSince) onDuration(currentPkg, currentSince, entryTs)
                    }
                    if (currentPkg != pkg) {
                        onEnter(pkg, entryTs)
                        currentPkg = pkg
                        currentSince = entryTs
                    }
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                    if (currentPkg == pkg) {
                        val end = ts.coerceIn(from, to)
                        if (end > currentSince) onDuration(pkg, currentSince, end)
                        currentPkg = null
                    }
                }
                else -> Unit
            }
        }
        if (currentPkg != null && to > currentSince) {
            onDuration(currentPkg, currentSince, to)
        }
    }
}

/**
 * 将若干闭区间裁剪到 [from, to]（右开边界 to）并合并重叠/相邻区间，返回升序闭区间列表。
 * 纯函数，便于单元测试。
 */
internal fun mergeFocusIntervals(intervals: List<LongRange>, from: Long, to: Long): List<LongRange> {
    if (to <= from || intervals.isEmpty()) return emptyList()
    val clipped = ArrayList<Pair<Long, Long>>(intervals.size)
    for (range in intervals) {
        if (range.isEmpty()) continue
        val start = maxOf(range.first, from)
        val endExclusive = minOf(range.last.coerceAtMost(to - 1) + 1, to)
        if (endExclusive > start) clipped.add(start to endExclusive)
    }
    if (clipped.isEmpty()) return emptyList()
    clipped.sortBy { it.first }
    val merged = ArrayList<LongRange>(clipped.size)
    var curStart = clipped[0].first
    var curEnd = clipped[0].second
    for (i in 1 until clipped.size) {
        val (s, e) = clipped[i]
        if (s <= curEnd) {
            if (e > curEnd) curEnd = e
        } else {
            merged.add(curStart..(curEnd - 1))
            curStart = s
            curEnd = e
        }
    }
    merged.add(curStart..(curEnd - 1))
    return merged
}
