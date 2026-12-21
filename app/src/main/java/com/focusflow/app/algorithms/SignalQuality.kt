package com.focusflow.app.algorithms

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 信号质量评估结果。
 *
 * @param qualityScore 综合信号质量评分（0..1）
 * @param isReliable 当前数据是否达到可靠分析门槛
 * @param reasons 质量异常或降级原因列表（无异常时为空）
 * @param missingCount 检测到的数据缺失间隔次数
 * @param maxGapMs 最大相邻采样间隔（毫秒）
 * @param abnormalRrRatio 异常 RR 间期（超范围或突变 > 20%）占比（0..1）
 * @param motionInterferenceDetected 是否检测到疑似运动干扰
 * @param continuityScore 数据连续性评分（0..1）
 * @param validSampleCount 有效心率样本数
 * @param validRrCount 有效 RR 间期数量
 */
data class SignalQualityResult(
    val qualityScore: Float,
    val isReliable: Boolean,
    val reasons: List<String>,
    val missingCount: Int = 0,
    val maxGapMs: Long = 0L,
    val abnormalRrRatio: Float = 0f,
    val motionInterferenceDetected: Boolean = false,
    val continuityScore: Float = 0f,
    val validSampleCount: Int = 0,
    val validRrCount: Int = 0
)

/**
 * 生理信号质量评估模块：
 * 1. 缺失检测：识别采样间隔超过阈值或窗口首尾长时间无数据；
 * 2. 异常间期检测：识别超出生理范围（300..2000ms）或相邻突变 > 20% 的 RR 间期；
 * 3. 运动干扰检测：结合心率突变与高频波动（逐次差分 RMSSD / 二阶差分抖动）识别运动伪迹；
 * 4. 数据连续性评估：综合采样密度、时间跨度覆盖与缺失惩罚评估连续性。
 */
object SignalQuality {

    /** 默认分析窗口（3 分钟） */
    const val DEFAULT_WINDOW_MS = 180_000L

    /** 默认预期采样间隔（BLE 心率常见 1Hz） */
    const val DEFAULT_EXPECTED_INTERVAL_MS = 1_000L

    /** 默认缺失判定阈值（相邻采样间隔 > 5 秒视为缺失） */
    const val DEFAULT_MISSING_GAP_THRESHOLD_MS = 5_000L

    /** RR 间期相邻突变阈值（相对变化 > 20% 视为异常） */
    const val DEFAULT_RR_JUMP_THRESHOLD = 0.20f

    /** RR 间期有效生理范围（毫秒，对应 30..200 BPM） */
    const val MIN_VALID_RR_MS = 300f
    const val MAX_VALID_RR_MS = 2_000f

    /** 可靠信号最低综合质量分 */
    const val RELIABLE_SCORE_THRESHOLD = 0.60f

    /** 可靠信号最低有效心率样本数 */
    const val MIN_RELIABLE_SAMPLES = 10

