package com.focusflow.app.algorithms

/** 算法版本与参数版本（用于报告与 Algorithm Lab 追溯） */
object AlgorithmVersion {
    const val VERSION = "6.7.3"
    /** 算法参数版本：参数调整时递增，历史记录可追溯 */
    const val PARAMS_VERSION = "params-6.6"
}

/** 一次心率读数（BLE 通知解析结果或内存窗口元素） */
data class HrReading(
    val timestamp: Long,
    val bpm: Int,
    val rrIntervalsMs: List<Float> = emptyList(),
    val contactDetected: Boolean? = null,
    /** 该条读数与上一有效读数之间是否存在 BLE 丢包/时间断层（用于防止跨断层计算 RMSSD） */
    val rrDiscontinuityBefore: Boolean = false,
    /**
     * 可选的运动强度 0..1（如设备提供加速度派生值）。
     * null 表示设备未提供：此时不做运动门控，也不在规范模型特征中伪造运动项。
     */
    val motionIntensity: Float? = null
)

/** 带时间戳与断层标记的 RR 间期样本（Bluetooth SIG HRS v1.0 同包多 RR 重建） */
data class RrSample(
    val timestampMs: Long,
    val rrMs: Float,
    val discontinuityBefore: Boolean = false
)

/** 个人基线（由历史采样统计得到，存入 DataStore） */
data class BaselineProfile(
    val restingHr: Float?,
    val hrvRmssd: Float?,
    val sampleCount: Int,
    val updatedAt: Long,
    /** 稳健离散度（MAD * 1.4826），用于稳健 z-score */
    val hrMad: Float? = null,
    /** HRV 稳健离散度（lnRMSSD 或 RMSSD 的 MAD * 1.4826） */
    val hrvMad: Float? = null,
    /** 几何均值 ln(RMSSD)（Plews et al. 2013） */
    val lnRmssd: Float? = null,
    /** 个人 SDNN 基线（避免用 RMSSD 代理 SDNN 导致共线重复计分） */
    val sdnn: Float? = null,
    /** 是否为临时基线（样本量 30..119，经验贝叶斯平滑过渡阶段） */
    val isProvisional: Boolean = false
)

/** 指标变化趋势（由窗口内前后半段对比得到） */
enum class MetricTrend { RISING, FALLING, STABLE }

/** 结果可用性：UI 只展示 AVAILABLE 的数值 */
enum class Availability { UNAVAILABLE, CALIBRATING, AVAILABLE }

/** 指标分项拆解（用于 UI 展示「为什么是这个分数」） */
data class MetricComponent(
    val label: String,
    /** 该分项 0..100 的得分 */
    val score: Float,
    /** 权重 0..1（所有可用分项权重之和为 1） */
    val weight: Float
)

/**
 * 行为信号（来自 Android UsageStats 与专注会话状态）。
 * 字段为 null 表示该项数据不可用，算法不得将其当作 0 处理。
 */
data class BehaviorSignals(
    /** 专注期间分心应用使用时长 / 已统计应用使用总时长（0..1），null = 未授权或数据不足 */
    val distractionRatio: Float? = null,
    /** 专注期间应用切换次数（null = 不可用） */
    val switchCount: Int? = null,
    /** 当前前台应用是否为分心应用（null = 不可用） */
    val currentAppIsDistraction: Boolean? = null,
    /** 专注期间进入分心应用的次数（null = 不可用） */
    val distractionCount: Int? = null,
    /** 专注期间分心应用使用总时长（毫秒，null = 不可用） */
    val distractionMs: Long? = null,
    /** 专注期间已统计到的应用使用总时长（毫秒，null = 不可用） */
    val trackedUsageMs: Long? = null,
    /** 本次会话有效专注时长（毫秒，不含暂停） */
    val effectiveFocusMs: Long? = null,
    /** 今日累计专注进度（今日累计专注时长 / 今日目标，0..1+；未设置目标为 null） */
    val goalProgress: Float? = null,
    /** 是否已授权「使用情况访问权限」（用于区分「未监测」与「没有分心」） */
    val usageAccessGranted: Boolean = false,
    /** 辅助工具切换次数（查词/计算器/笔记等，低权重计入连续性，Bailey & Konstan 2006） */
    val toolSwitchCount: Int? = null,
    /** 有效微休息时长（毫秒，Ariga & Lleras 2011 心流恢复） */
    val microBreakMs: Long? = null,
    /** 最近一次离开分心应用的时间戳（毫秒，Leroy 2009 注意力残留指数衰减） */
    val lastDistractionEndedAt: Long? = null,
    /** 当前时间戳（毫秒，用于计算注意力残留衰减） */
    val nowMs: Long? = null
)

