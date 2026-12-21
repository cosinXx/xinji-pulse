package com.focusflow.app.timer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CountdownMathTest {

    private val target = 60_000L

    private fun remaining(
        endAtWall: Long,
        endAtElapsed: Long,
        nowWall: Long,
        nowElapsed: Long,
        running: Boolean = true,
        paused: Long = 0L,
        targetMs: Long = target
    ) = CountdownMath.remainingMs(
        targetMs = targetMs,
        endAtWall = endAtWall,
        endAtElapsed = endAtElapsed,
        nowWall = nowWall,
        nowElapsed = nowElapsed,
        running = running,
        pausedRemainingMs = paused
    )

    @Test
    fun backgroundElapsedCountsDownByRealTime() {
        val wall0 = 1_700_000_000_000L
        val elapsed0 = 100_000L
        val anchor = CountdownMath.anchor(target, target, wall0, elapsed0)
        // 后台经过 20 秒（界面未刷新）
        assertEquals(40_000L, remaining(anchor.endAtWall, anchor.endAtElapsed, wall0 + 20_000L, elapsed0 + 20_000L))
        // 后台经过 61 秒：到期
        assertEquals(0L, remaining(anchor.endAtWall, anchor.endAtElapsed, wall0 + 61_000L, elapsed0 + 61_000L))
        assertTrue(
            CountdownMath.isExpired(
                target, anchor.endAtWall, anchor.endAtElapsed,
                wall0 + 61_000L, elapsed0 + 61_000L, running = true, pausedRemainingMs = 0L
            )
        )
    }

    @Test
    fun pauseKeepsRemainingAndResumeReanchors() {
        val wall0 = 1_700_000_000_000L
        val elapsed0 = 200_000L
        val anchor = CountdownMath.anchor(target, target, wall0, elapsed0)
        // 运行 15 秒后暂停
        val paused = remaining(anchor.endAtWall, anchor.endAtElapsed, wall0 + 15_000L, elapsed0 + 15_000L)
        assertEquals(45_000L, paused)

        // 暂停期间经过 1 小时，剩余量不变且不判定过期
        val laterWall = wall0 + 3_600_000L
        val laterElapsed = elapsed0 + 3_600_000L
        assertEquals(45_000L, remaining(0L, 0L, laterWall, laterElapsed, running = false, paused = paused))
        assertFalse(
            CountdownMath.isExpired(target, 0L, 0L, laterWall, laterElapsed, running = false, pausedRemainingMs = paused)
        )

        // 继续：按当前时钟重新建立锚点
        val resumed = CountdownMath.anchor(target, paused, laterWall, laterElapsed)
        assertEquals(laterWall + 45_000L, resumed.endAtWall)
        assertEquals(laterElapsed + 45_000L, resumed.endAtElapsed)
        assertEquals(1L, remaining(resumed.endAtWall, resumed.endAtElapsed, laterWall + 44_999L, laterElapsed + 44_999L))
        assertEquals(0L, remaining(resumed.endAtWall, resumed.endAtElapsed, laterWall + 45_000L, laterElapsed + 45_000L))
    }

    @Test
    fun processRecreationRestoresFromPersistedAnchor() {
        val wall0 = 1_700_000_000_000L
        val elapsed0 = 500_000L
        val anchor = CountdownMath.anchor(target, target, wall0, elapsed0)

        // 进程被杀后重建：同一锚点、时钟继续前进
        val restoredRemaining = remaining(anchor.endAtWall, anchor.endAtElapsed, wall0 + 10_000L, elapsed0 + 10_000L)
        assertEquals(50_000L, restoredRemaining)

        // 重建时已过期：应立即结束并只提醒一次
        val expired = remaining(anchor.endAtWall, anchor.endAtElapsed, wall0 + 70_000L, elapsed0 + 70_000L) <= 0L
        assertTrue(expired)
        assertTrue(CountdownMath.shouldTrigger(finished = false, expired = expired))
        assertFalse(CountdownMath.shouldTrigger(finished = true, expired = expired))
    }

    @Test
    fun wallClockChangesDoNotAffectRunningCountdown() {
        val wall0 = 1_700_000_000_000L
        val elapsed0 = 300_000L
        val anchor = CountdownMath.anchor(target, target, wall0, elapsed0)

        // 用户把系统时间调快 2 小时
        assertEquals(
            30_000L,
            remaining(anchor.endAtWall, anchor.endAtElapsed, wall0 + 7_200_000L + 30_000L, elapsed0 + 30_000L)
        )
        // 用户把系统时间调慢 3 小时
        assertEquals(
            30_000L,
            remaining(anchor.endAtWall, anchor.endAtElapsed, wall0 - 10_800_000L + 30_000L, elapsed0 + 30_000L)
        )
        // 调快系统时间不会被误判为过期
        assertFalse(
            CountdownMath.isExpired(
                target, anchor.endAtWall, anchor.endAtElapsed,
                wall0 + 7_200_000L + 10_000L, elapsed0 + 10_000L, running = true, pausedRemainingMs = 0L
            )
        )
    }

    @Test
    fun rebootResetsElapsedRealtimeAndFallsBackToWallClock() {
        val wall0 = 1_700_000_000_000L
        val elapsed0 = 500_000L
        val anchor = CountdownMath.anchor(target, target, wall0, elapsed0)
        assertEquals(560_000L, anchor.endAtElapsed)

        // 设备重启：elapsedRealtime 归零，墙上时钟已过 20 秒
        val afterRebootElapsed = 1_000L
        val afterRebootWall = wall0 + 20_000L
        assertEquals(
            40_000L,
            remaining(anchor.endAtWall, anchor.endAtElapsed, afterRebootWall, afterRebootElapsed)
        )

        // 重启后墙上时钟也已过结束时刻 → 立即到期
        assertEquals(
            0L,
            remaining(anchor.endAtWall, anchor.endAtElapsed, wall0 + 90_000L, 2_000L)
        )
    }

    @Test
    fun duplicateTriggerIsIdempotent() {
        assertTrue(CountdownMath.shouldTrigger(finished = false, expired = true))
        assertFalse(CountdownMath.shouldTrigger(finished = true, expired = true))
        assertFalse(CountdownMath.shouldTrigger(finished = false, expired = false))

        val alerted = mutableSetOf<Long>()
        assertTrue(CountdownMath.claimOnce(alerted, 42L, expired = true))
        assertFalse(CountdownMath.claimOnce(alerted, 42L, expired = true))
        assertTrue(CountdownMath.claimOnce(alerted, 43L, expired = true))
        assertFalse(CountdownMath.claimOnce(alerted, 44L, expired = false))
        assertFalse(CountdownMath.claimOnce(alerted, 44L, expired = false))
    }

    @Test
    fun zeroAndNegativeDurationBoundaries() {
        assertEquals(0L, CountdownMath.totalDurationMs(0, 0, 0))
        assertEquals(0L, CountdownMath.totalDurationMs(-1, -5, -10))
        assertEquals(3_661_000L, CountdownMath.totalDurationMs(1, 1, 1))
        assertEquals(60_000L, CountdownMath.totalDurationMs(0, 1, 0))

        // 目标时长 <= 0：剩余恒为 0 且立即到期
        assertEquals(0L, remaining(0L, 0L, 1_000L, 1_000L, targetMs = 0L))
        assertEquals(0L, remaining(0L, 0L, 1_000L, 1_000L, targetMs = -5_000L))
        assertTrue(
            CountdownMath.isExpired(0L, 0L, 0L, 1_000L, 1_000L, running = true, pausedRemainingMs = 0L)
        )
        assertTrue(
            CountdownMath.isExpired(-1L, 0L, 0L, 1_000L, 1_000L, running = false, pausedRemainingMs = 0L)
        )

        // 已超过结束时刻：剩余钳制为 0，不会出现负数
        assertEquals(0L, remaining(5_000L, 5_000L, 10_000L, 10_000L))
        // 暂停剩余为负：钳制为 0
        assertEquals(0L, remaining(0L, 0L, 10_000L, 10_000L, running = false, paused = -3_000L))
        // 暂停剩余超过目标时长：钳制为目标时长
        assertEquals(target, remaining(0L, 0L, 10_000L, 10_000L, running = false, paused = 999_999L))

        // 剩余量超过目标时长（时钟回拨等异常）：钳制为目标时长
        assertEquals(target, remaining(999_999L, 999_999L, 1_000L, 1_000L))
    }

    @Test
    fun anchorRoundTripAndProgress() {
        val wall = 1_700_000_000_000L
        val elapsed = 10_000L
        val anchor = CountdownMath.anchor(target, 90_000L, wall, elapsed)
        // 剩余量大于目标时按目标时长建立锚点
        assertEquals(wall + target, anchor.endAtWall)
        assertEquals(elapsed + target, anchor.endAtElapsed)

        val half = CountdownMath.anchor(target, 45_000L, wall, elapsed)
        assertEquals(45_000L, remaining(half.endAtWall, half.endAtElapsed, wall, elapsed))
        assertEquals(0f, CountdownMath.progress(target, 60_000L), 0.0001f)
        assertEquals(0.5f, CountdownMath.progress(target, 30_000L), 0.0001f)
        assertEquals(1f, CountdownMath.progress(target, 0L), 0.0001f)
        assertEquals(0f, CountdownMath.progress(0L, 0L), 0.0001f)
    }
}
