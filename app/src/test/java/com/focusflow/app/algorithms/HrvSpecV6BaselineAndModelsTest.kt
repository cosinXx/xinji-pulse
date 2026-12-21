package com.focusflow.app.algorithms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln
import kotlin.math.sin

/**
 * 算法 v6.0 规范补全测试：
 *  - ≥3 次独立 5 分钟静息会话采集与持久化编解码；
 *  - 设备运动门控（motionIntensity 为 null 时不猜测、不伪造）；
 *  - 已校准模型输出（无模型/缺特征/缺协变量/维度不符时返回 null，不补零）；
 *  - 验证指标（AUROC / AUPRC / Brier / MAE / RMSE / Pearson）。
 */
class HrvSpecV6BaselineAndModelsTest {

    // ── 1. 静息基线会话收集器 ──

    private fun fillFiveMinutes(
        collector: RestingBaselineCollector,
        startTs: Long = 10_000L,
        beats: Int = 400
    ): Long {
        var ts = startTs
        for (i in 0 until beats) {
            val rr = if (i % 2 == 0) 790f else 830f
            collector.addSample(RrSample(ts, rr))
            ts += rr.toLong()
        }
        return ts
    }

    @Test
    fun restingCollectorBuildsValidFiveMinuteSession() {
        val collector = RestingBaselineCollector()
        val end = fillFiveMinutes(collector)
        assertTrue(collector.isDataComplete())
        assertTrue(collector.dataSpanMs() >= RestingBaselineCollector.DEFAULT_DURATION_MS)

        val session = collector.finish()
        assertNotNull(session)
        session!!
        assertTrue(session.isFinite())
        assertEquals(restingHr(810f), session.hrMeanBpm, 1f)
        assertEquals(40f, session.rmssdMs, 1.5f)
        assertTrue(session.lnRmssd.isFinite())
        assertTrue(session.nValidIntervals >= 300)
        assertTrue(session.validBeatFraction >= 0.99f)
        assertTrue(session.durationMs >= RestingBaselineCollector.DEFAULT_DURATION_MS)
        assertEquals(10_000L, session.startedAt)
        assertTrue(end > 10_000L)
    }

    @Test
    fun restingCollectorAcceptsTimestampedRrReadings() {
        val collector = RestingBaselineCollector()
        val start = 1_000_000L
        for (i in 0 until 320) {
            collector.addReading(
                HrReading(
                    timestamp = start + i * 1000L,
                    bpm = 74,
                    rrIntervalsMs = listOf(790f, 830f),
                    contactDetected = true
                )
            )
        }
        assertTrue(collector.isDataComplete())
        val session = collector.finish()
        assertNotNull(session)
        assertTrue(session!!.nValidIntervals >= 300)
    }

    @Test
    fun restingCollectorRejectsShortOrLowCoverageOrNonRr() {
        // 时长不足 5 分钟
        val short = RestingBaselineCollector()
        fillFiveMinutes(short, beats = 120)
        assertFalse(short.isDataComplete())
        assertNull(short.finish())

        // 数据跨度够但时间覆盖不足（中间缺失 5 分钟以上）
        val sparse = RestingBaselineCollector()
        var ts = 5_000L
        for (i in 0 until 200) {
            val rr = if (i % 2 == 0) 790f else 830f
            sparse.addSample(RrSample(ts, rr))
            ts += rr.toLong()
        }
        ts += 300_000L
        for (i in 0 until 200) {
            val rr = if (i % 2 == 0) 790f else 830f
            sparse.addSample(RrSample(ts, rr))
            ts += rr.toLong()
        }
        assertTrue(sparse.isDataComplete())
        assertNull(sparse.finish())

        // 只有 BPM、没有 RR/IBI：不产生任何有效会话
        val noRr = RestingBaselineCollector()
        for (i in 0 until 400) {
            noRr.addReading(HrReading(timestamp = i * 1000L, bpm = 68, contactDetected = true))
        }
        assertEquals(0, noRr.sampleCount)
        assertNull(noRr.finish())

        // 空收集器
        assertNull(RestingBaselineCollector().finish())
    }

