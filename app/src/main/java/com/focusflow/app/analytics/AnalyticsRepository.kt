package com.focusflow.app.analytics

import com.focusflow.app.core.TimeUtils
import com.focusflow.app.data.db.HeartRateDao
import com.focusflow.app.data.db.MetricDao
import com.focusflow.app.data.db.MetricSampleEntity
import com.focusflow.app.data.db.StudySessionDao
import com.focusflow.app.data.db.StudySessionEntity
import com.focusflow.app.data.repository.StudyRepository
import com.focusflow.app.usage.AppCategory
import com.focusflow.app.usage.AppFocusAttribute
import com.focusflow.app.usage.UsageStatsRepository
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 每日学习统计 */
data class DailyStat(
    val epochDay: Long,
    val totalMs: Long,
    val avgFocus: Float?,
    val sessionCount: Int
)

/** 学习状态时间轴上的一个点（心率 / 压力 / 专注度统一时间轴） */
data class TimelinePoint(
    val timestamp: Long,
    val bpm: Int? = null,
    val stress: Float? = null,
    val focus: Float? = null
)

/** 今日概览（focusMs 为今日会话 activeDurationMs 之和，不含暂停、含进行中会话） */
data class TodayOverview(
    val epochDay: Long,
    val focusMs: Long,
    val goalMs: Long?,
    val goalProgress: Float?,
    val sessionCount: Int,
    val avgSessionMs: Long,
    val avgFocusScore: Float?,
    /** 今日分心总时长；未授权使用统计时为 null */
    val distractionMs: Long?,
    /** 今日进入分心应用的次数；未授权使用统计时为 null */
    val distractionCount: Int?,
    /** 今日分心时长最多的应用名；无分心或未授权时为 null */
    val topDistractionApp: String?,
    /** 今日最容易分心的小时（0..23）；无分心或未授权时为 null */
    val mostDistractedHour: Int?,
    val hasUsageAccess: Boolean
)

/** 每日专注统计（goalMs 为按当前目标对历史日期的估算值） */
data class DailyFocusStat(
    val epochDay: Long,
    val focusMs: Long,
    val avgFocus: Float?,
    val sessionCount: Int,
    /** 当日分心时长；未授权使用统计时为 null */
    val distractionMs: Long?,
    /** 当日分心次数；未授权使用统计时为 null */
    val distractionCount: Int?,
    val goalMs: Long?
)

/** 应用使用类别构成（share 为 0..1 占比） */
data class AppCategoryShare(
    val category: AppCategory,
    val totalMs: Long,
    val share: Float
)

/**
 * 深度分析结果。
 * focusTrendDelta = 最近 7 天平均专注度（分） − 之前 7 天平均专注度（分）；
 * distractionTrendDelta = 最近 7 天日均分心时长（毫秒） − 之前 7 天日均分心时长（毫秒）。
 */
data class FocusDeepAnalysis(
    val bestFocusHour: Int?,
    val mostDistractedHour: Int?,
    val appUsageComposition: List<AppCategoryShare>,
    val goalCompletionRate: Float?,
    val avgFocusScore: Float?,
    val focusTrendDelta: Float?,
    val distractionTrendDelta: Float?
)

