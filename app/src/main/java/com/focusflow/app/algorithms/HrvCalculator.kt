package com.focusflow.app.algorithms

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * HRV 计算器（Task Force 1996 / Shaffer & Ginsberg 2017 / Lipponen & Tarvainen 2019 /
 * Rincon Soler et al. 2018 / Plews et al. 2013 / Sassi et al. 2015）。
 *
 * 纯 Kotlin、无第三方依赖，仅基于真实 RR 间期计算，绝不伪造 HRV。
 *
 * v5.1 升级要点：
 *  1. Lipponen & Tarvainen (2019) 四类伪影检测与分级修复：
 *     - 生理硬边界（300..2000 ms）；
 *     - 局部滑动窗（11 拍）中位数 + 1.5×IQR（最小保护带宽 12%）自适应阈值；
 *     - 漏检（~2× 局部中位数）拆分为 2 拍、多检（~0.5× 局部中位数）与前拍合并；
 *     - 孤立异位/运动伪影在左右邻拍有效且非断层时局部线性插值（最多连续 2 拍），否则剔除。
 *  2. Rincon Soler et al. (2018) 5% 伪影率硬门控：伪影率 > 5% 时 HRV 不可信，返回 null。
 *  3. 跨断层桥接防护：遇到 BLE 丢包/时间断层（>3.5s 或 discontinuityBefore）时跳过相邻差值，
 *     不把跨断层跳变计入 RMSSD / pNN50。
 *  4. Task Force (1996) 标准样本标准差 SDNN（除以 N-1），新增 lnRMSSD 与 CVRR。
 *  5. 窗口时长门控：有效 RR 总时长不足 30 秒时不输出 HRV。
 */
object HrvCalculator {

    /** 生理合理 RR 间期范围（毫秒） */
    private const val MIN_RR_MS = 300f
    private const val MAX_RR_MS = 2000f

    /** 局部自适应 IQR 窗口半径（共 11 拍） */
    private const val LOCAL_WINDOW_RADIUS = 5

    /** 局部偏离最小保护比例（防止极低变异序列误杀正常波动） */
    private const val MIN_DEVIATION_RATIO = 0.12f

    /** 相邻拍突变阈值比例 */
    private const val SUCCESSIVE_DIFF_RATIO = 0.20f

    /** 最多连续插值修复拍数 */
    private const val MAX_CONSECUTIVE_INTERPOLATED = 2

    /** Rincon Soler et al. (2018)：RR 伪影率超过 5% 时 HRV 不可信 */
    const val MAX_ARTIFACT_RATE = 0.05f

    /** 相邻 RR 样本最大允许时间间隔（超过则视为 BLE 丢包断层，不计算跨断层差值） */
    private const val MAX_CONTIGUOUS_GAP_MS = 3_500L

    /** Task Force (1996)：短窗 HRV 最低有效 RR 时长（30 秒） */
    const val MIN_RR_DURATION_MS = 30_000L

    data class HrvResult(
        val rmssd: Float?,
        val sdnn: Float?,
        val pnn50: Float?,
        val meanRrMs: Float?,
        val validCount: Int,
        val totalCount: Int,
        val quality: Float,
        val lnRmssd: Float? = null,
        val cvrr: Float? = null,
        val artifactRate: Float = 0f,
        val durationMs: Long = 0L,
        val reason: String = ""
    )

    private data class CleanedBeat(
        val rrMs: Float,
        val timestampMs: Long,
        val discontinuityBefore: Boolean,
        val repaired: Boolean
    )

    /**
     * 兼容旧接口：仅传入 RR 列表（无时间戳），默认要求有效 RR 总时长 ≥ 30 秒。
     */
    fun compute(
        rrIntervalsMs: List<Float>,
        minValid: Int = 20,
        minDurationMs: Long = MIN_RR_DURATION_MS
    ): HrvResult {
        val samples = rrIntervalsMs.mapIndexed { idx, rr ->
            RrSample(timestampMs = idx * 1_000L, rrMs = rr, discontinuityBefore = false)
        }
        return computeSamples(samples, minValid = minValid, minDurationMs = minDurationMs, hasRealTimestamps = false)
    }

