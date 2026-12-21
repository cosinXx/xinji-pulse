package com.focusflow.app.algorithms

import java.util.Arrays
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * 疲劳估算结果（基于 Time-on-Task 效应，独立于瞬时压力与行为专注度）。
 */
data class FatigueResult(
    /** 疲劳分 0..100；数据不足或不可用时为 null，不强行给分 */
    val score: Int?,
    /** 疲劳等级：低 / 中 / 高 / 数据不足 */
    val level: String,
    /** 疲劳趋势：RISING / FALLING / STABLE */
    val trend: MetricTrend,
    /** 置信度 0..1 */
    val confidence: Float,
    /** 判定依据与解释说明 */
    val reasons: List<String>,
    /** 数据是否充分有效 */
    val isValid: Boolean = score != null,
    /** 持续任务时长维度得分（0..100） */
    val timeOnTaskScore: Float? = null,
    /** HRV 变化趋势维度得分（0..100；无有效 HRV 时为 null） */
    val hrvDeclineScore: Float? = null,
    /** 心率趋势维度得分（0..100；无有效心率时为 null） */
    val hrDriftScore: Float? = null,
    /** 有效心率样本数 */
    val sampleCount: Int = 0,
    /** 数据质量 0..1 */
    val dataQuality: Float = 0f,
    /** 评估时间戳 */
    val timestamp: Long = 0L,
    /** 可用性状态：数据不足/未校准等为 UNAVAILABLE，不强行给分 */
    val availability: Availability = if (score != null) Availability.AVAILABLE else Availability.UNAVAILABLE,
    /** 评估窗口时长（毫秒） */
    val windowMs: Long = 0L,
    /** 算法版本（用于报告与历史追溯） */
    val algorithmVersion: String = AlgorithmVersion.VERSION
) {
    companion object {
        fun unavailable(
            reason: String = "数据不足，暂不评估疲劳",
            timestamp: Long = 0L,
            sampleCount: Int = 0,
            dataQuality: Float = 0f,
            windowMs: Long = 0L
        ): FatigueResult = FatigueResult(
            score = null,
            level = "数据不足",
            trend = MetricTrend.STABLE,
            confidence = 0f,
            reasons = listOf(reason),
            isValid = false,
            sampleCount = sampleCount,
            dataQuality = dataQuality,
            timestamp = timestamp,
            availability = Availability.UNAVAILABLE,
            windowMs = windowMs
        )
    }
}

/**
 * 疲劳估算器（基于 Time-on-Task 效应）：
 *  - 综合持续任务时长、HRV（RMSSD）相对早期/基线的变化趋势、以及窗口内心率漂移趋势；
 *  - 严格区分疲劳、压力与注意力：疲劳刻画长时间持续任务导致的认知与生理负荷累积，
 *    不把短时压力升高或行为分心直接等同于疲劳；
 *  - 数据不足（持续时长 < 10 分钟、有效心率样本不足、信号质量过差或断连）时返回
 *    score = null / isValid = false，绝不伪造数据。
 */
class FatigueEstimator {

    /**
     * 无内部状态：时间平滑统一由 AlgorithmEngine 按会话状态管理，
     * 避免同一估算器实例被多次独立调用时产生跨会话状态污染。
     */
    fun reset() = Unit