    @Test
    fun restingSessionsCodecRoundTripAndFiltersGarbage() {
        val sessions = listOf(
            RestingBaselineSession(1000L, 300_100L, 64.5f, 42.3f, 3.7448f, 55.1f, 0.98f, 370),
            RestingBaselineSession(5000L, 301_000L, 66.0f, 38.0f, 3.6376f, null, 0.95f, 360),
            RestingBaselineSession(9000L, 305_000L, 68.2f, 35.6f, 3.5723f, 48.0f, 0.90f, 355)
        )
        val encoded = RestingBaselineCodec.encode(sessions)
        val decoded = RestingBaselineCodec.decode(encoded)
        assertEquals(3, decoded.size)
        for (i in sessions.indices) {
            val a = sessions[i]
            val b = decoded[i]
            assertEquals(a.startedAt, b.startedAt)
            assertEquals(a.durationMs, b.durationMs)
            assertEquals(a.hrMeanBpm, b.hrMeanBpm, 0.001f)
            assertEquals(a.rmssdMs, b.rmssdMs, 0.001f)
            assertEquals(a.lnRmssd, b.lnRmssd, 0.0001f)
            assertEquals(a.sdnnMs, b.sdnnMs)
            assertEquals(a.validBeatFraction, b.validBeatFraction, 0.001f)
            assertEquals(a.nValidIntervals, b.nValidIntervals)
        }
        // 容错：脏条目跳过
        val dirty = "$encoded;bad_entry;123,0,60,40,3.6,NaN,0.9,300"
        assertEquals(3, RestingBaselineCodec.decode(dirty).size)
        assertTrue(RestingBaselineCodec.decode("").isEmpty())
        // 超过上限只保留最近 MAX_SESSIONS 条
        val many = List(15) { i ->
            RestingBaselineSession(i.toLong(), 300_000L, 65f, 40f, 3.68f, 50f, 0.95f, 350)
        }
        val decodedMany = RestingBaselineCodec.decode(RestingBaselineCodec.encode(many))
        assertEquals(RestingBaselineCodec.MAX_SESSIONS, decodedMany.size)
        assertEquals(14L, decodedMany.last().startedAt)
    }

    @Test
    fun personalBaselineRequiresThreeRestingSessions() {
        val s1 = RestingBaselineSession(1L, 300_000L, 60f, 50f, ln(50.0).toFloat(), 60f, 0.95f, 360)
        val s2 = RestingBaselineSession(2L, 300_000L, 66f, 45f, ln(45.0).toFloat(), 55f, 0.95f, 360)
        val s3 = RestingBaselineSession(3L, 300_000L, 72f, 40f, ln(40.0).toFloat(), 50f, 0.95f, 360)
        assertNull(PersonalBaseline.fromRestingSessions(listOf(s1, s2)))
        val baseline = PersonalBaseline.fromRestingSessions(listOf(s1, s2, s3))
        assertNotNull(baseline)
        baseline!!
        assertEquals(66f, baseline.hrMedianBpm, 0.01f)
        assertEquals(ln(45.0).toFloat(), baseline.lnRmssdMedian, 0.001f)
        assertEquals(3, baseline.sessionCount)
        assertFalse(baseline.provisional)
    }

    // ── 2. 运动门控 ──

    private fun feedEngine(
        engine: AlgorithmEngine,
        start: Long,
        seconds: Int,
        motion: Float? = null
    ): Long {
        for (i in 0 until seconds) {
            val rr1 = 820f + 12f * sin(i / 3.0).toFloat()
            val rr2 = 845f - 10f * sin(i / 3.0).toFloat()
            val bpm = (60_000f / ((rr1 + rr2) / 2f)).toInt()
            engine.onReading(
                HrReading(
                    timestamp = start + i * 1000L,
                    bpm = bpm,
                    rrIntervalsMs = listOf(rr1, rr2),
                    contactDetected = true,
                    motionIntensity = motion
                )
            )
        }
        return start + (seconds - 1) * 1000L
    }

