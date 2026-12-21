package com.focusflow.app.algorithms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** 算法 v6.0 规范层测试：质量门控 HRV、频域、个体基线 / 相对唤醒指数、带标注参考模型 */
class HrvSpecV6Test {

    // ── 1. 时域 HRV 与质量控制 ──

    @Test
    fun constantRrProducesZeroVariability() {
        val rr = List(30) { 800f }
        val r = HrvSpecCalculator.computeTimeDomain(rr)
        assertTrue(r.valid)
        assertEquals(30, r.nValidIntervals)
        assertEquals(800f, r.meanRrMs!!, 0.01f)
        assertEquals(75f, r.hrMeanBpm!!, 0.01f)
        assertEquals(0f, r.sdnnMs!!, 0.001f)
        assertEquals(0f, r.rmssdMs!!, 0.001f)
        assertEquals(0f, r.pnn50Percent!!, 0.001f)
        assertEquals(0f, r.sd1Ms!!, 0.001f)
        assertEquals(0f, r.sd2Ms!!, 0.001f)
        assertNull(r.lnRmssd) // rmssd = 0 时不对数
    }

    @Test
    fun alternatingRrMatchesSpecFormulas() {
        // 交替 800 / 820，共 30 拍（15 个 +20 与 14 个 -20 的相邻差分）
        val rr = List(30) { i -> if (i % 2 == 0) 800f else 820f }
        val r = HrvSpecCalculator.computeTimeDomain(rr)
        assertTrue(r.valid)
        val n = 30.0
        val mean = 810.0
        val sdnn = sqrt((30 * 10.0 * 10.0) / (n - 1))
        val diffs = ArrayList<Double>()
        for (i in 1 until 30) diffs.add((rr[i] - rr[i - 1]).toDouble())
        val m = diffs.size.toDouble()
        val rmssd = sqrt(diffs.sumOf { it * it } / m)
        val meanDiff = diffs.sumOf { it } / m
        val sdsd = sqrt(diffs.sumOf { (it - meanDiff) * (it - meanDiff) } / (m - 1))
        val sd1 = sqrt(0.5) * sdsd
        val sd2 = sqrt(max(0.0, 2 * sdnn * sdnn - 0.5 * sdsd * sdsd))
        val pnn50 = 100.0 * diffs.count { abs(it) > 50.0 } / m
        assertEquals(mean, r.meanRrMs!!.toDouble(), 1e-3)
        assertEquals(60000.0 / mean, r.hrMeanBpm!!.toDouble(), 1e-2)
        assertEquals(sdnn, r.sdnnMs!!.toDouble(), 1e-3)
        assertEquals(rmssd, r.rmssdMs!!.toDouble(), 1e-3)
        assertEquals(pnn50, r.pnn50Percent!!.toDouble(), 1e-3)
        assertEquals(sd1, r.sd1Ms!!.toDouble(), 1e-3)
        assertEquals(sd2, r.sd2Ms!!.toDouble(), 1e-3)
        assertEquals(ln(rmssd), r.lnRmssd!!.toDouble(), 1e-4)
    }

    @Test
    fun insufficientValidFractionReturnsInvalidWithoutZeroFill() {
        // 30 拍中 9 拍超出 [300,2000] ms → 有效比例 70% < 80%
        val rr = MutableList(30) { 800f }
        for (i in 0 until 9) rr[i * 3] = 2500f
        val r = HrvSpecCalculator.computeTimeDomain(rr)
        assertFalse(r.valid)
        assertNull(r.rmssdMs)
        assertNull(r.hrMeanBpm)
        assertTrue(r.validBeatFraction < 0.80f)
        assertTrue(r.reason.isNotEmpty())
    }

    @Test
    fun tooFewIntervalsReturnsInvalid() {
        val r = HrvSpecCalculator.computeTimeDomain(List(19) { 800f })
        assertFalse(r.valid)
        assertNull(r.sdnnMs)
    }

