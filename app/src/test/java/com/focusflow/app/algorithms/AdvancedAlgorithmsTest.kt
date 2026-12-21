package com.focusflow.app.algorithms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 新增算法模块测试：信号质量、HRV 特征、疲劳独立模块、多模态专注融合与引擎接入。
 * 仅覆盖新契约，不改动既有测试断言。
 */
class AdvancedAlgorithmsTest {

    // ── 测试辅助 ──

    private fun reading(t: Long, bpm: Int, rr: List<Float> = emptyList(), contact: Boolean? = true) =
        HrReading(timestamp = t, bpm = bpm, rrIntervalsMs = rr, contactDetected = contact)

    private fun steadyReadings(
        endAt: Long,
        count: Int,
        stepMs: Long = 1_000L,
        bpm: Int = 70
    ): List<HrReading> = (0 until count).map { i ->
        reading(endAt - (count - 1 - i) * stepMs, bpm)
    }

    private fun baseline(hrv: Float? = 50f, resting: Float? = 60f) = BaselineProfile(
        restingHr = resting,
        hrvRmssd = hrv,
        sampleCount = 200,
        updatedAt = 0L
    )

    private fun goodBehavior() = BehaviorSignals(
        distractionRatio = 0.05f,
        switchCount = 2,
        currentAppIsDistraction = false,
        distractionCount = 0,
        distractionMs = 3_000L,
        trackedUsageMs = 60_000L,
        effectiveFocusMs = 900_000L,
        goalProgress = 0.8f,
        usageAccessGranted = true
    )

    // ── 信号质量 ──

    @Test
    fun signalQualityEmptyReturnsUnreliableZero() {
        val result = SignalQuality.evaluate(emptyList())
        assertEquals(0f, result.qualityScore, 0.0001f)
        assertFalse(result.isReliable)
        assertTrue(result.reasons.any { it.contains("无心率数据") })
        assertEquals(0, result.validSampleCount)
    }

    @Test
    fun signalQualitySteadyOneHzIsReliable() {
        val now = 1_000_000L
        val readings = steadyReadings(endAt = now, count = 60)
        val result = SignalQuality.evaluate(readings, windowMs = 60_000L, now = now)
        assertTrue(result.isReliable)
        assertTrue(result.qualityScore >= SignalQuality.RELIABLE_SCORE_THRESHOLD)
        assertEquals(0, result.missingCount)
        assertTrue(result.continuityScore > 0.9f)
        assertEquals(60, result.validSampleCount)
    }

    @Test
    fun signalQualityDetectsGapsAndLowerContinuity() {
        val now = 100_000L
        val fresh = SignalQuality.evaluate(steadyReadings(now, 40), windowMs = 60_000L, now = now)
        val gapped = SignalQuality.evaluate(
            listOf(
                reading(now - 40_000L, 70),
                reading(now - 39_000L, 70),
                reading(now - 38_000L, 70),
                reading(now - 10_000L, 70),
                reading(now - 9_000L, 70),
                reading(now, 70)
            ),
            windowMs = 60_000L,
            now = now
        )
        assertTrue(gapped.missingCount >= 1)
        assertTrue(gapped.reasons.isNotEmpty())
        assertTrue(gapped.continuityScore < fresh.continuityScore)
        assertTrue(gapped.qualityScore < fresh.qualityScore)
    }

    @Test
    fun signalQualityFlagsStaleTail() {
        val now = 1_000_000L
        val stale = SignalQuality.evaluate(
            steadyReadings(endAt = now - 40_000L, count = 30),
            windowMs = 60_000L,
            now = now
        )
        assertTrue(stale.reasons.any { it.contains("延迟") })
        assertFalse(stale.isReliable)
        assertTrue(stale.maxGapMs > 30_000L)
    }

    @Test
    fun signalQualityRejectsAllInvalidHr() {
        val now = 100_000L
        val readings = (0 until 20).map { reading(now - (20 - it) * 1_000L, 300) }
        val result = SignalQuality.evaluate(readings, windowMs = 60_000L, now = now)
        assertEquals(0, result.validSampleCount)
        assertFalse(result.isReliable)
    }

    // ── HRV 特征 ──

    @Test
    fun hrvFeaturesInvalidWithoutRr() {
        val readings = steadyReadings(100_000L, 40).map { it.copy(rrIntervalsMs = emptyList()) }
        val result = HrvFeatures.computeFromReadings(readings)
        assertFalse(result.isValid)
        assertEquals(0, result.sampleCount)
        assertEquals(0.0, result.rmssd, 0.0001)
        assertEquals(0.0, result.sdnn, 0.0001)
    }

