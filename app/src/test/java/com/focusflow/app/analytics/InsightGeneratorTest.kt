package com.focusflow.app.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightGeneratorTest {

    private fun today(
        focusMinutes: Int = 0,
        goalMinutes: Int? = null,
        hasUsageAccess: Boolean = false,
        distractionMinutes: Int? = null,
        distractionCount: Int? = null,
        topDistractionApp: String? = null,
        mostDistractedHour: Int? = null
    ): TodayOverview {
        val focusMs = focusMinutes * 60_000L
        val goalMs = goalMinutes?.takeIf { it > 0 }?.toLong()?.times(60_000L)
        return TodayOverview(
            epochDay = 20_000L,
            focusMs = focusMs,
            goalMs = goalMs,
            goalProgress = if (goalMs != null && goalMs > 0L) focusMs.toFloat() / goalMs else null,
            sessionCount = if (focusMinutes > 0) 1 else 0,
            avgSessionMs = focusMs,
            avgFocusScore = null,
            distractionMs = distractionMinutes?.let { it * 60_000L },
            distractionCount = distractionCount,
            topDistractionApp = topDistractionApp,
            mostDistractedHour = mostDistractedHour,
            hasUsageAccess = hasUsageAccess
        )
    }

    private fun daily(vararg focusMinutes: Int): List<DailyFocusStat> =
        focusMinutes.mapIndexed { index, minutes ->
            DailyFocusStat(
                epochDay = 20_000L - focusMinutes.size + 1 + index,
                focusMs = minutes * 60_000L,
                avgFocus = if (minutes > 0) 70f else null,
                sessionCount = if (minutes > 0) 1 else 0,
                distractionMs = null,
                distractionCount = null,
                goalMs = null
            )
        }

    private fun deep(
        bestHour: Int? = null,
        mostDistractedHour: Int? = null,
        goalRate: Float? = null,
        avgFocus: Float? = null,
        focusDelta: Float? = null,
        distractionDelta: Float? = null
    ): FocusDeepAnalysis = FocusDeepAnalysis(
        bestFocusHour = bestHour,
        mostDistractedHour = mostDistractedHour,
        appUsageComposition = emptyList(),
        goalCompletionRate = goalRate,
        avgFocusScore = avgFocus,
        focusTrendDelta = focusDelta,
        distractionTrendDelta = distractionDelta
    )

    @Test
    fun insufficientDataYieldsOnlyInsufficientInsights() {
        val insights = InsightGenerator.generate(today(), emptyList(), deep())
        assertTrue(insights.isNotEmpty())
        insights.forEach { insight ->
            assertEquals(InsightKind.INSUFFICIENT, insight.kind)
            assertEquals(InsightGenerator.INSUFFICIENT_TEXT, insight.body)
            assertEquals("数据不足，暂无法给出结论", insight.body)
        }
    }

    @Test
    fun normalDataProducesEvidenceBackedInsights() {
        val insights = InsightGenerator.generate(
            today = today(
                focusMinutes = 50,
                goalMinutes = 60,
                hasUsageAccess = true,
                distractionMinutes = 10,
                distractionCount = 3,
                topDistractionApp = "抖音",
                mostDistractedHour = 21
            ),
            daily = daily(0, 30, 45, 60, 20, 50, 40),
            deep = deep(
                bestHour = 9,
                mostDistractedHour = 21,
                goalRate = 0.6f,
                avgFocus = 72f,
                focusDelta = 5.2f,
                distractionDelta = -180_000f
            )
        )

        val goal = insights.first { it.title.contains("专注目标") }
        assertEquals(InsightKind.NEUTRAL, goal.kind)
        assertTrue(goal.title.contains("进行中"))
        assertNotNull(goal.evidence)
        assertTrue(goal.evidence!!.contains("50 分钟"))
        assertTrue(goal.evidence!!.contains("目标 1 小时"))

        val distraction = insights.first { it.title.contains("分心") && !it.title.contains("应用") }
        assertEquals(InsightKind.NEUTRAL, distraction.kind)
        assertTrue(distraction.body.contains("17%"))

        val topApp = insights.first { it.title.contains("抖音") }
        assertEquals(InsightKind.NEUTRAL, topApp.kind)
        assertNotNull(topApp.evidence)
        assertTrue(topApp.evidence!!.contains("3"))

        val distractedHour = insights.first { it.title.contains("最容易分心时段") }
        assertTrue(distractedHour.title.contains("21:00–22:00"))

        val bestHour = insights.first { it.title.contains("最佳专注时段") }
        assertTrue(bestHour.title.contains("09:00–10:00"))
        assertEquals(InsightKind.POSITIVE, bestHour.kind)

        val goalRate = insights.first { it.title.contains("目标完成率") }
        assertNotNull(goalRate.evidence)
        assertTrue(goalRate.evidence!!.contains("60%"))

        val focusTrend = insights.first { it.title.contains("专注度较上周") }
        assertEquals(InsightKind.POSITIVE, focusTrend.kind)
        assertTrue(focusTrend.body.contains("5.2"))

        val distractionTrend = insights.first { it.title.contains("日均分心时长") }
        assertEquals(InsightKind.POSITIVE, distractionTrend.kind)
        assertTrue(distractionTrend.title.contains("减少"))
        assertTrue(distractionTrend.body.contains("3 分钟"))

        val dailyOverview = insights.first { it.title.contains("近期专注概览") }
        assertNotNull(dailyOverview.evidence)
        assertTrue(dailyOverview.evidence!!.contains("6/7"))

        // 所有有数据的结论都必须带真实数字证据
        insights.filter { it.kind != InsightKind.INSUFFICIENT }.forEach { insight ->
            assertNotNull("缺少 evidence: ${insight.title}", insight.evidence)
            assertFalse(insight.evidence!!.isBlank())
            assertFalse(insight.body.contains(InsightGenerator.INSUFFICIENT_TEXT))
        }
    }

    @Test
    fun goalCompletedProducesPositiveInsight() {
        val insights = InsightGenerator.generate(
            today = today(focusMinutes = 70, goalMinutes = 60),
            daily = daily(60),
            deep = deep()
        )
        val goal = insights.first { it.title.contains("目标已达成") }
        assertEquals(InsightKind.POSITIVE, goal.kind)
        assertNotNull(goal.evidence)
        assertTrue(goal.evidence!!.contains("今日累计专注 1 小时 10 分钟"))
        assertTrue(goal.evidence!!.contains("目标 1 小时"))
        assertTrue(goal.body.contains("117%"))
    }

    @Test
    fun highDistractionProducesWarningInsight() {
        val insights = InsightGenerator.generate(
            today = today(
                focusMinutes = 30,
                hasUsageAccess = true,
                distractionMinutes = 30,
                distractionCount = 5,
                topDistractionApp = "王者荣耀",
                mostDistractedHour = 20
            ),
            daily = daily(30),
            deep = deep(mostDistractedHour = 20)
        )
        val distraction = insights.first { it.title.contains("分心时长偏高") }
        assertEquals(InsightKind.WARNING, distraction.kind)
        assertNotNull(distraction.evidence)
        assertTrue(distraction.evidence!!.contains("50%"))
        assertTrue(distraction.evidence!!.contains("5 次"))

        val topApp = insights.first { it.title.contains("王者荣耀") }
        assertEquals(InsightKind.WARNING, topApp.kind)
    }

    @Test
    fun zeroDistractionWithAccessIsPositiveAndSkipsTopApp() {
        val insights = InsightGenerator.generate(
            today = today(
                focusMinutes = 30,
                hasUsageAccess = true,
                distractionMinutes = 0,
                distractionCount = 0
            ),
            daily = daily(30),
            deep = deep()
        )
        val distraction = insights.first { it.title.contains("暂无分心记录") }
        assertEquals(InsightKind.POSITIVE, distraction.kind)
        assertTrue(insights.none { it.title.contains("最多分心应用") })
    }

    @Test
    fun weeklyComparisonCoversPositiveNegativeAndFlatCases() {
        val up = InsightGenerator.generate(
            today = today(focusMinutes = 20),
            daily = daily(20),
            deep = deep(focusDelta = 8.5f, distractionDelta = 300_000f)
        )
        val focusUp = up.first { it.title.contains("专注度较上周") }
        assertEquals(InsightKind.POSITIVE, focusUp.kind)
        assertTrue(focusUp.title.contains("提升"))
        assertTrue(focusUp.body.contains("8.5"))
        val distractionUp = up.first { it.title.contains("日均分心时长") }
        assertEquals(InsightKind.WARNING, distractionUp.kind)
        assertTrue(distractionUp.title.contains("增加"))
        assertTrue(distractionUp.body.contains("5 分钟"))

        val down = InsightGenerator.generate(
            today = today(focusMinutes = 20),
            daily = daily(20),
            deep = deep(focusDelta = -6.0f, distractionDelta = -120_000f)
        )
        val focusDown = down.first { it.title.contains("专注度较上周") }
        assertEquals(InsightKind.WARNING, focusDown.kind)
        assertTrue(focusDown.title.contains("下降"))
        assertTrue(focusDown.body.contains("6.0"))
        val distractionDown = down.first { it.title.contains("日均分心时长") }
        assertEquals(InsightKind.POSITIVE, distractionDown.kind)
        assertTrue(distractionDown.title.contains("减少"))
        assertTrue(distractionDown.body.contains("2 分钟"))

        val flat = InsightGenerator.generate(
            today = today(focusMinutes = 20),
            daily = daily(20),
            deep = deep(focusDelta = -0.5f, distractionDelta = 20_000f)
        )
        val focusFlat = flat.first { it.title.contains("专注度与上周") }
        assertEquals(InsightKind.NEUTRAL, focusFlat.kind)
        val distractionFlat = flat.first { it.title.contains("日均分心时长与上周") }
        assertEquals(InsightKind.NEUTRAL, distractionFlat.kind)
    }
}
