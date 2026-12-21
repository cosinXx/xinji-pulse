package com.focusflow.app.feature.lab

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.focusflow.app.algorithms.AlgorithmVersion
import com.focusflow.app.algorithms.Availability
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.design.components.FocusSubMetricsRow
import com.focusflow.app.design.components.GhostButton
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.IconButtonGhost
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PanelCornerCompact
import com.focusflow.app.design.components.PrimaryButton
import com.focusflow.app.design.components.SectionHeader
import com.focusflow.app.design.components.StatusPill
import com.focusflow.app.design.components.ThinProgress
import com.focusflow.app.design.components.focusSubScores
import com.focusflow.app.design.components.sanitizeLegacyTerms
import com.focusflow.app.design.theme.MonoFamily
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily
import java.time.format.DateTimeFormatter
import java.util.Locale

private val LabClockFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private val LabDateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

/**
 * 算法实验室（Algorithm Lab）：
 * 观察真实模块的输入与中间输出，回放历史采样，对比不同窗口参数。
 * 所有估算均为算法估算，不是医疗或心理诊断。
 */
@Composable
fun AlgorithmLabScreen(vm: AlgorithmLabViewModel, navController: NavController) {
    val state by vm.state.collectAsStateWithLifecycle()
    val live = state.live

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 10.dp, bottom = 48.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButtonGhost(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
                onClick = { navController.popBackStack() },
                size = 40.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                MicroLabel("ALGORITHM LAB · 开发调试视图", color = PulseColors.mint.copy(alpha = 0.9f))
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "算法实验室",
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "查看真实模块的输入、数据质量与中间输出；用于排查「为什么是这个估算值」。",
            color = PulseColors.textMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 14.dp) {
            Column {
                Text(
                    text = "小白怎么看这个页面",
                    color = PulseColors.mint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(6.dp))
                PlainHint("分数都是 0–100，越高表示越强；只是算法估算，不是医学或心理诊断。")
                PlainHint("专注力：现在有多专心。综合看「心率变异性（身体放松度）+ 有没有切出去刷手机 + 连续学了多久」。")
                PlainHint("压力：身体有多紧绷，只根据心率和心率变异性估算，不代表情绪好坏。")
                PlainHint("疲劳：连续学习越久、恢复越差分数越高；至少连续学习 10 分钟才会给分。")
                PlainHint("可信度：这个分数有多可信（0–100%），数据少或信号差时会变低。")
                PlainHint("信号质量 / 校准：手表贴合好不好、数据稳不稳；刚戴上的前约 5 分钟先学习你的静息水平，叫「校准」。")
                PlainHint("HRV（心率变异性）：即 RMSSD / SDNN / pNN50，是两次心跳间隔的小变化，通常越大越放松；手表不给 RR 原始间隔就不计算，也不会拿假数据凑数。")
                PlainHint("相对生理唤醒指数：拿现在的心率和 HRV 跟「你自己的静息基线」比，接近 50 表示跟平时静息差不多，越高表示心率偏快或心率变异性偏低。运动、兴奋、咖啡因、疼痛和心理压力都可能让它升高，所以它不是压力，也不是专注力。")
                PlainHint("「不可用 / 校准中」表示数据条件还不够，不是出错了。")
            }
        }
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 12.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "调试视图",
                    color = PulseColors.amber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "「合成测试」使用合成数据，仅用于验证算法链路，非真实数据；不会写入数据库，也不会显示在首页或报告。",
                    color = PulseColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // ── 版本与状态 ──
        SectionHeader(label = "PIPELINE · 链路状态")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            LabRow("算法版本", "${AlgorithmVersion.VERSION} / ${AlgorithmVersion.PARAMS_VERSION}")
            LabRow("统一状态", "${state.ui.state.name} · ${state.ui.label}")
            LabRow(
                "校准进度",
                "${(state.ui.calibrationProgress.coerceIn(0f, 1f) * 100).toInt()}% · ${if (live?.calibrated == true) "已完成" else "未完成"}"
            )
            if (live != null) {
                ThinProgress(
                    progress = live.calibrationProgress,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    color = PulseColors.mint
                )
                LabRow("有效样本", "${live.hrCount}（窗口 ${((live.behaviorFocus?.windowMs ?: live.focus.windowMs) / 1000)}s）")
                LabRow("数据年龄", live.dataAgeMs?.let { "${it / 1000}s 前" } ?: "无数据")
                LabRow("采样有效率", "${(live.hrQuality * 100).toInt()}%")
                LabRow("综合信号质量", "${(live.signalQuality * 100).toInt()}%")
                LabRow("数据跨度", "${live.dataSpanMs / 1000}s")
                live.signalQualityDetail?.let { sq ->
                    LabRow(
                        "信号质量评估",
                        "${(sq.qualityScore.coerceIn(0f, 1f) * 100).toInt()}% · ${if (sq.isReliable) "可靠" else "不可靠"}"
                    )
                    LabRow("连续性得分", "${(sq.continuityScore.coerceIn(0f, 1f) * 100).toInt()}%")
                    LabRow("有效/异常 RR", "${sq.validRrCount} / ${(sq.abnormalRrRatio.coerceIn(0f, 1f) * 100).toInt()}%")
                    LabRow("缺失采样", "${sq.missingCount} · 最大间隔 ${sq.maxGapMs / 1000}s")
                    LabRow("运动干扰", if (sq.motionInterferenceDetected) "疑似存在" else "未检出")
                    if (sq.reasons.isNotEmpty()) {
                        LabRow("质量原因", sq.reasons.joinToString("；"))
                    }
                }
            } else {
                Text("暂无算法快照：开始自习并接收真实心率后更新", color = PulseColors.textMuted, fontSize = 11.sp)
            }
        }

        Spacer(Modifier.height(20.dp))

        // ── 原始数据 ──
        SectionHeader(label = "RAW · 原始心率采样（最近 12 条）")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            val last = state.lastReading
            if (last != null) {
                val contact = when (last.contactDetected) {
                    true -> "贴合"
                    false -> "未贴合"
                    null -> "设备不支持"
                }
                LabRow("最新读数", "${last.bpm} BPM · RR ${last.rrIntervalsMs.size} 个 · 接触 $contact")
                LabRow("时间", TimeUtils.toLocalDateTime(last.timestamp).format(LabClockFormatter))
            }
            if (state.recentHr.isEmpty()) {
                Text("还没有心率采样记录", color = PulseColors.textMuted, fontSize = 11.sp)
            } else {
                Spacer(Modifier.height(6.dp))
                val recent = remember(state.recentHr) { state.recentHr.takeLast(12).reversed() }
                recent.forEachIndexed { index, sample ->
                    key(sample.timestamp, sample.bpm, index) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = TimeUtils.toLocalDateTime(sample.timestamp).format(LabClockFormatter),
                                color = PulseColors.textMuted,
                                fontFamily = MonoFamily,
                                fontSize = 10.sp,
                                modifier = Modifier.width(66.dp)
                            )
                            Text(
                                text = "${sample.bpm} bpm",
                                color = PulseColors.textPrimary,
                                fontFamily = MonoFamily,
                                fontSize = 11.sp,
                                modifier = Modifier.width(60.dp)
                            )
                            Text(
                                text = sample.rrIntervalsMs?.takeIf { it.isNotBlank() }?.take(42) ?: "无 RR",
                                color = PulseColors.textSecondary,
                                fontFamily = MonoFamily,
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // ── HRV 与基线 ──
        SectionHeader(label = "HRV & BASELINE · 特征与基线")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            LabRow("RMSSD（规范 60s 短窗）", live?.rmssd?.let { "${String.format(Locale.US, "%.1f", it)} ms" } ?: "不可用（无 RR 或样本不足）")
            val spec = live?.hrvSpec
            val specShort = spec?.shortWindow
            val specFive = spec?.fiveMinute
            val specFreq = spec?.frequency
            LabRow("平均心跳间隔", specShort?.takeIf { it.valid }?.meanRrMs?.let { "${String.format(Locale.US, "%.0f", it)} ms" } ?: "不可用")
            LabRow("pNN50", specShort?.takeIf { it.valid }?.pnn50Percent?.let { "${it.toInt()}%" } ?: "不可用")
            LabRow("RR 有效/窗口", "${specShort?.nValidIntervals ?: 0} / 有效比例 ${((specShort?.validBeatFraction ?: 0f).coerceIn(0f, 1f) * 100).toInt()}%")
            LabRow(
                "v6 短窗 HR / RMSSD / pNN50",
                if (specShort?.valid == true) {
                    "${String.format(Locale.US, "%.1f", specShort.hrMeanBpm ?: 0f)} bpm / " +
                        "${String.format(Locale.US, "%.1f", specShort.rmssdMs ?: 0f)} ms / " +
                        "${(specShort.pnn50Percent ?: 0f).toInt()}%"
                } else {
                    "不可用（${specShort?.reason?.ifEmpty { "尚未积累到 60 秒有效搏间期" } ?: "暂无数据"}）"
                }
            )
            LabRow(
                "v6 SDNN（5 分钟）",
                specFive?.sdnnMs?.takeIf { specFive.valid }?.let { String.format(Locale.US, "%.1f", it) + " ms" }
                    ?: "不可用（${specFive?.reason?.ifEmpty { "尚未积累到 5 分钟有效搏间期" } ?: "暂无数据"}）"
            )
            LabRow(
                "v6 SD1 / SD2",
                if (specShort?.valid == true) {
                    "${String.format(Locale.US, "%.1f", specShort.sd1Ms ?: 0f)} / " +
                        "${String.format(Locale.US, "%.1f", specShort.sd2Ms ?: 0f)} ms"
                } else "不可用"
            )
            LabRow(
                "v6 频域 LF / HF（仅探索）",
                if (specFreq?.valid == true) {
                    val lfhf = specFreq.lfHfRatio?.let { String.format(Locale.US, "%.2f", it) } ?: "—"
                    "${String.format(Locale.US, "%.0f", specFreq.lfPowerMs2 ?: 0f)} / " +
                        "${String.format(Locale.US, "%.0f", specFreq.hfPowerMs2 ?: 0f)} ms² · LF/HF $lfhf"
                } else {
                    "不可用（${specFreq?.reason?.ifEmpty { "需要约 5 分钟有效搏间期" } ?: "需要约 5 分钟有效搏间期"}）"
                }
            )
            val act = live?.activation
            LabRow(
                "相对生理唤醒指数（不是压力/专注）",
                when {
                    act?.availability == Availability.AVAILABLE ->
                        "${String.format(Locale.US, "%.0f", act.index ?: 0f)}（平滑 ${String.format(Locale.US, "%.0f", act.smoothedIndex ?: 0f)}）· zHR ${String.format(Locale.US, "%.2f", act.zHr ?: 0f)} · zHRV↓ ${String.format(Locale.US, "%.2f", act.zHrvDown ?: 0f)}" +
                            if (act.provisionalBaseline) " · 临时基线" else ""
                    else -> "不可用（${act?.reason?.ifEmpty { "需要个人静息基线与 60 秒有效搏间期" } ?: "需要个人静息基线与 60 秒有效搏间期"}）"
                }
            )
            Spacer(Modifier.height(6.dp))
            Hairline()
            Spacer(Modifier.height(6.dp))
            val b = state.baseline
            LabRow("静息基线心率", b?.restingHr?.let { "${String.format(Locale.US, "%.1f", it)} bpm" } ?: "尚未建立")
            LabRow("静息基线 HRV", b?.hrvRmssd?.let { "${String.format(Locale.US, "%.1f", it)} ms" } ?: "尚未建立")
            LabRow("基线采样数", "${b?.sampleCount ?: 0}")
            LabRow("基线更新时间", b?.updatedAt?.takeIf { it > 0 }?.let { TimeUtils.toLocalDateTime(it).format(LabDateTimeFormatter) } ?: "—")
        }

        Spacer(Modifier.height(20.dp))

        // ── 用户画像与个体化校准 ──
        SectionHeader(label = "PROFILE · 用户画像个体化校准")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            val profile = state.userProfile
            LabRow("年龄", profile.validAge?.let { "$it 岁" } ?: "未填写（使用通用默认参数）")
            LabRow("性别", profile.genderLabel)
            LabRow(
                "估算最大心率",
                profile.estimatedMaxHr?.let {
                    "${String.format(Locale.US, "%.0f", it)} bpm（按年龄估算，用于衡量心率变化空间）"
                } ?: "需填写年龄后计算"
            )
            LabRow(
                "参考静息心率",
                profile.restingHrPrior?.let {
                    "${String.format(Locale.US, "%.0f", it)} bpm（刚开始数据少时先按性别给个大概参考）"
                } ?: "需填写性别后生效"
            )
            LabRow(
                "疲劳变化系数",
                String.format(Locale.US, "×%.2f", profile.fatigueLoadFactor) +
                    if (profile.validAge == null) "（未填年龄，默认 ×1.00）" else "（按年龄略微调整，数值越大疲劳来得稍慢）"
            )
            Spacer(Modifier.height(6.dp))
            Hairline()
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (profile.isProvided) {
                    "已启用个性化校准：年龄和性别只用来微调三处——压力判断更贴合你的心率范围、疲劳累积速度略微调整、刚戴上数据少时先用大概的静息心率作参考。等积累到你的真实数据后，会以你自己的实测为主；信息只保存在本机。"
                } else {
                    "尚未填写年龄/性别，当前使用通用默认参数。可在「我的 → 个人基础信息」中补充（不填也能正常使用）。"
                },
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        }

        Spacer(Modifier.height(20.dp))

        // ── 规范模型（产品自动采样与自动训练，无需用户手动操作） ──
        SectionHeader(label = "SPEC MODEL · 自动模型训练")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            LabRow("压力模型（L2 逻辑回归）", if (state.stressModelLoaded) "已就绪（自动训练）" else "自动积累中：继续专注即可")
            LabRow("专注力模型（岭回归）", if (state.focusModelLoaded) "已就绪（自动训练）" else "自动积累中：继续专注即可")
            LabRow("自动样本", "共 ${state.labeledSampleCount} 条 · 压力 ${state.stressLabeledCount} · 专注 ${state.focusLabeledCount}")
            val shortSpec = live?.hrvSpec?.shortWindow
            LabRow(
                "实时采样",
                when {
                    live == null -> "等待手环读数（连接设备并开始生理监测专注后自动采集）"
                    shortSpec?.valid != true -> "等待有效 RR：${shortSpec?.reason ?: "暂无 RR 数据"}"
                    live.specModel?.deltaHrBpm == null -> "已收到 60s 有效 HRV，继续等待 2 分钟以计算 ΔHR"
                    else -> "60s HRV 与 ΔHR 已就绪，专注中将自动采样"
                }
            )
            val profile = state.userProfile
            val baselineReady = live?.activation?.availability == Availability.AVAILABLE
            LabRow(
                "基线/画像",
                when {
                    !baselineReady -> "缺少个人静息基线：到「我的 → 规范静息基线」采集，或完成一次生理监测自习"
                    profile.validAge == null || profile.gender.isBlank() ->
                        "已使用中性默认画像自动训练；到「我的 → 个人基础信息」补全可提升贴合度"
                    else -> "个人基线、年龄与性别已就绪"
                }
            )
            LabRow(
                "压力样本分布",
                "放松 ${state.stressNegCount} 条 / 有压力 ${state.stressPosCount} 条（系统自动标注）"
            )
            LabRow("训练门槛", "压力需 ≥10 条且两类各 ≥3；专注力需 ≥6 条；每 5 条新样本自动重训")
            if (state.trainMessage.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(state.trainMessage, color = PulseColors.textSecondary, fontSize = 11.sp, lineHeight = 16.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "模型由产品在后台自动完成，无需手动标注或点击训练：专注进行中每 20 秒自动采集一条规范特征，专注标签来自行为信号专注力，压力标签来自相对生理唤醒指数自动标注，达到门槛后自动训练并即时生效。自动标签仅用于本机自校准，不构成医学或心理诊断。",
                color = PulseColors.textMuted,
                fontSize = 10.sp,
                lineHeight = 14.sp
            )
            Spacer(Modifier.height(8.dp))
            GhostButton(text = "清除自动样本与模型", onClick = { vm.clearSpecModels() })
        }

        Spacer(Modifier.height(20.dp))

        // ── 算法实时输出 ──
        SectionHeader(label = "OUTPUT · 模块输出")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            if (live == null) {
                Text("暂无输出", color = PulseColors.textMuted, fontSize = 11.sp)
            } else {
                val focusComponents = remember(live.focus) {
                    live.focus.components.map { "${it.label} ${it.score.toInt()} (权重 ${(it.weight * 100).toInt()}%)" }
                }
                val focusExtraRows = remember(live.focus) {
                    listOf(
                        "细粒度分数" to (live.focus.scoreFine?.let { String.format(Locale.US, "%.1f", it) } ?: "—"),
                        "来源" to if (live.focus.auxiliary) "行为信号估算" else "模型估算"
                    )
                }
                OutputBlock(
                    title = "专注力（模型估算）",
                    availability = live.focus.availability,
                    score = live.focus.score,
                    confidence = live.focus.confidence,
                    trend = live.focus.trend.name,
                    reason = sanitizeLegacyTerms(live.focus.reason),
                    plainMeaning = focusPlainMeaning(live.focus.score),
                    components = focusComponents,
                    extraRows = focusExtraRows
                )
                Spacer(Modifier.height(12.dp))
                Hairline()
                Spacer(Modifier.height(12.dp))
                val bf = live.behaviorFocus
                val behaviorComponents = remember(bf) {
                    bf?.components?.map { "${it.label} ${it.score.toInt()} (权重 ${(it.weight * 100).toInt()}%)" }
                        ?: emptyList()
                }
                val behaviorExtraRows = remember(bf) {
                    listOf(
                        "细粒度分数" to (bf?.scoreFine?.let { String.format(Locale.US, "%.1f", it) } ?: "—")
                    )
                }
                OutputBlock(
                    title = "专注力（行为信号估算）",
                    availability = bf?.availability ?: Availability.UNAVAILABLE,
                    score = bf?.score,
                    confidence = bf?.confidence ?: 0f,
                    trend = bf?.trend?.name ?: "STABLE",
                    reason = sanitizeLegacyTerms(bf?.reason ?: "专注力未输出"),
                    plainMeaning = focusPlainMeaning(bf?.score),
                    components = behaviorComponents,
                    extraRows = behaviorExtraRows
                )
                // 与首页、专注页一致的专注力分项：连续专注 / 有效专注 / 分心控制
                val (continuityScore, durationScore, distractionScore) = remember(bf) { focusSubScores(bf) }
                if (continuityScore != null || durationScore != null || distractionScore != null) {
                    Spacer(Modifier.height(10.dp))
                    FocusSubMetricsRow(
                        continuity = continuityScore,
                        duration = durationScore,
                        distraction = distractionScore,
                        color = PulseColors.mint
                    )
                }
                Spacer(Modifier.height(12.dp))
                Hairline()
                Spacer(Modifier.height(12.dp))
                val stressComponents = remember(live.stress) {
                    live.stress.components.map { "${it.label} ${it.score.toInt()} (权重 ${(it.weight * 100).toInt()}%)" }
                }
                val stressExtraRows = remember(live.stress) {
                    listOf(
                        "细粒度分数" to (live.stress.scoreFine?.let { String.format(Locale.US, "%.1f", it) } ?: "—")
                    )
                }
                OutputBlock(
                    title = "压力（模型估算）",
                    availability = live.stress.availability,
                    score = live.stress.score,
                    confidence = live.stress.confidence,
                    trend = live.stress.trend.name,
                    reason = sanitizeLegacyTerms(live.stress.reason),
                    plainMeaning = stressPlainMeaning(live.stress.score),
                    components = stressComponents,
                    extraRows = stressExtraRows
                )
                Spacer(Modifier.height(12.dp))
                Hairline()
                Spacer(Modifier.height(12.dp))
                OutputBlock(
                    title = "疲劳（连续学习久了才会出现）",
                    availability = live.fatigue.availability,
                    score = live.fatigue.score,
                    confidence = live.fatigue.confidence,
                    trend = live.fatigue.trend.name,
                    reason = sanitizeLegacyTerms(live.fatigue.reasons.joinToString("；")),
                    plainMeaning = fatiguePlainMeaning(live.fatigue.score),
                    components = listOf(
                        "等级 ${live.fatigue.level}",
                        "学习时长项 ${live.fatigue.timeOnTaskScore?.toInt() ?: "—"}",
                        "HRV 变化项 ${live.fatigue.hrvDeclineScore?.toInt() ?: "—"}",
                        "心率趋势项 ${live.fatigue.hrDriftScore?.toInt() ?: "—"}"
                    ),
                    extraRows = listOf(
                        "数据质量" to "${(live.fatigue.dataQuality.coerceIn(0f, 1f) * 100).toInt()}% · 样本 ${live.fatigue.sampleCount}",
                        "版本" to live.fatigue.algorithmVersion
                    )
                )
                Spacer(Modifier.height(12.dp))
                Hairline()
                Spacer(Modifier.height(12.dp))
                LabRow(
                    "行为信号",
                    if (!state.usageAccess) "未授权使用情况访问（分心/切换维度不参与）"
                    else "已授权，自习期间按前台应用采样"
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // ── 回放与实验 ──
        SectionHeader(label = "REPLAY & EXPERIMENTS · 回放与参数实验")
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            PrimaryButton(
                text = "回放最近一次自习",
                onClick = { vm.replayLastSession() },
                modifier = Modifier.weight(1f)
            )
            GhostButton(
                text = "合成测试",
                onClick = { vm.runSyntheticTest() }
            )
        }
        if (state.replaying) {
            Spacer(Modifier.height(8.dp))
            MicroLabel("正在离线重算…", color = PulseColors.amber)
        }
        state.replay?.let { ReplayCard(it, isSynthetic = false) }
        state.synthetic?.let { ReplayCard(it, isSynthetic = true) }

        Spacer(Modifier.height(16.dp))
        Text(
            text = "说明：算法实验室输出的是估算值与可信度，不是医学或心理诊断。所有「不可用 / 校准中」都表示数据条件不满足，系统不会用默认值或随机值替代。",
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            lineHeight = 15.sp
        )
    }
}