/**
 * 用户基础画像（可选，仅本机保存）：
 *  - age：用于 Tanaka 公式估算最大心率（208 − 0.7 × age），进而计算心率储备 %HRR 与疲劳累积速度修正；
 *  - gender：用于静息心率的群体先验（仅在小样本临时基线阶段做贝叶斯收缩，样本充足后由真实个人基线主导）。
 * 注意：画像只提供温和的群体先验，绝不覆盖/伪造真实个人基线；所有修正都会写入算法解释。
 */
data class UserProfile(
    val age: Int? = null,
    /** male / female / other / "" */
    val gender: String = ""
) {
    val validAge: Int? get() = age?.takeIf { it in 10..100 }

    /** Tanaka et al. 2001：HRmax = 208 − 0.7 × age（比 220-age 误差更小） */
    val estimatedMaxHr: Float?
        get() = validAge?.let { (208.0 - 0.7 * it).toFloat() }

    /** 性别静息心率群体先验（男 ≈ 61、女 ≈ 66、不便透露 ≈ 63 BPM；仅作小样本先验） */
    val restingHrPrior: Float?
        get() = when (gender) {
            "male" -> 61f
            "female" -> 66f
            "other" -> 63f
            else -> null
        }

    val genderLabel: String
        get() = when (gender) {
            "male" -> "男"
            "female" -> "女"
            "other" -> "不便透露"
            else -> "未填写"
        }

    val isProvided: Boolean get() = validAge != null || restingHrPrior != null

    /**
     * 年龄对疲劳累积速度的温和修正系数（0.94..1.10）：
     * 年长者心血管恢复相对更慢，同等任务时长下疲劳累积略快；青年略慢。仅温和调整时间常数，不做诊断。
     */
    val fatigueLoadFactor: Float
        get() = when {
            validAge == null -> 1f
            validAge!! >= 55 -> 1.10f
            validAge!! >= 45 -> 1.06f
            validAge!! >= 30 -> 1.00f
            validAge!! <= 22 -> 0.94f
            else -> 0.97f
        }

    fun summary(): String {
        val parts = ArrayList<String>(2)
        validAge?.let { parts.add("$it 岁") }
        restingHrPrior?.let { parts.add(genderLabel) }
        return if (parts.isEmpty()) "未填写（使用默认参数）" else parts.joinToString(" · ")
    }

    companion object {
        val EMPTY = UserProfile()
    }
}

/**
 * 生理状态监测结果（独立模块，仅展示真实设备数据，不参与专注度评分，不做医学诊断）。
 * 由 AlgorithmEngine 每次快照生成，供首页 / 生理状态页 / 分析页展示。
 */
data class PhysiologyResult(
    val availability: Availability = Availability.UNAVAILABLE,
    /** 窗口内时间加权平均心率（BPM） */
    val avgHr: Float? = null,
    /** 个人静息心率基线（BPM） */
    val restingHr: Float? = null,
    /** 相对基线的变化比例：(avgHr - restingHr) / restingHr */
    val hrDeltaPct: Float? = null,
    /** 窗口 RMSSD（毫秒）；仅真实 RR 间期可用时非 null */
    val rmssd: Float? = null,
    /** 窗口 SDNN（毫秒）；仅真实 RR 间期可用时非 null */
    val sdnn: Float? = null,
    /** 窗口 pNN50（0..1） */
    val pnn50: Float? = null,
    /** 窗口 lnRMSSD（Plews et al. 2013） */
    val lnRmssd: Float? = null,
    /** 窗口 CVRR = SDNN / meanRR * 100（Sassi et al. 2015） */
    val cvrr: Float? = null,
    /** 窗口 RR 伪影率（0..1，Rincon Soler et al. 2018 5% 门控） */
    val artifactRate: Float? = null,
    /** 个人 HRV（RMSSD）基线 */
    val baselineRmssd: Float? = null,
    /** 当前 RMSSD / 基线 RMSSD */
    val rmssdRatio: Float? = null,
    /** 窗口内有效 RR 间期数量 */
    val rrCount: Int = 0,
    /** 窗口内有效心率采样数 */
    val hrSampleCount: Int = 0,
    /** 数据质量 0..1（新鲜度 × 有效率 × HRV 质量） */
    val dataQuality: Float = 0f,
    val calibrated: Boolean = false,
    val trend: MetricTrend = MetricTrend.STABLE,
    val reason: String = "",
    val timestamp: Long = 0L,
    val windowMs: Long = 0L,
    /** 按年龄估算的最大心率（Tanaka），未填写年龄时为 null */
    val estimatedMaxHr: Float? = null,
    /** 当前心率处于心率储备的比例 %HRR：(avgHr - restingHr) / (maxHr - restingHr)；无年龄或基线时为 null */
    val hrReservePct: Float? = null,
    val algorithmVersion: String = AlgorithmVersion.VERSION
)

