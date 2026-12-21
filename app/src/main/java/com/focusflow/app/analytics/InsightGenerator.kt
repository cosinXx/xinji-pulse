package com.focusflow.app.analytics

import kotlin.math.abs
import kotlin.math.roundToInt

/** 洞察类型：积极 / 提醒 / 中性 / 数据不足 */
enum class InsightKind { POSITIVE, WARNING, NEUTRAL, INSUFFICIENT }

/** 一条专注结论（evidence 引用真实统计数字，不编造原因） */
data class FocusInsight(
    val title: String,
    val body: String,
    val kind: InsightKind,
    val evidence: String? = null
)

/**
 * 纯 Kotlin 洞察生成器：只基于传入的真实统计生成结论；
 * 证据不足时输出 [InsightKind.INSUFFICIENT] 与固定文案，不猜测、不编造原因。
 */
object InsightGenerator {

    const val INSUFFICIENT_TEXT = "数据不足，暂无法给出结论"

    /** 分心时长 / (专注 + 分心) 达到该比例视为「分心偏高」 */
    private const val HIGH_DISTRACTION_RATIO = 0.30f
    /** 周对比专注度变化小于该分值视为持平 */
    private const val FOCUS_TREND_FLAT = 2f
    /** 周对比日均分心时长变化小于 1 分钟视为持平 */
    private const val DISTRACTION_TREND_FLAT_MS = 60_000f
    private const val GOAL_RATE_GOOD = 0.8f
    private const val GOAL_RATE_LOW = 0.4f

    fun generate(
        today: TodayOverview,
        daily: List<DailyFocusStat>,
        deep: FocusDeepAnalysis
    ): List<FocusInsight> {
        val insights = ArrayList<FocusInsight>()
        insights.add(goalInsight(today))
        insights.add(distractionInsight(today))
        topDistractionInsight(today)?.let { insights.add(it) }
        insights.add(mostDistractedHourInsight(today, deep))
        insights.add(bestFocusHourInsight(deep))
        insights.add(goalCompletionInsight(deep))
        insights.add(focusTrendInsight(deep))
        insights.add(distractionTrendInsight(deep))
        insights.add(dailyFocusInsight(daily))
        return insights
    }

    private fun insufficient(title: String, evidence: String? = null): FocusInsight =
        FocusInsight(
            title = title,
            body = INSUFFICIENT_TEXT,
            kind = InsightKind.INSUFFICIENT,
            evidence = evidence
        )

    private fun goalInsight(today: TodayOverview): FocusInsight {
        val goalMs = today.goalMs
        val progress = today.goalProgress
        if (goalMs == null || goalMs <= 0L || progress == null) {
            return insufficient("今日专注目标")
        }
        val pct = (progress * 100f).roundToInt()
        val evidence =
            "今日累计专注 ${formatDuration(today.focusMs)} / 目标 ${formatDuration(goalMs)}（完成 $pct%）"
        return if (progress >= 1f) {
            FocusInsight(
                title = "今日专注目标已达成",
                body = "今日累计专注 ${formatDuration(today.focusMs)}，已完成目标 ${formatDuration(goalMs)}（$pct%）。",
                kind = InsightKind.POSITIVE,
                evidence = evidence
            )
        } else {
            val remain = (goalMs - today.focusMs).coerceAtLeast(0L)
            FocusInsight(
                title = "今日专注目标进行中",
                body = "今日累计专注 ${formatDuration(today.focusMs)}，距离目标 ${formatDuration(goalMs)} 还差 ${formatDuration(remain)}（完成 $pct%）。",
                kind = InsightKind.NEUTRAL,
                evidence = evidence
            )
        }
    }

