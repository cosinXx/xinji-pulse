package com.focusflow.app.algorithms

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * 辅助「学习行为分」估算器（v6 起不再是规范专注度）：
 *  - 按附件规范，压力 / 专注分数只能由已校准模型输出，这里的行为 + 任务分数降级为辅助指标；
 *  - 输出明确标记 auxiliary=true，UI 必须标注为「学习行为分」而非规范专注度；
 *  - 权重沿用 0.40/0.25/0.20/0.15，四舍五入到 1 位小数并保留 scoreFine；
 *  - 有效时长曲线取消 15–120 分钟固定平台，改为全程缓慢连续变化；
 *  - 未授权使用统计时退化为「有效专注时长 + 目标推进」，置信度受限；
 *  - 任一模态数据不足时不伪造数据，不强行给分。
 */
class FocusEstimator {

    private var lastScoreFine: Float? = null
    private var lastState: FocusState = FocusState.IDLE

    /** 重置趋势状态（会话重置、断连或暂停时调用） */
    fun reset() {
        lastScoreFine = null
        lastState = FocusState.IDLE
    }

    /**
     * 学习行为分估算入口（辅助指标，不作为规范专注度输出）。
     */
    fun estimate(
        state: FocusState,
        elapsedStudyMs: Long,
        behavior: BehaviorSignals?,
        calibrationDone: Boolean = true,
        timestamp: Long = System.currentTimeMillis(),
        windowMs: Long = 120_000L,
        dataQuality: Float = 1f
    ): FocusResult {
        if (state != lastState) {
            lastScoreFine = null
            lastState = state
        }
        if (state == FocusState.IDLE) {
            return unavailable(
                state = FocusState.IDLE,
                reason = "未处于自习状态",
                timestamp = timestamp,
                windowMs = windowMs,
                dataQuality = dataQuality
            )
        }
        if (state == FocusState.PAUSED) {
            return unavailable(
                state = FocusState.PAUSED,
                reason = "自习已暂停",
                timestamp = timestamp,
                windowMs = windowMs,
                dataQuality = dataQuality
            )
        }
        if (elapsedStudyMs < MIN_STUDY_MS) {
            return unavailable(
                state = FocusState.STUDYING,
                reason = "有效专注时长不足 1 分钟",
                timestamp = timestamp,
                windowMs = windowMs,
                dataQuality = dataQuality
            )
        }

        val durationScore = smoothDurationScore(elapsedStudyMs, behavior?.microBreakMs ?: 0L)
        val goalScore = behavior?.goalProgress
            ?.takeIf { it.isFinite() }
            ?.let { goalScoreOf(it.coerceIn(0f, 2f)) }
        val hasUsageAccess = behavior?.usageAccessGranted == true
        val components = ArrayList<MetricComponent>(4)

        val rawScore: Float
        val confidence: Float
        val reason: String
        var behaviorDimension: Float? = null
        var continuityDimension: Float? = null

        if (hasUsageAccess && behavior != null) {
            val hasDistractionData = behavior.distractionRatio?.takeIf { it.isFinite() } != null ||
                behavior.currentAppIsDistraction != null
            val hasSwitchData = (behavior.switchCount?.let { it >= 0 } == true) ||
                (behavior.toolSwitchCount?.let { it >= 0 } == true)

            if (hasDistractionData) {
                val distraction = computeDistractionScore(behavior, timestamp)
                behaviorDimension = distraction
                components.add(MetricComponent("分心控制", distraction, 0.40f))
            }
            if (hasSwitchData) {
                val continuity = computeContinuityScore(behavior, elapsedStudyMs)
                continuityDimension = continuity
                components.add(MetricComponent("任务连续性", continuity, 0.25f))
            }
            components.add(MetricComponent("有效专注时长", durationScore, 0.20f))
            if (goalScore != null) {
                components.add(MetricComponent("目标推进", goalScore, 0.15f))
            }

            val weightedSum = components.sumOf { (it.score * it.weight).toDouble() }
            val totalWeight = components.sumOf { it.weight.toDouble() }.toFloat()
            rawScore = if (totalWeight > 0f) {
                (weightedSum.toFloat() / totalWeight)
            } else {
                durationScore
            }
            if (totalWeight > 0f && abs(totalWeight - 1f) > 0.0001f) {
                for (i in components.indices) {
                    components[i] = components[i].copy(weight = components[i].weight / totalWeight)
                }
            }

            val ratioValid = behavior.distractionRatio?.takeIf { it.isFinite() } != null
            val switchPresent = behavior.switchCount != null
            confidence = when {
                ratioValid && switchPresent -> 0.90f
                !ratioValid && !switchPresent -> 0.55f
                else -> 0.72f
            }
            reason = buildAuthorizedReason(behavior, elapsedStudyMs)
        } else {
            if (goalScore != null) {
                components.add(MetricComponent("有效专注时长", durationScore, 0.6f))
                components.add(MetricComponent("目标推进", goalScore, 0.4f))
                rawScore = durationScore * 0.6f + goalScore * 0.4f
                confidence = UNAUTHORIZED_WITH_GOAL_CONFIDENCE_CAP
            } else {
                components.add(MetricComponent("有效专注时长", durationScore, 1f))
                rawScore = durationScore
                confidence = UNAUTHORIZED_DURATION_ONLY_CONFIDENCE_CAP
            }
            reason = "未授权使用统计，仅基于专注时长/目标估算"
        }

        val finalScoreFine = quantize(rawScore.coerceIn(0f, 100f))
        val finalScore = finalScoreFine.roundToInt().coerceIn(0, 100)
        val trend = computeTrend(finalScoreFine)
        lastScoreFine = finalScoreFine

        val taskScore = if (continuityDimension != null) {
            0.55f * continuityDimension + 0.45f * durationScore
        } else {
            durationScore
        }
        val fusionWeights = buildMap {
            if (behaviorDimension != null) put(MODALITY_BEHAVIOR, 0.50f)
            put(MODALITY_TASK, if (behaviorDimension != null) 0.50f else 1.0f)
        }

        return FocusResult(
            score = finalScore,
            scoreFine = finalScoreFine,
            auxiliary = true,
            confidence = confidence,
            reason = reason,
            sufficient = true,
            state = FocusState.STUDYING,
            level = levelOf(finalScore),
            trend = trend,
            components = components,
            availability = Availability.AVAILABLE,
            sampleCount = 1,
            windowMs = windowMs,
            timestamp = timestamp,
            dataQuality = dataQuality,
            physiologyScore = null,
            behaviorScore = behaviorDimension,
            taskScore = taskScore,
            fusionWeights = fusionWeights
        )
    }