    @Test
    fun hrvFeaturesInvalidWhenInsufficientSamples() {
        val result = HrvFeatures.compute(List(10) { if (it % 2 == 0) 800L else 820L })
        assertFalse(result.isValid)
        assertEquals(10, result.sampleCount)
        assertEquals(0.0, result.rmssd, 0.0001)
    }

    @Test
    fun hrvFeaturesComputesKnownRmssd() {
        // 交替 800 / 820 ms：相邻差值恒为 20ms → RMSSD = 20ms，pNN50 = 0
        val rr = List(30) { if (it % 2 == 0) 800L else 820L }
        val result = HrvFeatures.compute(rr)
        assertTrue(result.isValid)
        assertEquals(30, result.sampleCount)
        assertEquals(20.0, result.rmssd, 0.0001)
        assertEquals(0.0, result.pnn50, 0.0001)
        assertEquals(810.0, result.meanRr, 0.001)
        assertEquals(kotlin.math.ln(20.0), result.lnRmssd, 0.0001)
    }

    @Test
    fun hrvFeaturesConstantRrHasZeroRmssd() {
        val result = HrvFeatures.compute(List(30) { 800L })
        assertTrue(result.isValid)
        assertEquals(0.0, result.rmssd, 0.0001)
        assertEquals(0.0, result.pnn50, 0.0001)
    }

    @Test
    fun hrvFeaturesRespectsDiscontinuityBoundary() {
        // 15 个 800ms + BLE 断层 + 15 个 1100ms：若跨断层计算 RMSSD 会混入 300ms 跳变；
        // 正确实现会按段清洗，断层前后的突变不进入相邻差值。
        val readings = ArrayList<HrReading>()
        val t0 = 1_000_000L
        for (i in 0 until 15) {
            readings.add(reading(t0 + i * 1_000L, 75, rr = listOf(800f)))
        }
        for (i in 0 until 15) {
            readings.add(
                reading(t0 + (15 + i) * 1_000L, 60, rr = listOf(1100f))
                    .copy(rrDiscontinuityBefore = i == 0)
            )
        }
        val result = HrvFeatures.computeFromReadings(readings)
        assertTrue(result.isValid)
        assertEquals(30, result.sampleCount)
        assertEquals(0.0, result.rmssd, 0.0001)
    }

    @Test
    fun hrvFeaturesFiltersOutOfRangeAndJumps() {
        val rr = ArrayList<Long>()
        for (i in 0 until 32) rr.add(800L)
        rr.add(150L)   // 超出生理范围
        rr.add(2500L)  // 超出生理范围
        rr.add(1500L)  // 相对上一有效 800ms 跳变 > 20%，应剔除
        val result = HrvFeatures.compute(rr)
        assertTrue(result.isValid)
        assertEquals(32, result.sampleCount)
        assertEquals(0.0, result.rmssd, 0.0001)
    }

    // ── 疲劳独立模块 ──

    @Test
    fun fatigueUnavailableBeforeTenMinutes() {
        val estimator = FatigueEstimator()
        val now = 1_000_000L
        val result = estimator.estimate(
            elapsedTaskMs = 9 * 60_000L,
            recentReadings = steadyReadings(now, 30),
            timestamp = now
        )
        assertNull(result.score)
        assertEquals(Availability.UNAVAILABLE, result.availability)
        assertFalse(result.isValid)
        assertTrue(result.reasons.any { it.contains("10 分钟") })
        assertEquals(AlgorithmVersion.VERSION, result.algorithmVersion)
    }

    @Test
    fun fatigueUnavailableWithInsufficientSamples() {
        val estimator = FatigueEstimator()
        val now = 1_000_000L
        val result = estimator.estimate(
            elapsedTaskMs = 20 * 60_000L,
            recentReadings = steadyReadings(now, 5),
            timestamp = now
        )
        assertNull(result.score)
        assertEquals(Availability.UNAVAILABLE, result.availability)
        assertTrue(result.reasons.any { it.contains("采样不足") })
        assertEquals(5, result.sampleCount)
    }

