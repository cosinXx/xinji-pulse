package com.focusflow.app.algorithms

import java.util.Arrays
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 算法 v6.0 规范层：搏间期质量控制 + 时域 HRV + 可选频域（Welch）。
 *
 * 与既有 [HrvCalculator]（保留 v5.1 的伪影修复与 5% 门控行为）并存：
 *  - 本模块严格按规范实现工程初筛：RR ∈ [300, 2000] ms、逐搏质量 ≥ 0.5、
 *    邻近 7 个有效心搏中位数 ±20% 局部异常筛查、有效心搏比例 < 80% 或有效间期 < 20 时返回无效；
 *  - 差分型指标只用「原序列中相邻且均有效」的心搏对，绝不跨缺口构造差分；
 *  - 无效窗口返回 valid=false（上游不得补零，也不得解释为低专注）；
 *  - 频域采用 4 Hz 线性插值、线性去趋势、Hann 窗、50% 重叠 Welch，
 *    LF 0.04–0.15 Hz、HF 0.15–0.40 Hz；LF/HF 仅作探索性特征，不解释为交感/副交感平衡。
 */
object HrvSpecCalculator {

    const val MIN_VALID_RR_MS = 300f
    const val MAX_VALID_RR_MS = 2000f
    const val DEFAULT_MIN_VALID_FRACTION = 0.80f
    const val DEFAULT_MIN_INTERVALS = 20
    const val DEFAULT_LOCAL_JUMP_RATIO = 0.20f
    const val DEFAULT_LOCAL_RADIUS = 3
    const val DEFAULT_MIN_BEAT_QUALITY = 0.5f

    /** 相邻 RR 样本最大允许时间间隔（超过视为 BLE 丢包，差分不跨断层） */
    const val MAX_CONTIGUOUS_GAP_MS = 3_500L

    const val DEFAULT_RESAMPLE_HZ = 4.0
    const val DEFAULT_FREQ_MIN_DURATION_S = 240.0

    /** 时域 HRV 计算结果；valid=false 时各指标为 null，不伪造数值 */
    data class TimeDomain(
        val valid: Boolean,
        val reason: String = "",
        val validBeatFraction: Float = 0f,
        val nValidIntervals: Int = 0,
        val validPairs: Int = 0,
        val meanRrMs: Float? = null,
        val hrMeanBpm: Float? = null,
        val sdnnMs: Float? = null,
        val rmssdMs: Float? = null,
        val lnRmssd: Float? = null,
        val sdsdMs: Float? = null,
        val pnn50Percent: Float? = null,
        val sd1Ms: Float? = null,
        val sd2Ms: Float? = null
    )

    /** 频域 HRV 结果（建议使用完整 5 分钟窗口；LF/HF 仅探索性特征） */
    data class FrequencyResult(
        val valid: Boolean,
        val reason: String = "",
        val durationS: Float? = null,
        val lfPowerMs2: Float? = null,
        val hfPowerMs2: Float? = null,
        val lfHfRatio: Float? = null
    )

    /** 一次快照的规范层摘要 */
    data class Summary(
        val shortWindow: TimeDomain = TimeDomain(valid = false, reason = "尚未计算短窗 HRV"),
        val fiveMinute: TimeDomain = TimeDomain(valid = false, reason = "尚未积累到 5 分钟 RR 数据"),
        val frequency: FrequencyResult = FrequencyResult(valid = false, reason = "尚未计算频域指标")
    )

    /**
     * 计算一个窗口内的平均心率与时域 HRV（纯 RR 序列接口）。
     *
     * @param rrMs 按心搏顺序排列的 RR/NN/IBI，单位 ms
     * @param beatQuality 可选的逐搏设备质量分数（0..1）；低于 0.5 剔除
     */
    fun computeTimeDomain(
        rrMs: List<Float>,
        beatQuality: List<Float>? = null,
        minValidFraction: Float = DEFAULT_MIN_VALID_FRACTION,
        minIntervals: Int = DEFAULT_MIN_INTERVALS,
        localJumpRatio: Float = DEFAULT_LOCAL_JUMP_RATIO,
        localRadius: Int = DEFAULT_LOCAL_RADIUS
    ): TimeDomain {
        if (beatQuality != null && beatQuality.size != rrMs.size) {
            require(false) { "beat_quality 必须与 rr_ms 等长" }
        }
        return computeInternal(
            raw = rrMs.toFloatArray(),
            beatQuality = beatQuality?.toFloatArray(),
            pairBreak = null,
            minValidFraction = minValidFraction,
            minIntervals = minIntervals,
            localJumpRatio = localJumpRatio,
            localRadius = localRadius
        )
    }

