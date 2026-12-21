package com.focusflow.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.focusflow.app.data.prefs.UserPrefs
import com.focusflow.app.design.PulseMotion
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.glass.GlassNavItem
import com.focusflow.app.design.glass.LiquidGlassNavBar
import com.focusflow.app.design.glass.LiquidGlassTheme
import com.focusflow.app.design.glass.PulseGlassColors
import com.focusflow.app.design.glass.PulseGlassLightColors
import com.focusflow.app.design.glass.glassQualityOf
import com.focusflow.app.design.theme.AppBackground
import com.focusflow.app.design.theme.FocusFlowTheme
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily
import com.focusflow.app.feature.about.AboutScreen
import com.focusflow.app.feature.about.DonateScreen
import com.focusflow.app.feature.alerts.AlertSettingsScreen
import com.focusflow.app.feature.alerts.AlertSettingsViewModel
import com.focusflow.app.feature.analytics.AnalyticsScreen
import com.focusflow.app.feature.analytics.AnalyticsViewModel
import com.focusflow.app.feature.containerViewModel
import com.focusflow.app.feature.device.DeviceScreen
import com.focusflow.app.feature.device.DeviceViewModel
import com.focusflow.app.feature.home.HomeScreen
import com.focusflow.app.feature.home.HomeViewModel
import com.focusflow.app.feature.lab.AlgorithmLabScreen
import com.focusflow.app.feature.lab.AlgorithmLabViewModel
import com.focusflow.app.feature.legal.TermsScreen
import com.focusflow.app.feature.onboarding.OnboardingScreen
import com.focusflow.app.feature.physiology.PhysiologyScreen
import com.focusflow.app.feature.physiology.PhysiologyViewModel
import com.focusflow.app.feature.profile.ProfileScreen
import com.focusflow.app.feature.profile.ProfileViewModel
import com.focusflow.app.feature.report.ReportViewModel
import com.focusflow.app.feature.report.StudyReportScreen
import com.focusflow.app.feature.timestudio.TimeStudioScreen
import com.focusflow.app.feature.timestudio.TimeStudioViewModel
import com.focusflow.app.feature.usage.UsageScreen
import com.focusflow.app.feature.usage.UsageViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            AppRoot()
        }
    }

    override fun onDestroy() {
        // 用户真正退出应用（返回退出 / 从最近任务划掉）时自动暂停正在进行的专注计时，
        // 避免退出后计时与正向计时在后台一直继续；仅切到其他应用（用于分心检测）不会触发。
        if (isFinishing) {
            val container = (application as? FocusFlowApp)?.container
            container?.studySessionManager?.requestAutoPauseOnAppExit()
        }
        super.onDestroy()
    }
}

/** 底部导航四个主要入口：首页 / 专注 / 分析 / 设备；设置与工具收进「我的」 */
private val mainRoutes = listOf("home", "timing", "analytics", "device")

/** 底部导航项常量：只创建一次，避免 MainShell 每次重组重新分配列表与项对象 */
private val mainNavItems = listOf(
    GlassNavItem("首页", Icons.Outlined.Home, Icons.Rounded.Home),
    GlassNavItem("专注", Icons.Outlined.Timer, Icons.Rounded.Timer),
    GlassNavItem("分析", Icons.Outlined.Insights, Icons.Rounded.Insights),
    GlassNavItem("设备", Icons.Outlined.Bluetooth, Icons.Rounded.Bluetooth)
)

/** 进入主系统入场动画时长（毫秒）：完整展示品牌开屏与光环扩散，不再一闪而过 */
private const val EnterAnimMs = 2000

/**
 * 启动状态机（基于 DataStore 中的 onboardingCompleted / termsAccepted）：
 *  1. 读取中（prefs == null）→ 轻量品牌闪屏，避免引导/协议/主页之间闪现；
 *  2. 未完成引导（新用户）→ Onboarding（4 页，最后写入 onboardingCompleted=true），随后自动进入协议页；
 *  3. 未同意协议（新用户完成引导后 / 老用户升级后）→ TermsScreen：
 *     - 「同意并继续」写入 termsAccepted=true → 进入主界面；
 *     - 「拒绝并退出」不写同意标记并 finishAffinity()，下次启动仍拦截在协议页；
 *  4. 已同意（onboardingCompleted && termsAccepted）→ 现有 MainShell。
 */
