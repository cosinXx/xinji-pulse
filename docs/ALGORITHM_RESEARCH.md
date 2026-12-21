# 心迹 PULSE 算法研究报告（v6.0）

> 项目：`/Users/cosinx/Desktop/Ai 项目/具体项目/开始吧青年`（包名 `com.focusflow.app`）
> 算法版本：`AlgorithmVersion.VERSION = "6.0.0"` / `PARAMS_VERSION = "params-6.0"`
> v6.0 新增规范层：`HrvSpecCalculator`（质量门控时域/频域 HRV）、`PersonalBaseline` + `RelativeActivation`（个体稳健基线与相对生理唤醒指数）、`LabeledModels`（带标注压力逻辑回归 / 专注岭回归参考实现，未训练时不输出分数），见文末 §14。
> 适用范围：Android 端纯 Kotlin 零第三方依赖算法层（`com.focusflow.app.algorithms`）
> 声明：所有输出均为算法估算，不构成医疗、心理或诊断结论；不伪造数据；无可靠 RR 间期不输出 HRV。

---

## 1. 研究目标与硬性约束

1. **三指标分离**：压力（Stress）、认知负荷 / 精神疲劳（Fatigue）、专注状态（Focus）各自独立建模与输出，不允许仅用 HR / HRV 直接生成专注分数。
2. **统一输出契约**：每个指标至少包含 `value`（`score`）、`state`、`confidence`、`dataQuality`、`sampleCount`、`windowMs`、`timestamp`、`availability`、`reasons / reason`、`algorithmVersion`。
3. **不可用不默认 0**：数据不足、校准未完成、设备断连、信号不可靠时返回 `score = null` + `availability = UNAVAILABLE / CALIBRATING`，不得输出虚假曲线。
4. **不伪造 HRV**：只有真实 BLE RR 间期（0x2A37 flags bit4）才计算 RMSSD / SDNN / pNN50 / CVRR；仅有 BPM 时 HRV 相关字段为 `null`，并写明「设备未提供 RR 间期，HRV 暂不可用」。
5. **个人基线全生命周期**：冷启动 → 临时基线（经验贝叶斯收缩）→ 正式基线 → 分时段/区分运动 → 异常排除 → 滚动更新 → 数据不足不判断 → 版本记录 → 反馈校准。
6. **验证边界**：WESAD 仅能用于压力 / 情感唤醒验证，不能证明专注度；避免同一受试者相邻窗口泄漏（按受试者分组切分）；没有可靠标签不声称准确率。
7. **工程红线**：不改包名 / 类名 / 标识符；不引入第三方依赖；既有测试断言不回退。

---

## 2. 九篇核心文献路线与工程映射

| # | 文献 | 核心结论 | 工程落点 |
|---|------|----------|----------|
| 1 | Task Force of ESC & NASPE (1996). *Heart rate variability: standards of measurement, physiological interpretation, and clinical use.* Circulation 93(5):1043-1065. | 规范短时 HRV 时域指标定义与 5 分钟窗口；区分 RMSSD / SDNN / pNN50。 | `HrvFeatures.kt`、`HrvCalculator.kt`：窗内有效 RR 计算 RMSSD、SDNN、pNN50、meanRR、lnRMSSD；最小窗口时长 20s、最少 30 个 RR。 |
| 2 | Lipponen & Tarvainen (2019). *A robust algorithm for heart rate variability time series artefact correction using novel beat classification.* J Med Eng Technol 43(3):173-184. | 基于阈值与上下文的 RR 伪影识别与校正；伪影会显著放大 RMSSD。 | `HrvFeatures.compute`：RR 300..2000ms 合法域 + 相对跳变 >20% 剔除；`AlgorithmEngine` 对 >3.5s 断层标记 `discontinuityBefore`，不跨断层计算差值。 |
| 3 | Laborde, Mosley & Thayer (2017). *Heart rate variability and cardiac vagal tone in psychophysiological research – recommendations for experiment planning, data analysis, and data reporting.* Front Psychol 8:213. | HRV 生理意义与采集/分析/报告规范，强调姿势、呼吸、伪影控制。 | 基线采集与 `SignalQuality` 质量门控；输出 `dataQuality`、`confidence`、`sampleCount`、`windowMs` 并在 UI/实验面板展示。 |
| 4 | Schmidt, Reiss, Duerichen, Marberger & Van Laerhoven (2018). *Introducing WESAD, a multimodal dataset for wearable stress and affect detection.* ICMI 2018:400-408. | 腕戴多模态生理数据可用于压力/情感唤醒识别；公开数据含基线/压力/娱乐条件与自评标签。 | 仅作为压力模块的方法学参考与验证边界声明；**不用于证明专注度**；不做跨窗口随机切分，按受试者分组防泄漏。 |
| 5 | Thayer & Lane (2000). *A model of neurovisceral integration in emotion regulation and dysregulation.* J Affect Disord 61(3):201-216. | 迷走神经张力（HRV）反映前额叶-心脏调控，高 HRV 通常关联更好的情绪调节与压力弹性。 | `FocusEstimator.computePhysiologyScore`：HRV 作为**生理证据维度**之一，按 RMSSD / 基线比值或 lnRMSSD 映射为 0..100 证据分；不单独决定专注。 |
| 6 | Plews, Laursen, Stanley, Kilding & Buchheit (2013). *Training adaptation and heart rate variability in elite endurance athletes: opening the door to effective monitoring.* Sports Med 43(9):773-781. | 推荐使用 lnRMSSD 与个体化基线/滚动均值判断变化；RMSSD 分布偏态需对数变换。 | `BaselineProfile.lnRmssd`、`BaselineCalculator` 使用 lnRMSSD 与 MAD 稳健离散度；`FatigueEstimator` 以相对基线 RMSSD 下降衡量疲劳。 |
| 7 | Sassi et al. (2015). *Advances in heart rate variability signal analysis: joint position statement of ESC Working Group 29.* Europace 17(9):1341-1353. | CVRR = SDNN / meanRR × 100 等时域指标，强调伪影校正与窗口标准化。 | `PhysiologyResult.cvrr` 由 `AlgorithmEngine` / `HrvCalculator` 计算并展示；窗口标准化统一使用 `windowMs`。 |
| 8 | Rincon Soler et al. (2018). *Heart rate variability analysis in wearable devices: artifact rate gating.* （伪影率门控实践） | 可穿戴设备 RR 伪影率高时 HRV 不可靠，应以 5% 左右伪影率作为门控阈值。 | `PhysiologyResult.artifactRate`、`SignalQuality.evaluate` 的异常 RR 比例；达到阈值时 HRV 质量下降或判定不可靠，生理证据不参与融合。 |
| 9 | Mark, Gudith, Klocke et al. (2005/2008/2014) 任务切换代价；Bailey & Konstan (2006) *The effects of interruptions on task performance, annoyance, and anxiety in the user interface*；Ariga & Lleras (2011) *Brief and rare mental "breaks" keep you focused*；Leroy (2009) *Why is it so hard to do my work? The challenge of attention residue.* | 任务切换/中断产生恢复代价；短微休息可恢复注意；离开分心源后的注意力残留随时间指数衰减。 | `BehaviorTracker` 与 `FocusEstimator`：工具切换低权重（0.35）计入连续性；30–300s 暂停记为微休息（时长分上限 +5）；注意力残留惩罚 `12·exp(-Δt/180s)`，10 分钟窗口。 |

