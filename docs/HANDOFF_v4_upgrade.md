# 心迹 PULSE（自习专注度）大版本升级 · 交接报告

> 生成时间：2026-12-18 · 交接原因：token 预算见底，交由下一模型继续执行
> 项目路径：`/Users/cosinx/Desktop/Ai 项目/具体项目/开始吧青年`
> 包名：`com.focusflow.app`（**不改包名**，只改用户可见文案）
> 技术栈：Kotlin + Jetpack Compose + Material3 + Room(8表) + DataStore + Glance小组件 + Haze 1.6.10 液态玻璃导航 + KSP
> 构建：`./gradlew :app:assembleDebug`（编译）/ `./gradlew :app:testDebugUnitTest`（算法测试）
> 验证基线：当前 HEAD 构建通过；此前两轮 agent（UI线 496776b3 / 核心线 9ed75ec8）已启动但被中断，**改动状态未知，接手前先 `git status` / `git diff` 确认**。

---

## 〇、用户原始需求（按优先级，原文要点）

1. 项目定位从「学习专注」改为「自习专注度」——**所有用户可见的"学习"表述改成自习相关**；项目名改「自习专注度」。
2. 应用使用分析：系统自动区分 学习/娱乐/效率/出行 类应用；区分不了的让用户手动选类别；用户自主勾选哪些应用算「分心」、哪些不算；分心应用计入「分心时间」分析。
3. **算法必须做好**：专注度、压力监测、HRV。HRV 只能基于真实 RR 间期，不准就不加（**绝不允许模拟不准的数据**）。
4. Bug：底部控制栏乱点时误报「手环被关掉了/连接消失」，手环实际没断开——找到断连误判根因修复。
5. 倒计时：要像手机闹钟一样结束时播放声音；倒计时功能要能正常使用。
6. 首页：专注度显示处要标注「这是什么数据」（用户看不懂现在显示的是专注度）。
7. 压力监测：功能升级。
8. 「用户今天打算学习多久」：说明是**今日总时长**（非单次）；支持**用户自定义输入**（现在只有固定几个选项）。
9. 页面文字重复、排版问题修复。
10. 用户明确要求：**不要完全按指令，要有自己的想法和取舍**，把应用完善到最好。

## 一、任务清单与状态

> **2026-12-18 01:50 更新：全部 8 项已完成并通过编译 + 39 项算法单测 + assembleDebug，版本号升至 v4.0.0。详见文末「九、v4.0 完成记录」。**

| # | 任务 | 状态 | 负责人建议 |
|---|------|------|-----------|
| 1 | 重新命名：学习→自习专注度（用户可见文案） | ✅ 已完成 | UI线 |
| 2 | 应用使用分析：自动分类+用户手动分类+分心勾选 | ✅ 已完成 | UI线 |
| 3 | 算法升级：专注度/压力/HRV | ✅ 已完成 | 核心线 |
| 4 | BLE底部导航乱点→连接误判 bug | ✅ 已完成 | 核心线 |
| 5 | 倒计时：闹钟式声音提醒 | ✅ 已完成 | UI线 |
| 6 | 首页专注度数据含义标注 + 压力监测UI升级 | ✅ 已完成 | UI线 |
| 7 | 每日目标：总时长说明+自定义输入 | ✅ 已完成 | UI线 |
| 8 | 排版/重复文字细节修复 | ✅ 已完成 | UI线 |

## 二、关键文件地图（已 Glob 确认全部存在）

