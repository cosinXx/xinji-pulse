package com.focusflow.app.bluetooth

import java.util.UUID

data class ScannedDevice(
    val address: String,
    val name: String?,
    val rssi: Int,
    val advertisedServices: List<UUID> = emptyList(),
    val lastSeenAt: Long = System.currentTimeMillis()
) {
    /** 展示名：匿名设备用地址尾号兜底，不伪造名称 */
    val displayName: String
        get() = name?.takeIf { it.isNotBlank() } ?: "未命名设备 (${address.takeLast(5)})"
}

enum class BleConnectionState { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING, FAILED }

data class BleConnectionStatus(
    val state: BleConnectionState,
    val device: ScannedDevice? = null,
    val message: String? = null,
    val hrvSupported: Boolean = false,
    /** 设备电量（仅在设备提供标准 Battery Service 0x180F 时读取，否则为 null） */
    val batteryLevel: Int? = null
)
