package com.focusflow.app.algorithms

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * HRV（心率变异性）特征计算模块：
 * 基于逐搏 RR 间期（毫秒）计算标准时域指标：
 * - RMSSD：相邻 RR 间期差值的均方根（副交感迷走神经活性核心指标）
 * - SDNN：RR 间期样本标准差（总体自主神经调节能力）
 * - lnRMSSD：RMSSD 的自然对数（近似正态分布，适合跨个体与基线对比）
 * - Mean RR：平均 RR 间期（毫秒）
 * - pNN50：相邻 RR 间期差值 > 50ms 的比例（0.0..1.0）
 *
 * 数据不足或有效样本未达门槛时返回 isValid = false，不伪造任何指标。
 */
object HrvFeatures {

    /** 有效 RR 间期下限（毫秒，对应 200 BPM） */
    const val MIN_VALID_RR_MS = 300L

    /** 有效 RR 间期上限（毫秒，对应 30 BPM） */
    const val MAX_VALID_RR_MS = 2_000L

    /** 相邻 RR 间期突变过滤阈值（相对变化 > 20% 视为伪迹剔除） */
    const val MAX_RELATIVE_JUMP = 0.20

    /** 默认最少有效 RR 间期数量（超短时 HRV 标准至少 30 搏） */
    const val MIN_VALID_SAMPLES = 30

    /** 默认最少有效窗口时长（毫秒） */
    const val MIN_DURATION_MS = 20_000L

    /**
     * HRV 特征计算结果。
     *
     * @param rmssd 相邻 RR 间期差值的均方根（毫秒）
     * @param sdnn RR 间期样本标准差（毫秒）
     * @param lnRmssd RMSSD 的自然对数
     * @param meanRr 平均 RR 间期（毫秒）
     * @param pnn50 相邻 RR 间期差值 > 50ms 的比例（0.0..1.0）
     * @param sampleCount 清洗后参与计算的有效 RR 间期数量
     * @param windowDurationMs 有效 RR 间期累计时长（毫秒）
     * @param isValid 是否满足有效计算条件（false 时各指标均为 0.0，不可用于推断）
     */
    data class HrvResult(
        val rmssd: Double,
        val sdnn: Double,
        val lnRmssd: Double,
        val meanRr: Double,
        val pnn50: Double,
        val sampleCount: Int,
        val windowDurationMs: Long,
        val isValid: Boolean
    ) {
        companion object {
            /** 构造无效结果（不伪造指标） */
            fun invalid(sampleCount: Int = 0, windowDurationMs: Long = 0L): HrvResult = HrvResult(
                rmssd = 0.0,
                sdnn = 0.0,
                lnRmssd = 0.0,
                meanRr = 0.0,
                pnn50 = 0.0,
                sampleCount = sampleCount.coerceAtLeast(0),
                windowDurationMs = windowDurationMs.coerceAtLeast(0L),
                isValid = false
            )
        }
    }

    /**
     * 从 RR 间期列表（毫秒）计算 HRV 特征。
     *
     * @param rrIntervalsMs 逐搏 RR 间期列表（毫秒）
     * @param minSamples 最少有效样本数门槛（默认 30）
     * @param minDurationMs 最少有效窗口时长门槛（默认 20_000ms）
     * @param maxRelativeJump 相邻 RR 间期最大允许相对跳变（默认 0.20，即 20%）
     */
    fun compute(
        rrIntervalsMs: List<Long>,
        minSamples: Int = MIN_VALID_SAMPLES,
        minDurationMs: Long = MIN_DURATION_MS,
        maxRelativeJump: Double = MAX_RELATIVE_JUMP
    ): HrvResult {
        if (rrIntervalsMs.isEmpty()) {
            return HrvResult.invalid(sampleCount = 0, windowDurationMs = 0L)
        }

        // 清洗：剔除超出生理范围（300..2000ms）及相邻突变 > 20% 的异常间期
        val valid = ArrayList<Double>(rrIntervalsMs.size)
        var prevValid: Double? = null
        for (rr in rrIntervalsMs) {
            if (rr < MIN_VALID_RR_MS || rr > MAX_VALID_RR_MS) continue
            val value = rr.toDouble()
            val prev = prevValid
            if (prev != null && prev > 0.0) {
                val relChange = abs(value - prev) / prev
                if (relChange > maxRelativeJump) continue
            }
            valid.add(value)
            prevValid = value
        }

        val count = valid.size
        val windowDurationMs = valid.sum().roundToLong()

        // 数据不足时返回 isValid = false，不伪造数据
        if (count < minSamples || count < 2 || windowDurationMs < minDurationMs) {
            return HrvResult.invalid(sampleCount = count, windowDurationMs = windowDurationMs)
        }

        // 1. Mean RR
        val meanRr = valid.sum() / count

        // 2. SDNN（样本标准差，自由度 n - 1）
        var sqDevSum = 0.0
        for (v in valid) {
            val d = v - meanRr
            sqDevSum += d * d
        }
        val sdnn = sqrt(sqDevSum / (count - 1))

        // 3. RMSSD 与 pNN50
        var diffSqSum = 0.0
        var nn50Count = 0
        val diffCount = count - 1
        for (i in 1 until count) {
            val diff = valid[i] - valid[i - 1]
            diffSqSum += diff * diff
            if (abs(diff) > 50.0) {
                nn50Count++
            }
        }
        val rmssd = sqrt(diffSqSum / diffCount)
        val pnn50 = nn50Count.toDouble() / diffCount

        // 4. lnRMSSD（RMSSD 为 0 时避免 ln(0) 产生 -Infinity）
        val lnRmssd = if (rmssd > 0.0) ln(rmssd) else 0.0

        val allFinite = meanRr.isFinite() && sdnn.isFinite() && rmssd.isFinite() &&
            lnRmssd.isFinite() && pnn50.isFinite()
        if (!allFinite || meanRr <= 0.0) {
            return HrvResult.invalid(sampleCount = count, windowDurationMs = windowDurationMs)
        }

        return HrvResult(
            rmssd = rmssd,
            sdnn = sdnn,
            lnRmssd = lnRmssd,
            meanRr = meanRr,
            pnn50 = pnn50,
            sampleCount = count,
            windowDurationMs = windowDurationMs,
            isValid = true
        )
    }