class AnalyticsRepository(
    private val sessionDao: StudySessionDao,
    private val hrDao: HeartRateDao,
    private val metricDao: MetricDao,
    private val usageRepository: UsageStatsRepository
) {
    fun observeSessions(): Flow<List<StudySessionEntity>> = sessionDao.observeAll()

    suspend fun getCompletedSessions(): List<StudySessionEntity> = sessionDao.getCompleted()

    /** 今日学习总时长（含进行中会话） */
    suspend fun todayStudyMs(now: Long = System.currentTimeMillis()): Long {
        val zone = ZoneId.systemDefault()
        val today = TimeUtils.epochDay(now, zone)
        val start = startOfDayMillis(today, zone)
        val end = startOfDayMillis(today + 1, zone)
        return sessionDao.getSince(start)
            .filter { it.startedAt >= start && it.startedAt < end }
            .sumOf { it.activeDurationMs }
    }

    /** 最近 N 天每日学习统计（按日期升序，缺省日期补 0） */
    suspend fun dailyStats(days: Int, now: Long = System.currentTimeMillis()): List<DailyStat> {
        val zone = ZoneId.systemDefault()
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val from = today.minusDays((days - 1).toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        val sessions = sessionDao.getSince(from)
        val byDay = sessions.groupBy { TimeUtils.epochDay(it.startedAt, zone) }
        return (0 until days).map { i ->
            val day = today.minusDays((days - 1 - i).toLong()).toEpochDay()
            val list = byDay[day] ?: emptyList()
            val focusList = list.mapNotNull { it.avgFocus }
            DailyStat(
                epochDay = day,
                totalMs = list.sumOf { it.activeDurationMs },
                avgFocus = if (focusList.isEmpty()) null else focusList.average().toFloat(),
                sessionCount = list.size
            )
        }
    }

    /** 今日概览：专注时长、目标进度、专注度、分心统计 */
    suspend fun todayOverview(goalMinutes: Int?, now: Long = System.currentTimeMillis()): TodayOverview {
        val zone = ZoneId.systemDefault()
        val today = TimeUtils.epochDay(now, zone)
        val start = startOfDayMillis(today, zone)
        val end = startOfDayMillis(today + 1, zone)
        val sessions = sessionDao.getSince(start)
            .filter { it.startedAt >= start && it.startedAt < end && it.status == "completed" }
        val focusMs = sessions.sumOf { it.activeDurationMs }
        val goalMs = goalMinutes?.takeIf { it > 0 }?.toLong()?.times(60_000L)
        val goalProgress = if (goalMs != null && goalMs > 0L) focusMs.toFloat() / goalMs else null
        val focusList = sessions.mapNotNull { it.avgFocus }
        val avgFocus = if (focusList.isNotEmpty()) {
            focusList.average().toFloat()
        } else {
            // 会话尚未结束（avgFocus 未汇总）时，用今日真实专注度采样估算
            val metricFocus = runCatching {
                metricDao.getBetween(start, now).mapNotNull { it.focusScore }
            }.getOrDefault(emptyList())
            if (metricFocus.isEmpty()) null else metricFocus.average().toFloat()
        }

        val hasAccess = runCatching { usageRepository.hasUsageAccess() }.getOrDefault(false)
        val report = if (hasAccess) {
            // 仅统计今日专注会话期间的分心，不把一整天非专注时段的使用算作分心
            val intervals = runCatching { focusIntervals(start, now, now) }.getOrDefault(emptyList())
            runCatching { usageRepository.distractionReportWithin(intervals, start, now) }.getOrNull()
        } else null
        val distractionMs = report?.totalDistractionMs
        val distractionCount = report?.distractionCount
        val topDistractionApp = report?.apps?.firstOrNull { it.distractionMs > 0L }?.label
        val mostDistractedHour = peakHour(report?.hourlyDistractionMs)

        return TodayOverview(
            epochDay = today,
            focusMs = focusMs,
            goalMs = goalMs,
            goalProgress = goalProgress,
            sessionCount = sessions.size,
            avgSessionMs = if (sessions.isEmpty()) 0L else focusMs / sessions.size,
            avgFocusScore = avgFocus,
            distractionMs = distractionMs,
            distractionCount = distractionCount,
            topDistractionApp = topDistractionApp,
            mostDistractedHour = mostDistractedHour,
            hasUsageAccess = hasAccess
        )
    }

    /** 最近 N 天每日专注统计（按日期升序，缺省日期补 0） */
    suspend fun dailyFocusStats(
        days: Int,
        goalMinutes: Int?,
        now: Long = System.currentTimeMillis()
    ): List<DailyFocusStat> {
        if (days <= 0) return emptyList()
        val zone = ZoneId.systemDefault()
        val today = TimeUtils.epochDay(now, zone)
        return dailyFocusStatsRange(today - (days - 1), today, goalMinutes)
    }

    /** 指定 epochDay 区间（含起止）的每日专注统计 */
    suspend fun dailyFocusStatsRange(
        fromEpochDay: Long,
        toEpochDay: Long,
        goalMinutes: Int?
    ): List<DailyFocusStat> {
        if (toEpochDay < fromEpochDay) return emptyList()
        val zone = ZoneId.systemDefault()
        val from = startOfDayMillis(fromEpochDay, zone)
        val to = startOfDayMillis(toEpochDay + 1, zone)
        val sessions = sessionDao.getSince(from)
            .filter { it.startedAt >= from && it.startedAt < to }
        val byDay = sessions.groupBy { TimeUtils.epochDay(it.startedAt, zone) }
        val hasAccess = runCatching { usageRepository.hasUsageAccess() }.getOrDefault(false)
        val distractionByDay: Map<Long, UsageStatsRepository.DailyDistractionStat> = if (hasAccess) {
            // 每日分心只统计当天专注会话期间
            val intervals = runCatching {
                focusIntervals(from, to, System.currentTimeMillis())
            }.getOrDefault(emptyList())
            runCatching { usageRepository.dailyDistractionWithin(intervals, from, to) }
                .getOrDefault(emptyList())
                .associateBy { it.epochDay }
        } else emptyMap()
        val goalMs = goalMinutes?.takeIf { it > 0 }?.toLong()?.times(60_000L)

        val count = (toEpochDay - fromEpochDay + 1).toInt().coerceAtLeast(0)
        val result = ArrayList<DailyFocusStat>(count)
        var day = fromEpochDay
        while (day <= toEpochDay) {
            val list = byDay[day] ?: emptyList()
            val focusList = list.mapNotNull { it.avgFocus }
            val distraction = distractionByDay[day]
            result.add(
                DailyFocusStat(
                    epochDay = day,
                    focusMs = list.sumOf { it.activeDurationMs },
                    avgFocus = if (focusList.isEmpty()) null else focusList.average().toFloat(),
                    sessionCount = list.size,
                    distractionMs = if (hasAccess) (distraction?.distractionMs ?: 0L) else null,
                    distractionCount = if (hasAccess) (distraction?.distractionCount ?: 0) else null,
                    goalMs = goalMs
                )
            )
            day++
        }
        return result
    }

    /** 深度分析：最佳专注时段、最容易分心时段、应用构成、目标完成率、周对比 */
    suspend fun deepAnalysis(
        days: Int,
        goalMinutes: Int?,
        now: Long = System.currentTimeMillis()
    ): FocusDeepAnalysis {
        val span = days.coerceAtLeast(1)
        val zone = ZoneId.systemDefault()
        val today = TimeUtils.epochDay(now, zone)
        val fromDay = today - (span - 1)
        val from = startOfDayMillis(fromDay, zone)
        val daily = dailyFocusStatsRange(fromDay, today, goalMinutes)

        // 周对比固定为「最近 7 天 vs 之前 7 天」，因此至少查询最近 14 天
        val weekStartDay = today - 6
        val prevStartDay = today - 13
        val prevEndDay = today - 7
        val queryFromDay = minOf(fromDay, prevStartDay)
        val queryFrom = startOfDayMillis(queryFromDay, zone)
        val allSessions = sessionDao.getSince(queryFrom)
            .filter { it.startedAt >= queryFrom && it.startedAt <= now }
        val sessionsInRange = allSessions.filter { it.startedAt >= from }

        // 最佳专注时段：按小时聚合专注度采样均值
        val metrics = runCatching { metricDao.getBetween(from, now) }.getOrDefault(emptyList())
        val focusByHour = HashMap<Int, ArrayList<Float>>()
        for (m in metrics) {
            val score = m.focusScore ?: continue
            val hour = Instant.ofEpochMilli(m.timestamp).atZone(zone).hour
            focusByHour.getOrPut(hour) { ArrayList() }.add(score)
        }
        val bestFocusHour = focusByHour.entries
            .maxByOrNull { it.value.average() }
            ?.key

        val hasAccess = runCatching { usageRepository.hasUsageAccess() }.getOrDefault(false)
        val distractionReport = if (hasAccess) {
            val intervals = runCatching { focusIntervals(from, now, now) }.getOrDefault(emptyList())
            runCatching { usageRepository.distractionReportWithin(intervals, from, now) }.getOrNull()
        } else null
        val mostDistractedHour = peakHour(distractionReport?.hourlyDistractionMs)

        // 应用使用类别构成（来自使用统计，EXCLUDED 不参与）
        val appUsageComposition: List<AppCategoryShare> = if (hasAccess) {
            val summary = runCatching { usageRepository.usageBetween(from, now) }.getOrNull()
            val apps = summary?.apps.orEmpty()
                .filter { it.focusAttribute != AppFocusAttribute.EXCLUDED }
            val total = apps.sumOf { it.totalMs }
            if (total > 0L) {
                apps.groupBy { it.category }
                    .map { (category, list) ->
                        val ms = list.sumOf { it.totalMs }
                        AppCategoryShare(
                            category = category,
                            totalMs = ms,
                            share = ms.toFloat() / total
                        )
                    }
                    .sortedByDescending { it.totalMs }
            } else emptyList()
        } else emptyList()

        // 目标完成率：按当前目标对历史日期估算（仅统计有专注记录的天数）
        val goalMs = goalMinutes?.takeIf { it > 0 }?.toLong()?.times(60_000L)
        val goalCompletionRate: Float? = if (goalMs == null) {
            null
        } else {
            val studiedDays = daily.filter { it.sessionCount > 0 }
            if (studiedDays.isEmpty()) null
            else studiedDays.count { it.focusMs >= goalMs }.toFloat() / studiedDays.size
        }

        val focusValues = sessionsInRange.mapNotNull { it.avgFocus }
        val avgFocusScore = if (focusValues.isEmpty()) null else focusValues.average().toFloat()

        // 周对比：最近 7 天 vs 前 7 天均值变化
        val recentFocus = allSessions
            .filter { s ->
                val d = TimeUtils.epochDay(s.startedAt, zone)
                d in weekStartDay..today
            }
            .mapNotNull { it.avgFocus }
        val prevFocus = allSessions
            .filter { s ->
                val d = TimeUtils.epochDay(s.startedAt, zone)
                d in prevStartDay..prevEndDay
            }
            .mapNotNull { it.avgFocus }
        val focusTrendDelta = if (recentFocus.isEmpty() || prevFocus.isEmpty()) {
            null
        } else {
            recentFocus.average().toFloat() - prevFocus.average().toFloat()
        }

        val distractionTrendDelta: Float? = if (!hasAccess) {
            null
        } else {
            val weekFrom = startOfDayMillis(prevStartDay, zone)
            val weekTo = startOfDayMillis(today + 1, zone)
            val weekIntervals = runCatching {
                focusIntervals(weekFrom, weekTo, now)
            }.getOrDefault(emptyList())
            val stats = runCatching {
                usageRepository.dailyDistractionWithin(weekIntervals, weekFrom, weekTo)
            }.getOrNull()
            if (stats.isNullOrEmpty()) {
                null
            } else {
                val byDay = stats.associateBy { it.epochDay }
                val recentDays = (weekStartDay..today).map { byDay[it] }
                val prevDays = (prevStartDay..prevEndDay).map { byDay[it] }
                if (recentDays.any { it == null } || prevDays.any { it == null }) {
                    null
                } else {
                    val recentAvg = recentDays.filterNotNull().map { it.distractionMs }.average()
                    val prevAvg = prevDays.filterNotNull().map { it.distractionMs }.average()
                    (recentAvg - prevAvg).toFloat()
                }
            }
        }

        return FocusDeepAnalysis(
            bestFocusHour = bestFocusHour,
            mostDistractedHour = mostDistractedHour,
            appUsageComposition = appUsageComposition,
            goalCompletionRate = goalCompletionRate,
            avgFocusScore = avgFocusScore,
            focusTrendDelta = focusTrendDelta,
            distractionTrendDelta = distractionTrendDelta
        )
    }

    /** 今日会话列表（含进行中会话），按开始时间升序 */
    suspend fun todaySessions(now: Long = System.currentTimeMillis()): List<StudySessionEntity> {
        val zone = ZoneId.systemDefault()
        val today = TimeUtils.epochDay(now, zone)
        val start = startOfDayMillis(today, zone)
        val end = startOfDayMillis(today + 1, zone)
        return sessionDao.getSince(start)
            .filter { it.startedAt >= start && it.startedAt < end }
            .sortedBy { it.startedAt }
    }

    /** 指定范围内的专注会话区间（含进行中会话，按累计时长裁剪），用于限制分心统计 */
    private suspend fun focusIntervals(from: Long, to: Long, now: Long): List<LongRange> =
        StudyRepository.focusIntervals(sessionDao.getAll(), from, to, now)

    suspend fun hrBetween(from: Long, to: Long) = hrDao.getBetween(from, to)
    suspend fun metricsBetween(from: Long, to: Long): List<MetricSampleEntity> =
        metricDao.getBetween(from, to)

    /** 组装某次学习的统一时间轴（心率 + 压力 + 专注度） */
    suspend fun sessionTimeline(sessionId: Long): List<TimelinePoint> {
        val hr = hrDao.getBySession(sessionId)
        val metrics = metricDao.getBySession(sessionId)
        val map = sortedMapOf<Long, TimelinePoint>()
        for (h in hr) {
            map[h.timestamp] = TimelinePoint(timestamp = h.timestamp, bpm = h.bpm)
        }
        for (m in metrics) {
            val existing = map[m.timestamp]
            map[m.timestamp] = TimelinePoint(
                timestamp = m.timestamp,
                bpm = existing?.bpm,
                stress = m.stressScore,
                focus = m.focusScore
            )
        }
        return map.values.toList()
    }

    /** 心率时间序列（用于曲线） */
    suspend fun hrSeries(from: Long, to: Long): List<Pair<Long, Int>> =
        hrDao.getBetween(from, to).map { it.timestamp to it.bpm }

    suspend fun stressSeries(from: Long, to: Long): List<Pair<Long, Float>> =
        metricDao.getBetween(from, to).mapNotNull { m -> m.stressScore?.let { m.timestamp to it } }

    suspend fun focusSeries(from: Long, to: Long): List<Pair<Long, Float>> =
        metricDao.getBetween(from, to).mapNotNull { m -> m.focusScore?.let { m.timestamp to it } }

    private fun peakHour(hourly: List<Long>?): Int? {
        if (hourly.isNullOrEmpty()) return null
        val max = hourly.maxOrNull() ?: 0L
        if (max <= 0L) return null
        val idx = hourly.indexOf(max)
        return if (idx in 0..23) idx else null
    }

    private fun startOfDayMillis(epochDay: Long, zone: ZoneId): Long =
        LocalDate.ofEpochDay(epochDay).atStartOfDay(zone).toInstant().toEpochMilli()
}
