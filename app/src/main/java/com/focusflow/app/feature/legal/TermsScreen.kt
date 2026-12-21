package com.focusflow.app.feature.legal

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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focusflow.app.design.components.GhostButton
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.IconButtonGhost
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PanelCornerCompact
import com.focusflow.app.design.components.PrimaryButton
import com.focusflow.app.design.components.ThinProgress
import com.focusflow.app.design.theme.MonoFamily
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily

/** 协议章节：编号 + 标题 + 段落 + 要点列表（纯文本渲染，避免模板化 Markdown 解析） */
private data class LegalSection(
    val index: String,
    val title: String,
    val paragraphs: List<String> = emptyList(),
    val bullets: List<String> = emptyList()
)

/**
 * 协议正文：所有内容基于项目真实实现编写，不编造法律承诺、联系方式或应用自身许可证。
 *  - 未申请网络权限、无账号、无统计/广告 SDK：以 AndroidManifest.xml 与 build.gradle.kts 为准；
 *  - 专注力为行为信号估算、生理数据不参与评分：以 algorithms/FocusEstimator.kt 为准；
 *  - 开源组件与许可证：与 AboutScreen「开源与第三方组件」保持一致。
 */
private val legalSections = listOf(
    LegalSection(
        index = "01",
        title = "应用定位与性质",
        paragraphs = listOf(
            "心迹 PULSE 是一款帮助用户记录专注时间、识别分心行为、分析应用使用情况，并了解自身专注表现的个人工具。",
            "它不是普通番茄钟，也不是医疗器械或健康诊断工具，不提供医疗、心理或健康诊断服务。"
        ),
        bullets = listOf(
            "专注记录：以正向计时记录每一次自习，暂停时间不计入，并自动汇总今日累计专注时长。",
            "专注力（行为信号估算）：根据专注时长、目标推进与手机使用行为（分心控制、任务连续性等）估算 0–100 分，并展示等级、可信度、分项拆解与原因；数据不足时不出分。",
            "分心识别：在你授权使用情况访问后，识别自习期间的分心应用、分心时长与切换次数。",
            "生理状态（可选）：连接标准 BLE 心率设备后展示心率、HRV 与压力趋势，仅用于自我觉察参考。",
            "专注力评分只使用行为数据（连续专注、有效专注、分心控制等），心率等生理数据不参与专注力评分；所有分数均为算法估算，不保证医学准确性。"
        )
    ),
    LegalSection(
        index = "02",
        title = "数据与隐私",
        paragraphs = listOf(
            "本应用采用本地优先设计：你的数据保存在你自己的设备上，不经过任何服务器。"
        ),
        bullets = listOf(
            "全部数据保存在本机应用私有目录（Room 数据库 + DataStore），包括心率采样、自习记录、计时历史、应用分类与专注属性、重要日期、设备记录与各项设置。",
            "无账号体系：不需要注册或登录，不收集姓名、手机号、邮箱等身份信息。",
            "未申请网络权限（INTERNET）：应用无法访问网络，不会向任何服务器上传数据。",
            "不集成第三方统计、广告或追踪 SDK。",
            "可导出与清空：你可以在「我的 → 数据与隐私」导出 JSON 备份，或一键清空全部本地数据（清空后不可恢复）。",
            "卸载即删除：卸载应用后，本机保存的全部数据随之删除。",
            "使用情况访问权限仅用于读取应用使用时长、切换次数等元数据，不读取聊天内容、密码、输入内容或屏幕内容。",
            "桌面小组件仅读取本机已保存的数据，不涉及任何网络传输。"
        )
    ),
    LegalSection(
        index = "03",
        title = "权限说明",
        paragraphs = listOf(
            "以下权限均为按需使用，逐项说明用途与可拒绝性；不授予任何可选权限，仍可使用计时与专注记录。"
        ),
        bullets = listOf(
            "蓝牙 / 附近设备：用于搜索并连接标准 BLE 心率设备。Android 12 及以上申请「附近设备」权限（不用于位置推断）；Android 11 及以下使用蓝牙与位置信息权限，仅用于连接心率设备。可拒绝，不连接设备不影响计时与专注记录。",
            "通知：用于专注状态监测前台服务通知、提醒中心提醒与倒计时结束提醒。可拒绝，仅影响提醒展示。",
            "心率 / 身体传感器：Android 12–15 申请「身体传感器」权限，Android 16 及以上申请「心率」权限，用于心率监测前台服务；Android 11 及以下无需单独申请。可拒绝，未授权时前台服务退化为普通连接模式。",
            "使用情况访问（需在系统设置手动授予）：仅读取应用使用元数据，用于分心识别与专注行为分析。可拒绝，未授权时不分析分心应用，仍可使用计时与专注记录。",
            "精确闹钟与开机恢复：用于倒计时结束在锁屏、后台或进程被回收时仍准时提醒，并在设备重启后恢复未完成的倒计时。可拒绝，未授权时倒计时仍可使用，但后台提醒可能延迟。",
            "前台服务与震动：用于专注期间持续监测状态、播放倒计时提示音与发送提醒。"
        )
    ),
    LegalSection(
        index = "04",
        title = "使用建议与用户责任",
        paragraphs = listOf(
            "本应用提供的专注力、压力趋势、洞察与报告均为统计与算法估算结果，仅用于帮助你了解自己的学习状态。"
        ),
        bullets = listOf(
            "请结合自身实际情况理性看待分数与提醒，不要将其作为评价自己或他人的唯一依据。",
            "应用不保证提醒一定准时送达：系统省电策略、权限被收回、设备关机或应用被强制停止都可能导致提醒延迟或缺失。",
            "请自行妥善保管设备；卸载应用、清除应用数据、设备损坏或丢失都可能导致本地数据丢失，本应用不提供云端备份与恢复。",
            "你应合法、合理地使用本应用，不得利用本应用从事任何违法活动。"
        )
    ),
    LegalSection(
        index = "05",
        title = "免责声明",
        paragraphs = listOf(
            "在法律法规允许的范围内："
        ),
        bullets = listOf(
            "本应用为开源学习用途，仅用于技术研究和个人自用，严禁用于商业用途或违反法律法规的行为。",
            "本应用按「现状」提供，不对估算结果的准确性、完整性或适用性作出保证。",
            "专注力、压力趋势、精神疲劳等均为算法估算，不构成医疗诊断、治疗建议或专业心理、健康意见；如有健康方面的疑问，请咨询专业医疗机构或人员。",
            "因系统限制、权限未授予或设备兼容性（如蓝牙心率设备不支持、心率数据中断）导致的功能异常或数据缺失，本应用不承担相应责任。",
            "因你自行卸载、清空数据或设备损坏导致的数据丢失，本应用不承担恢复责任。",
            "使用本应用产生的一切风险均由使用者自行承担，开发者（心迹 PULSE 开发团队）不承担任何责任。"
        )
    ),
    LegalSection(
        index = "06",
        title = "开源与第三方组件",
        paragraphs = listOf(
            "本应用使用了以下开源组件，均按其各自许可证使用："
        ),
        bullets = listOf(
            "Jetpack Compose（UI / Foundation / Material3 / Icons）— Apache-2.0",
            "AndroidX Navigation Compose / Lifecycle / Room / DataStore / WorkManager / Glance — Apache-2.0",
            "Kotlin / Kotlin Coroutines — Apache-2.0",
            "字体 Sora、JetBrains Mono — SIL Open Font License 1.1"
        )
    ),
    LegalSection(
        index = "07",
        title = "未成年人使用",
        paragraphs = listOf(
            "若你未满 18 周岁，请在法定监护人的陪同与指导下阅读本协议，并在取得监护人同意后使用本应用。监护人应关注未成年人的使用情况与数据管理。"
        )
    ),
    LegalSection(
        index = "08",
        title = "协议变更与联系",
        bullets = listOf(
            "本协议可能随功能迭代或法律法规变化而更新；更新后的协议会随应用版本发布，并在本页面展示，请在使用前留意。",
            "若你不同意更新后的协议，请停止使用并卸载本应用；继续使用视为接受更新后的协议。",
            "项目暂无公开邮箱与外部反馈链接；如有建议或问题，可通过应用内「我的 → 关于 → 请作者喝奶茶」页面或项目说明中的渠道联系作者。"
        )
    ),
    LegalSection(
        index = "09",
        title = "确认",
        paragraphs = listOf(
            "点击「同意并继续」即表示你已阅读并理解本协议全部内容，特别是应用定位、数据与隐私、权限说明与免责声明，并同意按本协议使用本应用。若你不同意，请点击「拒绝并退出」。"
        )
    )
)