    /** 分心控制得分（0..100）：分心占比线性惩罚 + 注意力残留指数衰减（Leroy 2009） */
    private fun computeDistractionScore(behavior: BehaviorSignals, now: Long): Float {
        val ratio = behavior.distractionRatio?.takeIf { it.isFinite() }
        val base = if (ratio != null) {
            (100f - DISTRACTION_RATIO_PENALTY * ratio).coerceIn(0f, 100f)
        } else {
            when (behavior.currentAppIsDistraction) {
                true -> 45f
                false -> 88f
                null -> 75f
            }
        }
        val endedAt = behavior.lastDistractionEndedAt
        val refNow = behavior.nowMs ?: now
        val residuePenalty = if (
            endedAt != null && refNow >= endedAt && behavior.currentAppIsDistraction != true
        ) {
            val elapsed = refNow - endedAt
            if (elapsed < ATTENTION_RESIDUE_WINDOW_MS) {
                (ATTENTION_RESIDUE_MAX_PENALTY * exp(-elapsed.toDouble() / ATTENTION_RESIDUE_TAU_MS)).toFloat()
            } else {
                0f
            }
        } else {
            0f
        }
        return (base - residuePenalty).coerceIn(0f, 100f)
    }

    /** 任务连续性得分（0..100）：每分钟切换次数惩罚，工具切换低权重计入 */
    private fun computeContinuityScore(behavior: BehaviorSignals, elapsedStudyMs: Long): Float {
        val switches = behavior.switchCount?.takeIf { it >= 0 } ?: return 75f
        val toolSwitches = (behavior.toolSwitchCount ?: 0).coerceAtLeast(0)
        val effectiveSwitches = switches + toolSwitches * TOOL_SWITCH_WEIGHT
        val minutes = (elapsedStudyMs / 60_000f).coerceAtLeast(1f)
        val switchesPerMin = effectiveSwitches / minutes
        return (100f - CONTINUITY_PENALTY_PER_SWITCH_PER_MIN * switchesPerMin).coerceIn(15f, 100f)
    }

    private fun computeTrend(scoreFine: Float): MetricTrend {
        val prev = lastScoreFine ?: return MetricTrend.STABLE
        val diff = scoreFine - prev
        return when {
            diff >= TREND_DELTA_FINE -> MetricTrend.RISING
            diff <= -TREND_DELTA_FINE -> MetricTrend.FALLING
            else -> MetricTrend.STABLE
        }
    }

    private fun goalScoreOf(progress: Float): Float {
        if (progress >= 1f) return 100f
        if (progress <= 0f) return 45f
        return 45f + 55f * progress
    }