    @Test
    fun fatigueUnavailableWhenStaleOrLowQuality() {
        val estimator = FatigueEstimator()
        val now = 1_000_000L
        val stale = estimator.estimate(
            elapsedTaskMs = 20 * 60_000L,
            recentReadings = steadyReadings(now - 40_000L, 30),
            timestamp = now
        )
        assertNull(stale.score)
        assertEquals(Availability.UNAVAILABLE, stale.availability)
        assertTrue(stale.reasons.any { it.contains("断连") || it.contains("质量") })

        val lowQuality = estimator.estimate(
            elapsedTaskMs = 20 * 60_000L,
            recentReadings = steadyReadings(now, 30),
            signalQuality = SignalQualityResult(
                qualityScore = 0.1f,
                isReliable = false,
                reasons = listOf("测试低质量")
            ),
            timestamp = now
        )
        assertNull(lowQuality.score)
        assertEquals(Availability.UNAVAILABLE, lowQuality.availability)
        assertEquals(0.1f, lowQuality.dataQuality, 0.0001f)
    }

    @Test
    fun fatigueAvailableAndBoundedWithoutHrv() {
        val estimator = FatigueEstimator()
        val now = 1_000_000L
        val result = estimator.estimate(
            elapsedTaskMs = 30 * 60_000L,
            recentReadings = steadyReadings(now, 60),
            baseline = null,
            recentRmssd = null,
            earlierRmssd = null,
            earlierAvgHr = 70f,
            timestamp = now,
            windowMs = 120_000L
        )
        assertNotNull(result.score)
        assertEquals(Availability.AVAILABLE, result.availability)
        assertTrue(result.isValid)
        assertEquals(FatigueEstimator.levelOf(result.score!!), result.level)
        assertNotNull(result.timeOnTaskScore)
        assertNull(result.hrvDeclineScore)
        assertNotNull(result.hrDriftScore)
        assertTrue(result.confidence <= FatigueEstimator.NO_HRV_CONFIDENCE_CAP + 0.0001f)
        assertTrue(result.reasons.any { it.contains("疲劳") })
        assertTrue(result.reasons.any { it.contains("无有效 HRV") })
        assertEquals(120_000L, result.windowMs)
    }

    @Test
    fun fatigueRisesWithHrvDropComparedToNoDrop() {
        val now = 1_000_000L
        val readings = steadyReadings(now, 60)
        fun run(currentRmssd: Float?): FatigueResult = FatigueEstimator().estimate(
            elapsedTaskMs = 30 * 60_000L,
            recentReadings = readings,
            baseline = baseline(hrv = 50f),
            recentRmssd = currentRmssd,
            earlierRmssd = 50f,
            earlierAvgHr = 68f,
            timestamp = now
        )
        val noDrop = run(50f)
        val dropped = run(20f)
        assertNotNull(noDrop.hrvDeclineScore)
        assertNotNull(dropped.hrvDeclineScore)
        assertTrue(dropped.hrvDeclineScore!! > noDrop.hrvDeclineScore!!)
        assertTrue(dropped.score!! > noDrop.score!!)
        assertTrue(dropped.reasons.any { it.contains("HRV") })
    }

    @Test
    fun fatigueMicroBreakRelievesScore() {
        val now = 1_000_000L
        val readings = steadyReadings(now, 60)
        fun run(microBreakMs: Long): FatigueResult = FatigueEstimator().estimate(
            elapsedTaskMs = 45 * 60_000L,
            recentReadings = readings,
            earlierAvgHr = 70f,
            microBreakMs = microBreakMs,
            timestamp = now
        )
        val continuous = run(0L)
        val rested = run(15 * 60_000L)
        assertTrue(rested.score!! < continuous.score!!)
    }

    @Test
    fun fatigueHandlesNaNAndNegativeInputsWithoutCrash() {
        val estimator = FatigueEstimator()
        val now = 1_000_000L
        val readings = steadyReadings(now, 60)
        val nanResult = estimator.estimate(
            elapsedTaskMs = 30 * 60_000L,
            recentReadings = readings,
            recentRmssd = Float.NaN,
            earlierRmssd = Float.NaN,
            earlierAvgHr = Float.NaN,
            microBreakMs = -5_000L,
            timestamp = now
        )
        assertNotNull(nanResult.score)
        assertNull(nanResult.hrvDeclineScore)
        assertTrue(nanResult.confidence <= FatigueEstimator.NO_HRV_CONFIDENCE_CAP + 0.0001f)

        val negative = estimator.estimate(
            elapsedTaskMs = -60_000L,
            recentReadings = readings,
            timestamp = now
        )
        assertNull(negative.score)
        assertEquals(Availability.UNAVAILABLE, negative.availability)
    }