    /**
     * 带时间戳与断层标记的 HRV 计算（Bluetooth SIG HRS v1.0 同包多 RR 重建）。
     */
    @JvmName("computeSamples")
    fun compute(
        rrSamples: List<RrSample>,
        minValid: Int = 20,
        minDurationMs: Long = MIN_RR_DURATION_MS
    ): HrvResult = computeSamples(rrSamples, minValid = minValid, minDurationMs = minDurationMs, hasRealTimestamps = true)

    private fun computeSamples(
        rrSamples: List<RrSample>,
        minValid: Int,
        minDurationMs: Long,
        hasRealTimestamps: Boolean
    ): HrvResult {
        val total = rrSamples.size
        if (total == 0) {
            return HrvResult(
                rmssd = null, sdnn = null, pnn50 = null, meanRrMs = null,
                validCount = 0, totalCount = 0, quality = 0f,
                reason = "暂无 RR 间期数据"
            )
        }

        val (cleaned, artifactCount) = cleanSamples(rrSamples, hasRealTimestamps)
        val artifactRate = if (total > 0) (artifactCount.toFloat() / total).coerceIn(0f, 1f) else 0f
        val validCount = cleaned.size
        val durationMs = cleaned.sumOf { it.rrMs.toDouble() }.toLong()

        if (validCount < minValid) {
            return HrvResult(
                rmssd = null, sdnn = null, pnn50 = null, meanRrMs = null,
                validCount = validCount, totalCount = total,
                quality = if (total > 0) (validCount.toFloat() / total) * 0.5f else 0f,
                artifactRate = artifactRate,
                durationMs = durationMs,
                reason = "有效 RR 间期不足（$validCount/$minValid）"
            )
        }

        if (minDurationMs > 0L && durationMs < minDurationMs) {
            return HrvResult(
                rmssd = null, sdnn = null, pnn50 = null, meanRrMs = null,
                validCount = validCount, totalCount = total,
                quality = ((1f - artifactRate) * 0.6f).coerceIn(0f, 1f),
                artifactRate = artifactRate,
                durationMs = durationMs,
                reason = "有效 RR 时长不足 30 秒"
            )
        }

        // Rincon Soler et al. (2018)：伪影率 > 5% 时 HRV 不可信
        if (artifactRate > MAX_ARTIFACT_RATE) {
            return HrvResult(
                rmssd = null, sdnn = null, pnn50 = null, meanRrMs = null,
                validCount = validCount, totalCount = total,
                quality = ((1f - artifactRate) * 0.5f).coerceIn(0f, 0.5f),
                artifactRate = artifactRate,
                durationMs = durationMs,
                reason = "RR 伪影率 ${(artifactRate * 100).roundToInt()}% 超过 5%，HRV 暂不可信"
            )
        }

        val mean = cleaned.map { it.rrMs.toDouble() }.average()
        val meanF = mean.toFloat()

        // Task Force (1996)：SDNN 使用样本标准差（除以 N-1）
        val sdnn = if (validCount >= 2) {
            val variance = cleaned.sumOf { (it.rrMs - mean) * (it.rrMs - mean) } / (validCount - 1)
            sqrt(variance).toFloat()
        } else null

        // 跨断层桥接防护：跳过断层两侧的相邻差值
        var diffSqSum = 0.0
        var nn50 = 0
        var diffCount = 0
        for (i in 1 until cleaned.size) {
            val curr = cleaned[i]
            val prev = cleaned[i - 1]
            val isDiscontinuous = curr.discontinuityBefore ||
                (hasRealTimestamps && curr.timestampMs - prev.timestampMs > MAX_CONTIGUOUS_GAP_MS) ||
                (!hasRealTimestamps && (curr.rrMs / prev.rrMs > 1.5f || prev.rrMs / curr.rrMs > 1.5f))
            if (isDiscontinuous) continue
            val d = (curr.rrMs - prev.rrMs).toDouble()
            diffSqSum += d * d
            if (abs(d) > 50.0) nn50++
            diffCount++
        }

        val rmssd = if (diffCount > 0) sqrt(diffSqSum / diffCount).toFloat() else null
        val pnn50 = if (diffCount > 0) nn50.toFloat() / diffCount else null
        val lnRmssd = rmssd?.takeIf { it > 0f }?.let { ln(it.toDouble()).toFloat() }
        val cvrr = if (sdnn != null && meanF > 0f) (sdnn / meanF) * 100f else null

        // 质量分：有效拍占比 × 伪影率惩罚（≤5% 时平滑衰减）
        val validRatio = (validCount.toFloat() / total).coerceIn(0f, 1f)
        val quality = (validRatio * (1f - artifactRate * 2f)).coerceIn(0f, 1f)

        return HrvResult(
            rmssd = rmssd,
            sdnn = sdnn,
            pnn50 = pnn50,
            meanRrMs = meanF,
            validCount = validCount,
            totalCount = total,
            quality = quality,
            lnRmssd = lnRmssd,
            cvrr = cvrr,
            artifactRate = artifactRate,
            durationMs = durationMs,
            reason = ""
        )
    }

