package com.focusflow.app.algorithms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 专注链路回归测试（v6 严格规范重构后）：
 *  - 规范专注度 snapshot.focus 仅由已校准模型输出（无模型时 null）；
 *  - 行为 + 时长 + 目标输出降级为辅助「学习行为分」snapshot.behaviorFocus（auxiliary=true）；
 *  - 仅计时模式、暂停、重置、断连与数据断层下行为分与趋势行为保持稳定。
 */
class FocusPipelineRegressionTest {

    private fun hr(bpm: Int, t: Long, rr: List<Float> = emptyList()) =
        HrReading(timestamp = t, bpm = bpm, rrIntervalsMs = rr)

    private fun baseline(
        restingHr: Float? = 60f,
        hrvRmssd: Float? = 50f,
        sampleCount: Int = 200
    ) = BaselineProfile(restingHr = restingHr, hrvRmssd = hrvRmssd, sampleCount = sampleCount, updatedAt = 0L)

    private fun goodBehavior(goal: Float? = 0.8f) = BehaviorSignals(
        distractionRatio = 0.05f,
        switchCount = 2,
        currentAppIsDistraction = false,
        distractionCount = 0,
        distractionMs = 3_000L,
        trackedUsageMs = 60_000L,
        effectiveFocusMs = 900_000L,
        goalProgress = goal,
        usageAccessGranted = true
    )

    private fun distractedBehavior(goal: Float? = 0.1f) = BehaviorSignals(
        distractionRatio = 0.8f,
        switchCount = 20,
        currentAppIsDistraction = true,
        distractionCount = 10,
        distractionMs = 720_000L,
        trackedUsageMs = 900_000L,
        effectiveFocusMs = 900_000L,
        goalProgress = goal,
        usageAccessGranted = true
    )

    private fun cusumBehavior() = BehaviorSignals(
        distractionRatio = 0.8f,
        switchCount = 2,
        currentAppIsDistraction = true,
        distractionCount = 2,
        goalProgress = 0.5f,
        usageAccessGranted = true
    )

    private fun feedCalibrated(
        engine: AlgorithmEngine,
        t0: Long,
        bpm: Int = 72,
        rr: (Int) -> List<Float> = { emptyList() },
        count: Int = 20,
        stepMs: Long = 10_000L,
        startOffsetMs: Long = 195_000L
    ) {
        for (i in 0 until count) {
            engine.onReading(hr(bpm, t0 - startOffsetMs + i * stepMs, rr(i)))
        }
    }

    // ── 仅计时模式（无任何心率数据）行为专注度 ──

    @Test
    fun timerOnlyWithoutHeartRateStillOutputsBehaviorFocus() {
        val engine = AlgorithmEngine()
        val t0 = 10_000_000L
        val snap = engine.snapshot(
            now = t0,
            state = FocusState.STUDYING,
            elapsedStudyMs = 15 * 60_000L,
            baseline = null,
            behavior = goodBehavior()
        )
        // 无模型：规范专注度为 null，不得用行为分冒充
        assertNull(snap.focus.score)
        assertEquals(Availability.UNAVAILABLE, snap.focus.availability)
        assertTrue(snap.focus.reason.contains("模型"))

        // 辅助学习行为分可用且标记 auxiliary
        val bf = snap.behaviorFocus
        assertNotNull(bf)
        bf!!
        assertTrue(bf.auxiliary)
        assertNotNull(bf.score)
        assertNotNull(bf.scoreFine)
        assertEquals("高", bf.level)
        assertEquals(Availability.AVAILABLE, bf.availability)
        assertTrue(bf.confidence > 0.5f)

        // 无心率：压力 / 生理状态自然不可用，且不应误报「数据中断」
        assertNull(snap.stress.score)
        assertEquals(Availability.UNAVAILABLE, snap.stress.availability)
        assertTrue(snap.stress.reason.contains("有效心率采样"))
        assertFalse(snap.stress.reason.contains("未更新"))
        assertEquals(Availability.UNAVAILABLE, snap.physiology.availability)
        assertTrue(snap.physiology.reason.contains("暂无有效心率采样"))
        assertNull(snap.dataAgeMs)
        assertEquals(0, snap.hrCount)
        assertFalse(snap.calibrated)
    }

