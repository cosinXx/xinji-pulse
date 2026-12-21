package com.focusflow.app.algorithms

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * 个人基线计算器（v5.1 升级，参考 Hovsepian et al. 2015 cStress / Plews et al. 2013）：
 *  - 使用稳健中位数（Median）与 MAD（1.4826 × MAD）替代易受极端值影响的 20 分位数；
 *  - 经验贝叶斯平滑过渡：30..119 样本为临时基线（isProvisional=true），≥120 样本为成熟基线；
 *  - HRV 按 60 秒等长窗口切分（避免按样本数切分导致不同心率下窗口时长不均），
 *    过滤伪影率 > 5% 或有效拍 < 20 的低质窗口，计算 RMSSD / lnRMSSD / SDNN 基线。
 */
object BaselineCalculator {

    /** 生成临时基线所需的最少有效心率采样数 */
    const val MIN_SAMPLES = 30

    /** 成熟基线所需的最少有效心率采样数 */
    const val MATURE_SAMPLES = 120

    /** HRV 基线切分窗口时长（60 秒，Task Force 1996 短窗标准） */
    private const val HRV_WINDOW_MS = 60_000L

    fun compute(readings: List<HrReading>, now: Long = System.currentTimeMillis()): BaselineProfile {
        val valid = readings.filter { it.bpm in 35..220 && it.contactDetected != false }
        if (valid.size < MIN_SAMPLES) {
            return BaselineProfile(
                restingHr = null,
                hrvRmssd = null,
                sampleCount = valid.size,
                updatedAt = now,
                isProvisional = true
            )
        }

        val bpms = valid.map { it.bpm.toFloat() }
        val restingHr = medianOf(bpms)
        val hrMad = 1.4826f * medianOf(bpms.map { abs(it - restingHr) })
        val isProvisional = valid.size < MATURE_SAMPLES

        // 按 60 秒等长窗口切分真实 RR 间期，使用规范层 HrvSpecCalculator 质量门控后计算基线 HRV
        val sorted = valid.sortedBy { it.timestamp }
        val rmssdList = ArrayList<Float>()
        val lnRmssdList = ArrayList<Float>()
        val sdnnList = ArrayList<Float>()

        if (sorted.any { it.rrIntervalsMs.isNotEmpty() }) {
            var winStart = sorted.first().timestamp
            val winSamples = ArrayList<RrSample>()
            var lastRrTs = 0L

            fun flushWindow() {
                if (winSamples.size >= 20) {
                    val td = HrvSpecCalculator.computeTimeDomain(winSamples)
                    if (td.valid && td.rmssdMs != null && td.rmssdMs!! > 0f) {
                        val totalRrMs = winSamples.sumOf { s ->
                            if (s.rrMs.isFinite() && s.rrMs > 0f) s.rrMs.toDouble() else 0.0
                        }
                        rmssdList.add(td.rmssdMs!!)
                        td.lnRmssd?.let { lnRmssdList.add(it) }
                        if (totalRrMs >= HRV_WINDOW_MS - 5_000.0 && td.sdnnMs != null) {
                            sdnnList.add(td.sdnnMs!!)
                        }
                    }
                }
                winSamples.clear()
            }

            for (r in sorted) {
                if (r.timestamp - winStart >= HRV_WINDOW_MS && winSamples.isNotEmpty()) {
                    flushWindow()
                    winStart = r.timestamp
                }
                val rrList = r.rrIntervalsMs
                if (rrList.isEmpty()) continue
                // Bluetooth SIG HRS v1.0：同包多 RR 按时间戳倒推重建，跨断层标记 discontinuityBefore
                var totalRrMs = 0.0
                for (rr in rrList) {
                    if (rr.isFinite() && rr > 0f) totalRrMs += rr
                }
                var cursorTs = (r.timestamp - totalRrMs.toLong()).coerceAtLeast(0L)
                for ((idx, rr) in rrList.withIndex()) {
                    val discontinuity = if (idx == 0) {
                        r.rrDiscontinuityBefore || (lastRrTs > 0L && cursorTs - lastRrTs > 3_500L)
                    } else {
                        false
                    }
                    winSamples.add(RrSample(cursorTs, rr, discontinuity))
                    lastRrTs = cursorTs
                    if (rr.isFinite() && rr > 0f) cursorTs += rr.toLong()
                }
            }
            flushWindow()
        }

        val hrvRmssd = if (rmssdList.isNotEmpty()) medianOf(rmssdList) else null
        val lnRmssd = if (lnRmssdList.isNotEmpty()) {
            val meanLn = lnRmssdList.map { it.toDouble() }.average()
            exp(meanLn).toFloat()
        } else hrvRmssd?.takeIf { it > 0f }?.let { ln(it.toDouble()).toFloat() }
        val hrvMad = if (lnRmssdList.size >= 2) {
            val medLn = medianOf(lnRmssdList)
            1.4826f * medianOf(lnRmssdList.map { abs(it - medLn) })
        } else null
        val sdnn = if (sdnnList.isNotEmpty()) medianOf(sdnnList) else null

        return BaselineProfile(
            restingHr = restingHr,
            hrvRmssd = hrvRmssd,
            sampleCount = valid.size,
            updatedAt = now,
            hrMad = hrMad,
            hrvMad = hrvMad,
            lnRmssd = lnRmssd,
            sdnn = sdnn,
            isProvisional = isProvisional
        )
    }

    private fun medianOf(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        val m = sorted.size
        return if (m % 2 == 1) sorted[m / 2] else (sorted[m / 2 - 1] + sorted[m / 2]) / 2f
    }

    const val MIN_HR_SAMPLES = MIN_SAMPLES
    const val MIN_SESSION_MS = 5 * 60_000L
    const val MAX_HR = 160
    const val MIN_HR = 40
}