```
app/src/main/java/com/focusflow/app/
├── MainActivity.kt                  # 导航 + Haze 导航栏挂载点（BLE bug 需查这里）
├── FocusFlowApp.kt / AppContainer.kt
├── bluetooth/
│   ├── BleManager.kt                # ★ BLE bug 核心：断连判定、重连、GATT 回调
│   ├── BleModels.kt                 # BleConnectionState 枚举（CONNECTED/CONNECTING/RECONNECTING/FAILED/DISCONNECTED）
│   ├── StudyMonitorService.kt       # 前台服务，HR 数据轮询→算法输入
│   ├── BlePermissions.kt            # BLUETOOTH_SCAN/CONNECT + 定位权限封装
│   └── HrMeasurementParser.kt
├── algorithms/                      # ★ 算法线核心，纯 Kotlin 无 Android 依赖
│   ├── AlgorithmEngine.kt           # 总入口：聚合 HR/HRV/传感器→FocusResult+StressResult
│   ├── Models.kt                    # FocusResult/StressResult/HrvResult/Availability 等
│   ├── FocusEstimator.kt            # 专注度：多维融合+缺失维度重归一化+EWMA α=0.30+CUSUM
│   ├── StressEstimator.kt           # 压力：logistic 映射（待升级）
│   ├── HrvCalculator.kt             # HRV：仅真实 RR 间期（300–2000ms + MAD过滤）→RMSSD/SDNN/pNN50
│   ├── BaselineManager.kt / BaselineCalculator.kt  # 个人基线（心率/HRV 参考值）
│   └── DataQualityEngine.kt         # 数据质量门槛：无真实数据→null/UNAVAILABLE
├── timer/
│   ├── TimerEngine.kt               # 计时引擎（倒计时结束事件在此）
│   ├── StudySessionManager.kt       # 会话状态机（HR_FRESH_MS 等常量）
│   └── StudyState.kt                # StudyState 9 状态机
├── usage/
│   ├── UsageStatsRepository.kt      # UsageStatsManager 封装（需 PACKAGE_USAGE_STATS 授权）
│   └── UsagePreferences.kt          # DataStore：现有白/黑名单，需扩展为 分类+分心集合
├── alerts/
│   ├── AlertEngine.kt               # 分心/压力提醒触发（含震动+通知+手环震动）
│   └── data/prefs/AlertPreferences.kt
├── data/
│   ├── prefs/UserPreferences.kt     # dailyGoalMinutes 等（需支持自定义输入）
│   ├── db/AppDatabase.kt + Entities.kt + Daos.kt  # Room 8 表（勿随意改 schema，需迁移）
│   └── repository/*.kt              # Study/Device/Timer/Health Repository
├── feature/                         # 全部 Compose UI（UI 线负责）
│   ├── home/HomeScreen.kt + HomeViewModel.kt   # ★ 首页：专注度卡、连接状态、目标进度
│   ├── analytics/AnalyticsScreen.kt + VM       # 数据分析页（压力/专注度图表）
│   ├── usage/UsageScreen.kt + UsageViewModel.kt # ★ 使用分析页（分类+分心选择 UI 在这）
│   ├── timestudio/TimeStudioScreen.kt + VM     # 计时/倒计时设置页
│   ├── device/DeviceScreen.kt + VM             # 设备连接页
│   ├── profile/ProfileScreen.kt + VM           # 设置页（每日目标、关于、打赏已加好）
│   ├── onboarding/OnboardingScreen.kt          # 引导页（已美化+权限一次性申请）
│   ├── report/StudyReportScreen.kt + VM        # 学习报告
│   ├── alerts/AlertSettingsScreen.kt + VM      # 提醒设置
│   └── lab/AlgorithmLabScreen.kt + VM          # 算法实验室（调试用）
├── design/
│   ├── components/                   # InkPanel/Gauge/Charts(折线图)/Common 等设计系统
│   ├── glass/LiquidGlassNavBar.kt    # ★ 底部液态玻璃导航栏（BLE bug 嫌疑点之一）
│   └── theme/                        # PulseColors、SoraFamily、MonoFamily
├── core/NotificationHelper.kt / TimeUtils.kt
├── widgets/                          # Glance 小组件
└── devices/WearableDeviceAdapter.kt
app/src/test/java/com/focusflow/app/algorithms/AlgorithmsTest.kt  # ★ 算法单测，改算法必须同步改测试
```

## 三、BLE 连接误判 Bug —— 排查指南（任务4，最高优先）