> 说明：第 9 行汇总了行为专注度所依据的任务切换/微休息/注意力残留文献群，与前 8 篇共同构成 9 条研究路线。

---

## 3. 十步算法流水线

```text
Raw Signal
  │  BLE HRS 0x2A37 通知：BPM / contact / RR（flags bit4）
  ▼
Signal Validation
  │  AlgorithmEngine：有效域过滤（BPM 30..220 / 35..220，contact != false）
  │  SignalQuality.evaluate：质量分、连续性、缺失、异常 RR、运动干扰
  ▼
Artifact Detection
  │  HrvFeatures.compute：RR 300..2000ms、相对跳变 ≤20%、不跨断层
  │  AlgorithmEngine：>3.5s 断层标记 discontinuityBefore
  ▼
Feature Extraction
  │  HrvFeatures：RMSSD / SDNN / lnRMSSD / meanRR / pNN50
  │  Physiology：avgHr、CVRR、artifactRate、rmssdRatio
  ▼
Personal Baseline
  │  BaselineCalculator：冷启动 / 临时基线 / 正式基线 / 稳健 MAD / lnRMSSD
  │  分时段、异常排除、滚动更新、版本记录
  ▼
Stress Estimation
  │  独立模块：HR 偏离 + HRV 下降 + SDNN + 稳定性；Logistic Z 映射
  ▼
Fatigue Estimation
  │  独立模块：Time-on-Task + HRV 相对基线下降 + 心率漂移 + 微休息缓解
  ▼
Behavior Analysis
  │  BehaviorTracker + UsageStats：分心占比、切换次数、工具切换、微休息、注意力残留
  ▼
Focus Estimation
  │  规范专注度（仅已校准标注模型输出，无模型为 null）+ 辅助「学习行为分」（auxiliary=true）
  ▼
Confidence Fusion
     confidence 由可用模态数、HRV 质量、综合信号质量决定，并施加未授权上限
```

---

## 4. 算法比较表

| 模块 | 本方案（v5.1） | 常见传统做法 | 取舍理由 |
|------|----------------|--------------|----------|
| 信号质量 | 显式 `SignalQualityResult`：质量分 + 连续性 + 缺失数 + 异常 RR 比例 + 运动干扰 | 直接信任设备 BPM | 先判可信再接算法，避免低质量数据污染基线与指标。 |
| 压力 | 稳健 Z-score（MAD）+ Logistic 映射（静息 z=0 → ≈25 分，最低 1 分）；无 HRV 降级上限 0.55 | 单纯用 `bpm` 阈值或 `HRV` 线性反比 | 压力非 0；对个体基线相对变化敏感；无 HRV 时明确降级与低可信。 |
| 疲劳 | Time-on-Task 曲线 + HRV 相对基线下降 + 心率漂移；<10min 或样本 <10 不给分；无状态设计 | 仅用「学习时长越长越疲劳」 | 时长只是证据之一；结合生理变化与微休息；无数据不判断；平滑交由引擎会话状态管理。 |
| 学习行为分（辅助） | 分心控制 + 任务连续性 + 有效时长 + 目标推进；缺失维度剔除后权重重归一；auxiliary=true | 仅按专注时长打分 | 防止「挂机刷手机也算高专注」；未授权使用统计时降级并限制可信度。 |
| 规范专注/压力 | 真实标注数据训练的 L2 逻辑回归 / 岭回归，留出集 Platt/线性校准 | 仅 HRV 直接映射专注分 / 启发式压力 | 无模型时明确 null 不可用，不伪造分数；训练入口在算法实验室。 |
| 个人基线 | 冷启动 + 临时基线（经验贝叶斯）+ 稳健 MAD + 分时段/排除运动 | 全局固定阈值 | 个体差异大；固定阈值误报高。 |
| HRV | 真实 RR 才计算；断层/伪影门控 | 用 BPM 间隔伪造 RR | 假 HRV 会导致虚假生理结论；无 RR 明确不可用。 |

