package com.focusflow.app.feature.device

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.focusflow.app.algorithms.HrReading
import com.focusflow.app.bluetooth.BleConnectionState
import com.focusflow.app.bluetooth.BlePermissions
import com.focusflow.app.bluetooth.ScannedDevice
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.data.db.DeviceEntity
import com.focusflow.app.design.components.EmptyState
import com.focusflow.app.design.components.GhostButton
import com.focusflow.app.design.components.Hairline
import com.focusflow.app.design.components.IconAction
import com.focusflow.app.design.components.InkPanel
import com.focusflow.app.design.components.MicroLabel
import com.focusflow.app.design.components.PageHeader
import com.focusflow.app.design.components.PanelCorner
import com.focusflow.app.design.components.PanelCornerCompact
import com.focusflow.app.design.components.PrimaryButton
import com.focusflow.app.design.components.SectionHeader
import com.focusflow.app.design.components.StatusPill
import com.focusflow.app.design.theme.MonoFamily
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily
import com.focusflow.app.devices.DeviceAdapterRegistry
import com.focusflow.app.timer.StudySessionManager
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter

private val DeviceDateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

@Composable
fun DeviceScreen(vm: DeviceViewModel, navController: NavController) {
    val context = LocalContext.current
    val devices by vm.devices.collectAsStateWithLifecycle()
    val scanning by vm.isScanning.collectAsStateWithLifecycle()
    val scanError by vm.scanError.collectAsStateWithLifecycle()
    val conn by vm.connectionStatus.collectAsStateWithLifecycle()
    val lastReading by vm.lastReading.collectAsStateWithLifecycle()
    val saved by vm.savedDevices.collectAsStateWithLifecycle()
    var permissionTick by remember { mutableIntStateOf(0) }
    val hasBlePermission = remember(permissionTick) {
        BlePermissions.hasScanPermission(context) && BlePermissions.hasConnectPermission(context)
    }
    val hasNotification = remember(permissionTick) {
        BlePermissions.hasNotificationPermission(context)
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissionTick++ }

    // 从系统设置授权/关闭蓝牙后返回时刷新权限状态
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        onDispose { vm.stopScan() }
    }
    val onOpenAlerts: () -> Unit = remember(navController) { { navController.navigate("alerts") } }
    val onOpenUsage: () -> Unit = remember(navController) { { navController.navigate("usage") } }
    val onOpenProfile: () -> Unit = remember(navController) { { navController.navigate("profile") } }
    val onDisconnect: () -> Unit = remember(vm) { { vm.disconnect() } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 10.dp, bottom = com.focusflow.app.design.components.MainScreenBottomSpace + 20.dp)
    ) {
        PageHeader(
            eyebrow = "DEVICE",
            title = "设备",
            subtitle = "连接标准 BLE 心率设备，采集真实心率与 HRV；未连接时仍可使用普通专注计时"
        )

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostButton(text = "提醒设置", onClick = onOpenAlerts)
            GhostButton(text = "手机使用", onClick = onOpenUsage)
            GhostButton(text = "我的", onClick = onOpenProfile)
        }

        Spacer(Modifier.height(18.dp))

        // 权限提示
        if (!hasBlePermission || !hasNotification) {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(PulseColors.amber.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Shield, null, tint = PulseColors.amber, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("需要授权才能扫描和连接设备", color = PulseColors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "蓝牙扫描/连接（Android 12+ 附近设备权限）、通知（专注状态监测前台服务与提醒），可选心率权限。全部仅在本机使用。",
                            color = PulseColors.textSecondary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    text = "授予权限",
                    icon = Icons.Rounded.Shield,
                    onClick = { launcher.launch(BlePermissions.allRequestablePermissions()) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        // 当前连接状态
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCorner, contentPadding = 20.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MicroLabel("CONNECTION · 连接状态", color = PulseColors.mint.copy(alpha = 0.9f))
                Spacer(Modifier.weight(1f))
                val (label, color) = when (conn.state) {
                    BleConnectionState.CONNECTED -> "已连接" to PulseColors.mint
                    BleConnectionState.CONNECTING -> "连接中" to PulseColors.mint
                    BleConnectionState.RECONNECTING -> "重连中" to PulseColors.amber
                    BleConnectionState.FAILED -> "连接失败" to PulseColors.coral
                    BleConnectionState.DISCONNECTED -> "未连接" to PulseColors.textMuted
                }
                StatusPill(text = label, color = color)
            }
            Spacer(Modifier.height(12.dp))
            val device = conn.device
            if (device != null) {
                Text(
                    text = device.displayName,
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = conn.message?.takeIf { it.isNotBlank() } ?: when (conn.state) {
                        BleConnectionState.CONNECTED -> "正在接收真实心率数据"
                        BleConnectionState.DISCONNECTED -> "设备已断开，点击下方「扫描附近设备」重新连接"
                        BleConnectionState.CONNECTING -> "正在连接设备…"
                        BleConnectionState.RECONNECTING -> "连接中断，正在尝试重连…"
                        BleConnectionState.FAILED -> "连接失败，请检查蓝牙权限与设备状态"
                    },
                    color = if (conn.state == BleConnectionState.FAILED) PulseColors.coral else PulseColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                if (conn.state == BleConnectionState.CONNECTED) {
                    ConnectedReadingPanel(
                        lastReading = lastReading,
                        batteryLevel = conn.batteryLevel,
                        onDisconnect = onDisconnect
                    )
                } else if (conn.state == BleConnectionState.CONNECTING ||
                    conn.state == BleConnectionState.RECONNECTING
                ) {
                    Spacer(Modifier.height(14.dp))
                    GhostButton(text = "取消", tint = PulseColors.coral, onClick = onDisconnect)
                } else if (conn.state == BleConnectionState.FAILED) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "不会伪造心率数据：只有设备真实提供标准 0x180D 心率服务并通过 0x2A37 通知时才会显示读数。",
                        color = PulseColors.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    GhostButton(text = "清除错误", onClick = { vm.clearError() })
                }
            } else {
                Text(
                    text = "尚未连接设备",
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "点击下方「扫描附近设备」开始；支持标准 BLE 心率服务 0x180D / 0x2A37。",
                    color = PulseColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }

        Spacer(Modifier.height(26.dp))

        // 扫描
        SectionHeader(
            label = "NEARBY · 附近设备",
            trailing = {
                if (scanning) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            color = PulseColors.mint,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(6.dp))
                        MicroLabel("扫描中…", color = PulseColors.mint)
                    }
                }
            }
        )
        Spacer(Modifier.height(12.dp))
        PrimaryButton(
            text = if (scanning) "停止扫描" else "扫描附近设备",
            icon = Icons.Rounded.BluetoothSearching,
            onClick = {
                if (!hasBlePermission) {
                    launcher.launch(BlePermissions.allRequestablePermissions())
                } else if (scanning) {
                    vm.stopScan()
                } else {
                    vm.startScan()
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        if (scanError != null) {
            Spacer(Modifier.height(10.dp))
            Text(scanError!!, color = PulseColors.coral, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        if (devices.isEmpty()) {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 8.dp) {
                EmptyState(
                    title = if (scanning) "正在搜索附近 BLE 设备…" else "暂无扫描结果",
                    hint = if (scanning) null else "点击上方按钮开始搜索",
                    icon = Icons.Rounded.Bluetooth
                )
            }
        } else {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 4.dp) {
                devices.forEachIndexed { index, device ->
                    key(device.address) {
                        ScannedDeviceRow(
                            device = device,
                            connectedAddress = conn.device?.address.takeIf {
                                conn.state == BleConnectionState.CONNECTED
                            },
                            onConnect = { vm.connect(device) }
                        )
                        if (index != devices.lastIndex) Hairline()
                    }
                }
            }
        }

        Spacer(Modifier.height(26.dp))

        // 已保存设备
        SectionHeader(label = "SAVED · 已连接过的设备")
        Spacer(Modifier.height(10.dp))
        if (saved.isEmpty()) {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 8.dp) {
                EmptyState(title = "连接成功后会自动保存在这里")
            }
        } else {
            InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 4.dp) {
                saved.forEachIndexed { index, device ->
                    key(device.address) {
                        SavedDeviceRow(
                            device = device,
                            isConnected = conn.state == BleConnectionState.CONNECTED &&
                                conn.device?.address == device.address,
                            onConnect = { vm.connectSaved(device) },
                            onRemove = { vm.removeSaved(device.address) }
                        )
                        if (index != saved.lastIndex) Hairline()
                    }
                }
            }
        }

        Spacer(Modifier.height(26.dp))

        // 设备兼容说明
        SectionHeader(label = "ADAPTERS · 设备兼容说明")
        Spacer(Modifier.height(10.dp))
        InkPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = PanelCornerCompact, contentPadding = 18.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(PulseColors.mint)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "标准 BLE 心率设备（已支持）",
                    color = PulseColors.mint,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = DeviceAdapterRegistry.standard.compatibilityNote,
                color = PulseColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(14.dp))
            Hairline()
            Spacer(Modifier.height(14.dp))
            MicroLabel("品牌私有协议（规划中，不承诺兼容）", color = PulseColors.textMuted)
            Spacer(Modifier.height(8.dp))
            DeviceAdapterRegistry.planned.forEach { adapter ->
                key(adapter.brand) {
                Row(Modifier.padding(bottom = 6.dp)) {
                    Text(
                        text = adapter.brand,
                        color = PulseColors.textSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.width(64.dp)
                    )
                    Text(
                        text = adapter.compatibilityNote,
                        color = PulseColors.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
                }
            }
        }
    }
}