    /**
     * 带时间戳与断层标记的 RR 序列接口：
     * 断层（discontinuityBefore 或相邻时间戳间隔 > 3.5s）两侧的心搏不构成相邻差分对。
     */
    @JvmName("computeTimeDomainSamples")
    fun computeTimeDomain(
        samples: List<RrSample>,
        beatQuality: List<Float>? = null,
        minValidFraction: Float = DEFAULT_MIN_VALID_FRACTION,
        minIntervals: Int = DEFAULT_MIN_INTERVALS,
        localJumpRatio: Float = DEFAULT_LOCAL_JUMP_RATIO,
        localRadius: Int = DEFAULT_LOCAL_RADIUS
    ): TimeDomain {
        if (beatQuality != null && beatQuality.size != samples.size) {
            require(false) { "beat_quality 必须与 rr_ms 等长" }
        }
        val n = samples.size
        val raw = FloatArray(n)
        val pairBreak = BooleanArray(n)
        var prevTs = 0L
        for (i in 0 until n) {
            val s = samples[i]
            raw[i] = s.rrMs
            if (i > 0) {
                val gap = s.timestampMs - prevTs
                pairBreak[i] = s.discontinuityBefore || gap > MAX_CONTIGUOUS_GAP_MS
            }
            prevTs = s.timestampMs
        }
        return computeInternal(
            raw = raw,
            beatQuality = beatQuality?.toFloatArray(),
            pairBreak = pairBreak,
            minValidFraction = minValidFraction,
            minIntervals = minIntervals,
            localJumpRatio = localJumpRatio,
            localRadius = localRadius
        )
    }

