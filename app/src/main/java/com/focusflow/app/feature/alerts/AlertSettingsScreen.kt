package com.focusflow.app.feature.alerts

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
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.focusflow.app.bluetooth.BlePermissions
import com.focusflow.app.design.components.GhostButton
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.IconButtonGhost
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PanelCornerCompact
import com.focusflow.app.design.components.PrimaryButton
import com.focusflow.app.design.components.SectionHeader
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily

private val CooldownOptions = listOf(60 to "1 分钟", 120 to "2 分钟", 300 to "5 分钟", 600 to "10 分钟")
private val StressThresholdOptions = listOf(55 to "55", 65 to "65", 75 to "75")
private val DistractionSecondsOptions = listOf(15 to "15 秒", 30 to "30 秒", 60 to "1 分钟")
private val LowFocusThresholdOptions = listOf(35 to "35", 45 to "45", 55 to "55")
private val LowFocusSecondsOptions = listOf(15 to "15 秒", 30 to "30 秒", 60 to "1 分钟")
private val LongStudyOptions = listOf(60 to "60 分钟", 90 to "90 分钟", 120 to "120 分钟")

@Composable
fun AlertSettingsScreen(vm: AlertSettingsViewModel, navController: NavController) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var permissionTick by remember { mutableIntStateOf(0) }
    val hasNotif = remember(permissionTick) { BlePermissions.hasNotificationPermission(context) }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { permissionTick++ }

    // 从系统设置返回后刷新通知权限状态
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionTick++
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
                MicroLabel("ALERT CENTER · 提醒中心", color = PulseColors.mint.copy(alpha = 0.9f))
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "提醒设置",
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "按场景选择通知 / 震动 / 声音；提醒仅用于自我觉察参考，不构成疾病判断",
                    color = PulseColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // 通知权限状态
        if (!hasNotif) {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.NotificationsActive, null, tint = PulseColors.amber, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("通知权限未授权", color = PulseColors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Android 13 及以上需要通知权限才能显示提醒通知；未授权时通知不会生效（震动与声音仍可独立使用）。",
                            color = PulseColors.textSecondary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    text = "授予通知权限",
                    icon = Icons.Rounded.NotificationsActive,
                    onClick = {
                        BlePermissions.notificationPermission()?.let { notifLauncher.launch(it) } ?: run { permissionTick++ }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(16.dp))
        }

        // 提醒方式
        SectionHeader(label = "DELIVERY · 提醒方式")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            ToggleRow(
                title = "通知",
                subtitle = if (hasNotif) "在通知栏显示提醒（可组合震动/声音）；开启通知同步的手环/手表也会收到通知并震动" else "通知权限未授权，当前不会弹出通知",
                checked = s.notify,
                enabled = hasNotif,
                onCheckedChange = { vm.setNotify(it) }
            )
            Hairline()
            ToggleRow(
                title = "震动",
                subtitle = "手机按节奏震动提示（手环震动需同时开启通知 + 系统通知同步）",
                checked = s.vibrate,
                onCheckedChange = { vm.setVibrate(it) }
            )
            Hairline()
            ToggleRow(
                title = "声音",
                subtitle = "播放系统通知提示音",
                checked = s.sound,
                onCheckedChange = { vm.setSound(it) }
            )
            Hairline()
            ToggleRow(
                title = "一键暂停全部提醒",
                subtitle = "暂停期间不发送任何提醒，事件仍会记录在自习时间轴",
                checked = s.paused,
                onCheckedChange = { vm.setPaused(it) },
                activeColor = PulseColors.amber
            )
            Spacer(Modifier.height(12.dp))
            GhostButton(
                text = "发送测试提醒",
                icon = Icons.Rounded.NotificationsActive,
                onClick = { vm.testAlert() }
            )
        }

        Spacer(Modifier.height(24.dp))

        // 提醒场景
        SectionHeader(label = "SCENARIOS · 提醒场景")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            ToggleRow(
                title = "未专注提醒（专注力持续偏低）",
                subtitle = "专注力（行为信号估算）持续 ≤ ${s.lowFocusThreshold} 超过 ${s.lowFocusSec} 秒时提醒；普通专注计时模式不采集心率，已授权使用统计时仍可按行为信号估算专注力",
                checked = s.lowFocus,
                onCheckedChange = { vm.setLowFocus(it) }
            )
            Hairline()
            ToggleRow(
                title = "分心应用持续使用",
                subtitle = "已授权使用情况访问时，自习期间连续使用分心应用超过 ${s.distractionSec} 秒",
                checked = s.distraction,
                onCheckedChange = { vm.setDistraction(it) }
            )
            Hairline()
            ToggleRow(
                title = "心率数据长时间未更新",
                subtitle = "生理监测期间超过 30 秒没有收到有效心率数据",
                checked = s.hrTimeout,
                onCheckedChange = { vm.setHrTimeout(it) }
            )
            Hairline()
            ToggleRow(
                title = "设备意外断连",
                subtitle = "自习期间蓝牙连接断开（计时继续）",
                checked = s.disconnect,
                onCheckedChange = { vm.setDisconnect(it) }
            )
            Hairline()
            ToggleRow(
                title = "压力估算持续偏高",
                subtitle = "连续确认后达到或高于阈值 ${s.stressThreshold} 才提醒，避免单点波动打扰",
                checked = s.stress,
                onCheckedChange = { vm.setStress(it) }
            )
            Hairline()
            ToggleRow(
                title = "自习时间过长",
                subtitle = "连续自习达到 ${s.longStudyMin} 分钟时提醒休息",
                checked = s.longStudy,
                onCheckedChange = { vm.setLongStudy(it) }
            )
            Hairline()
            ToggleRow(
                title = "番茄钟阶段结束",
                subtitle = "专注 / 休息阶段完成时提醒",
                checked = s.pomodoro,
                onCheckedChange = { vm.setPomodoro(it) }
            )
            Hairline()
            ToggleRow(
                title = "倒计时结束",
                subtitle = "独立倒计时到点时提醒",
                checked = s.countdown,
                onCheckedChange = { vm.setCountdown(it) }
            )
        }

        Spacer(Modifier.height(24.dp))

        // 阈值与冷却
        SectionHeader(label = "TUNING · 阈值与冷却")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            OptionRow(
                title = "同类提醒冷却时间",
                options = CooldownOptions,
                selected = s.cooldownSec,
                onSelect = { vm.setCooldown(it) }
            )
            Spacer(Modifier.height(14.dp))
            Hairline()
            Spacer(Modifier.height(14.dp))
            OptionRow(
                title = "压力提醒阈值（0–100，中 35–59 / 高 ≥60）",
                options = StressThresholdOptions,
                selected = s.stressThreshold,
                onSelect = { vm.setStressThreshold(it) }
            )
            Spacer(Modifier.height(14.dp))
            Hairline()
            Spacer(Modifier.height(14.dp))
            OptionRow(
                title = "分心应用持续多久提醒",
                options = DistractionSecondsOptions,
                selected = s.distractionSec,
                onSelect = { vm.setDistractionSec(it) }
            )
            Spacer(Modifier.height(14.dp))
            Hairline()
            Spacer(Modifier.height(14.dp))
            OptionRow(
                title = "未专注提醒阈值（专注力 ≤ 该值）",
                options = LowFocusThresholdOptions,
                selected = s.lowFocusThreshold,
                onSelect = { vm.setLowFocusThreshold(it) }
            )
            Spacer(Modifier.height(14.dp))
            Hairline()
            Spacer(Modifier.height(14.dp))
            OptionRow(
                title = "未专注持续多久提醒",
                options = LowFocusSecondsOptions,
                selected = s.lowFocusSec,
                onSelect = { vm.setLowFocusSec(it) }
            )
            Spacer(Modifier.height(14.dp))
            Hairline()
            Spacer(Modifier.height(14.dp))
            OptionRow(
                title = "长时间自习提醒",
                options = LongStudyOptions,
                selected = s.longStudyMin,
                onSelect = { vm.setLongStudyMin(it) }
            )
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = "提醒仅用于自我觉察参考，生理数据异常提示不构成任何疾病判断。手环/手表震动依赖系统通知同步：请保持「通知」开启，并在手环 App 中允许心迹 PULSE 通知。普通专注计时模式不采集心率，生理状态与压力不参与；已授权使用情况访问时可按行为信号估算专注力，并可能触发未专注提醒。",
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            lineHeight = 15.sp
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    activeColor: Color = PulseColors.mint
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) PulseColors.textPrimary else PulseColors.textMuted,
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
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = PulseColors.onAccent,
                checkedTrackColor = activeColor,
                uncheckedThumbColor = PulseColors.textMuted,
                uncheckedTrackColor = PulseColors.surfaceTint,
                uncheckedBorderColor = PulseColors.hairlineStrong
            )
        )
    }
}

@Composable
private fun OptionRow(
    title: String,
    options: List<Pair<Int, String>>,
    selected: Int,
    onSelect: (Int) -> Unit
) {
    Column {
        MicroLabel(title, color = PulseColors.textSecondary)
        Spacer(Modifier.height(8.dp))
        val optionShape = remember { RoundedCornerShape(10.dp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, label) ->
                key(value) {
                    val active = value == selected
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(optionShape)
                            .background(if (active) PulseColors.mint.copy(alpha = 0.14f) else PulseColors.surfaceTint)
                            .border(
                                1.dp,
                                if (active) PulseColors.mint.copy(alpha = 0.4f) else PulseColors.hairline,
                                optionShape
                            )
                            .clickable(
                                interactionSource = interaction,
                                indication = null
                            ) { onSelect(value) }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (active) PulseColors.mint else PulseColors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }
}
