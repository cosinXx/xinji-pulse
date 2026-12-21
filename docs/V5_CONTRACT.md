# v5.0「自习专注度」升级 · 模块接口契约（v5.1 已更新，权威算法文档见 `ALGORITHM_RESEARCH.md`）

> 目标项目：`/Users/cosinx/Desktop/Ai 项目/具体项目/开始吧青年`（包名 `com.focusflow.app`，不改包名/类名/标识符）
> **v6.0 更新说明**：`AlgorithmVersion.VERSION = "6.0.0"` / `PARAMS_VERSION = "params-6.0"`，新增规范层 `HrvSpecCalculator`、`PersonalBaseline`/`RelativeActivation`、`LabeledModels`、`RestingBaselineCollector`/`RestingBaselineSession`/`RestingBaselineCodec`、`ModelValidation`，以及 `AlgorithmSnapshot.hrvSpec`（60s/5min 质量门控 HRV 与频域）、`AlgorithmSnapshot.activation`（相对生理唤醒指数，不是压力/专注度）和 `AlgorithmSnapshot.specModel: SpecModelOutput?`（已校准压力/专注模型输出，未加载模型时分数为 null，不冒充启发式分数）；`HrReading.motionIntensity: Float?` 可选运动强度（≥0.6 触发高运动门控，null 不做门控）；`AlgorithmEngine.snapshot(...)` 新增可选 `personalBaseline`、`specModels`；静息基线会话持久化在 `UserPreferences.restingBaselineSessions`（键 `resting_baseline_sessions`，需 ≥3 次 5 分钟独立会话由 `PersonalBaseline.fromRestingSessions` 生效）；既有 v5.x 接口与输出保持不变，详见 `ALGORITHM_RESEARCH.md` §14。
> **v5.1 更新说明**：`AlgorithmVersion.VERSION = "5.1.0"`，新增 `SignalQuality`、`HrvFeatures`、`FatigueEstimator`、`FocusEstimator.estimateMultimodal` 与 `AlgorithmSnapshot.fatigue / signalQualityDetail / multimodalFocus`；另新增可选用户画像 `UserProfile(age, gender)`（Tanaka 最大心率、性静息心率先验、疲劳负荷系数，未填时系数为 1，详见 `ALGORITHM_RESEARCH.md` §7.8）；下方第 1 节中 FocusEstimator / StressEstimator 的旧权重为 v5.0 记录，实际以代码与 `ALGORITHM_RESEARCH.md` §7 为准。
> 所有 agent 只允许改各自负责的文件；**不要运行 gradle**（由主控统一编译测试）。
> 统一术语（用户可见文案）：自习专注度、专注时长、今日累计专注时长、专注目标、分心应用、专注行为分析、应用使用分析、专注趋势、专注报告、专注状态监测。应用名统一「自习专注度」，不再出现「心迹 PULSE」「开始吧青年」「学习」作为用户可见文案。

## 0. Models.kt（主控已改好，只读使用）
```kotlin
data class BehaviorSignals(
    val distractionRatio: Float? = null,   // 分心时长 / 已统计应用使用总时长 (0..1)
    val switchCount: Int? = null,
    val currentAppIsDistraction: Boolean? = null,
    val distractionCount: Int? = null,
    val distractionMs: Long? = null,
    val trackedUsageMs: Long? = null,
    val effectiveFocusMs: Long? = null,    // 本次会话有效专注时长（不含暂停）
    val goalProgress: Float? = null,       // 今日累计 / 今日目标，无目标 null
    val usageAccessGranted: Boolean = false
)
data class PhysiologyResult(
    val availability: Availability = Availability.UNAVAILABLE,
    val avgHr: Float? = null, val restingHr: Float? = null, val hrDeltaPct: Float? = null,
    val rmssd: Float? = null, val sdnn: Float? = null, val pnn50: Float? = null,
    val baselineRmssd: Float? = null, val rmssdRatio: Float? = null,
    val rrCount: Int = 0, val hrSampleCount: Int = 0,
    val dataQuality: Float = 0f, val calibrated: Boolean = false,
    val trend: MetricTrend = MetricTrend.STABLE, val reason: String = "",
    val timestamp: Long = 0L, val windowMs: Long = 0L
)
// FocusResult 新增: val level: String = ""（高≥75 / 中 50..74 / 低 <50 / 空）
// AlgorithmSnapshot 新增: val physiology: PhysiologyResult = PhysiologyResult()
// AlgorithmVersion.VERSION = "5.0.0"
```