@Composable
private fun OutputBlock(
    title: String,
    availability: Availability,
    score: Int?,
    confidence: Float,
    trend: String,
    reason: String,
    components: List<String>,
    extraRows: List<Pair<String, String>> = emptyList(),
    plainMeaning: String? = null
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = PulseColors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                text = "${availabilityLabel(availability)} · ${score?.toString() ?: "—"}",
                color = when (availability) {
                    Availability.AVAILABLE -> PulseColors.mint
                    Availability.CALIBRATING -> PulseColors.amber
                    Availability.UNAVAILABLE -> PulseColors.textMuted
                },
                fontFamily = MonoFamily,
                fontSize = 12.sp
            )
        }
        Spacer(Modifier.height(6.dp))
        if (plainMeaning != null) {
            Text(
                text = "点评：$plainMeaning",
                color = PulseColors.textSecondary,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
            Spacer(Modifier.height(4.dp))
        }
        LabRow("可信度", "${(confidence.coerceIn(0f, 1f) * 100).toInt()}% · 趋势 ${trendLabel(trend)}")
        if (components.isNotEmpty()) {
            LabRow("分项(得分/权重)", components.joinToString(" · "))
        }
        extraRows.forEach { (label, value) ->
            LabRow(label, value)
        }
        Text(
            text = reason,
            color = PulseColors.textMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun ReplayCard(result: AlgorithmLabViewModel.ReplayResult, isSynthetic: Boolean) {
    Spacer(Modifier.height(12.dp))
    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = result.title,
                    color = PulseColors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (isSynthetic) {
                    Spacer(Modifier.width(6.dp))
                    StatusPill(text = "非真实数据", color = PulseColors.amber)
                }
            }
            Spacer(Modifier.width(8.dp))
            MicroLabel("${result.sampleCount} 样本 · ${result.durationMs / 1000} 秒")
        }
        Spacer(Modifier.height(4.dp))
        Text(result.message, color = PulseColors.textMuted, fontSize = 11.sp, lineHeight = 16.sp)
        result.variants.forEachIndexed { index, v ->
            key(v.windowMs, index) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(PulseColors.surfaceTint)
                    .padding(12.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "窗口 ${v.windowMs / 1000} 秒",
                            color = PulseColors.mint,
                            fontFamily = MonoFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.weight(1f))
                        MicroLabel("校准 ${(v.calibrationProgress.coerceIn(0f, 1f) * 100).toInt()}% · 样本 ${v.hrCount}")
                    }
                    Spacer(Modifier.height(6.dp))
                    LabRow(
                        "专注力（模型）",
                        "${availabilityLabel(v.focusAvailability)} · ${v.focusScore ?: "—"} · 可信度 ${(v.focusConfidence.coerceIn(0f, 1f) * 100).toInt()}%"
                    )
                    LabRow(
                        "压力（模型）",
                        "${availabilityLabel(v.stressAvailability)} · ${v.stressScore ?: "—"} · 可信度 ${(v.stressConfidence.coerceIn(0f, 1f) * 100).toInt()}%"
                    )
                    LabRow(
                        "疲劳",
                        "${availabilityLabel(v.fatigueAvailability)} · ${v.fatigueScore ?: "—"} · ${v.fatigueLevel} · 可信度 ${(v.fatigueConfidence.coerceIn(0f, 1f) * 100).toInt()}%"
                    )
                    LabRow(
                        "专注力（行为信号）",
                        "${availabilityLabel(v.behaviorFocusAvailability)} · ${v.behaviorFocusScore ?: "—"}（${v.behaviorFocusFine?.let { String.format(Locale.US, "%.1f", it) } ?: "—"}）· 可信度 ${(v.behaviorFocusConfidence.coerceIn(0f, 1f) * 100).toInt()}%"
                    )
                    LabRow(
                        "疲劳分项",
                        "任务 ${v.timeOnTaskScore?.toInt() ?: "—"} · HRV ${v.hrvDeclineScore?.toInt() ?: "—"} · 心率 ${v.hrDriftScore?.toInt() ?: "—"}"
                    )
                    LabRow(
                        "RMSSD / 信号",
                        "${v.rmssd?.let { String.format(Locale.US, "%.1f", it) + " ms" } ?: "—"} / ${(v.dataQuality.coerceIn(0f, 1f) * 100).toInt()}%"
                    )
                    LabRow(
                        "v6 相对生理唤醒",
                        if (v.activationAvailability == Availability.AVAILABLE) {
                            "${String.format(Locale.US, "%.0f", v.activationIndex ?: 0f)}（平滑 ${String.format(Locale.US, "%.0f", v.activationSmoothed ?: 0f)}）· 不是压力/专注"
                        } else {
                            "不可用（${sanitizeLegacyTerms(v.activationReason).ifEmpty { "需要个人基线与 60 秒有效搏间期" }}）"
                        }
                    )
                    LabRow(
                        "v6 质量门控 HRV",
                        if (v.specShortValid) {
                            "HR ${String.format(Locale.US, "%.1f", v.specHr ?: 0f)} · RMSSD ${String.format(Locale.US, "%.1f", v.specRmssd ?: 0f)} · SDNN ${String.format(Locale.US, "%.1f", v.specSdnn ?: 0f)} · pNN50 ${(v.specPnn50 ?: 0f).toInt()}% · SD1/SD2 ${String.format(Locale.US, "%.1f", v.specSd1 ?: 0f)}/${String.format(Locale.US, "%.1f", v.specSd2 ?: 0f)}"
                        } else {
                            "不可用（${sanitizeLegacyTerms(v.specShortReason).ifEmpty { "有效心搏不足" }}）"
                        }
                    )
                    LabRow(
                        "v6 频域 LF/HF",
                        if (v.lfPower != null && v.hfPower != null) {
                            "${String.format(Locale.US, "%.0f", v.lfPower)} / ${String.format(Locale.US, "%.0f", v.hfPower)} ms² · LF/HF ${v.lfHfRatio?.let { String.format(Locale.US, "%.2f", it) } ?: "—"}"
                        } else "不可用（需要约 5 分钟有效搏间期）"
                    )
                    v.signalQualityDetail?.let { sq ->
                        LabRow(
                            "信号评估",
                            "${if (sq.isReliable) "可靠" else "不可靠"} · 缺失 ${sq.missingCount} · 异常RR ${(sq.abnormalRrRatio.coerceIn(0f, 1f) * 100).toInt()}% · 连续 ${(sq.continuityScore.coerceIn(0f, 1f) * 100).toInt()}%"
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = sanitizeLegacyTerms(
                            when {
                                v.focusAvailability == Availability.AVAILABLE -> v.focusReason
                                v.behaviorFocusAvailability == Availability.AVAILABLE -> v.behaviorFocusReason
                                v.fatigueAvailability == Availability.AVAILABLE -> v.fatigueReason
                                else -> v.stressReason
                            }
                        ),
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun PlainHint(text: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text("· ", color = PulseColors.mint, fontSize = 11.sp, lineHeight = 16.sp)
        Text(
            text = text,
            color = PulseColors.textSecondary,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun focusPlainMeaning(score: Int?): String = when {
    score == null -> "还没有算出分数。"
    score >= 75 -> "当前很专心，继续保持。"
    score >= 50 -> "当前专注程度中等。"
    else -> "当前容易分心，可以试试收起手机。"
}

private fun stressPlainMeaning(score: Int?): String = when {
    score == null -> "还没有算出分数。"
    score < 18 -> "很低：身体很放松。"
    score < 31 -> "偏低：身体基本放松。"
    score < 45 -> "适中：有一点紧绷，属于正常范围。"
    score < 60 -> "偏高：身体开始紧张，可以歇一会儿。"
    else -> "高：身体明显紧绷，建议休息放松。"
}

private fun fatiguePlainMeaning(score: Int?): String = when {
    score == null -> "还没有算出分数。"
    score < 35 -> "不累：状态还不错。"
    score < 65 -> "中等：开始有些累了。"
    else -> "偏高：建议休息一下。"
}

private fun availabilityLabel(availability: Availability): String = when (availability) {
    Availability.AVAILABLE -> "可用"
    Availability.CALIBRATING -> "校准中"
    Availability.UNAVAILABLE -> "不可用"
}

private fun trendLabel(trend: String): String = when (trend) {
    "RISING" -> "上升"
    "FALLING" -> "下降"
    "STABLE" -> "平稳"
    else -> trend
}

@Composable
private fun LabRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(label, color = PulseColors.textMuted, fontSize = 11.sp, modifier = Modifier.width(112.dp))
        Text(
            text = value,
            color = PulseColors.textPrimary,
            fontFamily = MonoFamily,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            modifier = Modifier.weight(1f)
        )
    }
}
