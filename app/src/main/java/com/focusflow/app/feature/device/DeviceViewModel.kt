package com.focusflow.app.feature.device

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusflow.app.AppContainer
import com.focusflow.app.bluetooth.ScannedDevice
import com.focusflow.app.data.db.DeviceEntity
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class DeviceViewModel(private val container: AppContainer) : ViewModel() {

    val devices: StateFlow<List<ScannedDevice>> = container.bleManager.devices
    val isScanning: StateFlow<Boolean> = container.bleManager.isScanning
    val scanError: StateFlow<String?> = container.bleManager.scanError
    val connectionStatus = container.bleManager.connectionStatus
    val lastReading = container.bleManager.lastReading

    val savedDevices: StateFlow<List<DeviceEntity>> = container.deviceRepository.observeDevices()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun startScan() = container.bleManager.startScan()
    fun stopScan() = container.bleManager.stopScan()

    fun connect(device: ScannedDevice) {
        container.bleManager.stopScan()
        container.bleManager.connect(device)
    }

    fun connectSaved(entity: DeviceEntity) {
        container.bleManager.connect(
            ScannedDevice(address = entity.address, name = entity.name, rssi = 0)
        )
    }

    fun disconnect() = container.bleManager.disconnect()

    fun clearError() = container.bleManager.clearError()

    fun removeSaved(address: String) {
        viewModelScope.launch { container.deviceRepository.removeDevice(address) }
    }
}
