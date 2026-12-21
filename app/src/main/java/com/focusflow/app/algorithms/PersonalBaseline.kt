package com.focusflow.app.algorithms

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * 算法 v6.0 规范层：个体静息基线（中位数 / 稳健 MAD 尺度）与相对生理唤醒指数。
 *
 * 规范要点：
 *  - 基线应来自 ≥ 3 次独立 5 分钟静息会话；本类同时提供从既有 [BaselineProfile] 的适配；
 *  - b_x = median(x)，s_x = max(s_min, 1.4826 × MAD)，HR 的 s_min = 1 bpm，lnRMSSD 的 s_min = 0.05；
 *  - z_HR = (HR - b_HR) / s_HR；z_HRV_down = (b_lnRMSSD - lnRMSSD) / s_lnRMSSD，z_HRV_down > 0 表示 HRV 低于个人基线；
 *  - 相对生理唤醒指数 A = 100 × σ(0.5 z_HR + 0.5 z_HRV_down)，z 截断到 [-4, 4]；
 *  - 该指数只表示「相对个人静息的生理唤醒」，不等同于压力，也不是专注度；
 *  - 运动、兴奋、疼痛、咖啡因和心理压力都可能使其升高，因此不能命名为压力。
 */
data class PersonalBaseline(
    val hrMedianBpm: Float,
    val hrScaleBpm: Float,
    val lnRmssdMedian: Float,
    val lnRmssdScale: Float,
    val sessionCount: Int = 0,
    val provisional: Boolean = false
) {
    data class Standardized(val zHr: Float, val zHrvDown: Float)

    data class Activation(val index: Float, val zHr: Float, val zHrvDown: Float)

    fun standardize(hrBpm: Float, lnRmssd: Float): Standardized? {
        if (!hrBpm.isFinite() || !lnRmssd.isFinite()) return null
        if (!hrScaleBpm.isFinite() || hrScaleBpm <= 0f) return null
        if (!lnRmssdScale.isFinite() || lnRmssdScale <= 0f) return null
        val zHr = ((hrBpm - hrMedianBpm) / hrScaleBpm).coerceIn(-Z_CLIP, Z_CLIP)
        val zHrvDown = ((lnRmssdMedian - lnRmssd) / lnRmssdScale).coerceIn(-Z_CLIP, Z_CLIP)
        return Standardized(zHr, zHrvDown)
    }

    fun relativeActivation(hrBpm: Float, lnRmssd: Float): Activation? {
        val z = standardize(hrBpm, lnRmssd) ?: return null
        val index = RelativeActivation.index(z.zHr, z.zHrvDown)
        return Activation(index = index, zHr = z.zHr, zHrvDown = z.zHrvDown)
    }

    /** 仅返回 0..100 的相对生理唤醒指数；无有效输入时返回 null */
    fun relativeActivationIndex(hrBpm: Float, lnRmssd: Float): Float? =
        relativeActivation(hrBpm, lnRmssd)?.index

    companion object {
        const val MIN_SESSIONS = 3
        const val MIN_HR_SCALE = 1.0f
        const val MIN_LN_SCALE = 0.05f
        const val Z_CLIP = 4.0f
        private const val MAD_FACTOR = 1.4826

        /**
         * 从 ≥ 3 次独立静息会话的规范层 HRV 特征构建稳健基线。
         * 有效会话不足 3 次时返回 null（不强行建立基线）。
         */
        fun fromSessions(sessions: List<HrvSpecCalculator.TimeDomain>): PersonalBaseline? {
            val valid = sessions.filter { s ->
                s.valid &&
                    s.hrMeanBpm?.isFinite() == true &&
                    s.lnRmssd?.isFinite() == true
            }
            if (valid.size < MIN_SESSIONS) return null
            val hr = valid.map { it.hrMeanBpm!!.toDouble() }
            val ln = valid.map { it.lnRmssd!!.toDouble() }
            val hrMed = median(hr)
            val lnMed = median(ln)
            val hrMad = MAD_FACTOR * median(hr.map { abs(it - hrMed) })
            val lnMad = MAD_FACTOR * median(ln.map { abs(it - lnMed) })
            return PersonalBaseline(
                hrMedianBpm = hrMed.toFloat(),
                hrScaleBpm = max(MIN_HR_SCALE.toDouble(), hrMad).toFloat(),
                lnRmssdMedian = lnMed.toFloat(),
                lnRmssdScale = max(MIN_LN_SCALE.toDouble(), lnMad).toFloat(),
                sessionCount = valid.size,
                provisional = false
            )
        }

        /**
         * 从静息基线会话（≥ 3 次独立 5 分钟静息采集）构建个体基线。
         * 有效会话不足 3 次时返回 null（不强行建立基线）。
         */
        fun fromRestingSessions(sessions: List<RestingBaselineSession>): PersonalBaseline? {
            val domains = sessions.map { s ->
                HrvSpecCalculator.TimeDomain(
                    valid = s.isFinite(),
                    hrMeanBpm = s.hrMeanBpm.takeIf { it.isFinite() },
                    lnRmssd = s.lnRmssd.takeIf { it.isFinite() }
                )
            }
            return fromSessions(domains)
        }

        /**
         * 从既有 [BaselineProfile] 适配规范基线。
         * 注意：既有 profile.lnRmssd 存的是 lnRMSSD 的几何均值（单位 ms），这里换算为 ln(ms)。
         * 缺少静息心率或 HRV 基线时返回 null；MAD 缺失时按 s_min 下限处理。
         */
        fun fromProfile(profile: BaselineProfile?): PersonalBaseline? {
            if (profile == null) return null
            val hr = profile.restingHr?.takeIf { it.isFinite() && it > 0f } ?: return null
            val lnRmssd = when {
                profile.lnRmssd?.let { it.isFinite() && it > 0f } == true ->
                    ln(profile.lnRmssd.toDouble()).toFloat()
                profile.hrvRmssd?.let { it.isFinite() && it > 0f } == true ->
                    ln(profile.hrvRmssd.toDouble()).toFloat()
                else -> return null
            }
            val hrScale = max(MIN_HR_SCALE, profile.hrMad?.takeIf { it.isFinite() && it > 0f } ?: 0f)
            val lnScale = max(MIN_LN_SCALE, profile.hrvMad?.takeIf { it.isFinite() && it > 0f } ?: 0f)
            return PersonalBaseline(
                hrMedianBpm = hr,
                hrScaleBpm = hrScale,
                lnRmssdMedian = lnRmssd,
                lnRmssdScale = lnScale,
                sessionCount = profile.sampleCount,
                provisional = profile.isProvisional || profile.sampleCount < BaselineCalculator.MATURE_SAMPLES
            )
        }

        private fun median(values: List<Double>): Double {
            val sorted = values.sorted()
            val m = sorted.size
            return if (m % 2 == 1) sorted[m / 2] else (sorted[m / 2 - 1] + sorted[m / 2]) / 2.0
        }
    }
}