/** 压力估算结果（非医疗诊断，仅为算法估算值） */
data class StressResult(
    /** 0..100；null 表示数据不足 / 校准中 / 数据中断，不强行给分 */
    val score: Int?,
    /** 0..100 一位小数细粒度分数（仅由已校准模型输出；不可用时为 null） */
    val scoreFine: Float? = null,
    val confidence: Float,
    val level: String,
    val reason: String,
    val sufficient: Boolean,
    val trend: MetricTrend = MetricTrend.STABLE,
    val components: List<MetricComponent> = emptyList(),
    val availability: Availability =
        if (score != null) Availability.AVAILABLE else Availability.UNAVAILABLE,
    val sampleCount: Int = 0,
    val windowMs: Long = 0L,
    val timestamp: Long = 0L,
    val dataQuality: Float = 0f,
    /** 是否处于运动后/体位恢复相（心率回落但仍高于静息） */
    val recoveryPhase: Boolean = false,
    /** 是否疑似深慢呼吸诱发 RSA（高 HRV + 静息心率） */
    val deepBreathingSuspected: Boolean = false,
    /** 算法版本（用于报告与历史追溯） */
    val algorithmVersion: String = AlgorithmVersion.VERSION
)

enum class FocusState { IDLE, STUDYING, PAUSED }

/**
 * 专注度估算结果。
 * 生产主路径：`snapshot.focus` 仅由已校准模型输出（无模型时 score=null）；
 * 辅助指标：`snapshot.behaviorFocus`（auxiliary=true）为学习行为分，不等同于规范专注度。
 */
data class FocusResult(
    /** 0..100；未在专注 / 数据不足 / 未校准时为 null */
    val score: Int?,
    /** 0..100 一位小数细粒度分数（用于缓慢连续变化的展示） */
    val scoreFine: Float? = null,
    /** 是否为辅助行为分（false = 规范模型输出） */
    val auxiliary: Boolean = false,
    val confidence: Float,
    val reason: String,
    val sufficient: Boolean,
    val state: FocusState,
    /** 专注度等级：高（≥75）/ 中（50..74）/ 低（<50）/ 空（无分） */
    val level: String = "",
    val trend: MetricTrend = MetricTrend.STABLE,
    val components: List<MetricComponent> = emptyList(),
    val availability: Availability =
        if (score != null) Availability.AVAILABLE else Availability.UNAVAILABLE,
    val sampleCount: Int = 0,
    val windowMs: Long = 0L,
    val timestamp: Long = 0L,
    val dataQuality: Float = 0f,
    /** 生理证据维度得分（0..100，基于 HRV；不可用时为 null） */
    val physiologyScore: Float? = null,
    /** 行为证据维度得分（0..100，基于应用使用与分心控制；不可用时为 null） */
    val behaviorScore: Float? = null,
    /** 任务证据维度得分（0..100，基于学习连续性与有效专注时长；不可用时为 null） */
    val taskScore: Float? = null,
    /** 多模态融合实际使用的归一化权重映射（键为 physiology / behavior / task） */
    val fusionWeights: Map<String, Float> = emptyMap(),
    /** 算法版本（用于报告与历史追溯） */
    val algorithmVersion: String = AlgorithmVersion.VERSION
)

/**
 * 相对生理唤醒指数结果（v6 规范层）。
 * 仅表示「相对个人静息基线的生理唤醒」：接近 50 = 接近个人静息基线；
 * 运动、兴奋、咖啡因、疼痛和心理压力都可能使其升高，因此它不是压力特异指标，也不是专注度。
 * 数据无效时 index 为 null（不补零，不解释为低专注）。
 */
