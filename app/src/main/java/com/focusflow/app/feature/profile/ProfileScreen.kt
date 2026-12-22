package com.focusflow.app.feature.profile

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.focusflow.app.bluetooth.BlePermissions
import com.focusflow.app.core.BackgroundPermissions
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.design.components.GhostButton
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PageHeader
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PanelCornerCompact
import com.focusflow.app.design.components.SectionHeader
import com.focusflow.app.design.components.SegmentedTabs
import com.focusflow.app.design.components.StatBlock
import com.focusflow.app.design.theme.PulseColors
import java.time.format.DateTimeFormatter

private val ProfileGoalPresets = listOf(0, 60, 120, 240, 480)
private val ProfileDialogPresets = listOf(120, 240, 480, 720)
private val ProfileGenderValues = listOf("male", "female", "other")
private val ProfileGenderLabels = listOf("男", "女", "不便透露")
private val ProfileThemeModes = listOf("system", "dark", "light")
private val ProfileThemeLabels = listOf("跟随系统", "暗色 · 夜航", "亮色 · 晨间")
private val ProfileGlassModes = listOf("full", "balanced", "lite")
private val ProfileGlassLabels = listOf("完整玻璃", "均衡", "轻量")
private val ProfileDateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

@Composable
fun ProfileScreen(
    vm: ProfileViewModel,
    onReplayOnboarding: () -> Unit = {},
    onOpenUsage: () -> Unit = {},
    onOpenAlerts: () -> Unit = {},
    onOpenLab: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenDonate: () -> Unit = {},
    onOpenTerms: () -> Unit = {}
) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val restingUi by vm.restingBaselineUi.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var permissionTick by remember { mutableIntStateOf(0) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showGoalDialog by remember { mutableStateOf(false) }

    // 从系统设置授权返回后刷新权限状态
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hasBle = remember(permissionTick) {
        BlePermissions.hasScanPermission(context) && BlePermissions.hasConnectPermission(context)
    }
    val hasNotif = remember(permissionTick) { BlePermissions.hasNotificationPermission(context) }
    val hasUsage = remember(permissionTick) { vm.hasUsageAccess() }
    val hasBatteryIgnored = remember(permissionTick) { BackgroundPermissions.isIgnoringBatteryOptimizations(context) }
    val missingRuntime = remember(permissionTick) {
        BlePermissions.allRequestablePermissions().filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionTick++
        vm.refreshStats()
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
            eyebrow = "SETTINGS",
            title = "我的",
            subtitle = "专注目标 · 权限 · 外观 · 数据与关于"
        )

        if (message != null) {
            Spacer(Modifier.height(14.dp))
            InkPanel(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = PanelCornerCompact,
                contentPadding = 14.dp,
                onClick = { vm.consumeMessage() }
            ) {
                Text(message!!, color = PulseColors.mint, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }

        // ── 专注目标 ──
        Spacer(Modifier.height(22.dp))
        SectionHeader(label = "FOCUS GOAL · 专注目标")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(PulseColors.surfaceTint)
                    .border(1.dp, PulseColors.hairline, RoundedCornerShape(14.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { showGoalDialog = true }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    MicroLabel("今日累计专注目标", color = PulseColors.textSecondary)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = formatGoal(prefs.dailyGoalMinutes),
                        color = if (prefs.dailyGoalMinutes > 0) PulseColors.mint else PulseColors.textSecondary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "统计今日累计专注时长，不是单次专注时长；点击自定义小时与分钟（10–1440 分钟，最长 24 小时）。",
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                MicroLabel("修改", color = PulseColors.mint)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProfileGoalPresets.forEach { min ->
                    val selected = prefs.dailyGoalMinutes == min
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (selected) PulseColors.mint.copy(alpha = 0.16f) else PulseColors.surfaceTint
                            )
                            .border(
                                1.dp,
                                if (selected) PulseColors.mint.copy(alpha = 0.4f) else PulseColors.hairline,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { vm.setDailyGoal(min) }
                            .padding(horizontal = 4.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = when {
                                min == 0 -> "不设"
                                else -> "${min / 60} 小时"
                            },
                            color = if (selected) PulseColors.mint else PulseColors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "目标完全可选：不设置时首页不显示目标进度，也不影响任何功能；快捷档位为 1–4 小时，其他时长点击上方「修改」自定义小时与分钟。",
                color = PulseColors.textMuted,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
        }

        // ── 个人基础信息（用于算法个体化校准） ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "PROFILE · 个人基础信息（算法校准）")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            var ageInput by remember(prefs.userAge) { mutableStateOf(prefs.userAge?.toString() ?: "") }
            val parsedAge = ageInput.toIntOrNull()
            val ageValid = ageInput.isBlank() || (parsedAge != null && parsedAge in 10..100)
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MicroLabel("年龄", color = PulseColors.textSecondary)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "用于估算最大心率并温和校正疲劳累积",
                        color = PulseColors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.width(12.dp))
                OutlinedTextField(
                    value = ageInput,
                    onValueChange = { raw ->
                        val filtered = raw.filter { it.isDigit() }.take(3)
                        ageInput = filtered
                        val age = filtered.toIntOrNull()
                        when {
                            filtered.isBlank() -> vm.setUserAge(null)
                            age != null && age in 10..100 -> vm.setUserAge(age)
                        }
                    },
                    modifier = Modifier.width(96.dp),
                    placeholder = { Text("未填", color = PulseColors.textMuted, fontSize = 12.sp) },
                    singleLine = true,
                    isError = !ageValid,
                    textStyle = TextStyle(color = PulseColors.textPrimary, fontSize = 14.sp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(12.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = PulseColors.surfaceTint,
                        unfocusedContainerColor = PulseColors.surfaceTint,
                        focusedIndicatorColor = PulseColors.mint.copy(alpha = 0.5f),
                        unfocusedIndicatorColor = PulseColors.hairlineStrong,
                        cursorColor = PulseColors.mint
                    )
                )
            }
            if (!ageValid) {
                Spacer(Modifier.height(4.dp))
                Text("年龄需为 10–100 之间的整数", color = PulseColors.coral, fontSize = 10.sp)
            }
            Spacer(Modifier.height(12.dp))
            MicroLabel("性别", color = PulseColors.textSecondary)
            Spacer(Modifier.height(6.dp))
            val genderIndex = ProfileGenderValues.indexOf(prefs.userGender).takeIf { it >= 0 } ?: 2
            SegmentedTabs(
                options = ProfileGenderLabels,
                selectedIndex = genderIndex,
                onSelected = { vm.setUserGender(ProfileGenderValues[it]) },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "完全可选，仅保存在本机：年龄用于 Tanaka 公式估算最大心率（208 − 0.7 × 年龄）并温和校正疲劳累积速度；性别仅在小样本阶段提供静息心率先验，真实个人基线建立后由实测数据主导。",
                color = PulseColors.textMuted,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
        }

        // ── 提醒设置 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "ALERTS · 提醒设置")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            SettingsRow(
                title = "提醒设置",
                subtitle = "通知、震动、声音与场景提醒开关，以及冷却时间与提醒阈值",
                onClick = onOpenAlerts
            )
        }

        // ── 工具与实验 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "TOOLS · 工具与实验")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            SettingsRow(
                title = "手机使用分析",
                subtitle = "应用分类、专注属性、分心应用管理与使用统计",
                onClick = onOpenUsage
            )
            Hairline(modifier = Modifier.padding(vertical = 6.dp))
            SettingsRow(
                title = "算法实验室",
                subtitle = "用大白话看懂专注力、压力、疲劳怎么算出来，以及数据质量",
                onClick = onOpenLab
            )
        }

        // ── 权限管理 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "PERMISSIONS · 权限管理")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            PermissionRow("蓝牙 / 附近设备（连接运动手环）", hasBle)
            Spacer(Modifier.height(10.dp))
            PermissionRow("通知（前台服务与提醒）", hasNotif)
            Spacer(Modifier.height(10.dp))
            PermissionRow("使用情况访问（分心识别与使用分析）", hasUsage)
            Spacer(Modifier.height(10.dp))
            PermissionRow("忽略电池优化（允许后台持续运行）", hasBatteryIgnored)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "心率全部来自你连接的运动手环，不需要手机本体传感器权限。使用情况访问权限需在系统设置中手动授予；未授权时无法分析分心应用，不影响计时与专注记录。仅统计应用使用时长与切换次数等元数据，不读取聊天内容、密码或屏幕内容。所有权限仅在本机使用。",
                color = PulseColors.textMuted,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                GhostButton(
                    text = if (missingRuntime.isEmpty()) "检查权限状态" else "重新授权",
                    onClick = {
                        if (missingRuntime.isEmpty()) {
                            permissionTick++
                        } else {
                            launcher.launch(missingRuntime.toTypedArray())
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                GhostButton(
                    text = "应用设置",
                    onClick = { openAppSettings(context) },
                    modifier = Modifier.weight(1f)
                )
            }
            if (!hasUsage) {
                Spacer(Modifier.height(10.dp))
                GhostButton(
                    text = "授权使用情况访问",
                    tint = PulseColors.mint,
                    onClick = { vm.openUsageAccessSettings() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (!hasBatteryIgnored) {
                Spacer(Modifier.height(10.dp))
                GhostButton(
                    text = "允许后台持续运行（忽略电池优化）",
                    tint = PulseColors.mint,
                    onClick = { BackgroundPermissions.openBatteryOptimizationSettings(context) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(10.dp))
            GhostButton(
                text = "去开启自启动 / 后台运行（厂商设置）",
                tint = PulseColors.mint,
                onClick = { BackgroundPermissions.openAutoStartSettings(context) },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "分心控制需要实时检测正在使用的应用，建议同时开启「忽略电池优化」与「自启动 / 后台运行」，避免系统在息屏或切到后台时清理应用导致监测中断。",
                color = PulseColors.textMuted,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
        }

        // ── 外观与性能 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "APPEARANCE · 外观与性能")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            MicroLabel("主题外观", color = PulseColors.textSecondary)
            Spacer(Modifier.height(10.dp))
            SegmentedTabs(
                options = ProfileThemeLabels,
                selectedIndex = ProfileThemeModes.indexOf(prefs.themeMode).coerceAtLeast(0),
                onSelected = { vm.setThemeMode(ProfileThemeModes[it]) },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = when (prefs.themeMode) {
                    "light" -> "亮色主题：浅色纸感背景 + 深墨文字，适合白天与强光环境；图表与玻璃浮层同步适配。"
                    "dark" -> "暗色主题：深墨背景 + 薄荷荧光主色，适合夜间与长时间专注使用。"
                    else -> "跟随系统：自动匹配手机的深色/浅色外观设置，无需手动切换。"
                },
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(18.dp))
            MicroLabel("液态玻璃效果档位", color = PulseColors.textSecondary)
            Spacer(Modifier.height(10.dp))
            SegmentedTabs(
                options = ProfileGlassLabels,
                selectedIndex = ProfileGlassModes.indexOf(prefs.glassMode).coerceAtLeast(0),
                onSelected = { vm.setGlassMode(ProfileGlassModes[it]) },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = when (prefs.glassMode) {
                    "full" -> "完整液态玻璃：仅底部导航、分段开关与操作按钮实时折射背景并带倒角高光、边缘色散与磨砂；内容卡片保持实色高可读，不发光不挡字。"
                    "lite" -> "轻量：底部导航、分段开关与操作按钮改为不透明平面色块，不启用背景折射着色器，最省电、最流畅；内容卡片同样保持实色。"
                    else -> "均衡：默认档位，底部导航、分段开关与操作按钮实时折射背景并带柔和倒角高光与磨砂，色散与强度更克制；内容卡片保持实色高可读。"
                },
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 17.sp
            )
        }

        // ── 生理基线 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "BASELINE · 生理基线")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            Row(modifier = Modifier.fillMaxWidth()) {
                StatBlock(
                    label = "静息心率",
                    value = prefs.baselineRestingHr?.let { "${it.toInt()}" } ?: "—",
                    unit = "BPM",
                    color = if (prefs.baselineRestingHr != null) PulseColors.coral else PulseColors.textMuted,
                    valueSize = 24,
                    modifier = Modifier.weight(1f)
                )
                StatBlock(
                    label = "HRV 基线",
                    value = prefs.baselineHrvRmssd?.let { "${it.toInt()}" } ?: "—",
                    unit = "ms",
                    color = if (prefs.baselineHrvRmssd != null) PulseColors.mint else PulseColors.textMuted,
                    valueSize = 24,
                    modifier = Modifier.weight(1f)
                )
                StatBlock(
                    label = "已采集",
                    value = "${stats.hrSamples}",
                    unit = "次",
                    color = PulseColors.textPrimary,
                    valueSize = 24,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = if (prefs.baselineRestingHr != null) {
                    "最近更新：${TimeUtils.toLocalDateTime(prefs.baselineUpdatedAt).format(ProfileDateTimeFormatter)} · 基于 ${prefs.baselineSampleCount} 次有效采样统计（20 分位数，抗极端值）"
                } else {
                    "尚未建立基线：至少需要 30 次有效心率采样（约连接设备 30 秒以上并持续采集）。基线建立前生理状态显示「暂不可评估」。"
                },
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(14.dp))
            GhostButton(text = "重新计算基线", onClick = { vm.recomputeBaseline() })
            Spacer(Modifier.height(16.dp))
            MicroLabel("规范静息基线（≥${restingUi.requiredSessions} 次独立 5 分钟静息会话）", color = PulseColors.textSecondary)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "已完成 ${restingUi.sessionCount.coerceAtMost(restingUi.requiredSessions)}/${restingUi.requiredSessions} 次规范静息会话" +
                    if (restingUi.sessionCount >= restingUi.requiredSessions) " · 个体基线已生效" else " · 还需 ${(restingUi.requiredSessions - restingUi.sessionCount).coerceAtLeast(0)} 次",
                color = if (restingUi.sessionCount >= restingUi.requiredSessions) PulseColors.mint else PulseColors.textPrimary,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            if (restingUi.collecting) {
                Spacer(Modifier.height(8.dp))
                val elapsedSec = (restingUi.elapsedMs / 1000L).toInt()
                val requiredSec = (restingUi.requiredMs / 1000L).toInt()
                Text(
                    text = "采集进度 ${(restingUi.progress * 100f).toInt()}% · 已 $elapsedSec 秒 / 需 $requiredSec 秒" +
                        if (restingUi.collectingValid) "" else " · 尚未收到有效 RR/IBI",
                    color = PulseColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 17.sp
                )
            }
            if (restingUi.message.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = restingUi.message,
                    color = PulseColors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 17.sp
                )
            }
            Spacer(Modifier.height(12.dp))
            if (restingUi.collecting) {
                GhostButton(
                    text = "取消静息采集",
                    tint = PulseColors.coral,
                    onClick = { vm.cancelRestingBaselineCapture() }
                )
            } else {
                GhostButton(
                    text = "开始 5 分钟静息采集",
                    tint = PulseColors.mint,
                    onClick = { vm.startRestingBaselineCapture() }
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "采集期间请静坐放松、保持设备贴合；需要设备提供带时间戳的 RR/IBI 间期。有效心搏比例或数据覆盖不足的会话不会被保存（不伪造基线），单次会话最长采集 10 分钟。",
                color = PulseColors.textMuted,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
        }

        // ── 算法校准 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "CALIBRATION · 算法校准")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            Row(modifier = Modifier.fillMaxWidth()) {
                StatBlock(
                    label = "专注力偏置",
                    value = formatBias(prefs.focusBias),
                    unit = "分",
                    color = PulseColors.mint,
                    valueSize = 24,
                    modifier = Modifier.weight(1f)
                )
                StatBlock(
                    label = "压力偏置",
                    value = formatBias(prefs.stressBias),
                    unit = "分",
                    color = PulseColors.amber,
                    valueSize = 24,
                    modifier = Modifier.weight(1f)
                )
                StatBlock(
                    label = "反馈次数",
                    value = "${stats.calibrationCount}",
                    unit = "次",
                    color = PulseColors.textPrimary,
                    valueSize = 24,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "每次自习结束后填写主观感受，系统按 30% 步长平滑微调偏置（范围 ±10 分）。专注力与压力趋势均为算法估算，非医学诊断。",
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(12.dp))
            GhostButton(text = "重置校准偏置", onClick = { vm.resetCalibration() })
        }

        // ── 数据与隐私 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "DATA · 数据与隐私")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            Text(
                text = "所有数据仅保存在本机（Room 数据库 + DataStore），不要求注册账号、不联网上传。你可以随时导出 JSON 备份，或一键清空全部本地数据。",
                color = PulseColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostButton(text = "导出 JSON", onClick = { vm.exportData() })
                GhostButton(
                    text = "清空全部数据",
                    tint = PulseColors.coral,
                    onClick = { showClearConfirm = true }
                )
            }
        }

        // ── 关于 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "ABOUT · 关于")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            SettingsRow(
                title = "用户协议与隐私政策",
                subtitle = "查看当前生效的协议全文、数据与隐私说明与免责声明（只读）",
                onClick = onOpenTerms
            )
            Hairline(modifier = Modifier.padding(vertical = 6.dp))
            SettingsRow(
                title = "关于应用",
                subtitle = "版本信息、核心功能、权限用途、隐私政策与开源组件",
                onClick = onOpenAbout
            )
            Hairline(modifier = Modifier.padding(vertical = 6.dp))
            SettingsRow(
                title = "请作者喝奶茶",
                subtitle = "完全免费开源，赞赏不会解锁任何额外功能",
                onClick = onOpenDonate
            )
            Hairline(modifier = Modifier.padding(vertical = 6.dp))
            SettingsRow(
                title = "重新查看开屏引导",
                subtitle = "再次查看品牌定位、权限说明与今日专注目标设置",
                onClick = onReplayOnboarding
            )
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = PulseColors.inkElevated,
            title = { Text("清空全部数据？", color = PulseColors.textPrimary, fontSize = 17.sp) },
            text = {
                Text(
                    "将删除本机全部心率采样、自习记录、计时历史、重要日期、已保存设备与算法校准数据，操作不可恢复。",
                    color = PulseColors.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearAllData()
                    showClearConfirm = false
                }) { Text("确认清空", color = PulseColors.coral) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("取消", color = PulseColors.textSecondary)
                }
            }
        )
    }

    if (showGoalDialog) {
        DailyGoalDialog(
            current = prefs.dailyGoalMinutes,
            onDismiss = { showGoalDialog = false },
            onSave = { minutes ->
                vm.setDailyGoal(minutes)
                showGoalDialog = false
            }
        )
    }
}

