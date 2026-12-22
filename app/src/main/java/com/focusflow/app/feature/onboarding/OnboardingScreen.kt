package com.focusflow.app.feature.onboarding

import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.focusflow.app.AppContainer
import com.focusflow.app.bluetooth.BlePermissions
import com.focusflow.app.core.BackgroundPermissions
import com.focusflow.app.design.components.GhostButton
import com.focusflow.app.design.components.HeartWave
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PrimaryButton
import com.focusflow.app.design.components.SegmentedTabs
import com.focusflow.app.design.components.ThinProgress
import com.focusflow.app.design.theme.MonoFamily
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily
import com.focusflow.app.feature.legal.LegalSectionsContent
import kotlinx.coroutines.launch

private val OnboardingGoalPresets = listOf(0, 60, 120, 240, 480)
private val OnboardingGenderValues = listOf("male", "female", "other")
private val OnboardingGenderLabels = listOf("男", "女", "不便透露")
private val OnboardingGlassModes = listOf("full", "balanced", "lite")
private val OnboardingGlassLabels = listOf("完整", "均衡", "轻量")

/**
 * 首次启动引导（6 页，除首页外均可「上一步」返回）：
 *   1. 品牌与定位：自习专注力 + 一句话定位
 *   2. 它如何帮助你：专注记录 / 专注力 / 分心识别 / 趋势报告（数据真实、无数据不出分）
 *   3. 权限准备：全部权限同卡展示；一键授权按顺序逐项询问（运行时弹窗 → 使用情况访问 → 精确闹钟），可逐项跳过
 *   4. 个人基础信息（可选）：只填年龄 / 性别，用于算法校准；不填也能继续
 *   5. 今日累计专注目标 + 液态玻璃效果：目标快捷档位 / 自定义时长（10–1440 分钟，最长 24 小时）与玻璃档位
 *   6. 阅读并同意《用户协议与隐私政策》：滚动到底并勾选同意后才能进入系统
 *      完成后写入 onboardingCompleted=true 与 termsAccepted=true，由 MainActivity 状态机通过入场转场进入主界面。
 */