    /**
     * 清洗 RR 间期（保留公开接口供测试与外部调用）：
     * 过滤生理硬边界 + 局部自适应 IQR 离群值 + 漏检拆分 + 多检合并。
     */
    fun filterArtifacts(rrIntervalsMs: List<Float>): List<Float> {
        if (rrIntervalsMs.isEmpty()) return emptyList()
        val samples = rrIntervalsMs.mapIndexed { idx, rr ->
            RrSample(timestampMs = idx * 1_000L, rrMs = rr, discontinuityBefore = false)
        }
        val (cleaned, _) = cleanSamples(samples, hasRealTimestamps = false)
        return cleaned.map { it.rrMs }
    }

    /**
     * Lipponen & Tarvainen (2019) 四类伪影检测与分级修复核心实现。
     */
    private fun cleanSamples(
        samples: List<RrSample>,
        hasRealTimestamps: Boolean
    ): Pair<List<CleanedBeat>, Int> {
        val n = samples.size
        if (n == 0) return emptyList<CleanedBeat>() to 0

        // 第一遍：标记生理硬边界与局部自适应 IQR 离群
        val localMedians = FloatArray(n)
        val localThresholds = FloatArray(n)
        val hardInvalid = BooleanArray(n)
        val softOutlier = BooleanArray(n)

        for (i in 0 until n) {
            val rr = samples[i].rrMs
            if (!rr.isFinite() || rr < MIN_RR_MS || rr > MAX_RR_MS) {
                hardInvalid[i] = true
            }
            val win = ArrayList<Float>(LOCAL_WINDOW_RADIUS * 2 + 1)
            val lo = (i - LOCAL_WINDOW_RADIUS).coerceAtLeast(0)
            val hi = (i + LOCAL_WINDOW_RADIUS).coerceAtMost(n - 1)
            for (j in lo..hi) {
                val v = samples[j].rrMs
                if (v.isFinite() && v in MIN_RR_MS..MAX_RR_MS) win.add(v)
            }
            if (win.size >= 3) {
                val med = medianOf(win)
                val iqr = iqrOf(win)
                localMedians[i] = med
                localThresholds[i] = maxOf(1.5f * iqr, MIN_DEVIATION_RATIO * med)
            } else {
                localMedians[i] = if (rr.isFinite() && rr in MIN_RR_MS..MAX_RR_MS) rr else 850f
                localThresholds[i] = MIN_DEVIATION_RATIO * localMedians[i]
            }
        }

        for (i in 0 until n) {
            if (hardInvalid[i]) continue
            val rr = samples[i].rrMs
            val med = localMedians[i]
            val thr = localThresholds[i]
            if (abs(rr - med) > thr) {
                softOutlier[i] = true
            }
        }

        // 第二遍：分级修复（漏检拆分 / 多检合并 / 孤立异位线性插值 / 不可修复丢弃）
        val out = ArrayList<CleanedBeat>(n)
        var artifactCount = 0
        var consecutiveInterpolated = 0

        var i = 0
        while (i < n) {
            val s = samples[i]
            val rr = s.rrMs
            if (hardInvalid[i]) {
                // 生理硬边界外的样本直接剔除，不计入伪影率（它们不是"检测到的伪影"，
                // 否则 2 条超界就触发 5% 门控误杀整段有效 HRV）
                consecutiveInterpolated = 0
                i++
                continue
            }

            val med = localMedians[i]
            val thr = localThresholds[i]

            // 1) 漏检（Missed beat）：约 2× 局部中位数且前后拍正常 → 拆分为 2 拍
            val isMissed = softOutlier[i] && rr in (1.75f * med)..(2.25f * med)
            if (isMissed) {
                val half = (rr / 2f).coerceIn(MIN_RR_MS, MAX_RR_MS)
                out.add(CleanedBeat(half, s.timestampMs, s.discontinuityBefore, repaired = true))
                out.add(CleanedBeat(half, s.timestampMs, discontinuityBefore = false, repaired = true))
                artifactCount++
                consecutiveInterpolated = 0
                i++
                continue
            }

            // 2) 多检（Extra beat）：约 0.5× 局部中位数且前拍正常且非断层 → 与前拍合并
            val isExtra = softOutlier[i] &&
                rr in (0.40f * med)..(0.60f * med) &&
                out.isNotEmpty() &&
                !s.discontinuityBefore &&
                (!hasRealTimestamps || s.timestampMs - out.last().timestampMs <= MAX_CONTIGUOUS_GAP_MS)
            if (isExtra) {
                val prev = out.removeAt(out.lastIndex)
                val merged = (prev.rrMs + rr).coerceIn(MIN_RR_MS, MAX_RR_MS)
                out.add(prev.copy(rrMs = merged, repaired = true))
                artifactCount++
                consecutiveInterpolated = 0
                i++
                continue
            }

            // 3) 正常拍（同时检查相邻突变，防止缓慢漂移漏检）
            val prevBeat = out.lastOrNull()
            val suddenJump = prevBeat != null &&
                !s.discontinuityBefore &&
                (!hasRealTimestamps || s.timestampMs - prevBeat.timestampMs <= MAX_CONTIGUOUS_GAP_MS) &&
                abs(rr - prevBeat.rrMs) > maxOf(SUCCESSIVE_DIFF_RATIO * med, 4f * thr)

            if (!softOutlier[i] && !suddenJump) {
                out.add(CleanedBeat(rr, s.timestampMs, s.discontinuityBefore, repaired = false))
                consecutiveInterpolated = 0
                i++
                continue
            }

            // 4) 异位/运动伪影：若左右邻拍均有效且非断层且连续修复 ≤ 2 拍，局部线性插值
            val nextValidIdx = findNextValidIndex(samples, hardInvalid, softOutlier, i + 1)
            val canInterpolate = consecutiveInterpolated < MAX_CONSECUTIVE_INTERPOLATED &&
                prevBeat != null &&
                nextValidIdx != null &&
                !s.discontinuityBefore &&
                !samples[nextValidIdx].discontinuityBefore &&
                (!hasRealTimestamps || samples[nextValidIdx].timestampMs - prevBeat.timestampMs <= MAX_CONTIGUOUS_GAP_MS * 2)

            if (canInterpolate) {
                val nextRr = samples[nextValidIdx!!].rrMs
                val interpolated = ((prevBeat!!.rrMs + nextRr) / 2f).coerceIn(MIN_RR_MS, MAX_RR_MS)
                out.add(CleanedBeat(interpolated, s.timestampMs, s.discontinuityBefore, repaired = true))
                artifactCount++
                consecutiveInterpolated++
            } else {
                artifactCount++
                consecutiveInterpolated = 0
            }
            i++
        }

        return out to artifactCount
    }

    private fun findNextValidIndex(
        samples: List<RrSample>,
        hardInvalid: BooleanArray,
        softOutlier: BooleanArray,
        start: Int
    ): Int? {
        for (j in start until samples.size) {
            if (!hardInvalid[j] && !softOutlier[j]) return j
        }
        return null
    }

    private fun medianOf(values: List<Float>): Float {
        val sorted = values.sorted()
        val m = sorted.size
        return if (m % 2 == 1) sorted[m / 2] else (sorted[m / 2 - 1] + sorted[m / 2]) / 2f
    }

    private fun iqrOf(values: List<Float>): Float {
        val sorted = values.sorted()
        val q1 = sorted[sorted.size / 4]
        val q3 = sorted[(sorted.size * 3) / 4]
        return (q3 - q1).coerceAtLeast(0f)
    }
}