    private fun baselineProfile() = BaselineProfile(
        restingHr = 65f,
        hrvRmssd = 45f,
        sampleCount = 200,
        updatedAt = 0L,
        hrMad = 3f,
        hrvMad = 0.15f,
        lnRmssd = 45f
    )

    @Test
    fun highMotionGatesStressFocusActivationAndSpecLayers() {
        val engine = AlgorithmEngine(windowMs = 120_000L)
        val start = 3_000_000L
        val now = feedEngine(engine, start, 70, motion = 0.85f)
        val snap = engine.snapshot(
            now = now,
            state = FocusState.STUDYING,
            elapsedStudyMs = 70_000L,
            baseline = baselineProfile(),
            userProfile = UserProfile(age = 25, gender = "male")
        )
        assertEquals(Availability.UNAVAILABLE, snap.stress.availability)
        assertNull(snap.stress.score)
        assertTrue(snap.stress.reason.contains("高运动"))
        assertEquals(Availability.UNAVAILABLE, snap.focus.availability)
        assertNull(snap.focus.score)
        assertEquals(Availability.UNAVAILABLE, snap.fatigue.availability)
        assertNull(snap.fatigue.score)
        val bf = snap.behaviorFocus
        if (bf != null) {
            assertEquals(Availability.UNAVAILABLE, bf.availability)
            assertNull(bf.score)
            assertTrue(bf.auxiliary)
        }
        assertFalse(snap.hrvSpec!!.shortWindow.valid)
        assertTrue(snap.hrvSpec!!.shortWindow.reason.contains("高运动"))
        assertEquals(Availability.UNAVAILABLE, snap.activation.availability)
        assertNull(snap.activation.index)
        val spec = snap.specModel!!
        assertNull(spec.stressScore)
        assertNull(spec.focusScore)
        assertTrue(spec.stressReason.isNotBlank())
        assertTrue(spec.focusReason.isNotBlank())
    }

    @Test
    fun lowMotionOrMissingMotionDoesNotGate() {
        val start = 4_000_000L
        for (motion in listOf<Float?>(null, 0.2f)) {
            val engine = AlgorithmEngine(windowMs = 120_000L)
            val now = feedEngine(engine, start, 70, motion = motion)
            val snap = engine.snapshot(
                now = now,
                state = FocusState.STUDYING,
                elapsedStudyMs = 70_000L,
                baseline = baselineProfile(),
                userProfile = UserProfile(age = 25, gender = "male")
            )
            assertTrue(snap.hrvSpec!!.shortWindow.valid)
            assertEquals(Availability.AVAILABLE, snap.activation.availability)
            assertNotNull(snap.activation.index)
            // 未加载已校准模型时，规范压力/专注必须为 null（不把启发式分数冒充模型输出）
            assertNull(snap.stress.score)
            assertNull(snap.focus.score)
            assertEquals(Availability.UNAVAILABLE, snap.stress.availability)
            assertEquals(Availability.UNAVAILABLE, snap.focus.availability)
            assertTrue(snap.stress.reason.contains("模型"))
            assertTrue(snap.focus.reason.contains("模型"))
            assertNotNull(snap.behaviorFocus)
            assertTrue(snap.behaviorFocus!!.auxiliary)
        }
    }

    // ── 3. 已校准模型输出 ──