    fun estimate(
        elapsedTaskMs: Long,
        recentReadings: List<HrReading>,
        baseline: BaselineProfile? = null,
        recentRmssd: Float? = null,
        earlierRmssd: Float? = null,
        earlierAvgHr: Float? = null,
        microBreakMs: Long = 0L,
        signalQuality: SignalQualityResult? = null,
        timestamp: Long = recentReadings.lastOrNull()?.timestamp ?: System.currentTimeMillis(),
        windowMs: Long = 120_000L,
        userProfile: UserProfile? = null
    ): FatigueResult {
        // 1. 持续任务时长门控：Time-on-Task 效应至少需要 10 分钟持续任务
        if (elapsedTaskMs < MIN_TASK_DURATION_MS) {
            return FatigueResult.unavailable(
                reason = "持续任务时长不足 ${MIN_TASK_DURATION_MS / 60_000} 分钟，暂不评估疲劳",
                timestamp = timestamp,
                windowMs = windowMs
            )
        }

        // 2. 生理数据有效性与信号质量门控（无有效生理数据时不伪造疲劳分）
        //    输入通常来自 AlgorithmEngine 的有序有效窗口：已满足条件时不重复 filter/sort
        var alreadyValidSorted = true
        for (i in 0 until recentReadings.size) {
            val r = recentReadings[i]
            if (r.bpm !in 30..220 || r.contactDetected == false) {
                alreadyValidSorted = false
                break
            }
            if (i > 0 && r.timestamp < recentReadings[i - 1].timestamp) {
                alreadyValidSorted = false
                break
            }
        }
        val valid: List<HrReading> = if (alreadyValidSorted) {
            recentReadings
        } else {
            recentReadings
                .filter { it.bpm in 30..220 && it.contactDetected != false }
                .sortedBy { it.timestamp }
        }
        if (valid.size < MIN_HR_SAMPLES) {
            return FatigueResult.unavailable(
                reason = "有效心率采样不足（${valid.size}/$MIN_HR_SAMPLES），暂不评估疲劳",
                timestamp = timestamp,
                sampleCount = valid.size,
                windowMs = windowMs
            )
        }

        val sq = signalQuality ?: SignalQuality.evaluate(
            readings = valid,
            windowMs = windowMs,
            now = timestamp
        )
        val qualityScore = sq.qualityScore.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val tailGapMs = (timestamp - valid[valid.size - 1].timestamp).coerceAtLeast(0L)
        if (qualityScore < MIN_RELIABLE_QUALITY || tailGapMs > STALE_THRESHOLD_MS) {
            return FatigueResult.unavailable(
                reason = "生理信号质量过低或已断连，暂不评估疲劳",
                timestamp = timestamp,
                sampleCount = valid.size,
                dataQuality = qualityScore,
                windowMs = windowMs
            )
        }

        // 3. 维度一：Time-on-Task 持续任务时长得分（0..100）
        val effectiveTaskMs = (elapsedTaskMs - microBreakMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        val effectiveMinutes = effectiveTaskMs / 60_000.0
        // 年龄校正：年长者恢复较慢、同等任务时长疲劳累积略快（时间常数更短）；未填年龄时系数为 1
        val ageLoadFactor = userProfile?.fatigueLoadFactor ?: 1f
        val tauMinutes = (TIME_ON_TASK_TAU_MIN / ageLoadFactor).coerceIn(55.0, 95.0)
        val rawTimeScore = (100.0 * (1.0 - exp(-effectiveMinutes / tauMinutes))).toFloat()
        // 有效微休息（>= 30 秒）提供温和恢复缓冲，最多缓解 8 分
        val breakRelief = if (microBreakMs >= 30_000L) {
            ((microBreakMs / 60_000.0) * 1.5).toFloat().coerceAtMost(MAX_BREAK_RELIEF)
        } else {
            0f
        }
        val timeScore = (rawTimeScore - breakRelief).coerceIn(10f, 100f)

        // 4. 维度二：HRV 变化趋势得分（0..100，仅当参考 RMSSD 与当前 RMSSD 均有效时计算）
        val refRmssd = earlierRmssd?.takeIf { it.isFinite() && it > 0f }
            ?: baseline?.hrvRmssd?.takeIf { it.isFinite() && it > 0f }
        val curRmssd = recentRmssd?.takeIf { it.isFinite() && it > 0f }
        val hasHrvTrend = refRmssd != null && curRmssd != null
        val rmssdDropRatio = if (hasHrvTrend) {
            (refRmssd!! - curRmssd!!) / refRmssd
        } else {
            null
        }
        val hrvScore = rmssdDropRatio?.let { drop ->
            (HRV_BASE_SCORE + drop * HRV_DROP_SLOPE).coerceIn(10f, 100f)
        }

        // 5. 维度三：心率趋势得分（0..100，基于窗口前后半段中位数漂移 + 相对参考心率偏移）
        //    单块 FloatArray 原地排序分别求全窗 / 前半 / 后半中位数，避免多次装箱列表排序
        val count = valid.size
        val scratch = FloatArray(count)
        for (i in 0 until count) scratch[i] = valid[i].bpm.toFloat()
        Arrays.sort(scratch)
        val windowHrMedian = medianSorted(scratch, count)
        val half = (count / 2).coerceAtLeast(1)
        for (i in 0 until half) scratch[i] = valid[i].bpm.toFloat()
        Arrays.sort(scratch, 0, half)
        val firstHalfMed = medianSorted(scratch, half)
        val secondStart = half.coerceAtMost(count - 1)
        val secondCount = count - secondStart
        for (i in 0 until secondCount) scratch[i] = valid[secondStart + i].bpm.toFloat()
        Arrays.sort(scratch, 0, secondCount)
        val secondHalfMed = medianSorted(scratch, secondCount)
        val hrDrift = secondHalfMed - firstHalfMed

        val refHr = earlierAvgHr?.takeIf { it.isFinite() && it > 0f }
            ?: baseline?.restingHr?.takeIf { it.isFinite() && it > 0f }
        val hrOffset = if (refHr != null) windowHrMedian - refHr else 0f
        val hrScore = (
            HR_TREND_BASE_SCORE +
                hrDrift.coerceIn(-15f, 25f) * HR_DRIFT_WEIGHT +
                hrOffset.coerceIn(-10f, 30f) * HR_OFFSET_WEIGHT
            ).coerceIn(10f, 100f)

        // 6. 多模态加权融合（与压力、专注度解耦）
        val rawScore = if (hrvScore != null) {
            WEIGHT_TIME_FULL * timeScore + WEIGHT_HRV_FULL * hrvScore + WEIGHT_HR_FULL * hrScore
        } else {
            WEIGHT_TIME_NO_HRV * timeScore + WEIGHT_HR_NO_HRV * hrScore
        }

        // 7. 原始分取整（无内部平滑，避免跨会话状态污染；引擎按会话统一平滑）
        val finalScore = rawScore.roundToInt().coerceIn(0, 100)

        // 8. 趋势判定（基于窗口内 HRV 变化与心率漂移的独立证据）
        val trend = computeTrend(rmssdDropRatio, hrDrift)

        // 9. 置信度（结合任务时长充分度、信号质量与 HRV 可用性）
        val durationFactor = (elapsedTaskMs.toFloat() / 3_600_000f).coerceIn(0.35f, 1f)
        val confidence = if (hasHrvTrend) {
            (0.35f + 0.35f * qualityScore + 0.30f * durationFactor).coerceIn(0f, 0.95f)
        } else {
            (0.25f + 0.25f * qualityScore + 0.20f * durationFactor).coerceIn(0f, NO_HRV_CONFIDENCE_CAP)
        }

        // 10. 解释依据
        val reasons = ArrayList<String>()
        val elapsedMin = elapsedTaskMs / 60_000L
        reasons.add("持续任务 ${elapsedMin} 分钟（Time-on-Task 累积负荷）")
        if (userProfile?.validAge != null && ageLoadFactor != 1f) {
            reasons.add("已按年龄 ${userProfile.validAge} 岁校正疲劳累积速度（×$ageLoadFactor）")
        }
        if (rmssdDropRatio != null) {
            val pct = (rmssdDropRatio * 100f).roundToInt()
            val desc = if (pct >= 0) "较参考下降 $pct%" else "较参考回升 ${-pct}%"
            reasons.add("HRV（RMSSD）$desc")
        } else {
            reasons.add("无有效 HRV 趋势，仅基于任务时长与心率趋势估算")
        }
        val driftRounded = (hrDrift * 10f).roundToInt() / 10f
        val driftDesc = when {
            driftRounded >= 1.5f -> "窗口心率上漂 +${driftRounded} BPM"
            driftRounded <= -1.5f -> "窗口心率回落 ${driftRounded} BPM"
            else -> "窗口心率基本平稳"
        }
        reasons.add(driftDesc)
        reasons.add("疲劳反映持续任务累积负荷，独立于瞬时压力与行为专注度")

        return FatigueResult(
            score = finalScore,
            level = levelOf(finalScore),
            trend = trend,
            confidence = confidence,
            reasons = reasons,
            isValid = true,
            timeOnTaskScore = timeScore,
            hrvDeclineScore = hrvScore,
            hrDriftScore = hrScore,
            sampleCount = valid.size,
            dataQuality = qualityScore,
            timestamp = timestamp,
            availability = Availability.AVAILABLE,
            windowMs = windowMs
        )
    }

    private fun computeTrend(
        rmssdDropRatio: Float?,
        hrDrift: Float
    ): MetricTrend {
        val hrvRising = rmssdDropRatio != null && rmssdDropRatio >= 0.10f
        val hrvFalling = rmssdDropRatio != null && rmssdDropRatio <= -0.10f
        return when {
            hrvRising || hrDrift >= 3.0f -> MetricTrend.RISING
            hrvFalling || hrDrift <= -3.0f -> MetricTrend.FALLING
            else -> MetricTrend.STABLE
        }
    }

    private fun medianSorted(sorted: FloatArray, count: Int): Float {
        if (count <= 0) return 0f
        val mid = count / 2
        return if (count % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2f
        }
    }

    companion object {
        /** 无 HRV 趋势时疲劳估算置信度上限 */
        const val NO_HRV_CONFIDENCE_CAP = 0.65f

        /** Time-on-Task 最小评估时长：10 分钟 */
        const val MIN_TASK_DURATION_MS = 10 * 60_000L

        private const val MIN_HR_SAMPLES = 10
        private const val MIN_RELIABLE_QUALITY = 0.25f
        private const val STALE_THRESHOLD_MS = 30_000L
        private const val TIME_ON_TASK_TAU_MIN = 75.0
        private const val MAX_BREAK_RELIEF = 8f
        private const val HRV_BASE_SCORE = 25f
        private const val HRV_DROP_SLOPE = 120f
        private const val HR_TREND_BASE_SCORE = 25f
        private const val HR_DRIFT_WEIGHT = 2.2f
        private const val HR_OFFSET_WEIGHT = 1.1f
        private const val WEIGHT_TIME_FULL = 0.45f
        private const val WEIGHT_HRV_FULL = 0.35f
        private const val WEIGHT_HR_FULL = 0.20f
        private const val WEIGHT_TIME_NO_HRV = 0.65f
        private const val WEIGHT_HR_NO_HRV = 0.35f

        /** 疲劳等级划分：低（<35）/ 中（35..64）/ 高（≥65） */
        fun levelOf(score: Int): String = when {
            score < 35 -> "低"
            score < 65 -> "中"
            else -> "高"
        }
    }
}