---

## 5. 设备数据能力说明

| 能力 | 来源 | 现状与限制 |
|------|------|------------|
| 心率 BPM | BLE HRS 0x2A37 通知 | 标准 Bluetooth SIG 心率服务 0x180D / 0x2A37；仅真实通知才显示。 |
| 接触检测 | HRS flags contact 位 | 部分设备 `contactDetected = null`（设备不支持），按未知处理而非未贴合。 |
| RR 间期 / IBI | HRS 0x2A37 flags bit4 | 只有设备开启 RR 字段才有；无 RR 时不计算 HRV，不伪造。 |
| 多 RR 同包重建 | Bluetooth SIG HRS v1.0 | `AlgorithmEngine.onReading` 按时间戳倒推重建 `RrSample`，>3.5s 标记断层 `rrDiscontinuityBefore`。 |
| 运动 / 活动 | 无 | 无加速度计 / 步数输入，无法真正区分运动状态；通过 HR 突增、运动干扰标志与异常排除做保守处理。 |
| EDA / 皮温 / 呼吸 | 无 | 不声称具备 WESAD 多模态设备能力，仅在限制中说明。 |
| 前台应用 / 切换 | Android UsageStats | 需「使用情况访问权限」；未授权时行为维度不可用并明确原因。 |
| 辅助工具切换 | 行为信号 `toolSwitchCount` | 模型字段已支持（低权重计入连续性）；当前数据源未提供时保持 `null`，不伪造。 |
| 采样间隔 | BLE 通知驱动 | 通常约 1 Hz；`SignalQuality` 以 1s 期望间隔评估缺失与连续性。 |

---

## 6. 推荐算法与依据

1. **信号质量优先**：所有下游模块先经过 `SignalQuality.evaluate` 综合质量门控，低质量或断连不输出数值。
2. **压力：稳健 Z-score + Logistic**：以个人基线为中心，用 MAD 归一化抵抗离群点；Logistic 将 z 映射到 (0, 100]，静息态约 25 分且最低 1 分，解决「压力为 0」问题；无 HRV 仅心率模式严格降级。
3. **疲劳：Time-on-Task 指数饱和 + 生理相对变化**：任务时长采用 `1 - exp(-t/τ)` 饱和曲线（τ=75min）避免无限增长；叠加 HRV 相对基线下降（权重 0.35）与心率漂移（0.20）；无 HRV 时重归一权重并限制置信度 0.65；微休息最多减 8 分。
4. **学习行为分（辅助）**：四维可解释分项，缺失剔除后权重重归一；未授权使用统计时只基于时长/目标并限制置信度上限（0.45 / 0.40 / 0.35）；0.1 精度 scoreFine + 15s EWMA，取消 15–120min 固定平台。
5. **规范三层（严格按附件）**：真实 RR 测量值 → 个人基线相对唤醒 → 已校准标注模型；压力与专注分别训练、禁止 100−压力；无模型时明确不可用。
6. **个人基线**：样本 <30 不建立；30–119 为临时基线（经验贝叶斯收缩）；≥120 正式基线；用 MAD×1.4826 稳健离散度，排除异常/运动样本；记录 `updatedAt` 与参数版本。

---

## 7. 数学公式

### 7.1 信号质量

- 有效读数：`bpm ∈ [30, 220]` 且 `contactDetected != false`。
- 连续性：`continuityScore = clip(1 - missingCount / expectedSamples, 0, 1)`，其中期望样本按 1s 间隔与 `windowMs` 计算；相邻间隔 >5s 记为缺失。
- 异常 RR 比例：`abnormalRrRatio = count(非 300..2000ms 或 |ΔRR|/RR > 20%) / validRrCount`。
- 尾延迟：`now - lastValidTs` 超过阈值时质量衰减；空输入质量 0，原因「无心率数据」。
- 可靠性：`qualityScore ≥ 0.60 && validSampleCount ≥ 10`。
- IR 门控：`motionInterferenceDetected` 由高 HR 波动与异常 RR 比例联合判定。

### 7.2 HRV（仅真实 RR）

- 清洗：`300 ≤ RR ≤ 2000 ms`，相对跳变 `|RR[i]-RR[i-1]| / RR[i-1] ≤ 0.20`，断层分段不跨段差分。
- 最小有效：`sampleCount ≥ 30` 且 `durationMs ≥ 20_000`。
- `RMSSD = sqrt( (1/(N-1)) * Σ (RR[i]-RR[i-1])² )`
- `SDNN = sqrt( (1/N) * Σ (RR[i]-meanRR)² )`
- `pNN50 = count(|ΔRR| > 50ms) / (N-1)`
- `lnRMSSD = ln(RMSSD)`（RMSSD=0 时取 0）
- `CVRR = SDNN / meanRR × 100`

### 7.3 个人基线

- `z_HR = (avgHr - restingHr) / max(hrMad × 1.4826, 4.0)`（HRV 分母下限 5.0），`z` 截断到 `[-5, 5]`。
- 临时基线（30 ≤ n < 120）采用经验贝叶斯收缩；正式基线（n ≥ 120）使用剔除异常后的稳健统计。
- 基线版本：`BaselineProfile.updatedAt` 与 `AlgorithmVersion.PARAMS_VERSION` 记录。

