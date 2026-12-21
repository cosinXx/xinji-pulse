package com.focusflow.app.algorithms

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * 压力估算器（Robust Z-score + EWMA 时间平滑）：
 *  - 仅使用生理数据（心率 / HRV / 基线），不混入手机行为信号；
 *  - 使用窗口中位数与 MAD（Median Absolute Deviation）计算稳健 Z-score，抗单点异常与运动伪迹；
 *  - 静息态（z = 0）通过平滑 Logistic 曲线对齐在 ~25 分，且输出压力值严格 > 0（1..100）；
 *  - 内置时间归一化 EWMA 平滑，输出趋势（上升 / 下降 / 平稳）、数据质量与有效样本数；
 *  - 无 HRV 时自动降级为仅心率模式，并严格限制置信度上限（NO_HRV_CONFIDENCE_CAP）。
 */
class StressEstimator {

    /** 重置状态（会话重置、断连、数据陈旧或状态切换时调用；当前估算无内部平滑状态） */
    fun reset() {
    }

    fun estimate(
        recent: List<HrReading>,
        baseline: BaselineProfile?,
        recentRmssd: Float? = null,
        recentSdnn: Float? = null,
        hrvQuality: Float = 1f,
        calibrationDone: Boolean = true,
        bias: Float = 0f,
        timestamp: Long = System.currentTimeMillis(),
        windowMs: Long = 120_000L,
        dataQuality: Float = 1f,
        userProfile: UserProfile? = null
    ): StressResult {
        val valid = recent.filter { it.bpm in 30..220 && it.contactDetected != false }
        val signalQuality = SignalQuality.evaluate(
            readings = recent,
            windowMs = windowMs,
            now = timestamp
        )
        val effectiveQuality = minOf(dataQuality, signalQuality.qualityScore).coerceIn(0f, 1f)

        if (valid.size < MIN_SAMPLES) {
            return unavailable(
                reason = "有效心率采样不足（${valid.size}/$MIN_SAMPLES），暂不输出压力估算",
                availability = Availability.UNAVAILABLE,
                sampleCount = valid.size,
                windowMs = windowMs,
                timestamp = timestamp,
                dataQuality = effectiveQuality
            )
        }
        if (!calibrationDone) {
            return unavailable(
                reason = "正在校准个人基线，暂不输出压力估算",
                availability = Availability.CALIBRATING,
                sampleCount = valid.size,
                windowMs = windowMs,
                timestamp = timestamp,
                dataQuality = effectiveQuality
            )
        }
        if (baseline == null) {
            return unavailable(
                reason = "尚未建立个人基线，暂不输出压力估算",
                availability = Availability.UNAVAILABLE,
                sampleCount = valid.size,
                windowMs = windowMs,
                timestamp = timestamp,
                dataQuality = effectiveQuality
            )
        }

        val restingHr = baseline.restingHr?.takeIf { it > 0f }
        if (restingHr == null) {
            return unavailable(
                reason = "个人基线缺少静息心率，暂不输出压力估算",
                availability = Availability.UNAVAILABLE,
                sampleCount = valid.size,
                windowMs = windowMs,
                timestamp = timestamp,
                dataQuality = effectiveQuality
            )
        }

        val bpms = valid.map { it.bpm.toFloat() }
        val windowHrMedian = median(bpms)
        val windowHrMad = mad(bpms, windowHrMedian)

        // 1. 心率偏移（Robust Z-score：中位数 + MAD）
        val hrScale = maxOf(
            ROBUST_SCALE_FACTOR * windowHrMad,
            baseline.hrMad?.let { ROBUST_SCALE_FACTOR * it } ?: 0f,
            MIN_HR_SCALE
        )
        // 年龄校正：同样 +8 BPM 对心率储备更小（年龄更大）的人代表更高的相对负荷。
        // 用 Tanaka 估算最大心率计算心率储备，以 120 BPM 储备为参考做温和缩放（0.85..1.25）；
        // 未填写年龄时系数恒为 1，不改变既有契约。
        val estimatedMaxHr = userProfile?.estimatedMaxHr
        val hrReserve = estimatedMaxHr?.let { it - restingHr }?.takeIf { it > 20f }
        val reserveScale = hrReserve?.let { (RESERVE_REFERENCE_BPM / it).coerceIn(0.85f, 1.25f) } ?: 1f
        val zHr = (((windowHrMedian - restingHr) * reserveScale) / hrScale)
            .coerceIn(-MAX_Z_SCORE, MAX_Z_SCORE)
        val hrDeltaPct = (windowHrMedian - restingHr) / restingHr * 100f
        val hrScore = mapRobustZToScore(zHr)

        // 2. HRV 抑制（RMSSD Robust Z-score，仅当基线与当前值均有效且质量达标时启用）
        val baseRmssd = baseline.hrvRmssd?.takeIf { it > 0f }
        val curRmssd = recentRmssd?.takeIf { it > 0f }
        val hasHrv = baseRmssd != null && curRmssd != null && hrvQuality >= MIN_HRV_QUALITY

        val hrvDropPct = if (baseRmssd != null && curRmssd != null && hasHrv) {
            (baseRmssd - curRmssd) / baseRmssd * 100f
        } else {
            null
        }
        val zHrv = if (baseRmssd != null && curRmssd != null && hasHrv) {
            val hrvScale = maxOf(
                baseline.hrvMad?.let { ROBUST_SCALE_FACTOR * it } ?: 0f,
                baseRmssd * 0.15f,
                MIN_HRV_SCALE
            )
            ((baseRmssd - curRmssd) / hrvScale).coerceIn(-MAX_Z_SCORE, MAX_Z_SCORE)
        } else {
            null
        }
        val hrvScore = zHrv?.let { mapRobustZToScore(it) }

        // 3. SDNN 抑制（Robust Z-score，可选）
        val baseSdnn = baseline.sdnn?.takeIf { it > 0f }
        val curSdnn = recentSdnn?.takeIf { it > 0f }
        val hasSdnn = baseSdnn != null && curSdnn != null && hrvQuality >= MIN_HRV_QUALITY

        val sdnnDropPct = if (baseSdnn != null && curSdnn != null && hasSdnn) {
            (baseSdnn - curSdnn) / baseSdnn * 100f
        } else {
            null
        }
        val zSdnn = if (baseSdnn != null && curSdnn != null && hasSdnn) {
            val sdnnScale = maxOf(
                baseline.hrvMad?.let { ROBUST_SCALE_FACTOR * it } ?: 0f,
                baseSdnn * 0.15f,
                MIN_HRV_SCALE
            )
            ((baseSdnn - curSdnn) / sdnnScale).coerceIn(-MAX_Z_SCORE, MAX_Z_SCORE)
        } else {
            null
        }
        val sdnnScore = zSdnn?.let { mapRobustZToScore(it) }

        // 4. 波动稳定度（基于窗口心率 MAD，波动越大稳定性越低）
        val stabilityScore = (100f - windowHrMad * 1.8f).coerceIn(15f, 100f)

        // 5. 按可用维度加权融合（保持既有分项权重契约）
        val components = ArrayList<MetricComponent>()
        val rawScore = when {
            hasHrv && hasSdnn -> {
                components.add(MetricComponent("心率偏移", hrScore, 0.35f))
                components.add(MetricComponent("HRV 抑制", hrvScore!!, 0.35f))
                components.add(MetricComponent("SDNN 抑制", sdnnScore!!, 0.20f))
                components.add(MetricComponent("波动稳定", stabilityScore, 0.10f))
                0.35f * hrScore + 0.35f * hrvScore + 0.20f * sdnnScore + 0.10f * stabilityScore
            }
            hasHrv -> {
                components.add(MetricComponent("心率偏移", hrScore, 0.45f))
                components.add(MetricComponent("HRV 抑制", hrvScore!!, 0.45f))
                components.add(MetricComponent("波动稳定", stabilityScore, 0.10f))
                0.45f * hrScore + 0.45f * hrvScore + 0.10f * stabilityScore
            }
            else -> {
                components.add(MetricComponent("心率偏移", hrScore, 0.86f))
                components.add(MetricComponent("波动稳定", stabilityScore, 0.14f))
                0.86f * hrScore + 0.14f * stabilityScore
            }
        }

        // 6. 叠加外部校准偏置，并确保压力值严格 > 0（1..100）；时间平滑由 AlgorithmEngine 统一负责
        val finalScore = (rawScore + bias).roundToInt().coerceIn(MIN_STRESS_SCORE, 100)

        // 7. 趋势判定（无状态：看窗口内前后半段中位数变化）
        val trend = computeTrend(null, rawScore, bpms)

        // 8. 置信度（无 HRV 时严格封顶）
        val profileBonus = if (userProfile?.isProvided == true) 0.02f else 0f
        val confidence = if (hasHrv) {
            (0.55f + 0.30f * hrvQuality + 0.15f * effectiveQuality + profileBonus).coerceIn(0f, 0.95f)
        } else if (baseline.isProvisional) {
            (0.30f + 0.20f * effectiveQuality + profileBonus).coerceIn(0f, 0.45f)
        } else {
            (0.35f + 0.25f * effectiveQuality + profileBonus).coerceIn(0f, NO_HRV_CONFIDENCE_CAP)
        }

        // 9. 解释文案
        val reasonParts = ArrayList<String>()
        reasonParts.add("心率较基线${formatSignedPct(hrDeltaPct)}（z=${formatZ(zHr)}）")
        if (estimatedMaxHr != null && hrReserve != null) {
            val reservePct = ((windowHrMedian - restingHr) / hrReserve * 100f).roundToInt()
            reasonParts.add(
                "心率储备 $reservePct%（按年龄估算最大心率 ${estimatedMaxHr.roundToInt()} BPM）"
            )
        }
        if (userProfile?.restingHrPrior != null) {
            reasonParts.add("已结合性别先验（${userProfile.genderLabel}）")
        }
        if (hasHrv && hrvDropPct != null && zHrv != null) {
            reasonParts.add("RMSSD ${formatSignedPct(-hrvDropPct)}（z=${formatZ(zHrv)}）")
        }
        if (hasSdnn && sdnnDropPct != null && zSdnn != null) {
            reasonParts.add("SDNN ${formatSignedPct(-sdnnDropPct)}（z=${formatZ(zSdnn)}）")
        }
        if (windowHrMad >= HIGH_HR_MAD_THRESHOLD) {
            reasonParts.add("心率波动偏大")
        }
        if (!hasHrv) {
            reasonParts.add("仅基于心率变化，仅供参考")
        }

        return StressResult(
            score = finalScore,
            confidence = confidence,
            level = levelOf(finalScore),
            reason = reasonParts.joinToString("；"),
            sufficient = true,
            trend = trend,
            components = components,
            availability = Availability.AVAILABLE,
            sampleCount = valid.size,
            windowMs = windowMs,
            timestamp = timestamp,
            dataQuality = effectiveQuality
        )
    }