    private fun computeInternal(
        raw: FloatArray,
        beatQuality: FloatArray?,
        pairBreak: BooleanArray?,
        minValidFraction: Float,
        minIntervals: Int,
        localJumpRatio: Float,
        localRadius: Int
    ): TimeDomain {
        val n = raw.size
        if (n < 2) {
            return TimeDomain(valid = false, reason = "至少需要两个搏间期")
        }

        val valid = BooleanArray(n)
        for (i in 0 until n) {
            val v = raw[i]
            var ok = v.isFinite() && v >= MIN_VALID_RR_MS && v <= MAX_VALID_RR_MS
            if (ok && beatQuality != null) {
                val q = beatQuality[i]
                ok = q.isFinite() && q >= DEFAULT_MIN_BEAT_QUALITY
            }
            valid[i] = ok
        }

        // 局部异常筛查：邻近 7 个有效心搏（左右各 3）中位数，偏离 > 20% 标疑似异常；不填补 RR 缺口
        val radius = localRadius.coerceAtLeast(1)
        val buffer = FloatArray(2 * radius + 1)
        for (i in 0 until n) {
            val lo = max(0, i - radius)
            val hi = min(n, i + radius + 1)
            var count = 0
            for (j in lo until hi) {
                if (valid[j]) buffer[count++] = raw[j]
            }
            if (count == 0 || !valid[i]) continue
            Arrays.sort(buffer, 0, count)
            val m = if (count % 2 == 1) {
                buffer[count / 2]
            } else {
                (buffer[count / 2 - 1] + buffer[count / 2]) / 2f
            }
            if (!m.isFinite() || m <= 0f) {
                valid[i] = false
            } else if (abs(raw[i] - m) / m > localJumpRatio) {
                valid[i] = false
            }
        }

        var validCount = 0
        for (i in 0 until n) if (valid[i]) validCount++
        val validFraction = validCount.toFloat() / n

        if (validFraction < minValidFraction || validCount < minIntervals) {
            return TimeDomain(
                valid = false,
                reason = "有效心搏不足（$validCount/$n，有效比例 ${(validFraction * 100).toInt()}%）",
                validBeatFraction = validFraction,
                nValidIntervals = validCount
            )
        }

        // 只有原序列中相邻且均有效（且非断层）的心搏才形成 successive difference；
        // 两遍扫描直接累加，避免每次快照分配 diffs 数组（原实现为 DoubleArray(n-1)）。
        var pairCount = 0
        var diffSqSum = 0.0
        var diffSum = 0.0
        var nn50 = 0
        for (i in 1 until n) {
            if (!valid[i] || !valid[i - 1]) continue
            if (pairBreak != null && pairBreak[i]) continue
            val d = (raw[i] - raw[i - 1]).toDouble()
            pairCount++
            diffSqSum += d * d
            diffSum += d
            if (abs(d) > 50.0) nn50++
        }
        if (pairCount < 2) {
            return TimeDomain(
                valid = false,
                reason = "相邻有效心搏对不足",
                validBeatFraction = validFraction,
                nValidIntervals = validCount,
                validPairs = pairCount
            )
        }

        var sumRr = 0.0
        for (i in 0 until n) if (valid[i]) sumRr += raw[i]
        val meanRr = sumRr / validCount
        if (!meanRr.isFinite() || meanRr <= 0.0) {
            return TimeDomain(
                valid = false,
                reason = "平均 RR 无效",
                validBeatFraction = validFraction,
                nValidIntervals = validCount,
                validPairs = pairCount
            )
        }

        // SDNN：样本标准差（N-1）
        var sqDevSum = 0.0
        for (i in 0 until n) {
            if (!valid[i]) continue
            val d = raw[i] - meanRr
            sqDevSum += d * d
        }
        val sdnn = sqrt(sqDevSum / (validCount - 1))

        // RMSSD / pNN50 / SDSD（仅相邻有效心搏对）
        val rmssd = sqrt(diffSqSum / pairCount)
        val meanDiff = diffSum / pairCount
        var sdsdSqSum = 0.0
        for (i in 1 until n) {
            if (!valid[i] || !valid[i - 1]) continue
            if (pairBreak != null && pairBreak[i]) continue
            val dd = (raw[i] - raw[i - 1]).toDouble() - meanDiff
            sdsdSqSum += dd * dd
        }
        val sdsd = sqrt(sdsdSqSum / (pairCount - 1))
        val pnn50Percent = 100.0 * nn50 / pairCount
        val sd1 = sqrt(0.5) * sdsd
        val sd2 = sqrt(max(0.0, 2.0 * sdnn * sdnn - 0.5 * sdsd * sdsd))
        val lnRmssd = if (rmssd > 0.0) ln(rmssd) else null
        val hrMean = 60000.0 / meanRr

        val finite = meanRr.isFinite() && sdnn.isFinite() && rmssd.isFinite() &&
            sdsd.isFinite() && pnn50Percent.isFinite() && sd1.isFinite() && sd2.isFinite() &&
            hrMean.isFinite()
        if (!finite) {
            return TimeDomain(
                valid = false,
                reason = "HRV 计算结果含无效值",
                validBeatFraction = validFraction,
                nValidIntervals = validCount,
                validPairs = pairCount
            )
        }

        return TimeDomain(
            valid = true,
            reason = "",
            validBeatFraction = validFraction,
            nValidIntervals = validCount,
            validPairs = pairCount,
            meanRrMs = meanRr.toFloat(),
            hrMeanBpm = hrMean.toFloat(),
            sdnnMs = sdnn.toFloat(),
            rmssdMs = rmssd.toFloat(),
            lnRmssd = lnRmssd?.toFloat(),
            sdsdMs = sdsd.toFloat(),
            pnn50Percent = pnn50Percent.toFloat(),
            sd1Ms = sd1.toFloat(),
            sd2Ms = sd2.toFloat()
        )
    }

    /**
     * 频域分析：4 Hz 线性插值、线性去趋势、Hann 窗、50% 重叠 Welch。
     * 需要至少 64 个有效 RR 且有效时长 ≥ 240 秒（建议完整 5 分钟窗口）。
     *
     * 仅使用通过规范质控（范围 / 局部中位数）的 RR，并在长断层处切段，
     * 只对最长的连续有效段做插值，不跨长段丢包「填补」数据。
     */
    fun computeFrequency(
        rrMs: List<Float>,
        resampleHz: Double = DEFAULT_RESAMPLE_HZ,
        minDurationS: Double = DEFAULT_FREQ_MIN_DURATION_S
    ): FrequencyResult {
        if (rrMs.size < 64) {
            return FrequencyResult(valid = false, reason = "频域分析搏间期不足（需要至少 64 个有效间期）")
        }
        // 构造与真实时间一致的累计时间轴（无效 RR 仍占用真实时间，但不参与插值）
        val n = rrMs.size
        val times = DoubleArray(n)
        var acc = 0.0
        for (i in 0 until n) {
            val v = rrMs[i]
            val safe = if (v.isFinite() && v > 0f) v.toDouble() else 0.0
            acc += safe
            times[i] = acc / 1000.0
        }
        return computeFrequencyInternal(
            rrMs = rrMs.toFloatArray(),
            beatQuality = null,
            times = times,
            pairBreak = null,
            resampleHz = resampleHz,
            minDurationS = minDurationS
        )
    }