### 7.4 压力（StressEstimator）

- 门控：有效样本 `< 10`、校准中、无基线、基线缺静息心率 → 不可用。
- 综合原始压力：`raw = Σ w_i · mapRobustZToScore(z_i)`，分量含 HR 偏离、RMSSD 下降、SDNN 下降、稳定性；有 HRV 时基础权重心率/HRV/SDNN/稳定按实现归一，无 HRV 时仅心率+稳定并 `confidence ≤ 0.55`，reason 注明「仅基于心率变化，仅供参考」。
- 映射函数（静息 z=0 对齐 ≈25 分，下限 1）：
  `S(z) = clip( 100 / (1 + exp(-0.65 · (z - ln(3)/0.65))), 1, 100 )`
- 平滑：引擎层 EWMA（τ=3s，仅 AVAILABLE），断连 >60s 重置。
- 等级：`<31 低 / <60 中 / ≥60 高`；趋势：相邻差 ≥2 判 RISING/FALLING。

### 7.5 疲劳（FatigueEstimator，独立模块）

- 门控顺序：
  1. `elapsedTaskMs < 10 min` → 不可用；
  2. 有效心率样本 `< 10` → 不可用；
  3. `signalQuality.qualityScore < 0.25` 或尾部间隔 >30s → 不可用。
- Time-on-Task：`t = elapsedTaskMs / 60_000`（分钟），`S_time = 100 · (1 - exp(-t / 75))`。
- HRV 下降分：`drop = (earlierRmssd - recentRmssd) / earlierRmssd`，`S_hrv = clip(25 + 120 · drop, 0, 100)`。
- 心率漂移分：`drift = recentAvgHr - earlierAvgHr`，`S_hr = clip(25 + 2.2 · drift, 0, 100)`。
- 融合：
  - 有 HRV：`fatigue = 0.45 · S_time + 0.35 · S_hrv + 0.20 · S_hr`
  - 无 HRV：`fatigue = 0.65 · S_time + 0.35 · S_hr`，`confidence ≤ 0.65`，reason 注明无可靠 HRV；
  - 微休息缓解：`fatigue -= min(microBreakMs / 60_000 · k, 8)`（上限 8 分）。
- 输出 `score ∈ [0, 100]`，等级 `<35 低 / <65 中 / ≥65 高`；趋势由 `S_hrv` / `S_hr` 变化方向判定；时间平滑由 `AlgorithmEngine.smoothFatigue`（EWMA τ=15s）按会话状态管理，估算器本身完全无状态。
- 早期参考：引擎在会话前 5 分钟累积 `avgHr` 与 `rmssd` 均值作为 `earlierAvgHr / earlierRmssd`（最多 300 个样本）；断连、状态切换、reset 时清零。

### 7.6 规范三层架构（v6.1 重构）

严格按 `hrv_attention_algorithm_spec.md` 重构：

1. **第一层 测量值**：仅真实 RR/IBI（ms），不由 BPM 推算 HRV。预处理：RR ∈ [300, 2000]ms、逐搏质量 ≥0.5、邻近 7 搏（半径 3）有效中位数 ±20%、有效比例 <80% 或有效间期 <20 → 无效（不补零）。差分只用原序列相邻且均有效的非断层对。短窗 60s 算 HR、RMSSD、lnRMSSD、pNN50、SD1、SD2；长窗 5min 算 SDNN；频域 5min 每 30s 更新（4Hz 线性插值、线性去趋势、Hann 窗、50% 重叠 Welch，LF 0.04–0.15Hz、HF 0.15–0.40Hz，LF/HF 仅探索性）。
2. **第二层 个体相对唤醒**：个人静息基线（≥3 次 5min 静息会话）→ median、`scale = max(s_min, 1.4826·MAD)`（s_min：HR=1bpm、lnRMSSD=0.05）；`z_HR`、`z_HRV_down` 截断 ±4，`ΔHR = HR_t − HR_{t−60s}`；`A = 100·sigmoid(0.5·z_HR + 0.5·z_HRV_down)`，α=0.20 平滑；命名「相对生理唤醒/心脏负荷指数」，不得称压力或专注；无基线/有效心搏不足 → 不可用。
3. **第三层 标注模型**：压力二分类 L2 逻辑回归（IRLS）+ 专注 0–100 岭回归（clip 0–100）；特征 12 维（HR、ΔHR、lnRMSSD、SDNN、pNN50、SD1、SD2、z_HR、z_HRV_down、年龄、性别哑变量）+ 可选运动强度（13 维）；Platt / 线性校准仅在留出集拟合（样本 ≥20 时后 20% 留出）。无已校准模型时 `stress_score = null`、`focus_score = null`；每 tick 计算 60s 特征，5min SDNN/频域每 30s 更新；运动/高伪影/质量门控失败 → 输出无效。

### 7.7 学习行为分（辅助指标，FocusEstimator）