data class RelativeActivationResult(
    val availability: Availability = Availability.UNAVAILABLE,
    /** 0..100 瞬时指数（最近 60 秒有效搏间期） */
    val index: Float? = null,
    /** α = 0.20 指数平滑后的指数 */
    val smoothedIndex: Float? = null,
    /** 截断到 [-4, 4] 的静息心率 z 分数 */
    val zHr: Float? = null,
    /** 截断到 [-4, 4] 的 lnRMSSD 下降 z 分数（>0 表示 HRV 低于个人静息基线） */
    val zHrvDown: Float? = null,
    val hrMeanBpm: Float? = null,
    val lnRmssd: Float? = null,
    val baselineAvailable: Boolean = false,
    val provisionalBaseline: Boolean = false,
    val reason: String = "",
    val sampleCount: Int = 0,
    val windowMs: Long = 60_000L,
    val timestamp: Long = 0L,
    val algorithmVersion: String = AlgorithmVersion.VERSION
) {
    companion object {
        fun unavailable(
            reason: String,
            timestamp: Long = 0L,
            sampleCount: Int = 0,
            windowMs: Long = 60_000L
        ): RelativeActivationResult = RelativeActivationResult(
            availability = Availability.UNAVAILABLE,
            reason = reason,
            sampleCount = sampleCount,
            windowMs = windowMs,
            timestamp = timestamp
        )
    }
}

/**
 * v6 规范层：已校准的压力 / 专注模型（由真实标注数据训练，见 [LabeledModels]）。
 * 没有标注数据时保持 null；引擎不会用启发式分数冒充规范模型输出。
 */
data class SpecModels(
    val stress: LabeledModels.BinaryLogisticModel? = null,
    val focus: LabeledModels.RidgeScoreModel? = null
)

/**
 * v6 规范层模型输出：
 * 仅在加载了对应已校准模型、且质量门控 / 个人基线 / 协变量齐备时给出分数；
 * 否则 score = null（不补零，不把无有效估计当作低压力或低专注）。
 */
data class SpecModelOutput(
    val stressScore: Float? = null,
    val stressAvailability: Availability = Availability.UNAVAILABLE,
    val stressReason: String = "未加载已校准压力模型（需要压力标注数据训练，无标注时不输出压力分数）",
    val focusScore: Float? = null,
    val focusAvailability: Availability = Availability.UNAVAILABLE,
    val focusReason: String = "未加载已校准专注模型（需要 SART/PVT 行为标签训练）",
    val ageUsed: Int? = null,
    val genderUsed: String? = null,
    val deltaHrBpm: Float? = null,
    val timestamp: Long = 0L
)

/** 算法引擎一次快照输出 */
data class AlgorithmSnapshot(
    val stress: StressResult,
    val focus: FocusResult,
    val rmssd: Float?,
    val hrvQuality: Float,
    val avgHr: Float?,
    val minHr: Int?,
    val maxHr: Int?,
    val hrCount: Int,
    /** 最近一次有效读数距现在的毫秒数（null 表示窗口内没有读数） */
    val dataAgeMs: Long? = null,
    /** 心率采样有效率（0..1） */
    val hrQuality: Float = 0f,
    /** 是否已完成初始校准（连续真实数据达到窗口要求） */
    val calibrated: Boolean = false,
    /** 初始校准进度 0..1 */
    val calibrationProgress: Float = 0f,
    /** 本次连续有效数据跨度（毫秒） */
    val dataSpanMs: Long = 0L,
    /** 综合信号质量 0..1（新鲜度 × 有效率 × HRV 质量） */
    val signalQuality: Float = 0f,
    /** 生理状态监测结果（独立模块：心率 / HRV / 基线对比 / 趋势） */
    val physiology: PhysiologyResult = PhysiologyResult(),
    val algorithmVersion: String = AlgorithmVersion.VERSION,
    val paramsVersion: String = AlgorithmVersion.PARAMS_VERSION,
    /** 疲劳估算（独立模块：Time-on-Task + HRV 趋势 + 心率漂移，与压力/专注解耦） */
    val fatigue: FatigueResult = FatigueResult.unavailable(),
    /** 生理信号质量详细评估（缺失 / RR 异常 / 运动干扰 / 连续性） */
    val signalQualityDetail: SignalQualityResult? = null,
    /** 辅助学习行为分（分心 / 连续性 / 有效时长 / 目标进度；明确标注为辅助指标，不冒充模型专注度） */
    val behaviorFocus: FocusResult? = null,
    /** v6 规范层：质量门控后的 60s / 5min 时域 HRV 与频域指标 */
    val hrvSpec: HrvSpecCalculator.Summary? = null,
    /** v6 规范层：相对生理唤醒指数（不是压力，也不是专注度） */
    val activation: RelativeActivationResult = RelativeActivationResult(),
    /** v6 规范层：已校准压力 / 专注模型输出；未加载模型时分数为 null */
    val specModel: SpecModelOutput? = null
)