    private fun trainTwelveDimModels(): SpecModels {
        val xs = ArrayList<DoubleArray>()
        val stressY = ArrayList<Int>()
        val focusY = ArrayList<Double>()
        for (i in 0 until 60) {
            val t = i / 59.0
            val hr = 60.0 + 35.0 * t
            val lnRmssd = 4.0 - 0.8 * t
            val z = -2.0 + 4.0 * t
            val row = doubleArrayOf(
                hr, 5.0 * t, lnRmssd, 50.0 - 15.0 * t, 20.0 - 15.0 * t,
                30.0 - 10.0 * t, 45.0 - 8.0 * t, z, z, 25.0 + 20.0 * t,
                if (i % 2 == 0) 1.0 else 0.0, if (i % 2 == 0) 0.0 else 1.0
            )
            xs.add(row)
            stressY.add(if (z > 0.0) 1 else 0)
            focusY.add(80.0 - 55.0 * t)
        }
        val stress = LabeledModels.BinaryLogisticModel.fit(xs, stressY, lambda = 0.1)
        val focus = LabeledModels.RidgeScoreModel.fit(xs, focusY, lambda = 0.05)
        return SpecModels(stress = stress, focus = focus)
    }

    private fun trainDimModels(dimension: Int): SpecModels {
        val xs = ArrayList<DoubleArray>()
        val stressY = ArrayList<Int>()
        val focusY = ArrayList<Double>()
        for (i in 0 until 40) {
            val t = i / 39.0
            val row = DoubleArray(dimension) { j ->
                if (j == 0) -2.0 + 4.0 * t else sin((i + j) * 0.3) * 0.1
            }
            xs.add(row)
            stressY.add(if (t > 0.5) 1 else 0)
            focusY.add(40.0 + 30.0 * t)
        }
        return SpecModels(
            stress = LabeledModels.BinaryLogisticModel.fit(xs, stressY, lambda = 0.1),
            focus = LabeledModels.RidgeScoreModel.fit(xs, focusY, lambda = 0.05)
        )
    }

    private fun snapshotWithModels(
        start: Long,
        motion: Float? = null,
        models: SpecModels? = null,
        userProfile: UserProfile? = UserProfile(age = 25, gender = "male")
    ): AlgorithmSnapshot {
        val engine = AlgorithmEngine(windowMs = 120_000L)
        val now = feedEngine(engine, start, 310, motion = motion)
        return engine.snapshot(
            now = now,
            state = FocusState.STUDYING,
            elapsedStudyMs = 310_000L,
            baseline = baselineProfile(),
            userProfile = userProfile,
            specModels = models
        )
    }

    @Test
    fun shortWindowElevenDimModelWorksWithoutFiveMinuteSdnn() {
        val engine = AlgorithmEngine(windowMs = 120_000L)
        val start = 7_500_000L
        // 仅 130 秒数据：5min 长窗未满足（fiveMinute 无效），但 11 维短窗特征齐备
        val now = feedEngine(engine, start, 130)
        val snap = engine.snapshot(
            now = now,
            state = FocusState.STUDYING,
            elapsedStudyMs = 130_000L,
            baseline = baselineProfile(),
            userProfile = UserProfile(age = 25, gender = "male"),
            specModels = trainDimModels(LabeledModels.FeatureSchema.SHORT_DIMENSION)
        )
        assertFalse(snap.hrvSpec!!.fiveMinute.valid)
        val spec = snap.specModel!!
        assertEquals(Availability.AVAILABLE, spec.stressAvailability)
        assertEquals(Availability.AVAILABLE, spec.focusAvailability)
        assertNotNull(spec.stressScore)
        assertNotNull(spec.focusScore)
        assertEquals(Availability.AVAILABLE, snap.stress.availability)
        assertEquals(Availability.AVAILABLE, snap.focus.availability)

        // 12 维模型在 5min SDNN 未满足时必须不可用（不拿 2 分钟 SDNN 冒充）
        val engine2 = AlgorithmEngine(windowMs = 120_000L)
        val now2 = feedEngine(engine2, start + 100_000L, 130)
        val snap2 = engine2.snapshot(
            now = now2,
            state = FocusState.STUDYING,
            elapsedStudyMs = 130_000L,
            baseline = baselineProfile(),
            userProfile = UserProfile(age = 25, gender = "male"),
            specModels = trainDimModels(LabeledModels.FeatureSchema.CORE_DIMENSION)
        )
        assertNull(snap2.stress.score)
        assertTrue(snap2.stress.reason.contains("5 分钟"))
    }