    @Test
    fun fatigueEstimatorIsStatelessAcrossIndependentCalls() {
        val estimator = FatigueEstimator()
        val now = 1_000_000L
        val readings = steadyReadings(now, 60)
        fun call(elapsedMs: Long, rmssd: Float?): FatigueResult = estimator.estimate(
            elapsedTaskMs = elapsedMs,
            recentReadings = readings,
            baseline = baseline(hrv = 50f),
            recentRmssd = rmssd,
            earlierRmssd = 50f,
            earlierAvgHr = 68f,
            timestamp = now
        )
        val first = call(15 * 60_000L, 50f)
        call(120 * 60_000L, 15f)
        val again = call(15 * 60_000L, 50f)
        assertEquals(first.score, again.score)
        assertEquals(first.timeOnTaskScore!!, again.timeOnTaskScore!!, 0.0001f)
    }

    // ── 学习行为分（辅助指标，v6 起不再是规范专注度） ──

    @Test
    fun behaviorFocusUnavailableForIdlePausedAndShortElapsed() {
        val estimator = FocusEstimator()
        val now = 1_000_000L
        val idle = estimator.estimate(FocusState.IDLE, 10 * 60_000L, goodBehavior(), timestamp = now)
        assertNull(idle.score)
        assertTrue(idle.auxiliary)
        assertEquals(Availability.UNAVAILABLE, idle.availability)
        assertFalse(idle.sufficient)

        val paused = estimator.estimate(FocusState.PAUSED, 10 * 60_000L, goodBehavior(), timestamp = now)
        assertNull(paused.score)
        assertEquals(Availability.UNAVAILABLE, paused.availability)

        val shortElapsed = estimator.estimate(FocusState.STUDYING, 30_000L, goodBehavior(), timestamp = now)
        assertNull(shortElapsed.score)
        assertEquals(Availability.UNAVAILABLE, shortElapsed.availability)
    }

    @Test
    fun behaviorFocusDurationCurveChangesContinuouslyWithoutPlateau() {
        // 15–120 分钟不得出现固定平台：30 / 60 / 100 分钟应持续缓慢上升
        val at30 = FocusEstimator.durationCurveScore(30f)
        val at60 = FocusEstimator.durationCurveScore(60f)
        val at100 = FocusEstimator.durationCurveScore(100f)
        assertTrue(at60 > at30)
        assertTrue(at100 > at60)
        assertTrue(at60 - at30 < 5f)
        assertTrue(at100 - at60 < 5f)
        // 超过 120 分钟后温和回落
        val at120 = FocusEstimator.durationCurveScore(120f)
        val at200 = FocusEstimator.durationCurveScore(200f)
        assertTrue(at200 < at120)
        assertEquals(at120, FocusEstimator.effectiveDurationScore(120 * 60_000L), 0.0001f)
    }

    @Test
    fun behaviorFocusIsAuxiliaryAndKeepsFinePrecision() {
        val estimator = FocusEstimator()
        val now = 1_000_000L
        val result = estimator.estimate(
            state = FocusState.STUDYING,
            elapsedStudyMs = 10 * 60_000L,
            behavior = goodBehavior(),
            timestamp = now,
            dataQuality = 0.9f
        )
        assertNotNull(result.score)
        assertTrue(result.auxiliary)
        assertNotNull(result.scoreFine)
        assertEquals(result.score, kotlin.math.round(result.scoreFine!!.toDouble()).toInt())
        assertEquals(FocusEstimator.quantize(result.scoreFine!!), result.scoreFine!!, 0.0001f)
        assertEquals(Availability.AVAILABLE, result.availability)
        assertTrue(result.components.isNotEmpty())
        assertEquals(1f, result.components.sumOf { it.weight.toDouble() }.toFloat(), 0.001f)
        assertNull(result.physiologyScore)
    }

    @Test
    fun behaviorFocusUnauthorizedCapsConfidenceAndSkipsBehaviorComponents() {
        val estimator = FocusEstimator()
        val now = 1_000_000L
        val noGoal = estimator.estimate(
            state = FocusState.STUDYING,
            elapsedStudyMs = 5 * 60_000L,
            behavior = BehaviorSignals(usageAccessGranted = false),
            timestamp = now
        )
        assertNotNull(noGoal.score)
        assertTrue(noGoal.confidence <= FocusEstimator.UNAUTHORIZED_DURATION_ONLY_CONFIDENCE_CAP + 0.0001f)
        assertEquals(1, noGoal.components.size)
        assertEquals("有效专注时长", noGoal.components.first().label)

        val withGoal = estimator.estimate(
            state = FocusState.STUDYING,
            elapsedStudyMs = 5 * 60_000L,
            behavior = BehaviorSignals(usageAccessGranted = false, goalProgress = 0.5f),
            timestamp = now
        )
        assertNotNull(withGoal.score)
        assertTrue(withGoal.confidence <= FocusEstimator.UNAUTHORIZED_WITH_GOAL_CONFIDENCE_CAP + 0.0001f)
        assertEquals(2, withGoal.components.size)
    }