## 1. 核心算法线（Agent A）— `algorithms/**` + `app/src/test/java/com/focusflow/app/algorithms/**`
- **FocusEstimator**（行为专注度，v5.1 实际实现）：
  - 签名 `estimate(state, elapsedStudyMs, behavior: BehaviorSignals?, calibrationDone: Boolean = true, timestamp = 0L, windowMs = 0L, dataQuality = 1f): FocusResult`
  - state != STUDYING → UNAVAILABLE；elapsedStudyMs < 60_000 → UNAVAILABLE「有效专注时长不足 1 分钟」。
  - 维度（缺失剔除后权重重归一化，权重和=1）：
    - 分心控制 0.40：`(100 - 82*ratio)`，叠加注意力残留惩罚 `12*exp(-Δt/180s)`（10 分钟内）；仅 `currentAppIsDistraction` 时 true 45 / false 88 / null 75。
    - 任务连续性 0.25：`effectiveSwitches = switchCount + 0.35*toolSwitchCount`，每分钟切换 `rate = effectiveSwitches/max(minutes,1)`，`score=(100 - 187.5*rate).coerceIn(15,100)`。
    - 有效专注时长 0.20：分段 smoothstep（<10min 55→75，10–15min 75→88，≥15min 88，≥120min 缓慢衰减，coerce 45..92），微休息 ≥30s 最多 +5。
    - 目标推进 0.15：`(45 + 55*progress.coerceIn(0,1))`，progress≥1 给 100。
  - 置信度：授权齐全 0.90 / 仅其一 0.72 / 均缺 0.55；未授权含目标上限 0.40、仅时长上限 0.35，reason 写明未授权使用统计。
  - 输出 components、reason、trend（步长阈值 4）、level（高≥75 / 中 50..74 / 低 <50）。
  - v5.1 新增 `estimateMultimodal(...)`：生理（真实 HRV 0.30）+ 行为（0.40）+ 任务（0.30），仅对可用模态归一化；结果输出到独立的 `AlgorithmSnapshot.multimodalFocus`，既有 `snapshot.focus` 契约不变。详见 `ALGORITHM_RESEARCH.md` §7.6–§7.7。
- **StressEstimator**（HRV 优先，其次心率；生理压力趋势，非医学诊断）：
  - 移除 behavior 参数（行为不参与压力）；稳健 Z-score（MAD×1.4826）+ Logistic 映射，静息态 z=0 ≈25 分，最低 1 分；无 HRV 时 confidence ≤0.55，reason 注明「仅基于心率变化，仅供参考」。实际权重见 `StressEstimator.kt` 与 `ALGORITHM_RESEARCH.md` §7.4。
  - 门槛：≥10 有效采样 + 有静息基线 + 校准完成；否则 UNAVAILABLE/CALIBRATING。level 阈值：<31 低 / <60 中 / else 高。
- **AlgorithmEngine.snapshot**：
  - behavior 只传 FocusEstimator；生成 `physiology: PhysiologyResult`（stale/无有效采样→UNAVAILABLE+原因；无基线→UNAVAILABLE；未校准→CALIBRATING；否则 AVAILABLE，含 avgHr/restingHr/hrDeltaPct/rmssd/sdnn/pnn50/baselineRmssd/rmssdRatio/rrCount/hrSampleCount/dataQuality/trend/reason，HRV 不可用时 rmssd/sdnn/pnn50=null 且 reason 注明「设备未提供 RR 间期」）。
  - 心率 stale 不再让行为专注度失效（focus 只要 AVAILABLE 就输出）；stress 仍 stale→中断。
  - CUSUM 改为作用于行为分心占比的持续升高（单点尖峰不触发、持续触发温和下调专注分 ≤10 分并写 reason）；状态切换/stale/reset/onDisconnected 清零。保留 EWMA α=0.30（只平滑 AVAILABLE）。
- **测试**：更新/新增覆盖：正常专注、频繁切换、长时间分心、暂停、后台恢复/中断、缺失数据、异常数据、心率升高但专注（专注高、生理独立展示）、心率升高且分心、运动干扰、HRV 缺失、IBI 异常、断连、采样不足、基线未建立、窗口稳定性、level 边界、CUSUM、HRV 精确值。