    @Test
    fun baselineCalculatorComputesHrvFromRealRr() {
        val start = 9_000_000L
        val readings = (0 until 150).map { i ->
            val rr1 = 820f + 12f * sin(i / 3.0).toFloat()
            val rr2 = 845f - 10f * sin(i / 3.0).toFloat()
            HrReading(
                timestamp = start + i * 1_000L,
                bpm = (60_000f / ((rr1 + rr2) / 2f)).toInt(),
                rrIntervalsMs = listOf(rr1, rr2),
                contactDetected = true
            )
        }
        val profile = BaselineCalculator.compute(readings, start + 150_000L)
        assertNotNull(profile.restingHr)
        assertNotNull(profile.hrvRmssd)
        assertNotNull(profile.lnRmssd)
        assertNotNull(profile.hrvMad)
        assertTrue(profile.hrvRmssd!! > 0f)
    }

    @Test
    fun specModelsWithoutModelsReturnNullScoresWithReasons() {
        val snap = snapshotWithModels(start = 5_000_000L, models = null)
        val spec = snap.specModel
        assertNotNull(spec)
        spec!!
        assertNull(spec.stressScore)
        assertNull(spec.focusScore)
        assertEquals(Availability.UNAVAILABLE, spec.stressAvailability)
        assertEquals(Availability.UNAVAILABLE, spec.focusAvailability)
        assertTrue(spec.stressReason.isNotBlank())
        assertTrue(spec.focusReason.isNotBlank())
        // 用户可跳过年龄/性别：缺失时使用中性默认值，保证自动模型可用
        val noProfile = snapshotWithModels(start = 5_100_000L, models = null, userProfile = null)
        assertEquals(SpecFeatureExtractor.DEFAULT_AGE, noProfile.specModel!!.ageUsed)
        assertEquals(SpecFeatureExtractor.DEFAULT_GENDER, noProfile.specModel!!.genderUsed)
    }

    @Test
    fun specModelsProduceScoresWhenFeaturesAndCovariatesReady() {
        val snap = snapshotWithModels(
            start = 6_000_000L,
            models = trainTwelveDimModels(),
            userProfile = UserProfile(age = 25, gender = "male")
        )
        val spec = snap.specModel!!
        assertEquals(Availability.AVAILABLE, spec.stressAvailability)
        assertEquals(Availability.AVAILABLE, spec.focusAvailability)
        assertNotNull(spec.stressScore)
        assertNotNull(spec.focusScore)
        assertTrue(spec.stressScore!! in 0f..100f)
        assertTrue(spec.focusScore!! in 0f..100f)
        assertEquals(25, spec.ageUsed)
        assertEquals("male", spec.genderUsed)
        assertNotNull(spec.deltaHrBpm)
        assertTrue(spec.deltaHrBpm!!.isFinite())

        // 快照主路径压力 / 专注必须与已校准模型输出一致
        assertEquals(Availability.AVAILABLE, snap.stress.availability)
        assertEquals(Availability.AVAILABLE, snap.focus.availability)
        assertNotNull(snap.stress.scoreFine)
        assertNotNull(snap.focus.scoreFine)
        assertEquals(spec.stressScore!!, snap.stress.scoreFine!!, 0.11f)
        assertEquals(spec.focusScore!!, snap.focus.scoreFine!!, 0.11f)
        assertFalse(snap.focus.auxiliary)
    }