    /** 带时间戳与断层标记的频域接口：仅对通过规范质控的最长连续段做 Welch 分析 */
    @JvmName("computeFrequencySamples")
    fun computeFrequency(
        samples: List<RrSample>,
        beatQuality: List<Float>? = null,
        resampleHz: Double = DEFAULT_RESAMPLE_HZ,
        minDurationS: Double = DEFAULT_FREQ_MIN_DURATION_S
    ): FrequencyResult {
        if (samples.size < 64) {
            return FrequencyResult(valid = false, reason = "频域分析搏间期不足（需要至少 64 个有效间期）")
        }
        if (beatQuality != null && beatQuality.size != samples.size) {
            require(false) { "beat_quality 必须与 rr_ms 等长" }
        }
        val n = samples.size
        val raw = FloatArray(n)
        val times = DoubleArray(n)
        val pairBreak = BooleanArray(n)
        val t0 = samples[0].timestampMs
        var prevTs = t0
        for (i in 0 until n) {
            val s = samples[i]
            raw[i] = s.rrMs
            val ts = s.timestampMs
            times[i] = (ts - t0) / 1000.0
            if (i > 0) {
                pairBreak[i] = s.discontinuityBefore || (ts - prevTs) > MAX_CONTIGUOUS_GAP_MS
            }
            prevTs = ts
        }
        return computeFrequencyInternal(
            rrMs = raw,
            beatQuality = beatQuality?.toFloatArray(),
            times = times,
            pairBreak = pairBreak,
            resampleHz = resampleHz,
            minDurationS = minDurationS
        )
    }

