package com.focusflow.app.feature.analytics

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.navigation.NavController
import com.focusflow.app.algorithms.Availability
import com.focusflow.app.algorithms.PhysiologyResult
import com.focusflow.app.analytics.DailyFocusStat
import com.focusflow.app.analytics.FocusDeepAnalysis
import com.focusflow.app.analytics.FocusInsight
import com.focusflow.app.analytics.InsightKind
import com.focusflow.app.analytics.TodayOverview
import com.focusflow.app.bluetooth.BleConnectionState
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.data.db.StudySessionEntity
import com.focusflow.app.design.components.AnimatedNumber
import com.focusflow.app.design.components.BarChart
import com.focusflow.app.design.components.ChartPoint
import com.focusflow.app.design.components.EmptyState
import com.focusflow.app.design.components.GradientStatusBar
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.LineChart
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PageHeader
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PanelCornerCompact
import com.focusflow.app.design.components.SectionHeader
import com.focusflow.app.design.components.StatusPill
import com.focusflow.app.design.components.ThinProgress
import com.focusflow.app.design.components.sanitizeLegacyTerms
import com.focusflow.app.design.components.UnderlineTabs
import com.focusflow.app.design.theme.MonoFamily
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val AnalyticsDateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

@Composable
fun AnalyticsScreen(vm: AnalyticsViewModel, navController: NavController) {
    val state by vm.state.collectAsStateWithLifecycle()
    val live by vm.liveMetrics.collectAsStateWithLifecycle()
    val conn by vm.connectionStatus.collectAsStateWithLifecycle()
    var showCustomDialog by remember { mutableStateOf(false) }
    val onOpenUsage: () -> Unit = remember(navController) { { navController.navigate("usage") } }
    val onOpenPhysiology: () -> Unit = remember(navController) { { navController.navigate("physiology") } }
    val onOpenReport: (Long) -> Unit = remember(navController) { { id -> navController.navigate("report/$id") } }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 10.dp, bottom = com.focusflow.app.design.components.MainScreenBottomSpace + 20.dp)
    ) {
        PageHeader(
            eyebrow = "ANALYTICS · 专注行为分析",
            title = "分析",
            subtitle = "专注力、专注趋势与分心行为回顾"
        )

        Spacer(Modifier.height(18.dp))

        // ── 今日概览 ──
        SectionHeader(label = "TODAY · 今日概览")
        Spacer(Modifier.height(10.dp))
        val today = state.today
        val studyState by vm.studyState.collectAsStateWithLifecycle()
        val studying = studyState.status == com.focusflow.app.timer.StudySessionManager.StudyStatus.RUNNING ||
            studyState.status == com.focusflow.app.timer.StudySessionManager.StudyStatus.PAUSED
        val currentElapsed = if (studying) studyState.elapsedMs(System.currentTimeMillis()) else 0L
        if (today == null) {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
                Text(
                    text = if (state.loading) "正在统计今日数据…" else "暂无法读取今日数据，请稍后重试",
                    color = PulseColors.textMuted,
                    fontSize = 12.sp
                )
            }
        } else {
            TodayOverviewPanel(
                today = today,
                currentElapsed = currentElapsed,
                onOpenUsage = onOpenUsage
            )
        }

        Spacer(Modifier.height(22.dp))

        // ── 范围切换 ──
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val rangeLabels = remember { AnalyticsViewModel.Range.entries.map { it.label } }
            UnderlineTabs(
                options = rangeLabels,
                selectedIndex = state.range.ordinal,
                onSelected = { index ->
                    when (index) {
                        0 -> vm.setRange(AnalyticsViewModel.Range.WEEK)
                        1 -> vm.setRange(AnalyticsViewModel.Range.MONTH)
                        2 -> showCustomDialog = true
                    }
                }
            )
            Spacer(Modifier.weight(1f))
            if (state.loading) {
                MicroLabel("统计中…", color = PulseColors.textMuted, fontSize = 9)
            }
        }
        if (state.range == AnalyticsViewModel.Range.CUSTOM &&
            state.customFromEpochDay != null && state.customToEpochDay != null
        ) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                MicroLabel(
                    text = "自定义范围 ${formatDateText(state.customFromEpochDay!!)} 至 ${formatDateText(state.customToEpochDay!!)}",
                    color = PulseColors.textSecondary,
                    fontSize = 9
                )
                Spacer(Modifier.width(10.dp))
                MicroLabel(
                    text = "修改日期",
                    color = PulseColors.mint,
                    fontSize = 9,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showCustomDialog = true }
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        val daily = state.daily
        val goalMinutes = remember(daily, today) {
            daily.firstOrNull()?.goalMs?.let { (it / 60_000L).toInt() }
                ?: today?.goalMs?.let { (it / 60_000L).toInt() }
                ?: 0
        }
        val hasUsageAccess = remember(daily, today) {
            today?.hasUsageAccess ?: daily.any { it.distractionMs != null }
        }
        val usageAccessKnown = today != null || daily.isNotEmpty()
        val dailyValues = remember(daily) { daily.map { it.focusMs / 60_000f } }
        val dailyChartLabels = remember(daily) { dailyLabels(daily) }
        val focusPoints = remember(daily) {
            daily.mapNotNull { stat ->
                stat.avgFocus?.let { ChartPoint(epochDayToMillis(stat.epochDay), it) }
            }
        }
        val distractionPoints = remember(daily) {
            daily.mapNotNull { stat ->
                stat.distractionMs?.let { ChartPoint(epochDayToMillis(stat.epochDay), it / 60_000f) }
            }
        }
        val intFormatter = remember { { v: Float -> v.toInt().toString() } }
        val shortDateFormatter = remember { { ts: Long -> formatShortDate(ts) } }

        // ── 每日专注时长柱状图 ──
        SectionHeader(
            label = "DAILY FOCUS · 每日专注时长",
            trailing = { MicroLabel("单位：分钟", color = PulseColors.textMuted) }
        )
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            val values = dailyValues
            if (daily.isEmpty() || values.all { it <= 0f }) {
                EmptyState(
                    title = "这个周期还没有专注时长",
                    hint = "回到首页开始专注并结束保存后，这里会按日生成柱状图"
                )
            } else {
                val labels = dailyChartLabels
                Box(modifier = Modifier.fillMaxWidth()) {
                    BarChart(
                        values = values,
                        labels = labels,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp),
                        valueFormatter = intFormatter
                    )
                    GoalLineOverlay(
                        values = values,
                        goalMinutes = goalMinutes,
                        modifier = Modifier.matchParentSize()
                    )
                }
                if (goalMinutes > 0) {
                    Spacer(Modifier.height(6.dp))
                    val goalAboveMax = goalMinutes > (values.maxOrNull() ?: 0f)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .width(14.dp)
                                .height(1.5.dp)
                                .background(PulseColors.amber.copy(alpha = 0.75f))
                        )
                        Spacer(Modifier.width(6.dp))
                        MicroLabel(
                            text = if (goalAboveMax) {
                                "每日专注目标 ${goalMinutes} 分钟（高于当前最高柱，图中未显示目标线）"
                            } else {
                                "每日专注目标 ${goalMinutes} 分钟"
                            },
                            color = PulseColors.amber,
                            fontSize = 9
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // ── 专注趋势折线图 ──
        SectionHeader(
            label = "FOCUS TREND · 专注趋势",
            trailing = { MicroLabel("0–100 分", color = PulseColors.textMuted) }
        )
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            LineChart(
                points = focusPoints,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp),
                lineColor = PulseColors.mint,
                valueRange = 0f..100f,
                unit = " /100",
                valueFormatter = intFormatter,
                timeFormatter = shortDateFormatter,
                gapMs = 36 * 3600 * 1000L,
                emptyText = "暂无足够的专注力记录，完成更多专注后生成趋势"
            )
            Spacer(Modifier.height(6.dp))
            MicroLabel("专注力（0–100，由连续专注、有效专注与分心控制估算）", fontSize = 9)
            Spacer(Modifier.height(3.dp))
            MicroLabel("按日平均 · 仅统计有专注记录的日期，缺失日期不连线", fontSize = 9)
            Spacer(Modifier.height(6.dp))
            GradeLegend()
        }

        Spacer(Modifier.height(20.dp))

        // ── 分心时长趋势 ──
        SectionHeader(
            label = "DISTRACTION TREND · 专注期间分心趋势",
            trailing = { MicroLabel("单位：分钟", color = PulseColors.textMuted) }
        )
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            if (!usageAccessKnown) {
                Text(
                    text = if (state.loading) "正在读取使用统计授权状态…" else "暂无法读取使用统计授权状态，请稍后重试",
                    color = PulseColors.textMuted,
                    fontSize = 12.sp
                )
            } else if (!hasUsageAccess) {
                EmptyState(
                    title = "未授权使用情况访问",
                    hint = "授权后可统计专注期间的分心应用时长与分心次数",
                    icon = Icons.Rounded.History
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpenUsage
                        )
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MicroLabel("去应用使用分析授权", color = PulseColors.mint, fontSize = 9)
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = PulseColors.mint,
                        modifier = Modifier.size(14.dp)
                    )
                }
            } else {
                LineChart(
                    points = distractionPoints,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    lineColor = PulseColors.coral,
                    unit = " 分钟",
                    valueFormatter = intFormatter,
                    timeFormatter = shortDateFormatter,
                    gapMs = 36 * 3600 * 1000L,
                    emptyText = "暂无分心时长记录"
                )
                Spacer(Modifier.height(6.dp))
                MicroLabel("分心应用使用时长（按日汇总，基于应用使用记录估算）", fontSize = 9)
                Spacer(Modifier.height(3.dp))
                MicroLabel("仅统计标记为分心属性的应用；不参与统计的应用不计入", fontSize = 9)
            }
        }

        Spacer(Modifier.height(22.dp))

        // ── 专注行为分析 ──
        SectionHeader(label = "BEHAVIOR · 专注行为分析")
        Spacer(Modifier.height(10.dp))
        val rangeLabel = when (state.range) {
            AnalyticsViewModel.Range.WEEK -> "最近 7 天"
            AnalyticsViewModel.Range.MONTH -> "最近 30 天"
            AnalyticsViewModel.Range.CUSTOM -> {
                val from = state.customFromEpochDay
                val to = state.customToEpochDay
                if (from != null && to != null) {
                    "${formatDateText(from)} 至 ${formatDateText(to)}"
                } else {
                    "自定义范围"
                }
            }
        }
        DeepAnalysisPanel(deep = state.deep, dailyDays = daily.size, rangeLabel = rangeLabel)

        Spacer(Modifier.height(22.dp))

        // ── 结论列表 ──
        SectionHeader(
            label = "INSIGHTS · 专注结论",
            trailing = {
                if (state.insights.isNotEmpty()) {
                    MicroLabel("${state.insights.size} 条", color = PulseColors.textMuted, fontSize = 9)
                }
            }
        )
        Spacer(Modifier.height(10.dp))
        if (state.insights.isEmpty()) {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 8.dp) {
                EmptyState(
                    title = "暂无结论",
                    hint = "完成更多专注并授权使用统计后生成结论"
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                state.insights.forEachIndexed { index, insight ->
                    key(insight.title, index) { InsightCard(insight) }
                }
            }
        }

        Spacer(Modifier.height(22.dp))

        // ── 生理状态入口 ──
        SectionHeader(label = "PHYSIOLOGY · 生理状态监测")
        Spacer(Modifier.height(10.dp))
        PhysiologyEntryCard(
            physiology = live?.physiology,
            connected = conn.state == BleConnectionState.CONNECTED,
            onClick = onOpenPhysiology
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "生理状态与压力趋势独立于专注力：仅展示真实 BLE 设备采集的数据，数据不足时不出分，不构成医学诊断。",
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            lineHeight = 15.sp
        )

        Spacer(Modifier.height(22.dp))

        // ── 今日专注记录 ──
        SectionHeader(
            label = "SESSIONS · 今日专注记录",
            trailing = {
                if (state.sessions.isNotEmpty()) {
                    MicroLabel("${state.sessions.size} 条", color = PulseColors.textMuted, fontSize = 9)
                }
            }
        )
        Spacer(Modifier.height(10.dp))
        if (state.sessions.isEmpty()) {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 8.dp) {
                EmptyState(
                    title = "今天还没有专注记录",
                    hint = "回到首页点击「开始专注」，结束保存后在这里查看专注报告",
                    icon = Icons.Rounded.History
                )
            }
        } else {
            Hairline()
            state.sessions.forEach { session ->
                key(session.id) {
                    SessionRow(session = session, onClick = { onOpenReport(session.id) })
                    Hairline()
                }
            }
        }
    }

    if (showCustomDialog) {
        CustomRangeDialog(
            initialFrom = state.customFromEpochDay,
            initialTo = state.customToEpochDay,
            onDismiss = { showCustomDialog = false },
            onConfirm = { from, to ->
                vm.setCustomRange(from, to)
                showCustomDialog = false
            }
        )
    }
}