@Composable
fun AppRoot() {
    val context = LocalContext.current
    val container = (context.applicationContext as FocusFlowApp).container
    val prefsOrNull by container.preferences.flow
        .collectAsStateWithLifecycle<UserPrefs?>(initialValue = null)
    val scope = rememberCoroutineScope()

    val prefs = prefsOrNull
    if (prefs == null) {
        AppBackground { StartupSplash() }
        return
    }

    val light = when (prefs.themeMode) {
        "light" -> true
        "dark" -> false
        else -> !isSystemInDarkTheme() // system：跟随手机系统深浅色
    }
    if (PulseColors.isLight != light) {
        PulseColors.setLight(light)
    }

    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = light
            controller.isAppearanceLightNavigationBars = light
        }
    }

    val quality = glassQualityOf(prefs.glassMode)
    FocusFlowTheme(light = light) {
        LiquidGlassTheme(
            colors = if (light) PulseGlassLightColors else PulseGlassColors,
            quality = quality
        ) {
            val ready = prefs.onboardingCompleted && prefs.termsAccepted
            // 首次进入主系统（冷启动或从引导/协议进入）播放一次开屏入场动画：
            // 品牌标识 + 光环扩散 → 幕布淡出露出主界面；只做透明度/缩放/自绘，无模糊离屏层。
            var playEnterFx by remember { mutableStateOf(ready) }
            var wasReady by remember { mutableStateOf(ready) }
            LaunchedEffect(ready) {
                if (ready && !wasReady) playEnterFx = true
                wasReady = ready
            }
            AppBackground {
                when {
                    !prefs.onboardingCompleted -> OnboardingScreen(
                        container = container,
                        onFinish = { /* DataStore 更新后状态机接着进入主Shell（已含协议同意） */ }
                    )
                    !prefs.termsAccepted -> TermsScreen(
                        onAgree = {
                            // 写入 termsAccepted=true 后状态机自动进入 MainShell
                            scope.launch { container.preferences.setTermsAccepted(true) }
                        },
                        onDecline = {
                            // 不写同意标记：下次启动仍会被协议页拦截
                            findActivity(context)?.finishAffinity()
                        }
                    )
                    else -> MainEnterStage(
                        playing = playEnterFx,
                        onFinished = { playEnterFx = false }
                    ) { MainShell(container = container) }
                }
            }
        }
    }
}

/**
 * 进入主系统的入场转场：
 *  - 主界面从 0.982 缩放 + 轻微上移 + 淡入到正常状态；
 *  - 上层覆盖一层深色幕布 + 品牌光环扩散并淡出，露出主界面。
 * 只用 graphicsLayer 与单个 Canvas 绘制，无模糊/离屏层；进度只在绘制阶段读取，
 * 动画期间不触发重组；时长 860ms，避免阻塞首帧与拖慢进入主页。
 */
