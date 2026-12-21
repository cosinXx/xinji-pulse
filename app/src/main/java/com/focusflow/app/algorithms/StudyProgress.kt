package com.focusflow.app.algorithms

/**
 * 学习进度与行为占比的纯计算辅助（便于单元测试与口径统一）：
 *  - 今日累计专注 = 今日已完成/其他会话 activeDurationMs + 当前会话实时 elapsed；
 *  - 分心占比 = 分心时长 / 已统计的会话有效时长（不含暂停）；不足最小统计时长返回 null；
 *  - 跨天按会话 startedAt 归属日（与 AnalyticsRepository 口径一致）。
 */
object StudyProgress {

    /** 分心占比最少统计时长：短于该时长数据不足，返回 null */
    const val MIN_RATIO_TRACKED_MS = 30_000L

    /** 今日累计专注目标范围：最少 10 分钟，最多一整天 24 小时（不再限制 10 小时） */
    const val MIN_DAILY_GOAL_MINUTES = 10
    const val MAX_DAILY_GOAL_MINUTES = 24 * 60

    /** 分心占比（0..1）；trackedMs 不足 minTrackedMs 时返回 null */
    fun distractionRatio(
        distractionMs: Long,
        trackedMs: Long,
        minTrackedMs: Long = MIN_RATIO_TRACKED_MS
    ): Float? {
        if (trackedMs <= minTrackedMs) return null
        if (distractionMs <= 0L) return 0f
        return (distractionMs.toFloat() / trackedMs.toFloat()).coerceIn(0f, 1f)
    }

    /** 今日目标进度（0..1+）；未设置目标（<=0）返回 null */
    fun goalProgress(todayFocusMs: Long, goalMinutes: Int): Float? {
        if (goalMinutes <= 0) return null
        val goalMs = goalMinutes * 60_000L
        if (goalMs <= 0L) return null
        return todayFocusMs.coerceAtLeast(0L).toFloat() / goalMs
    }

    /** 今日累计专注时长 = 今日其他会话累计 + 当前会话实时 elapsed（按需） */
    fun todayFocusMs(todayBaseMs: Long, currentElapsedMs: Long, includeCurrent: Boolean): Long {
        val base = todayBaseMs.coerceAtLeast(0L)
        val current = if (includeCurrent) currentElapsedMs.coerceAtLeast(0L) else 0L
        return base + current
    }

    /** 当前会话是否归属今日（按 startedAt 归属日，跨天会话归属开始日） */
    fun currentSessionCountsForDay(sessionStartedAt: Long, dayStartMs: Long): Boolean =
        sessionStartedAt >= dayStartMs
}