**现象**：底部导航栏快速乱点多个 tab 时，UI 突然显示「手环被关掉了/连接消失」，但手环实际仍连接、数据仍在传。

**排查路径**：
1. `BleManager.kt`：找 `onConnectionStateChange` 回调 → 看 `state == STATE_DISCONNECTED` 分支是否直接置 `BleConnectionState.DISCONNECTED/FAILED` 而无防抖；找 `disconnect()`/`close()` 是否被 UI 层在页面切换时误调用。
2. `StudyMonitorService.kt`：前台服务是否被 `onDestroy`/`stopForeground` 误触发（导航切换→ViewModel 清理→service stop 竞态）。
3. `MainActivity.kt` + `LiquidGlassNavBar.kt`：导航切换是否重建 NavHost/销毁页面作用域，导致 `HomeViewModel` 的 BLE 订阅被取消并触发清理逻辑；Haze/手势是否吞掉点击导致状态错乱。
4. **修复原则**（agent 已获指令，供复核）：断连判定加防抖——进入 DISCONNECTED 候选态后启动 3 秒确认窗口，期间收到任何 BLE 数据包/心跳即取消；UI 导航切换绝不调用 `bleManager.disconnect()`/`stopService`。若 agent 未完成，按此方案实现。

## 四、算法现状与升级设计（任务3，用户最强调"算法一定做好"）

### 现状（已确认）
- 真实数据门槛：无真实 HR/RR/基线/未校准 180s → `FocusResult`/`StressResult` 输出 `availability=UNAVAILABLE`、score=null。**保持此原则，绝不造假数据。**
- HRV：仅当设备提供真实 RR 间期时计算，过滤 300–2000ms + 中位数/MAD 去异常 → RMSSD/SDNN/pNN50。
- 专注度：多维融合，缺失维度自动重新归一化权重；EWMA(α=0.30)+CUSUM 平滑；120s 窗口。
- 压力：logistic 映射（待升级）。
- StudyState 9 状态机；timer-only 模式隔离生理数据。

### 升级设计（给下一模型的明确方案）

**A. 专注度 FocusEstimator**
- 输入维度：心率相对基线偏移（↑=分心/压力）、HRV(RMSSD) 相对基线（↓=专注下降）、手环传感器（若有 activity/EDA 类字段，见 BleModels）、以及 UsageStats 分心应用使用（来自任务2的分心集合，作为外部惩罚项，权重 0.15–0.25）。
- 每个维度独立归一化到 0–100（个人基线 z-score → logistic），缺失维度剔除并把权重按比例分摊给其余维度（现有逻辑，复核边界：全部缺失→UNAVAILABLE）。
- 时间平滑：保留 EWMA α=0.30；CUSUM 用于突变检测（分心事件），触发时短期压低分数而非瞬时清零。
- 输出：score(0–100)、confidence(基于有效维度数/数据新鲜度)、level(高/中/低专注)、各维度子分（供 UI tooltip/报告用）。

**B. 压力 StressEstimator 升级**
- 输入：HRV(RMSSD 低→压力高，权重最高)、心率相对基线(↑→压力↑)、手环压力/EDA 传感器(若有)、UsageStats 分心应用(辅助)。
- 融合方式：各维度先归一化 0–1（相对个人基线），加权求和后过 logistic 得 0–100 压力分；同时输出 level(low/moderate/high，阈值 33/66) 和 confidence。
- 解耦原则：压力与专注度共享输入但独立输出，互不污染；专注度的 CUSUM 突变不应直接改压力分。
- 在 `Models.kt` 的 `StressResult` 增加 `level`/`confidence`/`dimensionScores` 字段（data class 加默认值保持兼容）；`FocusResult` 同样补 `confidence`/`dimensionScores`。UI 线会消费这些字段做标签和解读文案。

