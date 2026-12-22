package com.focusflow.app.feature.home

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TrendingDown
import androidx.compose.material.icons.rounded.TrendingFlat
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.focusflow.app.algorithms.Availability
import com.focusflow.app.design.glass.GlassMaterial
import com.focusflow.app.design.glass.GlassQuality
import com.focusflow.app.design.glass.GlassTheme
import com.focusflow.app.design.glass.LiquidGlassBackdrop
import com.focusflow.app.algorithms.FocusResult
import com.focusflow.app.algorithms.MetricTrend
import com.focusflow.app.algorithms.StressResult
import com.focusflow.app.bluetooth.BleConnectionState
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.design.components.AnimatedNumber
import com.focusflow.app.design.components.BarChart
import com.focusflow.app.design.components.FocusSubMetricsRow
import com.focusflow.app.design.components.GhostButton
import com.focusflow.app.design.components.GradientStatusBar
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.IconButtonGhost
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.LiveHeartWaveform
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PrimaryButton
import com.focusflow.app.design.components.RingProgress
import com.focusflow.app.design.components.SectionHeader
import com.focusflow.app.design.components.StatusPill
import com.focusflow.app.design.components.sanitizeLegacyTerms
import com.focusflow.app.design.components.ThinProgress
import com.focusflow.app.design.components.focusSubScores
import com.focusflow.app.design.theme.MonoFamily
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily
import com.focusflow.app.timer.StudyMode
import com.focusflow.app.timer.StudySessionManager
import com.focusflow.app.timer.StudySessionManager.StudyStatus
import com.focusflow.app.timer.StudyState
import com.focusflow.app.timer.StudyUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    navController: NavController
) {
    val studyState by vm.studyState.collectAsStateWithLifecycle()
    val ui by vm.studyUi.collectAsStateWithLifecycle()
    val live by vm.liveMetrics.collectAsStateWithLifecycle()
    val baseline by vm.baseline.collectAsStateWithLifecycle()
    val conn by vm.connectionStatus.collectAsStateWithLifecycle()
    val lastReading by vm.lastReading.collectAsStateWithLifecycle()
    val todayCompletedMs by vm.todayCompletedMs.collectAsStateWithLifecycle()
    val overview by vm.todayOverview.collectAsStateWithLifecycle()
    val weeklyStats by vm.weeklyStats.collectAsStateWithLifecycle()
    val lastSession by vm.lastSession.collectAsStateWithLifecycle()
    val pinnedDate by vm.pinnedImportantDate.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()

    val connected = conn.state == BleConnectionState.CONNECTED
    val studying = studyState.status == StudyStatus.RUNNING
    val paused = studyState.status == StudyStatus.PAUSED
    val activeMode = if (studyState.status != StudyStatus.IDLE) studyState.mode else null

    // 心率趋势：由真实 BLE 读数在 UI 侧累积的迷你窗口（仅在收到新读数时更新，不随重组重复分配）
    val hrHistory = remember { mutableStateListOf<Pair<Long, Int>>() }
    var hrTrend by remember { mutableStateOf<List<Float>>(emptyList()) }
    LaunchedEffect(lastReading) {
        val reading = lastReading ?: return@LaunchedEffect
        if (hrHistory.isEmpty() || hrHistory.last().first != reading.timestamp) {
            hrHistory.add(reading.timestamp to reading.bpm)
            while (hrHistory.size > 90) hrHistory.removeAt(0)
            hrTrend = hrHistory.map { it.second.toFloat() }
        }
    }

    // 首页主卡：左右滑动的模式卡片（0 = 生理监测，1 = 普通计时）
    val initialPage = remember { if (connected) 0 else 1 }
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { 2 })
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val selectedMode = activeMode ?: if (pagerState.currentPage == 0) StudyMode.PHYSIOLOGY else StudyMode.TIMER_ONLY
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activeMode) {
        if (activeMode != null) {
            notice = null
            val target = if (activeMode == StudyMode.PHYSIOLOGY) 0 else 1
            if (pagerState.currentPage != target) pagerState.animateScrollToPage(target)
        }
    }
    LaunchedEffect(pagerState.currentPage) { notice = null }

    // 设备刚连接且尚未开始会话时自动展示生理监测卡
    var wasConnected by remember { mutableStateOf(connected) }
    LaunchedEffect(connected) {
        if (connected && !wasConnected && activeMode == null) {
            scope.launch { pagerState.animateScrollToPage(0) }
        }
        wasConnected = connected
    }
    // 普通计时进行中查看生理监测卡且设备已连接：原地升级为生理监测
    LaunchedEffect(activeMode, pagerState.currentPage, connected) {
        if (activeMode == StudyMode.TIMER_ONLY && pagerState.currentPage == 0 && connected) {
            vm.enablePhysiologyForSession { msg -> notice = msg }
        }
    }

    val onEnd: () -> Unit = remember(navController, vm) {
        { vm.endStudy { id -> if (id != null) navController.navigate("report/$id") } }
    }
    // 导航回调只创建一次，避免每次重组生成新 lambda 破坏子组件跳过重组
    val onOpenDevice: () -> Unit = remember(navController) { { navController.navigate("device") } }
    val onOpenProfile: () -> Unit = remember(navController) { { navController.navigate("profile") } }
    val onOpenTiming: () -> Unit = remember(navController) { { navController.navigate("timing") } }
    val onOpenUsage: () -> Unit = remember(navController) { { navController.navigate("usage") } }
    val onOpenAlerts: () -> Unit = remember(navController) { { navController.navigate("alerts") } }
    val onOpenLab: () -> Unit = remember(navController) { { navController.navigate("lab") } }
    val onOpenReport: (Long) -> Unit = remember(navController) { { id -> navController.navigate("report/$id") } }
    val onOpenPhysiology: () -> Unit = remember(navController) { { navController.navigate("physiology") } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 12.dp, bottom = com.focusflow.app.design.components.MainScreenBottomSpace + 20.dp)
    ) {
        HomeTopBar(
            conn = conn,
            onOpenDevice = onOpenDevice,
            onOpenProfile = onOpenProfile
        )

        // ── 首页顶部定制倒计时：仅在「重要日期」中长按定制后显示，未定制时不显示任何内容 ──
        val pinned = pinnedDate
        if (pinned != null) {
            Spacer(Modifier.height(10.dp))
            PinnedDateBanner(
                title = pinned.title,
                targetEpochDay = pinned.targetEpochDay,
                onClick = onOpenTiming
            )
            Spacer(Modifier.height(12.dp))
        } else {
            Spacer(Modifier.height(14.dp))
        }

        HomeGreetingHeader()

        Spacer(Modifier.height(14.dp))

        // ── 模式与实时状态卡：分段控件只负责切换「生理监测 / 普通计时」说明卡，不自动开始计时 ──
        ModeSegmentedControl(
            selectedIndex = pagerState.currentPage,
            onSelect = { index ->
                notice = null
                scope.launch {
                    pagerState.animateScrollToPage(index)
                    // 普通计时进行中切到生理监测：已连接则立即升级，未连接给出引导提示
                    if (index == 0 && activeMode == StudyMode.TIMER_ONLY) {
                        vm.enablePhysiologyForSession { msg -> notice = msg }
                    }
                }
            }
        )
        Spacer(Modifier.height(8.dp))

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .height(416.dp),
            pageSpacing = 12.dp
        ) { page ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // 在 layer 阶段读取 Pager 偏移：滑动时只更新变换，不触发页面内容重组
                        val offset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue
                        val scale = 1f - (offset * 0.06f).coerceIn(0f, 0.06f)
                        scaleX = scale
                        scaleY = scale
                        alpha = 1f - (offset * 0.34f).coerceIn(0f, 0.34f)
                        translationY = offset * 8.dp.toPx()
                    }
            ) {
                if (page == 0) {
                    PhysiologyModeCard(
                        ui = ui,
                        studying = studying,
                        paused = paused,
                        studyState = studyState,
                        connected = connected,
                        lastReading = lastReading,
                        hrTrend = hrTrend,
                        stress = live?.stress,
                        focus = live?.let { snap ->
                            snap.focus.takeIf { it.score != null } ?: snap.behaviorFocus
                        },
                        behaviorFocus = live?.behaviorFocus,
                        baseline = baseline,
                        onFocusClick = onOpenTiming,
                        onOpenPhysiology = onOpenPhysiology,
                        onConnectDevice = onOpenDevice
                    )
                } else {
                    TimerModeCard(
                        studying = studying,
                        paused = paused,
                        studyState = studyState,
                        activePhysiology = activeMode == StudyMode.PHYSIOLOGY,
                        connected = connected
                    )
                }
            }
        }

        // ── 「开始专注」主操作：紧随模式卡，首屏直达，绝不沉底 ──
        Spacer(Modifier.height(12.dp))
        if (notice != null) {
            Text(
                text = notice!!,
                color = PulseColors.amber,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
            Spacer(Modifier.height(8.dp))
        }
        HomeActionBar(
            selectedMode = selectedMode,
            connected = connected,
            studying = studying,
            paused = paused,
            onStart = {
                notice = null
                vm.start(selectedMode) { msg -> notice = msg }
            },
            onPause = { vm.pause() },
            onResume = { vm.resume() },
            onEnd = onEnd,
            onConnectDevice = onOpenDevice
        )

        // 开始专注后自动进入专注工作台（专注页），首页只做「开始入口」；
        // 仅在「刚开始」时跳转，恢复已进行中的会话不跳转
        var wasStudying by remember { mutableStateOf(studying) }
        LaunchedEffect(studying) {
            if (studying && !wasStudying) {
                navController.navigate("timing") { launchSingleTop = true }
            }
            wasStudying = studying
        }

        Spacer(Modifier.height(22.dp))

        val currentElapsed = if (studying) studyState.elapsedMs(System.currentTimeMillis()) else 0L
        HomeDailySummarySection(
            todayCompletedMs = todayCompletedMs,
            currentElapsed = currentElapsed,
            overview = overview,
            lastSession = lastSession,
            onOpenProfile = onOpenProfile,
            onOpenReport = onOpenReport
        )

        Spacer(Modifier.height(22.dp))

        HomeWeeklyFocusSection(weeklyStats = weeklyStats)

        // ── 工具入口：应用使用分析 / 提醒设置 / 算法实验室 ──
        Spacer(Modifier.height(22.dp))
        SectionHeader(label = "TOOLS · 工具")
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ToolCard(
                icon = Icons.Rounded.PhoneAndroid,
                label = "应用使用分析",
                onClick = onOpenUsage,
                modifier = Modifier.weight(1f)
            )
            ToolCard(
                icon = Icons.Rounded.NotificationsActive,
                label = "提醒设置",
                onClick = onOpenAlerts,
                modifier = Modifier.weight(1f)
            )
            ToolCard(
                icon = Icons.Rounded.Science,
                label = "算法实验室",
                onClick = onOpenLab,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(22.dp))
        Text(
            text = "专注力是根据连续专注、有效专注时长与分心控制等行为信号估算的 0–100 分表现；生理状态仅作自我觉察参考，均不用于医学诊断。",
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun HomeTopBar(
    conn: com.focusflow.app.bluetooth.BleConnectionStatus,
    onOpenDevice: () -> Unit,
    onOpenProfile: () -> Unit
) {
    val connected = conn.state == BleConnectionState.CONNECTED
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "心迹",
                color = PulseColors.textPrimary,
                fontFamily = SoraFamily,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.width(7.dp))
            MicroLabel("PULSE", color = PulseColors.mint, fontSize = 10)
        }
        Spacer(Modifier.weight(1f))
        StatusPill(
            text = when {
                connected -> conn.device?.displayName?.take(9) ?: "已连接"
                conn.state == BleConnectionState.CONNECTING || conn.state == BleConnectionState.RECONNECTING -> "连接中"
                conn.state == BleConnectionState.FAILED -> "连接失败"
                else -> "未连接"
            },
            color = if (connected) PulseColors.mint else PulseColors.textSecondary,
            icon = Icons.Rounded.Bluetooth,
            onClick = onOpenDevice
        )
        Spacer(Modifier.width(6.dp))
        IconButtonGhost(
            icon = Icons.Rounded.Settings,
            contentDescription = "设置",
            onClick = onOpenProfile,
            size = 36.dp
        )
    }
}