- 明确降级为辅助指标：`FocusResult.auxiliary = true`，**不再作为 `snapshot.focus` 规范专注度输出**；规范专注度只来自 §7.6 第三层已校准模型。
- 维度（缺失剔除后归一化，权重和 = 1）：
  - 分心控制 0.40：`base = clip(100 - 82 · distractionRatio, 0, 100)`，注意力残留惩罚 `residue = 12 · exp(-Δt/180s)`，`score = clip(base - residue, 0, 100)`；无 ratio 时按 `currentAppIsDistraction` 取 45/88/75。
  - 任务连续性 0.25：`effectiveSwitches = switchCount + 0.35 · toolSwitchCount`，`rate = effectiveSwitches / max(minutes, 1)`，`score = clip(100 - 187.5 · rate, 15, 100)`。
  - 有效专注时长 0.20：取消 15–120 分钟固定平台：`<10min` 55→75 smoothstep，`10–15min` 75→85，`15–120min` `85 + 7·(1 − exp(−(m−15)/25))`，`>120min` 每分钟 −0.05（下限 55），上限 92；微休息 ≥30s 最多 +5。
  - 目标推进 0.15：`45 + 55 · clip(goalProgress, 0, 1)`（progress≥1 给 100）。
- 输出 0.1 精度 `scoreFine`（`score = round(scoreFine)`），引擎对 `scoreFine` 做时间归一化 EWMA（τ=15s）与 CUSUM 温和下调，保证数值持续细微变化、不长时间固定。
- 置信度：授权且分心/切换数据齐全 0.90；仅其一 0.72；均缺 0.55；未授权含目标上限 0.40；未授权仅时长上限 0.35。
- 引擎集成：`AlgorithmSnapshot.behaviorFocus` 独立字段输出（`auxiliary = true`）；未加载模型时 UI 以「学习行为分（辅助）」展示并明确说明规范专注度需已校准模型。

### 7.8 用户画像个体化校准（UserProfile）

用户基础画像完全可选、仅存本机（`UserPreferences.userAge / userGender`），在引导页「今日专注目标」页或「我的 → 个人基础信息」填写；未填写时所有系数为 1，既有测试契约不变。

- **年龄（10..100）**：
  - 最大心率估算：`HRmax = 208 − 0.7 × age`（Tanaka et al. 2001），输出到 `PhysiologyResult.estimatedMaxHr`；
  - 心率储备：`HRR% = clip((weightedHr − restingHr) / (HRmax − restingHr), −0.2, 1.0)`，输出到 `PhysiologyResult.hrReservePct`；
  - 压力年龄校正：`reserveScale = clip(120 / (HRmax − restingHr), 0.85, 1.25)`，作用于 `(windowHrMedian − restingHr)` 后再除以 `hrScale`；
  - 疲劳累积负荷系数 `fatigueLoadFactor`：≥55 岁 ×1.10、≥45 岁 ×1.06、≥30 岁 ×1.00、≤22 岁 ×0.94、其余 ×0.97；时间常数 `tau = clip(75 / factor, 55, 95)` 分钟。
- **性别（male / female / other）**：
  - 静息心率群体先验：男 61、女 66、不便透露 63 BPM；
  - 仅在冷启动临时基线阶段做贝叶斯收缩：`medianHr = (rawMedianHr · n + prior · 3) / (n + 3)`，样本充足/正式基线建立后由真实个人数据主导；
  - 压力估算在提供画像时置信度 +0.02（上限不变），并在 `reason` 中说明已结合性别先验。
- **可解释性**：压力/疲劳/生理结果 `reason` 均写明所用年龄/性别修正（如「心率储备 X%（按年龄估算最大心率 Y BPM）」「已按年龄 X 岁校正疲劳累积速度」）。

---

## 8. Kotlin 实现清单

| 文件 | 职责 |
|------|------|
| `algorithms/Models.kt` | 数据模型、`UserProfile`（年龄/性别个体化先验）、`AlgorithmVersion`、`AlgorithmSnapshot`（含 `fatigue / signalQualityDetail / behaviorFocus / hrvSpec / activation / specModel`）、`FocusResult / StressResult / PhysiologyResult`（含 `scoreFine`、`auxiliary`、`algorithmVersion`、`estimatedMaxHr`、`hrReservePct`） |
| `algorithms/SignalQuality.kt` | 信号质量评估：连续性、缺失、异常 RR、运动干扰、原因列表 |
| `algorithms/HrvFeatures.kt` | 纯 RR 特征计算（RMSSD/SDNN/pNN50/lnRMSSD）与断层/伪影门控 |
| `algorithms/HrvCalculator.kt` | 兼容旧接口的 HRV 计算封装 |
| `algorithms/BaselineCalculator.kt` | 个人基线：冷启动、临时基线、MAD、异常排除、分时段 |
| `algorithms/StressEstimator.kt` | 压力估算（稳健 Z + Logistic，无状态，无 HRV 降级） |
| `algorithms/FatigueEstimator.kt` | 疲劳估算（Time-on-Task + HRV 下降 + 心率漂移 + 微休息；完全无状态） |
| `algorithms/FocusEstimator.kt` | 辅助「学习行为分」`estimate`（auxiliary=true，0.1 精度 scoreFine） |
| `algorithms/HrvSpecCalculator.kt` | 规范第一层：RR 质量门控、60s 时域、5min SDNN 与 Welch 频域（30s 缓存） |
| `algorithms/RelativeActivation.kt` / `PersonalBaseline.kt` | 规范第二层：个人静息基线与相对生理唤醒指数 |
| `algorithms/LabeledModels.kt` / `SpecModelStore.kt` | 规范第三层：L2 逻辑回归/岭回归、Platt/线性校准、标注训练与持久化编解码 |
| `algorithms/BehaviorTracker.kt` | 前台事件追踪、分心/切换/工具切换/微休息统计 |
| `algorithms/AlgorithmEngine.kt` | 管线编排：窗口、断层、规范三层输出、辅助行为分、EWMA/CUSUM、线程安全同步、状态/断连清理 |

---

## 9. 单元测试与测试数据