    @Test
    fun behaviorFocusResetClearsTrendState() {
        val estimator = FocusEstimator()
        val now = 1_000_000L
        val high = goodBehavior()
        val first = estimator.estimate(FocusState.STUDYING, 30 * 60_000L, high, timestamp = now)
        val lowBehavior = goodBehavior().copy(distractionRatio = 0.9f, switchCount = 40)
        val second = estimator.estimate(FocusState.STUDYING, 30 * 60_000L, lowBehavior, timestamp = now + 10_000L)
        assertEquals(MetricTrend.FALLING, second.trend)
        estimator.reset()
        val afterReset = estimator.estimate(FocusState.STUDYING, 30 * 60_000L, lowBehavior, timestamp = now + 20_000L)
        assertEquals(MetricTrend.STABLE, afterReset.trend)
        assertNotNull(first.score)
    }

    // ── 引擎接入：规范模型输出与辅助行为分分离 ──

    @Test
    fun engineWithoutModelsOutputsNullModelScoresAndAuxiliaryBehaviorFocus() {
        val engine = AlgorithmEngine()
        val t0 = 10_000_000L
        val baseline = baseline(hrv = 50f, resting = 60f)
        val behavior = goodBehavior().copy(effectiveFocusMs = 20 * 60_000L)
        for (i in 0 until 200) {
            engine.onReading(
                reading(
                    t0 - 199_000L + i * 1_000L,
                    bpm = 75,
                    rr = listOf(850f + (i % 3) * 10f)
                )
            )
        }
        val snap = engine.snapshot(t0, FocusState.STUDYING, 20 * 60_000L, baseline, behavior = behavior)

        // 规范专注度 / 压力只能来自已校准模型；无模型时必须为 null
        assertNull(snap.focus.score)
        assertEquals(Availability.UNAVAILABLE, snap.focus.availability)
        assertFalse(snap.focus.auxiliary)
        assertTrue(snap.focus.reason.isNotBlank())
        assertNull(snap.stress.score)
        assertEquals(Availability.UNAVAILABLE, snap.stress.availability)
        assertTrue(snap.stress.reason.contains("模型"))

        // 辅助学习行为分可用且明确标记 auxiliary
        val behaviorFocus = snap.behaviorFocus
        assertNotNull(behaviorFocus)
        behaviorFocus!!
        assertTrue(behaviorFocus.auxiliary)
        assertNotNull(behaviorFocus.score)
        assertNotNull(behaviorFocus.scoreFine)
        assertEquals(Availability.AVAILABLE, behaviorFocus.availability)

        // 信号质量详细结果可用
        assertNotNull(snap.signalQualityDetail)
        assertTrue(snap.signalQualityDetail!!.qualityScore > 0.6f)

        // 疲劳独立输出
        val fatigue = snap.fatigue
        assertNotNull(fatigue.score)
        assertEquals(Availability.AVAILABLE, fatigue.availability)
        assertTrue(fatigue.isValid)
        assertTrue(fatigue.score!! in 0..100)
        assertEquals(FatigueEstimator.levelOf(fatigue.score!!), fatigue.level)
        assertNotNull(fatigue.timeOnTaskScore)
        assertNotNull(fatigue.hrDriftScore)
        assertEquals(120_000L, fatigue.windowMs)
        assertTrue(fatigue.reasons.any { it.contains("疲劳") })
        assertEquals(AlgorithmVersion.VERSION, fatigue.algorithmVersion)

        // 断连 40 秒未更新：疲劳与规范专注不可用；辅助行为分仍可用（不依赖心率）
        val stale = engine.snapshot(
            t0 + 40_000L, FocusState.STUDYING, 20 * 60_000L + 40_000L, baseline, behavior = behavior
        )
        assertNull(stale.fatigue.score)
        assertEquals(Availability.UNAVAILABLE, stale.fatigue.availability)
        assertTrue(stale.fatigue.reasons.any { it.contains("未更新") })
        assertNull(stale.focus.score)
        assertEquals(Availability.UNAVAILABLE, stale.focus.availability)
        assertTrue(stale.focus.reason.contains("模型"))
        assertNotNull(stale.behaviorFocus)
        assertNotNull(stale.behaviorFocus!!.score)
        assertEquals(Availability.AVAILABLE, stale.behaviorFocus!!.availability)
    }

