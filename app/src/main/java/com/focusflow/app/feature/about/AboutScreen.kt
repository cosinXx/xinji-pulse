package com.focusflow.app.feature.about

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.focusflow.app.R
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.IconButtonGhost
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PanelCornerCompact
import com.focusflow.app.design.components.PrimaryButton
import com.focusflow.app.design.components.SectionHeader
import com.focusflow.app.design.theme.MonoFamily
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily

@Composable
fun AboutScreen(navController: NavController) {
    val context = LocalContext.current
    val versionName = remember(context) {
        runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            info.versionName.orEmpty()
        }.getOrDefault("")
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
        // ── 顶部导航 ──
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButtonGhost(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
                onClick = { navController.popBackStack() },
                size = 40.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                MicroLabel("ABOUT · 关于应用", color = PulseColors.mint.copy(alpha = 0.9f))
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "关于应用",
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // ── 品牌信息 ──
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 20.dp) {
            val iconShape = remember { RoundedCornerShape(24.dp) }
            val iconBrush = remember {
                Brush.verticalGradient(
                    listOf(Color(0xFF0A1E20), Color(0xFF071417), Color(0xFF04090A))
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .clip(iconShape)
                        .background(iconBrush)
                        .border(1.dp, PulseColors.hairlineStrong, iconShape),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = "心迹 PULSE 应用图标",
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = 1.16f
                                scaleY = 1.16f
                            }
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "心迹 PULSE",
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(5.dp))
                MicroLabel(
                    text = if (versionName.isNotBlank()) "VERSION · v$versionName" else "VERSION",
                    color = PulseColors.mint
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "了解你的自习专注状态，记录专注行为，识别分心，改善专注表现。",
                    color = PulseColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        // ── 用户协议与隐私政策（只读查看） ──
        Spacer(Modifier.height(16.dp))
        InkPanel(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = PanelCornerCompact,
            contentPadding = 16.dp,
            onClick = { navController.navigate("terms") }
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(PulseColors.mint.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Description,
                        contentDescription = null,
                        tint = PulseColors.mint,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "用户协议与隐私政策",
                        color = PulseColors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "查看当前生效的协议全文、数据与隐私说明与免责声明（只读）",
                        color = PulseColors.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = PulseColors.textMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // ── 应用简介 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "INTRO · 应用简介")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            Text(
                text = "心迹 PULSE 是一款帮助用户记录专注时间、识别分心行为、分析应用使用情况，并了解自身专注表现的工具。通过专注记录、应用分类、数据统计和趋势分析，让用户更直观地了解自己的时间使用情况，逐步建立更好的专注习惯。",
                color = PulseColors.textSecondary,
                fontSize = 13.sp,
                lineHeight = 21.sp
            )
        }

        // ── 核心功能 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "FEATURES · 核心功能")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            InfoBlock(
                title = "专注记录",
                body = "正向计时记录每一次自习，暂停时间不计入；今日累计专注时长自动汇总，随时回看。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "专注力（行为信号估算）",
                body = "结合连续专注、有效专注、分心控制等行为信号，估算 0–100 的专注力，展示等级、可信度、分项拆解与原因；数据不足时不出分。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "分心识别",
                body = "授权使用情况访问后，识别自习期间的分心应用、分心时长、进入次数与按小时分布；未授权时不分析分心应用，仍可使用计时与专注记录。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "应用使用分析",
                body = "支持应用分类与专注属性（专注 / 中性 / 分心 / 不参与）自定义；修改会按当前规则同步重算历史统计，并明确提示影响范围。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "专注趋势与报告",
                body = "今日概览、7 天 / 30 天专注趋势、分心趋势、每日专注报告与规律洞察；结论基于真实统计，数据不足时明确提示，不编造原因。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "生理状态监测（可选）",
                body = "连接标准 BLE 心率设备后查看心率、HRV 与生理趋势；仅用于了解生理变化，不用于医学诊断，且生理数据不参与专注力评分。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "提醒中心与桌面小组件",
                body = "分心应用、长时间专注、心率中断、倒计时等场景提醒可独立开关；桌面小组件展示今日累计专注时长、专注状态与快捷开始。"
            )
        }

        // ── 使用说明 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "USAGE · 使用说明")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            InfoBlock(
                index = "01",
                title = "开始专注",
                body = "在首页或专注页开始计时；如需生理数据，可在「设备」页连接标准 BLE 心率设备（可选，不连接不影响专注记录与分析）。"
            )
            Spacer(Modifier.height(12.dp))
            InfoBlock(
                index = "02",
                title = "授权使用情况访问",
                body = "用于识别自习期间的分心应用与分析应用使用情况；未授权时仍可使用计时与专注记录，只是不分析分心应用。"
            )
            Spacer(Modifier.height(12.dp))
            InfoBlock(
                index = "03",
                title = "查看分析与报告",
                body = "在分析页查看今日概览、专注趋势、分心分布、深度分析与专注报告；数据不足或未授权时会明确说明原因。"
            )
            Spacer(Modifier.height(12.dp))
            InfoBlock(
                index = "04",
                title = "个性化设置与数据管理",
                body = "在「我的」中设置今日累计专注目标、提醒、主题与玻璃效果，并随时导出 JSON 备份或清空全部本地数据。"
            )
        }

        // ── 权限用途说明 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "PERMISSIONS · 权限用途说明")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            InfoBlock(
                title = "蓝牙 / 附近设备",
                body = "用于搜索并连接标准 BLE 心率设备。Android 12 及以上申请「附近设备」权限（不用于位置推断）；Android 11 及以下使用蓝牙与位置信息权限，仅用于连接心率设备。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "通知",
                body = "用于显示专注状态监测前台服务通知、提醒中心提醒与倒计时结束提醒。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "心率 / 身体传感器",
                body = "Android 12–15 申请「身体传感器」权限，Android 16 及以上申请「心率」权限，用于心率监测前台服务；Android 11 及以下无需单独申请。未授权时仍可连接设备读取标准 BLE 心率广播，但前台服务退化为普通连接模式。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "使用情况访问（系统设置手动授予）",
                body = "仅读取应用使用时长、切换次数等元数据，用于分心应用识别与专注行为分析；不读取聊天内容、密码或屏幕内容。未授权时无法分析分心应用，不影响计时与专注记录。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "精确闹钟与开机恢复（倒计时可靠性）",
                body = "倒计时结束通过系统闹钟调度，Android 12 及以上可能需要在系统设置中允许「闹钟和提醒」，以确保锁屏、后台或进程被回收时仍准时提醒；设备重启后用于恢复未完成的倒计时。未授权时倒计时仍可使用，但后台提醒可能延迟。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "前台服务与震动",
                body = "用于在专注期间持续监测状态、播放倒计时提示音与发送提醒。所有权限仅在本机使用，应用未申请网络权限，不会上传任何数据。"
            )
        }

        // ── 隐私政策 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "PRIVACY · 隐私政策")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            InfoBlock(
                title = "全本地存储",
                body = "心率采样、自习记录、计时历史、应用分类、专注属性与各项设置全部保存在本机（Room 数据库 + DataStore）。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "无账号、无网络、无上传",
                body = "应用不需要注册账号，未申请网络权限，不会向任何服务器上传数据，也不集成第三方统计、广告或追踪 SDK。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "可导出与清空",
                body = "你可以在「我的 → 数据与隐私」随时导出 JSON 备份，或一键清空全部本地数据；清空后不可恢复。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "卸载即删除",
                body = "卸载应用后，本机保存的全部数据随之删除。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "非医疗声明",
                body = "专注力、压力趋势等均为基于行为与生理信号的算法估算，仅用于自我觉察参考，不构成医疗诊断或治疗建议。"
            )
        }

        // ── 开源与第三方组件 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "OPEN SOURCE · 开源与第三方组件")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            ComponentRow("Jetpack Compose（UI / Foundation / Material3 / Icons）", "Apache-2.0")
            Hairline()
            ComponentRow("AndroidX Navigation Compose", "Apache-2.0")
            Hairline()
            ComponentRow("AndroidX Lifecycle", "Apache-2.0")
            Hairline()
            ComponentRow("AndroidX Room", "Apache-2.0")
            Hairline()
            ComponentRow("AndroidX DataStore", "Apache-2.0")
            Hairline()
            ComponentRow("AndroidX WorkManager", "Apache-2.0")
            Hairline()
            ComponentRow("AndroidX Glance（桌面小组件）", "Apache-2.0")
            Hairline()
            ComponentRow("Kotlin / Kotlin Coroutines", "Apache-2.0")
            Hairline()
            ComponentRow("字体 Sora、JetBrains Mono", "SIL OFL 1.1")
            Hairline()
            ComponentRow("液态玻璃效果参考：LiquidGlass（shenduzhiyou.com / TuDouPn LiquidGlass-Vue）", "MIT")
            Hairline()
            ComponentRow("液态玻璃光学上游：bilalgursen / liquid-glass", "MIT")
            Spacer(Modifier.height(12.dp))
            InfoBlock(
                title = "液态玻璃效果致谢",
                body = "本应用的底部导航栏、分段开关与操作按钮的液态玻璃视觉效果，参考并移植自 https://www.shenduzhiyou.com 的 LiquidGlass 组件库（作者 TuDouPn，开源仓库 TuDouPn/LiquidGlass-Vue，MIT 协议；其光学实现基于 bilalgursen/liquid-glass，MIT 协议）。我们在 Android 端以 AGSL 着色器重新实现了其折射、磨砂、边缘高光、内阴影与焦散等光学特性，并在「关于应用」中保留此出处说明，感谢原作者的优秀设计与开源分享。"
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "以上组件均按其各自开源许可证使用；本应用不引入任何第三方统计、广告或追踪 SDK。",
                color = PulseColors.textMuted,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
        }

        // ── 作者与反馈 ──
        Spacer(Modifier.height(24.dp))
        SectionHeader(label = "AUTHOR · 作者与反馈")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            InfoBlock(
                title = "作者介绍",
                body = "心迹 PULSE 由个人开发者业余时间维护与更新，完全免费开源，不设账号体系，也不设任何付费功能。"
            )
            Hairline(modifier = Modifier.padding(vertical = 10.dp))
            InfoBlock(
                title = "反馈方式",
                body = "暂无公开邮箱与外部反馈链接；如有建议或问题，可通过赞赏页留言或项目说明中的渠道联系作者。"
            )
            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                text = "请作者喝奶茶",
                icon = Icons.Rounded.Favorite,
                onClick = { navController.navigate("donate") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(18.dp))
        Text(
            text = "心迹 PULSE · 本地优先 · 无账号 · 无网络上传",
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun InfoBlock(
    title: String,
    body: String,
    index: String? = null
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        if (index != null) {
            Text(
                text = index,
                color = PulseColors.mint,
                fontFamily = MonoFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .width(22.dp)
                    .padding(top = 2.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(PulseColors.mint)
            )
            Spacer(Modifier.width(9.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = PulseColors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = body,
                color = PulseColors.textSecondary,
                fontSize = 11.sp,
                lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun ComponentRow(name: String, license: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = name,
            color = PulseColors.textPrimary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = license,
            color = PulseColors.textMuted,
            fontFamily = MonoFamily,
            fontSize = 10.sp
        )
    }
}