    private fun computeFrequencyInternal(
        rrMs: FloatArray,
        beatQuality: FloatArray?,
        times: DoubleArray,
        pairBreak: BooleanArray?,
        resampleHz: Double,
        minDurationS: Double
    ): FrequencyResult {
        val n = rrMs.size
        if (n < 64) {
            return FrequencyResult(valid = false, reason = "频域分析搏间期不足（需要至少 64 个有效间期）")
        }
        if (!(resampleHz > 0.0) || !resampleHz.isFinite()) {
            return FrequencyResult(valid = false, reason = "重采样频率无效")
        }

        // 与时间域一致的质控：范围 / 质量 / 邻近 7 搏中位数 ±20%
        val valid = BooleanArray(n)
        for (i in 0 until n) {
            val v = rrMs[i]
            var ok = v.isFinite() && v >= MIN_VALID_RR_MS && v <= MAX_VALID_RR_MS
            if (ok && beatQuality != null) {
                val q = beatQuality[i]
                ok = q.isFinite() && q >= DEFAULT_MIN_BEAT_QUALITY
            }
            valid[i] = ok
        }
        val radius = DEFAULT_LOCAL_RADIUS
        val buffer = FloatArray(2 * radius + 1)
        for (i in 0 until n) {
            if (!valid[i]) continue
            val lo = max(0, i - radius)
            val hi = min(n, i + radius + 1)
            var count = 0
            for (j in lo until hi) if (valid[j]) buffer[count++] = rrMs[j]
            if (count == 0) {
                valid[i] = false
                continue
            }
            Arrays.sort(buffer, 0, count)
            val m = if (count % 2 == 1) {
                buffer[count / 2]
            } else {
                (buffer[count / 2 - 1] + buffer[count / 2]) / 2f
            }
            if (!m.isFinite() || m <= 0f || abs(rrMs[i] - m) / m > DEFAULT_LOCAL_JUMP_RATIO) {
                valid[i] = false
            }
        }

        // 切分连续有效段（断层处不跨段插值），选择时长最长的段
        var bestStart = -1
        var bestEnd = -1
        var bestDuration = 0.0
        var segStart = -1
        for (i in 0 until n) {
            val breakHere = i > 0 && (
                (pairBreak != null && pairBreak[i]) ||
                    !(times[i] - times[i - 1] > 0.0)
                )
            if (!valid[i] || breakHere) {
                if (segStart >= 0) {
                    val end = i - 1
                    if (end - segStart + 1 >= 64) {
                        val d = times[end] - times[segStart]
                        if (d > bestDuration) {
                            bestDuration = d
                            bestStart = segStart
                            bestEnd = end
                        }
                    }
                }
                segStart = if (valid[i]) i else -1
            } else if (segStart < 0) {
                segStart = i
            }
        }
        if (segStart >= 0) {
            val end = n - 1
            if (end - segStart + 1 >= 64) {
                val d = times[end] - times[segStart]
                if (d > bestDuration) {
                    bestDuration = d
                    bestStart = segStart
                    bestEnd = end
                }
            }
        }
        if (bestStart < 0 || bestEnd - bestStart + 1 < 64) {
            return FrequencyResult(
                valid = false,
                reason = "连续有效搏间期不足（需要至少 64 个有效间期）"
            )
        }
        val duration = bestDuration
        if (duration < minDurationS) {
            return FrequencyResult(
                valid = false,
                reason = "频域分析需要更长窗口（至少 ${minDurationS.toInt()} 秒，当前 ${duration.toInt()} 秒）",
                durationS = duration.toFloat()
            )
        }

        val count = bestEnd - bestStart + 1
        val segTimes = DoubleArray(count)
        val segRr = DoubleArray(count)
        for (i in 0 until count) {
            segTimes[i] = times[bestStart + i] - times[bestStart]
            segRr[i] = rrMs[bestStart + i].toDouble()
        }

        val step = 1.0 / resampleHz
        val m = (ceil((duration - 1e-9) / step)).toInt().coerceAtLeast(1)
        if (m < 128) {
            return FrequencyResult(
                valid = false,
                reason = "重采样点不足",
                durationS = duration.toFloat()
            )
        }

        val signal = DoubleArray(m)
        var ptr = 0
        for (i in 0 until m) {
            val t = i * step
            while (ptr < count - 2 && segTimes[ptr + 1] < t) ptr++
            signal[i] = interpolateAt(segTimes, segRr, ptr, t)
        }

        // 线性去趋势
        var tSum = 0.0
        var ySum = 0.0
        for (i in 0 until m) {
            tSum += i * step
            ySum += signal[i]
        }
        val tMean = tSum / m
        val yMean = ySum / m
        var num = 0.0
        var den = 0.0
        for (i in 0 until m) {
            val dt = i * step - tMean
            num += dt * (signal[i] - yMean)
            den += dt * dt
        }
        val slope = if (den > 0.0) num / den else 0.0
        val intercept = yMean - slope * tMean
        for (i in 0 until m) {
            val t = i * step
            signal[i] -= (slope * t + intercept)
        }

        val nperseg = min(256, m)
        if (nperseg < 2) {
            return FrequencyResult(valid = false, reason = "Welch 分段失败", durationS = duration.toFloat())
        }
        val segStep = nperseg / 2
        val segCount = (m - nperseg) / segStep + 1
        if (segCount <= 0) {
            return FrequencyResult(valid = false, reason = "Welch 分段失败", durationS = duration.toFloat())
        }

        // 5 分钟长窗几乎总是 nperseg = 256：复用预计算的 Hann 窗，避免每 30 秒重复 cos 计算
        val window: DoubleArray = if (nperseg == HANN_256.size) {
            HANN_256
        } else {
            DoubleArray(nperseg) { idx ->
                if (nperseg == 1) 1.0 else 0.5 - 0.5 * cos(2.0 * PI * idx / (nperseg - 1))
            }
        }
        val sumW2 = if (nperseg == HANN_256.size) {
            HANN_256_SUM_SQ
        } else {
            var acc = 0.0
            for (w in window) acc += w * w
            acc
        }
        if (sumW2 <= 0.0) {
            return FrequencyResult(valid = false, reason = "Welch 窗函数无效", durationS = duration.toFloat())
        }

        val half = nperseg / 2
        val psdSum = DoubleArray(half + 1)
        val re = DoubleArray(nperseg)
        val im = DoubleArray(nperseg)
        val useFft = (nperseg and (nperseg - 1)) == 0
        for (s in 0 until segCount) {
            val start = s * segStep
            for (i in 0 until nperseg) {
                re[i] = signal[start + i] * window[i]
                im[i] = 0.0
            }
            if (useFft) {
                fftInPlace(re, im)
                for (k in 0..half) {
                    val power = (re[k] * re[k] + im[k] * im[k]) / (resampleHz * sumW2)
                    val scale = if (nperseg % 2 == 0) {
                        if (k in 1 until half) 2.0 else 1.0
                    } else {
                        if (k >= 1) 2.0 else 1.0
                    }
                    psdSum[k] += power * scale
                }
            } else {
                // 非 2 的幂回退：直接 DFT
                for (k in 0..half) {
                    val angStep = -2.0 * PI * k / nperseg
                    val cStep = cos(angStep)
                    val sStep = sin(angStep)
                    var c = 1.0
                    var sv = 0.0
                    var rr = 0.0
                    var ii = 0.0
                    for (i in 0 until nperseg) {
                        rr += re[i] * c
                        ii += re[i] * sv
                        val nc = c * cStep - sv * sStep
                        val ns = sv * cStep + c * sStep
                        c = nc
                        sv = ns
                    }
                    var p = (rr * rr + ii * ii) / (resampleHz * sumW2)
                    val scale = if (nperseg % 2 == 0) {
                        if (k in 1 until half) 2.0 else 1.0
                    } else {
                        if (k >= 1) 2.0 else 1.0
                    }
                    psdSum[k] += p * scale
                }
            }
        }
        // 直接在累加 PSD 上归一化积分，避免额外分配 psd 数组
        var lf = 0.0
        var hf = 0.0
        for (k in 0 until half) {
            val f0 = k * resampleHz / nperseg
            val f1 = (k + 1) * resampleHz / nperseg
            val p0 = psdSum[k] / segCount
            val p1 = psdSum[k + 1] / segCount
            val bandPower = (p0 + p1) * 0.5 * (f1 - f0)
            val mid = (f0 + f1) * 0.5
            if (mid >= 0.04 && mid < 0.15) lf += bandPower
            if (mid >= 0.15 && mid <= 0.40) hf += bandPower
        }
        if (!lf.isFinite() || !hf.isFinite()) {
            return FrequencyResult(valid = false, reason = "频域积分结果无效", durationS = duration.toFloat())
        }

        return FrequencyResult(
            valid = true,
            reason = "",
            durationS = duration.toFloat(),
            lfPowerMs2 = lf.toFloat(),
            hfPowerMs2 = hf.toFloat(),
            lfHfRatio = if (hf > 0.0) (lf / hf).toFloat() else null
        )
    }