    @Test
    fun specModelsHandleThirteenDimMotionFeature() {
        val snap = snapshotWithModels(
            start = 7_000_000L,
            motion = 0.2f,
            models = trainDimModels(LabeledModels.FeatureSchema.MOTION_DIMENSION)
        )
        val spec = snap.specModel!!
        assertEquals(Availability.AVAILABLE, spec.stressAvailability)
        assertEquals(Availability.AVAILABLE, spec.focusAvailability)
        assertNotNull(spec.stressScore)
        assertNotNull(spec.focusScore)
    }

    @Test
    fun specModelsRejectMismatchedDimensionOrMissingMotion() {
        // 维度不符
        val wrongDim = snapshotWithModels(start = 8_000_000L, models = trainDimModels(5))
        assertNull(wrongDim.specModel!!.stressScore)
        assertNull(wrongDim.specModel!!.focusScore)
        assertEquals(Availability.UNAVAILABLE, wrongDim.specModel!!.stressAvailability)
        assertTrue(wrongDim.specModel!!.stressReason.contains("维度"))

        // 跳过年龄/性别：使用中性默认画像，自动模型仍可正常输出
        val noCov = snapshotWithModels(
            start = 8_100_000L,
            models = trainTwelveDimModels(),
            userProfile = UserProfile(age = null, gender = "")
        )
        assertEquals(SpecFeatureExtractor.DEFAULT_AGE, noCov.specModel!!.ageUsed)
        assertEquals(SpecFeatureExtractor.DEFAULT_GENDER, noCov.specModel!!.genderUsed)
        assertNotNull(noCov.specModel!!.stressScore)
        assertNotNull(noCov.specModel!!.focusScore)

        // 运动特征模型但设备未提供运动强度 → 不能伪造第 13 维
        val noMotion = snapshotWithModels(
            start = 8_200_000L,
            motion = null,
            models = trainDimModels(LabeledModels.FeatureSchema.MOTION_DIMENSION)
        )
        assertNull(noMotion.specModel!!.stressScore)
        assertNull(noMotion.specModel!!.focusScore)
        assertEquals(Availability.UNAVAILABLE, noMotion.specModel!!.stressAvailability)
    }

    // ── 4. 特征 schema 与验证指标 ──

    @Test
    fun featureSchemaMapsGenderAndRequiresAllFields() {
        val base = LabeledModels.FeatureSchema.build(
            hrMeanBpm = 70f, deltaHrBpm = 2f, lnRmssd = 3.7f, sdnnMs = 50f,
            pnn50Percent = 20f, sd1Ms = 30f, sd2Ms = 45f, zHr = 0.5f, zHrvDown = -0.4f,
            age = 30, gender = "female"
        )
        assertNotNull(base)
        assertEquals(LabeledModels.FeatureSchema.CORE_DIMENSION, base!!.size)
        assertEquals(0.0, base[10], 0.0) // 男 dummy
        assertEquals(1.0, base[11], 0.0) // 女 dummy

        val male = LabeledModels.FeatureSchema.build(
            70f, 2f, 3.7f, 50f, 20f, 30f, 45f, 0.5f, -0.4f, 30, "男"
        )!!
        assertEquals(1.0, male[10], 0.0)
        assertEquals(0.0, male[11], 0.0)

        val other = LabeledModels.FeatureSchema.build(
            70f, 2f, 3.7f, 50f, 20f, 30f, 45f, 0.5f, -0.4f, 30, "other"
        )!!
        assertEquals(0.0, other[10], 0.0)
        assertEquals(0.0, other[11], 0.0)

        val withMotion = LabeledModels.FeatureSchema.build(
            70f, 2f, 3.7f, 50f, 20f, 30f, 45f, 0.5f, -0.4f, 30, "male",
            motionIntensity = 0.25f, includeMotion = true
        )!!
        assertEquals(LabeledModels.FeatureSchema.MOTION_DIMENSION, withMotion.size)
        assertEquals(0.25, withMotion[12], 1e-6)

        // 必需字段缺失 / 年龄越界 / 性别未知
        assertNull(LabeledModels.FeatureSchema.build(null, 2f, 3.7f, 50f, 20f, 30f, 45f, 0.5f, -0.4f, 30, "male"))
        assertNull(LabeledModels.FeatureSchema.build(70f, 2f, 3.7f, null, 20f, 30f, 45f, 0.5f, -0.4f, 30, "male"))
        assertNull(LabeledModels.FeatureSchema.build(70f, 2f, 3.7f, 50f, 20f, 30f, 45f, 0.5f, -0.4f, 5, "male"))
        assertNull(LabeledModels.FeatureSchema.build(70f, 2f, 3.7f, 50f, 20f, 30f, 45f, 0.5f, -0.4f, 30, "unknown"))
        // 13 维但未提供运动强度
        assertNull(
            LabeledModels.FeatureSchema.build(
                70f, 2f, 3.7f, 50f, 20f, 30f, 45f, 0.5f, -0.4f, 30, "male",
                motionIntensity = null, includeMotion = true
            )
        )
    }

