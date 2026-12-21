package com.focusflow.app.timer

/**
 * 倒计时纯时间计算（不依赖 Android，可在 JVM 单测）。
 *
 * 时间基准：
 * - 运行中的倒计时同时持久化 `endAtWall`（系统墙上时钟）与 `endAtElapsed`（SystemClock.elapsedRealtime）。
 * - 计算剩余时间优先使用单调时钟 elapsedRealtime，免疫用户修改系统时间 / 时区变化；
 * - 设备重启后 elapsedRealtime 归零，此时按 elapsedRealtime 推算的剩余量会超过目标时长，
 *   自动回退到墙上时钟 endAtWall 估算。
 * - 暂停时只保存剩余毫秒数，继续时基于当前时钟重新建立锚点。
 */
object CountdownMath {

    /** 当前时钟快照：wall 用于展示与持久化，elapsedRealtime 用于单调计时 */
    data class Clock(val wallMs: Long, val elapsedRealtimeMs: Long)

    /** 运行中倒计时的结束锚点 */
    data class Anchor(val endAtWall: Long, val endAtElapsed: Long)

    /** 自定义时长换算（小时/分钟/秒），负数按 0 处理 */
    fun totalDurationMs(hours: Int, minutes: Int, seconds: Int): Long {
        val h = hours.coerceAtLeast(0).toLong()
        val m = minutes.coerceAtLeast(0).toLong()
        val s = seconds.coerceAtLeast(0).toLong()
        return (h * 3600L + m * 60L + s) * 1000L
    }

    /**
     * 计算剩余毫秒数（0..targetMs）。
     * @param running 是否运行中；false 时直接返回暂停保存的剩余量
     * @param pausedRemainingMs 暂停时保存的剩余毫秒数
     */
    fun remainingMs(
        targetMs: Long,
        endAtWall: Long,
        endAtElapsed: Long,
        nowWall: Long,
        nowElapsed: Long,
        running: Boolean,
        pausedRemainingMs: Long
    ): Long {
        if (targetMs <= 0L) return 0L
        if (!running) return pausedRemainingMs.coerceIn(0L, targetMs)
        if (endAtWall <= 0L && endAtElapsed <= 0L) return 0L
        val byElapsed = endAtElapsed - nowElapsed
        val byWall = endAtWall - nowWall
        val remaining = when {
            endAtElapsed <= 0L -> byWall
            endAtWall <= 0L -> byElapsed
            // 单调时钟推算超过目标时长：只可能是设备重启导致 elapsedRealtime 归零，回退墙上时钟
            byElapsed > targetMs -> byWall
            else -> byElapsed
        }
        return remaining.coerceIn(0L, targetMs)
    }

    fun remainingMs(
        targetMs: Long,
        endAtWall: Long,
        endAtElapsed: Long,
        clock: Clock,
        running: Boolean,
        pausedRemainingMs: Long
    ): Long = remainingMs(
        targetMs, endAtWall, endAtElapsed, clock.wallMs, clock.elapsedRealtimeMs, running, pausedRemainingMs
    )

    /** 是否已到期（目标时长 <= 0 视为立即到期） */
    fun isExpired(
        targetMs: Long,
        endAtWall: Long,
        endAtElapsed: Long,
        nowWall: Long,
        nowElapsed: Long,
        running: Boolean,
        pausedRemainingMs: Long
    ): Boolean = remainingMs(
        targetMs, endAtWall, endAtElapsed, nowWall, nowElapsed, running, pausedRemainingMs
    ) <= 0L

    /** 开始 / 继续时，根据当前剩余量建立结束锚点 */
    fun anchor(targetMs: Long, remainingMs: Long, nowWall: Long, nowElapsed: Long): Anchor {
        val r = remainingMs.coerceIn(0L, targetMs.coerceAtLeast(0L))
        return Anchor(endAtWall = nowWall + r, endAtElapsed = nowElapsed + r)
    }

    fun progress(targetMs: Long, remainingMs: Long): Float =
        if (targetMs <= 0L) 0f
        else ((targetMs - remainingMs.coerceIn(0L, targetMs)).toFloat() / targetMs).coerceIn(0f, 1f)

    /** 幂等触发判定：仅当尚未结束且已到期时才允许触发一次 */
    fun shouldTrigger(finished: Boolean, expired: Boolean): Boolean = !finished && expired

    /** 幂等认领：同一 id 只有首次到期时返回 true，并记录已提醒 */
    fun claimOnce(alertedIds: MutableSet<Long>, id: Long, expired: Boolean): Boolean {
        if (!expired) return false
        return alertedIds.add(id)
    }
}