    @Test
    fun localMedianJumpIsDetectedAndDiffsDoNotCrossGap() {
        // 15 拍 800 → 1 拍 900（局部中位数 800，偏离 12.5%... 换成 1000 为 25% 被剔除）→ 15 拍 800
        val rr = ArrayList<Float>()
        repeat(15) { rr.add(800f) }
        rr.add(1000f)
        repeat(15) { rr.add(800f) }
        val r = HrvSpecCalculator.computeTimeDomain(rr)
        assertTrue(r.valid)
        assertEquals(30, r.nValidIntervals)
        assertEquals(0f, r.rmssdMs!!, 0.001f) // 剔除 1000 后，两侧相邻对不跨缺口
        assertEquals(0f, r.pnn50Percent!!, 0.001f)
    }

    @Test
    fun beatQualityBelowHalfIsExcluded() {
        val rr = List(30) { 800f }
        val q = MutableList(30) { 0.9f }
        for (i in 0 until 6) q[i] = 0.3f // 有效比例 24/30 = 80%
        val ok = HrvSpecCalculator.computeTimeDomain(rr, q)
        assertTrue(ok.valid)
        assertEquals(24, ok.nValidIntervals)

        val q2 = MutableList(30) { 0.9f }
        for (i in 0 until 8) q2[i] = 0.3f
        val bad = HrvSpecCalculator.computeTimeDomain(rr, q2)
        assertFalse(bad.valid)
    }

    @Test(expected = IllegalArgumentException::class)
    fun mismatchedBeatQualityLengthThrows() {
        HrvSpecCalculator.computeTimeDomain(List(25) { 800f }, List(3) { 1f })
    }

    @Test
    fun discontinuityBreaksSuccessiveDifferences() {
        val samples = ArrayList<RrSample>()
        var ts = 0L
        repeat(15) {
            samples.add(RrSample(ts, 800f))
            ts += 800
        }
        repeat(15) { idx ->
            samples.add(RrSample(ts, 820f, discontinuityBefore = idx == 0))
            ts += 820
        }
        val withBreak = HrvSpecCalculator.computeTimeDomain(samples)
        assertTrue(withBreak.valid)
        assertEquals(30, withBreak.nValidIntervals)
        assertEquals(0f, withBreak.rmssdMs!!, 0.001f)

        val noBreak = samples.map { it.copy(discontinuityBefore = false) }
        val withoutBreak = HrvSpecCalculator.computeTimeDomain(noBreak)
        assertTrue(withoutBreak.valid)
        assertTrue(withoutBreak.rmssdMs!! > 0f)
    }

    // ── 2. 频域（Welch） ──

    @Test
    fun frequencyDetectsLfAndHfComponents() {
        val rr = ArrayList<Float>()
        // 约 380 拍 ≈ 304 秒：800ms 基线 + 0.10Hz（LF）强调制 + 0.25Hz（HF）弱调制
        for (i in 0 until 380) {
            val tSec = i * 0.8
            val v = 800.0 + 30.0 * sin(2.0 * PI * 0.10 * tSec) + 10.0 * sin(2.0 * PI * 0.25 * tSec)
            rr.add(v.toFloat())
        }
        val f = HrvSpecCalculator.computeFrequency(rr)
        assertTrue(f.valid)
        assertNotNull(f.durationS)
        assertTrue(f.durationS!! >= 240f)
        assertTrue(f.lfPowerMs2!! > 0f)
        assertTrue(f.hfPowerMs2!! > 0f)
        assertTrue(f.lfPowerMs2!! > f.hfPowerMs2!!)
        assertTrue(f.lfHfRatio!! > 1f)
    }

    @Test
    fun frequencyRejectsInsufficientBeatsOrDuration() {
        val tooFew = HrvSpecCalculator.computeFrequency(List(40) { 800f })
        assertFalse(tooFew.valid)
        assertNull(tooFew.lfPowerMs2)

        val tooShort = HrvSpecCalculator.computeFrequency(List(120) { 800f }) // 96 秒 < 240 秒
        assertFalse(tooShort.valid)
        assertNotNull(tooShort.durationS)
    }