@Composable
private fun DailyGoalDialog(
    current: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit
) {
    var hourInput by remember {
        mutableStateOf(
            when {
                current <= 0 -> ""
                current >= 60 -> (current / 60).toString()
                else -> "0"
            }
        )
    }
    var minuteInput by remember {
        mutableStateOf(if (current > 0) (current % 60).toString() else "")
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PulseColors.inkElevated,
        title = { Text("今日累计专注目标", color = PulseColors.textPrimary, fontSize = 17.sp) },
        text = {
            Column {
                Text(
                    text = "设置今日累计专注时长目标，支持自定义小时与分钟，总时长范围 10–1440 分钟（最长 24 小时）。统计的是今日累计专注时长，不是单次专注时长。",
                    color = PulseColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = hourInput,
                        onValueChange = { v ->
                            hourInput = v.filter { it.isDigit() }.take(2)
                            error = null
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text("小时", color = PulseColors.textMuted, fontSize = 12.sp) },
                        placeholder = { Text("0", color = PulseColors.textMuted, fontSize = 13.sp) },
                        textStyle = TextStyle(color = PulseColors.textPrimary, fontSize = 14.sp),
                        singleLine = true,
                        isError = error != null,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = PulseColors.surfaceTint,
                            unfocusedContainerColor = PulseColors.surfaceTint,
                            focusedIndicatorColor = PulseColors.mint.copy(alpha = 0.5f),
                            unfocusedIndicatorColor = PulseColors.hairlineStrong,
                            cursorColor = PulseColors.mint
                        )
                    )
                    OutlinedTextField(
                        value = minuteInput,
                        onValueChange = { v ->
                            minuteInput = v.filter { it.isDigit() }.take(2)
                            error = null
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text("分钟", color = PulseColors.textMuted, fontSize = 12.sp) },
                        placeholder = { Text("0", color = PulseColors.textMuted, fontSize = 13.sp) },
                        textStyle = TextStyle(color = PulseColors.textPrimary, fontSize = 14.sp),
                        singleLine = true,
                        isError = error != null,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = PulseColors.surfaceTint,
                            unfocusedContainerColor = PulseColors.surfaceTint,
                            focusedIndicatorColor = PulseColors.mint.copy(alpha = 0.5f),
                            unfocusedIndicatorColor = PulseColors.hairlineStrong,
                            cursorColor = PulseColors.mint
                        )
                    )
                }
                if (error != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(error!!, color = PulseColors.coral, fontSize = 11.sp)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ProfileDialogPresets.forEach { min ->
                        val selected = hourInput == (min / 60).toString() && minuteInput == "0"
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) PulseColors.mint.copy(alpha = 0.16f) else PulseColors.surfaceTint
                                )
                                .border(
                                    1.dp,
                                    if (selected) PulseColors.mint.copy(alpha = 0.4f) else PulseColors.hairline,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    hourInput = (min / 60).toString()
                                    minuteInput = "0"
                                    error = null
                                }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${min / 60} 小时",
                                color = if (selected) PulseColors.mint else PulseColors.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val h = hourInput.trim()
                val m = minuteInput.trim()
                if (h.isEmpty() && m.isEmpty()) {
                    error = "请输入小时或分钟数"
                    return@TextButton
                }
                val hh = if (h.isEmpty()) 0 else h.toIntOrNull()
                val mm = if (m.isEmpty()) 0 else m.toIntOrNull()
                when {
                    hh == null || mm == null -> error = "请输入整数小时与分钟"
                    mm !in 0..59 -> error = "分钟需在 0–59 之间"
                    else -> {
                        val total = hh * 60 + mm
                        if (total !in com.focusflow.app.algorithms.StudyProgress.MIN_DAILY_GOAL_MINUTES..com.focusflow.app.algorithms.StudyProgress.MAX_DAILY_GOAL_MINUTES) {
                            error = "总时长需在 10–1440 分钟之间（最长 24 小时，当前 $total 分钟）"
                        } else {
                            onSave(total)
                        }
                    }
                }
            }) { Text("保存", color = PulseColors.mint) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onSave(0) }) {
                    Text("不设目标", color = PulseColors.textSecondary)
                }
                TextButton(onClick = onDismiss) {
                    Text("取消", color = PulseColors.textSecondary)
                }
            }
        }
    )
}

@Composable
private fun SettingsRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = PulseColors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = PulseColors.textMuted,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (granted) PulseColors.mint else PulseColors.amber)
        )
        Spacer(Modifier.width(10.dp))
        Text(label, color = PulseColors.textSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(
            text = if (granted) "已授权" else "未授权",
            color = if (granted) PulseColors.mint else PulseColors.amber,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

private fun formatBias(v: Float): String {
    val rounded = (v * 10).toInt() / 10f
    return if (rounded > 0) "+$rounded" else "$rounded"
}

private fun formatGoal(minutes: Int): String = when {
    minutes <= 0 -> "未设置"
    minutes < 60 -> "$minutes 分钟"
    minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
}

private fun openAppSettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