    @Test
    fun timerOnlyUnauthorizedFocusUsesDurationAndGoalWithLowConfidence() {
        val engine = AlgorithmEngine()
        val t0 = 10_000_000L
        val unauthorized = BehaviorSignals(
            goalProgress = 0.8f,
            usageAccessGranted = false
        )
        val snap = engine.snapshot(
            now = t0,
            state = FocusState.STUDYING,
            elapsedStudyMs = 10 * 60_000L,
            baseline = null,
            behavior = unauthorized
        )
        val bf = snap.behaviorFocus!!
        assertNotNull(bf.score)
        assertEquals(Availability.AVAILABLE, bf.availability)
        assertTrue(bf.confidence <= FocusEstimator.UNAUTHORIZED_WITH_GOAL_CONFIDENCE_CAP)
        assertEquals(setOf("有效专注时长", "目标推进"), bf.components.map { it.label }.toSet())
        assertTrue(bf.reason.contains("未授权使用统计"))

        // behavior 为 null 时仍按有效专注时长低可信度输出
        val engine2 = AlgorithmEngine()
        val noBehavior = engine2.snapshot(
            now = t0,
            state = FocusState.STUDYING,
            elapsedStudyMs = 10 * 60_000L,
            baseline = null,
            behavior = null
        )
        val bf2 = noBehavior.behaviorFocus!!
        assertNotNull(bf2.score)
        assertTrue(bf2.confidence <= FocusEstimator.UNAUTHORIZED_CONFIDENCE_CAP)
        assertEquals(listOf("有效专注时长"), bf2.components.map { it.label })
    }

    @Test
    fun timerOnlyCusumStillPenalizesSustainedDistraction() {
        val engine = AlgorithmEngine()
        val t0 = 10_000_000L
        val s1 = engine.snapshot(
            t0, FocusState.STUDYING, 10 * 60_000L, null, behavior = cusumBehavior()
        )
        val bf1 = s1.behaviorFocus!!
        assertNotNull(bf1.score)
        assertFalse(bf1.reason.contains("持续升高"))

        val s2 = engine.snapshot(
            t0 + 1_000L, FocusState.STUDYING, 10 * 60_000L, null, behavior = cusumBehavior()
        )
        assertFalse(s2.behaviorFocus!!.reason.contains("持续升高"))

        // 第三次连续高占比：CUSUM 触发，温和下调
        val s3 = engine.snapshot(
            t0 + 2_000L, FocusState.STUDYING, 10 * 60_000L, null, behavior = cusumBehavior()
        )
        val bf3 = s3.behaviorFocus!!
        assertTrue(bf3.reason.contains("分心占比持续升高"))
        assertTrue(bf3.scoreFine!! < bf1.scoreFine!!)
        assertTrue(bf3.score!! < bf1.score!!)
    }

    @Test
    fun switchCountDimensionIsActiveWhenAuthorized() {
        val engine = AlgorithmEngine()
        val t0 = 10_000_000L
        val base = BehaviorSignals(
            distractionRatio = 0.05f,
            switchCount = 0,
            currentAppIsDistraction = false,
            distractionCount = 0,
            goalProgress = 0.8f,
            usageAccessGranted = true
        )
        val snap = engine.snapshot(
            t0, FocusState.STUDYING, 15 * 60_000L, null, behavior = base
        )
        val bf = snap.behaviorFocus!!
        assertEquals(setOf("分心控制", "任务连续性", "有效专注时长", "目标推进"),
            bf.components.map { it.label }.toSet())
        assertEquals(100f, bf.components.first { it.label == "任务连续性" }.score, 0.001f)

        val engine2 = AlgorithmEngine()
        val frequent = engine2.snapshot(
            t0, FocusState.STUDYING, 15 * 60_000L, null, behavior = base.copy(switchCount = 30)
        )
        val bfFrequent = frequent.behaviorFocus!!
        assertEquals(15f, bfFrequent.components.first { it.label == "任务连续性" }.score, 0.001f)
        assertTrue(bfFrequent.scoreFine!! < bf.scoreFine!!)
    }

    // ── 暂停 / 状态切换 / 重置 ──