    // ── 3. 个体基线与相对生理唤醒指数 ──

    @Test
    fun personalBaselineNeedsAtLeastThreeSessions() {
        val a = HrvSpecCalculator.TimeDomain(valid = true, hrMeanBpm = 60f, lnRmssd = ln(40.0).toFloat())
        val b = HrvSpecCalculator.TimeDomain(valid = true, hrMeanBpm = 66f, lnRmssd = ln(50.0).toFloat())
        assertNull(PersonalBaseline.fromSessions(listOf(a, b)))

        val c = HrvSpecCalculator.TimeDomain(valid = true, hrMeanBpm = 72f, lnRmssd = ln(60.0).toFloat())
        val baseline = PersonalBaseline.fromSessions(listOf(a, b, c))
        assertNotNull(baseline)
        assertEquals(66f, baseline!!.hrMedianBpm, 0.01f)
        // MAD = median(|60-66|, |66-66|, |72-66|) = 6 → 1.4826 * 6
        assertEquals((1.4826 * 6.0).toFloat(), baseline.hrScaleBpm, 0.01f)
        assertEquals(ln(50.0).toFloat(), baseline.lnRmssdMedian, 0.001f)
        assertTrue(baseline.lnRmssdScale >= PersonalBaseline.MIN_LN_SCALE)
        assertEquals(3, baseline.sessionCount)
    }

    @Test
    fun personalBaselineUsesMinimumScaleWhenMadIsZero() {
        val same = HrvSpecCalculator.TimeDomain(valid = true, hrMeanBpm = 65f, lnRmssd = ln(45.0).toFloat())
        val baseline = PersonalBaseline.fromSessions(listOf(same, same, same))!!
        assertEquals(PersonalBaseline.MIN_HR_SCALE, baseline.hrScaleBpm, 0.0001f)
        assertEquals(PersonalBaseline.MIN_LN_SCALE, baseline.lnRmssdScale, 0.0001f)
    }

    @Test
    fun relativeActivationIsFiftyAtBaselineAndRisesWithArousal() {
        val baseline = PersonalBaseline(
            hrMedianBpm = 65f,
            hrScaleBpm = 3f,
            lnRmssdMedian = ln(50.0).toFloat(),
            lnRmssdScale = 0.15f,
            sessionCount = 3
        )
        val atBaseline = baseline.relativeActivation(65f, ln(50.0).toFloat())!!
        assertEquals(0f, atBaseline.zHr, 1e-5f)
        assertEquals(0f, atBaseline.zHrvDown, 1e-5f)
        assertEquals(50f, atBaseline.index, 0.01f)

        val high = baseline.relativeActivation(74f, ln(38.0).toFloat())!!
        assertTrue(high.zHr > 0f)
        assertTrue(high.zHrvDown > 0f)
        assertTrue(high.index > 70f)

        val low = baseline.relativeActivation(58f, ln(65.0).toFloat())!!
        assertTrue(low.index < 30f)
    }

    @Test
    fun zScoresAreClippedAndIndexStaysInRange() {
        val baseline = PersonalBaseline(65f, 1f, 3.8f, 0.05f, 3)
        val extreme = baseline.relativeActivation(200f, 0.5f)!!
        assertEquals(4f, extreme.zHr, 1e-5f)
        assertEquals(4f, extreme.zHrvDown, 1e-5f)
        // 100 * sigmoid(0.5*4 + 0.5*4) = 100 * sigmoid(4)
        val expected = 100.0 / (1.0 + exp(-4.0))
        assertEquals(expected.toFloat(), extreme.index, 0.01f)
        assertTrue(extreme.index in 0f..100f)

        assertNull(baseline.relativeActivation(Float.NaN, 3.8f))
    }