    @Test
    fun validationMetricsMatchKnownValues() {
        // 完美排序：AUROC = 1、AUPRC = 1
        assertEquals(1.0, ModelValidation.auroc(listOf(0, 0, 1, 1), listOf(0.1, 0.2, 0.8, 0.9))!!, 1e-9)
        assertEquals(1.0, ModelValidation.auprc(listOf(0, 0, 1, 1), listOf(0.1, 0.2, 0.8, 0.9))!!, 1e-9)
        // 完全反向：AUROC = 0
        assertEquals(0.0, ModelValidation.auroc(listOf(0, 0, 1, 1), listOf(0.9, 0.8, 0.2, 0.1))!!, 1e-9)
        // 同分：AUROC = 0.5
        assertEquals(0.5, ModelValidation.auroc(listOf(0, 1, 0, 1), listOf(0.5, 0.5, 0.5, 0.5))!!, 1e-9)
        // 单一类别返回 null
        assertNull(ModelValidation.auroc(listOf(1, 1), listOf(0.2, 0.8)))
        assertNull(ModelValidation.auprc(listOf(0, 0), listOf(0.2, 0.8)))

        // Brier：p = 0.9/0.1 对标签 1/0 → (0.01 + 0.01)/2 = 0.01
        assertEquals(0.01, ModelValidation.brier(listOf(1, 0), listOf(0.9, 0.1))!!, 1e-9)
        assertNull(ModelValidation.brier(listOf(1), listOf(1.2)))

        // 压力报告：0..100 分数换算为概率
        val stressReport = ModelValidation.evaluateStress(listOf(0, 0, 1, 1), listOf(10.0, 20.0, 80.0, 90.0))!!
        assertEquals(4, stressReport.n)
        assertEquals(2, stressReport.positives)
        assertEquals(1.0, stressReport.auROC!!, 1e-9)
        assertEquals(1.0, stressReport.auPRC!!, 1e-9)
        assertEquals(0.025, stressReport.brier!!, 1e-9)
        assertNull(ModelValidation.evaluateStress(listOf(0, 2), listOf(10.0, 90.0)))

        // 回归指标
        val observed = listOf(1.0, 2.0, 3.0, 4.0)
        val predicted = listOf(1.5, 2.0, 2.5, 4.0)
        assertEquals(0.25, ModelValidation.mae(observed, predicted)!!, 1e-9)
        assertEquals(kotlin.math.sqrt(0.125), ModelValidation.rmse(observed, predicted)!!, 1e-9)
        val report = ModelValidation.evaluateScore(observed, predicted)!!
        assertEquals(4, report.n)
        assertTrue(report.pearson!! > 0.9)
        assertNull(ModelValidation.pearson(listOf(1.0, 1.0), listOf(1.0, 2.0)))
        assertNull(ModelValidation.evaluateScore(listOf(1.0), listOf(1.0, 2.0)))
    }

