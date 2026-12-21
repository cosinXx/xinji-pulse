package com.focusflow.app.feature.report

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.design.components.FocusSubMetricsRow
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.IconButtonGhost
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.LineChart
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PanelCornerCompact
import com.focusflow.app.design.components.PrimaryButton
import com.focusflow.app.design.components.SectionHeader
import com.focusflow.app.design.components.SegmentedTabs
import com.focusflow.app.design.components.StatBlock
import com.focusflow.app.design.components.ThinProgress
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily
import java.time.format.DateTimeFormatter

private val ReportDateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")
private val ReportClockFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private val ReportMetricTabs = listOf("心率", "压力", "专注力")

@Composable
fun StudyReportScreen(
    vm: ReportViewModel,
    navController: NavController
) {
    val session by vm.session.collectAsStateWithLifecycle()
    val timeline by vm.timeline.collectAsStateWithLifecycle()
    val events by vm.events.collectAsStateWithLifecycle()
    val usage by vm.usage.collectAsStateWithLifecycle()
    val usageAccess by vm.usageAccess.collectAsStateWithLifecycle()
    val submitting by vm.submitting.collectAsStateWithLifecycle()
    val submitResult by vm.submitResult.collectAsStateWithLifecycle()

    var metricTab by rememberSaveable { mutableStateOf(0) }
    var focusStars by remember(session?.id) { mutableStateOf(session?.selfFeedback ?: 0) }
    var stressStars by remember { mutableStateOf(3) }
    var note by remember { mutableStateOf("") }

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
                size = 38.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                MicroLabel("SESSION REPORT · 专注报告", color = PulseColors.mint.copy(alpha = 0.9f))
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "专注报告",
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold
                )
                session?.let {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = TimeUtils.toLocalDateTime(it.startedAt)
                            .format(ReportDateTimeFormatter),
                        color = PulseColors.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }

        Spacer(Modifier.height(22.dp))

        val s = session
        if (s == null) {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
                Text("正在加载专注报告…", color = PulseColors.textMuted, fontSize = 13.sp)
            }
            return@Column
        }

        // ── 总览 ──
        MicroLabel("DURATION · 本次专注时长", color = PulseColors.mint.copy(alpha = 0.9f))
        Spacer(Modifier.height(8.dp))
        Text(
            text = TimeUtils.formatDurationHuman(s.activeDurationMs),
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 40.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-1).sp,
            lineHeight = 44.sp
        )
        Spacer(Modifier.height(8.dp))
        MicroLabel(
            if (s.mode == "timer_only") "SESSION MODE · 普通专注计时"
            else "SESSION MODE · 生理监测",
            color = PulseColors.textMuted
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = when {
                s.mode == "timer_only" && s.avgFocus != null ->
                    "本次专注时长不含暂停。普通专注计时模式不采集心率与压力；专注力由连续专注、有效专注与分心控制等行为信号估算。"
                s.mode == "timer_only" ->
                    "本次专注时长不含暂停。普通专注计时模式不采集心率与压力；授权使用统计并完成 1 分钟以上专注后可生成专注力估算。"
                else ->
                    "本次专注时长不含暂停。生理监测模式采集真实心率与 HRV，并生成基于行为信号的专注力估算。"
            },
            color = PulseColors.textMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Spacer(Modifier.height(14.dp))
        Hairline()
        Spacer(Modifier.height(16.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            StatBlock(
                label = "专注力",
                value = s.avgFocus?.let { "${it.toInt()}" } ?: "暂无",
                unit = if (s.avgFocus != null) "/100" else "",
                color = if (s.avgFocus != null) PulseColors.mint else PulseColors.textMuted,
                valueSize = 22,
                modifier = Modifier.weight(1f)
            )
            StatBlock(
                label = "数据有效率",
                value = if (s.mode == "timer_only") "—" else "${(s.dataValidity.coerceIn(0f, 1f) * 100).toInt()}",
                unit = if (s.mode == "timer_only") "" else "%",
                color = if (s.mode == "timer_only") PulseColors.textMuted else PulseColors.textPrimary,
                valueSize = 22,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            StatBlock(
                label = "平均心率",
                value = s.avgHr?.let { "${it.toInt()}" } ?: "—",
                unit = if (s.avgHr != null) "BPM" else "",
                color = if (s.avgHr != null) PulseColors.coral else PulseColors.textMuted,
                valueSize = 22,
                modifier = Modifier.weight(1f)
            )
            StatBlock(
                label = "压力",
                value = s.avgStress?.let { "${it.toInt()}" } ?: "—",
                unit = if (s.avgStress != null) "/100" else "",
                color = if (s.avgStress != null) PulseColors.amber else PulseColors.textMuted,
                valueSize = 22,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(16.dp))
        Hairline()

        // 专注力构成：与首页 / 专注页 / 算法实验室使用同一组指标名；报告仅保存整次平均值，分项不伪造
        if (s.avgFocus != null) {
            Spacer(Modifier.height(14.dp))
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 14.dp) {
                MicroLabel("FOCUS BREAKDOWN · 专注力构成", color = PulseColors.textSecondary, fontSize = 9)
                Spacer(Modifier.height(8.dp))
                FocusSubMetricsRow(continuity = null, duration = null, distraction = null)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "报告仅保存本次专注力平均值；连续专注 / 有效专注 / 分心控制分项与静息基线在专注进行中实时展示（首页与专注页）。",
                    color = PulseColors.textMuted,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }
        }

        if (s.avgHr == null && s.avgStress == null && s.avgFocus == null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = when {
                    s.mode == "timer_only" ->
                        "本次为普通专注计时：不采集心率与压力。授权使用情况访问并完成 1 分钟以上专注后，可生成专注力估算。"
                    s.dataValidity <= 0f ->
                        "本次专注未采集到生理数据：可能是未连接设备或未收到有效心率。"
                    else ->
                        "本次专注心率数据不足，未生成压力估算；下次可佩戴设备并连续专注 3 分钟以上。"
                },
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        }

        Spacer(Modifier.height(26.dp))

        // ── 时间轴 ──
        SectionHeader(
            label = "TIMELINE · 状态时间轴",
            trailing = {
                SegmentedTabs(
                    options = ReportMetricTabs,
                    selectedIndex = metricTab,
                    onSelected = { metricTab = it }
                )
            }
        )
        Spacer(Modifier.height(12.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            val timeFormatter: (Long) -> String = remember { { ms: Long -> TimeUtils.formatMinSec(ms) } }
            when (metricTab) {
                0 -> LineChart(
                    points = timeline.hr,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    lineColor = PulseColors.coral,
                    unit = " BPM",
                    timeFormatter = timeFormatter,
                    emptyText = "本次专注未采集到心率数据"
                )
                1 -> LineChart(
                    points = timeline.stress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    lineColor = PulseColors.amber,
                    valueRange = 0f..100f,
                    unit = " /100",
                    timeFormatter = timeFormatter,
                    emptyText = "本次专注数据不足，未生成压力估算"
                )
                else -> LineChart(
                    points = timeline.focus,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    lineColor = PulseColors.mint,
                    valueRange = 0f..100f,
                    unit = " /100",
                    timeFormatter = timeFormatter,
                    emptyText = "本次专注未生成专注力估算"
                )
            }
            Spacer(Modifier.height(6.dp))
            MicroLabel("横轴为专注开始后的经过时间（分:秒）· 点击曲线查看数值")
            Spacer(Modifier.height(3.dp))
            MicroLabel("专注力由连续专注、有效专注与分心控制等行为信号估算；压力基于心率与 HRV 估算")
        }

        Spacer(Modifier.height(26.dp))

        // ── 事件时间轴 ──
        SectionHeader(
            label = "EVENTS · 专注事件时间轴",
            trailing = {
                if (events.isNotEmpty()) {
                    MicroLabel("${events.size} 个事件", color = PulseColors.textMuted)
                }
            }
        )
        Spacer(Modifier.height(12.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            if (events.isEmpty()) {
                Text(
                    text = "本次专注暂无事件记录",
                    color = PulseColors.textMuted,
                    fontSize = 12.sp
                )
            } else {
                events.forEachIndexed { index, event ->
                    key(event.timestamp, event.title, index) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 7.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = TimeUtils.toLocalDateTime(event.timestamp)
                                    .format(ReportClockFormatter),
                                color = PulseColors.textMuted,
                                fontSize = 11.sp,
                                modifier = Modifier.width(64.dp)
                            )
                            Box(
                                Modifier
                                    .padding(top = 5.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when (event.source) {
                                            "sensor" -> PulseColors.coral
                                            "inferred" -> PulseColors.amber
                                            "user" -> PulseColors.mint
                                            else -> PulseColors.textMuted
                                        }
                                    )
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = event.title,
                                        color = PulseColors.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    MicroLabel(
                                        text = when (event.source) {
                                            "sensor" -> "真实数据"
                                            "inferred" -> "算法推断"
                                            "user" -> "用户操作"
                                            else -> "系统"
                                        },
                                        color = PulseColors.textMuted,
                                        fontSize = 9
                                    )
                                }
                                if (!event.detail.isNullOrBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = event.detail!!,
                                        color = PulseColors.textMuted,
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp
                                    )
                                }
                            }
                        }
                        if (index != events.lastIndex) Hairline()
                    }
                }
            }
        }

        Spacer(Modifier.height(26.dp))

        // ── 专注期间应用使用 ──
        SectionHeader(
            label = "APP USAGE · 本次专注期间应用使用",
            trailing = { MicroLabel(if (usageAccess) "已授权" else "未授权", color = PulseColors.textMuted) }
        )
        Spacer(Modifier.height(12.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            val summary = usage
            when {
                !usageAccess -> Text(
                    text = "未授权「使用情况访问权限」，因此没有统计本次专注期间的应用使用；系统不会用估算值代替真实数据。可在「我的 → 工具与实验 → 手机使用分析」或「设备 → 手机使用」中授权。",
                    color = PulseColors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                summary == null -> Text("正在统计专注期间的应用使用…", color = PulseColors.textMuted, fontSize = 12.sp)
                summary.apps.isEmpty() -> Text(
                    text = "本次专注期间没有记录到其他应用使用（可能一直停留在专注页面，或系统未保留事件）。",
                    color = PulseColors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                else -> {
                    Row(Modifier.fillMaxWidth()) {
                        StatBlock(
                            label = "应用使用时长",
                            value = TimeUtils.formatDurationHuman(summary.totalMs),
                            color = PulseColors.textPrimary,
                            valueSize = 18,
                            modifier = Modifier.weight(1f)
                        )
                        StatBlock(
                            label = "分心应用时长",
                            value = TimeUtils.formatDurationHuman(summary.distractionMs),
                            color = if (summary.distractionMs > 0) PulseColors.coral else PulseColors.textMuted,
                            valueSize = 18,
                            modifier = Modifier.weight(1f)
                        )
                        StatBlock(
                            label = "切换次数",
                            value = "${summary.switchCount}",
                            unit = "次",
                            color = PulseColors.textPrimary,
                            valueSize = 18,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    val ratio = summary.distractionRatio.coerceIn(0f, 1f)
                    ThinProgress(
                        progress = ratio,
                        modifier = Modifier.fillMaxWidth(),
                        color = PulseColors.coral
                    )
                    Spacer(Modifier.height(6.dp))
                    MicroLabel("分心占比 ${(ratio * 100).toInt()}%（分心应用时长 ÷ 应用使用时长，基于使用记录估算）", fontSize = 9)
                    Spacer(Modifier.height(12.dp))
                    summary.apps.take(5).forEachIndexed { index, app ->
                        key(app.label, index) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = app.label,
                                    color = PulseColors.textPrimary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (app.isDistraction) {
                                    MicroLabel("分心", color = PulseColors.coral, fontSize = 9)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(
                                    text = TimeUtils.formatDurationHuman(app.totalMs),
                                    color = PulseColors.textSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                    if (summary.apps.size > 5) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "仅显示前 5 个应用",
                            color = PulseColors.textMuted,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }

        // 普通计时模式只要生成了专注力也可提交反馈；压力反馈仅在存在压力估算时展示
        val canFeedback = s.mode != "timer_only" || s.avgFocus != null
        if (canFeedback) {
        Spacer(Modifier.height(26.dp))

        // ── 主观反馈 ──
        SectionHeader(
            label = "FEEDBACK · 专注后反馈",
            trailing = { MicroLabel("用于校准算法", color = PulseColors.textMuted) }
        )
        Spacer(Modifier.height(12.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            if (s.selfFeedback != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(PulseColors.mint)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "已提交反馈：专注 ${s.selfFeedback} 星",
                        color = PulseColors.mint,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                s.feedbackNote?.let {
                    Spacer(Modifier.height(6.dp))
                    Text("备注：$it", color = PulseColors.textSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "你仍可以重新评价，新的反馈会继续微调个人偏置。",
                    color = PulseColors.textMuted,
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(14.dp))
                Hairline()
                Spacer(Modifier.height(14.dp))
            }
            Text("这次专注，你觉得自己有多专注？", color = PulseColors.textSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            StarRow(value = focusStars, activeColor = PulseColors.mint, onSelect = { focusStars = it })
            if (s.avgStress != null) {
                Spacer(Modifier.height(16.dp))
                Text("这次专注，你感觉压力有多大？", color = PulseColors.textSecondary, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                StarRow(value = stressStars, activeColor = PulseColors.amber, onSelect = { stressStars = it })
            }
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("补充一句感受（可选）", color = PulseColors.textMuted, fontSize = 13.sp) },
                textStyle = TextStyle(color = PulseColors.textPrimary, fontSize = 13.sp),
                shape = RoundedCornerShape(16.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = PulseColors.surfaceTint,
                    unfocusedContainerColor = PulseColors.surfaceTint,
                    focusedIndicatorColor = PulseColors.mint.copy(alpha = 0.45f),
                    unfocusedIndicatorColor = PulseColors.hairlineStrong,
                    cursorColor = PulseColors.mint
                )
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton(
                text = if (submitting) "保存中…" else "提交反馈",
                enabled = !submitting && focusStars > 0,
                onClick = { vm.submitFeedback(focusStars, stressStars, note) },
                modifier = Modifier.fillMaxWidth()
            )
            if (submitResult != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = submitResult!!,
                    color = if (submitResult!!.startsWith("保存失败")) PulseColors.coral else PulseColors.mint,
                    fontSize = 12.sp
                )
            }
            if (focusStars == 0) {
                Spacer(Modifier.height(8.dp))
                Text("请先选择专注力星级", color = PulseColors.textMuted, fontSize = 11.sp)
            }
        }
        } else {
            Spacer(Modifier.height(26.dp))
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
                Text(
                    "普通专注计时模式不采集心率与压力，本次也未生成专注力，因此暂不收集反馈；授权使用统计并完成 1 分钟以上专注后可生成专注力并提交反馈。",
                    color = PulseColors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        Text(
            text = "报告中的压力基于心率与 HRV 估算；专注力由连续专注、有效专注与分心控制等行为信号估算（不采集心率）；数据不足时不生成估算值，均不构成医学诊断。",
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            lineHeight = 15.sp
        )
    }
}

@Composable
private fun StarRow(value: Int, activeColor: Color, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (1..5).forEach { star ->
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(PulseColors.surfaceTint)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onSelect(star) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (star <= value) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = "$star 星",
                    tint = if (star <= value) activeColor else PulseColors.textMuted,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}