    /**
     * 从心率读数列表提取 RR 间期并计算 HRV 特征。
     * 若设备未上报 RR 间期（仅提供 BPM），返回 isValid = false。
     * 尊重 rrDiscontinuityBefore 断层标记，避免跨 BLE 丢包断层计算相邻差值。
     */
    fun computeFromReadings(
        readings: List<HrReading>,
        minSamples: Int = MIN_VALID_SAMPLES,
        minDurationMs: Long = MIN_DURATION_MS
    ): HrvResult {
        if (readings.isEmpty()) return HrvResult.invalid(0, 0L)

        val segments = ArrayList<MutableList<Long>>()
        var current = ArrayList<Long>()
        for (reading in readings) {
            if (reading.contactDetected == false || reading.bpm !in 30..220) {
                if (current.isNotEmpty()) {
                    segments.add(current)
                    current = ArrayList()
                }
                continue
            }
            if (reading.rrDiscontinuityBefore && current.isNotEmpty()) {
                segments.add(current)
                current = ArrayList()
            }
            for (rr in reading.rrIntervalsMs) {
                if (rr.isFinite() && rr > 0f) {
                    current.add(rr.roundToLong())
                }
            }
        }
        if (current.isNotEmpty()) segments.add(current)

        val totalRaw = segments.sumOf { it.size }
        if (totalRaw == 0) return HrvResult.invalid(0, 0L)

        val cleanedSegments = ArrayList<List<Double>>(segments.size)
        var totalValid = 0
        var totalDurationMs = 0L
        for (seg in segments) {
            val cleaned = cleanSegment(seg)
            if (cleaned.isNotEmpty()) {
                cleanedSegments.add(cleaned)
                totalValid += cleaned.size
                totalDurationMs += cleaned.sum().roundToLong()
            }
        }

        if (totalValid < minSamples || totalValid < 2 || totalDurationMs < minDurationMs) {
            return HrvResult.invalid(sampleCount = totalValid, windowDurationMs = totalDurationMs)
        }

        val allValid = ArrayList<Double>(totalValid)
        for (seg in cleanedSegments) allValid.addAll(seg)

        val meanRr = allValid.sum() / totalValid
        var sqDevSum = 0.0
        for (v in allValid) {
            val d = v - meanRr
            sqDevSum += d * d
        }
        val sdnn = sqrt(sqDevSum / (totalValid - 1))

        var diffSqSum = 0.0
        var nn50Count = 0
        var diffCount = 0
        for (seg in cleanedSegments) {
            for (i in 1 until seg.size) {
                val diff = seg[i] - seg[i - 1]
                diffSqSum += diff * diff
                if (abs(diff) > 50.0) nn50Count++
                diffCount++
            }
        }
        if (diffCount == 0) {
            return HrvResult.invalid(sampleCount = totalValid, windowDurationMs = totalDurationMs)
        }

        val rmssd = sqrt(diffSqSum / diffCount)
        val pnn50 = nn50Count.toDouble() / diffCount
        val lnRmssd = if (rmssd > 0.0) ln(rmssd) else 0.0

        val allFinite = meanRr.isFinite() && sdnn.isFinite() && rmssd.isFinite() &&
            lnRmssd.isFinite() && pnn50.isFinite()
        if (!allFinite || meanRr <= 0.0) {
            return HrvResult.invalid(sampleCount = totalValid, windowDurationMs = totalDurationMs)
        }

        return HrvResult(
            rmssd = rmssd,
            sdnn = sdnn,
            lnRmssd = lnRmssd,
            meanRr = meanRr,
            pnn50 = pnn50,
            sampleCount = totalValid,
            windowDurationMs = totalDurationMs,
            isValid = true
        )
    }

    private fun cleanSegment(rrIntervalsMs: List<Long>): List<Double> {
        val valid = ArrayList<Double>(rrIntervalsMs.size)
        var prevValid: Double? = null
        for (rr in rrIntervalsMs) {
            if (rr < MIN_VALID_RR_MS || rr > MAX_VALID_RR_MS) continue
            val value = rr.toDouble()
            val prev = prevValid
            if (prev != null && prev > 0.0) {
                val relChange = abs(value - prev) / prev
                if (relChange > MAX_RELATIVE_JUMP) continue
            }
            valid.add(value)
            prevValid = value
        }
        return valid
    }
}
