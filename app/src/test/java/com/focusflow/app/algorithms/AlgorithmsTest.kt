package com.focusflow.app.algorithms

import com.focusflow.app.bluetooth.HrMeasurementParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlgorithmsTest {

    private fun hr(bpm: Int, t: Long, rr: List<Float> = emptyList()) =
        HrReading(timestamp = t, bpm = bpm, rrIntervalsMs = rr)

    private fun baseline(
        restingHr: Float? = 60f,
        hrvRmssd: Float? = 50f,
        sdnn: Float? = null,
        sampleCount: Int = 200
    ) = BaselineProfile(restingHr = restingHr, hrvRmssd = hrvRmssd, sdnn = sdnn, sampleCount = sampleCount, updatedAt = 0L)

    /** 正常专注行为信号：低分心、少切换、目标进度高 */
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

    /** 长时间分心行为信号（15 分钟场景下原始分约 34） */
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

    /** CUSUM 测试用持续高占比信号（10 分钟场景下原始分约 55） */
    private fun cusumBehavior() = BehaviorSignals(
        distractionRatio = 0.8f,
        switchCount = 2,
        currentAppIsDistraction = true,
        distractionCount = 2,
        goalProgress = 0.5f,
        usageAccessGranted = true
    )

    /** 喂入 20 条有效读数，跨度 195 秒（≥ 3 分钟校准窗口），最近读数在 t0-5s */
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

    // ── 蓝牙解析 / HRV / 基线 ──

    @Test
    fun parseHeartRate8bit() {
        val parsed = HrMeasurementParser.parse(byteArrayOf(0x06, 72))
        assertNotNull(parsed)
        assertEquals(72, parsed!!.bpm)
        assertTrue(parsed.contactSupported)
        assertEquals(true, parsed.contactDetected)
        assertTrue(parsed.rrIntervalsMs.isEmpty())
    }

    @Test
    fun parseHeartRate16bitWithRr() {
        val data = byteArrayOf(0x11, 0xB4.toByte(), 0x00, 0x00, 0x04)
        val parsed = HrMeasurementParser.parse(data)
        assertNotNull(parsed)
        assertEquals(180, parsed!!.bpm)
        assertEquals(1, parsed.rrIntervalsMs.size)
        assertEquals(1000f, parsed.rrIntervalsMs[0], 0.5f)
    }

    @Test
    fun parseRejectsInvalid() {
        assertNull(HrMeasurementParser.parse(ByteArray(0)))
        assertNull(HrMeasurementParser.parse(byteArrayOf(0x00, 0))) // bpm=0 非法
        assertNull(HrMeasurementParser.parse(byteArrayOf(0x06, 0xFB.toByte()))) // 251 超范围
    }

    @Test
    fun hrvFiltersArtifactsAndComputesRmssd() {
        val rr = ArrayList<Float>()
        repeat(30) { rr.add(1000f) }
        rr.add(3000f)
        repeat(10) { rr.add(1000f) }
        val result = HrvCalculator.compute(rr, minValid = 20, minDurationMs = 0L)
        assertNotNull(result.rmssd)
        assertEquals(0f, result.rmssd!!, 0.01f)
        assertTrue(result.quality < 1f)
        assertNotNull(result.meanRrMs)
        assertEquals(1000f, result.meanRrMs!!, 0.5f)
    }

    @Test
    fun hrvInsufficientDataReturnsNull() {
        val result = HrvCalculator.compute(listOf(800f, 810f, 790f), minValid = 20, minDurationMs = 0L)
        assertNull(result.rmssd)
        assertNull(result.sdnn)
        assertNull(result.pnn50)
    }

    @Test
    fun hrvComputesSdnnAndPnn50() {
        val rr = (0 until 40).map { if (it % 2 == 0) 800f else 860f }
        val result = HrvCalculator.compute(rr, minValid = 20, minDurationMs = 0L)
        assertNotNull(result.rmssd)
        assertNotNull(result.sdnn)
        assertNotNull(result.pnn50)
        assertEquals(60f, result.rmssd!!, 2f)
        assertEquals(1f, result.pnn50!!, 0.05f)
        assertTrue(result.sdnn!! > 20f)
    }

    @Test
    fun hrvKnownSequenceComputesExactMetrics() {
        // 交替 900/960ms，共 30 个：相邻差值恒为 60ms
        // RMSSD = 60ms；SDNN = 30ms（样本标准差 N-1）；pNN50 = 1.0（|d| = 60 > 50）
        val rr = (0 until 30).map { if (it % 2 == 0) 900f else 960f }
        val result = HrvCalculator.compute(rr, minValid = 20, minDurationMs = 0L)
        assertEquals(30, result.validCount)
        assertEquals(30, result.totalCount)
        assertEquals(60f, result.rmssd!!, 0.01f)
        assertEquals(30.51f, result.sdnn!!, 0.05f)
        assertEquals(1f, result.pnn50!!, 0.0001f)
        assertEquals(930f, result.meanRrMs!!, 0.01f)
        assertEquals(1f, result.quality, 0.0001f)
    }

    @Test
    fun hrvFiltersOutOfRangeArtifactsAndRequiresMinValid() {
        val rr = ArrayList<Float>()
        repeat(20) { rr.add(1000f) }
        rr.add(250f)
        rr.add(2500f)
        val filtered = HrvCalculator.filterArtifacts(rr)
        assertEquals(20, filtered.size)
        assertTrue(filtered.all { it == 1000f })
        val result = HrvCalculator.compute(rr, minValid = 20, minDurationMs = 0L)
        assertEquals(20, result.validCount)
        assertEquals(22, result.totalCount)
        assertEquals(0f, result.rmssd!!, 0.01f)
        assertTrue(result.quality < 1f)

        val fewValid = (0 until 19).map { 1000f } + listOf(200f, 3000f)
        val insufficient = HrvCalculator.compute(fewValid, minValid = 20, minDurationMs = 0L)
        assertNull(insufficient.rmssd)
        assertNull(insufficient.sdnn)
        assertNull(insufficient.pnn50)
        assertEquals(19, insufficient.validCount)
    }

    @Test
    fun hrvRobustFilterDropsMedianOutliers() {
        val rr = ArrayList<Float>()
        repeat(15) { rr.add(800f) }
        repeat(2) { rr.add(1100f) }
        repeat(15) { rr.add(800f) }
        val filtered = HrvCalculator.filterArtifacts(rr)
        assertTrue(filtered.all { it == 800f })
        assertEquals(32, filtered.size)
    }

    @Test
    fun baselineRequiresEnoughSamples() {
        val few = (0 until 10).map { hr(65, it * 1000L) }
        val p1 = BaselineCalculator.compute(few)
        assertNull(p1.restingHr)

        val many = (0 until 40).map { hr(60 + (it % 10), it * 1000L) }
        val p2 = BaselineCalculator.compute(many)
        assertNotNull(p2.restingHr)
        assertTrue(p2.restingHr!! >= 60f && p2.restingHr!! <= 70f)
    }

    // ── 压力估算（生理独立，行为不参与） ──

    @Test
    fun stressInsufficientWithoutBaseline() {
        val recent = (0 until 10).map { hr(70, it * 1000L) }
        val result = StressEstimator().estimate(recent, baseline = null, recentRmssd = null)
        assertNull(result.score)
        assertFalse(result.sufficient)
        assertEquals(Availability.UNAVAILABLE, result.availability)
        assertTrue(result.reason.contains("基线"))
    }

    @Test
    fun stressCalibrationGatingReturnsNoScore() {
        val baseline = baseline()
        val recent = (0 until 20).map { hr(70, it * 3000L) }
        val result = StressEstimator().estimate(
            recent, baseline, recentRmssd = 45f, calibrationDone = false
        )
        assertNull(result.score)
        assertFalse(result.sufficient)
        assertEquals(Availability.CALIBRATING, result.availability)
    }

    @Test
    fun stressRejectsNoContactReadings() {
        val baseline = baseline()
        val readings = (0 until 20).map {
            HrReading(timestamp = it * 3000L, bpm = 80, contactDetected = false)
        }
        val result = StressEstimator().estimate(readings, baseline, recentRmssd = 40f)
        assertNull(result.score)
        assertFalse(result.sufficient)
    }

    @Test
    fun stressInsufficientSamplesReturnsNoScore() {
        val baseline = baseline()
        val few = (0 until 4).map { hr(70, it * 1000L) }
        val result = StressEstimator().estimate(few, baseline, recentRmssd = 40f)
        assertNull(result.score)
        assertEquals(Availability.UNAVAILABLE, result.availability)
        assertTrue(result.reason.contains("有效心率采样"))
    }

    @Test
    fun stressHigherWhenHeartRateElevated() {
        val baseline = baseline()
        val now = 10_000_000L
        val calm = (0 until 20).map { hr(62, now - 120_000L + it * 5000L) }
        val tense = (0 until 20).map { hr(88, now - 120_000L + it * 5000L) }
        val estimator = StressEstimator()
        val calmResult = estimator.estimate(calm, baseline, recentRmssd = null)
        val tenseResult = estimator.estimate(tense, baseline, recentRmssd = null)
        assertNotNull(calmResult.score)
        assertNotNull(tenseResult.score)
        assertTrue(tenseResult.score!! > calmResult.score!!)
        assertTrue(tenseResult.score in 0..100)
        // 无 HRV 分支 confidence 上限 0.55，且注明仅供参考
        assertTrue(calmResult.confidence <= StressEstimator.NO_HRV_CONFIDENCE_CAP)
        assertTrue(calmResult.reason.contains("仅基于心率变化，仅供参考"))
        assertTrue(tenseResult.reason.contains("仅基于心率变化，仅供参考"))
    }

    @Test
    fun stressHigherWhenHrvSuppressed() {
        val baseline = baseline(hrvRmssd = 50f)
        val now = 10_000_000L
        val readings = (0 until 20).map { hr(70, now - 120_000L + it * 5000L) }
        val estimator = StressEstimator()
        val highHrv = estimator.estimate(readings, baseline, recentRmssd = 60f, hrvQuality = 0.9f)
        val lowHrv = estimator.estimate(readings, baseline, recentRmssd = 28f, hrvQuality = 0.9f)
        assertNotNull(highHrv.score)
        assertNotNull(lowHrv.score)
        assertTrue(lowHrv.score!! > highHrv.score!!)
        assertTrue(lowHrv.confidence > 0.6f)
    }

    @Test
    fun stressHigherWhenSdnnSuppressed() {
        val baseline = baseline(hrvRmssd = 45f, sdnn = 50f, sampleCount = 100)
        val now = 10_000_000L
        val readings = (0 until 20).map { hr(70, now - 120_000L + it * 5000L) }
        val estimator = StressEstimator()
        val highStress = estimator.estimate(readings, baseline, recentRmssd = 50f, recentSdnn = 15f, hrvQuality = 0.9f)
        val lowStress = estimator.estimate(readings, baseline, recentRmssd = 50f, recentSdnn = 60f, hrvQuality = 0.9f)
        assertNotNull(highStress.score)
        assertNotNull(lowStress.score)
        assertTrue(highStress.score!! > lowStress.score!!)
        assertTrue(highStress.confidence > 0.6f)
    }

    @Test
    fun stressWeightsMatchContract() {
        val baseline = baseline(hrvRmssd = 45f, sdnn = 50f)
        val now = 10_000_000L
        val readings = (0 until 20).map { hr(70, now - 120_000L + it * 5000L) }
        val estimator = StressEstimator()

        // 有 SDNN：心率 0.35 / HRV 0.35 / SDNN 0.20 / 稳定 0.10
        val withSdnn = estimator.estimate(readings, baseline, recentRmssd = 40f, recentSdnn = 35f)
        assertEquals(4, withSdnn.components.size)
        assertEquals(0.35f, withSdnn.components.first { it.label == "心率偏移" }.weight, 0.0001f)
        assertEquals(0.35f, withSdnn.components.first { it.label == "HRV 抑制" }.weight, 0.0001f)
        assertEquals(0.20f, withSdnn.components.first { it.label == "SDNN 抑制" }.weight, 0.0001f)
        assertEquals(0.10f, withSdnn.components.first { it.label == "波动稳定" }.weight, 0.0001f)
        assertEquals(1f, withSdnn.components.sumOf { it.weight.toDouble() }.toFloat(), 0.0001f)

        // 仅 RMSSD：心率 0.45 / HRV 0.45 / 稳定 0.10
        val rmssdOnly = estimator.estimate(readings, baseline, recentRmssd = 40f)
        assertEquals(3, rmssdOnly.components.size)
        assertEquals(0.45f, rmssdOnly.components.first { it.label == "心率偏移" }.weight, 0.0001f)
        assertEquals(0.45f, rmssdOnly.components.first { it.label == "HRV 抑制" }.weight, 0.0001f)
        assertEquals(0.10f, rmssdOnly.components.first { it.label == "波动稳定" }.weight, 0.0001f)
        assertEquals(1f, rmssdOnly.components.sumOf { it.weight.toDouble() }.toFloat(), 0.0001f)

        // 无 HRV：心率 0.86 / 稳定 0.14，置信度 ≤ 0.55，注明仅供参考
        val noHrv = estimator.estimate(readings, baseline, recentRmssd = null)
        assertEquals(2, noHrv.components.size)
        assertEquals(0.86f, noHrv.components.first { it.label == "心率偏移" }.weight, 0.0001f)
        assertEquals(0.14f, noHrv.components.first { it.label == "波动稳定" }.weight, 0.0001f)
        assertEquals(1f, noHrv.components.sumOf { it.weight.toDouble() }.toFloat(), 0.0001f)
        assertTrue(noHrv.confidence <= 0.55f)
        assertTrue(noHrv.reason.contains("仅基于心率变化，仅供参考"))
        assertTrue(noHrv.components.none { it.label == "手机行为" })
    }

    @Test
    fun stressLevelEnumValues() {
        val baseline = baseline(hrvRmssd = 45f, sampleCount = 100)
        val now = 10_000_000L
        val validLevels = setOf("低", "中", "高")
        val low = (0 until 20).map { hr(62, now - 120_000L + it * 5000L) }
        val r1 = StressEstimator().estimate(low, baseline, recentRmssd = null)
        assertTrue(r1.level in validLevels)
        val mid = (0 until 20).map { hr(72, now - 120_000L + it * 5000L) }
        val r2 = StressEstimator().estimate(mid, baseline, recentRmssd = 40f)
        assertTrue(r2.level in validLevels)
        val high = (0 until 20).map { hr(90, now - 120_000L + it * 5000L) }
        val r3 = StressEstimator().estimate(high, baseline, recentRmssd = 25f, recentSdnn = 20f)
        assertTrue(r3.level in validLevels)
    }

    @Test
    fun stressLevelThresholdBoundaries() {
        val baseline = baseline(hrvRmssd = 45f, sampleCount = 100)
        val now = 10_000_000L
        val readings = (0 until 20).map { hr(70, now - 120_000L + it * 5000L) }
        val estimator = StressEstimator()
        val base = estimator.estimate(readings, baseline, recentRmssd = 40f)
        val s = base.score!!.toFloat()
        val low = estimator.estimate(readings, baseline, recentRmssd = 40f, bias = 30f - s)
        assertEquals("低", low.level)
        assertTrue(low.score!! < 31)
        val midEnter = estimator.estimate(readings, baseline, recentRmssd = 40f, bias = 35f - s)
        assertEquals("中", midEnter.level)
        assertTrue(midEnter.score!! in 35..59)
        val midHold = estimator.estimate(readings, baseline, recentRmssd = 40f, bias = 34f - s)
        assertEquals("中", midHold.level)
        val high = estimator.estimate(readings, baseline, recentRmssd = 40f, bias = 60f - s)
        assertEquals("高", high.level)
        assertTrue(high.score!! >= 60)
    }

    // ── 行为专注度 ──

    @Test
    fun focusIdleOrPausedReturnsUnavailable() {
        val estimator = FocusEstimator()
        val idle = estimator.estimate(FocusState.IDLE, 60_000L, goodBehavior())
        assertNull(idle.score)
        assertFalse(idle.sufficient)
        assertEquals(Availability.UNAVAILABLE, idle.availability)
        assertEquals("", idle.level)
        assertEquals("未处于自习状态", idle.reason)

        val paused = estimator.estimate(FocusState.PAUSED, 60_000L, goodBehavior())
        assertNull(paused.score)
        assertEquals(Availability.UNAVAILABLE, paused.availability)
        assertEquals("自习已暂停", paused.reason)
    }

    @Test
    fun focusUnderOneMinuteReturnsUnavailable() {
        val estimator = FocusEstimator()
        val tooShort = estimator.estimate(FocusState.STUDYING, 59_999L, goodBehavior())
        assertNull(tooShort.score)
        assertFalse(tooShort.sufficient)
        assertEquals(Availability.UNAVAILABLE, tooShort.availability)
        assertTrue(tooShort.reason.contains("不足 1 分钟"))
        assertEquals("", tooShort.level)

        val justEnough = estimator.estimate(FocusState.STUDYING, 60_000L, goodBehavior())
        assertNotNull(justEnough.score)
        assertEquals(Availability.AVAILABLE, justEnough.availability)
    }

    @Test
    fun focusNormalHighScore() {
        val result = FocusEstimator().estimate(FocusState.STUDYING, 15 * 60_000L, goodBehavior())
        assertNotNull(result.score)
        assertEquals(Availability.AVAILABLE, result.availability)
        assertTrue(result.sufficient)
        assertEquals(88, result.score)
        assertEquals("高", result.level)
        assertTrue(result.confidence > 0.8f && result.confidence <= 0.92f)
        assertEquals(4, result.components.size)
        assertEquals(setOf("分心控制", "任务连续性", "有效专注时长", "目标推进"),
            result.components.map { it.label }.toSet())
        assertEquals(1f, result.components.sumOf { it.weight.toDouble() }.toFloat(), 0.01f)
        assertTrue(result.reason.contains("分心应用占比 5%"))
        assertTrue(result.reason.contains("有效专注 15 分钟"))
    }

    @Test
    fun focusFrequentSwitchesLowerScore() {
        val estimator = FocusEstimator()
        val normal = estimator.estimate(FocusState.STUDYING, 15 * 60_000L, goodBehavior())
        val frequent = estimator.estimate(
            FocusState.STUDYING, 15 * 60_000L, goodBehavior().copy(switchCount = 30)
        )
        assertTrue(frequent.score!! < normal.score!!)
        val continuity = frequent.components.first { it.label == "任务连续性" }
        assertEquals(15f, continuity.score, 0.001f)
        assertEquals(1f, frequent.components.sumOf { it.weight.toDouble() }.toFloat(), 0.01f)
    }

    @Test
    fun focusLongTimeDistractionLowScore() {
        val result = FocusEstimator().estimate(FocusState.STUDYING, 15 * 60_000L, distractedBehavior())
        assertNotNull(result.score)
        assertTrue(result.score!! < 50)
        assertEquals("低", result.level)
        assertEquals(42, result.score)
        val distraction = result.components.first { it.label == "分心控制" }
        assertEquals(34.4f, distraction.score, 0.001f)
        assertTrue(result.reason.contains("分心应用占比 80%"))
    }

    @Test
    fun focusMissingBehaviorUsesDurationOnly() {
        val result = FocusEstimator().estimate(FocusState.STUDYING, 10 * 60_000L, null)
        assertNotNull(result.score)
        assertEquals(75, result.score)
        assertEquals("高", result.level)
        assertTrue(result.confidence <= 0.50f)
        assertTrue(result.reason.contains("未授权使用统计，仅基于专注时长/目标估算"))
        assertEquals(1, result.components.size)
        assertEquals("有效专注时长", result.components[0].label)
        assertEquals(1f, result.components[0].weight, 0.001f)
    }

    @Test
    fun focusUnauthorizedBehaviorIgnoredAndConfidenceCapped() {
        val estimator = FocusEstimator()
        val unauthorized = BehaviorSignals(
            distractionRatio = 0.9f,
            switchCount = 50,
            currentAppIsDistraction = true,
            distractionCount = 20,
            goalProgress = 0.8f,
            usageAccessGranted = false
        )
        val result = estimator.estimate(FocusState.STUDYING, 10 * 60_000L, unauthorized)
        assertNotNull(result.score)
        // 仅使用有效专注时长(75) + 目标推进(89)，行为维度不参与
        assertEquals(81, result.score)
        assertEquals("高", result.level)
        assertTrue(result.confidence <= FocusEstimator.UNAUTHORIZED_CONFIDENCE_CAP)
        assertTrue(result.reason.contains("未授权使用统计，仅基于专注时长/目标估算"))
        assertEquals(setOf("有效专注时长", "目标推进"), result.components.map { it.label }.toSet())
        assertEquals(1f, result.components.sumOf { it.weight.toDouble() }.toFloat(), 0.01f)

        val noBehaviorData = estimator.estimate(
            FocusState.STUDYING, 10 * 60_000L,
            BehaviorSignals(goalProgress = 0.8f, usageAccessGranted = false)
        )
        assertEquals(result.score, noBehaviorData.score)
    }

    @Test
    fun focusMissingDimensionRenormalizesWeights() {
        val estimator = FocusEstimator()
        val onlySwitch = estimator.estimate(
            FocusState.STUDYING, 15 * 60_000L,
            BehaviorSignals(switchCount = 2, usageAccessGranted = true)
        )
        assertNotNull(onlySwitch.score)
        assertEquals(setOf("任务连续性", "有效专注时长"), onlySwitch.components.map { it.label }.toSet())
        assertEquals(1f, onlySwitch.components.sumOf { it.weight.toDouble() }.toFloat(), 0.01f)
        assertTrue(onlySwitch.score!! in 75..90)
        assertTrue(onlySwitch.confidence > 0.5f)

        val onlyCurrentApp = estimator.estimate(
            FocusState.STUDYING, 10 * 60_000L,
            BehaviorSignals(currentAppIsDistraction = false, usageAccessGranted = true)
        )
        assertEquals(setOf("分心控制", "有效专注时长"), onlyCurrentApp.components.map { it.label }.toSet())
        assertEquals(88f, onlyCurrentApp.components.first { it.label == "分心控制" }.score, 0.001f)
        assertEquals(1f, onlyCurrentApp.components.sumOf { it.weight.toDouble() }.toFloat(), 0.01f)
    }

    @Test
    fun focusCurrentAppDistractionFallback() {
        val estimator = FocusEstimator()
        val distracted = estimator.estimate(
            FocusState.STUDYING, 10 * 60_000L,
            BehaviorSignals(currentAppIsDistraction = true, usageAccessGranted = true)
        )
        val focused = estimator.estimate(
            FocusState.STUDYING, 10 * 60_000L,
            BehaviorSignals(currentAppIsDistraction = false, usageAccessGranted = true)
        )
        assertEquals(45f, distracted.components.first { it.label == "分心控制" }.score, 0.001f)
        assertEquals(88f, focused.components.first { it.label == "分心控制" }.score, 0.001f)
        assertTrue(distracted.score!! < focused.score!!)
    }

    @Test
    fun focusGoalProgressAffectsScoreAndIsExcludedWhenMissing() {
        val estimator = FocusEstimator()
        val noGoal = estimator.estimate(FocusState.STUDYING, 15 * 60_000L, goodBehavior(goal = null))
        val fullGoal = estimator.estimate(FocusState.STUDYING, 15 * 60_000L, goodBehavior(goal = 1.0f))
        val zeroGoal = estimator.estimate(FocusState.STUDYING, 15 * 60_000L, goodBehavior(goal = 0.0f))
        assertNotNull(noGoal.score)
        assertNotNull(fullGoal.score)
        assertNotNull(zeroGoal.score)
        assertTrue(noGoal.components.none { it.label == "目标推进" })
        assertEquals(1f, noGoal.components.sumOf { it.weight.toDouble() }.toFloat(), 0.01f)
        assertEquals(100f, fullGoal.components.first { it.label == "目标推进" }.score, 0.001f)
        assertEquals(45f, zeroGoal.components.first { it.label == "目标推进" }.score, 0.001f)
        assertTrue(fullGoal.score!! > noGoal.score!!)
        assertTrue(zeroGoal.score!! < noGoal.score!!)
    }

    @Test
    fun focusEffectiveDurationCurve() {
        val estimator = FocusEstimator()
        // 取消 15–120 分钟固定平台：全程缓慢连续变化；>120min 温和回落；coerce 45..92
        assertEquals(55, estimator.estimate(FocusState.STUDYING, 90_000L, null).score)
        assertEquals(75, estimator.estimate(FocusState.STUDYING, 10 * 60_000L, null).score)
        assertEquals(87, estimator.estimate(FocusState.STUDYING, 25 * 60_000L, null).score)
        assertEquals(92, estimator.estimate(FocusState.STUDYING, 120 * 60_000L, null).score)
        assertEquals(89, estimator.estimate(FocusState.STUDYING, 180 * 60_000L, null).score)
        assertEquals(55, estimator.estimate(FocusState.STUDYING, 1000 * 60_000L, null).score)
        // 15–120 分钟内持续缓慢变化，不得出现固定平台
        assertTrue(FocusEstimator.durationCurveScore(30f) < FocusEstimator.durationCurveScore(60f))
        assertTrue(FocusEstimator.durationCurveScore(60f) < FocusEstimator.durationCurveScore(100f))
    }

    @Test
    fun focusAbnormalBehaviorDataHandled() {
        val estimator = FocusEstimator()
        val abnormal = BehaviorSignals(
            distractionRatio = Float.NaN,
            switchCount = -3,
            currentAppIsDistraction = null,
            distractionCount = -5,
            goalProgress = Float.POSITIVE_INFINITY,
            usageAccessGranted = true
        )
        val result = estimator.estimate(FocusState.STUDYING, 10 * 60_000L, abnormal)
        assertNotNull(result.score)
        assertEquals(75, result.score)
        assertEquals(1, result.components.size)

        val outOfRange = BehaviorSignals(
            distractionRatio = 5f,
            switchCount = 0,
            currentAppIsDistraction = true,
            distractionCount = 100,
            goalProgress = 1f,
            usageAccessGranted = true
        )
        val clamped = estimator.estimate(FocusState.STUDYING, 10 * 60_000L, outOfRange)
        assertNotNull(clamped.score)
        assertTrue(clamped.score!! in 0..100)
        assertEquals(0f, clamped.components.first { it.label == "分心控制" }.score, 0.001f)
        assertEquals(1f, clamped.components.sumOf { it.weight.toDouble() }.toFloat(), 0.01f)
    }

    @Test
    fun focusUncalibratedStillOutputs() {
        val result = FocusEstimator().estimate(
            FocusState.STUDYING, 10 * 60_000L, goodBehavior(), calibrationDone = false
        )
        assertNotNull(result.score)
        assertEquals(Availability.AVAILABLE, result.availability)
        assertTrue(result.sufficient)
    }

    @Test
    fun focusTrendRisingFallingAndReset() {
        val estimator = FocusEstimator()
        val first = estimator.estimate(FocusState.STUDYING, 15 * 60_000L, goodBehavior())
        assertEquals(MetricTrend.STABLE, first.trend)

        val worse = estimator.estimate(FocusState.STUDYING, 15 * 60_000L, distractedBehavior())
        assertEquals(MetricTrend.FALLING, worse.trend)

        val better = estimator.estimate(FocusState.STUDYING, 15 * 60_000L, goodBehavior())
        assertEquals(MetricTrend.RISING, better.trend)

        // 暂停后恢复：趋势状态重置
        estimator.estimate(FocusState.PAUSED, 15 * 60_000L, goodBehavior())
        val resumed = estimator.estimate(FocusState.STUDYING, 15 * 60_000L, goodBehavior())
        assertEquals(MetricTrend.STABLE, resumed.trend)
    }

    @Test
    fun focusLevelBoundaries() {
        assertEquals("高", FocusEstimator.levelOf(100))
        assertEquals("高", FocusEstimator.levelOf(75))
        assertEquals("中", FocusEstimator.levelOf(74))
        assertEquals("中", FocusEstimator.levelOf(50))
        assertEquals("低", FocusEstimator.levelOf(49))
        assertEquals("低", FocusEstimator.levelOf(0))

        val estimator = FocusEstimator()
        val high = estimator.estimate(FocusState.STUDYING, 15 * 60_000L, goodBehavior())
        val low = estimator.estimate(FocusState.STUDYING, 15 * 60_000L, distractedBehavior())
        assertEquals(FocusEstimator.levelOf(high.score!!), high.level)
        assertEquals(FocusEstimator.levelOf(low.score!!), low.level)
    }

    // ── 引擎：专注度与心率解耦 / 生理状态 / CUSUM / 平滑 ──

    @Test
    fun engineWindowPrunesOldSamples() {
        val engine = AlgorithmEngine()
        val t0 = 1_000_000L
        for (i in 0..20) {
            engine.onReading(hr(70 + (i % 3), t0 + i * 10_000L))
        }
        val snap = engine.snapshot(t0 + 200_000L, FocusState.IDLE, 0, null)
        assertEquals(13, snap.hrCount)
    }

    @Test
    fun engineRequiresCalibrationBeforeOutput() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        for (i in 0 until 15) {
            engine.onReading(hr(75, t0 - 60_000L + i * 4_000L))
        }
        val snap = engine.snapshot(
            t0, FocusState.STUDYING, 60_000L, baseline, behavior = goodBehavior()
        )
        assertFalse(snap.calibrated)
        assertTrue(snap.calibrationProgress < 1f)
        // 规范压力需要已校准模型（无模型时为 null）；生理状态校准中；辅助行为分不需要校准
        assertNull(snap.stress.score)
        assertEquals(Availability.UNAVAILABLE, snap.stress.availability)
        assertTrue(snap.stress.reason.contains("模型"))
        assertEquals(Availability.CALIBRATING, snap.physiology.availability)
        assertTrue(snap.physiology.reason.contains("校准"))
        assertNull(snap.focus.score)
        assertEquals(Availability.UNAVAILABLE, snap.focus.availability)
        assertNotNull(snap.behaviorFocus!!.score)
        assertEquals(Availability.AVAILABLE, snap.behaviorFocus!!.availability)
    }

    @Test
    fun engineFlagsStaleDataButKeepsBehaviorFocus() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        for (i in 0 until 20) {
            engine.onReading(hr(75, t0 - 195_000L + i * 10_000L, rr = List(6) { 850f + (i % 3) * 10f }))
        }
        val fresh = engine.snapshot(
            t0, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertTrue(fresh.calibrated)
        // 无模型：规范压力/专注为 null，行为分为辅助输出
        assertNull(fresh.stress.score)
        assertNull(fresh.focus.score)
        val freshBf = fresh.behaviorFocus!!
        assertNotNull(freshBf.score)
        assertEquals(82, freshBf.score)
        assertEquals(Availability.AVAILABLE, fresh.physiology.availability)
        assertNotNull(fresh.dataAgeMs)
        assertTrue(fresh.dataAgeMs!! < 30_000L)
        assertTrue(fresh.hrQuality > 0.9f)

        // 40 秒后没有任何新读数：压力/生理中断，但行为专注度仍输出
        val stale = engine.snapshot(
            t0 + 40_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertNotNull(stale.dataAgeMs)
        assertTrue(stale.dataAgeMs!! > 30_000L)
        assertNull(stale.stress.score)
        assertEquals(Availability.UNAVAILABLE, stale.stress.availability)
        assertTrue(stale.stress.reason.contains("未更新"))
        assertNull(stale.focus.score)
        assertTrue(stale.focus.reason.contains("模型"))
        assertNotNull(stale.behaviorFocus!!.score)
        assertEquals(Availability.AVAILABLE, stale.behaviorFocus!!.availability)
        assertEquals(82, stale.behaviorFocus!!.score)
        assertEquals(Availability.UNAVAILABLE, stale.physiology.availability)
        assertTrue(stale.physiology.reason.contains("未更新"))
    }

    @Test
    fun engineDisconnectResetsCalibrationButKeepsBehaviorFocus() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 75, rr = { List(6) { 850f } })
        assertTrue(engine.snapshot(t0, FocusState.STUDYING, 10 * 60_000L, baseline).calibrated)

        engine.onDisconnected()
        val after = engine.snapshot(
            t0 + 1_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertFalse(after.calibrated)
        assertNull(after.stress.score)
        assertEquals(Availability.UNAVAILABLE, after.physiology.availability)
        assertTrue(after.physiology.reason.contains("暂无有效心率采样"))
        // 辅助行为分不依赖心率连接；规范专注度无模型时为 null
        assertNull(after.focus.score)
        assertNotNull(after.behaviorFocus!!.score)
        assertEquals(Availability.AVAILABLE, after.behaviorFocus!!.availability)
    }

    @Test
    fun engineNoReadingsFocusStillAvailableWithBehavior() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        val snap = engine.snapshot(
            t0, FocusState.STUDYING, 5 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertNull(snap.dataAgeMs)
        assertNull(snap.stress.score)
        assertEquals(Availability.UNAVAILABLE, snap.stress.availability)
        assertEquals(Availability.UNAVAILABLE, snap.physiology.availability)
        assertTrue(snap.physiology.reason.contains("暂无有效心率采样"))
        assertNull(snap.focus.score)
        assertNotNull(snap.behaviorFocus!!.score)
        assertEquals(Availability.AVAILABLE, snap.behaviorFocus!!.availability)

        val tooShort = engine.snapshot(
            t0, FocusState.STUDYING, 30_000L, baseline, behavior = goodBehavior()
        )
        assertNull(tooShort.behaviorFocus!!.score)
        assertEquals(Availability.UNAVAILABLE, tooShort.behaviorFocus!!.availability)
    }

    @Test
    fun engineAbnormalReadingsRejected() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        for (i in 0 until 10) {
            engine.onReading(HrReading(timestamp = t0 - 50_000L + i * 5_000L, bpm = 300))
            engine.onReading(HrReading(timestamp = t0 - 49_000L + i * 5_000L, bpm = 70, contactDetected = false))
        }
        val snap = engine.snapshot(
            t0, FocusState.STUDYING, 5 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertEquals(0, snap.hrCount)
        assertNull(snap.dataAgeMs)
        assertNull(snap.stress.score)
        assertEquals(Availability.UNAVAILABLE, snap.physiology.availability)
        assertNull(snap.focus.score)
        assertNotNull(snap.behaviorFocus!!.score)
    }

    @Test
    fun engineHeartRateElevatedButFocused() {
        val baseline = baseline()
        val t0 = 10_000_000L
        fun run(bpm: Int): AlgorithmSnapshot {
            val engine = AlgorithmEngine()
            feedCalibrated(engine, t0, bpm = bpm)
            return engine.snapshot(
                t0, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
            )
        }
        val lowHr = run(62)
        val highHr = run(95)
        // 心率升高不改变辅助学习行为分（行为分只依赖行为/时长/目标）
        val lowBf = lowHr.behaviorFocus!!
        val highBf = highHr.behaviorFocus!!
        assertNotNull(lowBf.score)
        assertNotNull(highBf.score)
        assertEquals(lowBf.score, highBf.score)
        assertTrue(highBf.score!! >= 75)
        assertEquals("高", highBf.level)
        // 生理状态独立展示
        assertEquals(Availability.AVAILABLE, lowHr.physiology.availability)
        assertEquals(Availability.AVAILABLE, highHr.physiology.availability)
        assertEquals(60f, highHr.physiology.restingHr!!, 0.001f)
        assertTrue(highHr.physiology.avgHr!! > lowHr.physiology.avgHr!!)
        assertTrue(highHr.physiology.hrDeltaPct!! > 0.5f)
        assertTrue(lowHr.physiology.hrDeltaPct!! in 0f..0.1f)
        // 无模型：规范压力为 null（不伪造压力变化）
        assertNull(highHr.stress.score)
        assertNull(lowHr.stress.score)
    }

    @Test
    fun engineHeartRateElevatedAndDistracted() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 95)
        val snap = engine.snapshot(
            t0, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = distractedBehavior()
        )
        val bf = snap.behaviorFocus!!
        assertNotNull(bf.score)
        assertTrue(bf.score!! < 50)
        assertEquals("低", bf.level)
        assertNull(snap.stress.score)
        assertEquals(Availability.AVAILABLE, snap.physiology.availability)
        assertTrue(snap.physiology.hrDeltaPct!! > 0.5f)
    }

    @Test
    fun engineMotionArtifactAffectsQualityNotFocus() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        for (i in 0 until 20) {
            val bpm = if (i % 2 == 0) 60 else 110
            engine.onReading(hr(bpm, t0 - 195_000L + i * 10_000L))
        }
        val snap = engine.snapshot(
            t0, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertTrue(snap.calibrated)
        // 无模型：压力/专注为 null；质量评估仍反映波动
        assertNull(snap.stress.score)
        assertEquals(Availability.AVAILABLE, snap.physiology.availability)
        assertTrue(snap.physiology.dataQuality in 0f..1f)
        assertNotNull(snap.behaviorFocus!!.score)
        assertEquals(Availability.AVAILABLE, snap.behaviorFocus!!.availability)

        val report = DataQualityEngine.assess(
            recent = (0 until 12).map { i -> hr(if (i % 2 == 0) 60 else 110, t0 - 12_000L + i * 1_000L) },
            now = t0,
            hrvQuality = 0f,
            validCount = 12,
            invalidCount = 1
        )
        assertTrue(report.motionSuspected)
        assertTrue(report.notes.isNotEmpty())
        assertTrue(report.overall in 0f..1f)
    }

    @Test
    fun enginePhysiologyAllFieldsWithExactHrv() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        // 每条读数 6 个交替 900/960 RR；连续 40 条（10s 间隔）满足 5min 长窗，窗口内保留最近 12 条
        feedCalibrated(
            engine, t0, bpm = 72,
            rr = { listOf(900f, 960f, 900f, 960f, 900f, 960f) },
            count = 40, startOffsetMs = 395_000L
        )
        val snap = engine.snapshot(
            t0, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        val p = snap.physiology
        assertEquals(Availability.AVAILABLE, p.availability)
        assertEquals(72f, p.avgHr!!, 0.001f)
        assertEquals(60f, p.restingHr!!, 0.001f)
        assertEquals(0.2f, p.hrDeltaPct!!, 0.001f)
        assertEquals(60f, p.rmssd!!, 0.01f)
        assertEquals(30.08f, p.sdnn!!, 0.05f)
        assertEquals(1f, p.pnn50!!, 0.0001f)
        assertEquals(50f, p.baselineRmssd!!, 0.001f)
        assertEquals(1.2f, p.rmssdRatio!!, 0.01f)
        assertEquals(35, p.rrCount)
        assertEquals(12, p.hrSampleCount)
        assertTrue(p.calibrated)
        assertEquals(t0, p.timestamp)
        assertEquals(120_000L, p.windowMs)
        assertEquals(MetricTrend.STABLE, p.trend)
        assertTrue(p.reason.contains("心率较静息基线 +20%"))
        assertTrue(p.reason.contains("HRV 指标可用"))
        assertTrue(p.dataQuality > 0f && p.dataQuality <= 1f)
        assertEquals(60f, snap.rmssd!!, 0.01f)
    }

    @Test
    fun enginePhysiologyWithoutRrHasNoHrv() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 72)
        val snap = engine.snapshot(
            t0, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = goodBehavior()
        )
        val p = snap.physiology
        assertEquals(Availability.AVAILABLE, p.availability)
        assertNull(p.rmssd)
        assertNull(p.sdnn)
        assertNull(p.pnn50)
        assertEquals(50f, p.baselineRmssd!!, 0.001f)
        assertNull(p.rmssdRatio)
        assertEquals(0, p.rrCount)
        assertEquals(12, p.hrSampleCount)
        assertTrue(p.reason.contains("设备未提供 RR 间期"))
        assertNull(snap.rmssd)
        // 无模型：压力/专注为 null，但辅助行为分仍可用
        assertNull(snap.stress.score)
        assertTrue(snap.stress.reason.contains("模型"))
        assertNull(snap.focus.score)
        assertNotNull(snap.behaviorFocus!!.score)
    }

    @Test
    fun enginePhysiologyFiltersRrArtifacts() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        // 窗口内保留 i=8..19 共 12 条；i=10、15 含 2500ms 伪迹（各 1 个）
        feedCalibrated(engine, t0, bpm = 72, rr = { i ->
            if (i % 5 == 0) listOf(850f, 850f, 850f, 850f, 850f, 2500f)
            else List(6) { 850f }
        })
        val snap = engine.snapshot(
            t0, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = goodBehavior()
        )
        val p = snap.physiology
        assertEquals(Availability.AVAILABLE, p.availability)
        assertEquals(34, p.rrCount)
        assertNotNull(p.rmssd)
        assertEquals(0f, p.rmssd!!, 0.01f)
        assertTrue(p.reason.contains("HRV 指标可用"))
        assertTrue(snap.hrvQuality < 1f)
    }

    @Test
    fun enginePhysiologyTrendRisingAndFalling() {
        val baseline = baseline()
        val t0 = 10_000_000L
        val risingEngine = AlgorithmEngine()
        for (i in 0 until 20) {
            risingEngine.onReading(hr(60 + i * 2, t0 - 195_000L + i * 10_000L))
        }
        val rising = risingEngine.snapshot(t0, FocusState.STUDYING, 10 * 60_000L, baseline)
        assertEquals(Availability.AVAILABLE, rising.physiology.availability)
        assertEquals(MetricTrend.RISING, rising.physiology.trend)

        val fallingEngine = AlgorithmEngine()
        for (i in 0 until 20) {
            fallingEngine.onReading(hr(98 - i * 2, t0 - 195_000L + i * 10_000L))
        }
        val falling = fallingEngine.snapshot(t0, FocusState.STUDYING, 10 * 60_000L, baseline)
        assertEquals(Availability.AVAILABLE, falling.physiology.availability)
        assertEquals(MetricTrend.FALLING, falling.physiology.trend)
    }

    @Test
    fun enginePhysiologyNoBaselineUnavailable() {
        val engine = AlgorithmEngine()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 72)
        val snap = engine.snapshot(
            t0, FocusState.STUDYING, 10 * 60_000L, baseline = null, behavior = goodBehavior()
        )
        assertEquals(Availability.UNAVAILABLE, snap.physiology.availability)
        assertTrue(snap.physiology.reason.contains("基线"))
        assertNull(snap.stress.score)
        assertEquals(Availability.UNAVAILABLE, snap.stress.availability)
        // 规范专注度不依赖基线（无模型时为 null）；辅助行为分不依赖基线
        assertNull(snap.focus.score)
        assertNotNull(snap.behaviorFocus!!.score)
        assertEquals(Availability.AVAILABLE, snap.behaviorFocus!!.availability)
    }

    @Test
    fun engineSamplingInsufficientKeepsFocus() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        for (i in 0 until 4) {
            engine.onReading(hr(70, t0 - 30_000L + i * 5_000L))
        }
        val snap = engine.snapshot(
            t0, FocusState.STUDYING, 5 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertNull(snap.stress.score)
        assertEquals(Availability.UNAVAILABLE, snap.stress.availability)
        assertTrue(snap.stress.reason.contains("模型"))
        assertEquals(Availability.CALIBRATING, snap.physiology.availability)
        assertNull(snap.focus.score)
        assertNotNull(snap.behaviorFocus!!.score)
        assertEquals(Availability.AVAILABLE, snap.behaviorFocus!!.availability)
    }

    @Test
    fun engineWindowStabilityAndEwmaSmoothing() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 72)
        val first = engine.snapshot(
            t0, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        val second = engine.snapshot(
            t0 + 1_000L, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = goodBehavior()
        )
        val firstBf = first.behaviorFocus!!
        val secondBf = second.behaviorFocus!!
        assertNotNull(firstBf.score)
        assertEquals(firstBf.scoreFine, secondBf.scoreFine)
        assertEquals(first.stress.score, second.stress.score)
        assertFalse(secondBf.reason.contains("持续升高"))
        assertEquals(88, firstBf.score)

        // EWMA：行为骤变时按时间常数 15s 平滑靠近新值（不瞬间跳变）
        val changed = engine.snapshot(
            t0 + 2_000L, FocusState.STUDYING, 15 * 60_000L, baseline, behavior = distractedBehavior()
        )
        val changedBf = changed.behaviorFocus!!
        assertNotNull(changedBf.score)
        assertTrue(changedBf.scoreFine!! < firstBf.scoreFine!!)
        assertTrue(changedBf.scoreFine!! > 70f)
        assertEquals(FocusEstimator.levelOf(changedBf.score!!), changedBf.level)
    }

    @Test
    fun engineCusumSingleSpikeDoesNotTrigger() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 72)
        val base = engine.snapshot(
            t0, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertNotNull(base.behaviorFocus!!.score)
        assertFalse(base.behaviorFocus!!.reason.contains("持续升高"))

        // 单点尖峰：分心占比 1.0 只累积 2.0 < 阈值 4，不触发
        val spike = engine.snapshot(
            t0 + 1_000L, FocusState.STUDYING, 10 * 60_000L, baseline,
            behavior = goodBehavior().copy(distractionRatio = 1.0f, distractionCount = 10)
        )
        assertNotNull(spike.behaviorFocus!!.score)
        assertFalse(spike.behaviorFocus!!.reason.contains("持续升高"))

        // 回到正常占比后回落，仍不触发
        val back = engine.snapshot(
            t0 + 2_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = goodBehavior()
        )
        assertNotNull(back.behaviorFocus!!.score)
        assertFalse(back.behaviorFocus!!.reason.contains("持续升高"))
    }

    @Test
    fun engineCusumSustainedDistractionPenalizesAtMostTen() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 72)

        val s1 = engine.snapshot(
            t0, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior()
        )
        assertEquals(55, s1.behaviorFocus!!.score)
        assertEquals("中", s1.behaviorFocus!!.level)
        assertFalse(s1.behaviorFocus!!.reason.contains("持续升高"))

        val s2 = engine.snapshot(
            t0 + 1_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior()
        )
        assertEquals(55, s2.behaviorFocus!!.score)
        assertFalse(s2.behaviorFocus!!.reason.contains("持续升高"))

        // 第三次连续高占比：CUSUM 触发，温和下调（7 分 ≤ 10）
        val s3 = engine.snapshot(
            t0 + 2_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior()
        )
        assertNotNull(s3.behaviorFocus!!.score)
        assertTrue(s3.behaviorFocus!!.reason.contains("分心占比持续升高"))
        val drop = s2.behaviorFocus!!.score!! - s3.behaviorFocus!!.score!!
        assertTrue(drop in 1..10)
        assertEquals(FocusEstimator.levelOf(s3.behaviorFocus!!.score!!), s3.behaviorFocus!!.level)
    }

    @Test
    fun engineCusumResetsOnStateSwitchAndReset() {
        val baseline = baseline()
        val t0 = 10_000_000L

        // 状态切换清零
        val engine = AlgorithmEngine()
        feedCalibrated(engine, t0, bpm = 72)
        engine.snapshot(t0, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        engine.snapshot(t0 + 1_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        val paused = engine.snapshot(
            t0 + 2_000L, FocusState.PAUSED, 10 * 60_000L, baseline, behavior = cusumBehavior()
        )
        assertNull(paused.focus.score)
        val resume1 = engine.snapshot(
            t0 + 3_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior()
        )
        assertNotNull(resume1.behaviorFocus!!.score)
        assertFalse(resume1.behaviorFocus!!.reason.contains("持续升高"))
        val resume2 = engine.snapshot(
            t0 + 4_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior()
        )
        assertFalse(resume2.behaviorFocus!!.reason.contains("持续升高"))
        val resume3 = engine.snapshot(
            t0 + 5_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior()
        )
        assertTrue(resume3.behaviorFocus!!.reason.contains("持续升高"))

        // reset() 清零
        val t1 = t0 + 500_000L
        val engine2 = AlgorithmEngine()
        feedCalibrated(engine2, t1, bpm = 72)
        engine2.snapshot(t1, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        engine2.snapshot(t1 + 1_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        engine2.reset()
        val t2 = t1 + 500_000L
        feedCalibrated(engine2, t2, bpm = 72)
        val r1 = engine2.snapshot(t2, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        assertNotNull(r1.behaviorFocus!!.score)
        assertFalse(r1.behaviorFocus!!.reason.contains("持续升高"))
        val r2 = engine2.snapshot(t2 + 1_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        assertFalse(r2.behaviorFocus!!.reason.contains("持续升高"))
        val r3 = engine2.snapshot(t2 + 2_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        assertTrue(r3.behaviorFocus!!.reason.contains("持续升高"))
    }

    @Test
    fun engineCusumResetsOnStaleAndDisconnect() {
        val baseline = baseline()
        val t0 = 10_000_000L

        // 数据中断（> STALE_MS）清零
        val engine = AlgorithmEngine()
        feedCalibrated(engine, t0, bpm = 72)
        engine.snapshot(t0, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        engine.snapshot(t0 + 1_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        val stale = engine.snapshot(
            t0 + 40_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior()
        )
        assertNotNull(stale.behaviorFocus!!.score)
        assertFalse(stale.behaviorFocus!!.reason.contains("持续升高"))
        assertNull(stale.stress.score)

        // 重新建立连续数据段后需重新累计
        val freshBase = t0 + 40_000L
        for (i in 0 until 20) {
            engine.onReading(hr(72, freshBase + i * 10_000L))
        }
        val freshAt = freshBase + 190_000L
        val f1 = engine.snapshot(freshAt, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        assertNotNull(f1.behaviorFocus!!.score)
        assertFalse(f1.behaviorFocus!!.reason.contains("持续升高"))
        val f2 = engine.snapshot(freshAt + 1_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        assertFalse(f2.behaviorFocus!!.reason.contains("持续升高"))
        val f3 = engine.snapshot(freshAt + 2_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        assertTrue(f3.behaviorFocus!!.reason.contains("持续升高"))

        // 断连清零
        val t1 = t0 + 1_000_000L
        val engine2 = AlgorithmEngine()
        feedCalibrated(engine2, t1, bpm = 72)
        engine2.snapshot(t1, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        engine2.snapshot(t1 + 1_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        engine2.onDisconnected()
        val t2 = t1 + 500_000L
        feedCalibrated(engine2, t2, bpm = 72)
        val d1 = engine2.snapshot(t2, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        assertNotNull(d1.behaviorFocus!!.score)
        assertFalse(d1.behaviorFocus!!.reason.contains("持续升高"))
        val d2 = engine2.snapshot(t2 + 1_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        assertFalse(d2.behaviorFocus!!.reason.contains("持续升高"))
        val d3 = engine2.snapshot(t2 + 2_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = cusumBehavior())
        assertTrue(d3.behaviorFocus!!.reason.contains("持续升高"))
    }

    @Test
    fun engineCusumIgnoresUnauthorizedBehavior() {
        val engine = AlgorithmEngine()
        val baseline = baseline()
        val t0 = 10_000_000L
        feedCalibrated(engine, t0, bpm = 72)
        val unauthorized = BehaviorSignals(
            distractionRatio = 0.95f,
            switchCount = 0,
            currentAppIsDistraction = true,
            distractionCount = 0,
            goalProgress = 1f,
            usageAccessGranted = false
        )
        for (i in 0..5) {
            val snap = engine.snapshot(
                t0 + i * 1_000L, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = unauthorized
            )
            assertNotNull(snap.behaviorFocus!!.score)
            assertFalse(snap.behaviorFocus!!.reason.contains("持续升高"))
            assertTrue(snap.behaviorFocus!!.confidence <= FocusEstimator.UNAUTHORIZED_CONFIDENCE_CAP)
        }
    }

    @Test
    fun engineBehaviorOnlyAffectsFocusNotStress() {
        val baseline = baseline()
        val t0 = 10_000_000L
        fun run(behavior: BehaviorSignals?): AlgorithmSnapshot {
            val engine = AlgorithmEngine()
            feedCalibrated(engine, t0, bpm = 72)
            return engine.snapshot(t0, FocusState.STUDYING, 10 * 60_000L, baseline, behavior = behavior)
        }
        val plain = run(null)
        val distracted = run(distractedBehavior())
        // 无模型时规范压力为 null，行为不参与压力（原因与输出完全一致）
        assertNull(plain.stress.score)
        assertNull(distracted.stress.score)
        assertEquals(plain.stress.reason, distracted.stress.reason)
        assertEquals(plain.stress.confidence, distracted.stress.confidence, 0.0001f)
        // 行为只影响辅助学习行为分
        assertNotNull(plain.behaviorFocus!!.score)
        assertNotNull(distracted.behaviorFocus!!.score)
        assertTrue(distracted.behaviorFocus!!.scoreFine!! < plain.behaviorFocus!!.scoreFine!!)
    }

    @Test
    fun cusumDetectsSustainedShiftNotSingleSpike() {
        val detector = CusumDetector(threshold = 4f, drift = 0.5f)
        assertFalse(detector.update(3f))
        detector.reset()
        var alarmed = false
        repeat(10) { if (detector.update(1.5f)) alarmed = true }
        assertTrue(alarmed)
    }

    @Test
    fun provisionalBaselineEnablesFirstSessionScores() {
        val provisional = BaselineCalculator.compute((0 until 30).map { hr(64, it * 1000L) })
        assertNotNull(provisional.restingHr)
        assertEquals(30, provisional.sampleCount)

        val engine = AlgorithmEngine()
        val t0 = 20_000_000L
        for (i in 0..40) {
            engine.onReading(hr(72, t0 + i * 5_000L))
        }
        val snap = engine.snapshot(t0 + 200_000L, FocusState.STUDYING, 200_000L, provisional)
        assertTrue(snap.calibrated)
        // 无模型：规范压力/专注为 null（不伪造），辅助行为分按有效时长输出
        assertEquals(Availability.UNAVAILABLE, snap.stress.availability)
        assertEquals(Availability.UNAVAILABLE, snap.focus.availability)
        assertNull(snap.stress.score)
        assertNull(snap.focus.score)
        val bf = snap.behaviorFocus!!
        assertNotNull(bf.score)
        assertTrue(bf.confidence <= FocusEstimator.UNAUTHORIZED_CONFIDENCE_CAP)
        // 没有 RR 间期时不伪造 HRV
        assertNull(snap.rmssd)
        assertNull(snap.physiology.rmssd)
        assertNull(snap.physiology.sdnn)
        assertNull(snap.physiology.pnn50)
        assertTrue(snap.physiology.reason.contains("设备未提供 RR 间期"))
        assertEquals(Availability.AVAILABLE, snap.physiology.availability)
    }
}
