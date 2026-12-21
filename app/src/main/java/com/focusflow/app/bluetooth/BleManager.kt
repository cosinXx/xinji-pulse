package com.focusflow.app.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import com.focusflow.app.algorithms.HrReading
import com.focusflow.app.devices.StandardUuids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * BLE 设备管理与标准心率采集。
 *
 * 只实现 Bluetooth SIG 标准心率服务（0x180D / 0x2A37）。
 * 对不支持标准服务的设备明确报不兼容原因，绝不伪造心率数据。
 */
class BleManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _connectionStatus = MutableStateFlow(BleConnectionStatus(BleConnectionState.DISCONNECTED))
    val connectionStatus: StateFlow<BleConnectionStatus> = _connectionStatus.asStateFlow()

    private val _lastReading = MutableStateFlow<HrReading?>(null)
    val lastReading: StateFlow<HrReading?> = _lastReading.asStateFlow()

    private val _readings = MutableSharedFlow<HrReading>(
        extraBufferCapacity = 128,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )
    val readings: SharedFlow<HrReading> = _readings.asSharedFlow()

    private val _devices = MutableStateFlow<List<ScannedDevice>>(emptyList())
    val devices: StateFlow<List<ScannedDevice>> = _devices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _scanError = MutableStateFlow<String?>(null)
    val scanError: StateFlow<String?> = _scanError.asStateFlow()

    var autoReconnect: Boolean = true

    private val deviceMap = LinkedHashMap<String, ScannedDevice>()
    private val scanLock = Any()
    @Volatile
    private var lastDevicesEmitAt = 0L
    private var scanCallback: ScanCallback? = null
    private var scanner: android.bluetooth.le.BluetoothLeScanner? = null

    @Volatile
    private var gatt: BluetoothGatt? = null
    @Volatile
    private var targetDevice: ScannedDevice? = null
    @Volatile
    private var manualDisconnect = false
    private var reconnectAttempt = 0
    @Volatile
    private var reconnectJob: Job? = null
    @Volatile
    private var disconnectConfirmJob: Job? = null

    /**
     * 断连确认代次：每次取消/重新安排确认窗口都会递增。
     * 确认任务在真正执行断连前校验代次与当前 GATT 实例，避免「取消后仍被旧任务关闭」的竞态。
     */
    private val confirmGeneration = AtomicLong(0L)
    private var batteryCharacteristic: BluetoothGattCharacteristic? = null

    private val bluetoothAdapter: BluetoothAdapter?
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    // ---------------- 扫描 ----------------

    fun startScan() {
        _scanError.value = null
        if (!BlePermissions.isBleSupported(context)) {
            _scanError.value = "此设备不支持蓝牙 BLE"
            return
        }
        if (!BlePermissions.isBluetoothEnabled(context)) {
            _scanError.value = "蓝牙未开启，请先打开蓝牙"
            return
        }
        if (!BlePermissions.hasScanPermission(context)) {
            _scanError.value = "缺少蓝牙扫描权限"
            return
        }
        if (_isScanning.value) return
        val adapter = bluetoothAdapter ?: return
        val leScanner = adapter.bluetoothLeScanner
        if (leScanner == null) {
            _scanError.value = "蓝牙扫描器不可用"
            return
        }
        synchronized(scanLock) {
            deviceMap.clear()
            lastDevicesEmitAt = 0L
        }
        _devices.value = emptyList()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handleScanResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>?) {
                results?.forEach { handleScanResult(it) }
            }

            override fun onScanFailed(errorCode: Int) {
                _isScanning.value = false
                _scanError.value = "扫描失败（错误码 $errorCode）"
            }
        }
        scanCallback = callback
        scanner = leScanner
        try {
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            leScanner.startScan(null, settings, callback)
            _isScanning.value = true
        } catch (e: SecurityException) {
            _scanError.value = "缺少蓝牙扫描权限"
            _isScanning.value = false
        } catch (e: Exception) {
            _scanError.value = "启动扫描失败：${e.message ?: "未知错误"}"
            _isScanning.value = false
        }
    }

    fun stopScan() {
        val callback = scanCallback ?: return
        scanCallback = null
        try {
            scanner?.stopScan(callback)
        } catch (_: Exception) {
        }
        scanner = null
        _isScanning.value = false
        emitDevicesSnapshot(force = true)
    }

    private fun handleScanResult(result: ScanResult) {
        val device = result.device ?: return
        val address = device.address ?: return
        val record = result.scanRecord
        val name = record?.deviceName?.takeIf { it.isNotBlank() } ?: run {
            try {
                device.name
            } catch (_: SecurityException) {
                null
            }
        }
        val rawServices = record?.serviceUuids
        val services: List<UUID> = if (rawServices.isNullOrEmpty()) {
            emptyList()
        } else {
            ArrayList<UUID>(rawServices.size).apply { for (p in rawServices) add(p.uuid) }
        }
        if (name == null && services.isEmpty()) return
        synchronized(scanLock) {
            val existing = deviceMap[address]
            val merged = ScannedDevice(
                address = address,
                name = name ?: existing?.name,
                rssi = result.rssi,
                advertisedServices = mergeServices(existing?.advertisedServices ?: emptyList(), services),
                lastSeenAt = System.currentTimeMillis()
            )
            deviceMap[address] = merged
            // 扫描广播频率很高：合并去重并节流设备列表发射，避免每包都排序 + 触发 UI 重组
            val now = System.currentTimeMillis()
            if (now < lastDevicesEmitAt || now - lastDevicesEmitAt >= DEVICES_EMIT_INTERVAL_MS) {
                lastDevicesEmitAt = now
                _devices.value = sortDevicesLocked()
            }
        }
    }

    private fun mergeServices(existing: List<UUID>, incoming: List<UUID>): List<UUID> {
        if (incoming.isEmpty()) return existing
        if (existing.isEmpty()) return incoming
        var allPresent = true
        for (uuid in incoming) {
            if (uuid !in existing) {
                allPresent = false
                break
            }
        }
        if (allPresent) return existing
        val merged = LinkedHashSet<UUID>(existing.size + incoming.size)
        merged.addAll(existing)
        merged.addAll(incoming)
        return merged.toList()
    }

    private fun sortDevicesLocked(): List<ScannedDevice> = deviceMap.values.sortedWith(DEVICE_COMPARATOR)

    private fun emitDevicesSnapshot(force: Boolean) {
        synchronized(scanLock) {
            val now = System.currentTimeMillis()
            if (force || now < lastDevicesEmitAt || now - lastDevicesEmitAt >= DEVICES_EMIT_INTERVAL_MS) {
                lastDevicesEmitAt = now
                _devices.value = sortDevicesLocked()
            }
        }
    }

    // ---------------- 连接 ----------------

    fun connect(device: ScannedDevice) {
        if (!BlePermissions.hasConnectPermission(context)) {
            _connectionStatus.value = BleConnectionStatus(
                BleConnectionState.FAILED, device, "缺少蓝牙连接权限"
            )
            return
        }
        if (!BlePermissions.isBluetoothEnabled(context)) {
            _connectionStatus.value = BleConnectionStatus(
                BleConnectionState.FAILED, device, "蓝牙未开启"
            )
            return
        }
        manualDisconnect = false
        reconnectAttempt = 0
        reconnectJob?.cancel()
        reconnectJob = null
        cancelDisconnectConfirm()
        closeGatt()
        targetDevice = device
        _lastReading.value = null
        connectInternal(device)
    }

    private fun connectInternal(device: ScannedDevice) {
        if (manualDisconnect) return
        val adapter = bluetoothAdapter
        if (adapter == null) {
            fail(device, "蓝牙不可用")
            return
        }
        cancelDisconnectConfirm()
        _connectionStatus.value = BleConnectionStatus(
            BleConnectionState.CONNECTING, device, "正在连接 ${device.displayName}…"
        )
        try {
            val remote = adapter.getRemoteDevice(device.address)
            val callback = createGattCallback(device)
            val created = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                remote.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            } else {
                remote.connectGatt(context, false, callback)
            }
            // 连接创建期间若已被手动断开，立即关闭新 GATT，避免旧状态被覆盖
            if (manualDisconnect) {
                try {
                    created?.disconnect()
                    created?.close()
                } catch (_: Exception) {
                }
                return
            }
            gatt = created
            if (gatt == null) fail(device, "无法创建 GATT 连接")
        } catch (e: SecurityException) {
            fail(device, "缺少蓝牙连接权限")
        } catch (e: Exception) {
            fail(device, "连接失败：${e.message ?: "未知错误"}")
        }
    }

    fun disconnect() {
        manualDisconnect = true
        reconnectJob?.cancel()
        reconnectJob = null
        cancelDisconnectConfirm()
        val device = targetDevice
        targetDevice = null
        closeGatt()
        _lastReading.value = null
        _connectionStatus.value = BleConnectionStatus(
            BleConnectionState.DISCONNECTED,
            if (device != null) device.copy() else null,
            null
        )
    }

    fun clearError() {
        if (_connectionStatus.value.state == BleConnectionState.FAILED) {
            _connectionStatus.value = BleConnectionStatus(BleConnectionState.DISCONNECTED)
        }
    }

    /** 取消「断连确认窗口」：期间收到任何心跳/新连接/链路活动即调用，避免瞬时断连误报 */
    private fun cancelDisconnectConfirm() {
        confirmGeneration.incrementAndGet()
        disconnectConfirmJob?.cancel()
        disconnectConfirmJob = null
    }

    private fun closeGatt() {
        batteryCharacteristic = null
        val g = gatt
        gatt = null
        if (g != null) {
            try {
                g.disconnect()
            } catch (_: Exception) {
            }
            try {
                g.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun fail(device: ScannedDevice?, message: String) {
        cancelDisconnectConfirm()
        closeGatt()
        _connectionStatus.value = BleConnectionStatus(
            BleConnectionState.FAILED, device, message
        )
    }

    private fun createGattCallback(device: ScannedDevice) = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            // 旧 GATT 实例的迟到回调一律忽略（closeGatt 后 gatt 已置空，g !== gatt 即陈旧回调）
            if (gatt == null || g !== gatt) return
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                cancelDisconnectConfirm()
                _connectionStatus.value = BleConnectionStatus(
                    BleConnectionState.CONNECTED, device, "已连接，正在发现服务…"
                )
                try {
                    val started = g.discoverServices()
                    if (!started) fail(device, "无法启动 GATT 服务发现")
                } catch (e: SecurityException) {
                    fail(device, "缺少蓝牙连接权限")
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (manualDisconnect) {
                    cancelDisconnectConfirm()
                    closeGatt()
                    _connectionStatus.value = BleConnectionStatus(BleConnectionState.DISCONNECTED, device)
                } else if (_connectionStatus.value.state == BleConnectionState.CONNECTED) {
                    // 瞬时断连防抖：3 秒确认窗口内若收到任何链路活动（心率通知/服务回调/重新连上），
                    // 则判定为误报并取消本次断连处理；确认期间保持 UI 状态为 CONNECTED，不闪断。
                    cancelDisconnectConfirm()
                    val generation = confirmGeneration.get()
                    disconnectConfirmJob = scope.launch {
                        delay(DISCONNECT_CONFIRM_MS)
                        // 代次或当前 GATT 已变化（已取消/已重连/已断开）→ 放弃本次确认
                        if (generation != confirmGeneration.get()) return@launch
                        if (manualDisconnect || g !== gatt) return@launch
                        closeGatt()
                        scheduleReconnect(device, "连接断开")
                    }
                } else {
                    // 尚在连接/重连过程中：没有「已连接被误报」的问题，直接进入重连调度
                    cancelDisconnectConfirm()
                    closeGatt()
                    scheduleReconnect(device, "连接断开")
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (gatt == null || g !== gatt) return
            cancelDisconnectConfirm()
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(device, "GATT 服务发现失败（状态码 $status）")
                return
            }
            try {
                val service = g.getService(StandardUuids.HEART_RATE_SERVICE)
                val characteristic = service?.getCharacteristic(StandardUuids.HEART_RATE_MEASUREMENT)
                if (service == null || characteristic == null) {
                    fail(device, "不兼容：未发现标准心率服务 (0x180D / 0x2A37)")
                    return
                }
                val enabled = g.setCharacteristicNotification(characteristic, true)
                if (!enabled) {
                    fail(device, "无法启用心率特征通知")
                    return
                }
                val descriptor = characteristic.getDescriptor(StandardUuids.CLIENT_CHARACTERISTIC_CONFIG)
                if (descriptor == null) {
                    fail(device, "设备缺少通知配置描述符 (0x2902)")
                    return
                }
                val written = writeDescriptor(g, descriptor)
                if (!written) {
                    fail(device, "无法写入心率通知配置")
                }
                // 可选：读取标准电池服务（0x180F / 0x2A19），设备不支持则跳过
                try {
                    val batteryService = g.getService(BATTERY_SERVICE)
                    val batteryChar = batteryService?.getCharacteristic(BATTERY_LEVEL)
                    if (batteryChar != null) {
                        batteryCharacteristic = batteryChar
                        if (Build.VERSION.SDK_INT >= 33) {
                            g.readCharacteristic(batteryChar)
                        } else {
                            @Suppress("DEPRECATION")
                            g.readCharacteristic(batteryChar)
                        }
                    }
                } catch (_: Exception) {
                }
            } catch (e: SecurityException) {
                fail(device, "缺少蓝牙连接权限")
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (gatt == null || g !== gatt) return
            cancelDisconnectConfirm()
            if (status == BluetoothGatt.GATT_SUCCESS &&
                descriptor.uuid == StandardUuids.CLIENT_CHARACTERISTIC_CONFIG
            ) {
                reconnectAttempt = 0
                _connectionStatus.value = BleConnectionStatus(
                    BleConnectionState.CONNECTED,
                    device,
                    "已连接，等待心率数据…",
                    hrvSupported = _connectionStatus.value.hrvSupported
                )
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (gatt == null || g !== gatt) return
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: return
                handleBatteryRead(characteristic, value, status)
            }
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (gatt == null || g !== gatt) return
            handleBatteryRead(characteristic, value, status)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (gatt == null || g !== gatt) return
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: return
                handleNotification(characteristic, value)
            }
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (gatt == null || g !== gatt) return
            handleNotification(characteristic, value)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeDescriptor(g: BluetoothGatt, descriptor: BluetoothGattDescriptor): Boolean {
        val enable = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(descriptor, enable) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    descriptor.value = enable
                    g.writeDescriptor(descriptor)
                }
            }
        } catch (e: SecurityException) {
            false
        }
    }

    private fun handleBatteryRead(
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int
    ) {
        if (characteristic.uuid != BATTERY_LEVEL || status != BluetoothGatt.GATT_SUCCESS) return
        // 能收到特征读取回调说明链路仍在工作
        cancelDisconnectConfirm()
        if (value.isEmpty()) return
        val level = value[0].toInt() and 0xFF
        if (level in 0..100) {
            val cur = _connectionStatus.value
            _connectionStatus.value = cur.copy(batteryLevel = level)
        }
    }

    private fun handleNotification(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        if (characteristic.uuid != StandardUuids.HEART_RATE_MEASUREMENT) return
        // 收到心率特征通知（即使本次读数无效/未贴合）即证明 GATT 链路仍在工作：
        // 先撤销进行中的断连确认，避免在解析前被误判为断连
        cancelDisconnectConfirm()
        val parsed = HrMeasurementParser.parse(value) ?: return
        // 接触检测明确为「未贴合」时丢弃该读数（避免把无效信号当真实心率）
        if (parsed.contactDetected == false) return
        val reading = HrReading(
            timestamp = System.currentTimeMillis(),
            bpm = parsed.bpm,
            rrIntervalsMs = parsed.rrIntervalsMs,
            contactDetected = parsed.contactDetected
        )
        _lastReading.value = reading
        _readings.tryEmit(reading)
        if (parsed.rrIntervalsMs.isNotEmpty()) {
            val cur = _connectionStatus.value
            if (!cur.hrvSupported) {
                _connectionStatus.value = cur.copy(
                    hrvSupported = true,
                    message = if (cur.state == BleConnectionState.CONNECTED) "已连接，正在接收心率与 RR 间期" else cur.message
                )
            }
        }
    }

    private fun scheduleReconnect(device: ScannedDevice, reason: String) {
        if (!autoReconnect || reconnectAttempt >= MAX_RECONNECT) {
            _connectionStatus.value = BleConnectionStatus(
                BleConnectionState.FAILED, device, "$reason，未能自动重连"
            )
            return
        }
        reconnectAttempt++
        val delayMs = 3_000L * reconnectAttempt
        _connectionStatus.value = BleConnectionStatus(
            BleConnectionState.RECONNECTING, device, "$reason，第 $reconnectAttempt 次重连…"
        )
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(delayMs)
            if (!manualDisconnect) connectInternal(device)
        }
    }

    companion object {
        private const val MAX_RECONNECT = 5
        private const val DISCONNECT_CONFIRM_MS = 3_000L
        private const val DEVICES_EMIT_INTERVAL_MS = 250L
        private val DEVICE_COMPARATOR: Comparator<ScannedDevice> =
            compareByDescending<ScannedDevice> { it.advertisedServices.contains(StandardUuids.HEART_RATE_SERVICE) }
                .thenByDescending { it.rssi }
        private val BATTERY_SERVICE: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        private val BATTERY_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    }
}