@Composable
private fun HomeGreetingHeader() {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom
    ) {
        Text(
            text = "${TimeUtils.greeting(now)}。",
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 23.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.5).sp,
            lineHeight = 27.sp
        )
        Spacer(Modifier.weight(1f))
        MicroLabel(TimeUtils.formatDateHeader(now), color = PulseColors.textMuted)
    }
}

@Composable
private fun HomeActionBar(
    selectedMode: StudyMode,
    connected: Boolean,
    studying: Boolean,
    paused: Boolean,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onEnd: () -> Unit,
    onConnectDevice: () -> Unit
) {
    val accent = PulseColors.mint
    when {
        !studying && !paused -> {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton(
                    text = when {
                        selectedMode == StudyMode.TIMER_ONLY -> "开始计时"
                        connected -> "开始专注"
                        else -> "连接设备后开始"
                    },
                    enabled = selectedMode == StudyMode.TIMER_ONLY || connected,
                    icon = Icons.Rounded.PlayArrow,
                    color = accent,
                    onClick = onStart,
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                )
                if (selectedMode == StudyMode.PHYSIOLOGY && !connected) {
                    Spacer(Modifier.width(8.dp))
                    GhostButton(
                        text = "去连接",
                        icon = Icons.Rounded.Bluetooth,
                        tint = PulseColors.mint,
                        onClick = onConnectDevice
                    )
                }
            }
            Spacer(Modifier.height(7.dp))
            Text(
                text = if (selectedMode == StudyMode.TIMER_ONLY) {
                    "点击「开始计时」后自动进入专注页并开始计时；只记录专注时长，不采集心率。专注中连接心率设备后会自动升级为生理监测。"
                } else {
                    "点击「开始专注」后自动进入专注页并开始生理监测；采集真实心率与 HRV，并基于行为数据估算专注力。"
                },
                color = PulseColors.textMuted,
                fontSize = 10.sp,
                lineHeight = 15.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        studying -> Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton(
                text = "暂停",
                icon = Icons.Rounded.Pause,
                color = accent,
                onClick = onPause,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
            )
            Spacer(Modifier.width(10.dp))
            GhostButton(
                text = "结束",
                icon = Icons.Rounded.Stop,
                onClick = onEnd
            )
        }
        else -> Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton(
                text = if (selectedMode == StudyMode.TIMER_ONLY) "继续计时" else "继续专注",
                icon = Icons.Rounded.PlayArrow,
                color = accent,
                onClick = onResume,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
            )
            Spacer(Modifier.width(10.dp))
            GhostButton(
                text = "结束",
                icon = Icons.Rounded.Stop,
                onClick = onEnd
            )
        }
    }
}