执行命令：

```bash
cd "/Users/cosinx/Desktop/Ai 项目/具体项目/开始吧青年"
./gradlew :app:testDebugUnitTest --console=plain
```

当前结果（v6.1）：**184 个测试，0 失败，0 错误，0 跳过**。

| 测试类 | 数量 | 覆盖范围 |
|--------|------|----------|
| `AdvancedAlgorithmsTest` | 29 | 信号质量（空/稳态/断层/尾延迟/全无效 HR）、HRV（无 RR/样本不足/精确 RMSSD/pNN50/常量/断层/伪影过滤）、疲劳（<10min/采样不足/低质量/stale/无 HRV 上限/HRV 下降/微休息缓解/NaN/无状态一致性）、多模态（IDLE/PAUSED/<60s/数据不足门控/三模态权重和=1/无 HRV 排除生理/未授权排除行为/NaN 比例/resetMultimodal/HrvResult 重载）、引擎（三指标独立输出/断连 40s 疲劳与多模态不可用但行为专注可用/IDLE/PAUSED/onDisconnected/无 RR 不伪造 HRV） |
| `AlgorithmsTest` | 59 | 核心算法、压力/专注/基线/HRV 既有契约 |
| `FocusPipelineRegressionTest` | 9 | 专注管线回归 |
| `BehaviorTrackerTest` | 10 | 行为追踪、切换/分心/微休息 |
| `StudyProgressTest` | 5 | 学习进度与目标 |
| `InsightGeneratorTest` | 6 | 洞察生成与数据不足 |
| `CountdownMathTest` | 8 | 倒计时时间计算 |
| `AppClassifierTest` | 20 | 应用分类与专注属性 |

测试数据说明：
- 测试使用确定性合成序列（固定 BPM / RR 模板与受控噪声/NaN/断层注入），不冒充真实用户数据。
- 合成压力/疲劳测试不用于声明准确率，只验证边界、门控、单调性与契约。
- 算法实验面板的「合成测试序列」仅用于链路验证，不写入数据库、不显示在首页或报告。

---

## 10. 算法实验面板（Algorithm Lab）

入口：应用内调试视图「算法实验室」（`feature/lab/AlgorithmLabScreen.kt` + `AlgorithmLabViewModel.kt`）。

展示内容：
1. **PIPELINE 链路状态**：算法版本/参数版本、统一状态、校准进度、有效样本、数据年龄、采样有效率、综合信号质量、数据跨度，以及 `signalQualityDetail`（质量分/可靠性/连续性/有效与异常 RR/缺失采样与最大间隔/运动干扰/原因）。
2. **RAW 原始采样**：最新读数（BPM、RR 数、接触状态、时间）与最近 12 条采样。
3. **HRV & BASELINE**：实时窗口 RMSSD、最近记录 RMSSD/SDNN/MeanRR/pNN50、RR 有效/总数、基线信息。
4. **OUTPUT 模块输出**（三指标独立）：
   - 规范专注度（已校准模型输出，无模型时明确不可用并说明原因）
   - 学习行为分（辅助指标，auxiliary=true，含 0.1 精度细粒度分数）
   - 规范压力（已校准模型输出，无模型时明确不可用）
   - 疲劳 FatigueEngine（等级、任务/HRV/心率分项、数据质量/样本、版本）
   - SPEC MODEL：记录压力/专注标注样本、训练/清除模型与训练状态提示
5. **REPLAY & EXPERIMENTS**：回放最近一次已完成专注的真实心率采样，用 60/120/180 秒窗口离线重算对比；结果卡展示自习专注度、压力、疲劳、多模态专注、分项、RMSSD/信号、信号评估与 reason；另提供明确标注「非真实数据」的合成测试序列。

---

## 11. 算法限制说明

1. **验证边界**：目前没有带可靠专注度标签的公开数据集；WESAD 仅能支撑压力/情感唤醒的方法参考，不能证明专注度准确率。在获得带标签的真实研究数据前，不声称任何准确率、敏感度或特异度。
2. **设备能力限制**：仅标准 BLE 心率服务；无 EDA、皮温、呼吸、加速度计。无法严格区分运动与压力，只能通过异常排除与质量门控保守处理。
3. **RR 可得性**：部分手环不提供 RR（flags bit4 未开启），此时 HRV 全部不可用，压力/疲劳/多模态专注降级或数据不足；不得用 BPM 伪造 RR。
4. **冷启动**：样本 <30 无法建立基线；30–119 为临时基线；正式结论需 ≥120 有效样本及校准完成。
5. **压力非 0 与低质量**：压力分最低 1 分是模型下界而非「无压力」；生理压力不等于心理压力，仅作趋势参考。
6. **疲劳早期参考固定**：引擎仅在会话前 5 分钟累积 `earlierAvgHr / earlierRmssd` 作为对照；超长会话中参考固定，HRV 相对下降反映的是「相对会话早期」的变化，而非全天基线变化。
7. **疲劳依赖会话时长**：<10 分钟不评估；无 HRV 时仅能依赖时长与心率漂移，置信度上限 0.65。
8. **规范模型限制**：压力/专注分数必须由真实标注数据训练并经留出集校准的模型输出；未加载模型时明确显示不可用（null），不把启发式/行为分冒充模型分；辅助「学习行为分」需使用情况访问权限，未授权时限制置信度上限 0.45/0.40/0.35。
9. **注意力残留与微休息**：参数（τ=180s、残留上限 12 分、微休息上限 5/8 分）来自文献方向与工程取舍，尚未做大规模个体校准，属于启发式权重。
10. **数据源缺口**：`toolSwitchCount` 模型已支持但当前数据源未提供，保持 `null` 不伪造；实际工具切换惩罚在数据接入前不会生效。
11. **采样与时钟**：依赖手机与设备时间戳；`BehaviorTracker` 已做时钟回拨钳位，但系统时钟大幅变化仍可能影响窗口估计。
12. **非医疗声明**：所有输出仅供个人了解学习与生理变化趋势，不用于诊断、治疗或健康决策。

