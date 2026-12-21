package com.focusflow.app.algorithms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * V6.3 算法优化与稳定性回归测试：
 *  - snapshot 每 2 秒路径：窗口不复制 / 不重复排序 / 不装箱，结果与原语义一致；
 *  - 5 分钟 SDNN 与频域 30 秒缓存复用、超时刷新、运动门控失效与恢复；
 *  - 60s 短窗 / 60–120s 前窗切分与 ΔHR 可用性；
 *  - 学习行为分同时间戳不漂移、趋势基于平滑增量判定避免抖动；
 *  - 标注样本增量追加编码、截断与容错修复；模型训练忽略非有限特征且结果确定；
 *  - 真实数据原则：数据不足时保持 UNAVAILABLE / null，不补零不伪造。
 */
class V63AlgorithmOptimizationTest {

    private fun baseline() = BaselineProfile(
        restingHr = 60f,
        hrvRmssd = 50f,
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

    private fun distractedBehavior() = BehaviorSignals(
        distractionRatio = 0.8f,
        switchCount = 20,
        currentAppIsDistraction = true,
        distractionCount = 10,
        distractionMs = 720_000L,
        trackedUsageMs = 900_000L,
        effectiveFocusMs = 900_000L,
        goalProgress = 0.1f,
        usageAccessGranted = true
    )

    private fun feed(
        engine: AlgorithmEngine,
        startMs: Long,
        count: Int,
        stepMs: Long = 1_000L,
        bpm: (Int) -> Int = { 72 },
        rr: (Int) -> List<Float> = { emptyList() },
        motion: (Int) -> Float? = { null }
    ): Long {
        for (i in 0 until count) {
            engine.onReading(
                HrReading(
                    timestamp = startMs + i * stepMs,
                    bpm = bpm(i),
                    rrIntervalsMs = rr(i),
                    contactDetected = true,
                    motionIntensity = motion(i)
                )
            )
        }
        return startMs + (count - 1) * stepMs
    }

    // ── 1. 信号质量：流式实现与原「排序 + 过滤」语义一致 ──

    @Test
    fun signalQualityIsInvariantToInputOrderAndOutOfWindowSamples() {
        val now = 1_000_000L
        val readings = ArrayList<HrReading>()
        for (i in 0 until 60) {
            val ts = now - 59_000L + i * 1_000L
            val rr = when {
                i % 17 == 0 -> listOf(800f, 2_500f) // 超范围异常
                i % 13 == 0 -> listOf(800f, 4_000f) // 相邻突变异常
                else -> listOf(800f, 820f)
            }
            readings.add(
                HrReading(
                    timestamp = ts,
                    bpm = 70 + (i % 3),
                    rrIntervalsMs = rr,
                    contactDetected = i % 19 != 0
                )
            )
        }
        val ordered = SignalQuality.evaluate(readings = readings, windowMs = 120_000L, now = now)
        val reversed = SignalQuality.evaluate(readings = readings.reversed(), windowMs = 120_000L, now = now)

        assertEquals(ordered.qualityScore, reversed.qualityScore, 1e-6f)
        assertEquals(ordered.isReliable, reversed.isReliable)
        assertEquals(ordered.validSampleCount, reversed.validSampleCount)
        assertEquals(ordered.validRrCount, reversed.validRrCount)
        assertEquals(ordered.abnormalRrRatio, reversed.abnormalRrRatio, 1e-6f)
        assertEquals(ordered.continuityScore, reversed.continuityScore, 1e-6f)
        assertEquals(ordered.missingCount, reversed.missingCount)
        assertEquals(ordered.maxGapMs, reversed.maxGapMs)
        assertEquals(ordered.motionInterferenceDetected, reversed.motionInterferenceDetected)
        assertEquals(ordered.reasons.toSet(), reversed.reasons.toSet())

        // 窗口外旧样本不应影响评估结果（与原 inWindow 过滤一致）
        val old = (0 until 10).map { i ->
            HrReading(
                timestamp = now - 200_000L + i * 1_000L,
                bpm = 150,
                rrIntervalsMs = listOf(400f, 1_500f),
                contactDetected = false
            )
        }
        val inWindow = readings.filter { it.timestamp >= now - 60_000L }
        val withOld = SignalQuality.evaluate(readings = old + inWindow, windowMs = 60_000L, now = now)
        val onlyRecent = SignalQuality.evaluate(readings = inWindow, windowMs = 60_000L, now = now)
        assertEquals(onlyRecent.qualityScore, withOld.qualityScore, 1e-6f)
        assertEquals(onlyRecent.validSampleCount, withOld.validSampleCount)
        assertEquals(onlyRecent.validRrCount, withOld.validRrCount)
        assertEquals(onlyRecent.abnormalRrRatio, withOld.abnormalRrRatio, 1e-6f)
        assertEquals(onlyRecent.continuityScore, withOld.continuityScore, 1e-6f)
        assertEquals(onlyRecent.missingCount, withOld.missingCount)
    }

    @Test
    fun dataQualityAssessKeepsSemanticsForSteadyMotionAndPoorContact() {
        val now = 200_000L
        val steady = (0 until 12).map { i ->
            HrReading(timestamp = now - 11_000L + i * 1_000L, bpm = 70, contactDetected = true)
        }
        val steadyReport = DataQualityEngine.assess(
            recent = steady,
            now = now,
            hrvQuality = 0f,
            validCount = 12,
            invalidCount = 0
        )
        assertEquals(1f, steadyReport.freshness, 1e-6f)
        assertEquals(1f, steadyReport.continuity, 1e-6f)
        assertEquals(1f, steadyReport.validRatio, 1e-6f)
        assertFalse(steadyReport.motionSuspected)
        assertFalse(steadyReport.contactPoor)
        assertTrue(steadyReport.notes.isEmpty())

        val alternating = (0 until 12).map { i ->
            HrReading(
                timestamp = now - 11_000L + i * 1_000L,
                bpm = if (i % 2 == 0) 60 else 110,
                contactDetected = true
            )
        }
        val motionReport = DataQualityEngine.assess(
            recent = alternating,
            now = now,
            hrvQuality = 0f,
            validCount = 12,
            invalidCount = 0
        )
        assertTrue(motionReport.motionSuspected)
        assertTrue(motionReport.notes.any { it.contains("运动") })

        val noContact = (0 until 12).map { i ->
            HrReading(timestamp = now - 11_000L + i * 1_000L, bpm = 70, contactDetected = false)
        }
        val contactReport = DataQualityEngine.assess(
            recent = noContact,
            now = now,
            hrvQuality = 0f,
            validCount = 12,
            invalidCount = 0
        )
        assertTrue(contactReport.contactPoor)
        assertTrue(contactReport.notes.any { it.contains("贴合") })
    }

    // ── 2. 5 分钟缓存与窗口切分 ──

    @Test
    fun fiveMinuteHrvCacheIsReusedWithin30sAndRefreshedAfterInterval() {
        val engine = AlgorithmEngine()
        val t0 = 5_000_000L
        val start = t0 - 309_000L
        for (i in 0 until 310) {
            engine.onReading(
                HrReading(
                    timestamp = start + i * 1_000L,
                    bpm = 72,
                    rrIntervalsMs = listOf(820f, 840f),
                    contactDetected = true
                )
            )
        }
        val first = engine.snapshot(t0, FocusState.STUDYING, 15 * 60_000L, baseline(), behavior = goodBehavior())
        assertTrue(first.hrvSpec!!.fiveMinute.valid)

        val withinInterval = engine.snapshot(
            t0 + 10_000L, FocusState.STUDYING, 15 * 60_000L, baseline(), behavior = goodBehavior()
        )
        // 30 秒内复用同一缓存对象，避免每 2 秒重复计算
        assertSame(first.hrvSpec!!.fiveMinute, withinInterval.hrvSpec!!.fiveMinute)
        assertSame(first.hrvSpec!!.frequency, withinInterval.hrvSpec!!.frequency)

        val afterInterval = engine.snapshot(
            t0 + 31_000L, FocusState.STUDYING, 15 * 60_000L, baseline(), behavior = goodBehavior()
        )
        assertNotSame(first.hrvSpec!!.fiveMinute, afterInterval.hrvSpec!!.fiveMinute)
        // 长窗首部已过期，剩余跨度不足 5 分钟：必须标无效而非拿短窗冒充
        assertFalse(afterInterval.hrvSpec!!.fiveMinute.valid)
        assertTrue(afterInterval.hrvSpec!!.fiveMinute.reason.contains("5 分钟"))
    }

    @Test
    fun shortWindowAndPrevWindowSplitProducesDeltaHr() {
        val engine = AlgorithmEngine()
        val t0 = 6_000_000L
        val start = t0 - 119_000L
        for (i in 0 until 120) {
            val rr = if (i < 60) {
                listOf(800f, 800f)
            } else {
                listOf(800f, 820f)
            }
            engine.onReading(
                HrReading(
                    timestamp = start + i * 1_000L,
                    bpm = 75,
                    rrIntervalsMs = rr,
                    contactDetected = true
                )
            )
        }
        val snap = engine.snapshot(t0, FocusState.STUDYING, 15 * 60_000L, baseline(), behavior = goodBehavior())
        val short = snap.hrvSpec!!.shortWindow
        assertTrue(short.valid)
        assertTrue(short.rmssdMs!! > 10f)
        // 60–120s 前窗（恒定 800ms）与 60s 短窗（均值约 810ms）心率不同 → ΔHR 可用且为负
        val deltaHr = snap.specModel!!.deltaHrBpm
        assertNotNull(deltaHr)
        assertTrue(deltaHr!! < 0f)
    }

    @Test
    fun motionGatingInvalidatesLongHrvCacheAndRecoversAfterWindowPrunes() {
        // 缩小 HR 窗口便于让高运动读数在 10s 后被 prune；长窗仍为 5 分钟
        val engine = AlgorithmEngine(windowMs = 10_000L)
        val t0 = 8_000_000L
        val start = t0 - 309_000L
        for (i in 0 until 310) {
            engine.onReading(
                HrReading(
                    timestamp = start + i * 1_000L,
                    bpm = 72,
                    rrIntervalsMs = listOf(820f, 840f),
                    contactDetected = true,
                    motionIntensity = 0.1f
                )
            )
        }
        val before = engine.snapshot(t0, FocusState.STUDYING, 15 * 60_000L, baseline(), behavior = goodBehavior())
        assertTrue(before.hrvSpec!!.fiveMinute.valid)

        engine.onReading(
            HrReading(
                timestamp = t0 + 2_000L,
                bpm = 72,
                rrIntervalsMs = listOf(820f, 840f),
                contactDetected = true,
                motionIntensity = 0.9f
            )
        )
        val gated = engine.snapshot(
            t0 + 2_000L, FocusState.STUDYING, 15 * 60_000L, baseline(), behavior = goodBehavior()
        )
        assertFalse(gated.hrvSpec!!.fiveMinute.valid)
        assertTrue(gated.hrvSpec!!.fiveMinute.reason.contains("高运动"))
        assertFalse(gated.hrvSpec!!.frequency.valid)
        assertTrue(gated.hrvSpec!!.shortWindow.reason.contains("高运动"))
        assertNull(gated.activation.index)
        assertNull(gated.rmssd)

        // 高运动读数移出 HR 窗口后恢复计算
        engine.onReading(
            HrReading(
                timestamp = t0 + 13_000L,
                bpm = 72,
                rrIntervalsMs = listOf(820f, 840f),
                contactDetected = true,
                motionIntensity = 0.1f
            )
        )
        val recovered = engine.snapshot(
            t0 + 13_000L, FocusState.STUDYING, 15 * 60_000L, baseline(), behavior = goodBehavior()
        )
        assertFalse(recovered.hrvSpec!!.fiveMinute.reason.contains("高运动"))
        assertTrue(recovered.hrvSpec!!.fiveMinute.valid)
    }

    // ── 3. 学习行为分：同时间戳不漂移、趋势不抖动 ──

    @Test
    fun behaviorFocusDoesNotDriftAtSameTimestampAndTrendUsesSmoothedDelta() {
        val engine = AlgorithmEngine()
        val t0 = 10_000_000L
        val base = baseline()
        // 每 10s 一条，共 20 条，覆盖 195s，满足校准条件
        feed(engine, t0 - 195_000L, 20, stepMs = 10_000L)

        val first = engine.snapshot(t0, FocusState.STUDYING, 15 * 60_000L, base, behavior = goodBehavior())
        val bf1 = first.behaviorFocus!!
        assertEquals(MetricTrend.STABLE, bf1.trend)

        // 同一时间戳重复快照（即使行为信号变化）不应产生无时间流逝的漂移
        val repeat = engine.snapshot(t0, FocusState.STUDYING, 15 * 60_000L, base, behavior = distractedBehavior())
        val bfRepeat = repeat.behaviorFocus!!
        assertEquals(bf1.scoreFine!!, bfRepeat.scoreFine!!, 1e-6f)
        assertEquals(MetricTrend.STABLE, bfRepeat.trend)

        // 轻微行为变化（分心占比 0.05 → 0.06）不应触发 RISING/FALLING 抖动
        val slight = engine.snapshot(
            t0 + 1_000L,
            FocusState.STUDYING,
            15 * 60_000L,
            base,
            behavior = goodBehavior().copy(distractionRatio = 0.06f)
        )
        assertEquals(MetricTrend.STABLE, slight.behaviorFocus!!.trend)

        // 明显变差：平滑下降并标记 FALLING
        val worse = engine.snapshot(
            t0 + 2_000L, FocusState.STUDYING, 15 * 60_000L, base, behavior = distractedBehavior()
        )
        val bfWorse = worse.behaviorFocus!!
        assertTrue(bfWorse.scoreFine!! < bf1.scoreFine!!)
        assertEquals(MetricTrend.FALLING, bfWorse.trend)
    }

    // ── 4. 标注编码与模型训练链路稳定性 ──

    private fun labeledSamples(count: Int = 40): List<LabeledSample> {
        val out = ArrayList<LabeledSample>(count)
        for (i in 0 until count) {
            val t = i / (count - 1).toDouble()
            val row = listOf(
                60.0 + 35.0 * t, 5.0 * t, 4.0 - 0.8 * t, 50.0 - 15.0 * t, 20.0 - 15.0 * t,
                30.0 - 10.0 * t, 45.0 - 8.0 * t, -2.0 + 4.0 * t, -2.0 + 4.0 * t, 25.0,
                if (i % 2 == 0) 1.0 else 0.0, if (i % 2 == 0) 0.0 else 1.0
            )
            out.add(
                LabeledSample(
                    timestamp = 1_000L + i,
                    features = row,
                    stressLabel = if (t > 0.5) 1 else 0,
                    focusLabel = (80.0 - 55.0 * t).toFloat()
                )
            )
        }
        return out
    }

    @Test
    fun appendSampleRawMatchesBatchEncodeAndTrimsOldest() {
        val samples = (0 until 5).map { i ->
            LabeledSample(
                timestamp = 1_000L + i,
                participantId = "p$i",
                features = listOf(
                    70.0 + i, 1.25, -0.5 + i * 0.1, 3.123456789, 50.0, 20.0,
                    30.0, 0.5, -0.4, 25.0, 1.0, 0.0
                ),
                stressLabel = i % 2,
                focusLabel = 60f + i
            )
        }
        var raw = ""
        for (s in samples) raw = SpecModelCodec.appendSampleRaw(raw, s, maxSamples = 100)
        assertEquals(SpecModelCodec.encodeSamples(samples), raw)
        val decoded = SpecModelCodec.decodeSamples(raw)
        assertEquals(samples.size, decoded.size)
        for (i in samples.indices) {
            val a = samples[i]
            val b = decoded[i]
            assertEquals(a.timestamp, b.timestamp)
            assertEquals(a.participantId, b.participantId)
            assertEquals(a.stressLabel, b.stressLabel)
            assertEquals(a.focusLabel!!, b.focusLabel!!, 1e-4f)
            assertEquals(a.features.size, b.features.size)
            for (j in a.features.indices) {
                assertTrue(abs(a.features[j] - b.features[j]) <= 1e-6 * maxOf(1.0, abs(a.features[j])))
            }
        }

        // 超过 maxSamples 时截断最旧行
        var trimmed = ""
        for (s in samples) trimmed = SpecModelCodec.appendSampleRaw(trimmed, s, maxSamples = 3)
        val kept = SpecModelCodec.decodeSamples(trimmed)
        assertEquals(listOf(1_002L, 1_003L, 1_004L), kept.map { it.timestamp })

        var single = ""
        for (s in samples) single = SpecModelCodec.appendSampleRaw(single, s, maxSamples = 1)
        val keptSingle = SpecModelCodec.decodeSamples(single)
        assertEquals(1, keptSingle.size)
        assertEquals(1_004L, keptSingle[0].timestamp)

        // 异常原始串（乱码 / 仅尾随换行的 header）回退修复，不丢新样本
        val repaired = SpecModelCodec.appendSampleRaw("garbage\nbad-line", samples[0], maxSamples = 10)
        assertEquals(listOf(samples[0].timestamp), SpecModelCodec.decodeSamples(repaired).map { it.timestamp })
        val repairedHeader = SpecModelCodec.appendSampleRaw("labeled-samples-v1\n", samples[0], maxSamples = 10)
        assertEquals(listOf(samples[0].timestamp), SpecModelCodec.decodeSamples(repairedHeader).map { it.timestamp })
    }

    @Test
    fun modelTrainerIgnoresNonFiniteRowsAndIsDeterministic() {
        val valid = labeledSamples(40)
        val withBad = valid + (0 until 3).map { i ->
            LabeledSample(
                timestamp = 9_000L + i,
                features = List(12) { idx -> if (idx == 3) Double.NaN else 1.0 },
                stressLabel = i % 2,
                focusLabel = 70f
            )
        }
        val first = SpecModelTrainer.train(withBad)
        val second = SpecModelTrainer.train(withBad)
        assertNotNull(first.models)
        assertNotNull(second.models)
        assertNotNull(first.models!!.stress)
        assertNotNull(first.models!!.focus)
        val feature = valid[0].features.toDoubleArray()
        assertEquals(
            first.models!!.stress!!.predictScore(feature),
            second.models!!.stress!!.predictScore(feature),
            1e-6f
        )
        assertEquals(
            first.models!!.focus!!.predictScore(feature),
            second.models!!.focus!!.predictScore(feature),
            1e-6f
        )
        // 非有限特征行被忽略后，模型应与只用 40 条有效样本训练的结果一致
        val clean = SpecModelTrainer.train(valid)
        assertNotNull(clean.models)
        assertEquals(
            clean.models!!.stress!!.predictScore(feature),
            first.models!!.stress!!.predictScore(feature),
            1e-6f
        )
        assertEquals(
            clean.models!!.focus!!.predictScore(feature),
            first.models!!.focus!!.predictScore(feature),
            1e-6f
        )
    }

    // ── 5. 真实数据原则与窗口上限 ──

    @Test
    fun insufficientDataNeverFabricatesHrvActivationOrModelScores() {
        val engine = AlgorithmEngine()
        val t0 = 2_000_000L
        val empty = engine.snapshot(t0, FocusState.STUDYING, 15 * 60_000L, baseline(), behavior = goodBehavior())
        assertEquals(0, empty.hrCount)
        assertNull(empty.avgHr)
        assertNull(empty.minHr)
        assertNull(empty.maxHr)
        assertNull(empty.rmssd)
        assertNull(empty.dataAgeMs)
        assertFalse(empty.hrvSpec!!.shortWindow.valid)
        assertNull(empty.hrvSpec!!.shortWindow.rmssdMs)
        assertNull(empty.hrvSpec!!.shortWindow.hrMeanBpm)
        assertFalse(empty.hrvSpec!!.fiveMinute.valid)
        assertFalse(empty.hrvSpec!!.frequency.valid)
        assertEquals(Availability.UNAVAILABLE, empty.activation.availability)
        assertNull(empty.activation.index)
        assertNull(empty.activation.smoothedIndex)
        assertNull(empty.activation.zHr)
        assertNull(empty.specModel!!.stressScore)
        assertNull(empty.specModel!!.focusScore)
        assertNull(empty.specModel!!.deltaHrBpm)
        assertNull(empty.physiology.rmssd)
        assertNull(empty.physiology.sdnn)

        // 只有 BPM、没有 RR：心率统计可用，但 HRV / 唤醒 / 模型分数保持 null
        val engine2 = AlgorithmEngine()
        feed(engine2, t0 - 195_000L, 20, stepMs = 10_000L, bpm = { 72 }, rr = { emptyList() })
        val bpmOnly = engine2.snapshot(t0, FocusState.STUDYING, 15 * 60_000L, baseline(), behavior = goodBehavior())
        assertTrue(bpmOnly.calibrated)
        // 仅保留 120 秒窗口内的 12 条读数（t0-115s .. t0-5s）
        assertEquals(12, bpmOnly.hrCount)
        assertEquals(72f, bpmOnly.avgHr!!, 1e-4f)
        assertEquals(72, bpmOnly.minHr)
        assertEquals(72, bpmOnly.maxHr)
        assertNull(bpmOnly.rmssd)
        assertFalse(bpmOnly.hrvSpec!!.shortWindow.valid)
        assertNull(bpmOnly.hrvSpec!!.shortWindow.rmssdMs)
        assertNull(bpmOnly.hrvSpec!!.shortWindow.hrMeanBpm)
        assertFalse(bpmOnly.hrvSpec!!.fiveMinute.valid)
        assertFalse(bpmOnly.hrvSpec!!.frequency.valid)
        assertNull(bpmOnly.activation.index)
        assertNull(bpmOnly.activation.smoothedIndex)
        assertNull(bpmOnly.specModel!!.deltaHrBpm)
        assertNull(bpmOnly.specModel!!.stressScore)
        assertNull(bpmOnly.specModel!!.focusScore)
        assertNull(bpmOnly.physiology.rmssd)
        assertNull(bpmOnly.physiology.sdnn)
    }

    @Test
    fun pathologicalReadingFloodIsCappedToProtectSnapshotCost() {
        val engine = AlgorithmEngine()
        val t0 = 20_000_000L
        val start = t0 - 200_000L
        for (i in 0 until 2_100) {
            engine.onReading(HrReading(timestamp = start + i * 50L, bpm = 72, contactDetected = true))
        }
        val now = start + 2_099 * 50L
        val snap = engine.snapshot(now, FocusState.STUDYING, 15 * 60_000L, baseline())
        assertEquals(2_000, snap.hrCount)
        assertTrue(snap.avgHr!! > 0f)
    }

    @Test
    fun fatigueEstimatorMatchesFilteredInputForUnsortedOrInvalidReadings() {
        val now = 300_000L
        val validReadings = (0 until 30).map { i ->
            HrReading(timestamp = now - 29_000L + i * 1_000L, bpm = 68 + (i / 10), contactDetected = true)
        }
        val mixed = ArrayList<HrReading>()
        mixed.add(HrReading(timestamp = now - 50_000L, bpm = 250, contactDetected = true))
        mixed.add(HrReading(timestamp = now - 49_000L, bpm = 70, contactDetected = false))
        mixed.addAll(validReadings.reversed())

        val a = FatigueEstimator().estimate(
            elapsedTaskMs = 10 * 60_000L,
            recentReadings = mixed,
            baseline = baseline(),
            timestamp = now
        )
        val b = FatigueEstimator().estimate(
            elapsedTaskMs = 10 * 60_000L,
            recentReadings = validReadings,
            baseline = baseline(),
            timestamp = now
        )
        assertEquals(b.score, a.score)
        assertEquals(b.timeOnTaskScore!!, a.timeOnTaskScore!!, 1e-4f)
        assertEquals(b.hrDriftScore!!, a.hrDriftScore!!, 1e-4f)
        assertEquals(b.sampleCount, a.sampleCount)
    }
}