@Composable
fun OnboardingScreen(
    container: AppContainer,
    onFinish: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { 6 })
    var permissionTick by remember { mutableIntStateOf(0) }
    var requestedRuntime by remember { mutableStateOf(false) }

    // 今日累计专注目标（0 = 不设）；自定义小时 + 分钟，非法输入不保存
    var goalMinutes by remember { mutableIntStateOf(0) }
    var customHour by remember { mutableStateOf("") }
    var customMinute by remember { mutableStateOf("") }
    var customActive by remember { mutableStateOf(false) }
    var goalError by remember { mutableStateOf<String?>(null) }
    var glassMode by remember { mutableStateOf("balanced") }
    // 用户基础信息（可选）：用于算法按年龄/性别校准个人心率与压力先验
    var userAge by remember { mutableStateOf("") }
    var userGender by remember { mutableStateOf("") }
    val infoError = userAge.isNotEmpty() && userAge.toIntOrNull()?.let { it in 10..100 } == false
    // 协议步骤：滚动到底 + 勾选同意后才能进入系统
    val agreementScroll = rememberScrollState()
    var agreementReadEnd by remember { mutableStateOf(false) }
    var agreementAgreed by remember { mutableStateOf(false) }
    // 一键授权链：待询问的系统设置权限、正在等待用户从系统设置返回的步骤、本次链中已询问过（授权或跳过）的步骤
    var pendingSpecial by remember { mutableStateOf<SpecialPermissionStep?>(null) }
    var awaitingSpecialReturn by remember { mutableStateOf<SpecialPermissionStep?>(null) }
    var skippedSpecial by remember { mutableStateOf(setOf<SpecialPermissionStep>()) }

    fun hasUsageAccessNow(): Boolean =
        runCatching { container.usageRepository.hasUsageAccess() }.getOrDefault(false)

    /** 下一个还需要询问的系统设置权限（已授权或已询问过则不再重复弹窗） */
    fun nextSpecialToAsk(): SpecialPermissionStep? {
        val usageMissing = !hasUsageAccessNow()
        val alarmMissing = !canScheduleExactAlarms(context)
        val batteryMissing = !BackgroundPermissions.isIgnoringBatteryOptimizations(context)
        return when {
            usageMissing && SpecialPermissionStep.USAGE !in skippedSpecial -> SpecialPermissionStep.USAGE
            alarmMissing && SpecialPermissionStep.EXACT_ALARM !in skippedSpecial -> SpecialPermissionStep.EXACT_ALARM
            batteryMissing && SpecialPermissionStep.BATTERY !in skippedSpecial -> SpecialPermissionStep.BATTERY
            else -> null
        }
    }

    fun advanceSpecialChain() {
        pendingSpecial = nextSpecialToAsk()
    }

    // 从系统设置（应用设置 / 使用情况访问 / 精确闹钟）返回后自动刷新权限状态，并继续询问下一项
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionTick++
                val step = awaitingSpecialReturn
                if (step != null) {
                    awaitingSpecialReturn = null
                    // 已从对应系统设置页返回：无论是否开启都算已询问过，继续下一项
                    skippedSpecial = skippedSpecial + step
                    advanceSpecialChain()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hasBle = remember(permissionTick) {
        BlePermissions.hasScanPermission(context) && BlePermissions.hasConnectPermission(context)
    }
    val hasNotif = remember(permissionTick) { BlePermissions.hasNotificationPermission(context) }
    val hasUsage = remember(permissionTick) { hasUsageAccessNow() }
    val hasExactAlarm = remember(permissionTick) { canScheduleExactAlarms(context) }
    val hasBatteryIgnored = remember(permissionTick) { BackgroundPermissions.isIgnoringBatteryOptimizations(context) }
    val missingRuntime = remember(permissionTick) {
        BlePermissions.allRequestablePermissions().filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
    }
    val hasAllRuntime = missingRuntime.isEmpty()
    val allPermissionsGranted = hasAllRuntime && hasUsage && hasExactAlarm
    val permanentlyDenied = remember(permissionTick, requestedRuntime) {
        requestedRuntime && missingRuntime.any { perm ->
            activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, perm)
        }
    }

    val runtimeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        requestedRuntime = true
        permissionTick++
        // 不论运行时权限是否全部同意，都继续逐个询问剩余的系统设置权限（用户可逐项跳过）
        advanceSpecialChain()
    }

    /** 开屏「一键授权」：运行时权限弹窗 → 使用情况访问 → 精确闹钟，一次性按顺序逐项询问，每项都可跳过 */
    fun requestAllPermissions() {
        skippedSpecial = emptySet()
        val perms = BlePermissions.allRequestablePermissions().filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (perms.isNotEmpty()) {
            runtimeLauncher.launch(perms.toTypedArray())
            return
        }
        requestedRuntime = true
        permissionTick++
        advanceSpecialChain()
    }

    fun applyCustomGoal(h: String, m: String) {
        customHour = h
        customMinute = m
        customActive = true
        if (h.isEmpty() && m.isEmpty()) {
            goalMinutes = 0
            goalError = null
            return
        }
        val hh = if (h.isEmpty()) 0 else h.toIntOrNull()
        val mm = if (m.isEmpty()) 0 else m.toIntOrNull()
        when {
            hh == null || mm == null -> goalError = "请输入整数小时与分钟"
            mm !in 0..59 -> goalError = "分钟需在 0–59 之间"
            else -> {
                val total = hh * 60 + mm
                if (total in com.focusflow.app.algorithms.StudyProgress.MIN_DAILY_GOAL_MINUTES..com.focusflow.app.algorithms.StudyProgress.MAX_DAILY_GOAL_MINUTES) {
                    goalMinutes = total
                    goalError = null
                } else {
                    goalError = "总时长需在 10–1440 分钟之间（最长 24 小时，当前 $total 分钟）"
                }
            }
        }
    }

    fun finish() {
        if (goalError != null || infoError) return
        scope.launch {
            container.preferences.setDailyGoalMinutes(goalMinutes)
            container.preferences.setGlassMode(glassMode)
            container.preferences.setUserProfile(
                age = userAge.toIntOrNull()?.takeIf { it in 10..100 },
                gender = userGender.ifBlank { null }
            )
            container.preferences.setTermsAccepted(true)
            container.preferences.setOnboardingCompleted(true)
            onFinish()
        }
    }

    // 系统返回键等同于「上一步」
    BackHandler(enabled = pagerState.currentPage > 0) {
        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
    }

    // 系统设置入口回调只创建一次，避免分页重组时反复生成新 lambda
    val openUsageSettings: () -> Unit = remember(container) { { container.usageRepository.openUsageAccessSettings() } }
    val openAlarmSettings: () -> Unit = remember(context) { { openExactAlarmSettings(context) } }
    val openBatterySettings: () -> Unit = remember(context) { { BackgroundPermissions.openBatteryOptimizationSettings(context) } }
    val openAutoStartSettings: () -> Unit = remember(context) { { BackgroundPermissions.openAutoStartSettings(context) } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // 顶部：品牌小标 + 跳过
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "心迹 PULSE",
                color = PulseColors.textPrimary,
                fontFamily = SoraFamily,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.width(8.dp))
            MicroLabel("FOCUS", color = PulseColors.mint)
            Spacer(Modifier.weight(1f))
            if (pagerState.currentPage < 5) {
                Text(
                    text = "跳过",
                    color = PulseColors.textMuted,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { scope.launch { pagerState.animateScrollToPage(5) } }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            userScrollEnabled = true
        ) { page ->
            PageReveal(key = page) {
                when (page) {
                    0 -> BrandPage()
                    1 -> HowItWorksPage()
                    2 -> PermissionPage(
                        hasBle = hasBle,
                        hasNotif = hasNotif,
                        hasUsage = hasUsage,
                        hasExactAlarm = hasExactAlarm,
                        hasBatteryIgnored = hasBatteryIgnored,
                        hasAllRuntime = hasAllRuntime,
                        permanentlyDenied = permanentlyDenied,
                        onOpenUsageSettings = openUsageSettings,
                        onOpenAlarmSettings = openAlarmSettings,
                        onOpenBatterySettings = openBatterySettings,
                        onOpenAutoStartSettings = openAutoStartSettings
                    )
                    3 -> PersonalInfoPage(
                        userAge = userAge,
                        onUserAge = { v -> userAge = v.filter { it.isDigit() }.take(3) },
                        userGender = userGender,
                        onUserGender = { userGender = it },
                        onSkip = {
                            userAge = ""
                            userGender = ""
                            scope.launch { pagerState.animateScrollToPage(4) }
                        }
                    )
                    4 -> GoalGlassPage(
                        goalMinutes = goalMinutes,
                        customHour = customHour,
                        customMinute = customMinute,
                        customActive = customActive,
                        error = goalError,
                        onQuickGoal = { min ->
                            goalMinutes = min
                            customActive = false
                            customHour = ""
                            customMinute = ""
                            goalError = null
                        },
                        onCustomChange = { h, m -> applyCustomGoal(h, m) },
                        onCustomFocus = { customActive = true },
                        glassMode = glassMode,
                        onGlass = { glassMode = it }
                    )
                    else -> AgreementPage(
                        scrollState = agreementScroll,
                        agreed = agreementAgreed,
                        onAgreedChange = { agreementAgreed = it },
                        onReadEnd = { agreementReadEnd = true }
                    )
                }
            }
        }

        // 底部：页码点 + 主按钮
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(6) { i ->
                    key(i) {
                        val active = pagerState.currentPage == i
                        val dotWidth by animateDpAsState(
                            targetValue = if (active) 22.dp else 6.dp,
                            animationSpec = tween(260),
                            label = "dot"
                        )
                        Box(
                            Modifier
                                .height(4.dp)
                                .width(dotWidth)
                                .clip(CircleShape)
                                .background(if (active) PulseColors.mint else PulseColors.hairlineStrong)
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            val page = pagerState.currentPage
            val goBack: () -> Unit = {
                val target = (pagerState.currentPage - 1).coerceAtLeast(0)
                scope.launch { pagerState.animateScrollToPage(target) }
            }
            val primary: @Composable () -> Unit = {
                when (page) {
                    0 -> PrimaryButton(
                        text = "开始了解",
                        icon = Icons.Rounded.ArrowForward,
                        onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
                        modifier = Modifier.fillMaxWidth()
                    )
                    1 -> PrimaryButton(
                        text = "下一步：权限准备",
                        onClick = { scope.launch { pagerState.animateScrollToPage(2) } },
                        modifier = Modifier.fillMaxWidth()
                    )
                    2 -> when {
                        // 权限页以「要权限」为主操作：底部大按钮 = 主 CTA
                        permanentlyDenied -> PrimaryButton(
                            text = "去应用设置开启权限",
                            icon = Icons.Rounded.Shield,
                            onClick = { openAppSettings(context) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        allPermissionsGranted -> PrimaryButton(
                            text = "继续：个人基础信息",
                            icon = Icons.Rounded.Check,
                            onClick = { scope.launch { pagerState.animateScrollToPage(3) } },
                            modifier = Modifier.fillMaxWidth()
                        )
                        else -> PrimaryButton(
                            text = "一键授权全部权限（逐个询问）",
                            icon = Icons.Rounded.Shield,
                            onClick = { requestAllPermissions() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    3 -> PrimaryButton(
                        text = if (infoError) "请先修正年龄" else "下一步：专注目标与玻璃效果",
                        icon = Icons.Rounded.ArrowForward,
                        enabled = !infoError,
                        onClick = { scope.launch { pagerState.animateScrollToPage(4) } },
                        modifier = Modifier.fillMaxWidth()
                    )
                    4 -> PrimaryButton(
                        text = if (goalError != null) "请先修正目标时长" else "下一步：阅读用户协议",
                        icon = Icons.Rounded.ArrowForward,
                        enabled = goalError == null,
                        onClick = { scope.launch { pagerState.animateScrollToPage(5) } },
                        modifier = Modifier.fillMaxWidth()
                    )
                    else -> PrimaryButton(
                        text = when {
                            !agreementReadEnd -> "请先滑动阅读至协议末尾"
                            !agreementAgreed -> "请先勾选同意"
                            else -> "同意并进入系统"
                        },
                        icon = if (agreementReadEnd && agreementAgreed) Icons.Rounded.Check else null,
                        enabled = agreementReadEnd && agreementAgreed,
                        onClick = { finish() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            if (page == 0) {
                primary()
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GhostButton(
                        text = "上一步",
                        tint = PulseColors.textSecondary,
                        onClick = goBack,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1.7f)) { primary() }
                }
            }
            if (page == 2 && !allPermissionsGranted) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "也可右上角跳过；不授权仍可使用计时与专注记录，之后可在「我的 → 权限管理」重新授权。",
                    color = PulseColors.textMuted,
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    // 一键授权链中，对系统设置权限（使用情况访问 / 精确闹钟 / 后台耗电）逐项弹窗询问，可点「跳过」
    pendingSpecial?.let { step ->
        val isUsage = step == SpecialPermissionStep.USAGE
        val isAlarm = step == SpecialPermissionStep.EXACT_ALARM
        AlertDialog(
            onDismissRequest = {
                skippedSpecial = skippedSpecial + step
                advanceSpecialChain()
            },
            containerColor = PulseColors.inkElevated,
            title = {
                Text(
                    text = when (step) {
                        SpecialPermissionStep.USAGE -> "开启「使用情况访问」权限？"
                        SpecialPermissionStep.EXACT_ALARM -> "开启「精确闹钟」权限？"
                        SpecialPermissionStep.BATTERY -> "允许「后台持续运行」？"
                    },
                    color = PulseColors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = when {
                        isUsage -> "用于识别自习时有没有切出去刷手机、统计分心应用（只读取使用时长和切换次数，不读取聊天内容）。\n\n点「去开启」会打开系统设置页面，找到「心迹 PULSE」打开开关即可，返回后会自动继续询问下一项。\n不想开可以点「跳过」，之后也能在「我的 → 权限管理」开启。"
                        isAlarm -> "用于倒计时结束和学习提醒在准确时间响铃，锁屏或后台时也能准点提醒。\n\n点「去开启」会打开系统设置页面，打开允许开关即可；不开启时倒计时仍可用，但提醒可能延迟。\n不想开可以点「跳过」，之后也能在「我的 → 权限管理」开启。"
                        else -> "分心控制需要实时检测你在使用哪些应用，因此应用要在后台持续运行。允许「忽略电池优化」后，系统不会在息屏或切到后台时把它清理掉。\n\n点「去开启」会打开系统设置页面，选择「不优化 / 允许后台耗电」即可。\n不想开可以点「跳过」，之后也能在「我的 → 权限管理」开启。"
                    },
                    color = PulseColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    awaitingSpecialReturn = step
                    pendingSpecial = null
                    when (step) {
                        SpecialPermissionStep.USAGE -> container.usageRepository.openUsageAccessSettings()
                        SpecialPermissionStep.EXACT_ALARM -> openExactAlarmSettings(context)
                        SpecialPermissionStep.BATTERY -> BackgroundPermissions.openBatteryOptimizationSettings(context)
                    }
                }) {
                    Text("去开启", color = PulseColors.mint, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    skippedSpecial = skippedSpecial + step
                    advanceSpecialChain()
                }) {
                    Text("跳过", color = PulseColors.textMuted)
                }
            }
        )
    }
}

private enum class SpecialPermissionStep { USAGE, EXACT_ALARM, BATTERY }

@Composable
private fun BrandPage() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center
    ) {
        MicroLabel("SELF-STUDY FOCUS · 专注记录与行为分析", color = PulseColors.mint.copy(alpha = 0.9f))
        Spacer(Modifier.height(14.dp))
        Text(
            text = "心迹 PULSE",
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 42.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-1.5).sp,
            lineHeight = 50.sp
        )
        Text(
            text = "FOCUS",
            color = PulseColors.mint,
            fontFamily = MonoFamily,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 8.sp
        )
        Spacer(Modifier.height(18.dp))
        // 一句话定位：3 秒看懂「它是什么、能给我什么」
        Text(
            text = "了解你的自习专注状态",
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 25.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 32.sp
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "记录专注时长 · 识别分心应用 · 分析专注趋势",
            color = PulseColors.mint,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 21.sp
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "它是一款专注记录与行为分析工具：用真实的专注记录和应用使用数据，帮你看清每一次自习的表现。不是普通番茄钟，也不做医疗诊断。",
            color = PulseColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 19.sp
        )
        Spacer(Modifier.height(22.dp))
        HeartWave(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            color = PulseColors.mint,
            active = true
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "专注记录 · 专注力 · 分心识别 · 趋势报告",
            color = PulseColors.textMuted,
            fontSize = 11.sp,
            lineHeight = 17.sp
        )
    }
}

@Composable
private fun HowItWorksPage() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center
    ) {
        MicroLabel("HOW IT HELPS · 它如何帮助你")
        Spacer(Modifier.height(10.dp))
        Text(
            text = "记录每一次专注，\n看清专注从何而来。",
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 27.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 35.sp
        )
        Spacer(Modifier.height(24.dp))
        StepRow(
            index = "01",
            title = "专注记录",
            body = "正向计时记录每一次自习，暂停时间不计入；今日累计专注时长自动汇总，随时回看。"
        )
        StepDivider()
        StepRow(
            index = "02",
            title = "专注力（连续 · 有效 · 分心控制）",
            body = "根据连续专注、有效专注时长与分心控制，结合手环生理信号估算 0–100 分专注力，并说明来源与可信度；数据不足时不出分，不靠心率直接评判。"
        )
        StepDivider()
        StepRow(
            index = "03",
            title = "分心识别",
            body = "授权使用情况访问后，识别自习期间的分心应用、分心时长与切换次数；未授权时不分析分心应用，仍可使用计时与专注记录。"
        )
        StepDivider()
        StepRow(
            index = "04",
            title = "专注趋势与报告",
            body = "7 天 / 30 天专注趋势、每日专注报告与规律洞察；所有结论基于真实统计，数据不足时不下结论、不编造原因。"
        )
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(PulseColors.amber.copy(alpha = 0.08f))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Rounded.Shield,
                contentDescription = null,
                tint = PulseColors.amber,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "所有数据仅保存在本机，不上传；专注力为行为统计估算，生理状态仅作自我觉察参考，均不用于医学诊断。",
                color = PulseColors.textSecondary,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        }
    }
}

@Composable
private fun StepRow(index: String, title: String, body: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text(
            text = index,
            color = PulseColors.mint,
            fontFamily = MonoFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 3.dp)
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(text = title, color = PulseColors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(text = body, color = PulseColors.textSecondary, fontSize = 12.sp, lineHeight = 19.sp)
        }
    }
}

@Composable
private fun StepDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 13.dp)
            .height(1.dp)
            .background(PulseColors.hairline)
    )
}

