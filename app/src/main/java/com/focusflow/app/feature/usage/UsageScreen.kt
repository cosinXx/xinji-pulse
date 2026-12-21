package com.focusflow.app.feature.usage

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.design.components.BarChart
import com.focusflow.app.design.components.EmptyState
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.IconButtonGhost
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PanelCornerCompact
import com.focusflow.app.design.components.PrimaryButton
import com.focusflow.app.design.components.SectionHeader
import com.focusflow.app.design.components.StatBlock
import com.focusflow.app.design.components.StatusPill
import com.focusflow.app.design.components.ThinProgress
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily
import com.focusflow.app.usage.AppCategory
import com.focusflow.app.usage.AppClassifier
import com.focusflow.app.usage.AppFocusAttribute
import com.focusflow.app.usage.UsageStatsRepository
import java.time.format.DateTimeFormatter

private val UsageDateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

/**
 * 应用使用分析页：基于 Android UsageStatsManager（需用户在系统设置中授予使用情况访问权限）。
 * 展示应用名称、图标、使用时长、新类别体系与独立专注属性、分心应用管理；
 * 不读取任何应用内隐私内容，所有设置仅保存在本机。
 */
@Composable
fun UsageScreen(vm: UsageViewModel, navController: NavController) {
    val state by vm.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    var categoryTarget by remember { mutableStateOf<UsageStatsRepository.AppUsageInfo?>(null) }
    var attributeTarget by remember { mutableStateOf<UsageStatsRepository.AppUsageInfo?>(null) }

    // 从系统设置授权返回后自动刷新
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
                MicroLabel("USAGE · 应用使用", color = PulseColors.mint.copy(alpha = 0.9f))
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "应用使用分析",
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "基于系统使用记录 · 今日数据统计今日 00:00 起 · 分心时长与次数仅统计专注模式开启期间 · 不读取应用内容",
            color = PulseColors.textSecondary,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )

        Spacer(Modifier.height(16.dp))

        // ── 授权状态卡 ──
        if (!state.hasAccess) {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(PulseColors.amber.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Shield, null, tint = PulseColors.amber, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "需要「使用情况访问权限」",
                            color = PulseColors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "这是 Android 的系统设置权限，普通弹窗无法授予。只统计应用使用时长与切换，不读取聊天内容或屏幕隐私。",
                            color = PulseColors.textSecondary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                PrimaryButton(
                    text = "去系统设置授权",
                    icon = Icons.Rounded.PhoneAndroid,
                    onClick = { vm.openUsageAccessSettings() },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "授权后返回本页会自动刷新；未授权时不会显示任何伪造的使用数据。",
                    color = PulseColors.textMuted,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
            }
        } else {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(PulseColors.mint.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Shield, null, tint = PulseColors.mint, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "已授权使用情况访问",
                            color = PulseColors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        MicroLabel("仅统计应用使用时长与切换，不读取应用内容", fontSize = 9)
                    }
                    StatusPill(text = "已授权", color = PulseColors.mint)
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ── 历史统计重算提示 ──
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 12.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Info,
                    contentDescription = null,
                    tint = PulseColors.amber,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "历史统计按当前分类与专注属性规则重新计算，修改会同时影响历史专注报告与分析页数据。",
                    color = PulseColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }

        Spacer(Modifier.height(22.dp))

        // ── 分心应用管理 ──
        SectionHeader(label = "DISTRACTION · 分心应用管理")
        Spacer(Modifier.height(10.dp))
        DistractionManagement(state = state, vm = vm)

        Spacer(Modifier.height(24.dp))

        // ── 最近一次专注期间的应用使用 ──
        SectionHeader(label = "LAST SESSION · 最近一次专注")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            val session = state.lastSession
            val summary = state.lastSessionUsage
            if (!state.hasAccess) {
                Text(
                    text = "授权使用情况访问权限后，可查看最近一次专注期间的应用使用与分心统计。",
                    color = PulseColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            } else if (session == null && state.lastSessionLoading) {
                Text("正在读取最近一次专注记录…", color = PulseColors.textMuted, fontSize = 12.sp)
            } else if (session == null) {
                EmptyState(
                    title = "还没有完成的专注记录",
                    hint = "完成一次专注后，这里会显示专注期间使用过的应用与分心时长",
                    icon = Icons.Rounded.PhoneAndroid
                )
            } else if (summary == null || state.lastSessionLoading) {
                Text("正在统计专注期间的应用使用…", color = PulseColors.textMuted, fontSize = 12.sp)
            } else if (summary.apps.isEmpty()) {
                EmptyState(
                    title = "这次专注期间没有记录到其他应用使用",
                    hint = "可能是一直停留在专注页面，或系统未保留事件记录",
                    icon = Icons.Rounded.PhoneAndroid
                )
            } else {
                Text(
                    text = TimeUtils.toLocalDateTime(session.startedAt).format(UsageDateTimeFormatter) +
                        " · 本次专注 ${TimeUtils.formatDurationHuman(session.activeDurationMs)}",
                    color = PulseColors.textSecondary,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(12.dp))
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
                val summaryRatio = summary.distractionRatio.coerceIn(0f, 1f)
                ThinProgress(
                    progress = summaryRatio,
                    modifier = Modifier.fillMaxWidth(),
                    color = PulseColors.coral
                )
                Spacer(Modifier.height(6.dp))
                MicroLabel("分心占比 ${(summaryRatio * 100).toInt()}%（分心应用时长 ÷ 应用使用时长，基于使用记录估算）", fontSize = 9)
                Spacer(Modifier.height(12.dp))
                val topApps = remember(summary.apps) { summary.apps.take(5) }
                topApps.forEach { app ->
                    key(app.packageName) {
                        AppUsageRow(
                            app = app,
                            settings = state.settings,
                            vm = vm,
                            compact = true,
                            onCategory = { categoryTarget = app },
                            onAttribute = { attributeTarget = app }
                        )
                    }
                }
                if (summary.apps.size > 5) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "仅显示前 5 个应用，完整排行见下方「今日应用使用排行」",
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        // ── 今日使用排行 ──
        SectionHeader(
            label = "TODAY · 今日应用使用排行",
            trailing = {
                if (state.hasAccess) {
                    MicroLabel("${state.todayUsage.size} 个应用", color = PulseColors.textMuted)
                }
            }
        )
        Spacer(Modifier.height(10.dp))
        if (!state.hasAccess) {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 8.dp) {
                EmptyState(
                    title = "尚未授权使用情况访问权限",
                    hint = "授权后显示今日各应用使用时长排名",
                    icon = Icons.Rounded.PhoneAndroid
                )
            }
        } else if (state.todayUsage.isEmpty()) {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 8.dp) {
                EmptyState(
                    title = if (state.loading) "正在读取今日使用数据…" else "今日暂无应用使用记录",
                    icon = Icons.Rounded.PhoneAndroid
                )
            }
        } else {
            val grouped = remember(state.todayUsage) { state.todayUsage.take(80).groupBy { it.category } }
            val ordered = remember(grouped) { AppCategory.entries.filter { grouped.containsKey(it) } }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ordered.forEach { category ->
                    key(category) {
                        val apps = grouped[category].orEmpty()
                        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 12.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = category.label,
                                    color = PulseColors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.width(8.dp))
                                MicroLabel("${apps.size} 个", color = PulseColors.textMuted)
                                Spacer(Modifier.weight(1f))
                                MicroLabel(
                                    TimeUtils.formatDurationHuman(apps.sumOf { it.totalMs }),
                                    color = PulseColors.textSecondary
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            apps.forEachIndexed { index, app ->
                                key(app.packageName) {
                                    AppUsageRow(
                                        app = app,
                                        settings = state.settings,
                                        vm = vm,
                                        compact = false,
                                        onCategory = { categoryTarget = app },
                                        onAttribute = { attributeTarget = app }
                                    )
                                    if (index != apps.lastIndex) {
                                        Spacer(Modifier.height(4.dp))
                                        Hairline()
                                        Spacer(Modifier.height(4.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "类别由系统按应用信息自动推断（标注「自动」），点击可手动修改或恢复自动；专注属性独立于类别，可分别设为专注应用/中性应用/分心应用/不参与统计。白名单应用优先于分心属性。所有设置仅保存在本机。",
                color = PulseColors.textMuted,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
        }
    }

    // ── 类别选择对话框 ──
    val catTarget = categoryTarget
    if (catTarget != null) {
        val current = state.settings.categoryOf(catTarget.packageName, catTarget.label)
        val isAuto = state.settings.isAutoCategory(catTarget.packageName)
        val autoCategory = AppClassifier.classify(catTarget.packageName, catTarget.label)
        AlertDialog(
            onDismissRequest = { categoryTarget = null },
            containerColor = PulseColors.inkElevated,
            title = {
                Text(
                    text = "选择「${catTarget.label}」的分类",
                    color = PulseColors.textPrimary,
                    fontSize = 16.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    MicroLabel(
                        text = if (isAuto) {
                            "当前为自动分类：${autoCategory?.label ?: "暂无法判断"}"
                        } else {
                            "当前为手动分类（优先级高于自动分类）"
                        },
                        color = PulseColors.textMuted
                    )
                    Spacer(Modifier.height(8.dp))
                    AppCategory.entries.forEach { category ->
                        key(category) {
                            val interaction = remember { MutableInteractionSource() }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(
                                        interactionSource = interaction,
                                        indication = null
                                    ) {
                                        vm.setCategory(catTarget.packageName, category)
                                        categoryTarget = null
                                    }
                                    .padding(vertical = 12.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = category.label,
                                    color = if (category == current) PulseColors.mint else PulseColors.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = if (category == current) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f)
                                )
                                if (category == current) {
                                    MicroLabel("当前", color = PulseColors.mint)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row {
                    if (!isAuto) {
                        TextButton(onClick = {
                            vm.clearCategory(catTarget.packageName)
                            categoryTarget = null
                        }) {
                            Text("恢复自动分类", color = PulseColors.textSecondary)
                        }
                    }
                    TextButton(onClick = { categoryTarget = null }) {
                        Text("关闭", color = PulseColors.textSecondary)
                    }
                }
            }
        )
    }

    // ── 专注属性选择对话框 ──
    val attrTarget = attributeTarget
    if (attrTarget != null) {
        val current = state.settings.focusAttributeOf(attrTarget.packageName, attrTarget.label)
        val isManual = state.settings.focusAttributes.containsKey(attrTarget.packageName)
        AlertDialog(
            onDismissRequest = { attributeTarget = null },
            containerColor = PulseColors.inkElevated,
            title = {
                Text(
                    text = "选择「${attrTarget.label}」的专注属性",
                    color = PulseColors.textPrimary,
                    fontSize = 16.sp
                )
            },
            text = {
                Column {
                    MicroLabel(
                        text = if (isManual) {
                            "当前为手动设置（优先于默认建议）"
                        } else {
                            "当前为默认建议（按类别推断）"
                        },
                        color = PulseColors.textMuted
                    )
                    Spacer(Modifier.height(8.dp))
                    AppFocusAttribute.entries.forEach { attribute ->
                        key(attribute) {
                            val interaction = remember { MutableInteractionSource() }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(
                                        interactionSource = interaction,
                                        indication = null
                                    ) {
                                        vm.setFocusAttribute(attrTarget.packageName, attribute)
                                        attributeTarget = null
                                    }
                                    .padding(vertical = 11.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = attribute.label,
                                        color = if (attribute == current) attributeColor(attribute) else PulseColors.textPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = if (attribute == current) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = attributeDescription(attribute),
                                        color = PulseColors.textMuted,
                                        fontSize = 10.sp
                                    )
                                }
                                if (attribute == current) {
                                    MicroLabel("当前", color = attributeColor(attribute))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "白名单应用优先于分心属性，不计为分心。",
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
            },
            confirmButton = {
                Row {
                    if (isManual) {
                        TextButton(onClick = {
                            vm.clearFocusAttribute(attrTarget.packageName)
                            attributeTarget = null
                        }) {
                            Text("恢复默认建议", color = PulseColors.textSecondary)
                        }
                    }
                    TextButton(onClick = { attributeTarget = null }) {
                        Text("关闭", color = PulseColors.textSecondary)
                    }
                }
            }
        )
    }
}

@Composable
private fun DistractionManagement(state: UsageViewModel.UiState, vm: UsageViewModel) {
    if (!state.hasAccess) {
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 8.dp) {
            EmptyState(
                title = "尚未授权使用情况访问权限",
                hint = "授权后统计专注期间的分心应用时长、次数与按小时分布",
                icon = Icons.Rounded.PhoneAndroid
            )
        }
        return
    }
    val report = state.distractionReport
    if (report == null) {
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 16.dp) {
            Text(
                text = if (state.loading) "正在统计今日专注期间的分心数据…" else "暂无法读取今日分心数据，请稍后重试",
                color = PulseColors.textMuted,
                fontSize = 12.sp
            )
        }
        return
    }
    val ratio = if (report.trackedTotalMs > 0L) {
        (report.totalDistractionMs.toFloat() / report.trackedTotalMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val ranked = remember(report) {
        report.apps
            .filter { it.distractionMs > 0L || it.enterCount > 0 }
            .sortedByDescending { it.distractionMs }
    }
    val topImpact = remember(report) { report.apps.maxByOrNull { it.distractionMs } }
    val topRanked = remember(ranked) { ranked.take(8) }

    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
        Row(modifier = Modifier.fillMaxWidth()) {
            StatBlock(
                label = "专注期间分心时长",
                value = TimeUtils.formatDurationHuman(report.totalDistractionMs),
                color = if (report.totalDistractionMs > 0L) PulseColors.coral else PulseColors.textMuted,
                valueSize = 20,
                modifier = Modifier.weight(1f)
            )
            StatBlock(
                label = "专注期间分心次数",
                value = "${report.distractionCount}",
                unit = "次",
                color = if (report.distractionCount > 0) PulseColors.coral else PulseColors.textMuted,
                valueSize = 20,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(10.dp))
        ThinProgress(
            progress = ratio,
            modifier = Modifier.fillMaxWidth(),
            color = PulseColors.coral
        )
        Spacer(Modifier.height(6.dp))
        MicroLabel(
            text = "分心占比 ${(ratio * 100).toInt()}%（专注期间分心时长 ÷ 专注期间应用使用总时长）",
            color = PulseColors.textMuted,
            fontSize = 9
        )
        Spacer(Modifier.height(3.dp))
        MicroLabel(
            text = "专注期间应用使用总时长 ${TimeUtils.formatDurationHuman(report.trackedTotalMs)}（不含「不参与统计」应用）",
            color = PulseColors.textMuted,
            fontSize = 9
        )

        Spacer(Modifier.height(14.dp))
        Hairline()
        Spacer(Modifier.height(12.dp))
        MicroLabel("分心应用排行", color = PulseColors.textSecondary, fontSize = 9)
        Spacer(Modifier.height(3.dp))
        MicroLabel("按专注期间分心时长从高到低，仅显示前 8 个", color = PulseColors.textMuted, fontSize = 9)
        Spacer(Modifier.height(6.dp))
        if (ranked.isEmpty()) {
            EmptyState(
                title = "今日专注期间暂无分心应用使用记录",
                hint = "可在下方应用列表中调整分类与专注属性",
                icon = Icons.Rounded.PhoneAndroid
            )
        } else {
            topRanked.forEachIndexed { index, app ->
                key(app.packageName) {
                    DistractionAppRow(app = app, vm = vm)
                    if (index != topRanked.lastIndex) {
                        Spacer(Modifier.height(4.dp))
                        Hairline()
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Hairline()
        Spacer(Modifier.height(12.dp))
        val hourly = report.hourlyDistractionMs
        val peakHour = hourly.indices.maxByOrNull { hourly[it] }?.takeIf { hourly[it] > 0L }
        MicroLabel(
            text = "按小时分布 · 分心时长（分钟）",
            color = PulseColors.textSecondary,
            fontSize = 9
        )
        if (peakHour != null) {
            Spacer(Modifier.height(3.dp))
            val peakStart = peakHour.toString().padStart(2, '0')
            val peakEnd = ((peakHour + 1) % 24).toString().padStart(2, '0')
            MicroLabel(
                text = "高峰时段 ${peakStart}:00–${peakEnd}:00（该小时分心时长最高）",
                color = PulseColors.textMuted,
                fontSize = 9
            )
        }
        Spacer(Modifier.height(8.dp))
        if (hourly.isEmpty() || hourly.all { it <= 0L }) {
            Text(
                text = "今日专注期间暂无分心时长记录",
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        } else {
            val values = remember(hourly) { hourly.map { it / 60_000f } }
            val labels = remember(hourly) {
                hourly.mapIndexed { index, _ -> if (index % 3 == 0) "${index}时" else "" }
            }
            val barFormatter = remember { { v: Float -> v.toInt().toString() } }
            BarChart(
                values = values,
                labels = labels,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp),
                barColor = PulseColors.coral,
                valueFormatter = barFormatter
            )
        }

        if (topImpact != null && topImpact.distractionMs > 0L) {
            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "最影响专注的应用",
                    color = PulseColors.textSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(0.8f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${topImpact.label} · 分心 ${TimeUtils.formatDurationHuman(topImpact.distractionMs)} · 进入 ${topImpact.enterCount} 次",
                    color = PulseColors.coral,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1.4f)
                )
            }
        }
    }
}

@Composable
private fun DistractionAppRow(app: UsageStatsRepository.DistractionAppStat, vm: UsageViewModel) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(vm = vm, packageName = app.packageName)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = app.label,
                color = PulseColors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "${app.category.label} · ${app.attribute.label}",
                color = PulseColors.textMuted,
                fontSize = 10.sp
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "分心 ${TimeUtils.formatDurationHuman(app.distractionMs)}",
                color = PulseColors.coral,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(2.dp))
            MicroLabel(
                text = "使用 ${TimeUtils.formatDurationHuman(app.totalMs)} · 进入 ${app.enterCount} 次",
                color = PulseColors.textMuted,
                fontSize = 9
            )
        }
    }
}

@Composable
private fun AppUsageRow(
    app: UsageStatsRepository.AppUsageInfo,
    settings: com.focusflow.app.usage.UsageSettings,
    vm: UsageViewModel,
    compact: Boolean,
    onCategory: () -> Unit,
    onAttribute: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(vm = vm, packageName = app.packageName)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = app.label,
                color = PulseColors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val isAuto = settings.isAutoCategory(app.packageName)
                TagChip(
                    text = "${app.category.label} · ${if (isAuto) "自动" else "手动"}",
                    color = if (isAuto) PulseColors.textSecondary else PulseColors.mint,
                    onClick = onCategory
                )
                Spacer(Modifier.width(6.dp))
                TagChip(
                    text = app.focusAttribute.label,
                    color = attributeColor(app.focusAttribute),
                    onClick = onAttribute
                )
            }
            if (!compact) {
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TagToggle(
                        text = "白名单",
                        active = app.isWhitelisted,
                        activeColor = PulseColors.mint,
                        onClick = { vm.setWhitelist(app.packageName, !app.isWhitelisted) }
                    )
                    Spacer(Modifier.width(6.dp))
                    MicroLabel(
                        text = if (app.isWhitelisted) "白名单优先，不计为分心" else "点击设为白名单",
                        color = PulseColors.textMuted,
                        fontSize = 8
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = TimeUtils.formatDurationHuman(app.totalMs),
            color = PulseColors.textSecondary,
            fontFamily = SoraFamily,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun TagChip(
    text: String,
    color: Color,
    onClick: () -> Unit
) {
    val shape = remember { RoundedCornerShape(6.dp) }
    Text(
        text = text,
        color = color,
        fontSize = 10.sp,
        maxLines = 1,
        modifier = Modifier
            .clip(shape)
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.30f), shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 7.dp, vertical = 5.dp)
    )
}

@Composable
private fun TagToggle(
    text: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    val shape = remember { RoundedCornerShape(6.dp) }
    Text(
        text = text,
        color = if (active) activeColor else PulseColors.textMuted,
        fontSize = 10.sp,
        modifier = Modifier
            .clip(shape)
            .background(if (active) activeColor.copy(alpha = 0.14f) else PulseColors.surfaceTint)
            .border(1.dp, if (active) activeColor.copy(alpha = 0.35f) else PulseColors.hairline, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 8.dp, vertical = 6.dp)
    )
}

@Composable
private fun AppIcon(vm: UsageViewModel, packageName: String) {
    val drawable = remember(packageName) { vm.iconOf(packageName) }
    val bitmap = remember(drawable) {
        runCatching { drawable?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull()
    }
    val painter = remember(bitmap) { bitmap?.let { BitmapPainter(it) } }
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(PulseColors.surfaceTint),
        contentAlignment = Alignment.Center
    ) {
        if (painter != null) {
            Image(
                painter = painter,
                contentDescription = null,
                modifier = Modifier.size(34.dp),
                contentScale = ContentScale.Fit
            )
        } else {
            Icon(
                Icons.Rounded.PhoneAndroid,
                contentDescription = null,
                tint = PulseColors.textMuted,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

private fun attributeColor(attribute: AppFocusAttribute): Color = when (attribute) {
    AppFocusAttribute.FOCUS -> PulseColors.mint
    AppFocusAttribute.NEUTRAL -> PulseColors.textSecondary
    AppFocusAttribute.DISTRACTION -> PulseColors.coral
    AppFocusAttribute.EXCLUDED -> PulseColors.textMuted
}

private fun attributeDescription(attribute: AppFocusAttribute): String = when (attribute) {
    AppFocusAttribute.FOCUS -> "专注类应用，不计为分心"
    AppFocusAttribute.NEUTRAL -> "正常使用，不计为分心"
    AppFocusAttribute.DISTRACTION -> "计入分心时长、分心次数与排行"
    AppFocusAttribute.EXCLUDED -> "不参与任何使用与分心统计"
}
