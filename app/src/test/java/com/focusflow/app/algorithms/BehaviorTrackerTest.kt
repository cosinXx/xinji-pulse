package com.focusflow.app.algorithms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BehaviorTrackerTest {

    @Test
    fun switchCountCountsRealForegroundPackageChangesOnly() {
        val tracker = BehaviorTracker()
        // 首次采样只建立基线，不计数
        val first = tracker.onSample(1_000L, "com.a", isDistraction = false, known = true)
        assertFalse(first.switchAdded)
        assertEquals(0, tracker.switchCount)

        // 同一应用重复采样不算切换
        tracker.onSample(6_000L, "com.a", isDistraction = false, known = true)
        assertEquals(0, tracker.switchCount)

        val toB = tracker.onSample(11_000L, "com.b", isDistraction = false, known = true)
        assertTrue(toB.switchAdded)
        assertEquals(1, tracker.switchCount)

        // 切回本应用（pkg=null）不算切换，也不改写上一次非本应用包名
        val toSelf = tracker.onSample(16_000L, null, isDistraction = false, known = true)
        assertFalse(toSelf.switchAdded)
        assertEquals(1, tracker.switchCount)
        assertEquals("com.b", tracker.lastForegroundPkg)

        // 短暂切回自身后回到同一应用：不计数
        tracker.onSample(21_000L, "com.b", isDistraction = false, known = true)
        assertEquals(1, tracker.switchCount)

        // 切到另一个应用：+1
        tracker.onSample(26_000L, "com.c", isDistraction = false, known = true)
        assertEquals(2, tracker.switchCount)

        // 持续停留不重复计数
        tracker.onSample(31_000L, "com.c", isDistraction = false, known = true)
        tracker.onSample(36_000L, "com.c", isDistraction = false, known = true)
        assertEquals(2, tracker.switchCount)
    }

    @Test
    fun firstSampleSelfDoesNotMakeNextAppASwitch() {
        val tracker = BehaviorTracker()
        tracker.onSample(1_000L, null, isDistraction = false, known = true)
        tracker.onSample(2_000L, "com.a", isDistraction = false, known = true)
        assertEquals(0, tracker.switchCount)
        tracker.onSample(3_000L, "com.b", isDistraction = false, known = true)
        assertEquals(1, tracker.switchCount)
    }

    @Test
    fun distractionDurationAccumulatesOnlyWhileDistracted() {
        val tracker = BehaviorTracker()
        val started = tracker.onSample(10_000L, "com.game", isDistraction = true, known = true)
        assertTrue(started.distractionStarted)
        assertTrue(started.distractionEntryAdded)
        assertEquals(1, tracker.distractionCount)
        assertEquals(10_000L, tracker.distractionSince)

        tracker.onSample(15_000L, "com.game", isDistraction = true, known = true)
        assertEquals(5_000L, tracker.activeDistractionMs(15_000L))
        assertEquals(1, tracker.distractionCount)

        // 离开分心应用：结算到 25_000L，共 15 秒
        val ended = tracker.onSample(25_000L, "com.study", isDistraction = false, known = true)
        assertTrue(ended.distractionEnded)
        assertEquals(15_000L, tracker.distractionAccumulatedMs)
        assertEquals(0L, tracker.distractionSince)
        // 离开后不再增长
        assertEquals(15_000L, tracker.activeDistractionMs(60_000L))
    }

    @Test
    fun distractionCountCountsEntriesAndSwitchesBetweenDistractionApps() {
        val tracker = BehaviorTracker()
        tracker.onSample(1_000L, "com.gameA", isDistraction = true, known = true)
        assertEquals(1, tracker.distractionCount)

        // 分心应用 A → 分心应用 B：算一次新的进入，但连续分心段不重置
        val toB = tracker.onSample(2_000L, "com.gameB", isDistraction = true, known = true)
        assertTrue(toB.distractionEntryAdded)
        assertFalse(toB.distractionStarted)
        assertEquals(2, tracker.distractionCount)
        assertEquals(1_000L, tracker.distractionSince)

        // 停留在 B 不重复计数
        tracker.onSample(3_000L, "com.gameB", isDistraction = true, known = true)
        assertEquals(2, tracker.distractionCount)

        // 离开后再进入 A：再次计数
        tracker.onSample(4_000L, "com.study", isDistraction = false, known = true)
        tracker.onSample(5_000L, "com.gameA", isDistraction = true, known = true)
        assertEquals(3, tracker.distractionCount)
    }

    @Test
    fun pauseSettlesDistractionAndExcludesPauseTime() {
        val tracker = BehaviorTracker()
        tracker.onSample(10_000L, "com.game", isDistraction = true, known = true)
        tracker.onPause(20_000L)
        // 10s..20s 已结算
        assertEquals(10_000L, tracker.distractionAccumulatedMs)
        assertEquals(0L, tracker.distractionSince)
        // 暂停后不再增长：100s 时仍为已结算的 10s
        assertEquals(10_000L, tracker.activeDistractionMs(100_000L))

        // 暂停期间（20s..100s）不应继续累计
        tracker.onResume()
        val ended = tracker.onSample(105_000L, "com.study", isDistraction = false, known = true)
        assertTrue(ended.distractionEnded)
        assertEquals(10_000L, tracker.distractionAccumulatedMs)
    }

    @Test
    fun resumeIntoSameDistractionDoesNotDoubleCountEntry() {
        val tracker = BehaviorTracker()
        tracker.onSample(10_000L, "com.game", isDistraction = true, known = true)
        tracker.onPause(20_000L)
        tracker.onResume()
        val resumed = tracker.onSample(100_000L, "com.game", isDistraction = true, known = true)
        assertFalse(resumed.distractionEntryAdded)
        assertFalse(resumed.distractionStarted)
        assertEquals(1, tracker.distractionCount)
        assertEquals(100_000L, tracker.distractionSince)
        assertEquals(10_000L, tracker.distractionAccumulatedMs)

        // 恢复后的分心时长重新累计
        tracker.onPause(105_000L)
        assertEquals(15_000L, tracker.distractionAccumulatedMs)
    }

    @Test
    fun resumeDoesNotCountAppChangeDuringPauseAsSwitch() {
        val tracker = BehaviorTracker()
        tracker.onSample(1_000L, "com.a", isDistraction = false, known = true)
        tracker.onPause(2_000L)
        // 暂停期间用户切到 B
        tracker.onResume()
        tracker.onSample(100_000L, "com.b", isDistraction = false, known = true)
        assertEquals(0, tracker.switchCount)
        // 恢复后正常切换仍计数
        tracker.onSample(105_000L, "com.c", isDistraction = false, known = true)
        assertEquals(1, tracker.switchCount)
    }

    @Test
    fun unknownSampleDoesNotChangeState() {
        val tracker = BehaviorTracker()
        tracker.onSample(1_000L, "com.a", isDistraction = false, known = true)
        tracker.onSample(2_000L, "com.game", isDistraction = true, known = false)
        assertEquals(0, tracker.switchCount)
        assertEquals(0, tracker.distractionCount)
        assertEquals(0L, tracker.distractionAccumulatedMs)
        assertEquals("com.a", tracker.lastForegroundPkg)
    }

    @Test
    fun resetClearsAllSessionState() {
        val tracker = BehaviorTracker()
        tracker.onSample(1_000L, "com.game", isDistraction = true, known = true)
        tracker.onSample(2_000L, "com.game", isDistraction = true, known = true)
        tracker.onSample(3_000L, "com.other", isDistraction = false, known = true)
        assertTrue(tracker.distractionAccumulatedMs > 0L)
        assertTrue(tracker.distractionCount > 0)
        assertTrue(tracker.switchCount > 0)

        tracker.reset()
        assertEquals(0L, tracker.distractionAccumulatedMs)
        assertEquals(0, tracker.distractionCount)
        assertEquals(0, tracker.switchCount)
        assertEquals(0L, tracker.distractionSince)
        assertNull(tracker.lastForegroundPkg)
        assertEquals(0L, tracker.activeDistractionMs(10_000L))

        // reset 后重新开始，首次采样重新建立基线不误计切换
        tracker.onSample(20_000L, "com.game", isDistraction = false, known = true)
        assertEquals(0, tracker.switchCount)
        assertEquals(0, tracker.distractionCount)
    }

    @Test
    fun foregroundTrackerHandlesForegroundAndBackgroundEvents() {
        val tracker = ForegroundTracker()
        assertEquals("com.self", tracker.apply(listOf(
            ForegroundEvent(1L, "com.self", ForegroundEventType.FOREGROUND)
        )))
        // 其他应用的后台事件不影响当前前台
        assertEquals("com.self", tracker.apply(listOf(
            ForegroundEvent(2L, "com.other", ForegroundEventType.BACKGROUND)
        )))
        assertEquals("com.app", tracker.apply(listOf(
            ForegroundEvent(3L, "com.app", ForegroundEventType.FOREGROUND)
        )))
        assertEquals("com.app", tracker.apply(listOf(
            ForegroundEvent(4L, "com.other", ForegroundEventType.BACKGROUND)
        )))
        assertNull(tracker.apply(listOf(
            ForegroundEvent(5L, "com.app", ForegroundEventType.BACKGROUND)
        )))
        tracker.apply(listOf(ForegroundEvent(6L, "com.app", ForegroundEventType.FOREGROUND)))
        tracker.reset()
        assertNull(tracker.currentPackage)
    }
}