    // ── 5. 标注训练、Platt/线性校准与编解码持久化 ──

    @Test
    fun specModelTrainerRequiresRealLabelsAndFitsBothModels() {
        val samples = ArrayList<LabeledSample>()
        for (i in 0 until 40) {
            val t = i / 39.0
            val row = listOf(
                60.0 + 35.0 * t, 5.0 * t, 4.0 - 0.8 * t, 50.0 - 15.0 * t, 20.0 - 15.0 * t,
                30.0 - 10.0 * t, 45.0 - 8.0 * t, -2.0 + 4.0 * t, -2.0 + 4.0 * t, 25.0,
                if (i % 2 == 0) 1.0 else 0.0, if (i % 2 == 0) 0.0 else 1.0
            )
            samples.add(
                LabeledSample(
                    timestamp = 1_000L + i,
                    features = row,
                    stressLabel = if (t > 0.5) 1 else 0,
                    focusLabel = (80.0 - 55.0 * t).toFloat()
                )
            )
        }
        val result = SpecModelTrainer.train(samples)
        assertNotNull(result.models)
        val models = result.models!!
        assertNotNull(models.stress)
        assertNotNull(models.focus)
        assertEquals(40, result.stressSamples)
        assertEquals(40, result.focusSamples)

        // 样本不足时不得生成模型
        val tooFew = SpecModelTrainer.train(samples.take(5))
        assertNull(tooFew.models)
        assertTrue(tooFew.message.isNotBlank())

        // 编解码往返保持预测结果一致
        val encoded = SpecModelCodec.encode(models)
        val decoded = SpecModelCodec.decode(encoded)
        assertNotNull(decoded)
        val feature = samples.first().features.toDoubleArray()
        assertEquals(
            models.stress!!.predictScore(feature),
            decoded!!.stress!!.predictScore(feature),
            0.01f
        )
        assertEquals(
            models.focus!!.predictScore(feature),
            decoded.focus!!.predictScore(feature),
            0.01f
        )

        // 样本编解码往返
        val sampleEncoded = SpecModelCodec.encodeSamples(samples.take(3))
        val sampleDecoded = SpecModelCodec.decodeSamples(sampleEncoded)
        assertEquals(3, sampleDecoded.size)
        assertEquals(samples[0].stressLabel, sampleDecoded[0].stressLabel)
        assertEquals(samples[0].focusLabel!!, sampleDecoded[0].focusLabel!!, 0.01f)
        assertEquals(samples[0].features.size, sampleDecoded[0].features.size)
    }

    @Test
    fun plattAndLinearCalibrationStayInRange() {
        val x = (0 until 30).map { i ->
            doubleArrayOf(i.toDouble(), (i % 3).toDouble())
        }
        val y = (0 until 30).map { i -> if (i >= 15) 1 else 0 }
        val logistic = LabeledModels.BinaryLogisticModel.fit(x, y, lambda = 0.1)
        val calibrated = logistic.fitPlatt(x, y)
        assertTrue(calibrated.plattSlope.isFinite() && calibrated.plattSlope > 0.0)
        assertTrue(calibrated.plattIntercept.isFinite())
        for (i in 0 until 30) {
            val p = calibrated.predictScore(x[i])
            assertTrue(p in 0f..100f)
        }

        val yScore = (0 until 30).map { i -> 20.0 + 2.0 * i }
        val ridge = LabeledModels.RidgeScoreModel.fit(x, yScore, lambda = 0.5)
        val calibratedRidge = ridge.fitLinearCalibration(x, yScore)
        assertTrue(calibratedRidge.calibrationSlope.isFinite())
        assertTrue(calibratedRidge.calibrationIntercept.isFinite())
        for (i in 0 until 30) {
            val s = calibratedRidge.predictScore(x[i])
            assertTrue(s in 0f..100f)
        }
    }

    private fun restingHr(meanRrMs: Float): Float = 60_000f / meanRrMs
}