    /** 有效专注时长得分（含微休息加分，0..100）：全程连续缓慢变化，无固定平台 */
    private fun smoothDurationScore(elapsedStudyMs: Long, microBreakMs: Long): Float {
        val base = durationCurveScore(elapsedStudyMs / 60_000f)
        val microBreakBonus = if (microBreakMs >= MIN_MICRO_BREAK_MS) {
            ((microBreakMs / 60_000f) * 2.5f).coerceAtMost(5f)
        } else {
            0f
        }
        return (base + microBreakBonus).coerceIn(45f, 96f)
    }

    private fun buildAuthorizedReason(behavior: BehaviorSignals, elapsedStudyMs: Long): String {
        val minutes = elapsedStudyMs / 60_000L
        val pct = behavior.distractionRatio
            ?.takeIf { it.isFinite() }
            ?.let { (it.coerceIn(0f, 1f) * 100f).roundToInt() }
        return if (pct != null) {
            "分心应用占比 $pct%；有效专注 $minutes 分钟"
        } else {
            "有效专注 $minutes 分钟"
        }
    }

    private fun unavailable(
        state: FocusState,
        reason: String,
        timestamp: Long,
        windowMs: Long,
        dataQuality: Float
    ): FocusResult = FocusResult(
        score = null,
        scoreFine = null,
        auxiliary = true,
        confidence = 0f,
        reason = reason,
        sufficient = false,
        state = state,
        level = "",
        trend = MetricTrend.STABLE,
        components = emptyList(),
        availability = Availability.UNAVAILABLE,
        sampleCount = 0,
        windowMs = windowMs,
        timestamp = timestamp,
        dataQuality = dataQuality,
        physiologyScore = null,
        behaviorScore = null,
        taskScore = null,
        fusionWeights = emptyMap()
    )

    companion object {
        /** 未授权使用统计时专注度置信度上限 */
        const val UNAUTHORIZED_CONFIDENCE_CAP = 0.45f
        /** 未授权使用统计但设置了目标进度时的专注度置信度上限 */
        const val UNAUTHORIZED_WITH_GOAL_CONFIDENCE_CAP = 0.40f
        /** 未授权且无目标进度、仅时长估算时的置信度上限 */
        const val UNAUTHORIZED_DURATION_ONLY_CONFIDENCE_CAP = 0.35f

        private const val MIN_STUDY_MS = 60_000L
        private const val MIN_MICRO_BREAK_MS = 30_000L
        private const val TREND_DELTA_FINE = 1.0f

        private const val DISTRACTION_RATIO_PENALTY = 82f
        private const val ATTENTION_RESIDUE_MAX_PENALTY = 12f
        private const val ATTENTION_RESIDUE_TAU_MS = 180_000.0
        private const val ATTENTION_RESIDUE_WINDOW_MS = 600_000L
        private const val TOOL_SWITCH_WEIGHT = 0.35f
        private const val CONTINUITY_PENALTY_PER_SWITCH_PER_MIN = 187.5f

        const val MODALITY_BEHAVIOR = "behavior"
        const val MODALITY_TASK = "task"

        /** 将分数四舍五入到 1 位小数 */
        fun quantize(value: Float): Float {
            if (!value.isFinite()) return 0f
            return (value * 10f).roundToInt() / 10f
        }

        /** 专注度等级划分：高（≥75）/ 中（50..74）/ 低（<50） */
        fun levelOf(score: Int): String = when {
            score >= 75 -> "高"
            score >= 50 -> "中"
            else -> "低"
        }

        /**
         * 有效专注时长得分曲线（0..100，不含微休息加分）。
         * 取消旧版 15–120 分钟固定 88 的平台：15 分钟后以指数方式持续缓慢上升，
         * 超过 120 分钟后温和线性回落，保证数值始终保持连续变化。
         */
        fun durationCurveScore(minutes: Float): Float {
            val m = minutes.coerceAtLeast(0f)
            val base = when {
                m < 10f -> {
                    val u = ((m - 1f) / 9f).coerceIn(0f, 1f)
                    val s = u * u * (3f - 2f * u)
                    55f + 20f * s
                }
                m < 15f -> {
                    val u = ((m - 10f) / 5f).coerceIn(0f, 1f)
                    val s = u * u * (3f - 2f * u)
                    75f + 10f * s
                }
                m <= 120f -> {
                    85f + 7f * (1f - exp(-(m - 15f) / 25f))
                }
                else -> {
                    val at120 = 85f + 7f * (1f - exp(-105f / 25f))
                    (at120 - (m - 120f) / 20f).coerceAtLeast(55f)
                }
            }
            return base.coerceIn(45f, 92f)
        }

        /** 有效专注时长得分曲线（0..100，不含微休息加分） */
        fun effectiveDurationScore(elapsedStudyMs: Long): Float =
            durationCurveScore(elapsedStudyMs / 60_000f)
    }
}
