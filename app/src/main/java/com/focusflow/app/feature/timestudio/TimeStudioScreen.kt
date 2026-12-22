package com.focusflow.app.feature.timestudio

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.focusflow.app.algorithms.Availability
import com.focusflow.app.algorithms.FocusEstimator
import com.focusflow.app.algorithms.MetricComponent
import com.focusflow.app.algorithms.MetricTrend
import com.focusflow.app.algorithms.StressEstimator
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.data.db.ImportantDateEntity
import com.focusflow.app.data.db.TimerRecordEntity
import com.focusflow.app.data.prefs.CountdownSoundType
import com.focusflow.app.design.components.EmptyState
import com.focusflow.app.design.components.FocusSubMetricsRow
import com.focusflow.app.design.components.GhostButton
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.IconAction
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PageHeader
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PanelCornerCompact
import com.focusflow.app.design.components.PrimaryButton
import com.focusflow.app.design.components.SectionHeader
import com.focusflow.app.design.components.SignalScale
import com.focusflow.app.design.components.StatusPill
import com.focusflow.app.design.components.ThinProgress
import com.focusflow.app.design.components.UnderlineTabs
import com.focusflow.app.design.components.focusSubScores
import com.focusflow.app.design.components.sanitizeLegacyTerms
import com.focusflow.app.design.theme.MonoFamily
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily
import com.focusflow.app.timer.CountdownMath
import com.focusflow.app.timer.CountdownTimer
import com.focusflow.app.timer.PomodoroConfig
import com.focusflow.app.timer.PomodoroPhase
import com.focusflow.app.timer.PomodoroState
import com.focusflow.app.timer.StopwatchEngine
import com.focusflow.app.timer.StudySessionManager
import com.focusflow.app.timer.StudyState
import com.focusflow.app.timer.currentClock
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val TimeStudioTabs = listOf("正向计时", "倒计时", "番茄钟", "重要日期")
private val RecordTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

@Composable
fun TimeStudioScreen(vm: TimeStudioViewModel, navController: NavController) {
    var tab by rememberSaveable { mutableStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 10.dp, bottom = com.focusflow.app.design.components.MainScreenBottomSpace + 20.dp)
    ) {
        val onOpenAlerts: () -> Unit = remember(navController) { { navController.navigate("alerts") } }
        val onOpenPhysiology: () -> Unit = remember(navController) { { navController.navigate("physiology") } }
        PageHeader(
            eyebrow = "FOCUS · TIME STUDIO",
            title = "专注",
            subtitle = "专注状态 · 正向计时 · 倒计时 · 番茄钟 · 重要日期"
        )
        Spacer(Modifier.height(14.dp))
        FocusStatusStrip(vm = vm, onOpenAlerts = onOpenAlerts, onOpenPhysiology = onOpenPhysiology)
        Spacer(Modifier.height(16.dp))
        // 明确标注：下方四个小工具只是辅助工具，不计入专注时长
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel("TOOLS · 时间管理工具", color = PulseColors.amber, fontSize = 9)
            Spacer(Modifier.width(8.dp))
            MicroLabel("仅作辅助，不计入专注时长", color = PulseColors.textMuted, fontSize = 9)
        }
        Spacer(Modifier.height(8.dp))
        UnderlineTabs(
            options = TimeStudioTabs,
            selectedIndex = tab,
            onSelected = { tab = it }
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "正向计时、倒计时、番茄钟、重要日期仅是时间管理工具，记录保存在各自历史中，不计入今日累计专注时长与专注力。",
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            lineHeight = 15.sp
        )
        Spacer(Modifier.height(16.dp))
        when (tab) {
            0 -> StopwatchTab(vm)
            1 -> CountdownTab(vm)
            2 -> PomodoroTab(vm)
            else -> DatesTab(vm)
        }
    }
}

