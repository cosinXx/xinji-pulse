package com.focusflow.app.algorithms

import java.util.Arrays
import kotlin.math.abs

/**
 * 数据质量评估引擎（v5.1 升级）：
 *  - 窗口化有效/无效计数（由 AlgorithmEngine 仅统计当前 120s 窗口内读数，消除全会话累计失真）；
 *  - 时间覆盖率连续性（coveredMs / windowSpanMs，相邻采样间隔上限按 3.5s 计）；
 *  - 稳健运动伪影与接触不良区分（基于相邻跳变中位数、MAD 与 contactDetected=false 比例，
 *    避免脆弱的 max-min 极差误判真实生理缓慢漂移）；
 *  - 样本量充分度因子（防止 3 条读数虚高为 0.95 质量分）。
 */
object DataQualityEngine {

    /** 相邻采样间隔上限（毫秒），用于计算时间覆盖率 */
    private const val MAX_CONTIGUOUS_STEP_MS = 3_500L

    /** 窗口内达到充分样本量的目标读数条数 */
    private const val ADEQUATE_SAMPLE_COUNT = 12f

    /** 相邻心率跳变中位数阈值（超过则高度疑似运动/接触噪声） */
    private const val MOTION_MEDIAN_STEP_BPM = 12f

    /** 心率 MAD 阈值（超过则高度疑似运动/接触噪声） */
    private const val MOTION_MAD_BPM = 18f

    /** 接触不良比例阈值 */
    private const val POOR_CONTACT_RATIO_THRESHOLD = 0.15f

    data class QualityReport(
        val freshness: Float,
        val continuity: Float,
        val validRatio: Float,
        val hrvQuality: Float,
        val overall: Float,
        val motionSuspected: Boolean,
        val contactPoor: Boolean = false,
        val timeCoverage: Float = 0f,
        val notes: List<String>
    )

    fun assess(
        recent: List<HrReading>,
        now: Long,
        hrvQuality: Float,
        validCount: Int,
        invalidCount: Int
    ): QualityReport {
        if (recent.isEmpty()) {
            return QualityReport(
                freshness = 0f,
                continuity = 0f,
                validRatio = 0f,
                hrvQuality = 0f,
                overall = 0f,
                motionSuspected = false,
                contactPoor = false,
                timeCoverage = 0f,
                notes = listOf("窗口内无有效心率读数")
            )
        }

        val size = recent.size
        val lastTs = recent[size - 1].timestamp
        val ageMs = (now - lastTs).coerceAtLeast(0L)
        val freshness = when {
            ageMs <= 5_000L -> 1f
            ageMs <= 15_000L -> 0.85f
            ageMs <= 30_000L -> 0.60f
            else -> 0.20f
        }

        // 时间覆盖率连续性：相邻间隔按 MAX_CONTIGUOUS_STEP_MS 封顶，避免长断层被平均掩盖
        val spanMs = (lastTs - recent[0].timestamp).coerceAtLeast(0L)
        val coveredMs = if (size >= 2) {
            var acc = 0L
            for (i in 1 until size) {
                val dt = (recent[i].timestamp - recent[i - 1].timestamp).coerceAtLeast(0L)
                acc += dt.coerceAtMost(MAX_CONTIGUOUS_STEP_MS)
            }
            acc
        } else {
            0L
        }
        val timeCoverage = if (spanMs > 0L) {
            (coveredMs.toFloat() / spanMs).coerceIn(0f, 1f)
        } else {
            (size / 2f).coerceIn(0f, 1f)
        }
        val continuity = timeCoverage

        val totalSeen = validCount + invalidCount
        val validRatio = if (totalSeen == 0) 0f else (validCount.toFloat() / totalSeen).coerceIn(0f, 1f)

        // 稳健运动伪影检测：单块 FloatArray 原地排序（避免每 2 秒创建多个装箱 List 与重复排序）
        val scratch = FloatArray(size)
        var contactFalseCount = 0
        for (i in 0 until size) {
            val r = recent[i]
            scratch[i] = r.bpm.toFloat()
            if (r.contactDetected == false) contactFalseCount++
        }
        Arrays.sort(scratch)
        val medianBpm = medianOfSorted(scratch, size)
        for (i in 0 until size) {
            scratch[i] = abs(recent[i].bpm.toFloat() - medianBpm)
        }
        Arrays.sort(scratch)
        val madBpm = 1.4826f * medianOfSorted(scratch, size)
        val stepCount = size - 1
        var medianStep = 0f
        if (stepCount >= 1) {
            for (i in 0 until stepCount) {
                scratch[i] = abs(recent[i + 1].bpm - recent[i].bpm).toFloat()
            }
            Arrays.sort(scratch, 0, stepCount)
            medianStep = medianOfSorted(scratch, stepCount)
        }
        val motionSuspected = (size >= 4 && (medianStep > MOTION_MEDIAN_STEP_BPM || madBpm > MOTION_MAD_BPM))

        // 接触不良检测
        val contactPoor = (contactFalseCount.toFloat() / size >= POOR_CONTACT_RATIO_THRESHOLD)

        // 样本量充分度因子：避免 3 条读数虚高为高质量
        val sampleAdequacy = (size / ADEQUATE_SAMPLE_COUNT).coerceIn(0f, 1f)
        val noisePenalty = when {
            contactPoor -> 0.65f
            motionSuspected -> 0.78f
            else -> 1f
        }

        val overall = (
            freshness * 0.30f +
                continuity * 0.25f +
                validRatio * 0.25f +
                hrvQuality * 0.20f
            ) * (0.55f + 0.45f * sampleAdequacy) * noisePenalty

        val notes = ArrayList<String>(2)
        if (ageMs > 15_000L) notes.add("心率数据已超过 ${ageMs / 1000} 秒未更新")
        if (continuity < 0.7f) notes.add("心率采样存在明显断层（时间覆盖率 ${(continuity * 100).toInt()}%）")
        if (motionSuspected) notes.add("心率相邻跳变偏大（中位跳变 ${medianStep.toInt()} BPM），疑似运动或接触噪声")
        if (contactPoor) notes.add("检测到较多未贴合读数，请调整佩戴位置")
        if (hrvQuality in 0.01f..0.5f) notes.add("RR 间期伪影偏多，HRV 可信度受限")

        return QualityReport(
            freshness = freshness,
            continuity = continuity,
            validRatio = validRatio,
            hrvQuality = hrvQuality,
            overall = overall.coerceIn(0f, 1f),
            motionSuspected = motionSuspected,
            contactPoor = contactPoor,
            timeCoverage = timeCoverage,
            notes = notes
        )
    }

    private fun medianOfSorted(sorted: FloatArray, count: Int): Float {
        if (count <= 0) return 0f
        return if (count % 2 == 1) {
            sorted[count / 2]
        } else {
            (sorted[count / 2 - 1] + sorted[count / 2]) / 2f
        }
    }
}