**C. HRV HrvCalculator**
- 只在真实 RR 序列可用时输出；校验：RR∈[300,2000]ms、去除 >3×MAD 的离群、至少 20 个有效 RR 才出 RMSSD/SDNN/pNN50，否则 UNAVAILABLE。
- RMSSD 计算用相邻 RR 差分的均方根；SDNN 用标准差；pNN50 用 >50ms 差分占比。全部 double 精度。
- **若设备不提供 RR 间期，UI 完全不显示 HRV 模块**（现有门槛已满足，复核即可）。

**D. 数据流确认**
- `StudyMonitorService` 轮询 → `AlgorithmEngine` → `liveMetrics`(Flow) → HomeViewModel/AnalyticsViewModel。确认压力 level/confidence 能透传到 UI；若 Flow 类型是密封类/Pair，扩展时保持向后兼容。

**E. 测试**
- `AlgorithmsTest.kt`：现有测试覆盖归一化/门槛/EWMA；升级后必须：①无数据→UNAVAILABLE；②单维度缺失→权重重分配且分数合理；③HRV 伪数据（手工构造 RR 序列）→RMSSD 值正确；④压力 level 阈值边界。跑 `testDebugUnitTest` 全绿。

## 五、使用分析分类方案（任务2，UI线+数据层）

**自动分类（UsageStatsRepository 或新文件 AppClassifier.kt，放 usage/ 包）**：
- 输入：已安装应用列表（packageName + label）。
- 启发式：①内置映射表（packageName→类别），覆盖常见应用：
  - 自习/学习类：com.tencent.mtt(com.tencent.mtt), 知乎, 得到, 微信读书, 扇贝, 墨墨, Anki, Google Classroom, Khan Academy 等
  - 娱乐类：抖音, 快手, 哔哩哔哩, 斗鱼, 虎牙, 网易云音乐, QQ音乐, 电视剧/视频App
  - 效率类：WPS, Notion, Obsidian, Google Docs/Keep/Tasks, Todoist, 飞书, 钉钉, Slack, GitHub, VSCode 系
  - 出行类：高德, 百度地图, 滴滴, 美团, 饿了么, 12306, 滴滴加油等
  - 社交类（归入娱乐或单独）：微信, QQ, Telegram, WhatsApp —— 建议归「社交」独立类或并入娱乐，**用户可在 UI 改**
  - 游戏类：包名含 game/游戏特征或已知游戏 → 娱乐
  - 其他/未知 → 交给用户手动选
- 兜底启发式：包名关键词匹配（edu/study/note/doc→效率或自习；video/music/game/live→娱乐；map/ride/didi/metro→出行），匹配不到→UNKNOWN。

**数据层扩展（UsagePreferences.kt，DataStore，注意向后兼容）**：
- 新增：`app_category_map: Map<String, AppCategory>`（包名→LEARN/ENTERTAIN/PRODUCTIVITY/TRAVEL/SOCIAL/OTHER/UNKNOWN）
- 新增：`distracting_apps: Set<String>`（用户勾选为分心的包名集合）
- 迁移：旧的白名单/黑名单字段读取时一次性合并进新结构（白名单→不分心，黑名单→分心），写回新字段后可弃旧字段（不必删，读取优先新字段）。
- `enum class AppCategory` 放 UsagePreferences.kt 或单独文件。

**UI（UsageScreen.kt + UsageViewModel.kt）**：
- 顶部：UsageStats 授权状态卡（未授权→跳系统设置按钮 `Settings.ACTION_USAGE_ACCESS_SETTINGS`）。
- 列表按类别分组（自习/娱乐/效率/出行/社交/其他/未分类），每个应用行：图标+名称+类别下拉（点击弹出类别选择）+「分心」开关。
- 「未分类」组置顶或高亮，提示用户逐个选择（可加「一键全部归为娱乐」等批量操作，酌情）。
- 汇总卡：今日各类别使用时长、分心时长占比。
- 分析消费：AnalyticsRepository/算法线读取 `distracting_apps` ∪ 自动识别的 ENTERTAINMENT 类 作为分心应用集；用户勾选优先级最高（用户说不分心的娱乐应用不计入）。

## 六、其余任务要点