## 2. 使用分析与分析域（Agent B）— `usage/**`、`analytics/**`、`timer/StudySessionManager.kt`（仅行为采样段）、`AppContainer.kt`、`app/src/test/java/com/focusflow/app/usage/**`、`.../analytics/**`
- `AppCategory`：`STUDY(学习教育) / PRODUCTIVITY(效率工具) / ENTERTAINMENT(娱乐影音) / SOCIAL(社交沟通) / GAME(游戏) / TRAVEL(出行交通) / LIFESTYLE(生活服务) / SYSTEM(系统工具) / OTHER(其他) / UNKNOWN(暂无法判断)`；`fromKey` 兼容旧 key：`WORK→PRODUCTIVITY`、`TOOL→SYSTEM`。
- `AppFocusAttribute`：`FOCUS(专注应用) / NEUTRAL(中性应用) / DISTRACTION(分心应用) / EXCLUDED(不参与统计)`。
- `AppClassifier.classify(packageName, label): AppCategory?`（null=暂无法判断）；内置映射更新到新类别并扩充（支付宝/美团/饿了么→LIFESTYLE 等）；不得声称 100% 准确。
- `UsageSettings`：`categories: Map<String,String>`（用户手动类别）、`focusAttributes: Map<String,String>`（用户手动专注属性）、旧 `whitelist/distraction/distractionOptOut` 兼容保留。方法：
  - `manualCategoryOf(pkg): AppCategory?`
  - `categoryOf(pkg, label?): AppCategory`（手动 > 自动 > UNKNOWN）
  - `isAutoCategory(pkg): Boolean`
  - `focusAttributeOf(pkg, label?): AppFocusAttribute`（用户手动 > 默认建议：STUDY→FOCUS、ENTERTAINMENT/GAME→DISTRACTION、其余→NEUTRAL；旧 whitelist→FOCUS、旧 distraction→DISTRACTION、旧 optOut→NEUTRAL 仅当无新属性时生效）
  - `isDistraction(pkg, label?) = focusAttributeOf(...) == DISTRACTION && !isWhitelisted(pkg)`
- `UsagePreferences`：新增 `setFocusAttribute(pkg, attr)`、`clearFocusAttribute(pkg)`，key `focus_attributes`（格式 `pkg|ATTR`）；保留 setCategory/clearCategory/setWhitelist/setDistraction。
- `UsageStatsRepository`：
  - `AppUsageInfo` 增加 `val focusAttribute: AppFocusAttribute = AppFocusAttribute.NEUTRAL`（category 用新类别）。
  - 新增：
    ```kotlin
    data class DistractionAppStat(val packageName: String, val label: String, val category: AppCategory,
        val attribute: AppFocusAttribute, val totalMs: Long, val distractionMs: Long, val enterCount: Int)
    data class DistractionReport(val apps: List<DistractionAppStat>, val totalDistractionMs: Long,
        val distractionCount: Int, val trackedTotalMs: Long, val hourlyDistractionMs: List<Long>,
        val hourlyTrackedMs: List<Long>, val hasAccess: Boolean)
    suspend fun distractionReport(from: Long, to: Long): DistractionReport
    data class DailyDistractionStat(val epochDay: Long, val distractionMs: Long, val trackedMs: Long, val distractionCount: Int)
    suspend fun dailyDistraction(from: Long, to: Long): List<DailyDistractionStat>
    ```
    EXCLUDED 应用不计入 tracked/distraction；未授权返回 hasAccess=false 的空报告。
- `AnalyticsRepository`（构造注入 `UsageStatsRepository`，同步改 `AppContainer` 构造）新增：
  ```kotlin
  data class TodayOverview(val epochDay: Long, val focusMs: Long, val goalMs: Long?, val goalProgress: Float?,
      val sessionCount: Int, val avgSessionMs: Long, val avgFocusScore: Float?,
      val distractionMs: Long?, val distractionCount: Int?, val topDistractionApp: String?,
      val mostDistractedHour: Int?, val hasUsageAccess: Boolean)
  suspend fun todayOverview(goalMinutes: Int?, now: Long = System.currentTimeMillis()): TodayOverview
  data class DailyFocusStat(val epochDay: Long, val focusMs: Long, val avgFocus: Float?, val sessionCount: Int,
      val distractionMs: Long?, val distractionCount: Int?, val goalMs: Long?)
  suspend fun dailyFocusStats(days: Int, goalMinutes: Int?, now: Long = System.currentTimeMillis()): List<DailyFocusStat>
  suspend fun dailyFocusStatsRange(fromEpochDay: Long, toEpochDay: Long, goalMinutes: Int?): List<DailyFocusStat>
  data class AppCategoryShare(val category: AppCategory, val totalMs: Long, val share: Float)
  data class FocusDeepAnalysis(val bestFocusHour: Int?, val mostDistractedHour: Int?,
      val appUsageComposition: List<AppCategoryShare>, val goalCompletionRate: Float?, val avgFocusScore: Float?,
      val focusTrendDelta: Float?, val distractionTrendDelta: Float?)
  suspend fun deepAnalysis(days: Int, goalMinutes: Int?, now: Long = System.currentTimeMillis()): FocusDeepAnalysis
  suspend fun todaySessions(now: Long = System.currentTimeMillis()): List<StudySessionEntity>
  ```
  `todayOverview.focusMs` = 今日会话 activeDurationMs 之和（不含暂停，含进行中）。goalCompletionRate 用当前目标对历史日期估算并标注。