/**
 * 用户协议与隐私政策页。
 *  - 首次启动 / 未同意（readonly = false）：必须滚动阅读至末尾并勾选「我已阅读并同意」后才能点「同意并继续」；
 *    「拒绝并退出」由调用方处理（不写同意标记并退出应用）。
 *  - 只读模式（readonly = true，从「关于」「我的」进入）：隐藏同意/拒绝，提供返回。
 */
@Composable
fun TermsScreen(
    onAgree: () -> Unit,
    onDecline: () -> Unit,
    readonly: Boolean = false,
    onBack: (() -> Unit)? = null
) {
    val scrollState = rememberScrollState()
    val backAction: () -> Unit = onBack ?: onDecline
    var contentLaidOut by remember { mutableStateOf(false) }

    // 滚动到底检测：布局完成后，距离底部 32px 以内（或内容无需滚动）即视为读完全文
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
    val readProgress by remember {
        derivedStateOf {
            val max = scrollState.maxValue
            if (max <= 0) 1f else (scrollState.value.toFloat() / max).coerceIn(0f, 1f)
        }
    }
    // 读到末尾后锁存：底部区域展开会略微压缩滚动视口（maxValue 增大），锁存避免边界抖动
    var reachedEnd by remember { mutableStateOf(false) }
    LaunchedEffect(hasReachedEnd) {
        if (hasReachedEnd) reachedEnd = true
    }
    var agreed by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // ── 顶部：品牌小标（只读模式带返回）+ 标题 + 副标题 ──
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(top = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (readonly) {
                    IconButtonGhost(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        onClick = backAction,
                        size = 36.dp
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    text = "心迹 PULSE",
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.width(8.dp))
                MicroLabel("LEGAL · 协议与隐私", color = PulseColors.mint.copy(alpha = 0.9f))
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "用户协议与隐私政策",
                color = PulseColors.textPrimary,
                fontFamily = SoraFamily,
                fontSize = 25.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp,
                lineHeight = 31.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (readonly) {
                    "当前生效版本 · 只读查看"
                } else {
                    "使用前请仔细阅读以下内容。同意后才能开始使用；不同意请退出应用。"
                },
                color = PulseColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
        }

        Spacer(Modifier.height(12.dp))

        // ── 协议正文（可滚动） ──
        InkPanel(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 20.dp),
            cornerRadius = PanelCornerCompact,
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

        // ── 底部操作区 ──
        if (readonly) {
            PrimaryButton(
                text = "返回",
                onClick = backAction,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
            )
            Spacer(Modifier.height(16.dp))
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
            ) {
                if (!reachedEnd) {
                    // 未读完：只显示阅读进度与提示，勾选与同意按钮不出现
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
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "请滑动阅读至协议末尾，读完后即可勾选同意。",
                        color = PulseColors.textSecondary,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(10.dp))
                } else {
                    // 已读完：勾选「我已阅读并同意」后才允许同意
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(PulseColors.surfaceTint)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { agreed = !agreed }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = agreed,
                            onCheckedChange = { agreed = it },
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
                            "请先勾选上方复选框，才能点击「同意并继续」。"
                        },
                        color = if (agreed) PulseColors.textMuted else PulseColors.amber,
                        fontSize = 10.sp,
                        lineHeight = 15.sp
                    )
                    Spacer(Modifier.height(10.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GhostButton(
                        text = "拒绝并退出",
                        tint = PulseColors.textSecondary,
                        onClick = onDecline,
                        modifier = Modifier.weight(1f)
                    )
                    PrimaryButton(
                        text = when {
                            !reachedEnd -> "请先阅读全文"
                            agreed -> "同意并继续"
                            else -> "请先勾选同意"
                        },
                        icon = if (reachedEnd && agreed) Icons.Rounded.Check else null,
                        enabled = reachedEnd && agreed,
                        onClick = onAgree,
                        modifier = Modifier.weight(1.35f)
                    )
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }
}

/** 协议正文内容（不含滚动容器），供协议页与引导页「阅读协议」步骤复用 */
@Composable
fun LegalSectionsContent() {
    MicroLabel("TERMS & PRIVACY · 全文", color = PulseColors.textMuted)
    Spacer(Modifier.height(12.dp))
    legalSections.forEachIndexed { i, section ->
        if (i > 0) {
            Spacer(Modifier.height(14.dp))
            Hairline()
            Spacer(Modifier.height(14.dp))
        }
        LegalSectionBlock(section)
    }
    Spacer(Modifier.height(18.dp))
    Hairline()
    Spacer(Modifier.height(12.dp))
    Text(
        text = "心迹 PULSE · 本地优先 · 无账号 · 无网络上传",
        color = PulseColors.textMuted,
        fontSize = 10.sp,
        lineHeight = 15.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun LegalSectionBlock(section: LegalSection) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = section.index,
                color = PulseColors.mint,
                fontFamily = MonoFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .width(24.dp)
                    .padding(top = 2.dp)
            )
            Text(
                text = section.title,
                color = PulseColors.textPrimary,
                fontFamily = SoraFamily,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
        }
        if (section.paragraphs.isNotEmpty() || section.bullets.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Column(modifier = Modifier.padding(start = 24.dp)) {
                section.paragraphs.forEachIndexed { i, paragraph ->
                    if (i > 0) Spacer(Modifier.height(6.dp))
                    Text(
                        text = paragraph,
                        color = PulseColors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 19.sp
                    )
                }
                section.bullets.forEachIndexed { i, bullet ->
                    if (i > 0 || section.paragraphs.isNotEmpty()) Spacer(Modifier.height(7.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(PulseColors.mint)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = bullet,
                            color = PulseColors.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 19.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