    @Test
    fun pausedSnapshotReturnsPausedStateWithNullFocusScore() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 72)
        val studying = engine.snapshot(
            t0, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertNotNull(studying.behaviorFocus!!.score)
        // 无模型时规范专注度为 null
        assertNull(studying.focus.score)

        val paused = engine.snapshot(
            t0 + 1_000L, FocusState.PAUSED, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertNull(paused.focus.score)
        assertEquals(FocusState.PAUSED, paused.focus.state)
        assertEquals(Availability.UNAVAILABLE, paused.focus.availability)
        assertEquals("自习已暂停", paused.focus.reason)
        assertEquals("", paused.focus.level)
        assertNull(paused.behaviorFocus!!.score)

        // 恢复后趋势与平滑重置，不跨暂停比较
        val resumed = engine.snapshot(
            t0 + 2_000L, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        val resumedBf = resumed.behaviorFocus!!
        assertNotNull(resumedBf.score)
        assertEquals(MetricTrend.STABLE, resumedBf.trend)
    }

    @Test
    fun resetClearsFocusTrendAndEstimatorStateAcrossSessions() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 72)

        val first = engine.snapshot(
            t0, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertEquals(MetricTrend.STABLE, first.behaviorFocus!!.trend)

        val worse = engine.snapshot(
            t0 + 1_000L, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = distractedBehavior()
        )
        assertEquals(MetricTrend.FALLING, worse.behaviorFocus!!.trend)

        // 新会话 reset 后：趋势不继承上一会话
        engine.reset()
        val t1 = t0 + 1_000_000L
        feedCalibrated(engine, t1, bpm = 72)
        val newSession = engine.snapshot(
            t1, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        val bf = newSession.behaviorFocus!!
        assertNotNull(bf.score)
        assertEquals(MetricTrend.STABLE, bf.trend)
    }

    @Test
    fun disconnectClearsFocusTrendAndEstimatorState() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 72)

        val first = engine.snapshot(
            t0, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertEquals(MetricTrend.STABLE, first.behaviorFocus!!.trend)
        val worse = engine.snapshot(
            t0 + 1_000L, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = distractedBehavior()
        )
        assertEquals(MetricTrend.FALLING, worse.behaviorFocus!!.trend)

        engine.onDisconnected()
        val after = engine.snapshot(
            t0 + 2_000L, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        val bf = after.behaviorFocus!!
        assertNotNull(bf.score)
        assertEquals(MetricTrend.STABLE, bf.trend)
    }

    @Test
    fun staleDataGapResetsFocusTrendForNextSegment() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 72)

        val first = engine.snapshot(
            t0, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertEquals(MetricTrend.STABLE, first.behaviorFocus!!.trend)
        val worse = engine.snapshot(
            t0 + 1_000L, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = distractedBehavior()
        )
        assertEquals(MetricTrend.FALLING, worse.behaviorFocus!!.trend)

        // 超过 STALE_MS 后收到新读数：视为新数据段，趋势清零
        engine.onReading(hr(72, t0 + 40_000L))
        val after = engine.snapshot(
            t0 + 40_000L, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        val bf = after.behaviorFocus!!
        assertNotNull(bf.score)
        assertEquals(MetricTrend.STABLE, bf.trend)
    }

    // ── 基线 / 数据质量边界 ──

    @Test
    fun baselineExcludesNoContactSamples() {
        val noContact = (0 until 40).map {
            HrReading(timestamp = it * 1_000L, bpm = 80, contactDetected = false)
        }
        val profile = BaselineCalculator.compute(noContact)
        assertNull(profile.restingHr)
        assertEquals(0, profile.sampleCount)

        val mixed = (0 until 40).map {
            HrReading(timestamp = it * 1_000L, bpm = 60, contactDetected = true)
        } + (0 until 20).map {
            HrReading(timestamp = (40 + it) * 1_000L, bpm = 180, contactDetected = false)
        }
        val validOnly = BaselineCalculator.compute(mixed)
        assertNotNull(validOnly.restingHr)
        assertEquals(60f, validOnly.restingHr!!, 0.01f)
        assertEquals(40, validOnly.sampleCount)
    }
}
