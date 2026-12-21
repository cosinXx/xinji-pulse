package com.focusflow.app.algorithms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyProgressTest {

    @Test
    fun distractionRatioReturnsNullBeforeMinimumTrackedDuration() {
        assertNull(StudyProgress.distractionRatio(0L, 0L))
        assertNull(StudyProgress.distractionRatio(10_000L, 30_000L))
        assertNull(StudyProgress.distractionRatio(30_000L, 30_000L))
    }

    @Test
    fun distractionRatioComputesAndClamps() {
        val ratio = StudyProgress.distractionRatio(15_000L, 60_000L)
        assertEquals(0.25f, ratio!!, 0.0001f)
        assertEquals(0f, StudyProgress.distractionRatio(0L, 60_000L)!!, 0.0001f)
        // 异常输入不超过 0..1
        assertEquals(1f, StudyProgress.distractionRatio(120_000L, 60_000L)!!, 0.0001f)
        assertEquals(0f, StudyProgress.distractionRatio(-5_000L, 60_000L)!!, 0.0001f)
    }

    @Test
    fun goalProgressUsesGoalMinutesAndHandlesUnsetGoal() {
        assertNull(StudyProgress.goalProgress(3_600_000L, 0))
        assertNull(StudyProgress.goalProgress(3_600_000L, -10))
        assertEquals(0.5f, StudyProgress.goalProgress(30 * 60_000L, 60)!!, 0.0001f)
        assertEquals(1.5f, StudyProgress.goalProgress(90 * 60_000L, 60)!!, 0.0001f)
        assertEquals(0f, StudyProgress.goalProgress(-1_000L, 60)!!, 0.0001f)
    }

    @Test
    fun todayFocusMsAddsCurrentElapsedOnlyWhenIncluded() {
        val base = 20 * 60_000L
        val elapsed = 5 * 60_000L
        assertEquals(25 * 60_000L, StudyProgress.todayFocusMs(base, elapsed, includeCurrent = true))
        assertEquals(20 * 60_000L, StudyProgress.todayFocusMs(base, elapsed, includeCurrent = false))
        assertEquals(0L, StudyProgress.todayFocusMs(-100L, -100L, includeCurrent = true))
    }

    @Test
    fun crossDaySessionBelongsToStartedDay() {
        val dayStart = 1_800_000_000_000L
        assertTrue(StudyProgress.currentSessionCountsForDay(dayStart, dayStart))
        assertTrue(StudyProgress.currentSessionCountsForDay(dayStart + 60_000L, dayStart))
        assertFalse(StudyProgress.currentSessionCountsForDay(dayStart - 1L, dayStart))
    }
}