@Composable
private fun TodayOverviewPanel(today: TodayOverview, currentElapsed: Long, onOpenUsage: () -> Unit) {
    val totalFocusMs = today.focusMs + currentElapsed
    val goalMs = today.goalMs
    val remainingMs = goalMs?.let { (it - totalFocusMs).coerceAtLeast(0L) } ?: 0L
    val progress = today.goalProgress ?: goalMs?.takeIf { it > 0 }?.let { totalFocusMs.toFloat() / it }
    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
        MicroLabel("今日累计专注时长", color = PulseColors.textSecondary)
        Spacer(Modifier.height(4.dp))
        MicroLabel("今日 00:00 起累计 · 不含暂停", color = PulseColors.textMuted, fontSize = 9)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = TimeUtils.formatDurationHuman(totalFocusMs),
                color = PulseColors.mint,
                fontFamily = SoraFamily,
                fontSize = 32.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.6).sp,
                lineHeight = 36.sp
            )
            Spacer(Modifier.weight(1f))
            if (goalMs != null && progress != null) {
                MicroLabel(
                    text = "${(progress * 100).toInt().coerceAtMost(999)}%",
                    color = if (progress >= 1f) PulseColors.mint else PulseColors.textSecondary
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (goalMs != null && progress != null) {
            ThinProgress(
                progress = progress.coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth(),
                color = if (progress >= 1f) PulseColors.mint else PulseColors.mintDeep
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MicroLabel("目标 ${TimeUtils.formatDurationHuman(goalMs)}", color = PulseColors.textMuted, fontSize = 9)
                Spacer(Modifier.weight(1f))
                MicroLabel(
                    text = if (remainingMs > 0) "还差 ${TimeUtils.formatDurationHuman(remainingMs)}" else "已达成今日目标",
                    color = if (remainingMs > 0) PulseColors.amber else PulseColors.mint,
                    fontSize = 9
                )
            }
        } else {
            MicroLabel("未设置专注目标 · 可在「我的」中设置今日累计专注目标", color = PulseColors.textMuted, fontSize = 9)
        }

        Spacer(Modifier.height(14.dp))
        Hairline()
        Spacer(Modifier.height(14.dp))

        val noUsage = !today.hasUsageAccess
        val distractionMs = today.distractionMs
        val distractionCount = today.distractionCount
        val topDistractionApp = today.topDistractionApp
        Row(modifier = Modifier.fillMaxWidth()) {
            OverviewCell(
                label = "今日专注力",
                value = today.avgFocusScore?.let { "${it.toInt()}" } ?: "暂无",
                unit = if (today.avgFocusScore != null) "/100" else "",
                color = if (today.avgFocusScore != null) PulseColors.mint else PulseColors.textMuted,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(14.dp))
            OverviewCell(
                label = "专注次数",
                value = "${today.sessionCount}",
                unit = "次",
                color = PulseColors.textPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "专注力（0–100）由连续专注、有效专注与分心控制等行为信号估算，心率不参与；完成 1 分钟以上专注后生成。",
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            lineHeight = 15.sp
        )
        Spacer(Modifier.height(12.dp))
        Hairline()
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            OverviewCell(
                label = "平均单次时长",
                value = if (today.sessionCount > 0) formatCompactDuration(today.avgSessionMs) else "暂无",
                color = if (today.sessionCount > 0) PulseColors.textPrimary else PulseColors.textMuted,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(14.dp))
            OverviewCell(
                label = "专注期间分心",
                value = when {
                    noUsage -> "未授权"
                    distractionMs != null -> formatCompactDuration(distractionMs)
                    else -> "暂无"
                },
                color = if (!noUsage && (distractionMs ?: 0L) > 0) PulseColors.coral else PulseColors.textMuted,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(12.dp))
        Hairline()
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            OverviewCell(
                label = "专注期间分心次数",
                value = when {
                    noUsage -> "未授权"
                    distractionCount != null -> "$distractionCount"
                    else -> "暂无"
                },
                unit = if (!noUsage && distractionCount != null) "次" else "",
                color = if (!noUsage && (distractionCount ?: 0) > 0) PulseColors.coral else PulseColors.textMuted,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(14.dp))
            OverviewCell(
                label = "最容易分心时段",
                value = when {
                    noUsage -> "未授权"
                    else -> formatHourRange(today.mostDistractedHour)
                },
                color = if (!noUsage && today.mostDistractedHour != null) PulseColors.amber else PulseColors.textMuted,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(12.dp))
        Hairline()
        Spacer(Modifier.height(12.dp))
        OverviewCell(
            label = "最多分心应用",
            value = when {
                noUsage -> "未授权"
                !topDistractionApp.isNullOrBlank() -> topDistractionApp ?: "暂无"
                else -> "暂无"
            },
            color = if (!noUsage && !topDistractionApp.isNullOrBlank()) PulseColors.coral else PulseColors.textMuted,
            modifier = Modifier.fillMaxWidth()
        )

        if (noUsage) {
            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            val usageInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        interactionSource = usageInteraction,
                        indication = null,
                        onClick = onOpenUsage
                    )
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "未授权使用情况访问，分心数据暂不可用",
                    color = PulseColors.amber,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
                MicroLabel("去授权", color = PulseColors.mint, fontSize = 9)
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = PulseColors.mint,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun OverviewCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String = "",
    color: Color = PulseColors.textPrimary
) {
    Column(modifier = modifier) {
        MicroLabel(label, color = PulseColors.textMuted, fontSize = 9)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                color = color,
                fontFamily = SoraFamily,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (unit.isNotEmpty()) {
                Spacer(Modifier.width(3.dp))
                Text(
                    text = unit,
                    color = PulseColors.textMuted,
                    fontFamily = MonoFamily,
                    fontSize = 9.sp,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun GoalLineOverlay(
    values: List<Float>,
    goalMinutes: Int,
    modifier: Modifier = Modifier
) {
    if (goalMinutes <= 0 || values.isEmpty()) return
    val maxValue = maxOf(values.maxOrNull() ?: 0f, 1f)
    val goal = goalMinutes.toFloat()
    if (goal > maxValue) return
    // 缓存虚线 PathEffect 与目标线颜色，避免每次重绘创建新对象
    Spacer(
        modifier = modifier.drawWithCache {
            val padTop = 16.dp.toPx()
            val padBottom = 20.dp.toPx()
            val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)
            val y = padTop + plotH * (1f - goal / maxValue)
            val lineColor = PulseColors.amber.copy(alpha = 0.75f)
            val lineWidth = 1.2.dp.toPx()
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
            onDrawBehind {
                drawLine(
                    color = lineColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = lineWidth,
                    pathEffect = dash
                )
            }
        }
    )
}

@Composable
private fun GradeLegend() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        GradeDot("高 ≥75", PulseColors.mint)
        Spacer(Modifier.width(8.dp))
        GradeDot("中 50–74", PulseColors.amber)
        Spacer(Modifier.width(8.dp))
        GradeDot("低 <50", PulseColors.coral)
    }
}

@Composable
private fun GradeDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(4.dp))
        Text(text = label, color = PulseColors.textMuted, fontSize = 9.sp)
    }
}