@Composable
private fun FocusStatusStrip(
    vm: TimeStudioViewModel,
    onOpenAlerts: () -> Unit,
    onOpenPhysiology: () -> Unit
) {
    val ui by vm.studyUi.collectAsStateWithLifecycle()
    val studyState by vm.studyState.collectAsStateWithLifecycle()
    val live by vm.liveMetrics.collectAsStateWithLifecycle()
    val active = studyState.status != StudySessionManager.StudyStatus.IDLE
    // 专注力：优先展示已校准模型分，未加载模型时展示行为信号专注力
    val focus = live?.let { snap -> snap.focus.takeIf { it.score != null } ?: snap.behaviorFocus }
    val behaviorFocus = live?.behaviorFocus
    val focusReady = active && focus?.availability == Availability.AVAILABLE && focus.score != null
    val focusLevel = focus?.score?.let { FocusEstimator.levelOf(it) } ?: ""
    val focusColor = when (focusLevel) {
        "高" -> PulseColors.mint
        "中" -> PulseColors.amber
        "低" -> PulseColors.coral
        else -> PulseColors.textMuted
    }
    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusPill(
                text = ui.label,
                color = when (ui.state) {
                    StudyState.MONITORING -> PulseColors.mint
                    StudyState.CALIBRATING, StudyState.CONNECTED_NO_DATA, StudyState.PAUSED -> PulseColors.amber
                    StudyState.DATA_INTERRUPTED, StudyState.ERROR -> PulseColors.coral
                    else -> PulseColors.textMuted
                }
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                LiveSessionElapsedText(studyState = studyState, active = active)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        focusReady -> "专注力 ${focus?.score} · 可信度 ${((focus?.confidence ?: 0f).coerceIn(0f, 1f) * 100).toInt()}%"
                        ui.state == StudyState.CALIBRATING ->
                            "生理校准中 ${(ui.calibrationProgress.coerceIn(0f, 1f) * 100).toInt()}%（不影响专注力）"
                        ui.state == StudyState.MONITORING -> "专注满 1 分钟后生成专注力"
                        active -> "正在记录本次专注"
                        else -> "在首页开始专注后，这里实时显示专注力"
                    },
                    color = PulseColors.textMuted,
                    fontSize = 11.sp
                )
            }
            GhostButton(text = "提醒", onClick = onOpenAlerts)
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenPhysiology
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MicroLabel(
                "心理检测 · 生理状态（心率 / HRV / 压力）",
                color = PulseColors.textSecondary,
                fontSize = 9,
                modifier = Modifier.weight(1f)
            )
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = "查看心理检测",
                tint = PulseColors.mint,
                modifier = Modifier.size(16.dp)
            )
        }
        // ── 专注力实时展示：与首页同源（同一 StudySessionManager），会话进行中即联动 ──
        if (active) {
            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(12.dp))
            if (focusReady && focus != null) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        MicroLabel(
                            "FOCUS · 专注力",
                            color = PulseColors.textSecondary,
                            fontSize = 9
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = "${focus.score ?: 0}",
                                color = focusColor,
                                fontFamily = SoraFamily,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-1).sp
                            )
                            Spacer(Modifier.width(4.dp))
                            MicroLabel("/ 100", color = PulseColors.textMuted, fontSize = 9, modifier = Modifier.padding(bottom = 6.dp))
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(text = "等级 $focusLevel", color = focusColor)
                            Spacer(Modifier.width(8.dp))
                            MicroLabel(
                                text = when (focus.trend) {
                                    MetricTrend.RISING -> "趋势 ↑ 上升"
                                    MetricTrend.FALLING -> "趋势 ↓ 下降"
                                    else -> "趋势 → 平稳"
                                },
                                color = PulseColors.textSecondary,
                                fontSize = 9
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        SignalScale(
                            score = focus.score,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(26.dp),
                            color = focusColor
                        )
                    }
                }
                // ── 专注力分项：连续专注 / 有效专注 / 分心控制（与首页、算法实验室一致） ──
                val (continuityScore, durationScore, distractionScore) = remember(behaviorFocus) {
                    focusSubScores(behaviorFocus)
                }
                if (continuityScore != null || durationScore != null || distractionScore != null) {
                    Spacer(Modifier.height(10.dp))
                    Hairline()
                    Spacer(Modifier.height(10.dp))
                    MicroLabel("FOCUS BREAKDOWN · 专注力分项", color = PulseColors.textSecondary, fontSize = 9)
                    Spacer(Modifier.height(8.dp))
                    FocusSubMetricsRow(
                        continuity = continuityScore,
                        duration = durationScore,
                        distraction = distractionScore,
                        color = focusColor
                    )
                }
                // ── 专注力分析明细：各证据维度得分与权重 + 算法说明 ──
                if (focus.components.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Hairline()
                    Spacer(Modifier.height(10.dp))
                    MicroLabel("FOCUS ANALYSIS · 专注力分析", color = PulseColors.textSecondary, fontSize = 9)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "把下面几项证据合起来打分，权重越大影响越大；满分 100，越高越专心。",
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    focus.components.forEachIndexed { index, component ->
                        key(index, component.label) {
                            if (index > 0) Spacer(Modifier.height(7.dp))
                            FocusComponentRow(component = component, accent = focusColor)
                        }
                    }
                }
                if (focus.reason.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = sanitizeLegacyTerms(focus.reason),
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        MicroLabel("FOCUS · 专注力", color = PulseColors.textSecondary, fontSize = 9)
                        Spacer(Modifier.height(6.dp))
                        FocusDetectingText()
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = focus?.reason?.takeIf { it.isNotBlank() }?.let(::sanitizeLegacyTerms)
                            ?: "专注力将在专注满 1 分钟后生成",
                        color = PulseColors.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            // ── 生理状态与压力摘要：有真实心率/压力数据时显示 ──
            val physio = live?.physiology
            val hr = physio?.avgHr
            val stress = live?.stress
            val stressReady = stress?.availability == Availability.AVAILABLE && stress.score != null
            if (hr != null || stressReady) {
                Spacer(Modifier.height(12.dp))
                Hairline()
                Spacer(Modifier.height(10.dp))
            }
            if (hr != null) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    MicroLabel("PHYSIOLOGY · 生理状态", color = PulseColors.textSecondary, fontSize = 9)
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "${hr.toInt()} BPM",
                        color = PulseColors.coral,
                        fontFamily = MonoFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    val rmssd = physio?.rmssd
                    if (rmssd != null) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "心率变异性 ${rmssd.toInt()} ms",
                            color = PulseColors.textSecondary,
                            fontFamily = MonoFamily,
                            fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                MicroLabel(
                    text = physio?.restingHr?.let { "静息基线 ${it.toInt()} BPM" } ?: "静息基线未建立",
                    color = PulseColors.textMuted,
                    fontSize = 9
                )
            }
            if (stressReady && stress != null) {
                if (hr != null) Spacer(Modifier.height(10.dp))
                val stressScore = stress.score ?: 0
                val stressFine = StressEstimator.fineLevelOf(stressScore)
                val stressColor = when {
                    stressScore >= 60 -> PulseColors.coral
                    stressScore >= 45 -> PulseColors.amber
                    else -> PulseColors.mint
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    MicroLabel("STRESS · 压力（$stressFine）", color = PulseColors.textSecondary, fontSize = 9)
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "$stressScore / 100",
                        color = stressColor,
                        fontFamily = MonoFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.width(10.dp))
                    MicroLabel(
                        text = "可信度 ${(stress.confidence.coerceIn(0f, 1f) * 100).toInt()}%",
                        color = PulseColors.textMuted,
                        fontSize = 9
                    )
                }
                Spacer(Modifier.height(6.dp))
                ThinProgress(
                    progress = (stressScore / 100f).coerceIn(0f, 1f),
                    modifier = Modifier.fillMaxWidth(),
                    color = stressColor,
                    height = 4.dp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "分数越高代表身体越紧绷（由心率和心率变异性估算，不代表情绪好坏）。",
                    color = PulseColors.textMuted,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
                if (stress.components.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    stress.components.forEachIndexed { index, component ->
                        key(index, component.label) {
                            if (index > 0) Spacer(Modifier.height(6.dp))
                            FocusComponentRow(component = component, accent = stressColor)
                        }
                    }
                }
                if (stress.reason.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = sanitizeLegacyTerms(stress.reason),
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** 独立秒级刷新：仅本文字随专注进行每秒重组，状态条其余内容不随之重组 */
@Composable
private fun LiveSessionElapsedText(
    studyState: StudySessionManager.StudySessionState,
    active: Boolean
) {
    val running = studyState.status == StudySessionManager.StudyStatus.RUNNING
    val now by produceState(System.currentTimeMillis(), running) {
        value = System.currentTimeMillis()
        while (running) {
            delay(1000)
            value = System.currentTimeMillis()
        }
    }
    Text(
        text = if (active) "本次专注 ${TimeUtils.formatStopwatch(studyState.elapsedMs(now))}" else "当前未开始专注",
        color = PulseColors.textPrimary,
        fontFamily = MonoFamily,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium
    )
}

/** 专注力检测中的动态占位（绘制阶段动画，不触发重组） */
@Composable
private fun FocusDetectingText() {
    val transition = rememberInfiniteTransition(label = "focusDetecting")
    val pulse = transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "focusDetectingPulse"
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .graphicsLayer { alpha = pulse.value }
                .background(PulseColors.mint, CircleShape)
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = "专注力正在检测中…",
            color = PulseColors.textSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

/** 技术分项名 → 大白话解释（只做界面展示，不改变算法口径） */
private fun plainComponentHint(label: String): String? = when (label) {
    "生理证据(HRV)" -> "心率变异性：越大通常表示身体越放松"
    "行为证据(应用使用)" -> "自习时有没有切出去刷手机"
    "任务证据(学习连续性)" -> "连续学了多久、中途有没有被打断"
    "分心控制" -> "有没有切出去刷手机或频繁切应用"
    "任务连续性" -> "专注过程是否连贯、不被打断"
    "有效专注时长" -> "真正专注的累计时间"
    "目标推进" -> "本次学习目标完成了多少"
    "心率偏移" -> "心率比平时静息高了多少"
    "HRV 抑制" -> "心率变异性比平时下降了多少"
    "SDNN 抑制" -> "心跳节奏的波动是否变乱"
    "波动稳定" -> "心率是否平稳、忽高忽低少"
    else -> null
}

/** 分析分项行：名称 + 权重 + 得分 + 进度条 */
@Composable
private fun FocusComponentRow(component: MetricComponent, accent: Color) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = component.label,
                    color = PulseColors.textSecondary,
                    fontSize = 11.sp
                )
                plainComponentHint(component.label)?.let { hint ->
                    Text(
                        text = hint,
                        color = PulseColors.textMuted,
                        fontSize = 9.sp,
                        lineHeight = 12.sp
                    )
                }
            }
            MicroLabel(
                text = "权重 ${(component.weight * 100).toInt()}%",
                color = PulseColors.textMuted,
                fontSize = 9
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = component.score.toInt().toString(),
                color = accent,
                fontFamily = MonoFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
        Spacer(Modifier.height(3.dp))
        ThinProgress(
            progress = (component.score / 100f).coerceIn(0f, 1f),
            modifier = Modifier.fillMaxWidth(),
            color = accent,
            height = 3.dp
        )
    }
}