    private fun distractionInsight(today: TodayOverview): FocusInsight {
        val distractionMs = today.distractionMs
        val count = today.distractionCount
        if (!today.hasUsageAccess || distractionMs == null || count == null) {
            return insufficient("分心情况")
        }
        val total = today.focusMs + distractionMs
        if (total <= 0L) {
            return insufficient("分心情况")
        }
        val ratio = distractionMs.toFloat() / total
        val pct = (ratio * 100f).roundToInt()
        val evidence =
            "分心时长 ${formatDuration(distractionMs)}，专注时长 ${formatDuration(today.focusMs)}，分心占专注与分心总时长 $pct%，进入分心应用 $count 次"
        return when {
            distractionMs == 0L -> FocusInsight(
                title = "今日暂无分心记录",
                body = "今日已统计到的分心应用使用时长为 0，进入分心应用 0 次。",
                kind = InsightKind.POSITIVE,
                evidence = evidence
            )
            ratio >= HIGH_DISTRACTION_RATIO -> FocusInsight(
                title = "今日分心时长偏高",
                body = "今日分心应用共使用 ${formatDuration(distractionMs)}，占专注与分心总时长的 $pct%，进入分心应用 $count 次。",
                kind = InsightKind.WARNING,
                evidence = evidence
            )
            else -> FocusInsight(
                title = "今日存在一定分心",
                body = "今日分心应用共使用 ${formatDuration(distractionMs)}，占专注与分心总时长的 $pct%，进入分心应用 $count 次。",
                kind = InsightKind.NEUTRAL,
                evidence = evidence
            )
        }
    }

    private fun topDistractionInsight(today: TodayOverview): FocusInsight? {
        val distractionMs = today.distractionMs
        if (!today.hasUsageAccess || distractionMs == null) {
            return insufficient("最多分心应用")
        }
        // 没有分心记录时由「分心情况」结论覆盖，避免重复
        if (distractionMs <= 0L) return null
        val app = today.topDistractionApp ?: return insufficient("最多分心应用")
        val count = today.distractionCount ?: 0
        val total = today.focusMs + distractionMs
        val ratio = if (total > 0L) distractionMs.toFloat() / total else 0f
        val kind = if (ratio >= HIGH_DISTRACTION_RATIO) InsightKind.WARNING else InsightKind.NEUTRAL
        return FocusInsight(
            title = "最多分心应用：$app",
            body = "今日分心时长最多的应用是「$app」；今日分心总时长 ${formatDuration(distractionMs)}，进入分心应用 $count 次。",
            kind = kind,
            evidence = "最多分心应用：$app；分心总时长 ${formatDuration(distractionMs)}；分心次数 $count"
        )
    }

    private fun mostDistractedHourInsight(today: TodayOverview, deep: FocusDeepAnalysis): FocusInsight {
        val hour = today.mostDistractedHour ?: deep.mostDistractedHour
            ?: return insufficient("最容易分心时段")
        val range = hourRange(hour)
        return FocusInsight(
            title = "最容易分心时段：$range",
            body = "在 $range 时段分心应用使用时长最多，可尝试在该时段把手机放远或开启专注。",
            kind = InsightKind.NEUTRAL,
            evidence = "最容易分心时段：$range"
        )
    }

    private fun bestFocusHourInsight(deep: FocusDeepAnalysis): FocusInsight {
        val hour = deep.bestFocusHour ?: return insufficient("最佳专注时段")
        val range = hourRange(hour)
        return FocusInsight(
            title = "最佳专注时段：$range",
            body = "在 $range 时段平均专注度最高，可以把重要任务安排在这一时段。",
            kind = InsightKind.POSITIVE,
            evidence = "最佳专注时段：$range"
        )
    }

    private fun goalCompletionInsight(deep: FocusDeepAnalysis): FocusInsight {
        val rate = deep.goalCompletionRate ?: return insufficient("目标完成率")
        val pct = (rate * 100f).roundToInt()
        val evidence = "目标完成率 $pct%（按当前目标对历史日期估算）"
        return when {
            rate >= GOAL_RATE_GOOD -> FocusInsight(
                title = "阶段目标完成率较高",
                body = "按当前目标估算，历史有专注记录的天数中目标完成率为 $pct%。",
                kind = InsightKind.POSITIVE,
                evidence = evidence
            )
            rate >= GOAL_RATE_LOW -> FocusInsight(
                title = "阶段目标完成率一般",
                body = "按当前目标估算，历史有专注记录的天数中目标完成率为 $pct%。",
                kind = InsightKind.NEUTRAL,
                evidence = evidence
            )
            else -> FocusInsight(
                title = "阶段目标完成率偏低",
                body = "按当前目标估算，历史有专注记录的天数中目标完成率为 $pct%。",
                kind = InsightKind.WARNING,
                evidence = evidence
            )
        }
    }

