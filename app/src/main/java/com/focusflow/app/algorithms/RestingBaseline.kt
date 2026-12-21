package com.focusflow.app.algorithms

/**
 * 算法 v6.0 规范层：单次静息基线会话结果（规范建议 ≥ 3 次独立 5 分钟静息测量）。
 *
 * 只有通过质量门的会话才会生成该对象（数据跨度 ≥ 5 分钟、时间覆盖率与有效心搏比例 ≥ 80%、
 * 有效间期 ≥ 20 且时域 HRV 有效）；未通过时收集器返回 null，不伪造基线。
 */
data class RestingBaselineSession(
    val startedAt: Long,
    val durationMs: Long,
    /** 会话平均心率（由有效 NN 间期均值换算） */
    val hrMeanBpm: Float,
    val rmssdMs: Float,
    /** ln(RMSSD)，用于个体基线稳健标准化 */
    val lnRmssd: Float,
    val sdnnMs: Float? = null,
    val validBeatFraction: Float = 0f,
    val nValidIntervals: Int = 0
) {
    fun isFinite(): Boolean =
        hrMeanBpm.isFinite() && hrMeanBpm > 0f &&
            rmssdMs.isFinite() && rmssdMs > 0f &&
            lnRmssd.isFinite()
}

/**
 * 单次静息基线会话收集器（纯 Kotlin，无 Android / 第三方依赖）。
 *
 * 使用方式：
 *  1. 用户静坐 5 分钟，期间把设备的带时间戳 RR/IBI 读数交给 [addReading]；
 *  2. 数据覆盖满 5 分钟后调用 [finish]；质量不达标返回 null（提示重新采集）；
 *  3. 至少完成 3 次独立会话后，用 [PersonalBaseline.fromRestingSessions] 建立个体基线。
 *
 * 注意：设备只提供每秒平均 BPM 而没有 RR/IBI 时，收集器不会产生有效会话（无法计算 HRV）。
 */
class RestingBaselineCollector(
    private val requiredDurationMs: Long = DEFAULT_DURATION_MS,
    private val minValidFraction: Float = HrvSpecCalculator.DEFAULT_MIN_VALID_FRACTION,
    private val minIntervals: Int = HrvSpecCalculator.DEFAULT_MIN_INTERVALS,
    private val minTimeCoverage: Float = DEFAULT_MIN_TIME_COVERAGE
) {
    private val samples = ArrayList<RrSample>()
    private var lastSampleEndTs: Long = 0L

    val sampleCount: Int get() = samples.size
    val startedAtMs: Long? get() = samples.firstOrNull()?.timestampMs

    /** 接收一条设备读数：仅采纳有效读数（心率范围与佩戴检测通过）的 RR 间期 */
    fun addReading(reading: HrReading) {
        if (reading.bpm !in 35..220 || reading.contactDetected == false) return
        val rrList = reading.rrIntervalsMs
        if (rrList.isEmpty()) return
        val totalRrMs = rrList.sumOf { rr ->
            if (rr.isFinite() && rr > 0f) rr.toDouble() else 0.0
        }.toLong()
        var cursorTs = reading.timestamp - totalRrMs
        for ((idx, rr) in rrList.withIndex()) {
            val discontinuity = if (idx == 0) reading.rrDiscontinuityBefore else false
            addSample(RrSample(timestampMs = cursorTs, rrMs = rr, discontinuityBefore = discontinuity))
            cursorTs += if (rr.isFinite() && rr > 0f) rr.toLong() else 0L
        }
    }

    fun addSample(sample: RrSample) {
        if (!sample.rrMs.isFinite() || sample.rrMs <= 0f) return
        if (samples.isEmpty()) {
            lastSampleEndTs = sample.timestampMs
        }
        samples.add(sample)
        lastSampleEndTs = sample.timestampMs + sample.rrMs.toLong()
    }

    /** 已采集的墙钟时长（毫秒，用于界面进度；数据跨度判定见 [dataSpanMs]） */
    fun elapsedMs(now: Long): Long {
        val start = startedAtMs ?: return 0L
        return (now - start).coerceAtLeast(0L)
    }

    fun progress(now: Long): Float =
        if (requiredDurationMs <= 0L) 1f
        else (elapsedMs(now).toFloat() / requiredDurationMs.toFloat()).coerceIn(0f, 1f)

    /** 数据本身覆盖的时长（最晚心搏结束 − 最早心搏开始） */
    fun dataSpanMs(): Long {
        val start = startedAtMs ?: return 0L
        return (lastSampleEndTs - start).coerceAtLeast(0L)
    }

    fun isDataComplete(): Boolean = dataSpanMs() >= requiredDurationMs

    /**
     * 结束并校验本次静息会话：
     *  - 数据跨度 ≥ 5 分钟；
     *  - 时间覆盖率 = ΣRR / 数据跨度 ≥ 80%（防止长时间丢包只采到零散心搏）；
     *  - 有效心搏比例 ≥ 80%、有效间期 ≥ 20（由 [HrvSpecCalculator.computeTimeDomain] 门控）。
     * 任一不满足返回 null。
     */
    fun finish(): RestingBaselineSession? {
        if (samples.isEmpty()) return null
        val span = dataSpanMs()
        if (span < requiredDurationMs) return null
        var covered = 0.0
        for (s in samples) {
            if (s.rrMs.isFinite() && s.rrMs > 0f) covered += s.rrMs
        }
        if (span > 0L && covered / span.toDouble() < minTimeCoverage) return null
        val td = HrvSpecCalculator.computeTimeDomain(
            samples = samples,
            minValidFraction = minValidFraction,
            minIntervals = minIntervals
        )
        if (!td.valid) return null
        val hr = td.hrMeanBpm?.takeIf { it.isFinite() && it > 0f } ?: return null
        val rmssd = td.rmssdMs?.takeIf { it.isFinite() && it > 0f } ?: return null
        val ln = td.lnRmssd?.takeIf { it.isFinite() } ?: return null
        return RestingBaselineSession(
            startedAt = samples.first().timestampMs,
            durationMs = span,
            hrMeanBpm = hr,
            rmssdMs = rmssd,
            lnRmssd = ln,
            sdnnMs = td.sdnnMs?.takeIf { it.isFinite() },
            validBeatFraction = td.validBeatFraction,
            nValidIntervals = td.nValidIntervals
        )
    }

    fun reset() {
        samples.clear()
        lastSampleEndTs = 0L
    }

    companion object {
        const val DEFAULT_DURATION_MS = 5 * 60_000L
        const val DEFAULT_MIN_TIME_COVERAGE = 0.80f
    }
}