@Composable
private fun MainEnterStage(
    playing: Boolean,
    onFinished: () -> Unit,
    content: @Composable () -> Unit
) {
    val progress = remember(playing) { Animatable(if (playing) 0f else 1f) }
    LaunchedEffect(playing) {
        if (playing) {
            progress.animateTo(1f, tween(EnterAnimMs, easing = FastOutSlowInEasing))
            onFinished()
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        EnterContent(progress = progress, playing = playing) { content() }
        // 动画结束后直接移出覆盖层，避免常驻一个全屏 Canvas 与文字节点
        if (playing) EnterOverlay(progress = progress)
    }
}

@Composable
private fun EnterContent(
    progress: Animatable<Float, AnimationVector1D>,
    playing: Boolean,
    content: @Composable () -> Unit
) {
    // 仅在入场动画期间挂 graphicsLayer（缩放 / 位移 / 透明度）；结束后移除图层，
    // 主界面直接绘制，避免常驻离屏层拖慢滚动与导航切换。
    val layerModifier = if (playing) {
        Modifier.graphicsLayer {
            val p = progress.value
            val settle = ((p - 0.34f) / 0.66f).coerceIn(0f, 1f)
            alpha = 0.25f + 0.75f * settle
            val s = 0.982f + 0.018f * settle
            scaleX = s
            scaleY = s
            translationY = (1f - settle) * 14.dp.toPx()
        }
    } else {
        Modifier
    }
    Box(modifier = Modifier.fillMaxSize().then(layerModifier)) { content() }
}

@Composable
private fun EnterOverlay(progress: Animatable<Float, AnimationVector1D>) {
    // 进度只在绘制阶段读取（Canvas 绘制 lambda 与 graphicsLayer 块），动画期间零重组
    Canvas(modifier = Modifier.fillMaxSize()) {
        val p = progress.value
        if (p >= 1f) return@Canvas
        val scrim = 1f - ((p - 0.64f) / 0.36f).coerceIn(0f, 1f)
        if (scrim <= 0f) return@Canvas
        drawRect(color = androidx.compose.ui.graphics.Color(0xFF06100F).copy(alpha = 0.98f * scrim))
        val cx = size.width / 2f
        val cy = size.height / 2f
        val minSide = size.minDimension
        val glowR = minSide * (0.18f + 0.62f * p)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    PulseColors.mint.copy(alpha = 0.30f * scrim),
                    androidx.compose.ui.graphics.Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = glowR
            ),
            radius = glowR,
            center = Offset(cx, cy)
        )
        drawCircle(
            color = PulseColors.mint.copy(alpha = 0.62f * scrim),
            radius = minSide * (0.08f + 0.50f * p),
            center = Offset(cx, cy),
            style = Stroke(width = 1.6.dp.toPx())
        )
        drawCircle(
            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.24f * scrim),
            radius = minSide * (0.04f + 0.36f * p),
            center = Offset(cx, cy),
            style = Stroke(width = 1.dp.toPx())
        )
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = progress.value
                // 品牌标识：前 16% 淡入，中间保持展示，最后 20% 淡出
                val logoAlpha = if (p < 0.76f) {
                    (p / 0.16f).coerceIn(0f, 1f)
                } else {
                    (1f - (p - 0.76f) / 0.20f).coerceIn(0f, 1f)
                }
                alpha = logoAlpha
                val sc = 0.90f + 0.14f * p
                scaleX = sc
                scaleY = sc
            },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        MicroLabel("FOCUS · 专注记录与行为分析", color = PulseColors.mint.copy(alpha = 0.95f))
        Spacer(Modifier.height(14.dp))
        Text(
            text = "心迹 PULSE",
            color = androidx.compose.ui.graphics.Color(0xFFF2F7F5),
            fontFamily = SoraFamily,
            fontSize = 38.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.8).sp
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "了解你的自习专注状态",
            color = PulseColors.textSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center
        )
    }
}

/** 启动状态读取中的轻量品牌闪屏（不依赖主题设置，避免首帧闪烁） */
@Composable
private fun StartupSplash() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        MicroLabel("FOCUS · 专注记录与行为分析", color = PulseColors.mint.copy(alpha = 0.9f))
        Spacer(Modifier.height(12.dp))
        Text(
            text = "心迹 PULSE",
            color = PulseColors.textPrimary,
            fontFamily = SoraFamily,
            fontSize = 30.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.6).sp
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "了解你的自习专注状态",
            color = PulseColors.textSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center
        )
    }
}