**任务1 重命名**：只改用户可见字符串（stringResource/Text("...")/通知文案/小组件文案），不改类名/包名/变量名。重点文件：strings.xml、AndroidManifest.xml label、HomeScreen/Onboarding/Profile/Usage/Analytics/Timestudio/Device/Report/AlertSettings/AlgorithmLab 各 Screen 的中文文案、Widgets.kt、NotificationHelper.kt、AlertEngine.kt 通知标题。语境规则：「学习模式」→「自习模式」、「学习记录/报告」→「自习记录/报告」、「今日学习」→「今日自习」、「开始吧青年」→「自习专注度」、「专注学习」→「专注自习」。算法术语（focus/study 标识符）不动。

**任务5 倒计时声音**：TimerEngine 倒计时结束→发事件；AlertEngine 或新 CountdownAlarmPlayer 用 `MediaPlayer` 播放 `Settings.System.DEFAULT_ALARM_ALERT_URI`（或 RingtoneManager.TYPE_ALARM），前台服务场景确保能响；TimeStudioScreen 加声音开关（存 AlertPreferences 或 UserPreferences）。不要引第三方依赖。

**任务6 首页标注**：HomeScreen 专注度/压力卡片，分数旁加 MicroLabel「专注度」「压力指数」+ 一行小字说明（如「基于心率与HRV估算」）。压力区加 level 标签+趋势。AnalyticsScreen 压力图表确认有 level 着色。

**任务7 每日目标**：UserPreferences.dailyGoalMinutes 已存在；ProfileScreen 把固定选项改为「点击当前值→弹窗输入分钟数(10–600)」+ 保留 2–3 个快捷档。文案明确「今日自习总时长目标」。

**任务8 排版**：逐页扫一遍明显重复标题/副标题、异常间距，轻量修，不重构。

## 七、给下一模型的执行建议

1. 先 `cd "/Users/cosinx/Desktop/Ai 项目/具体项目/开始吧青年" && git status && git diff --stat` 确认两个被中断 agent 留下的半成品改动，`git stash` 或保留由你判断（若改动方向正确可保留续作）。
2. 推荐仍按两线并行：UI线（任务1/2/5/6/7/8）+ 核心线（任务3/4）。两线文件交集极小（UI线不碰 algorithms/bluetooth；核心线不碰 feature/strings）。
3. 每线完成跑 `./gradlew :app:compileDebugKotlin`；核心线额外跑 `testDebugUnitTest`。
4. 最后统一 `assembleDebug` + 人工过一遍 `git diff --check`。
5. **红线**：不改包名；不动 Room schema（除非加迁移）；不引第三方依赖；不伪造任何生理数据；HRV 无真实 RR 就隐藏。
6. 已知未验证项（沿用）：无真实 BLE 硬件实测；UsageStats 需用户手动授权；AGSL 仅模拟器验证；进程被杀后后台轮询停止。

## 八、本次会话已完成的工作（供参考，勿重复）

- v3.2：修复普通计时会话恢复；视觉刷新（图表 reveal 动画、心跳波 idle 停止、底部间距统一、首页卡片与分析排序）。
- OnboardingScreen：4页引导+PageReveal动效+权限一次性申请（已完成，构建通过）。
- ProfileScreen：ABOUT 区重写 + 「支持作者·打赏」入口+二维码弹窗（已完成，构建通过）。
- 本报告：交接文档。

## 九、v4.0 完成记录（2026-12-18）