/** 静息基线会话的极简持久化编解码（DataStore 存字符串，无第三方依赖） */
object RestingBaselineCodec {
    const val MAX_SESSIONS = 10
    private const val ENTRY_SEPARATOR = ";"
    private const val FIELD_SEPARATOR = ","

    fun encode(sessions: List<RestingBaselineSession>): String =
        sessions.takeLast(MAX_SESSIONS).joinToString(ENTRY_SEPARATOR) { s ->
            listOf(
                s.startedAt.toString(),
                s.durationMs.toString(),
                s.hrMeanBpm.toString(),
                s.rmssdMs.toString(),
                s.lnRmssd.toString(),
                s.sdnnMs?.takeIf { it.isFinite() }?.toString() ?: "NaN",
                s.validBeatFraction.toString(),
                s.nValidIntervals.toString()
            ).joinToString(FIELD_SEPARATOR)
        }

    fun decode(raw: String): List<RestingBaselineSession> {
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<RestingBaselineSession>()
        for (entry in raw.split(ENTRY_SEPARATOR)) {
            if (entry.isBlank()) continue
            val f = entry.split(FIELD_SEPARATOR)
            if (f.size < 8) continue
            val startedAt = f[0].toLongOrNull() ?: continue
            val duration = f[1].toLongOrNull() ?: continue
            val hr = f[2].toFloatOrNull() ?: continue
            val rmssd = f[3].toFloatOrNull() ?: continue
            val ln = f[4].toFloatOrNull() ?: continue
            val sdnn = f[5].toFloatOrNull()?.takeIf { it.isFinite() }
            val fraction = f[6].toFloatOrNull() ?: continue
            val count = f[7].toIntOrNull() ?: continue
            if (duration <= 0L || !hr.isFinite() || hr <= 0f || !rmssd.isFinite() || rmssd <= 0f || !ln.isFinite()) {
                continue
            }
            out.add(
                RestingBaselineSession(
                    startedAt = startedAt,
                    durationMs = duration,
                    hrMeanBpm = hr,
                    rmssdMs = rmssd,
                    lnRmssd = ln,
                    sdnnMs = sdnn,
                    validBeatFraction = fraction,
                    nValidIntervals = count
                )
            )
        }
        return out.takeLast(MAX_SESSIONS)
    }
}