    private fun computeTrend(prevEwma: Float?, currentEwma: Float, bpms: List<Float>): MetricTrend {
        if (prevEwma != null) {
            val delta = currentEwma - prevEwma
            return when {
                delta >= TREND_DELTA_THRESHOLD -> MetricTrend.RISING
                delta <= -TREND_DELTA_THRESHOLD -> MetricTrend.FALLING
                else -> MetricTrend.STABLE
            }
        }
        if (bpms.size >= 6) {
            val half = bpms.size / 2
            val firstMed = median(bpms.subList(0, half))
            val secondMed = median(bpms.subList(half, bpms.size))
            val diff = secondMed - firstMed
            return when {
                diff >= WINDOW_TREND_HR_THRESHOLD -> MetricTrend.RISING
                diff <= -WINDOW_TREND_HR_THRESHOLD -> MetricTrend.FALLING
                else -> MetricTrend.STABLE
            }
        }
        return MetricTrend.STABLE
    }

    private fun unavailable(
        reason: String,
        availability: Availability,
        sampleCount: Int,
        windowMs: Long,
        timestamp: Long,
        dataQuality: Float
    ): StressResult = StressResult(
        score = null,
        confidence = 0f,
        level = "",
        reason = reason,
        sufficient = false,
        trend = MetricTrend.STABLE,
        components = emptyList(),
        availability = availability,
        sampleCount = sampleCount,
        windowMs = windowMs,
        timestamp = timestamp,
        dataQuality = dataQuality
    )