    private fun focusTrendInsight(deep: FocusDeepAnalysis): FocusInsight {
        val delta = deep.focusTrendDelta ?: return insufficient("专注度周对比")
        val magnitude = abs(delta)
        val signed = signedDecimal(delta)
        val evidence = "最近 7 天与之前 7 天平均专注度变化 $signed 分"
        return when {
            magnitude < FOCUS_TREND_FLAT -> FocusInsight(
                title = "专注度与上周基本持平",
                body = "最近 7 天平均专注度与之前 7 天基本持平（变化 $signed 分）。",
                kind = InsightKind.NEUTRAL,
                evidence = evidence
            )
            delta > 0f -> FocusInsight(
                title = "专注度较上周提升",
                body = "最近 7 天平均专注度比之前 7 天提升 ${formatDecimal(magnitude)} 分。",
                kind = InsightKind.POSITIVE,
                evidence = evidence
            )
            else -> FocusInsight(
                title = "专注度较上周下降",
                body = "最近 7 天平均专注度比之前 7 天下降 ${formatDecimal(magnitude)} 分。",
                kind = InsightKind.WARNING,
                evidence = evidence
            )
        }
    }

    private fun distractionTrendInsight(deep: FocusDeepAnalysis): FocusInsight {
        val delta = deep.distractionTrendDelta ?: return insufficient("分心时长周对比")
        val magnitude = abs(delta)
        val signed = signedDurationMinutes(delta)
        val evidence = "最近 7 天与之前 7 天日均分心时长变化 $signed"
        return when {
            magnitude < DISTRACTION_TREND_FLAT_MS -> FocusInsight(
                title = "日均分心时长与上周基本持平",
                body = "最近 7 天日均分心时长与之前 7 天基本持平（变化 $signed）。",
                kind = InsightKind.NEUTRAL,
                evidence = evidence
            )
            delta > 0f -> FocusInsight(
                title = "日均分心时长较上周增加",
                body = "最近 7 天日均分心时长比之前 7 天增加 ${formatDuration(magnitude.toLong())}。",
                kind = InsightKind.WARNING,
                evidence = evidence
            )
            else -> FocusInsight(
                title = "日均分心时长较上周减少",
                body = "最近 7 天日均分心时长比之前 7 天减少 ${formatDuration(magnitude.toLong())}。",
                kind = InsightKind.POSITIVE,
                evidence = evidence
            )
        }
    }

    private fun dailyFocusInsight(daily: List<DailyFocusStat>): FocusInsight {
        val studiedDays = daily.filter { it.sessionCount > 0 && it.focusMs > 0L }
        if (studiedDays.isEmpty()) return insufficient("近期专注记录")
        val total = studiedDays.sumOf { it.focusMs }
        val avg = total / studiedDays.size
        val evidence =
            "有专注记录 ${studiedDays.size}/${daily.size} 天，累计 ${formatDuration(total)}，日均 ${formatDuration(avg)}"
        return FocusInsight(
            title = "近期专注概览",
            body = "近 ${daily.size} 天中有 ${studiedDays.size} 天留下专注记录，累计专注 ${formatDuration(total)}，日均 ${formatDuration(avg)}。",
            kind = InsightKind.NEUTRAL,
            evidence = evidence
        )
    }

    private fun hourRange(hour: Int): String {
        val h = ((hour % 24) + 24) % 24
        return "${twoDigits(h)}:00–${twoDigits((h + 1) % 24)}:00"
    }

    private fun twoDigits(value: Int): String = value.toString().padStart(2, '0')

    private fun formatDuration(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalMin = safe / 60_000L
        if (totalMin < 1L) return "${safe / 1000L} 秒"
        val hours = totalMin / 60
        val minutes = totalMin % 60
        return when {
            hours > 0 && minutes > 0 -> "$hours 小时 $minutes 分钟"
            hours > 0 -> "$hours 小时"
            else -> "$minutes 分钟"
        }
    }

    private fun formatDecimal(value: Float): String {
        val rounded = (value * 10f).roundToInt()
        val whole = rounded / 10
        val frac = abs(rounded % 10)
        return "$whole.$frac"
    }

    private fun signedDecimal(value: Float): String {
        val sign = if (value >= 0f) "+" else "-"
        return sign + formatDecimal(abs(value))
    }

    private fun signedDurationMinutes(ms: Float): String {
        val sign = if (ms >= 0f) "+" else "-"
        return "$sign${formatDecimal(abs(ms) / 60_000f)} 分钟"
    }
}