### 改动摘要（按任务）
1. **重命名**：report / onboarding / alerts / usage / device / lab / widgets / NotificationHelper / StudySessionManager / StudyState / UserPreferences / HomeScreen / ProfileScreen / TimeStudioScreen / AnalyticsScreen / FocusEstimator / StudyMonitorService 全部用户可见「学习」→「自习」（剩余仅注释与标识符）。`AppCategory.STUDY` label 改为「自习」，key 不变。
2. **应用使用分析**：新增 `usage/AppClassifier.kt`（内置常见应用映射 + 前缀规则 + 关键词启发式，无法判断返回 null）；`UsagePreferences` 新增 `distractionOptOut` 与 `AppCategory.TRAVEL`，`categoryOf/isDistraction` 改为「用户手动 > 自动推断」，`setCategory` 始终写入用户选择（含「其他」），新增 `clearCategory` 恢复自动；娱乐/游戏默认计为分心，用户可取消（opt-out），白名单优先；`UsageScreen` 今日列表按类别分组展示，类别弹窗显示当前是自动/手动并可「恢复自动」；`UsageStatsRepository` 与 `StudySessionManager` 均改用新判定（分心时长/占比、行为信号、分心提醒、报告均生效）。
3. **算法升级**：`StressEstimator` 新增 `behavior: BehaviorSignals? = null`，行为维度权重 0.10（仅可用时参与，null 时完全不影响分数/置信度/reason），三分支重构为统一收集-归一化；`AlgorithmEngine` 将 behavior 同时传入压力估算，并新增基于 `DataQualityEngine.CusumDetector` 的专注度 CUSUM 持续偏移检测（单点尖峰不触发，持续偏移温和下调 8–12 分并写明原因，状态切换/中断/reset 清零）；`AlgorithmsTest` 39 项全绿（新增 9 项 v4 用例）。
4. **BLE 误判断连**：`BleManager` 防抖闭环——收到任意心率特征通知第一时间取消 pending 确认（解析前）、确认任务加 `confirmGeneration` 代次校验防竞态、服务发现/描述符/电池等 GATT 活动均取消确认、连接/重连/失败路径取消 pending、`connectInternal` 加 `manualDisconnect` 守卫、确认窗口内 UI 保持 CONNECTED 不闪断。已只读确认导航切换不会调用 disconnect/stopService。
5. **倒计时闹钟铃声**：`AlertPreferences` 新增 `countdownSoundEnabled`（key `countdown_sound_enabled`，默认 true）；`AlertEngine` 新增 `alarmRinging`/`startAlarm()`/`stopAlarm()`（系统闹钟铃声回退链 + MediaPlayer 循环 + AudioFocus + 30s 自动停 + 回前台自动停 + 异常兜底），COUNTDOWN 分支接入且不受冷却限制；`TimeStudioScreen` 倒计时 Tab 新增铃声开关、响铃横幅与「停止响铃」。
6. **首页专注度/压力标注**：专注度加「自习专注度 / FOCUS · 0–100」标签、置信度、数据含义说明（基于真实心率与 HRV 估算，非医疗诊断），无分数时显示具体原因（未连接/校准中/等待数据/中断/暂停/仅计时/设备异常）；压力加 level 状态胶囊（低 mint / 中 amber / 高 coral）、趋势、置信度、分项拆解展开面板；分析页补充压力等级图例与最新值胶囊。
7. **每日目标**：ProfileScreen 标题「今日自习总时长目标」+ 说明为今日累计总时长，点击弹窗自定义输入 10–600 分钟（非法输入提示不保存）+ 快捷档；`ProfileViewModel.setDailyGoal` 校验 0 或 10–600。
8. **排版**：Onboarding 重复说明精简；分析页间距补齐；首页/TimeStudio 重复提示清理。

### 验证
- `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest` → BUILD SUCCESSFUL，39 tests / 0 failures。
- `./gradlew :app:assembleDebug` → 通过，APK 位于 `app/build/outputs/apk/debug/app-debug.apk`（v4.0.0，versionCode 6）。
- 修改前完整备份：`/Users/cosinx/Desktop/Ai 项目/backup_v4.0_pre_20261218_013809`。

### 已知未验证项
- 无真机 BLE 硬件联调（防抖、断连重连、手环震动需真机复测）；
- 闹钟铃声在静音/DND/蓝牙耳机场景的实际响铃表现需真机确认；
- UsageStats 需用户手动授权后才有数据；自动分类基于包名/应用名启发式，冷门应用可能落到「其他」由用户手动指定。