@Composable
private fun PomodoroTab(vm: TimeStudioViewModel) {
    val state by vm.pomodoro.collectAsStateWithLifecycle()
    val records by vm.timerRecords.collectAsStateWithLifecycle()
    var showConfig by remember { mutableStateOf(false) }
    val accent = when (state.phase) {
        PomodoroPhase.FOCUS -> PulseColors.mint
        PomodoroPhase.SHORT_BREAK -> PulseColors.amber
        PomodoroPhase.LONG_BREAK -> PulseColors.coral
    }

    // 倒计时数字与进度条独立刷新，历史记录列表不随每 250ms 的时钟跳动而重组
    PomodoroTimerCard(
        state = state,
        accent = accent,
        onStart = { vm.pomodoroStart() },
        onPause = { vm.pomodoroPause() },
        onSkip = { vm.pomodoroSkip() },
        onReset = { vm.pomodoroReset() },
        onOpenConfig = { showConfig = true }
    )

    Spacer(Modifier.height(20.dp))
    val pomodoroRecords = remember(records) { records.filter { it.type == "pomodoro" } }
    SectionHeader(
        label = "HISTORY · 番茄钟记录",
        trailing = { MicroLabel("${pomodoroRecords.size} 条", color = PulseColors.textMuted) }
    )
    Spacer(Modifier.height(10.dp))
    if (pomodoroRecords.isEmpty()) {
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 8.dp) {
            EmptyState(title = "还没有番茄钟记录", hint = "每个阶段结束会自动保存记录并提醒；番茄钟记录不计入今日累计专注时长", icon = Icons.Rounded.Timer)
        }
    } else {
        Hairline()
        pomodoroRecords.forEach { record ->
            key(record.id) {
                RecordRow(record = record, onDelete = { vm.deleteTimerRecord(record.id) })
                Hairline()
            }
        }
    }

    if (showConfig) {
        PomodoroConfigDialog(
            initial = state.config,
            onDismiss = { showConfig = false },
            onConfirm = {
                vm.pomodoroUpdateConfig(it)
                showConfig = false
            }
        )
    }
}