- `analytics/InsightGenerator.kt`（纯 Kotlin，可测）：
  ```kotlin
  enum class InsightKind { POSITIVE, WARNING, NEUTRAL, INSUFFICIENT }
  data class FocusInsight(val title: String, val body: String, val kind: InsightKind, val evidence: String? = null)
  object InsightGenerator { fun generate(today: TodayOverview, daily: List<DailyFocusStat>, deep: FocusDeepAnalysis): List<FocusInsight> }
  ```
  规则基于真实统计（目标完成、分心占比、最多分心应用、最容易分心时段、最佳专注时段、周对比），证据不足→`INSUFFICIENT`「数据不足，暂无法给出结论」，不编造原因。
- `StudySessionManager` 行为采样：BehaviorSignals 补齐 `distractionCount / distractionMs / trackedUsageMs / effectiveFocusMs / goalProgress / usageAccessGranted`（按会话累计，轻量不查库）。
- 测试：AppClassifier（各类应用/未知/旧 key 兼容/属性默认与用户覆盖/EXCLUDED）、InsightGenerator（正常/数据不足/目标完成/分心偏高）。

## 3. UI 核心线（Agent C）— `feature/home/**`、`feature/analytics/**`、`feature/usage/**`、`feature/physiology/**`
- 只消费上面契约；不要改 MainActivity/Profile/Onboarding/timer/usage 数据层。
- **首页**：信息层级——当前专注状态 → 当前单次专注时长（明确标注「本次专注」）→ 今日累计专注时长 → 今日累计专注目标与进度（还差多久）→ 自习专注度卡片（标签「自习专注度 · 行为专注度」、分数/等级/可信度/分项拆解/原因/数据不足原因）→ 生理状态摘要卡（心率、HRV RMSSD、可信度、更新时间；不可用显示「暂不可评估」；点击跳 `navController.navigate("physiology")`；仅计时模式不显示生理卡）→ 主要控制操作。文案术语按契约；不出现「心迹 PULSE/学习」。
- **分析页**：今日概览（今日累计专注/目标进度/今日专注度/分心时长/分心次数/最容易分心时段/最多分心应用/会话数/平均单次）；范围切换 7天/30天/自定义（弹窗输入起止日期 YYYY-MM-DD 校验）；图表：每日专注时长、专注度趋势、分心时长趋势（目标线/等级着色）；深度分析卡（最佳专注时段、最容易分心时段、应用构成、目标完成率、本周 vs 上周变化）；`InsightGenerator` 结论列表；生理状态入口。无数据/未授权/数据不足状态完整。
- **使用分析页**：新类别体系 + 独立专注属性（每应用：类别 chip（自动/手动）+ 专注属性 chip 点击弹窗选择 专注/中性/分心/不参与 + 白名单保留）；分心应用管理区（今日分心总时长、分心次数、分心应用排行含时长/进入次数、按小时分布条、最影响专注应用）；明确提示「历史统计按当前分类与专注属性规则重新计算，修改会同时影响历史报告」；授权状态卡。
- **生理状态页**（新）：`feature/physiology/PhysiologyScreen.kt` + `PhysiologyViewModel.kt`。VM 构造 `(container: AppContainer)`，Screen 签名 `@Composable fun PhysiologyScreen(vm: PhysiologyViewModel, navController: NavController)`（MainActivity 路由由 Agent D 按此接线，route="physiology"）。展示：当前心率、静息基线、相对基线变化、HRV(RMSSD/SDNN/pNN50 仅真实 RR 可用时显示，否则「设备未提供 RR 间期，HRV 暂不可用」)、基线对比、生理趋势、数据可信度、最近有效测量时间、原因说明；底部声明「仅用于了解生理变化，不用于医学诊断」；压力趋势与专注度分开展示（压力卡片可引用 snapshot.stress）。数据来自 `container.studySessionManager` 的实时流（参考 HomeViewModel 现有写法）或 `container.algorithmEngine`。
- 复用现有设计系统组件（InkPanel/MicroLabel/SectionHeader/StatBlock/Charts 等）与 PulseColors，保持视觉一致；避免重复标题/文案。