@Composable
private fun DeepAnalysisPanel(deep: FocusDeepAnalysis?, dailyDays: Int, rangeLabel: String) {
    val hasData = deep != null && (
        deep.bestFocusHour != null ||
            deep.mostDistractedHour != null ||
            deep.appUsageComposition.isNotEmpty() ||
            deep.goalCompletionRate != null ||
            deep.avgFocusScore != null ||
            deep.focusTrendDelta != null ||
            deep.distractionTrendDelta != null
        )
    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
        if (!hasData || deep == null) {
            EmptyState(
                title = "数据不足，暂无法给出专注行为分析",
                hint = "完成更多专注并授权使用统计后再查看"
            )
        } else {
            DeepRow(
                "最佳专注时段",
                formatHourRange(deep.bestFocusHour),
                hint = "按小时统计平均专注力最高"
            )
            Spacer(Modifier.height(10.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            DeepRow(
                "最容易分心时段",
                formatHourRange(deep.mostDistractedHour),
                hint = "按小时统计分心应用使用时长最高"
            )
            Spacer(Modifier.height(10.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            DeepRow(
                "目标完成率",
                deep.goalCompletionRate?.let { "${(it.coerceIn(0f, 1f) * 100).toInt()}%" } ?: "—",
                hint = if (deep.goalCompletionRate != null) "按当前专注目标估算，仅统计有专注记录的天数" else null
            )
            Spacer(Modifier.height(10.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            DeepRow(
                "平均专注力",
                deep.avgFocusScore?.let { "${it.toInt()} / 100" } ?: "—",
                hint = "由连续专注、有效专注与分心控制估算"
            )
            Spacer(Modifier.height(10.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            DeepRow(
                "最近 7 天 vs 之前 7 天 · 专注力",
                focusDeltaText(deep.focusTrendDelta),
                hint = "按专注会话平均专注力对比"
            )
            Spacer(Modifier.height(10.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            DeepRow(
                "最近 7 天 vs 之前 7 天 · 日均分心时长",
                distractionDeltaText(deep.distractionTrendDelta),
                hint = "需授权使用情况访问且两段周期均有记录"
            )

            if (deep.appUsageComposition.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Hairline()
                Spacer(Modifier.height(12.dp))
                MicroLabel("应用使用类别构成", color = PulseColors.textSecondary, fontSize = 9)
                Spacer(Modifier.height(3.dp))
                MicroLabel("不含标记为「不参与统计」的应用", color = PulseColors.textMuted, fontSize = 9)
                Spacer(Modifier.height(8.dp))
                val palette = remember {
                    listOf(
                        PulseColors.mint,
                        PulseColors.amber,
                        PulseColors.coral,
                        PulseColors.mintDeep,
                        PulseColors.textSecondary
                    )
                }
                deep.appUsageComposition.forEachIndexed { index, share ->
                    key(share.category, index) {
                        val color = palette[index % palette.size]
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = share.category.label,
                                color = PulseColors.textPrimary,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            MicroLabel(
                                text = "${TimeUtils.formatDurationHuman(share.totalMs)} · ${(share.share.coerceIn(0f, 1f) * 100).toInt()}%",
                                color = PulseColors.textMuted,
                                fontSize = 9
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        ThinProgress(
                            progress = share.share.coerceIn(0f, 1f),
                            modifier = Modifier.fillMaxWidth(),
                            color = color,
                            height = 2.dp
                        )
                        if (index != deep.appUsageComposition.lastIndex) Spacer(Modifier.height(8.dp))
                    }
                }
            }
            if (dailyDays > 0) {
                Spacer(Modifier.height(10.dp))
                MicroLabel("统计范围：$rangeLabel（共 $dailyDays 天）", color = PulseColors.textMuted, fontSize = 9)
            }
        }
    }
}

@Composable
private fun DeepRow(label: String, value: String, hint: String? = null) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text = label, color = PulseColors.textSecondary, fontSize = 12.sp)
            if (hint != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = hint,
                    color = PulseColors.textMuted,
                    fontSize = 9.sp,
                    lineHeight = 13.sp
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = value,
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun InsightCard(insight: FocusInsight) {
    val color = insightColor(insight.kind)
    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 14.dp) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(34.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = insight.title,
                        color = PulseColors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    MicroLabel(insightKindLabel(insight.kind), color = color, fontSize = 9)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = insight.body,
                    color = PulseColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                val evidence = insight.evidence
                if (!evidence.isNullOrBlank()) {
                    Spacer(Modifier.height(5.dp))
                    MicroLabel("依据：$evidence", color = PulseColors.textMuted, fontSize = 9)
                }
            }
        }
    }
}

@Composable
private fun PhysiologyEntryCard(
    physiology: PhysiologyResult?,
    connected: Boolean,
    onClick: () -> Unit
) {
    val available = physiology?.availability == Availability.AVAILABLE
    InkPanel(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = PanelCorner,
        contentPadding = 16.dp,
        onClick = onClick
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "生理状态监测",
                    color = PulseColors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = when {
                        available && physiology != null -> buildString {
                            append("心率 ")
                            append(physiology.avgHr?.let { "${it.toInt()} BPM" } ?: "暂无")
                            append(" · HRV RMSSD ")
                            append(physiology.rmssd?.let { "${it.toInt()} ms" } ?: "暂不可用")
                            append(" · 数据可信度 ${(physiology.dataQuality.coerceIn(0f, 1f) * 100).toInt()}%")
                        }
                        connected -> physiology?.reason?.takeIf { it.isNotBlank() }?.let(::sanitizeLegacyTerms)
                            ?: "暂不可评估 · 点击查看心率、HRV 与基线对比"
                        else -> "未连接设备 · 点击查看生理状态说明"
                    },
                    color = PulseColors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            StatusPill(
                text = if (available) "查看" else "暂不可评估",
                color = if (available) PulseColors.coral else PulseColors.textMuted
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = PulseColors.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun SessionRow(session: StudySessionEntity, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = TimeUtils.toLocalDateTime(session.startedAt)
                    .format(AnalyticsDateTimeFormatter),
                color = PulseColors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = buildString {
                    session.avgFocus?.let { append("专注力 ${it.toInt()}") }
                    session.avgStress?.let { if (isNotEmpty()) append(" · "); append("压力 ${it.toInt()}") }
                    session.avgHr?.let { if (isNotEmpty()) append(" · "); append("心率 ${it.toInt()}") }
                    if (isEmpty()) append("仅记录专注时长")
                },
                color = PulseColors.textMuted,
                fontSize = 11.sp
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = TimeUtils.formatDurationHuman(session.activeDurationMs),
                color = PulseColors.textPrimary,
                fontFamily = SoraFamily,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(3.dp))
            MicroLabel(
                text = when {
                    session.status == "active" -> "进行中"
                    session.mode == "timer_only" -> if (session.avgFocus != null) "普通专注计时 · 专注力估算" else "普通专注计时"
                    session.avgHr != null -> "数据有效 ${(session.dataValidity.coerceIn(0f, 1f) * 100).toInt()}%"
                    else -> "未采集到生理数据"
                },
                color = when {
                    session.status == "active" -> PulseColors.mint
                    session.mode != "timer_only" && session.avgHr != null && session.dataValidity >= 0.5f -> PulseColors.mint
                    else -> PulseColors.textMuted
                },
                fontSize = 9
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = PulseColors.textMuted,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun CustomRangeDialog(
    initialFrom: Long?,
    initialTo: Long?,
    onDismiss: () -> Unit,
    onConfirm: (Long, Long) -> Unit
) {
    val todayEpoch = remember { TimeUtils.epochDay(System.currentTimeMillis()) }
    var fromText by remember {
        mutableStateOf(initialFrom?.let { LocalDate.ofEpochDay(it).format(DateTimeFormatter.ISO_LOCAL_DATE) } ?: "")
    }
    var toText by remember {
        mutableStateOf(initialTo?.let { LocalDate.ofEpochDay(it).format(DateTimeFormatter.ISO_LOCAL_DATE) } ?: "")
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PulseColors.inkElevated,
        title = {
            Text(
                text = "自定义日期范围",
                color = PulseColors.textPrimary,
                fontSize = 17.sp
            )
        },
        text = {
            Column {
                Text(
                    text = "输入起止日期（格式 YYYY-MM-DD），查看该范围内每日专注统计。",
                    color = PulseColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = fromText,
                    onValueChange = {
                        fromText = it.take(10)
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("开始日期 YYYY-MM-DD", color = PulseColors.textMuted, fontSize = 13.sp) },
                    textStyle = TextStyle(color = PulseColors.textPrimary, fontSize = 14.sp),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = dialogFieldColors()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = toText,
                    onValueChange = {
                        toText = it.take(10)
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("结束日期 YYYY-MM-DD", color = PulseColors.textMuted, fontSize = 13.sp) },
                    textStyle = TextStyle(color = PulseColors.textPrimary, fontSize = 14.sp),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = dialogFieldColors()
                )
                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(text = error!!, color = PulseColors.coral, fontSize = 11.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val fromDate = runCatching {
                    LocalDate.parse(fromText.trim(), DateTimeFormatter.ISO_LOCAL_DATE)
                }.getOrNull()
                val toDate = runCatching {
                    LocalDate.parse(toText.trim(), DateTimeFormatter.ISO_LOCAL_DATE)
                }.getOrNull()
                val validation = when {
                    fromDate == null || toDate == null -> "请输入正确日期，格式为 YYYY-MM-DD"
                    fromDate.isAfter(toDate) -> "开始日期不能晚于结束日期"
                    toDate.toEpochDay() > todayEpoch -> "结束日期不能晚于今天"
                    toDate.toEpochDay() - fromDate.toEpochDay() > 365 -> "范围不能超过 366 天"
                    else -> null
                }
                error = validation
                if (validation == null && fromDate != null && toDate != null) {
                    onConfirm(fromDate.toEpochDay(), toDate.toEpochDay())
                }
            }) {
                Text("确定", color = PulseColors.mint)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = PulseColors.textSecondary)
            }
        }
    )
}

@Composable
private fun dialogFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = PulseColors.surfaceTint,
    unfocusedContainerColor = PulseColors.surfaceTint,
    focusedIndicatorColor = PulseColors.mint.copy(alpha = 0.5f),
    unfocusedIndicatorColor = PulseColors.hairlineStrong,
    cursorColor = PulseColors.mint
)

private fun dailyLabels(stats: List<DailyFocusStat>): List<String> {
    val step = when {
        stats.size <= 7 -> 1
        stats.size <= 31 -> 7
        else -> (stats.size / 6).coerceAtLeast(1)
    }
    return stats.mapIndexed { index, stat ->
        val d = LocalDate.ofEpochDay(stat.epochDay)
        if (stats.size <= 7 || index == 0 || index == stats.lastIndex || index % step == 0) {
            "${d.monthValue}/${d.dayOfMonth}"
        } else {
            ""
        }
    }
}

private fun epochDayToMillis(day: Long): Long =
    LocalDate.ofEpochDay(day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

private fun formatShortDate(ts: Long): String {
    val d = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).toLocalDate()
    return "${d.monthValue}/${d.dayOfMonth}"
}

private fun formatDateText(epochDay: Long): String =
    LocalDate.ofEpochDay(epochDay).format(DateTimeFormatter.ISO_LOCAL_DATE)

private fun formatHourRange(hour: Int?): String {
    if (hour == null) return "暂无"
    val h = hour.coerceIn(0, 23)
    val start = h.toString().padStart(2, '0')
    val end = ((h + 1) % 24).toString().padStart(2, '0')
    return "${start}:00–${end}:00"
}

private fun formatCompactDuration(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalMin = safe / 60_000
    if (totalMin < 1) return "${safe / 1000}秒"
    val h = totalMin / 60
    val m = totalMin % 60
    return when {
        h > 0 && m > 0 -> "${h}时${m}分"
        h > 0 -> "${h}小时"
        else -> "${m}分钟"
    }
}

private fun focusDeltaText(delta: Float?): String {
    if (delta == null) return "—"
    val sign = if (delta > 0) "+" else ""
    return "较之前 $sign${String.format(Locale.US, "%.1f", delta)} 分"
}

/** distractionTrendDelta 单位为毫秒（最近 7 天日均 − 之前 7 天日均），按分钟/秒展示 */
private fun distractionDeltaText(delta: Float?): String {
    if (delta == null) return "—"
    val absMs = abs(delta)
    return when {
        absMs < 60_000f -> {
            val seconds = delta / 1000f
            val sign = if (seconds > 0) "+" else ""
            "较之前 $sign${String.format(Locale.US, "%.0f", seconds)} 秒"
        }
        else -> {
            val minutes = delta / 60_000f
            val sign = if (minutes > 0) "+" else ""
            "较之前 $sign${String.format(Locale.US, "%.1f", minutes)} 分钟"
        }
    }
}

private fun insightColor(kind: InsightKind): Color = when (kind) {
    InsightKind.POSITIVE -> PulseColors.mint
    InsightKind.WARNING -> PulseColors.coral
    InsightKind.NEUTRAL -> PulseColors.amber
    InsightKind.INSUFFICIENT -> PulseColors.textMuted
}

private fun insightKindLabel(kind: InsightKind): String = when (kind) {
    InsightKind.POSITIVE -> "积极"
    InsightKind.WARNING -> "提醒"
    InsightKind.NEUTRAL -> "中性"
    InsightKind.INSUFFICIENT -> "数据不足"
}