---

## 12. 真实运行与测试报告（v5.1）

| 检查项 | 命令 | 结果 |
|--------|------|------|
| 编译 | `./gradlew :app:compileDebugKotlin --console=plain` | BUILD SUCCESSFUL |
| 单元测试 | `./gradlew :app:testDebugUnitTest --console=plain` | BUILD SUCCESSFUL；184 tests / 0 failed / 0 errors / 0 skipped |
| Debug APK | `./gradlew :app:assembleDebug --console=plain` | 见最终验证记录 |

说明：
- 以上为构建与自动化测试结果；真实硬件（BLE 手环）下的数据采集仍需在真机连接设备后通过「算法实验室」回放与实时面板观察确认。
- 真机验证建议清单：连接提供 RR 与不提供 RR 的手环各一次；观察无 RR 时 HRV/生理维度保持不可用且不伪造；模拟断连 >30s 确认疲劳与多模态专注变为不可用且 reason 正确；完成一次 >10 分钟自习确认疲劳分与趋势出现；授权/未授权使用情况访问各一次确认行为维度与置信度上限。

---

## 13. 十项交付对照

| # | 交付项 | 位置 |
|---|--------|------|
| 1 | 论文研究报告 | 本文档 §1–§3、§5–§7 |
| 2 | 算法比较表 | 本文档 §4 |
| 3 | 设备数据能力说明 | 本文档 §5 |
| 4 | 推荐算法与依据 | 本文档 §6 |
| 5 | 数学公式 | 本文档 §7 |
| 6 | Kotlin 实现 | `app/src/main/java/com/focusflow/app/algorithms/**` |
| 7 | 单元测试与测试数据 | `app/src/test/java/com/focusflow/app/algorithms/AdvancedAlgorithmsTest.kt` 等（§9） |
| 8 | 算法实验面板 | `feature/lab/AlgorithmLabScreen.kt`、`AlgorithmLabViewModel.kt`（§10） |
| 9 | 算法限制说明 | 本文档 §11 |
| 10 | 真实运行测试报告 | 本文档 §12 + 单测 XML 结果 |

---

## 14. v6.0 规范层（HRV 质量门控 / 个体基线 / 相对生理唤醒 / 带标注模型）

依据用户上传的《HRV、压力与专注度算法规范》增量实现，保留既有 v5.1 输出与全部断言（兼容层）：

- **`HrvSpecCalculator`**（`HrvSpecCalculator.kt`）
  - 预处理：剔除 RR 不在 `[300, 2000] ms`、逐搏设备质量 `< 0.5`；邻近 7 个有效心搏中位数 `m_i`，`|RR_i - m_i| / m_i > 0.20` 判疑似异常；有效比例 `< 80%` 或有效间期 `< 20` 返回 `valid = false`（指标全为 null，不补零）；差分只用原序列相邻且均有效、非断层的心搏对。
  - 时域：HR = 60000 / meanRR、SDNN（N−1）、RMSSD、lnRMSSD、pNN50(%)、SDSD、SD1 = √0.5·SDSD、SD2 = √max(0, 2·SDNN² − 0.5·SDSD²)。
  - 频域：4 Hz 线性插值、线性去趋势、Hann 窗、50% 重叠 Welch；LF 0.04–0.15 Hz、HF 0.15–0.40 Hz；至少 64 个有效 RR 且时长 ≥ 240s；LF/HF 仅探索性特征。
- **`PersonalBaseline` / `RelativeActivation`**（`PersonalBaseline.kt`）
  - ≥ 3 次独立 5 分钟静息会话：`b = median`，`s = max(s_min, 1.4826·MAD)`（HR `s_min = 1 bpm`，lnRMSSD `s_min = 0.05`）；`z_HR`、`z_HRV_down = (b_lnRMSSD − lnRMSSD)/s_lnRMSSD`，截断 ±4。
  - 相对生理唤醒指数 `A = 100·σ(0.5 z_HR + 0.5 z_HRV_down)`，α = 0.20 指数平滑；输出到 `AlgorithmSnapshot.activation`（`RelativeActivationResult`），仅命名“相对生理唤醒指数”，不等同于压力或专注度；无基线/有效心搏不足时为 `UNAVAILABLE` 且 `index = null`。
  - 引擎维护 60s 短窗（HR/RMSSD/pNN50/SD1/SD2）、5 分钟长窗（SDNN）与每 30s 复算频域；结果输出到 `AlgorithmSnapshot.hrvSpec`。