private fun findActivity(context: Context): Activity? {
    var ctx: Context = context
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

@Composable
private fun MainShell(container: AppContainer) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showNavBar = currentRoute == null || currentRoute in mainRoutes
    val scope = rememberCoroutineScope()

    // 底部轻量玻璃采用纯绘制方案（不再用 Haze 全屏离屏抓取 / 模糊 / 着色器），
    // 避免页面滚动、切换时整屏逐帧模糊造成卡顿；单层 Box 减少一层布局节点。
    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = "home",
            modifier = Modifier.fillMaxSize(),
            // 全局「一镜到底」轻量转场：淡入 + 微缩放 + 轻微纵向位移，纯变换无离屏模糊，切换连贯且不卡顿
            enterTransition = {
                fadeIn(PulseMotion.tweenStandard()) +
                    scaleIn(
                        initialScale = 0.985f,
                        animationSpec = PulseMotion.tweenEnter()
                    ) +
                    slideInVertically(
                        initialOffsetY = { it / 48 },
                        animationSpec = PulseMotion.tweenEnter()
                    )
            },
            exitTransition = {
                fadeOut(PulseMotion.tweenFast()) +
                    scaleOut(
                        targetScale = 0.992f,
                        animationSpec = PulseMotion.tweenFast()
                    )
            },
            popEnterTransition = {
                fadeIn(PulseMotion.tweenStandard()) +
                    scaleIn(
                        initialScale = 0.99f,
                        animationSpec = PulseMotion.tweenEnter()
                    )
            },
            popExitTransition = {
                fadeOut(PulseMotion.tweenFast()) +
                    scaleOut(
                        targetScale = 0.988f,
                        animationSpec = PulseMotion.tweenFast()
                    ) +
                    slideOutVertically(
                        targetOffsetY = { it / 60 },
                        animationSpec = PulseMotion.tweenFast()
                    )
            }
        ) {
            composable("home") {
                val vm: HomeViewModel = containerViewModel { HomeViewModel(it) }
                HomeScreen(vm = vm, navController = navController)
            }
            composable("timing") {
                val vm: TimeStudioViewModel = containerViewModel { TimeStudioViewModel(it) }
                TimeStudioScreen(vm = vm, navController = navController)
            }
            composable("analytics") {
                val vm: AnalyticsViewModel = containerViewModel { AnalyticsViewModel(it) }
                AnalyticsScreen(vm = vm, navController = navController)
            }
            composable("device") {
                val vm: DeviceViewModel = containerViewModel { DeviceViewModel(it) }
                DeviceScreen(vm = vm, navController = navController)
            }
            composable("profile") {
                val vm: ProfileViewModel = containerViewModel { ProfileViewModel(it) }
                ProfileScreen(
                    vm = vm,
                    onReplayOnboarding = {
                        scope.launch { container.preferences.setOnboardingCompleted(false) }
                    },
                    onOpenUsage = { navController.navigate("usage") },
                    onOpenAlerts = { navController.navigate("alerts") },
                    onOpenLab = { navController.navigate("lab") },
                    onOpenAbout = { navController.navigate("about") },
                    onOpenDonate = { navController.navigate("donate") },
                    onOpenTerms = { navController.navigate("terms") }
                )
            }
            composable("about") {
                AboutScreen(navController = navController)
            }
            composable("donate") {
                DonateScreen(navController = navController)
            }
            composable("terms") {
                // 只读模式：隐藏同意/拒绝按钮，仅提供返回
                TermsScreen(
                    onAgree = {},
                    onDecline = {},
                    readonly = true,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("physiology") {
                val vm: PhysiologyViewModel = containerViewModel { PhysiologyViewModel(it) }
                PhysiologyScreen(vm = vm, navController = navController)
            }
            composable("usage") {
                val vm: UsageViewModel = containerViewModel { UsageViewModel(it) }
                UsageScreen(vm = vm, navController = navController)
            }
            composable("alerts") {
                val vm: AlertSettingsViewModel = containerViewModel { AlertSettingsViewModel(it) }
                AlertSettingsScreen(vm = vm, navController = navController)
            }
            composable("lab") {
                val vm: AlgorithmLabViewModel = containerViewModel { AlgorithmLabViewModel(it) }
                AlgorithmLabScreen(vm = vm, navController = navController)
            }
            composable(
                route = "report/{sessionId}",
                arguments = listOf(navArgument("sessionId") { type = NavType.LongType })
            ) { entry ->
                val sessionId = entry.arguments?.getLong("sessionId") ?: 0L
                val vm: ReportViewModel = containerViewModel(key = "report_$sessionId") {
                    ReportViewModel(it, sessionId)
                }
                StudyReportScreen(vm = vm, navController = navController)
            }
        }

        if (showNavBar) {
            val selectedIndex = mainRoutes.indexOf(currentRoute).coerceAtLeast(0)
            LiquidGlassNavBar(
                items = mainNavItems,
                selectedIndex = selectedIndex,
                onItemSelected = { index ->
                    val route = mainRoutes.getOrNull(index)
                    if (route != null && route != currentRoute) {
                        // 不用 saveState/restoreState：restoreState 在部分版本会导致
                        // NavHost 不重组（页面卡死在旧 tab），这里用可靠的 popUpTo + singleTop
                        navController.navigate(route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                inclusive = false
                            }
                            launchSingleTop = true
                        }
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}