    @Test
    fun engineBehaviorFocusChangesOverTimeAndKeepsFinePrecision() {
        val engine = AlgorithmEngine()
        val t0 = 10_000_000L
        val baseline = baseline()
        val behavior = goodBehavior().copy(effectiveFocusMs = 10 * 60_000L)
        val early = engine.snapshot(t0, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = behavior)
        val later = engine.snapshot(t0 + 60_000L, FocusState.STUDYING, 70 * 60_000L, baseline, behavior = behavior)
        val earlyFine = early.behaviorFocus!!.scoreFine!!
        val laterFine = later.behaviorFocus!!.scoreFine!!
        assertTrue(laterFine > earlyFine)
        assertEquals(FocusEstimator.quantize(laterFine), laterFine, 0.0001f)
    }

    @Test
    fun engineConcurrentOnReadingAndSnapshotIsThreadSafe() {
        val engine = AlgorithmEngine()
        val t0 = 10_000_000L
        val baseline = baseline()
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val writer = Thread {
            try {
                for (i in 0 until 400) {
                    engine.onReading(reading(t0 + i * 1_000L, bpm = 72, rr = listOf(830f, 835f)))
                }
            } catch (t: Throwable) {
                errors.add(t)
            }
        }
        val readers = (0 until 3).map { idx ->
            Thread {
                try {
                    var n = 0
                    while (running.get() && n < 300) {
                        val snap = engine.snapshot(
                            now = t0 + n * 1_000L,
                            state = FocusState.STUDYING,
                            elapsedStudyMs = 120_000L,
                            baseline = baseline,
                            behavior = goodBehavior()
                        )
                        assertNotNull(snap.stress)
                        assertNotNull(snap.focus)
                        n++
                    }
                } catch (t: Throwable) {
                    errors.add(t)
                }
            }
        }
        writer.start()
        readers.forEach { it.start() }
        writer.join()
        running.set(false)
        readers.forEach { it.join() }
        assertTrue("并发访问出现异常: ${errors.firstOrNull()}", errors.isEmpty())
    }

    @Test
    fun engineFatigueUnavailableWhenIdlePausedOrDisconnected() {
        val engine = AlgorithmEngine()
        val t0 = 10_000_000L
        val baseline = baseline()
        for (i in 0 until 200) {
            engine.onReading(reading(t0 - 199_000L + i * 1_000L, bpm = 72))
        }
        val idle = engine.snapshot(t0, FocusState.IDLE, 0L, baseline)
        assertNull(idle.fatigue.score)
        assertEquals(Availability.UNAVAILABLE, idle.fatigue.availability)
        assertTrue(idle.fatigue.reasons.any { it.contains("未处于自习") })

        val paused = engine.snapshot(t0, FocusState.PAUSED, 20 * 60_000L, baseline)
        assertNull(paused.fatigue.score)
        assertTrue(paused.fatigue.reasons.any { it.contains("暂停") })

        engine.onDisconnected()
        val disconnected = engine.snapshot(t0 + 1_000L, FocusState.STUDYING, 20 * 60_000L, baseline)
        assertNull(disconnected.fatigue.score)
        assertEquals(Availability.UNAVAILABLE, disconnected.fatigue.availability)
        assertNull(disconnected.focus.score)
        assertNull(disconnected.stress.score)
    }

    @Test
    fun engineWithoutRrNeverFakesHrvOrPhysiologyFocusComponent() {
        val engine = AlgorithmEngine()
        val t0 = 10_000_000L
        val baseline = baseline()
        for (i in 0 until 200) {
            engine.onReading(reading(t0 - 199_000L + i * 1_000L, bpm = 72, rr = emptyList()))
        }
        val snap = engine.snapshot(t0, FocusState.STUDYING, 20 * 60_000L, baseline)
        assertNull(snap.rmssd)
        assertNull(snap.physiology.rmssd)
        assertNull(snap.fatigue.hrvDeclineScore)
        assertNull(snap.focus.score)
        assertNotNull(snap.behaviorFocus)
        assertTrue(snap.behaviorFocus!!.auxiliary)
        assertNull(snap.behaviorFocus!!.physiologyScore)
    }
}