    /**
     * 基于心率读数序列评估信号质量。
     *
     * @param readings 按时间升序或无序的心率读数列表（内部会按时间戳排序）
     * @param windowMs 评估窗口时长（毫秒）
     * @param now 当前参考时间戳（毫秒），默认取最后一条读数时间
     * @param expectedIntervalMs 预期采样间隔（毫秒）
     * @param missingGapThresholdMs 缺失判定阈值（毫秒）
     */
    fun evaluate(
        readings: List<HrReading>,
        windowMs: Long = DEFAULT_WINDOW_MS,
        now: Long = readings.lastOrNull()?.timestamp ?: 0L,
        expectedIntervalMs: Long = DEFAULT_EXPECTED_INTERVAL_MS,
        missingGapThresholdMs: Long = DEFAULT_MISSING_GAP_THRESHOLD_MS
    ): SignalQualityResult {
        if (readings.isEmpty()) {
            return SignalQualityResult(
                qualityScore = 0f,
                isReliable = false,
                reasons = listOf("无心率数据")
            )
        }

        // 输入通常已按时间升序（AlgorithmEngine 滑动窗口）；仅在乱序时才排序，避免每 2 秒重复排序与拷贝
        var sortedInput = true
        for (i in 1 until readings.size) {
            if (readings[i].timestamp < readings[i - 1].timestamp) {
                sortedInput = false
                break
            }
        }
        val ordered: List<HrReading> = if (sortedInput) readings else readings.sortedBy { it.timestamp }
        val totalSize = ordered.size
        val effectiveWindowMs = windowMs.coerceAtLeast(expectedIntervalMs)
        val windowStart = if (now > 0L) now - effectiveWindowMs else ordered[0].timestamp
        val upperBound = if (now > 0L) now + 5_000L else Long.MAX_VALUE
        var from = 0
        while (from < totalSize && ordered[from].timestamp < windowStart) from++
        var to = from
        while (to < totalSize && ordered[to].timestamp <= upperBound) to++
        if (to <= from) {
            // 窗口内无读数时与原实现一致：回退到全部读数
            from = 0
            to = totalSize
        }
        val sampleCount = to - from

        val reasons = ArrayList<String>()

        // 1. 缺失检测（数据间隔 > 阈值）
        var missingCount = 0
        var maxGapMs = 0L
        var totalMissingMs = 0L

        for (i in from + 1 until to) {
            val gap = (ordered[i].timestamp - ordered[i - 1].timestamp).coerceAtLeast(0L)
            if (gap > maxGapMs) maxGapMs = gap
            if (gap > missingGapThresholdMs) {
                missingCount++
                totalMissingMs += (gap - expectedIntervalMs).coerceAtLeast(0L)
            }
        }

        // 检查窗口尾部数据陈旧（断连/停止上报）
        val trailingGapMs = if (now > 0L) (now - ordered[to - 1].timestamp).coerceAtLeast(0L) else 0L
        if (trailingGapMs > maxGapMs) maxGapMs = trailingGapMs
        if (trailingGapMs > missingGapThresholdMs) {
            missingCount++
            totalMissingMs += (trailingGapMs - expectedIntervalMs).coerceAtLeast(0L)
            reasons.add("最新数据已延迟 ${trailingGapMs / 1000.0}s")
        }

        if (missingCount > 0 && trailingGapMs <= missingGapThresholdMs) {
            reasons.add("存在数据缺失（最大间隔 ${maxGapMs / 1000.0}s）")
        }

        // 2. 有效心率、接触状态与运动干扰候选统计（单遍流式，不构造 filter/map 中间集合）
        var validCount = 0
        var contactBadCount = 0
        var pairCount = 0
        var jumpCount = 0
        var maxSingleJump = 0
        var diffSqSum = 0.0
        var diffCount = 0
        var spikeCount = 0
        var tripleCount = 0
        var hasPrev = false
        var hasPrev2 = false
        var prevTs = 0L
        var prevBpm = 0
        var prev2Ts = 0L
        var prev2Bpm = 0
        for (i in from until to) {
            val sample = ordered[i]
            if (sample.contactDetected == false) contactBadCount++
            val bpm = sample.bpm
            if (bpm !in 30..220) continue
            validCount++
            val ts = sample.timestamp
            if (hasPrev) {
                val dt = ts - prevTs
                if (dt > 0L && dt <= DEFAULT_MISSING_GAP_THRESHOLD_MS) {
                    val diff = abs(bpm - prevBpm)
                    pairCount++
                    diffSqSum += diff.toDouble() * diff.toDouble()
                    diffCount++
                    if (diff > maxSingleJump) maxSingleJump = diff
                    if (diff >= 15) jumpCount++
                }
            }
            if (hasPrev && hasPrev2) {
                val dt1 = prevTs - prev2Ts
                val dt2 = ts - prevTs
                if (dt1 > 0L && dt2 > 0L &&
                    dt1 <= DEFAULT_MISSING_GAP_THRESHOLD_MS && dt2 <= DEFAULT_MISSING_GAP_THRESHOLD_MS
                ) {
                    tripleCount++
                    val secondDiff = abs(bpm - 2 * prevBpm + prev2Bpm)
                    if (secondDiff >= 18) spikeCount++
                }
            }
            prev2Ts = prevTs
            prev2Bpm = prevBpm
            hasPrev2 = hasPrev
            prevTs = ts
            prevBpm = bpm
            hasPrev = true
        }
        val contactBadRatio = contactBadCount.toFloat() / sampleCount.coerceAtLeast(1)
        if (contactBadRatio > 0.20f) {
            reasons.add("设备佩戴接触异常")
        }

        // 3. 异常间期检测（RR 间期超范围或相邻突变 > 20%，跨 BLE 断层不误判）——流式单遍
        var totalRr = 0
        var abnormalRr = 0
        var validRr = 0
        var discontinuityCount = 0
        var rrSum = 0.0
        var rrDiffSqSum = 0.0
        var prevRr = 0f
        var hasPrevRr = false
        for (i in from until to) {
            val sample = ordered[i]
            if (sample.rrDiscontinuityBefore) {
                discontinuityCount++
                continue
            }
            val rrList = sample.rrIntervalsMs
            for (j in rrList.indices) {
                val rr = rrList[j]
                totalRr++
                if (!rr.isFinite() || rr < MIN_VALID_RR_MS || rr > MAX_VALID_RR_MS) {
                    abnormalRr++
                    continue
                }
                if (hasPrevRr && prevRr > 0f) {
                    val relChange = abs(rr - prevRr) / prevRr
                    if (relChange > DEFAULT_RR_JUMP_THRESHOLD) {
                        abnormalRr++
                        continue
                    }
                    val d = (rr - prevRr).toDouble()
                    rrDiffSqSum += d * d
                }
                rrSum += rr
                validRr++
                prevRr = rr
                hasPrevRr = true
            }
        }
        if (discontinuityCount > 0) {
            reasons.add("检测到 BLE 数据断层（$discontinuityCount 次）")
        }
        val abnormalRrRatio = if (totalRr > 0) {
            (abnormalRr.toFloat() / totalRr).coerceIn(0f, 1f)
        } else {
            0f
        }
        val relativeRmssd = if (validRr >= 2) {
            val mean = (rrSum / validRr).toFloat()
            val rmssd = sqrt(rrDiffSqSum / (validRr - 1)).toFloat()
            if (mean > 0f) rmssd / mean else 0f
        } else {
            0f
        }
        if (totalRr > 0) {
            if (abnormalRrRatio > 0.15f) {
                reasons.add("RR 间期异常突变占比过高（${(abnormalRrRatio * 100).toInt()}%）")
            } else if (abnormalRrRatio > 0.05f) {
                reasons.add("存在少量 RR 间期突变")
            }
        }

        // 4. 运动干扰判定（与原 detectMotionInterference 等价）
        val motionDetected: Boolean
        val hrDiffRmssd: Float
        if (validCount < 3) {
            motionDetected = false
            hrDiffRmssd = 0f
        } else {
            hrDiffRmssd = if (diffCount > 0) sqrt(diffSqSum / diffCount).toFloat() else 0f
            val jumpRatio = if (pairCount > 0) jumpCount.toFloat() / pairCount else 0f
            val spikeRatio = if (tripleCount > 0) spikeCount.toFloat() / tripleCount else 0f
            val hasHrJump = jumpRatio >= 0.15f || maxSingleJump >= 20 || spikeRatio >= 0.12f
            val hasHighFreqFluctuation = hrDiffRmssd >= 8.0f ||
                (validRr >= 10 && relativeRmssd > 0.15f)
            motionDetected = (hasHrJump && hasHighFreqFluctuation) ||
                hrDiffRmssd >= 12.0f ||
                jumpRatio >= 0.30f ||
                (spikeRatio >= 0.20f && hrDiffRmssd >= 6.0f)
        }
        if (motionDetected) {
            reasons.add("检测到疑似运动干扰（心率突变或高频波动）")
        }

        // 5. 数据连续性评估
        val expectedCount = (effectiveWindowMs / expectedIntervalMs).toInt().coerceAtLeast(1)
        val density = (validCount.toFloat() / expectedCount).coerceIn(0f, 1f)
        val spanMs = if (sampleCount >= 2) {
            (ordered[to - 1].timestamp - ordered[from].timestamp).coerceAtLeast(0L)
        } else {
            0L
        }
        val spanCoverage = (spanMs.toFloat() / effectiveWindowMs).coerceIn(0f, 1f)
        val missingRatio = (totalMissingMs.toFloat() / effectiveWindowMs).coerceIn(0f, 1f)
        val gapPenalty = (missingCount * 0.12f + missingRatio * 0.6f + discontinuityCount * 0.06f).coerceAtMost(0.75f)
        val continuityScore = if (validCount <= 1) {
            0.10f
        } else {
            (0.50f * density + 0.50f * spanCoverage - gapPenalty).coerceIn(0f, 1f)
        }

        if (validCount < MIN_RELIABLE_SAMPLES) {
            reasons.add("有效样本数不足（$validCount 条）")
        } else if (continuityScore < 0.60f) {
            reasons.add("数据连续性较差")
        }

        // 6. 综合质量评分（0..1）
        val contactAndRangeScore = (
            (validCount.toFloat() / sampleCount.coerceAtLeast(1)) * 0.6f +
                (1f - contactBadRatio) * 0.4f
            ).coerceIn(0f, 1f)

        val rrCleanScore = if (totalRr > 0) {
            (1f - abnormalRrRatio).coerceIn(0f, 1f)
        } else {
            1f
        }

        val motionCleanScore = when {
            motionDetected -> 0.25f
            else -> (1f - (hrDiffRmssd / 16f).coerceIn(0f, 0.45f)).coerceIn(0f, 1f)
        }

        var qualityScore = if (totalRr > 0) {
            0.35f * continuityScore +
                0.20f * contactAndRangeScore +
                0.20f * rrCleanScore +
                0.25f * motionCleanScore
        } else {
            // 无 RR 数据时将 RR 权重按比例重分配给连续性与运动稳定性
            0.45f * continuityScore +
                0.20f * contactAndRangeScore +
                0.35f * motionCleanScore
        }

        // 严重异常硬上限，避免单一维度掩盖严重问题
        if (validCount < 5) qualityScore = min(qualityScore, 0.30f)
        if (contactBadRatio > 0.30f) qualityScore = min(qualityScore, 0.40f)
        if (motionDetected) qualityScore = min(qualityScore, 0.55f)
        if (totalRr > 0 && abnormalRrRatio > 0.25f) qualityScore = min(qualityScore, 0.50f)
        if (maxGapMs > 30_000L) qualityScore = min(qualityScore, 0.50f)

        qualityScore = qualityScore.coerceIn(0f, 1f)

        val isReliable = qualityScore >= RELIABLE_SCORE_THRESHOLD &&
            validCount >= MIN_RELIABLE_SAMPLES &&
            !motionDetected &&
            abnormalRrRatio <= 0.20f &&
            contactBadRatio <= 0.20f &&
            maxGapMs <= 30_000L

        return SignalQualityResult(
            qualityScore = qualityScore,
            isReliable = isReliable,
            reasons = reasons,
            missingCount = missingCount,
            maxGapMs = maxGapMs,
            abnormalRrRatio = abnormalRrRatio,
            motionInterferenceDetected = motionDetected,
            continuityScore = continuityScore,
            validSampleCount = validCount,
            validRrCount = validRr
        )
    }