/** 相对生理唤醒指数数学工具（未校准时原型参数：等权 0.5 / 0.5，平滑 α = 0.20） */
object RelativeActivation {

    const val SMOOTH_ALPHA = 0.20f

    /** 数值稳定的 logistic 函数 */
    fun sigmoid(x: Double): Double = when {
        x >= 0.0 -> 1.0 / (1.0 + exp(-x))
        else -> {
            val e = exp(x)
            e / (1.0 + e)
        }
    }

    /** 由两个截断到 [-4, 4] 的 z 分数得到 0..100 相对生理唤醒指数 */
    fun index(zHr: Float, zHrvDown: Float): Float {
        val z1 = zHr.coerceIn(-4f, 4f).toDouble()
        val z2 = zHrvDown.coerceIn(-4f, 4f).toDouble()
        return (100.0 * sigmoid(0.5 * z1 + 0.5 * z2)).toFloat()
    }

    /** 一阶指数平滑：current 无效返回 null；previous 无效时直接返回 current */
    fun smooth(current: Float?, previous: Float?, alpha: Float = SMOOTH_ALPHA): Float? {
        if (current == null || !current.isFinite()) return null
        if (previous == null || !previous.isFinite()) return current.coerceIn(0f, 100f)
        val a = alpha.coerceIn(0.01f, 1f)
        return (a * current + (1f - a) * previous).coerceIn(0f, 100f)
    }
}