## 4. 引导/设置/关于/赞赏线（Agent D）— `feature/onboarding/**`、`feature/profile/**`、`feature/about/**`（新）、`MainActivity.kt`、`res/values/strings.xml`
- `strings.xml`：`app_name` → `自习专注度`；其余 widget 文案按术语（今日累计专注时长等）。
- 引导重做：4 页（品牌定位/如何帮助/权限准备/目标与开始）；权限页逐项说明用途+必要性+当前状态+授权按钮：运行时权限（蓝牙扫描/连接、通知、心率权限）集中一次申请；特殊权限（使用情况访问）单独跳系统设置并说明影响；永久拒绝→跳应用设置；已授权不重复请求；可跳过，不授权仍可用计时与专注记录；不申请无关权限。
- 设置页（Profile）重组：专注目标（今日累计专注目标，自定义小时+分钟，10–600 分钟，快捷档，说明是今日累计非单次）、提醒、权限管理（状态查看+重新授权+去系统设置）、外观、数据（导出/清空）、实验/关于入口：新增「关于应用」→ `navigate("about")`、「请作者喝奶茶」→ `navigate("donate")`；保留现有功能与入口。
- `feature/about/AboutScreen.kt`（签名 `@Composable fun AboutScreen(navController: NavController)`）：应用名「自习专注度」、图标、版本号（PackageManager 读取 versionName，避免依赖 BuildConfig）、简介（使用任务书给定定位文案）、核心功能、使用说明、权限用途、隐私政策（全本地、无账号无网络无上传、可导出/清空）、开源与第三方组件（按 build.gradle.kts 实际依赖写，如 Haze Apache-2.0、Jetpack Compose/Room/DataStore 等）、作者介绍（仅用项目已有信息）、反馈方式（仅用已有信息，不编造邮箱）、进入赞赏页按钮。
- `feature/about/DonateScreen.kt`（签名 `@Composable fun DonateScreen(navController: NavController)`）：展示 `R.drawable.author_reward_qrcode`（ContentScale.Fit 完整不裁剪、可点击放大清晰查看）；核心文案「本应用完全免费开源，赞赏不会解锁任何额外功能。」底部「微信扫一扫，支持作者继续维护」；无付费解锁暗示。
- `MainActivity.kt`：新增路由 `about`、`donate`、`physiology`（按 Agent C 契约接线），保留现有路由与底部导航；ProfileScreen 回调适配（onOpenAbout/onOpenDonate）。

## 5. 倒计时与计时线（Agent E）— `timer/TimerEngine.kt`、`alerts/AlertEngine.kt`、`data/prefs/AlertPreferences.kt`、`feature/timestudio/**`、`AndroidManifest.xml`、新增 receiver/service、`app/src/test/java/com/focusflow/app/timer/**`
- 倒计时：自定义时长、开始/暂停/继续/重置、结束声音多选（系统闹钟/系统通知/系统来电铃声/静音，key `countdown_sound_type` 默认 "ALARM"）、振动开关（key `countdown_vibrate` 默认 true）、静音遵循系统音量；`countdownSoundEnabled` 保留。
- 可靠性：时间基准用持久化 endAt（wall）+ SystemClock.elapsedRealtime 偏移，不依赖界面刷新计数；暂停保存剩余、继续重排；`AlarmManager.setExactAndAllowWhileIdle` 调度结束（无精确闹钟权限时回退 `setAndAllowWhileIdle` 并在 UI 提供 `ACTION_REQUEST_SCHEDULE_EXACT_ALARM` 引导），新增 `CountdownAlarmReceiver` + 前台播放服务（FOREGROUND_SERVICE_MEDIA_PLAYBACK，播放/停止由 AlertEngine 管理），进程被杀/锁屏/后台仍准时提醒；幂等防重复触发与重复通知；重启后按持久化状态恢复，过期则立即结束提醒一次。
- Manifest：按需新增 `SCHEDULE_EXACT_ALARM`、`FOREGROUND_SERVICE_MEDIA_PLAYBACK`、receiver/service 声明（exported=false）；保留 label `@string/app_name`。
- 文案：TimeStudio 中「学习」→「自习/专注」术语；倒计时页新增声音类型选择与振动开关、精确闹钟授权提示。
- 测试：抽出纯 Kotlin 时间计算（如 `CountdownClock`/`CountdownState` 剩余时间与过期判定）并写单测：后台经过、暂停/继续、进程重建恢复、跨时钟变化、重复触发幂等。

## 6. 红线
- 不改包名/applicationId/Room 表结构与 version（本次无 schema 变更）；不引第三方依赖；不伪造生理数据（无真实 RR 不显示 HRV）；不跑 gradle；改动保持可编译（Kotlin 语法、import、Compose API 与现有版本兼容）。