    /**
     * 直接基于 RR 间期序列（毫秒）及可选时间戳序列评估信号质量。
     *
     * @param rrIntervalsMs RR 间期列表（毫秒）
     * @param timestampsMs 可选采样时间戳列表（毫秒，与 rrIntervalsMs 等长或为空）
     * @param expectedIntervalMs 预期相邻采样间隔（毫秒）
     * @param missingGapThresholdMs 缺失判定阈值（毫秒）
     */
    fun evaluateRr(
        rrIntervalsMs: List<Long>,
        timestampsMs: List<Long> = emptyList(),
        expectedIntervalMs: Long = 1_000L,
        missingGapThresholdMs: Long = DEFAULT_MISSING_GAP_THRESHOLD_MS
    ): SignalQualityResult {
        if (rrIntervalsMs.isEmpty()) {
            return SignalQualityResult(
                qualityScore = 0f,
                isReliable = false,
                reasons = listOf("无 RR 间期数据")
            )
        }

        val reasons = ArrayList<String>()
        val rrFloats = rrIntervalsMs.map { it.toFloat() }
        val rrCheck = analyzeRrIntervals(rrFloats)

        // 缺失检测（若提供时间戳）
        var missingCount = 0
        var maxGapMs = 0L
        if (timestampsMs.size >= 2) {
            for (i in 1 until timestampsMs.size) {
                val gap = (timestampsMs[i] - timestampsMs[i - 1]).coerceAtLeast(0L)
                if (gap > maxGapMs) maxGapMs = gap
                if (gap > missingGapThresholdMs) missingCount++
            }
            if (missingCount > 0) {
                reasons.add("存在数据缺失（最大间隔 ${maxGapMs / 1000.0}s）")
            }
        }

        if (rrCheck.abnormalRrRatio > 0.15f) {
            reasons.add("RR 间期异常突变占比过高（${(rrCheck.abnormalRrRatio * 100).toInt()}%）")
        } else if (rrCheck.abnormalRrRatio > 0.05f) {
            reasons.add("存在少量 RR 间期突变")
        }

        // 运动干扰检测：RR 高频抖动（相邻差分 RMSSD 相对均值过高）
        val rrMotionDetected = rrCheck.validRr >= 10 && rrCheck.relativeRmssd > 0.15f
        if (rrMotionDetected) {
            reasons.add("检测到疑似运动干扰（RR 间期高频抖动）")
        }

        val continuityScore = when {
            rrCheck.validRr <= 1 -> 0.10f
            else -> {
                val validRatio = rrCheck.validRr.toFloat() / rrCheck.totalRr.coerceAtLeast(1)
                val gapPenalty = (missingCount * 0.15f).coerceAtMost(0.6f)
                (validRatio - gapPenalty).coerceIn(0f, 1f)
            }
        }

        if (rrCheck.validRr < MIN_RELIABLE_SAMPLES) {
            reasons.add("有效 RR 间期数不足（${rrCheck.validRr} 个）")
        }

        var qualityScore = (
            0.45f * continuityScore +
                0.35f * (1f - rrCheck.abnormalRrRatio) +
                0.20f * (if (rrMotionDetected) 0.25f else 1f)
            ).coerceIn(0f, 1f)

        if (rrCheck.validRr < 5) qualityScore = min(qualityScore, 0.30f)
        if (rrCheck.abnormalRrRatio > 0.25f) qualityScore = min(qualityScore, 0.50f)
        if (rrMotionDetected) qualityScore = min(qualityScore, 0.55f)

        val isReliable = qualityScore >= RELIABLE_SCORE_THRESHOLD &&
            rrCheck.validRr >= MIN_RELIABLE_SAMPLES &&
            !rrMotionDetected &&
            rrCheck.abnormalRrRatio <= 0.20f &&
            missingCount == 0

        return SignalQualityResult(
            qualityScore = qualityScore,
            isReliable = isReliable,
            reasons = reasons,
            missingCount = missingCount,
            maxGapMs = maxGapMs,
            abnormalRrRatio = rrCheck.abnormalRrRatio,
            motionInterferenceDetected = rrMotionDetected,
            continuityScore = continuityScore,
            validSampleCount = rrCheck.validRr,
            validRrCount = rrCheck.validRr
        )
    }