    @Test
    fun smoothingUsesAlphaPointTwo() {
        val smoothed = RelativeActivation.smooth(current = 100f, previous = 50f)
        assertEquals(60f, smoothed!!, 0.001f)
        assertEquals(100f, RelativeActivation.smooth(100f, null)!!, 0.001f)
        assertNull(RelativeActivation.smooth(null, 50f))
    }

    @Test
    fun baselineFromProfileConvertsGeometricRmssdToLn() {
        val profile = BaselineProfile(
            restingHr = 65f,
            hrvRmssd = 45f,
            sampleCount = 200,
            updatedAt = 0L,
            hrMad = 2.5f,
            hrvMad = 0.12f,
            lnRmssd = 45f
        )
        val pb = PersonalBaseline.fromProfile(profile)
        assertNotNull(pb)
        assertEquals(65f, pb!!.hrMedianBpm, 0.01f)
        assertEquals(2.5f, pb.hrScaleBpm, 0.01f)
        assertEquals(ln(45.0).toFloat(), pb.lnRmssdMedian, 0.001f)
        assertEquals(0.12f, pb.lnRmssdScale, 0.001f)
        assertFalse(pb.provisional)
    }

    // ── 4. 带标注参考模型 ──

    @Test
    fun logisticModelSeparatesSyntheticClasses() {
        val x = ArrayList<DoubleArray>()
        val y = ArrayList<Int>()
        for (i in 0 until 40) {
            val v = -2.0 + i * 0.1
            x.add(doubleArrayOf(v, (i % 3) * 0.1))
            y.add(if (v > 0.0) 1 else 0)
        }
        val model = LabeledModels.BinaryLogisticModel.fit(x, y, lambda = 0.1)
        val high = model.predictProba(doubleArrayOf(2.0, 0.1))
        val low = model.predictProba(doubleArrayOf(-2.0, 0.1))
        assertTrue(high > 0.85)
        assertTrue(low < 0.15)
        assertTrue(model.predictScore(doubleArrayOf(2.0, 0.1)) in 0f..100f)
    }

    @Test
    fun ridgeModelFitsLinearTargetAndClips() {
        val x = ArrayList<DoubleArray>()
        val y = ArrayList<Double>()
        for (i in 0 until 60) {
            val v = -1.0 + i * (2.0 / 59.0)
            x.add(doubleArrayOf(v, sin(v * 3.0) * 0.2))
            y.add(50.0 + 20.0 * v)
        }
        val model = LabeledModels.RidgeScoreModel.fit(x, y, lambda = 0.01)
        val predMid = model.predictScore(doubleArrayOf(0.0, 0.0))
        assertEquals(50f, predMid, 4f)
        val predLow = model.predictScore(doubleArrayOf(-0.8, 0.0))
        assertEquals(34f, predLow, 6f)
        // 极端输入应截断到 [0, 100]
        val clipped = model.predictScore(doubleArrayOf(-100.0, 0.0))
        assertEquals(0f, clipped, 0.0001f)
    }

    @Test
    fun focusLabelImplementsSartPvtFormula() {
        val perfect = LabeledModels.FocusLabel.score(
            noGoFalseAlarms = 0, noGoTrials = 20,
            goOmissions = 0, goTrials = 80,
            rtSdMs = 0.0, rtMeanMs = 400.0,
            qC = 0.3, qO = 0.2, qR = 0.2
        )!!
        assertEquals(100.0, perfect, 0.001)

        val worst = LabeledModels.FocusLabel.score(
            noGoFalseAlarms = 20, noGoTrials = 20,
            goOmissions = 80, goTrials = 80,
            rtSdMs = 200.0, rtMeanMs = 400.0,
            qC = 0.3, qO = 0.2, qR = 0.2
        )!!
        assertEquals(0.0, worst, 0.001)

        val mid = LabeledModels.FocusLabel.score(
            noGoFalseAlarms = 3, noGoTrials = 20,   // C'=0.5
            goOmissions = 8, goTrials = 80,         // O'=0.5
            rtSdMs = 40.0, rtMeanMs = 400.0,        // R'=0.5
            qC = 0.3, qO = 0.2, qR = 0.2
        )!!
        // 1 - 0.6*0.5 - 0.2*0.5 - 0.2*0.5 = 0.5 → 50
        assertEquals(50.0, mid, 0.001)

        // 某个 95 分位数为 0 时，对应归一化项固定为 0（规范 §7.3）
        val zeroQ = LabeledModels.FocusLabel.score(
            noGoFalseAlarms = 20, noGoTrials = 20,
            goOmissions = 80, goTrials = 80,
            rtSdMs = 200.0, rtMeanMs = 400.0,
            qC = 0.0, qO = 0.2, qR = 0.0
        )!!
        // 仅 O' 生效：1 - 0.2*1 = 0.8 → 80
        assertEquals(80.0, zeroQ, 0.001)
    }