/** 已连接读数面板：2 秒新鲜度轮询仅在本面板内进行，不带动扫描列表与页面其他区域重组 */
@Composable
private fun ConnectedReadingPanel(
    lastReading: HrReading?,
    batteryLevel: Int?,
    onDisconnect: () -> Unit
) {
    val hasReading = lastReading != null
    val now by produceState(System.currentTimeMillis(), hasReading) {
        value = System.currentTimeMillis()
        while (hasReading) {
            delay(2000)
            value = System.currentTimeMillis()
        }
    }
    val readingFresh = lastReading?.let { now - it.timestamp <= StudySessionManager.HR_FRESH_MS } == true
    val rrReceived = lastReading?.rrIntervalsMs?.isNotEmpty() == true
    Spacer(Modifier.height(14.dp))
    Row(verticalAlignment = Alignment.Bottom) {
        Icon(
            Icons.Rounded.Favorite,
            contentDescription = null,
            tint = PulseColors.coral,
            modifier = Modifier
                .size(18.dp)
                .padding(bottom = 2.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (readingFresh) lastReading?.bpm?.toString() ?: "—" else "—",
            color = if (readingFresh) PulseColors.textPrimary else PulseColors.textMuted,
            fontFamily = SoraFamily,
            fontSize = 42.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-1).sp
        )
        Spacer(Modifier.width(6.dp))
        MicroLabel("BPM", modifier = Modifier.padding(bottom = 8.dp))
        Spacer(Modifier.weight(1f))
        Text(
            text = when {
                !readingFresh -> "等待真实心率数据"
                rrReceived -> "已收到真实 RR 间期 · 可计算 HRV"
                else -> "未收到 RR 间期 · HRV 不可用"
            },
            color = PulseColors.textMuted,
            fontSize = 10.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        MicroLabel(
            text = if (readingFresh) {
                "数据新鲜 · 最近 ${((now - (lastReading?.timestamp ?: now)) / 1000)} 秒前更新"
            } else {
                "超过 ${StudySessionManager.HR_FRESH_MS / 1000} 秒未更新"
            },
            color = if (readingFresh) PulseColors.mint else PulseColors.amber
        )
        Spacer(Modifier.width(12.dp))
        batteryLevel?.let { level ->
            MicroLabel(
                text = "设备电量 $level%",
                color = if (level > 20) PulseColors.textSecondary else PulseColors.coral
            )
        }
    }
    Spacer(Modifier.height(14.dp))
    GhostButton(text = "断开连接", tint = PulseColors.coral, onClick = onDisconnect)
}

@Composable
private fun ScannedDeviceRow(
    device: ScannedDevice,
    connectedAddress: String?,
    onConnect: () -> Unit
) {
    val isConnected = connectedAddress == device.address
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = !isConnected,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onConnect
            )
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    if (isConnected) PulseColors.mint.copy(alpha = 0.16f) else PulseColors.surfaceTint
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Bluetooth,
                contentDescription = null,
                tint = if (isConnected) PulseColors.mint else PulseColors.textSecondary,
                modifier = Modifier.size(17.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = device.displayName,
                color = PulseColors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = DeviceAdapterRegistry.compatibilityLabel(device.name, device.advertisedServices),
                color = PulseColors.textMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "${device.rssi} dBm",
                color = signalColor(device.rssi),
                fontFamily = MonoFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (isConnected) "已连接" else "点击连接",
                color = if (isConnected) PulseColors.mint else PulseColors.textSecondary,
                fontSize = 11.sp
            )
        }
    }
}

private fun signalColor(rssi: Int): Color = when {
    rssi >= -65 -> PulseColors.mint
    rssi >= -80 -> PulseColors.amber
    else -> PulseColors.textMuted
}

@Composable
private fun SavedDeviceRow(
    device: DeviceEntity,
    isConnected: Boolean,
    onConnect: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = device.name,
                color = PulseColors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "最近连接 ${TimeUtils.toLocalDateTime(device.lastConnectedAt).format(DeviceDateTimeFormatter)}" +
                    if (device.supportsHrv) " · 支持 RR/HRV" else "",
                color = PulseColors.textMuted,
                fontSize = 11.sp
            )
        }
        GhostButton(
            text = if (isConnected) "已连接" else "连接",
            onClick = { if (!isConnected) onConnect() },
            tint = if (isConnected) PulseColors.mint else PulseColors.textPrimary
        )
        Spacer(Modifier.width(2.dp))
        IconAction(
            icon = Icons.Rounded.DeleteOutline,
            description = "删除设备",
            onClick = onRemove
        )
    }
}