/** 番茄钟主卡：时钟只在卡片内部每 250ms 刷新，不带动页面其他区域重组 */
@Composable
private fun PomodoroTimerCard(
    state: PomodoroState,
    accent: Color,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onSkip: () -> Unit,
    onReset: () -> Unit,
    onOpenConfig: () -> Unit
) {
    val now by produceState(System.currentTimeMillis(), state.running, state.phase) {
        value = System.currentTimeMillis()
        while (state.running) {
            delay(250)
            value = System.currentTimeMillis()
        }
    }
    val remaining = state.remainingMs(now)
    val progress = state.progress(now)
    val hasElapsed = state.running || state.accumulatedMs > 0L

    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel("POMODORO · 番茄钟", color = accent.copy(alpha = 0.9f))
            Spacer(Modifier.weight(1f))
            StatusPill(
                text = state.phase.label,
                color = accent
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = TimeUtils.formatStopwatch(remaining),
            color = PulseColors.textPrimary,
            fontFamily = MonoFamily,
            fontSize = 54.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 2.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "第 ${state.cycle + 1} / ${state.config.cyclesBeforeLongBreak} 个循环 · " +
                "专注 ${state.config.focusMin} 分钟 / 短休 ${state.config.shortBreakMin} 分钟 / 长休 ${state.config.longBreakMin} 分钟",
            color = PulseColors.textMuted,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(18.dp))
        ThinProgress(progress = progress, modifier = Modifier.fillMaxWidth(), color = accent)
        Spacer(Modifier.height(18.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (state.running) {
                PrimaryButton(
                    text = "暂停",
                    icon = Icons.Rounded.Pause,
                    onClick = onPause,
                    modifier = Modifier.weight(1f)
                )
            } else {
                PrimaryButton(
                    text = if (hasElapsed) "继续" else "开始专注",
                    icon = Icons.Rounded.PlayArrow,
                    onClick = onStart,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.width(8.dp))
            GhostButton(
                text = if (state.phase == PomodoroPhase.FOCUS) "跳过" else "跳过休息",
                onClick = onSkip
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            GhostButton(text = "设置时长", onClick = onOpenConfig)
            Spacer(Modifier.width(8.dp))
            GhostButton(text = "重置", icon = Icons.Rounded.Stop, onClick = onReset)
        }
    }
}

@Composable
private fun PomodoroConfigDialog(
    initial: PomodoroConfig,
    onDismiss: () -> Unit,
    onConfirm: (PomodoroConfig) -> Unit
) {
    var focus by remember { mutableStateOf(initial.focusMin.toString()) }
    var shortBreak by remember { mutableStateOf(initial.shortBreakMin.toString()) }
    var longBreak by remember { mutableStateOf(initial.longBreakMin.toString()) }
    var cycles by remember { mutableStateOf(initial.cyclesBeforeLongBreak.toString()) }
    var autoAdvance by remember { mutableStateOf(initial.autoAdvance) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PulseColors.inkElevated,
        title = { Text("番茄钟设置", color = PulseColors.textPrimary, fontSize = 17.sp) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogTextField(
                        value = focus,
                        onValueChange = { v -> focus = v.filter { it.isDigit() }.take(3) },
                        placeholder = "专注(分)",
                        modifier = Modifier.weight(1f),
                        numeric = true
                    )
                    DialogTextField(
                        value = shortBreak,
                        onValueChange = { v -> shortBreak = v.filter { it.isDigit() }.take(2) },
                        placeholder = "短休(分)",
                        modifier = Modifier.weight(1f),
                        numeric = true
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogTextField(
                        value = longBreak,
                        onValueChange = { v -> longBreak = v.filter { it.isDigit() }.take(3) },
                        placeholder = "长休(分)",
                        modifier = Modifier.weight(1f),
                        numeric = true
                    )
                    DialogTextField(
                        value = cycles,
                        onValueChange = { v -> cycles = v.filter { it.isDigit() }.take(2) },
                        placeholder = "循环次数",
                        modifier = Modifier.weight(1f),
                        numeric = true
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "专注 1–180 分钟 · 短休 1–60 分钟 · 长休 1–120 分钟 · 循环 1–12 次",
                    color = PulseColors.textMuted,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { autoAdvance = !autoAdvance }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "阶段结束后自动进入下一阶段",
                        color = PulseColors.textPrimary,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (autoAdvance) "开" else "关",
                        color = if (autoAdvance) PulseColors.mint else PulseColors.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(
                    PomodoroConfig(
                        focusMin = focus.toIntOrNull() ?: initial.focusMin,
                        shortBreakMin = shortBreak.toIntOrNull() ?: initial.shortBreakMin,
                        longBreakMin = longBreak.toIntOrNull() ?: initial.longBreakMin,
                        cyclesBeforeLongBreak = cycles.toIntOrNull() ?: initial.cyclesBeforeLongBreak,
                        autoAdvance = autoAdvance
                    )
                )
            }) { Text("保存", color = PulseColors.mint) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = PulseColors.textSecondary) }
        }
    )
}

@Composable
private fun StopwatchTab(vm: TimeStudioViewModel) {
    val state by vm.stopwatch.collectAsStateWithLifecycle()
    val records by vm.timerRecords.collectAsStateWithLifecycle()
    val hasElapsed = state.running || state.accumulatedMs > 0L

    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel("STOPWATCH · 正向计时", color = PulseColors.mint.copy(alpha = 0.9f))
            Spacer(Modifier.weight(1f))
            if (state.running) MicroLabel("运行中", color = PulseColors.mint)
        }
        Spacer(Modifier.height(22.dp))
        StopwatchClockText(state = state)
        Spacer(Modifier.height(22.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (state.running) {
                PrimaryButton(
                    text = "暂停",
                    icon = Icons.Rounded.Pause,
                    onClick = { vm.stopwatchPause() },
                    modifier = Modifier.weight(1f)
                )
            } else {
                PrimaryButton(
                    text = if (hasElapsed) "继续" else "开始",
                    icon = Icons.Rounded.PlayArrow,
                    onClick = { vm.stopwatchStart() },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.width(10.dp))
            GhostButton(
                text = "结束并保存",
                icon = Icons.Rounded.Stop,
                onClick = { vm.stopwatchFinish() }
            )
        }
        if (hasElapsed) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "「结束并保存」会把本次计时写入下方计时历史，不计入今日累计专注时长与专注力",
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    Spacer(Modifier.height(26.dp))
    val stopwatchRecords = remember(records) { records.filter { it.type == "stopwatch" } }
    SectionHeader(
        label = "HISTORY · 计时历史",
        trailing = { MicroLabel("${stopwatchRecords.size} 条", color = PulseColors.textMuted) }
    )
    Spacer(Modifier.height(10.dp))
    if (stopwatchRecords.isEmpty()) {
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 8.dp) {
            EmptyState(
                title = "还没有正向计时记录",
                hint = "正向计时仅保存在这里，不计入今日累计专注时长与专注力",
                icon = Icons.Rounded.Timer
            )
        }
    } else {
        Hairline()
        stopwatchRecords.forEach { record ->
            key(record.id) {
                RecordRow(record = record, onDelete = { vm.deleteTimerRecord(record.id) })
                Hairline()
            }
        }
    }
}

/** 正向计时数字：仅本文字随计时刷新（200ms），按钮、说明与历史列表不随之重组 */
@Composable
private fun StopwatchClockText(state: StopwatchEngine.State) {
    val running = state.running
    val now by produceState(System.currentTimeMillis(), running) {
        value = System.currentTimeMillis()
        while (running) {
            delay(200)
            value = System.currentTimeMillis()
        }
    }
    Text(
        text = TimeUtils.formatStopwatch(state.elapsedMs(now)),
        color = PulseColors.textPrimary,
        fontFamily = MonoFamily,
        fontSize = 52.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 2.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun CountdownTab(vm: TimeStudioViewModel) {
    val timers by vm.countdownTimers.collectAsStateWithLifecycle()
    val records by vm.timerRecords.collectAsStateWithLifecycle()
    val alertSettings by vm.alertSettings.collectAsStateWithLifecycle()
    val alarmRinging by vm.alarmRinging.collectAsStateWithLifecycle()
    val exactAlarmAllowed by vm.exactAlarmAllowed.collectAsStateWithLifecycle()
    var showAdd by remember { mutableStateOf(false) }
    var showSoundDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshExactAlarmStatus() }
    val soundEffective = alertSettings.countdownSoundEffective

    if (alarmRinging) {
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "倒计时结束 · 提示音响铃中",
                        color = PulseColors.coral,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "点击「停止响铃」或任意倒计时卡片可停止，回到应用也会自动停止",
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                GhostButton(text = "停止响铃", tint = PulseColors.coral, onClick = { vm.stopAlarm() })
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    // 精确闹钟授权提示（Android 12+ 未授权时后台/锁屏提醒可能延迟）
    if (!exactAlarmAllowed) {
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "未授予「精确闹钟」权限",
                        color = PulseColors.amber,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "锁屏、后台或进程被回收时，倒计时提醒可能延迟几分钟；授权后可在结束时刻准时提醒。",
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                GhostButton(text = "去授权", tint = PulseColors.amber, onClick = {
                    vm.openExactAlarmSettings(context)
                })
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    // 倒计时结束提示音与振动设置
    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 14.dp) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { vm.setCountdownSoundEnabled(!soundEffective) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "倒计时结束提示音",
                        color = PulseColors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = if (soundEffective) {
                            "使用${alertSettings.countdownSoundType.label}循环响铃约 30 秒，可随时停止"
                        } else {
                            "已静音：倒计时结束仅通知与振动（如已开启）"
                        },
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                AlarmSwitch(checked = soundEffective)
            }
            Spacer(Modifier.height(10.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { showSoundDialog = true }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "结束提示音类型",
                        color = PulseColors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "当前：${alertSettings.countdownSoundType.label} · 遵循系统对应音量",
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "选择",
                    color = PulseColors.mint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(10.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { vm.setCountdownVibrate(!alertSettings.countdownVibrate) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "倒计时结束振动",
                        color = PulseColors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = if (alertSettings.countdownVibrate) "结束时振动提醒" else "已关闭振动",
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                AlarmSwitch(checked = alertSettings.countdownVibrate)
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MicroLabel(
            text = if (timers.isEmpty()) "没有运行中的倒计时" else "运行中 ${timers.size} 个",
            color = PulseColors.textSecondary
        )
        Spacer(Modifier.weight(1f))
        GhostButton(text = "新建倒计时", icon = Icons.Rounded.Add, onClick = { showAdd = true })
    }
    Spacer(Modifier.height(12.dp))

    if (timers.isEmpty()) {
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 8.dp) {
            EmptyState(
                title = "可以同时运行多个倒计时",
                hint = "结束后会按所选提示音提醒、发送通知并记入历史",
                icon = Icons.Rounded.Timer
            )
        }
    } else {
        val stopAlarmOnCardClick: (() -> Unit)? = if (alarmRinging) {
            { vm.stopAlarm() }
        } else {
            null
        }
        timers.forEach { timer ->
            key(timer.id) {
                CountdownCard(
                    timer = timer,
                    onPause = { vm.pauseCountdown(timer.id) },
                    onResume = { vm.resumeCountdown(timer.id) },
                    onCancel = { vm.cancelCountdown(timer.id) },
                    onClick = stopAlarmOnCardClick
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    Spacer(Modifier.height(20.dp))
    val countdownRecords = remember(records) { records.filter { it.type == "countdown" } }
    SectionHeader(
        label = "HISTORY · 倒计时历史",
        trailing = { MicroLabel("${countdownRecords.size} 条", color = PulseColors.textMuted) }
    )
    Spacer(Modifier.height(10.dp))
    if (countdownRecords.isEmpty()) {
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 8.dp) {
            EmptyState(title = "还没有倒计时记录", hint = "倒计时结束或取消后会保存在这里")
        }
    } else {
        Hairline()
        countdownRecords.forEach { record ->
            key(record.id) {
                RecordRow(record = record, onDelete = { vm.deleteTimerRecord(record.id) })
                Hairline()
            }
        }
    }

    if (showAdd) {
        AddCountdownDialog(
            onDismiss = { showAdd = false },
            onConfirm = { label, h, m, s ->
                vm.addCountdown(label, h, m, s)
                showAdd = false
            }
        )
    }

    if (showSoundDialog) {
        CountdownSoundDialog(
            current = alertSettings.countdownSoundType,
            onDismiss = { showSoundDialog = false },
            onSelect = { type ->
                vm.setCountdownSoundType(type)
                showSoundDialog = false
            }
        )
    }
}

@Composable
private fun CountdownSoundDialog(
    current: CountdownSoundType,
    onDismiss: () -> Unit,
    onSelect: (CountdownSoundType) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PulseColors.inkElevated,
        title = { Text("倒计时结束提示音", color = PulseColors.textPrimary, fontSize = 17.sp) },
        text = {
            Column {
                CountdownSoundType.entries.forEach { type ->
                    val selected = current == type
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(type) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSelect(type) },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = PulseColors.mint,
                                unselectedColor = PulseColors.textMuted
                            )
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = type.label,
                                color = if (selected) PulseColors.mint else PulseColors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = soundTypeHint(type),
                                color = PulseColors.textMuted,
                                fontSize = 10.sp,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = PulseColors.textSecondary) }
        }
    )
}

private fun soundTypeHint(type: CountdownSoundType): String = when (type) {
    CountdownSoundType.ALARM -> "使用系统闹钟铃声循环响铃约 30 秒，遵循闹钟音量"
    CountdownSoundType.NOTIFICATION -> "使用系统通知铃声循环响铃约 30 秒，遵循通知音量"
    CountdownSoundType.RINGTONE -> "使用系统来电铃声循环响铃约 30 秒，遵循铃声音量"
    CountdownSoundType.SILENT -> "不播放声音，仅通知与振动（如已开启）"
}

@Composable
private fun AlarmSwitch(checked: Boolean) {
    Box(
        modifier = Modifier
            .width(44.dp)
            .height(26.dp)
            .clip(CircleShape)
            .background(if (checked) PulseColors.mint.copy(alpha = 0.22f) else PulseColors.surfaceTint)
            .border(
                1.dp,
                if (checked) PulseColors.mint.copy(alpha = 0.55f) else PulseColors.hairlineStrong,
                CircleShape
            )
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(if (checked) PulseColors.mint else PulseColors.textMuted)
        )
    }
}

@Composable
private fun CountdownCard(
    timer: CountdownTimer,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onClick: (() -> Unit)? = null
) {
    // 每个倒计时卡片自行按需刷新（仅运行时 250ms），暂停的卡片零轮询、零重组
    val running = timer.running
    val clock by produceState(currentClock(), running) {
        value = currentClock()
        while (running) {
            delay(250)
            value = currentClock()
        }
    }
    val remaining = timer.remainingAt(clock.wallMs, clock.elapsedRealtimeMs)
    val progress = timer.progressAt(clock.wallMs, clock.elapsedRealtimeMs)
    val accent = if (timer.running) PulseColors.mint else PulseColors.amber
    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = timer.label,
                    color = PulseColors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                MicroLabel("目标 ${TimeUtils.formatDurationHuman(timer.targetMs)} · ${if (timer.running) "运行中" else "已暂停"}")
            }
            Text(
                text = TimeUtils.formatStopwatch(remaining),
                color = accent,
                fontFamily = MonoFamily,
                fontSize = 26.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.sp
            )
        }
        Spacer(Modifier.height(14.dp))
        ThinProgress(progress = progress, modifier = Modifier.fillMaxWidth(), color = accent)
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (timer.running) {
                GhostButton(text = "暂停", icon = Icons.Rounded.Pause, onClick = onPause)
            } else {
                GhostButton(text = "继续", icon = Icons.Rounded.PlayArrow, onClick = onResume)
            }
            Spacer(Modifier.width(8.dp))
            IconAction(
                icon = Icons.Rounded.DeleteOutline,
                description = "取消倒计时",
                tint = PulseColors.coral,
                onClick = onCancel
            )
        }
    }
}