    private data class RrAnalysis(
        val totalRr: Int,
        val validRr: Int,
        val abnormalRrRatio: Float,
        val relativeRmssd: Float
    )

    private fun analyzeRrIntervals(
        rrIntervalsMs: List<Float>,
        jumpThreshold: Float = DEFAULT_RR_JUMP_THRESHOLD
    ): RrAnalysis {
        if (rrIntervalsMs.isEmpty()) {
            return RrAnalysis(0, 0, 0f, 0f)
        }
        var abnormalCount = 0
        val valid = ArrayList<Float>(rrIntervalsMs.size)
        var prevValid: Float? = null

        for (rr in rrIntervalsMs) {
            if (!rr.isFinite() || rr < MIN_VALID_RR_MS || rr > MAX_VALID_RR_MS) {
                abnormalCount++
                continue
            }
            val prev = prevValid
            if (prev != null && prev > 0f) {
                val relChange = abs(rr - prev) / prev
                if (relChange > jumpThreshold) {
                    abnormalCount++
                    continue
                }
            }
            valid.add(rr)
            prevValid = rr
        }

        val abnormalRatio = abnormalCount.toFloat() / rrIntervalsMs.size.coerceAtLeast(1)
        val relativeRmssd = if (valid.size >= 2) {
            val mean = valid.average().toFloat()
            var sumSq = 0.0
            for (i in 1 until valid.size) {
                val d = (valid[i] - valid[i - 1]).toDouble()
                sumSq += d * d
            }
            val rmssd = sqrt(sumSq / (valid.size - 1)).toFloat()
            if (mean > 0f) rmssd / mean else 0f
        } else {
            0f
        }

        return RrAnalysis(
            totalRr = rrIntervalsMs.size,
            validRr = valid.size,
            abnormalRrRatio = abnormalRatio.coerceIn(0f, 1f),
            relativeRmssd = relativeRmssd
        )
    }

}