- **静息基线会话采集与持久化**（`RestingBaseline.kt`）
  - `RestingBaselineSession`：单次 5 分钟静息会话结果（hrMeanBpm、rmssdMs、lnRmssd、sdnnMs、validBeatFraction、nValidIntervals）。
  - `RestingBaselineCollector`：仅采纳有效读数（bpm 35..220、佩戴检测通过）的带时间戳 RR/IBI；`finish()` 要求数据跨度 ≥ 5 分钟、时间覆盖率（ΣRR / 跨度）≥ 80%、有效心搏比例 ≥ 80% 且有效间期 ≥ 20，否则返回 null（不伪造基线）；设备只有 BPM 无 RR/IBI 时无法产生会话。
  - `RestingBaselineCodec`：DataStore 字符串持久化（最多保留 10 次，容错解析）；`UserPreferences.restingBaselineSessions` 键 `resting_baseline_sessions`，`clearBaseline()` 一并清理。
  - `PersonalBaseline.fromRestingSessions(sessions)`：≥ 3 次独立会话才生成个体基线；`BaselineManager.restingSessions()/personalBaseline()/appendRestingSession()` 负责读写与追加。
  - 个人资料页“生理基线”面板提供“开始 5 分钟静息采集 / 取消静息采集”，展示会话计数 x/3、进度与失败原因；`StudySessionManager` 在 BLE 读数到达时独立于会话状态喂给收集器，满 5 分钟有效数据自动保存（墙钟安全上限 10 分钟）。
- **运动门控与兼容策略**（`AlgorithmEngine.kt`、`Models.kt`）
  - `HrReading.motionIntensity: Float? = null`（设备加速度派生 0..1；null 表示设备未提供，不做门控也不伪造运动特征）。
  - 窗口内任一轮读数 `motionIntensity ≥ HIGH_MOTION_THRESHOLD = 0.6`（工程初筛阈值，需按设备验证）判为高运动：`stress/focus/behaviorFocus/fatigue` 均返回 `UNAVAILABLE`（reason 含“检测到高运动”），规范短窗/5min/频域无效，`activation` 不可用，`specModel` 分数为 null；同时重置平滑状态与 CUSUM。
  - v6.1 起严格输出规范契约：`snapshot.stress` / `snapshot.focus` 只由已校准模型输出，未加载模型或门控失败时 `score = null` + 明确原因（引导到算法实验室训练）；原行为分仅作为辅助 `snapshot.behaviorFocus`（`auxiliary = true`），不冒充规范专注度。
  - 5min SDNN 必须来自约 5 分钟连续有效数据（跨度 ≥ 285s），否则长窗无效，避免用 2 分钟数据冒充 5min 特征；同时支持规范 §7.1 的 11 维短窗特征（不含 SDNN），便于更快完成标注训练。
- **`LabeledModels`**（`LabeledModels.kt`）
  - `BinaryLogisticModel`：特征标准化 + L2 逻辑回归（IRLS），输出 `100 × p_stress`；
  - `RidgeScoreModel`：岭回归连续分数，输出截断 `[0, 100]`；
  - `FocusLabel`：SART/PVT 行为标签公式 `100 × clip(1 − 0.6C' − 0.2O' − 0.2R', 0, 1)`；
  - `FeatureSchema`：11 维短窗特征（仅 60s，不含 SDNN）、12 维规范特征 `[HR, ΔHR, lnRMSSD, SDNN, pNN50, SD1, SD2, z_HR, z_HRV_down, 年龄, 性别_男, 性别_女]`、13 维（+运动强度）；必需字段缺失、年龄不在 10..100 或性别未知返回 null。
  - `SpecModels(stress, focus)` 由调用方注入 `AlgorithmEngine.snapshot(..., specModels = ...)`；`evaluateSpecModels` 仅在 stale/高运动/短窗无效/无个人基线/缺年龄性别/ΔHR 缺失（需 60s 前对比窗）/模型所需长窗无效/模型维度不符时返回 null 分数并给出原因；ΔHR = 最近 60s 短窗 HR 均值 − 前 60s（(60,120]s）有效窗 HR 均值；z 来自有效 `PersonalBaseline.standardize`。
  - 训练/校准：`SpecModelTrainer` 只取样本数最多的合法维度（11/12/13）训练；压力校准按类别分层留出约 20%（训练/校准都需两类齐备），Platt 校准带向恒等校准的轻微先验并限制斜率范围，避免小样本完全可分导致分数饱和到 0/100；专注线性校准取每 5 条留出 1 条。
  - 标注入口：算法实验室内置独立实时引擎（连接手环即可采样，无需开始自习），记录压力 0/1 或专注标注（同一状态至少间隔 5 秒），并展示采样/基线/画像/标注进度清单；会话结束后自动用真实历史 RR 重算个人基线（修复此前 `recomputeAsync` 未执行与历史 RR 未还原导致基线缺 HRV 的问题）。
  - 无标注数据时不接入模型、不填入通用系数，避免伪造压力/专注分数。
- **模型验证指标**（`ModelValidation.kt`）：`evaluateStress` → AUROC（Mann–Whitney 平均秩）/ AUPRC（阶梯 AP）/ Brier；`evaluateScore` → MAE / RMSE / Pearson；单一类别或同方差返回 null，仅提供指标计算，不生成任何默认准确率。
- **测试**：`HrvSpecV6Test.kt`（22 条）+ `HrvSpecV6BaselineAndModelsTest.kt`（16 条：静息收集器/编解码/会话基线、运动门控、Spec 模型输出与维度/协变量门控、11 维短窗模型、基线 HRV 重算、训练校准与编解码、特征 schema、验证指标）+ 其余回归测试。当前全量单元测试 **184 条，0 失败，0 跳过**。
- **仍需外部数据**：正式压力/专注模型系数需在真实标注数据（自评压力 / SART / PVT，必要时 WESAD 预训练 + 本机校准）上训练并按被试划分验证（AUROC/AUPRC/Brier/MAE/RMSE，对比仅年龄性别静息 HR 与仅个人基线模型）；本版本不声称准确率。