@Composable
private fun RecordRow(record: TimerRecordEntity, onDelete: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = record.label,
                color = PulseColors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            MicroLabel(
                text = buildString {
                    append(TimeUtils.toLocalDateTime(record.startedAt).format(RecordTimeFormatter))
                    if (record.type == "countdown") {
                        append(" · ")
                        append(if (record.completed) "已完成" else "已取消")
                    }
                }
            )
        }
        Text(
            text = TimeUtils.formatDurationHuman(record.elapsedMs),
            color = PulseColors.textSecondary,
            fontFamily = SoraFamily,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.width(4.dp))
        IconAction(
            icon = Icons.Rounded.DeleteOutline,
            description = "删除记录",
            onClick = onDelete
        )
    }
}

@Composable
private fun AddCountdownDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, Int, Int, Int) -> Unit
) {
    var label by remember { mutableStateOf("") }
    var hours by remember { mutableStateOf("0") }
    var minutes by remember { mutableStateOf("25") }
    var seconds by remember { mutableStateOf("0") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PulseColors.inkElevated,
        title = { Text("新建倒计时", color = PulseColors.textPrimary, fontSize = 17.sp) },
        text = {
            Column {
                DialogTextField(value = label, onValueChange = { label = it }, placeholder = "名称（如：背单词）")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogTextField(
                        value = hours,
                        onValueChange = { v -> hours = v.filter { it.isDigit() }.take(2) },
                        placeholder = "时",
                        modifier = Modifier.weight(1f),
                        numeric = true
                    )
                    DialogTextField(
                        value = minutes,
                        onValueChange = { v -> minutes = v.filter { it.isDigit() }.take(2) },
                        placeholder = "分",
                        modifier = Modifier.weight(1f),
                        numeric = true
                    )
                    DialogTextField(
                        value = seconds,
                        onValueChange = { v -> seconds = v.filter { it.isDigit() }.take(2) },
                        placeholder = "秒",
                        modifier = Modifier.weight(1f),
                        numeric = true
                    )
                }
            }
        },
        confirmButton = {
            val h = hours.toIntOrNull() ?: 0
            val m = minutes.toIntOrNull() ?: 0
            val s = seconds.toIntOrNull() ?: 0
            val valid = h * 3600 + m * 60 + s > 0
            TextButton(
                onClick = {
                    if (valid) onConfirm(label.ifBlank { "倒计时" }, h, m, s)
                },
                enabled = valid
            ) { Text("开始", color = if (valid) PulseColors.mint else PulseColors.textMuted) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = PulseColors.textSecondary) }
        }
    )
}