    /** 预计算 256 点 Hann 窗（只读，线程安全） */
    private val HANN_256: DoubleArray = DoubleArray(256) { idx ->
        0.5 - 0.5 * cos(2.0 * PI * idx / 255.0)
    }
    private val HANN_256_SUM_SQ: Double = HANN_256.sumOf { it * it }

    /** 原地 radix-2 FFT（长度必须是 2 的幂） */
    private fun fftInPlace(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        if (n <= 1) return
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wLenR = cos(angle)
            val wLenI = sin(angle)
            val halfLen = len / 2
            var i = 0
            while (i < n) {
                var wR = 1.0
                var wI = 0.0
                for (k in 0 until halfLen) {
                    val uR = re[i + k]
                    val uI = im[i + k]
                    val vR = re[i + k + halfLen] * wR - im[i + k + halfLen] * wI
                    val vI = re[i + k + halfLen] * wI + im[i + k + halfLen] * wR
                    re[i + k] = uR + vR
                    im[i + k] = uI + vI
                    re[i + k + halfLen] = uR - vR
                    im[i + k + halfLen] = uI - vI
                    val nextWR = wR * wLenR - wI * wLenI
                    val nextWI = wR * wLenI + wI * wLenR
                    wR = nextWR
                    wI = nextWI
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun interpolateAt(xs: DoubleArray, ys: DoubleArray, hint: Int, x: Double): Double {
        val last = xs.size - 1
        if (x <= xs[0]) return ys[0]
        if (x >= xs[last]) return ys[last]
        var lo = hint.coerceIn(0, last - 1)
        while (lo < last - 1 && xs[lo + 1] < x) lo++
        while (lo > 0 && xs[lo] > x) lo--
        val hi = lo + 1
        val span = xs[hi] - xs[lo]
        if (span <= 0.0) return ys[lo]
        return ys[lo] + ((x - xs[lo]) / span) * (ys[hi] - ys[lo])
    }
}
