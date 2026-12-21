package com.focusflow.app.feature.physiology

import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.TrendingDown
import androidx.compose.material.icons.rounded.TrendingFlat
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.focusflow.app.algorithms.AlgorithmEngine
import com.focusflow.app.algorithms.Availability
import com.focusflow.app.algorithms.HrReading
import com.focusflow.app.algorithms.MetricTrend
import com.focusflow.app.algorithms.PhysiologyResult
import com.focusflow.app.algorithms.StressResult
import com.focusflow.app.bluetooth.BleConnectionState
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.IconButtonGhost
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PrimaryButton
import com.focusflow.app.design.components.SectionHeader
import com.focusflow.app.design.components.StatBlock
import com.focusflow.app.design.components.StatusPill
import com.focusflow.app.design.components.ThinProgress
import com.focusflow.app.design.components.sanitizeLegacyTerms
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily
import com.focusflow.app.timer.StudySessionManager
import com.focusflow.app.timer.StudyState
import com.focusflow.app.timer.StudyUiState
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val PhysiologyDateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm:ss")

/**
 * 生理状态页：展示真实设备采集的心率、HRV、基线对比、趋势与数据可信度；
 * 压力趋势与自习专注力分开展示。仅用于了解生理变化，不用于医学诊断。
 */
@Composable
fun PhysiologyScreen(vm: PhysiologyViewModel, navController: NavController) {
    val live by vm.liveMetrics.collectAsStateWithLifecycle()
    val ui by vm.studyUi.collectAsStateWithLifecycle()
    val conn by vm.connectionStatus.collectAsStateWithLifecycle()
    val lastReading by vm.lastReading.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()

    val connected = conn.state == BleConnectionState.CONNECTED
    val physiology = live?.physiology
    val available = physiology?.availability == Availability.AVAILABLE
    val dataInterrupted = ui.state == StudyState.DATA_INTERRUPTED ||
        (live?.dataAgeMs != null && live!!.dataAgeMs!! > AlgorithmEngine.STALE_MS)
    val calibrating = !available && (physiology?.availability == Availability.CALIBRATING ||
        ui.state == StudyState.CALIBRATING)
    val lastEffectiveAt = when {
        physiology != null && physiology.timestamp > 0L -> physiology.timestamp
        else -> lastReading?.timestamp ?: 0L
    }
    val dataAgeMs = live?.dataAgeMs
    val onOpenDevice: () -> Unit = remember(navController) { { navController.navigate("device") } }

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
                MicroLabel("PHYSIOLOGY · 生理状态监测", color = PulseColors.coral.copy(alpha = 0.9f))
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "生理状态",
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "基于真实 BLE 心率设备数据 · 与自习专注力分开评估，非医疗诊断",
                    color = PulseColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            StatusPill(
                text = when {
                    !connected -> "未连接"
                    dataInterrupted -> "数据中断"
                    calibrating -> "校准中"
                    available -> "评估可用"
                    else -> "暂不可评估"
                },
                color = when {
                    !connected -> PulseColors.textSecondary
                    dataInterrupted -> PulseColors.coral
                    calibrating -> PulseColors.amber
                    available -> PulseColors.mint
                    else -> PulseColors.textMuted
                }
            )
        }

        Spacer(Modifier.height(18.dp))

        // ── 当前心率 / 静息基线 / 相对基线变化 ──
        SectionHeader(label = "VITALS · 当前生理状态")
        Spacer(Modifier.height(10.dp))
        VitalsPanel(
            physiology = physiology,
            available = available,
            connected = connected,
            calibrating = calibrating,
            dataInterrupted = dataInterrupted,
            dataAgeMs = dataAgeMs,
            ui = ui,
            lastReading = lastReading,
            baselineRestingHr = prefs.baselineRestingHr,
            calibrationProgress = live?.calibrationProgress,
            onOpenDevice = onOpenDevice
        )

        Spacer(Modifier.height(22.dp))

        // ── HRV ──
        SectionHeader(label = "HRV · 心率变异性")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            val phys = physiology
            val rmssd = phys?.rmssd
            if (phys != null && phys.availability == Availability.AVAILABLE && rmssd != null) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    StatBlock(
                        label = "RMSSD",
                        value = "${rmssd.toInt()}",
                        unit = "ms",
                        color = PulseColors.mint,
                        valueSize = 22,
                        modifier = Modifier.weight(1f)
                    )
                    StatBlock(
                        label = "SDNN",
                        value = phys.sdnn?.let { "${it.toInt()}" } ?: "—",
                        unit = if (phys.sdnn != null) "ms" else "",
                        color = PulseColors.textPrimary,
                        valueSize = 22,
                        modifier = Modifier.weight(1f)
                    )
                    StatBlock(
                        label = "pNN50",
                        value = phys.pnn50?.let { "${(it.coerceIn(0f, 1f) * 100).toInt()}" } ?: "—",
                        unit = if (phys.pnn50 != null) "%" else "",
                        color = PulseColors.textPrimary,
                        valueSize = 22,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Hairline()
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    StatBlock(
                        label = "HRV 基线（RMSSD）",
                        value = phys.baselineRmssd?.let { "${it.toInt()}" }
                            ?: prefs.baselineHrvRmssd?.let { "${it.toInt()}" } ?: "—",
                        unit = if (phys.baselineRmssd != null || prefs.baselineHrvRmssd != null) "ms" else "",
                        color = PulseColors.textPrimary,
                        valueSize = 20,
                        modifier = Modifier.weight(1f)
                    )
                    StatBlock(
                        label = "RMSSD 相对基线",
                        value = phys.rmssdRatio?.let { String.format(Locale.US, "%.2f", it) } ?: "—",
                        unit = if (phys.rmssdRatio != null) "倍" else "",
                        color = if (phys.rmssdRatio != null) PulseColors.mint else PulseColors.textMuted,
                        valueSize = 20,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                MicroLabel(
                    text = "有效 RR 间期 ${phys.rrCount} 个 · 仅基于真实 RR 间期计算",
                    color = PulseColors.textMuted,
                    fontSize = 9
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = when {
                            !connected -> "未连接设备，HRV 暂不可用"
                            dataInterrupted -> "心率数据中断，HRV 暂不可用"
                            calibrating -> "校准中，HRV 暂不可用"
                            else -> "设备未提供 RR 间期或有效样本不足，HRV 暂不可用"
                        },
                        color = PulseColors.textSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    text = "HRV（RMSSD / SDNN / pNN50）只在设备真实提供 RR 间期时计算与展示，不会伪造数值。",
                    color = PulseColors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                if (prefs.baselineHrvRmssd != null) {
                    Spacer(Modifier.height(10.dp))
                    MicroLabel(
                        text = "个人 HRV 基线（历史 RR 数据）${prefs.baselineHrvRmssd!!.toInt()} ms",
                        color = PulseColors.textMuted,
                        fontSize = 9
                    )
                }
            }
        }

        Spacer(Modifier.height(22.dp))

        // ── 基线对比 ──
        SectionHeader(label = "BASELINE · 基线对比")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            val resting = physiology?.restingHr ?: prefs.baselineRestingHr
            val hrvBase = physiology?.baselineRmssd ?: prefs.baselineHrvRmssd
            InfoRow("静息心率基线", resting?.let { "${it.toInt()} BPM" } ?: "尚未建立")
            Spacer(Modifier.height(10.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            InfoRow("HRV 基线（RMSSD）", hrvBase?.let { "${it.toInt()} ms" } ?: "尚未建立")
            Spacer(Modifier.height(10.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            InfoRow(
                "当前心率相对基线",
                if (available) {
                    val delta = physiology?.hrDeltaPct
                    if (delta == null) "暂不可用" else "${formatDeltaPct(delta)}（${deltaHintShort(delta)}）"
                } else {
                    "暂不可用"
                }
            )
            Spacer(Modifier.height(10.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))
            val rmssdRatio = physiology?.rmssdRatio
            InfoRow(
                "当前 HRV 相对基线",
                if (available && rmssdRatio != null) {
                    String.format(Locale.US, "%.2f 倍", rmssdRatio)
                } else {
                    "暂不可用"
                }
            )
            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(12.dp))
            val samples = prefs.baselineSampleCount.coerceAtMost(30)
            Row(verticalAlignment = Alignment.CenterVertically) {
                MicroLabel("个人基线采样 $samples / 30", color = PulseColors.textSecondary, fontSize = 9)
                Spacer(Modifier.weight(1f))
                MicroLabel(
                    text = if (prefs.baselineUpdatedAt > 0L) "更新于 ${formatDateTime(prefs.baselineUpdatedAt)}" else "尚未更新",
                    color = PulseColors.textMuted,
                    fontSize = 9
                )
            }
            Spacer(Modifier.height(6.dp))
            ThinProgress(
                progress = samples / 30f,
                modifier = Modifier.fillMaxWidth(),
                color = if (samples >= 30) PulseColors.mint else PulseColors.textSecondary,
                height = 2.dp
            )
        }

        Spacer(Modifier.height(22.dp))

        // ── 生理趋势 ──
        SectionHeader(label = "TREND · 生理趋势")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            val trend = physiology?.trend ?: MetricTrend.STABLE
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MicroLabel("趋势方向（窗口内前后半段对比）", color = PulseColors.textMuted, fontSize = 9)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (!available) "数据不足，暂无法判断趋势方向" else when (trend) {
                            MetricTrend.RISING -> "较窗口前半段上升"
                            MetricTrend.FALLING -> "较窗口前半段下降"
                            MetricTrend.STABLE -> "窗口内保持平稳"
                        },
                        color = if (available) PulseColors.textPrimary else PulseColors.textMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                if (available) TrendTag(trend, color = PulseColors.coral)
            }
            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                StatBlock(
                    label = "窗口平均心率",
                    value = if (available) live?.avgHr?.let { "${it.toInt()}" } ?: "—" else "—",
                    unit = if (available && live?.avgHr != null) "BPM" else "",
                    color = if (available) PulseColors.coral else PulseColors.textMuted,
                    valueSize = 20,
                    modifier = Modifier.weight(1f)
                )
                StatBlock(
                    label = "窗口最低 / 最高",
                    value = if (available && live?.minHr != null && live?.maxHr != null) {
                        "${live!!.minHr} / ${live!!.maxHr}"
                    } else {
                        "—"
                    },
                    unit = if (available && live?.minHr != null) "BPM" else "",
                    color = PulseColors.textPrimary,
                    valueSize = 20,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                InfoRow(
                    label = "有效心率采样",
                    value = "${physiology?.hrSampleCount ?: 0} 个",
                    modifier = Modifier.weight(1f)
                )
                InfoRow(
                    label = "窗口时长",
                    value = physiology?.windowMs?.takeIf { it > 0L }?.let { "${it / 1000} 秒" } ?: "—",
                    modifier = Modifier.weight(1f)
                )
            }
            val rrCount = physiology?.rrCount ?: 0
            if (rrCount > 0) {
                Spacer(Modifier.height(10.dp))
                InfoRow("有效 RR 间期数", "$rrCount 个")
            }
        }

        Spacer(Modifier.height(22.dp))

        // ── 数据可信度 / 最近有效测量 / 原因说明 ──
        SectionHeader(label = "QUALITY · 数据可信度")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
            val quality = physiology?.dataQuality ?: 0f
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MicroLabel("数据可信度", color = PulseColors.textSecondary, fontSize = 9)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = if (available) "${(quality.coerceIn(0f, 1f) * 100).toInt()}" else "—",
                            color = when {
                                !available -> PulseColors.textMuted
                                quality >= 0.5f -> PulseColors.mint
                                else -> PulseColors.amber
                            },
                            fontFamily = SoraFamily,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (available) {
                            Spacer(Modifier.width(3.dp))
                            MicroLabel("%", modifier = Modifier.padding(bottom = 4.dp))
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    MicroLabel("可信度说明", color = PulseColors.textMuted, fontSize = 9)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (available) qualityHint(quality) else "数据不足",
                        color = if (available) PulseColors.textSecondary else PulseColors.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            ThinProgress(
                progress = if (available) quality.coerceIn(0f, 1f) else 0f,
                modifier = Modifier.fillMaxWidth(),
                color = when {
                    !available -> PulseColors.textMuted
                    quality >= 0.5f -> PulseColors.mint
                    else -> PulseColors.amber
                }
            )
            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                InfoRow(
                    label = "综合信号质量",
                    value = if (connected) "${((live?.signalQuality ?: 0f).coerceIn(0f, 1f) * 100).toInt()}%" else "—",
                    modifier = Modifier.weight(1f)
                )
                InfoRow(
                    label = "心率采样有效率",
                    value = if (connected) "${((live?.hrQuality ?: 0f).coerceIn(0f, 1f) * 100).toInt()}%" else "—",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(10.dp))
            InfoRow(
                label = "最近有效测量时间",
                value = if (lastEffectiveAt > 0L) {
                    formatDateTime(lastEffectiveAt) + (dataAgeMs?.let { "（${it / 1000} 秒前）" } ?: "")
                } else {
                    "暂无有效测量"
                }
            )
            Spacer(Modifier.height(10.dp))
            InfoRow(
                label = "初始校准",
                value = when {
                    live?.calibrated == true -> "已完成"
                    calibrating -> "进行中 ${(((live?.calibrationProgress ?: ui.calibrationProgress).coerceIn(0f, 1f)) * 100).toInt()}%"
                    !connected -> "未开始"
                    else -> "未完成"
                }
            )
            val reason = physiology?.reason
            if (!reason.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Hairline()
                Spacer(Modifier.height(12.dp))
                MicroLabel("原因说明", color = PulseColors.textSecondary, fontSize = 9)
                Spacer(Modifier.height(5.dp))
                Text(
                    text = sanitizeLegacyTerms(reason),
                    color = PulseColors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }

        Spacer(Modifier.height(22.dp))

        // ── 压力趋势（与自习专注力分开展示） ──
        SectionHeader(label = "STRESS · 压力趋势")
        Spacer(Modifier.height(10.dp))
        StressTrendCard(stress = live?.stress, connected = connected, dataInterrupted = dataInterrupted)

        Spacer(Modifier.height(22.dp))
        Text(
            text = "以上数据仅来自已连接的真实 BLE 心率设备，数据不足时不出分、不伪造；仅用于了解生理变化，不构成医学诊断。",
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            lineHeight = 15.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * 当前生理状态面板：2 秒新鲜度轮询仅在本面板内进行（且仅在连接且有读数时），
 * 页面其他面板不随轮询重组。
 */
@Composable
private fun VitalsPanel(
    physiology: PhysiologyResult?,
    available: Boolean,
    connected: Boolean,
    calibrating: Boolean,
    dataInterrupted: Boolean,
    dataAgeMs: Long?,
    ui: StudyUiState,
    lastReading: HrReading?,
    baselineRestingHr: Float?,
    calibrationProgress: Float?,
    onOpenDevice: () -> Unit
) {
    val polling = connected && lastReading != null
    val now by produceState(System.currentTimeMillis(), polling) {
        value = System.currentTimeMillis()
        while (polling) {
            delay(2000)
            value = System.currentTimeMillis()
        }
    }
    val hrFresh = lastReading?.let { now - it.timestamp <= StudySessionManager.HR_FRESH_MS } == true
    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
        if (available && physiology != null) {
            val currentHrText = physiology.avgHr?.let { "${it.toInt()}" }
                ?: (if (hrFresh) lastReading?.bpm?.toString() else null)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Favorite,
                    contentDescription = null,
                    tint = PulseColors.coral,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(6.dp))
                MicroLabel("当前心率", color = PulseColors.textSecondary)
                Spacer(Modifier.weight(1f))
                TrendTag(physiology.trend, color = PulseColors.coral)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = currentHrText ?: "—",
                    color = PulseColors.coral,
                    fontFamily = SoraFamily,
                    fontSize = 50.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-1.5).sp,
                    lineHeight = 54.sp
                )
                Spacer(Modifier.width(6.dp))
                MicroLabel("BPM", modifier = Modifier.padding(bottom = 10.dp))
            }
            Spacer(Modifier.height(14.dp))
            Hairline()
            Spacer(Modifier.height(14.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                StatBlock(
                    label = "静息心率基线",
                    value = physiology.restingHr?.let { "${it.toInt()}" }
                        ?: baselineRestingHr?.let { "${it.toInt()}" } ?: "—",
                    unit = if (physiology.restingHr != null || baselineRestingHr != null) "BPM" else "",
                    color = PulseColors.textPrimary,
                    valueSize = 20,
                    modifier = Modifier.weight(1f)
                )
                StatBlock(
                    label = "相对基线变化",
                    value = formatDeltaPct(physiology.hrDeltaPct),
                    color = deltaColor(physiology.hrDeltaPct),
                    valueSize = 20,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = deltaHint(physiology.hrDeltaPct),
                color = PulseColors.textMuted,
                fontSize = 10.sp
            )
        } else {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = when {
                            !connected -> "未连接设备"
                            calibrating -> "校准中"
                            dataInterrupted -> "数据中断"
                            else -> "暂不可评估"
                        },
                        color = if (dataInterrupted) PulseColors.coral else PulseColors.textSecondary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = unavailableReason(physiology, ui, connected, calibrating, dataInterrupted, dataAgeMs),
                        color = PulseColors.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
            }
            if (calibrating) {
                val progress = (calibrationProgress ?: ui.calibrationProgress).coerceIn(0f, 1f)
                Spacer(Modifier.height(12.dp))
                ThinProgress(
                    progress = progress,
                    modifier = Modifier.fillMaxWidth(),
                    color = PulseColors.mint
                )
                Spacer(Modifier.height(5.dp))
                MicroLabel(
                    "初始校准 ${(progress * 100).toInt()}% · 需要连续真实心率约 3 分钟",
                    color = PulseColors.textSecondary,
                    fontSize = 9
                )
            }
            if (!connected) {
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    text = "去连接设备",
                    icon = Icons.Rounded.Bluetooth,
                    onClick = onOpenDevice,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(14.dp))
            Hairline()
            Spacer(Modifier.height(14.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                StatBlock(
                    label = "当前心率",
                    value = if (hrFresh) lastReading?.bpm?.toString() ?: "—" else "—",
                    color = if (hrFresh) PulseColors.coral else PulseColors.textMuted,
                    valueSize = 20,
                    modifier = Modifier.weight(1f)
                )
                StatBlock(
                    label = "静息心率基线",
                    value = baselineRestingHr?.let { "${it.toInt()}" } ?: "—",
                    unit = if (baselineRestingHr != null) "BPM" else "",
                    color = PulseColors.textSecondary,
                    valueSize = 20,
                    modifier = Modifier.weight(1f)
                )
                StatBlock(
                    label = "相对基线变化",
                    value = "—",
                    color = PulseColors.textMuted,
                    valueSize = 20,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun StressTrendCard(stress: StressResult?, connected: Boolean, dataInterrupted: Boolean) {
    val ready = stress != null && stress.availability == Availability.AVAILABLE && stress.score != null
    InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel("压力估算 · 0–100", color = PulseColors.amber.copy(alpha = 0.9f), fontSize = 9)
            Spacer(Modifier.weight(1f))
            if (ready && stress != null) {
                StatusPill(text = "压力${stress.level}", color = stressLevelColor(stress.level))
            }
        }
        Spacer(Modifier.height(8.dp))
        if (ready && stress != null) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Text(
                    text = stress.score?.toString() ?: "—",
                    color = stressLevelColor(stress.level),
                    fontFamily = SoraFamily,
                    fontSize = 44.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-1).sp,
                    lineHeight = 48.sp
                )
                Spacer(Modifier.width(6.dp))
                MicroLabel("/ 100", modifier = Modifier.padding(bottom = 8.dp))
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 8.dp)) {
                    TrendTag(stress.trend, color = PulseColors.amber)
                    Spacer(Modifier.height(3.dp))
                    MicroLabel(
                        text = "置信度 ${(stress.confidence.coerceIn(0f, 1f) * 100).toInt()}%",
                        color = PulseColors.textMuted,
                        fontSize = 9
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            ThinProgress(
                progress = (stress.score ?: 0) / 100f,
                modifier = Modifier.fillMaxWidth(),
                color = stressLevelColor(stress.level)
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StressLegendDot("低 <35", PulseColors.mint)
                Spacer(Modifier.width(8.dp))
                StressLegendDot("中 35–59", PulseColors.amber)
                Spacer(Modifier.width(8.dp))
                StressLegendDot("高 ≥60", PulseColors.coral)
            }
            if (stress.components.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Hairline()
                Spacer(Modifier.height(10.dp))
                stress.components.forEachIndexed { index, comp ->
                    key(index, comp.label) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = comp.label,
                                color = PulseColors.textSecondary,
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f)
                            )
                            MicroLabel(
                                text = "${comp.score.toInt()} 分 · 权重 ${(comp.weight * 100).toInt()}%",
                                color = PulseColors.textMuted,
                                fontSize = 9
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        ThinProgress(
                            progress = comp.score / 100f,
                            modifier = Modifier.fillMaxWidth(),
                            color = PulseColors.amber,
                            height = 2.dp
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
            val reason = stress.reason
            if (reason.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = sanitizeLegacyTerms(reason),
                    color = PulseColors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            Text(
                text = when {
                    dataInterrupted -> stress?.reason?.takeIf { it.isNotBlank() }
                        ?.let(::sanitizeLegacyTerms)
                        ?: "心率数据中断，压力趋势暂停评估"
                    !connected -> "未连接设备：连接标准 BLE 心率设备并完成初始校准后生成压力趋势"
                    stress != null && stress.availability == Availability.CALIBRATING -> stress.reason.takeIf { it.isNotBlank() }
                        ?.let(::sanitizeLegacyTerms)
                        ?: "校准中：完成约 3 分钟初始校准后生成压力趋势"
                    else -> stress?.reason?.takeIf { it.isNotBlank() }
                        ?.let(::sanitizeLegacyTerms)
                        ?: "数据不足：需要有效心率采样与个人静息基线"
                },
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "压力为基于心率与 HRV 的算法估算，与自习专注力分开评估，非医学诊断。",
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            lineHeight = 14.sp
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            color = PulseColors.textSecondary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            color = PulseColors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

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

private fun unavailableReason(
    physiology: PhysiologyResult?,
    ui: StudyUiState,
    connected: Boolean,
    calibrating: Boolean,
    dataInterrupted: Boolean,
    dataAgeMs: Long?
): String {
    val reason = physiology?.reason
    if (!reason.isNullOrBlank()) return sanitizeLegacyTerms(reason)
    return when {
        !connected -> "未连接设备：连接标准 BLE 心率设备并开始专注后采集真实心率，用于了解生理变化。"
        dataInterrupted -> "心率数据已 ${(dataAgeMs ?: 0L) / 1000} 秒未更新，生理分析已暂停；恢复后将重新校准。"
        calibrating -> "正在采集连续真实心率，完成初始校准前不出值。"
        ui.state == StudyState.CONNECTED_NO_DATA -> "设备已连接，正在等待有效心率读数；请检查佩戴与接触。"
        else -> "等待真实心率数据后评估生理状态。"
    }
}

private fun formatDateTime(ts: Long): String {
    if (ts <= 0L) return "—"
    val dt = LocalDateTime.ofInstant(Instant.ofEpochMilli(ts), ZoneId.systemDefault())
    return dt.format(PhysiologyDateTimeFormatter)
}

private fun formatDeltaPct(delta: Float?): String {
    if (delta == null) return "—"
    val pct = delta * 100f
    val sign = if (pct > 0f) "+" else ""
    return "$sign${String.format(Locale.US, "%.1f", pct)}%"
}

private fun deltaHint(delta: Float?): String = when {
    delta == null -> "需要个人静息心率基线后才能比较相对变化"
    delta > 0.05f -> "当前心率高于静息基线"
    delta < -0.05f -> "当前心率低于静息基线"
    else -> "当前心率接近静息基线"
}

private fun deltaHintShort(delta: Float): String = when {
    delta > 0.05f -> "高于基线"
    delta < -0.05f -> "低于基线"
    else -> "接近基线"
}

private fun deltaColor(delta: Float?): Color = when {
    delta == null -> PulseColors.textMuted
    delta > 0.05f -> PulseColors.coral
    delta < -0.05f -> PulseColors.mint
    else -> PulseColors.textPrimary
}

private fun qualityHint(quality: Float): String = when {
    quality >= 0.75f -> "可信度较高"
    quality >= 0.5f -> "可信度一般"
    else -> "可信度偏低 · 仅供参考"
}

private fun stressLevelColor(level: String): Color = when (level) {
    "低" -> PulseColors.mint
    "中" -> PulseColors.amber
    "高" -> PulseColors.coral
    else -> PulseColors.textMuted
}

@Composable
private fun StressLegendDot(label: String, color: Color) {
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