@Composable
private fun DialogTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    numeric: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(placeholder, color = PulseColors.textMuted, fontSize = 13.sp) },
        textStyle = TextStyle(color = PulseColors.textPrimary, fontSize = 14.sp),
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = PulseColors.surfaceTint,
            unfocusedContainerColor = PulseColors.surfaceTint,
            focusedIndicatorColor = PulseColors.mint.copy(alpha = 0.5f),
            unfocusedIndicatorColor = PulseColors.hairlineStrong,
            cursorColor = PulseColors.mint
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun DatesTab(vm: TimeStudioViewModel) {
    val dates by vm.dates.collectAsStateWithLifecycle()
    val pinnedId by vm.pinnedDateId.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<ImportantDateEntity?>(null) }
    var customizing by remember { mutableStateOf<ImportantDateEntity?>(null) }
    var showDialog by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MicroLabel("重要日期倒计时", color = PulseColors.textSecondary)
        Spacer(Modifier.weight(1f))
        GhostButton(text = "添加日期", icon = Icons.Rounded.Add, onClick = {
            editing = null
            showDialog = true
        })
    }
    Spacer(Modifier.height(6.dp))
    Text(
        text = "长按某个日期可定制为首页顶部倒计时；未定制时首页不显示重要日期。",
        color = PulseColors.textMuted,
        fontSize = 10.sp,
        lineHeight = 15.sp
    )
    Spacer(Modifier.height(14.dp))

    val today = TimeUtils.epochDay(System.currentTimeMillis())
    val nearest = remember(dates, today) {
        dates.filter { it.targetEpochDay >= today }.minByOrNull { it.targetEpochDay }
    }

    if (dates.isEmpty()) {
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp, contentPadding = 8.dp) {
            EmptyState(
                title = "添加考试、截止日期或目标完成日",
                hint = "会显示倒计时天数，并同步到桌面小组件",
                icon = Icons.Rounded.Timer
            )
        }
    } else {
        if (nearest != null) {
            val days = nearest.targetEpochDay - today
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 22.dp) {
                MicroLabel("NEAREST · 最近的重要日期", color = PulseColors.amber.copy(alpha = 0.9f))
                Spacer(Modifier.height(8.dp))
                Text(
                    text = nearest.title,
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = TimeUtils.formatEpochDay(nearest.targetEpochDay),
                    color = PulseColors.textMuted,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(14.dp))
                if (days == 0L) {
                    Text(
                        text = "就是今天",
                        color = PulseColors.amber,
                        fontFamily = SoraFamily,
                        fontSize = 44.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "还有",
                            color = PulseColors.textSecondary,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "$days",
                            color = PulseColors.amber,
                            fontFamily = SoraFamily,
                            fontSize = 64.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-2).sp,
                            lineHeight = 66.sp
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "天",
                            color = PulseColors.textSecondary,
                            fontSize = 15.sp,
                            modifier = Modifier.padding(bottom = 14.dp)
                        )
                    }
                }
                nearest.note?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = PulseColors.textMuted, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        Hairline()
        dates.forEach { date ->
            key(date.id) {
                val days = date.targetEpochDay - today
                val pinned = date.id == pinnedId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                editing = date
                                showDialog = true
                            },
                            onLongClick = { customizing = date }
                        )
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = date.title,
                                color = PulseColors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (pinned) {
                                Spacer(Modifier.width(6.dp))
                                StatusPill(text = "首页展示", color = PulseColors.mint)
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = buildString {
                                append(TimeUtils.formatEpochDay(date.targetEpochDay))
                                date.note?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                            },
                            color = PulseColors.textMuted,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = when {
                            days > 0 -> "还有 $days 天"
                            days == 0L -> "今天"
                            else -> "已过 ${-days} 天"
                        },
                        color = if (days >= 0) PulseColors.amber else PulseColors.textMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(4.dp))
                    IconAction(Icons.Rounded.Edit, "编辑", onClick = {
                        editing = date
                        showDialog = true
                    })
                    IconAction(Icons.Rounded.DeleteOutline, "删除", onClick = {
                        vm.deleteDate(date.id)
                    })
                }
                Hairline()
            }
        }
    }

    if (showDialog) {
        DateEditDialog(
            initial = editing,
            onDismiss = { showDialog = false },
            onSave = { title, epochDay, note ->
                val current = editing
                if (current == null) {
                    vm.addDate(title, epochDay, note)
                } else {
                    vm.updateDate(current.copy(title = title, targetEpochDay = epochDay, note = note))
                }
                showDialog = false
            }
        )
    }

    // 长按定制：决定是否在首页顶部显示「距离 XXX 还有 N 天」
    customizing?.let { target ->
        val pinned = target.id == pinnedId
        val days = target.targetEpochDay - today
        AlertDialog(
            onDismissRequest = { customizing = null },
            containerColor = PulseColors.inkElevated,
            title = {
                Text(
                    text = "定制首页倒计时",
                    color = PulseColors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column {
                    Text(
                        text = target.title,
                        color = PulseColors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = buildString {
                            append(TimeUtils.formatEpochDay(target.targetEpochDay))
                            append(" · ")
                            append(
                                when {
                                    days > 0 -> "还有 $days 天"
                                    days == 0L -> "就是今天"
                                    else -> "已过去 ${-days} 天"
                                }
                            )
                        },
                        color = PulseColors.textMuted,
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (pinned) {
                            "当前已定制到首页顶部。取消后，首页将不再显示任何重要日期倒计时。"
                        } else {
                            "定制后，首页顶部会显示「距离 ${target.title} 还有 N 天」；不定制时首页不显示重要日期。"
                        },
                        color = PulseColors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.setPinnedDate(if (pinned) null else target.id)
                    customizing = null
                }) {
                    Text(
                        text = if (pinned) "取消首页显示" else "在首页显示",
                        color = if (pinned) PulseColors.coral else PulseColors.mint,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    customizing = null
                    editing = target
                    showDialog = true
                }) {
                    Text("编辑日期", color = PulseColors.textSecondary)
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateEditDialog(
    initial: ImportantDateEntity?,
    onDismiss: () -> Unit,
    onSave: (String, Long, String?) -> Unit
) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var note by remember { mutableStateOf(initial?.note ?: "") }
    var epochDay by remember {
        mutableStateOf(initial?.targetEpochDay ?: TimeUtils.epochDay(System.currentTimeMillis()))
    }
    var showPicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PulseColors.inkElevated,
        title = { Text(if (initial == null) "添加重要日期" else "编辑重要日期", color = PulseColors.textPrimary, fontSize = 17.sp) },
        text = {
            Column {
                DialogTextField(value = title, onValueChange = { title = it }, placeholder = "名称（如：考研初试）")
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(PulseColors.surfaceTint)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showPicker = true }
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("目标日期", color = PulseColors.textSecondary, fontSize = 13.sp)
                    Text(TimeUtils.formatEpochDay(epochDay), color = PulseColors.mint, fontSize = 13.sp)
                }
                Spacer(Modifier.height(10.dp))
                DialogTextField(value = note, onValueChange = { note = it }, placeholder = "备注（可选）")
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (title.isNotBlank()) {
                        onSave(title.trim(), epochDay, note.trim().ifBlank { null })
                    }
                },
                enabled = title.isNotBlank()
            ) { Text("保存", color = PulseColors.mint) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = PulseColors.textSecondary) }
        }
    )

    if (showPicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = epochDay * 86_400_000L
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        epochDay = Instant.ofEpochMilli(millis)
                            .atZone(ZoneOffset.UTC)
                            .toLocalDate()
                            .toEpochDay()
                    }
                    showPicker = false
                }) { Text("确定", color = PulseColors.mint) }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) {
                    Text("取消", color = PulseColors.textSecondary)
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }
}