@Composable
private fun HomeDailySummarySection(
    todayCompletedMs: Long,
    currentElapsed: Long,
    overview: com.focusflow.app.analytics.TodayOverview?,
    lastSession: com.focusflow.app.data.db.StudySessionEntity?,
    onOpenProfile: () -> Unit,
    onOpenReport: (Long) -> Unit
) {
    val todayMs = maxOf(todayCompletedMs, overview?.focusMs ?: 0L) + currentElapsed
    val goalMs = overview?.goalMs
    val goalRatio = if (goalMs != null && goalMs > 0) (todayMs.toFloat() / goalMs).coerceAtLeast(0f) else 0f
    val goalRemainingMs = goalMs?.let { (it - todayMs).coerceAtLeast(0L) } ?: 0L

    SectionHeader(label = "TODAY · 今日累计与目标")
    Spacer(Modifier.height(10.dp))
    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp, contentPadding = 18.dp) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                MicroLabel("今日累计专注时长", color = PulseColors.textSecondary)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = TimeUtils.formatDurationHuman(todayMs),
                    color = PulseColors.mint,
                    fontFamily = SoraFamily,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.6).sp,
                    lineHeight = 36.sp
                )
                Spacer(Modifier.height(8.dp))
                if (goalMs != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MicroLabel("目标 ${TimeUtils.formatDurationHuman(goalMs)}", color = PulseColors.textMuted, fontSize = 9)
                        Spacer(Modifier.width(10.dp))
                        MicroLabel(
                            text = if (goalRemainingMs > 0) "还差 ${TimeUtils.formatDurationHuman(goalRemainingMs)}" else "已达成",
                            color = if (goalRemainingMs > 0) PulseColors.amber else PulseColors.mint,
                            fontSize = 9
                        )
                    }
                }
            }
            Spacer(Modifier.width(16.dp))
            val ringColors = remember(goalRatio >= 1f) {
                if (goalRatio >= 1f) {
                    listOf(PulseColors.mint, PulseColors.mintDeep)
                } else {
                    listOf(PulseColors.mintDeep, PulseColors.mint)
                }
            }
            RingProgress(
                progress = goalRatio,
                modifier = Modifier.size(104.dp),
                colors = ringColors
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (goalMs != null) {
                        AnimatedNumber(
                            value = (goalRatio * 100).toInt().coerceAtMost(999),
                            color = if (goalRatio >= 1f) PulseColors.mint else PulseColors.textPrimary,
                            fontSize = 22,
                            letterSpacing = (-0.4).sp,
                            format = { "$it%" }
                        )
                        Spacer(Modifier.height(2.dp))
                        MicroLabel("目标完成", color = PulseColors.textMuted, fontSize = 8)
                    } else {
                        Text(
                            text = "—",
                            color = PulseColors.textMuted,
                            fontFamily = SoraFamily,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        MicroLabel("未设目标", color = PulseColors.textMuted, fontSize = 8)
                    }
                }
            }
        }
        if (goalMs == null) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onOpenProfile() },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "未设置专注目标（今日累计目标，可选）",
                    color = PulseColors.textMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
                MicroLabel("去设置", color = PulseColors.mint, fontSize = 9)
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = PulseColors.mint,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        val last = lastSession
        if (last != null) {
            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onOpenReport(last.id) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                MicroLabel("上次专注", color = PulseColors.textMuted, fontSize = 9)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = TimeUtils.formatDurationHuman(last.activeDurationMs),
                    color = PulseColors.textSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
                MicroLabel("查看报告", color = PulseColors.textMuted, fontSize = 9)
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = PulseColors.textMuted,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun HomeWeeklyFocusSection(weeklyStats: List<com.focusflow.app.analytics.DailyStat>) {
    if (weeklyStats.none { it.totalMs > 0L }) return
    SectionHeader(label = "WEEK · 本周专注趋势")
    Spacer(Modifier.height(10.dp))
    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
        val values = remember(weeklyStats) { weeklyStats.map { it.totalMs / 60_000f } }
        val labels = remember(weeklyStats) {
            weeklyStats.map { stat ->
                val dow = ((java.time.LocalDate.ofEpochDay(stat.epochDay).dayOfWeek.value - 1) % 7)
                WeekDayLabels[dow]
            }
        }
        val minutesFormatter = remember { { v: Float -> "${v.toInt()}m" } }
        BarChart(
            values = values,
            labels = labels,
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
            barColor = PulseColors.mint,
            valueFormatter = minutesFormatter
        )
    }
    Spacer(Modifier.height(22.dp))
}

