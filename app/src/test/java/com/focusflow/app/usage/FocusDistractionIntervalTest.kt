package com.focusflow.app.usage

import com.focusflow.app.data.db.StudySessionEntity
import com.focusflow.app.data.repository.StudyRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusDistractionIntervalTest {

    @Test
    fun mergeFocusIntervals_clipsAndMergesOverlaps() {
        val merged = mergeFocusIntervals(
            intervals = listOf(100L..199L, 150L..299L, 400L..500L, 50L..80L),
            from = 120L,
            to = 450L
        )
        assertEquals(listOf(120L..299L, 400L..449L), merged)
    }

    @Test
    fun mergeFocusIntervals_ignoresEmptyOrOutside() {
        assertTrue(mergeFocusIntervals(emptyList(), 0L, 100L).isEmpty())
        assertTrue(mergeFocusIntervals(listOf(0L..50L), 100L, 200L).isEmpty())
        assertTrue(mergeFocusIntervals(listOf(100L..100L), 0L, 100L).isEmpty())
    }

    @Test
    fun focusIntervals_onlyCompletedAndActiveSessionsWithinRange() {
        val sessions = listOf(
            StudySessionEntity(
                id = 1,
                startedAt = 1_000L,
                endedAt = 5_000L,
                activeDurationMs = 3_000L,
                pausedTotalMs = 1_000L,
                status = "completed"
            ),
            // 进行中但已暂停/退出：用累计 active+paused 估算结束点，不把之后的空闲时间算进去
            StudySessionEntity(
                id = 2,
                startedAt = 10_000L,
                endedAt = null,
                activeDurationMs = 4_000L,
                pausedTotalMs = 1_000L,
                status = "active"
            ),
            StudySessionEntity(
                id = 3,
                startedAt = 20_000L,
                endedAt = null,
                activeDurationMs = 0L,
                pausedTotalMs = 0L,
                status = "cancelled"
            )
        )
        val intervals = StudyRepository.focusIntervals(sessions, from = 0L, to = 100_000L, now = 100_000L)
        assertEquals(listOf(1_000L..4_999L, 10_000L..14_999L), intervals)
    }

    @Test
    fun focusIntervals_clipsToRequestedRange() {
        val sessions = listOf(
            StudySessionEntity(
                id = 1,
                startedAt = 1_000L,
                endedAt = 9_000L,
                activeDurationMs = 8_000L,
                status = "completed"
            )
        )
        val intervals = StudyRepository.focusIntervals(sessions, from = 3_000L, to = 7_000L, now = 100_000L)
        assertEquals(listOf(3_000L..6_999L), intervals)
    }
}