    // ── 5. 引擎接入（v6 规范层输出与不可用语义） ──

    @Test
    fun engineExposesSpecHrvAndActivationWhenBaselineReady() {
        val engine = AlgorithmEngine(windowMs = 120_000L)
        val baseline = BaselineProfile(
            restingHr = 65f,
            hrvRmssd = 45f,
            sampleCount = 200,
            updatedAt = 0L,
            hrMad = 3f,
            hrvMad = 0.15f,
            lnRmssd = 45f
        )
        val start = 1_000_000L
        // 70 秒真实形态读数：每包两个 RR，约 72 BPM，带轻度变异
        for (i in 0 until 70) {
            val rr1 = 820f + 12f * sin(i / 3.0).toFloat()
            val rr2 = 845f - 10f * sin(i / 3.0).toFloat()
            val bpm = (60_000f / ((rr1 + rr2) / 2f)).toInt()
            engine.onReading(
                HrReading(
                    timestamp = start + i * 1000L,
                    bpm = bpm,
                    rrIntervalsMs = listOf(rr1, rr2),
                    contactDetected = true
                )
            )
        }
        val now = start + 69_000L
        val snap = engine.snapshot(
            now = now,
            state = FocusState.STUDYING,
            elapsedStudyMs = 70_000L,
            baseline = baseline
        )
        val spec = snap.hrvSpec
        assertNotNull(spec)
        assertTrue(spec!!.shortWindow.valid)
        assertTrue(spec.shortWindow.hrMeanBpm!! in 60f..85f)
        assertTrue(spec.shortWindow.rmssdMs!! > 0f)
        // 5 分钟窗口此时只有 120s 数据，但 60s 短窗已可用；activation 应可用
        assertEquals(Availability.AVAILABLE, snap.activation.availability)
        assertNotNull(snap.activation.index)
        assertTrue(snap.activation.index!! in 0f..100f)
        assertTrue(snap.activation.zHr!!.isFinite())
        assertTrue(snap.activation.zHrvDown!!.isFinite())
        assertEquals(AlgorithmVersion.VERSION, snap.activation.algorithmVersion)
    }

    @Test
    fun engineActivationIsUnavailableWithoutBaselineOrValidRr() {
        val engine = AlgorithmEngine()
        val start = 2_000_000L
        // 只有 BPM，没有 RR
        for (i in 0 until 40) {
            engine.onReading(HrReading(timestamp = start + i * 1000L, bpm = 70, contactDetected = true))
        }
        val snap = engine.snapshot(
            now = start + 39_000L,
            state = FocusState.STUDYING,
            elapsedStudyMs = 40_000L,
            baseline = null
        )
        assertEquals(Availability.UNAVAILABLE, snap.activation.availability)
        assertNull(snap.activation.index)
        assertNull(snap.activation.smoothedIndex)
        assertFalse(snap.hrvSpec!!.shortWindow.valid)
        assertNull(snap.hrvSpec!!.shortWindow.rmssdMs)
    }
}
