package com.focusflow.app.devices

import java.util.UUID

/**
 * 穿戴设备适配器统一接口。
 * 核心蓝牙模块只依赖该接口，不把任何品牌私有协议写死在 BleManager 里。
 */
interface WearableDeviceAdapter {
    val id: String
    val displayName: String
    val brand: String
    /** 心率服务 UUID；暂不支持的品牌可为 null */
    val hrServiceUuid: UUID?
    /** 心率测量特征 UUID */
    val hrMeasurementUuid: UUID?
    /** 当前是否真正实现了协议适配（false = 规划中，不能伪造支持） */
    val implemented: Boolean
    val compatibilityNote: String

    /** 根据广播信息判断该设备是否可能适用本适配器 */
    fun matches(deviceName: String?, advertisedServiceUuids: List<UUID>): Boolean
}

object StandardUuids {
    val HEART_RATE_SERVICE: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
    val HEART_RATE_MEASUREMENT: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
    val CLIENT_CHARACTERISTIC_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

/** 标准 BLE 心率服务（Bluetooth SIG 0x180D / 0x2A37）适配器 */
class StandardHrAdapter : WearableDeviceAdapter {
    override val id = "standard_hr"
    override val displayName = "标准 BLE 心率设备"
    override val brand = "Bluetooth SIG"
    override val hrServiceUuid = StandardUuids.HEART_RATE_SERVICE
    override val hrMeasurementUuid = StandardUuids.HEART_RATE_MEASUREMENT
    override val implemented = true
    override val compatibilityNote =
        "基于 Bluetooth SIG 标准心率服务（0x180D）与心率测量特征（0x2A37）。设备需开启心率广播/心率通知，是否提供 RR 间期取决于设备固件。"

    override fun matches(deviceName: String?, advertisedServiceUuids: List<UUID>): Boolean =
        advertisedServiceUuids.contains(StandardUuids.HEART_RATE_SERVICE)
}

/** 品牌适配器占位：规划中，未实现私有协议，不承诺兼容，不伪造数据 */
class PlannedBrandAdapter(
    override val id: String,
    override val brand: String,
    override val compatibilityNote: String,
    private val nameHints: List<String> = emptyList()
) : WearableDeviceAdapter {
    override val displayName = "$brand 适配器（规划中）"
    override val hrServiceUuid: UUID? = null
    override val hrMeasurementUuid: UUID? = null
    override val implemented = false

    override fun matches(deviceName: String?, advertisedServiceUuids: List<UUID>): Boolean {
        val n = deviceName?.lowercase() ?: return false
        return nameHints.any { n.contains(it) }
    }
}

/** 设备适配器注册表：标准协议优先，品牌私有协议只做登记，不做虚假承诺 */
object DeviceAdapterRegistry {
    val standard = StandardHrAdapter()

    val planned: List<WearableDeviceAdapter> = listOf(
        PlannedBrandAdapter(
            id = "xiaomi",
            brand = "Xiaomi / Redmi",
            compatibilityNote = "小米手环需在设备设置中主动开启「心率广播」，且部分型号/固件使用私有协议或加密广播。当前仅当其暴露标准 0x180D 服务时可用，未实现私有协议。",
            nameHints = listOf("mi band", "xiaomi", "redmi")
        ),
        PlannedBrandAdapter(
            id = "huawei",
            brand = "Huawei",
            compatibilityNote = "华为手环/手表心率广播依赖系统健康服务，标准 0x180D 支持因型号而异；未实现私有协议。",
            nameHints = listOf("huawei", "honor band")
        ),
        PlannedBrandAdapter(
            id = "amazfit",
            brand = "Amazfit / Zepp",
            compatibilityNote = "部分 Amazfit 设备在开启心率广播后暴露标准 0x180D；私有协议未适配。",
            nameHints = listOf("amazfit", "zepp")
        ),
        PlannedBrandAdapter(
            id = "garmin",
            brand = "Garmin",
            compatibilityNote = "Garmin 设备通常以标准 BLE 心率传感器模式广播（需开启 Broadcast Heart Rate）；RR 间期支持取决于型号。",
            nameHints = listOf("garmin", "fenix", "venu", "forerunner")
        ),
        PlannedBrandAdapter(
            id = "polar",
            brand = "Polar",
            compatibilityNote = "Polar 胸带/手表通常支持标准 0x180D 与 RR 间期；私有功能未适配。",
            nameHints = listOf("polar")
        )
    )

    val all: List<WearableDeviceAdapter> = listOf(standard) + planned

    fun findById(id: String): WearableDeviceAdapter =
        all.firstOrNull { it.id == id } ?: standard

    /** 给扫描到的设备做兼容性标注（仅依据广播信息，不代表连接后一定成功） */
    fun compatibilityLabel(deviceName: String?, advertisedServiceUuids: List<UUID>): String {
        if (advertisedServiceUuids.contains(StandardUuids.HEART_RATE_SERVICE)) {
            return "广播标准心率服务 0x180D"
        }
        val planned = planned.firstOrNull { it.matches(deviceName, advertisedServiceUuids) }
        return if (planned != null) {
            "${planned.brand} · 未广播 0x180D，可尝试连接检测"
        } else {
            "未广播心率服务，可尝试连接检测"
        }
    }
}