/** 首页顶部定制倒计时横幅：长按重要日期定制后显示「距离 XXX 还有 N 天」 */
@Composable
private fun PinnedDateBanner(
    title: String,
    targetEpochDay: Long,
    onClick: () -> Unit
) {
    val days = TimeUtils.daysUntil(targetEpochDay)
    InkPanel(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 18.dp,
        contentPadding = 14.dp,
        onClick = onClick
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.Timer,
                contentDescription = null,
                tint = PulseColors.amber,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = when {
                        days > 0L -> "距离「$title」还有 $days 天"
                        days == 0L -> "「$title」就是今天"
                        else -> "「$title」已过去 ${-days} 天"
                    },
                    color = PulseColors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                MicroLabel(
                    text = "${TimeUtils.formatEpochDay(targetEpochDay)} · 点击查看时间工具",
                    color = PulseColors.textMuted,
                    fontSize = 9
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "查看重要日期",
                tint = PulseColors.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * 学习模式分段控件：两个可点击的模式标签（生理监测 / 普通计时），
 * 点击或左右滑动模式卡都能切换；专注进行中也可切换查看，
 * 切换到生理监测且设备已连接时会把当前会话原地升级为生理监测。
 */
@Composable
private fun ModeSegmentedControl(
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val options = remember { listOf("生理监测" to Icons.Rounded.Favorite, "普通专注计时" to Icons.Rounded.Timer) }
    val itemShape = remember { RoundedCornerShape(10.dp) }
    val safeIndex = selectedIndex.coerceIn(0, 1)
    // 进度只在绘制阶段读取：透镜药丸连续滑向目标项，不触发整块重组
    val pillProgress = androidx.compose.animation.core.animateFloatAsState(
        targetValue = safeIndex.toFloat(),
        animationSpec = com.focusflow.app.design.PulseMotion.springSnappy(),
        label = "segPill"
    )
    val quality = GlassTheme.quality
    val isLight = PulseColors.isLight
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { boxSize = it }
            .drawBehind {
                // 轨道：参考 GlassTabs 的中性半透明底（不做玻璃，只承载滑动透镜）
                drawRoundRect(
                    color = if (isLight) Color.Black.copy(alpha = 0.05f) else Color.White.copy(alpha = 0.08f),
                    cornerRadius = CornerRadius(14.dp.toPx())
                )
            }
    ) {
        // 滑动透镜药丸：参考 GlassTravelLens，清晰玻璃折射背景 + 品牌色调 + 边缘光照
        if (boxSize.width > 0 && boxSize.height > 0) {
            val padPx = with(density) { 4.dp.toPx() }
            val gapPx = with(density) { 4.dp.toPx() }
            val pillW = ((boxSize.width - padPx * 2f - gapPx) / 2f).coerceAtLeast(1f)
            val pillH = (boxSize.height - padPx * 2f).coerceAtLeast(1f)
            Box(
                modifier = Modifier
                    .offset { IntOffset(padPx.roundToInt(), padPx.roundToInt()) }
                    .size(with(density) { pillW.toDp() }, with(density) { pillH.toDp() })
                    .graphicsLayer { translationX = pillProgress.value * (pillW + gapPx) }
            ) {
                LiquidGlassBackdrop(
                    modifier = Modifier.matchParentSize(),
                    cornerRadius = 10.dp,
                    material = GlassMaterial.Clear,
                    tintColor = PulseColors.mint,
                    tintAlpha = when (quality) {
                        GlassQuality.FULL -> if (isLight) 0.22f else 0.26f
                        GlassQuality.LITE -> 0.90f
                        else -> if (isLight) 0.28f else 0.32f
                    },
                    refraction = 0.72f,
                    dispersion = 0.12f,
                    blur = 0.dp,
                    saturation = 1.35f,
                    strength = 1f
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEachIndexed { index, (label, icon) ->
                key(index, label) {
                    val active = index == safeIndex
                    val contentColor by androidx.compose.animation.animateColorAsState(
                        targetValue = if (active) PulseColors.mint else PulseColors.textSecondary,
                        animationSpec = com.focusflow.app.design.PulseMotion.tweenStandard(),
                        label = "segFg"
                    )
                    val interaction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(itemShape)
                            .clickable(
                                interactionSource = interaction,
                                indication = null
                            ) { onSelect(index) }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = label,
                            color = contentColor,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** 首页叠加卡片 0：连接设备 · 生理监测模式（实时心率波形 + 实时动态压力估算 + 本次专注时长） */
@Composable
private fun PhysiologyModeCard(
    ui: StudyUiState,
    studying: Boolean,
    paused: Boolean,
    studyState: StudySessionManager.StudySessionState,
    connected: Boolean,
    lastReading: com.focusflow.app.algorithms.HrReading?,
    hrTrend: List<Float>,
    stress: StressResult?,
    focus: FocusResult? = null,
    behaviorFocus: FocusResult? = null,
    baseline: com.focusflow.app.algorithms.BaselineProfile? = null,
    onFocusClick: (() -> Unit)? = null,
    onOpenPhysiology: (() -> Unit)? = null,
    onConnectDevice: (() -> Unit)? = null
) {
    val hrFresh = lastReading?.let { System.currentTimeMillis() - it.timestamp <= StudySessionManager.HR_FRESH_MS } == true
    val hrValue = if (connected && hrFresh) lastReading?.bpm else null
    val stressAvailable = stress?.availability == Availability.AVAILABLE && stress.score != null
    val stressColor = when {
        !stressAvailable -> PulseColors.textMuted
        (stress?.score ?: 0) >= 70 -> PulseColors.coral
        (stress?.score ?: 0) >= 45 -> PulseColors.amber
        else -> PulseColors.mint
    }

    InkPanel(
        modifier = Modifier.fillMaxSize(),
        cornerRadius = PanelCorner,
        contentPadding = 16.dp,
        onClick = onOpenPhysiology
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = PulseColors.mint, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            MicroLabel("PHYSIOLOGY · 生理监测", color = PulseColors.mint.copy(alpha = 0.9f))
            Spacer(Modifier.weight(1f))
            StatusPill(text = ui.label, color = stateColor(ui.state))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = ui.detail,
            color = PulseColors.textMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(Modifier.height(10.dp))
        // ── 实时心率 + 全宽动态波形 ──
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    Icons.Rounded.Favorite,
                    contentDescription = null,
                    tint = if (hrValue != null) PulseColors.coral else PulseColors.textMuted,
                    modifier = Modifier.size(12.dp)
                )
                Spacer(Modifier.width(5.dp))
                Column {
                    MicroLabel("HEART RATE · 实时心率", color = PulseColors.textSecondary, fontSize = 9)
                    Spacer(Modifier.height(2.dp))
                    MicroLabel(
                        text = baseline?.restingHr?.let { "静息基线 ${it.toInt()} BPM" } ?: "静息基线未建立",
                        color = PulseColors.textMuted,
                        fontSize = 8
                    )
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                if (hrValue != null) {
                    AnimatedNumber(
                        value = hrValue,
                        color = PulseColors.coral,
                        fontSize = 30,
                        letterSpacing = (-0.8).sp
                    )
                } else {
                    Text(
                        text = "—",
                        color = PulseColors.textMuted,
                        fontFamily = SoraFamily,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.width(4.dp))
                MicroLabel("BPM", modifier = Modifier.padding(bottom = 5.dp), fontSize = 9)
            }
        }
        Spacer(Modifier.height(4.dp))
        LiveHeartWaveform(
            values = hrTrend,
            color = PulseColors.coral,
            active = connected && hrFresh && hrTrend.isNotEmpty(),
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
        )

        Spacer(Modifier.height(10.dp))
        Hairline()
        Spacer(Modifier.height(10.dp))

        // ── 实时动态压力估算（真实 StressEstimator 输出，不伪造数据） ──
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MicroLabel("STRESS · 实时压力估算", color = PulseColors.textSecondary, fontSize = 9)
            Spacer(Modifier.weight(1f))
            if (stressAvailable && stress != null) {
                TrendTag(stress.trend, color = stressColor)
            } else if (ui.state == StudyState.CALIBRATING) {
                MicroLabel(
                    text = "校准 ${(ui.calibrationProgress.coerceIn(0f, 1f) * 100).toInt()}%",
                    color = PulseColors.mint,
                    fontSize = 9
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.Bottom) {
                if (stressAvailable && stress?.score != null) {
                    AnimatedNumber(
                        value = stress.score ?: 0,
                        color = stressColor,
                        fontSize = 32,
                        letterSpacing = (-0.8).sp
                    )
                    Spacer(Modifier.width(4.dp))
                    MicroLabel("/ 100", modifier = Modifier.padding(bottom = 5.dp), fontSize = 9)
                    Spacer(Modifier.width(8.dp))
                    StatusPill(
                        text = stress.level,
                        color = stressColor,
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                } else {
                    Text(
                        text = "—",
                        color = PulseColors.textMuted,
                        fontFamily = SoraFamily,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusPill(
                        text = stress?.level ?: "未开始",
                        color = PulseColors.textSecondary,
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                if (stressAvailable && stress != null) {
                    MicroLabel(
                        text = "可信度 ${(stress.confidence.coerceIn(0f, 1f) * 100).toInt()}%",
                        color = PulseColors.textMuted,
                        fontSize = 9
                    )
                    Spacer(Modifier.height(4.dp))
                    GradientStatusBar(
                        value = stress.confidence.coerceIn(0f, 1f),
                        modifier = Modifier.width(76.dp)
                    )
                } else if (ui.state == StudyState.CALIBRATING) {
                    MicroLabel("基线校准中", color = PulseColors.mint, fontSize = 9)
                    Spacer(Modifier.height(4.dp))
                    GradientStatusBar(
                        value = ui.calibrationProgress.coerceIn(0f, 1f),
                        modifier = Modifier.width(76.dp)
                    )
                } else {
                    MicroLabel("等待真实数据", color = PulseColors.textMuted, fontSize = 9)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        ThinProgress(
            progress = when {
                stressAvailable && stress?.score != null -> (stress.score ?: 0) / 100f
                ui.state == StudyState.CALIBRATING -> ui.calibrationProgress.coerceIn(0f, 1f)
                else -> 0f
            },
            modifier = Modifier.fillMaxWidth(),
            color = if (stressAvailable) stressColor else PulseColors.mint,
            height = 4.dp
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = stress?.reason?.takeIf { it.isNotBlank() }?.let(::sanitizeLegacyTerms)
                ?: if (ui.state == StudyState.CALIBRATING) {
                    "初始校准 ${(ui.calibrationProgress.coerceIn(0f, 1f) * 100).toInt()}% · 需要连续真实心率约 3 分钟"
                } else {
                    "连接心率设备并开始专注后，实时展示压力分数、趋势与可信度"
                },
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        // ── 专注力（始终占位：未出结果前显示动态「专注力正在检测中」） ──
        Spacer(Modifier.height(8.dp))
        val focusAvailable = focus != null && focus.availability == Availability.AVAILABLE && focus.score != null
        val focusInteraction = remember { MutableInteractionSource() }
        val focusRowModifier = remember(onFocusClick, focusInteraction) {
            if (onFocusClick != null) {
                Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = focusInteraction,
                        indication = null,
                        onClick = onFocusClick
                    )
            } else {
                Modifier.fillMaxWidth()
            }
        }
        Row(
            modifier = focusRowModifier,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MicroLabel(
                "FOCUS · 专注力",
                color = PulseColors.textSecondary,
                fontSize = 9
            )
            Spacer(Modifier.weight(1f))
            if (focusAvailable && focus != null) {
                val focusColor = when {
                    (focus.score ?: 0) >= 75 -> PulseColors.mint
                    (focus.score ?: 0) >= 50 -> PulseColors.amber
                    else -> PulseColors.coral
                }
                AnimatedNumber(
                    value = focus.score ?: 0,
                    color = focusColor,
                    fontSize = 20,
                    letterSpacing = (-0.5).sp
                )
                Spacer(Modifier.width(4.dp))
                MicroLabel("/ 100", modifier = Modifier.padding(bottom = 2.dp), fontSize = 9)
                Spacer(Modifier.width(6.dp))
                StatusPill(
                    text = focus.level.ifBlank { "—" },
                    color = focusColor,
                    modifier = Modifier.padding(bottom = 1.dp)
                )
            } else {
                FocusDetectingBadge()
            }
            if (onFocusClick != null) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = "查看专注详情",
                    tint = PulseColors.textMuted,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        if (!focusAvailable && focus?.reason?.isNotBlank() == true) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = sanitizeLegacyTerms(focus?.reason ?: ""),
                color = PulseColors.textMuted,
                fontSize = 9.sp,
                lineHeight = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        // 专注力分项：连续专注 / 有效专注 / 分心控制（与专注页、算法实验室一致）
        val (continuityScore, durationScore, distractionScore) = remember(behaviorFocus) {
            focusSubScores(behaviorFocus)
        }
        if (focusAvailable && (continuityScore != null || durationScore != null || distractionScore != null)) {
            Spacer(Modifier.height(8.dp))
            FocusSubMetricsRow(
                continuity = continuityScore,
                duration = durationScore,
                distraction = distractionScore
            )
        }

        Spacer(Modifier.weight(1f))
        Hairline()
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                MicroLabel("本次专注", color = PulseColors.textSecondary, fontSize = 9)
                Spacer(Modifier.height(2.dp))
                LiveStopwatchText(
                    studyState = studyState,
                    color = if (studying || paused) PulseColors.textPrimary else PulseColors.textMuted
                )
            }
            when {
                paused -> MicroLabel("已暂停 ${TimeUtils.formatDurationHuman(studyState.pausedMs(System.currentTimeMillis()))}", color = PulseColors.amber)
                studying && studyState.mode == StudyMode.TIMER_ONLY -> {
                    if (connected) {
                        MicroLabel("正在开启生理监测…", color = PulseColors.mint)
                    } else {
                        Text(
                            text = "去连接开启生理监测 ›",
                            color = PulseColors.mint,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onConnectDevice?.invoke() }
                        )
                    }
                }
                studying -> MicroLabel(
                    text = if (ui.monitoringPhysiology) "生理监测进行中" else "未进行生理监测",
                    color = if (ui.monitoringPhysiology) PulseColors.mint else PulseColors.amber
                )
                else -> MicroLabel(if (connected) "点击查看心理检测" else "连接设备后开始", color = PulseColors.textMuted)
            }
        }
    }
}

/** 专注力检测中的动态占位：呼吸圆点 + 文案，动画仅在绘制阶段驱动（不触发重组） */
@Composable
private fun FocusDetectingBadge() {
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
                .size(6.dp)
                .graphicsLayer { alpha = pulse.value }
                .background(PulseColors.mint, CircleShape)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "专注力正在检测中…",
            color = PulseColors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

/** 首页叠加卡片 1：不连接设备 · 普通计时模式（状态 + 本次专注时长） */
@Composable
private fun TimerModeCard(
    studying: Boolean,
    paused: Boolean,
    studyState: StudySessionManager.StudySessionState,
    activePhysiology: Boolean,
    connected: Boolean
) {
    val timerActive = studying || paused
    val accent = if (activePhysiology) PulseColors.mint else PulseColors.amber
    InkPanel(modifier = Modifier.fillMaxSize(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Timer, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            MicroLabel("TIMER · 专注计时", color = accent.copy(alpha = 0.95f))
            Spacer(Modifier.weight(1f))
            StatusPill(
                text = when {
                    activePhysiology && paused -> "已暂停"
                    activePhysiology -> "生理监测中"
                    paused -> "已暂停"
                    studying -> "计时中"
                    else -> "不监测生理"
                },
                color = if (activePhysiology) PulseColors.mint else if (timerActive) PulseColors.amber else PulseColors.textSecondary
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "普通专注计时",
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = when {
                activePhysiology -> "本次会话已开启生理监测：持续采集心率与 HRV，并生成压力与专注力估算；本页仅显示时长信息。"
                connected -> "只记录专注时长，不采集心率；已连接心率设备，可在上方切换到「生理监测」随时开启心率与压力采集。"
                else -> "只记录专注时长，不采集心率、不生成生理与专注估算，也不会触发未专注、压力或断连提醒。"
            },
            color = PulseColors.textMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Spacer(Modifier.height(14.dp))
        Hairline()
        Spacer(Modifier.height(12.dp))
        TimerInfoRow(label = "记录内容", value = if (activePhysiology) "专注时长与生理数据" else "专注时长与暂停时长")
        Spacer(Modifier.height(10.dp))
        TimerInfoRow(label = "生理与专注估算", value = if (activePhysiology) "已开启" else if (connected) "已关闭（可切换开启）" else "已关闭（不采集心率）")
        Spacer(Modifier.height(10.dp))
        TimerInfoRow(label = "分心与压力提醒", value = if (activePhysiology) "已开启" else "已关闭")
        Spacer(Modifier.weight(1f))
        Hairline()
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                MicroLabel("本次专注", color = PulseColors.textSecondary, fontSize = 9)
                Spacer(Modifier.height(2.dp))
                LiveStopwatchText(
                    studyState = studyState,
                    color = if (timerActive) PulseColors.textPrimary else PulseColors.textMuted
                )
            }
            when {
                paused -> MicroLabel("已暂停 ${TimeUtils.formatDurationHuman(studyState.pausedMs(System.currentTimeMillis()))}", color = PulseColors.amber)
                studying && activePhysiology -> MicroLabel("生理监测进行中", color = PulseColors.mint)
                studying -> MicroLabel("普通专注计时进行中", color = PulseColors.amber)
                else -> MicroLabel("准备好后开始计时", color = PulseColors.textMuted)
            }
        }
    }
}

@Composable
private fun TimerInfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MicroLabel(label, color = PulseColors.textMuted, fontSize = 9)
        Spacer(Modifier.weight(1f))
        Text(
            text = value,
            color = PulseColors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

/** 独立秒表子组件：仅在专注进行中每秒刷新自身，空闲/暂停时零轮询、零重组 */
@Composable
private fun LiveStopwatchText(
    studyState: StudySessionManager.StudySessionState,
    color: Color
) {
    val running = studyState.status == StudyStatus.RUNNING
    val now by produceState(System.currentTimeMillis(), running) {
        value = System.currentTimeMillis()
        while (running) {
            delay(1000)
            value = System.currentTimeMillis()
        }
    }
    Text(
        text = TimeUtils.formatStopwatch(studyState.elapsedMs(now)),
        color = color,
        fontFamily = MonoFamily,
        fontSize = 30.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 1.sp
    )
}

@Composable
private fun ToolCard(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    InkPanel(
        modifier = modifier,
        cornerRadius = 18.dp,
        contentPadding = 12.dp,
        onClick = onClick
    ) {
        Icon(icon, contentDescription = null, tint = PulseColors.mint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            color = PulseColors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun stateColor(state: StudyState): Color = when (state) {
    StudyState.MONITORING -> PulseColors.mint
    StudyState.CALIBRATING, StudyState.CONNECTED_NO_DATA -> PulseColors.amber
    StudyState.PAUSED -> PulseColors.amber
    StudyState.DATA_INTERRUPTED, StudyState.ERROR -> PulseColors.coral
    StudyState.FINISHED -> PulseColors.mint
    StudyState.CONNECTING -> PulseColors.mint
    StudyState.DISCONNECTED -> PulseColors.textMuted
}

private val WeekDayLabels = listOf("一", "二", "三", "四", "五", "六", "日")

@Composable
private fun TrendTag(trend: MetricTrend, color: Color) {
    val (icon: ImageVector, label: String) = when (trend) {
        MetricTrend.RISING -> Icons.Rounded.TrendingUp to "上升"
        MetricTrend.FALLING -> Icons.Rounded.TrendingDown to "下降"
        MetricTrend.STABLE -> Icons.Rounded.TrendingFlat to "平稳"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(3.dp))
        Text(text = label, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}