    private fun median(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2f
        }
    }

    private fun mad(values: List<Float>, med: Float): Float {
        if (values.isEmpty()) return 0f
        val deviations = values.map { abs(it - med) }
        return median(deviations)
    }

    private fun formatSignedPct(pct: Float): String {
        val rounded = pct.roundToInt()
        return if (rounded >= 0) "+$rounded%" else "$rounded%"
    }

    private fun formatZ(z: Float): String {
        val rounded = (z * 10f).roundToInt() / 10f
        return if (rounded >= 0f) "+$rounded" else "$rounded"
    }

    companion object {
        /** 无 HRV 时压力估算置信度上限 */
        const val NO_HRV_CONFIDENCE_CAP = 0.55f

        private const val MIN_SAMPLES = 10
        private const val MIN_HRV_QUALITY = 0.5f
        private const val ROBUST_SCALE_FACTOR = 1.4826f
        private const val MIN_HR_SCALE = 4.0f
        private const val MIN_HRV_SCALE = 5.0f
        private const val MAX_Z_SCORE = 5.0f
        private const val MIN_STRESS_SCORE = 1
        private const val MIN_STRESS_SCORE_FLOAT = 1f
        private const val HIGH_HR_MAD_THRESHOLD = 12f
        private const val EWMA_TAU_MS = 3_000.0
        private const val EWMA_RESET_GAP_MS = 60_000L
        private const val TREND_DELTA_THRESHOLD = 2.0f
        private const val WINDOW_TREND_HR_THRESHOLD = 3.0f

        /** Logistic 映射参数：使静息态 z = 0 精确对齐在 25.0 分 */
        private const val LOGISTIC_K = 0.65
        private val LOGISTIC_Z0 = ln(3.0) / LOGISTIC_K

        /** 将稳健 Z-score 映射到 (0, 100] 压力分，静息态 z = 0 对齐在 ~25 分 */
        private fun mapRobustZToScore(z: Float): Float {
            val clamped = z.coerceIn(-MAX_Z_SCORE, MAX_Z_SCORE).toDouble()
            val score = 100.0 / (1.0 + exp(-LOGISTIC_K * (clamped - LOGISTIC_Z0)))
            return score.toFloat().coerceIn(MIN_STRESS_SCORE_FLOAT, 100f)
        }

        /** 参考心率储备（BPM）：用于按年龄估算的最大心率做温和的负荷缩放 */
        private const val RESERVE_REFERENCE_BPM = 120f

        /** 压力等级划分（低 / 中 / 高，算法契约） */
        fun levelOf(score: Int): String = when {
            score < 31 -> "低"
            score < 60 -> "中"
            else -> "高"
        }

        /**
         * 压力细分级（很低 / 偏低 / 适中 / 偏高 / 高），用于界面展示更细的连续反馈；
         * 与 levelOf 的三档边界对齐（<31 低、<60 中、≥60 高）。
         */
        fun fineLevelOf(score: Int): String = when {
            score < 18 -> "很低"
            score < 31 -> "偏低"
            score < 45 -> "适中"
            score < 60 -> "偏高"
            else -> "高"
        }
    }
}