@Composable
private fun PermissionPage(
    hasBle: Boolean,
    hasNotif: Boolean,
    hasUsage: Boolean,
    hasExactAlarm: Boolean,
    hasBatteryIgnored: Boolean,
    hasAllRuntime: Boolean,
    permanentlyDenied: Boolean,
    onOpenUsageSettings: () -> Unit,
    onOpenAlarmSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAutoStartSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(top = 8.dp, bottom = 16.dp)
    ) {
        MicroLabel("PERMISSIONS · 权限准备")
        Spacer(Modifier.height(8.dp))
        Text(
            text = "按需授权，随时可改。",
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 27.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "本应用完全在本地运行，不联网、不上传、不分享任何数据。所有心率、专注与使用记录仅保存在你的手机本地，卸载应用即彻底删除。心率来自你连接的运动手环，不读取手机本体传感器；权限仅用于本机功能，不授权也能使用计时与专注记录。",
            color = PulseColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp
        )
        Spacer(Modifier.height(18.dp))

        // ── 全部权限：放在同一张卡片里，一键授权按顺序逐个询问 ──
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            MicroLabel("权限与后台设置 · 逐个询问", color = PulseColors.textSecondary)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "点底部「一键授权全部权限」，会按顺序逐项询问：① 运行时权限弹窗（附近设备/蓝牙、通知）→ ② 使用情况访问 → ③ 精确闹钟 → ④ 忽略电池优化。每一项都可以点「跳过」，没开的之后也能在「我的 → 权限管理」重新开启。",
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
            Spacer(Modifier.height(12.dp))
            MicroLabel("运行时权限 · 系统弹窗一次申请", color = PulseColors.textSecondary)
            Spacer(Modifier.height(10.dp))
            val bleTitle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                "附近设备（蓝牙扫描与连接）"
            } else {
                "蓝牙与位置信息（BLE 扫描）"
            }
            val bleBody = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                "用于搜索并连接标准 BLE 心率设备；仅用于蓝牙设备，不用于位置推断。"
            } else {
                "Android 11 及以下搜索 BLE 设备需要蓝牙与位置信息权限，仅用于连接心率设备。"
            }
            PermissionItem(
                icon = Icons.Rounded.Bluetooth,
                title = bleTitle,
                body = bleBody,
                necessity = "可选 · 连接心率设备时必需",
                granted = hasBle
            )
            Spacer(Modifier.height(10.dp))
            PermissionItem(
                icon = Icons.Rounded.Notifications,
                title = "通知",
                body = "用于专注状态监测前台服务通知、提醒中心提醒与倒计时结束提醒。",
                necessity = "推荐 · 提醒功能需要",
                granted = hasNotif
            )
            Spacer(Modifier.height(14.dp))
            when {
                hasAllRuntime -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = null,
                            tint = PulseColors.mint,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "运行时权限已全部授权",
                            color = PulseColors.mint,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                permanentlyDenied -> {
                    Text(
                        text = "部分权限已被永久拒绝，系统不会再弹出授权窗口，已切换为「去应用设置开启权限」（见底部按钮）。",
                        color = PulseColors.amber,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
                else -> {
                    Text(
                        text = "点击底部「一键授权全部权限」会先弹出系统的运行时权限窗口，随后继续逐项询问下方两个系统设置权限（可跳过）；全部授权后按钮自动变为「继续」。",
                        color = PulseColors.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            MicroLabel("系统设置权限 · 需手动开关（一键授权时也会逐个弹窗询问）", color = PulseColors.textSecondary)
            Spacer(Modifier.height(10.dp))
            PermissionItem(
                icon = Icons.Rounded.Timeline,
                title = "使用情况访问权限",
                body = "仅读取应用使用时长与切换次数等元数据，用于识别分心应用与专注行为分析；不读取聊天内容、密码或屏幕内容。未授权时无法分析分心应用，不影响计时与专注记录。",
                necessity = "可选 · 分心识别与专注行为分析需要",
                granted = hasUsage
            )
            Spacer(Modifier.height(12.dp))
            if (hasUsage) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = null,
                        tint = PulseColors.mint,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "使用情况访问已授权",
                        color = PulseColors.mint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else {
                GhostButton(
                    text = "去系统设置授权使用情况访问",
                    icon = Icons.Rounded.Timeline,
                    tint = PulseColors.mint,
                    onClick = onOpenUsageSettings,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "该权限无法通过普通弹窗授予，需在系统设置页面手动开启；返回后状态会自动刷新。",
                    color = PulseColors.textMuted,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
            }
            Spacer(Modifier.height(14.dp))
            PermissionItem(
                icon = Icons.Rounded.Notifications,
                title = "精确闹钟权限（倒计时准点提醒）",
                body = "用于倒计时结束与学习提醒在准确时间触发；未授权时倒计时提醒可能延迟。",
                necessity = "推荐 · 倒计时准点提醒需要",
                granted = hasExactAlarm
            )
            Spacer(Modifier.height(12.dp))
            if (hasExactAlarm) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = null,
                        tint = PulseColors.mint,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "精确闹钟已授权",
                        color = PulseColors.mint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else {
                GhostButton(
                    text = "去系统设置开启精确闹钟",
                    icon = Icons.Rounded.Notifications,
                    tint = PulseColors.mint,
                    onClick = onOpenAlarmSettings,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(14.dp))
            PermissionItem(
                icon = Icons.Rounded.Timeline,
                title = "忽略电池优化（后台持续运行）",
                body = "分心控制需要实时检测正在使用的应用，允许后台耗电后系统不会在息屏或切到后台时清理应用。",
                necessity = "可选 · 后台实时检测需要",
                granted = hasBatteryIgnored
            )
            Spacer(Modifier.height(10.dp))
            if (!hasBatteryIgnored) {
                GhostButton(
                    text = "去系统设置允许后台运行",
                    icon = Icons.Rounded.Timeline,
                    tint = PulseColors.mint,
                    onClick = onOpenBatterySettings,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(14.dp))
            PermissionItem(
                icon = Icons.Rounded.Shield,
                title = "自启动 / 后台运行（厂商设置）",
                body = "部分手机（小米、华为、OPPO、vivo 等）需要单独允许自启动，才能保证后台持续监测与提醒不被系统清理。",
                necessity = "可选 · 建议开启",
                granted = null
            )
            Spacer(Modifier.height(10.dp))
            GhostButton(
                text = "去开启自启动 / 后台运行",
                icon = Icons.Rounded.Shield,
                tint = PulseColors.mint,
                onClick = onOpenAutoStartSettings,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun PermissionItem(
    icon: ImageVector,
    title: String,
    body: String,
    necessity: String,
    granted: Boolean?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(PulseColors.surfaceTint)
            .padding(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(PulseColors.mint.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = PulseColors.mint, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    color = PulseColors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                PermissionStatusChip(granted)
            }
            Spacer(Modifier.height(3.dp))
            Text(text = body, color = PulseColors.textSecondary, fontSize = 11.sp, lineHeight = 16.sp)
            Spacer(Modifier.height(4.dp))
            Text(text = necessity, color = PulseColors.textMuted, fontSize = 10.sp, lineHeight = 14.sp)
        }
    }
}

@Composable
private fun PermissionStatusChip(granted: Boolean?) {
    val text = when (granted) {
        true -> "已授权"
        false -> "未授权"
        null -> "无需申请"
    }
    val color = when (granted) {
        true -> PulseColors.mint
        false -> PulseColors.amber
        null -> PulseColors.textMuted
    }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.10f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (granted == true) {
            Icon(
                Icons.Rounded.Check,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(10.dp)
            )
            Spacer(Modifier.width(3.dp))
        }
        Text(text = text, color = color, fontSize = 9.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun PersonalInfoPage(
    userAge: String,
    onUserAge: (String) -> Unit,
    userGender: String,
    onUserGender: (String) -> Unit,
    onSkip: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(top = 8.dp, bottom = 16.dp)
    ) {
        MicroLabel("PERSONAL · 个人基础信息")
        Spacer(Modifier.height(8.dp))
        Text(
            text = "先认识一下你（可选）",
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 27.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "年龄和性别只用于让算法更贴合你的个人心率与压力先验。全部为选填，不填也能正常使用。",
            color = PulseColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp
        )
        Spacer(Modifier.height(18.dp))

        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            MicroLabel("个人基础信息（可选 · 用于算法校准）", color = PulseColors.textSecondary)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = userAge,
                    onValueChange = onUserAge,
                    modifier = Modifier.weight(1f),
                    label = { Text("年龄", color = PulseColors.textMuted, fontSize = 12.sp) },
                    placeholder = { Text("如 20", color = PulseColors.textMuted, fontSize = 14.sp) },
                    textStyle = TextStyle(color = PulseColors.textPrimary, fontSize = 15.sp),
                    singleLine = true,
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
                Column(modifier = Modifier.weight(1.4f)) {
                    Text("性别", color = PulseColors.textMuted, fontSize = 11.sp)
                    Spacer(Modifier.height(6.dp))
                    SegmentedTabs(
                        options = OnboardingGenderLabels,
                        selectedIndex = OnboardingGenderValues.indexOf(userGender)
                            .takeIf { it >= 0 } ?: 2,
                        onSelected = { onUserGender(OnboardingGenderValues[it]) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "年龄与性别只保存在本机，用于估算个人最大心率与压力/恢复的群体先验，让算法更贴合你；不填也能正常使用。",
                color = PulseColors.textMuted,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
            if (userAge.isNotEmpty() && userAge.toIntOrNull()?.let { it in 10..100 } == false) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "年龄需在 10–100 之间，超范围不会保存。",
                    color = PulseColors.coral,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = "不填也能直接下一步，所有信息之后都能在「我的 → 个人基础信息」中重新填写或修改。",
            color = PulseColors.textMuted,
            fontSize = 11.sp,
            textAlign = TextAlign.Start
        )
        Spacer(Modifier.height(10.dp))
        GhostButton(
            text = "跳过，不填年龄和性别",
            tint = PulseColors.textSecondary,
            onClick = onSkip,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun GoalGlassPage(
    goalMinutes: Int,
    customHour: String,
    customMinute: String,
    customActive: Boolean,
    error: String?,
    onQuickGoal: (Int) -> Unit,
    onCustomChange: (String, String) -> Unit,
    onCustomFocus: () -> Unit,
    glassMode: String,
    onGlass: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(top = 8.dp, bottom = 16.dp)
    ) {
        MicroLabel("DAILY GOAL · 今日专注目标")
        Spacer(Modifier.height(8.dp))
        Text(
            text = "今日累计专注目标",
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 27.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "设定今天希望累计专注的时长。统计的是今日累计专注时长，不是单次专注时长；不设置也不影响使用，之后可随时在「我的」中修改。",
            color = PulseColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp
        )
        Spacer(Modifier.height(18.dp))

        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            MicroLabel("快捷选择", color = PulseColors.textSecondary)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OnboardingGoalPresets.forEach { min ->
                    val selected = !customActive && goalMinutes == min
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
                            ) { onQuickGoal(min) }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (min == 0) {
                                Text(
                                    text = "不设",
                                    color = if (selected) PulseColors.mint else PulseColors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                MicroLabel("目标", color = if (selected) PulseColors.mint else PulseColors.textMuted, fontSize = 8)
                            } else {
                                Text(
                                    text = "${min / 60}",
                                    color = if (selected) PulseColors.mint else PulseColors.textPrimary,
                                    fontFamily = SoraFamily,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                MicroLabel("小时", color = if (selected) PulseColors.mint else PulseColors.textMuted, fontSize = 8)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            MicroLabel("自定义时长（小时 + 分钟）", color = PulseColors.textSecondary)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = customHour,
                    onValueChange = { v ->
                        onCustomChange(v.filter { it.isDigit() }.take(2), customMinute)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { if (it.isFocused && !customActive) onCustomFocus() },
                    label = { Text("小时", color = PulseColors.textMuted, fontSize = 12.sp) },
                    placeholder = { Text("0", color = PulseColors.textMuted, fontSize = 14.sp) },
                    textStyle = TextStyle(color = PulseColors.textPrimary, fontSize = 15.sp),
                    singleLine = true,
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
                    value = customMinute,
                    onValueChange = { v ->
                        onCustomChange(customHour, v.filter { it.isDigit() }.take(2))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { if (it.isFocused && !customActive) onCustomFocus() },
                    label = { Text("分钟", color = PulseColors.textMuted, fontSize = 12.sp) },
                    placeholder = { Text("0", color = PulseColors.textMuted, fontSize = 14.sp) },
                    textStyle = TextStyle(color = PulseColors.textPrimary, fontSize = 15.sp),
                    singleLine = true,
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
            Spacer(Modifier.height(8.dp))
            if (error != null) {
                Text(text = error, color = PulseColors.coral, fontSize = 11.sp, lineHeight = 16.sp)
            } else {
                Text(
                    text = "总时长范围 10–1440 分钟（最长 24 小时），非法输入不会保存。",
                    color = PulseColors.textMuted,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = when {
                    error != null -> "当前输入无效，请修正后再继续，或点「不设」跳过。"
                    goalMinutes > 0 -> "当前目标：今日累计 ${formatGoalMinutes(goalMinutes)}"
                    else -> "当前未设置目标：不显示目标进度，也不影响任何功能。"
                },
                color = if (goalMinutes > 0 && error == null) PulseColors.mint else PulseColors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 18.sp
            )
        }

        Spacer(Modifier.height(16.dp))

        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 16.dp) {
            MicroLabel("液态玻璃效果（可选）", color = PulseColors.textSecondary)
            Spacer(Modifier.height(10.dp))
            SegmentedTabs(
                options = OnboardingGlassLabels,
                selectedIndex = OnboardingGlassModes.indexOf(glassMode).coerceAtLeast(0),
                onSelected = { onGlass(OnboardingGlassModes[it]) },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = when (glassMode) {
                    "full" -> "完整液态玻璃：仅底部导航、分段开关与操作按钮实时折射背景并带倒角高光、边缘色散与磨砂；内容卡片保持实色高可读。"
                    "lite" -> "轻量：底部导航、分段开关与操作按钮改为不透明平面色块，不启用背景折射着色器，最省电、最流畅；内容卡片同样保持实色。"
                    else -> "均衡：默认档位，底部导航、分段开关与操作按钮实时折射背景并带柔和倒角高光与磨砂，强度更克制；内容卡片保持实色高可读。"
                },
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 17.sp
            )
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = "不设目标也可以直接下一步，所有设置之后都能在「我的」中修改。",
            color = PulseColors.textMuted,
            fontSize = 11.sp,
            textAlign = TextAlign.Start
        )
    }
}

@Composable
private fun AgreementPage(
    scrollState: ScrollState,
    agreed: Boolean,
    onAgreedChange: (Boolean) -> Unit,
    onReadEnd: () -> Unit
) {
    var contentLaidOut by remember { mutableStateOf(false) }
    val hasReachedEnd by remember {
        derivedStateOf {
            if (!contentLaidOut) {
                false
            } else {
                val max = scrollState.maxValue
                max == 0 || scrollState.value >= max - 32
            }
        }
    }
    // 读到末尾后锁存，避免底部区域展开压缩视口时边界抖动
    var reachedEnd by remember { mutableStateOf(false) }
    LaunchedEffect(hasReachedEnd) {
        if (hasReachedEnd) {
            reachedEnd = true
            onReadEnd()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp)
            .padding(top = 8.dp, bottom = 8.dp)
    ) {
        MicroLabel("AGREEMENT · 用户协议")
        Spacer(Modifier.height(8.dp))
        Text(
            text = "阅读并同意用户协议",
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 27.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "进入系统前请滑动阅读至协议末尾，并勾选「我已阅读并同意《用户协议与隐私政策》」。",
            color = PulseColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp
        )
        Spacer(Modifier.height(12.dp))

        InkPanel(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            cornerRadius = PanelCorner,
            contentPadding = 0.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .onGloballyPositioned { contentLaidOut = true }
                    .padding(horizontal = 18.dp)
                    .padding(top = 16.dp, bottom = 20.dp)
            ) {
                LegalSectionsContent()
            }
        }

        Spacer(Modifier.height(10.dp))
        if (!reachedEnd) {
            AgreementReadProgress(scrollState = scrollState)
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(PulseColors.surfaceTint)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onAgreedChange(!agreed) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = agreed,
                    onCheckedChange = onAgreedChange,
                    colors = CheckboxDefaults.colors(
                        checkedColor = PulseColors.mint,
                        uncheckedColor = PulseColors.textMuted,
                        checkmarkColor = PulseColors.onAccent
                    )
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "我已阅读并同意《用户协议与隐私政策》",
                    color = if (agreed) PulseColors.textPrimary else PulseColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontWeight = if (agreed) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier.weight(1f)
                )
                if (agreed) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = null,
                        tint = PulseColors.mint,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (agreed) {
                    "勾选即表示你已阅读并同意本协议全部内容。"
                } else {
                    "请先勾选上方复选框，才能点击「同意并进入系统」。"
                },
                color = if (agreed) PulseColors.textMuted else PulseColors.amber,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
        }
    }
}

/** 阅读进度条：滚动驱动的重组只发生在这一小块，不带动整页协议内容重组 */
@Composable
private fun AgreementReadProgress(scrollState: ScrollState) {
    val readProgress by remember {
        derivedStateOf {
            val max = scrollState.maxValue
            if (max <= 0) 1f else (scrollState.value.toFloat() / max).coerceIn(0f, 1f)
        }
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel("阅读进度", color = PulseColors.textMuted, fontSize = 9)
            Spacer(Modifier.width(10.dp))
            ThinProgress(
                progress = readProgress,
                modifier = Modifier.weight(1f),
                color = PulseColors.mint
            )
            Spacer(Modifier.width(10.dp))
            MicroLabel("${(readProgress * 100).toInt()}%", color = PulseColors.mint, fontSize = 9)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "请滑动阅读至协议末尾，读完后即可勾选同意。",
            color = PulseColors.textSecondary,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
    }
}

private fun formatGoalMinutes(minutes: Int): String = when {
    minutes <= 0 -> "未设置"
    minutes < 60 -> "$minutes 分钟"
    minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
}

@Composable
private fun PageReveal(key: Any, content: @Composable () -> Unit) {
    var entered by remember(key) { mutableStateOf(false) }
    val alpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(420),
        label = "reveal"
    )
    LaunchedEffect(key) { entered = true }
    Box(
        Modifier.graphicsLayer {
            this.alpha = alpha
            translationY = (1f - alpha) * 24.dp.toPx()
        }
    ) { content() }
}

private fun Context.findActivity(): Activity? {
    var ctx: Context = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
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

/** 当前是否可调度精确闹钟（API 31+ 需用户在系统设置中开启） */
private fun canScheduleExactAlarms(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
    val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
    return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
}

private fun openExactAlarmSettings(context: Context) {
    runCatching {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(intent)
    }
}


