package com.focusflow.app.data.repository

import com.focusflow.app.data.db.DeviceDao
import com.focusflow.app.data.db.DeviceEntity
import kotlinx.coroutines.flow.Flow

class DeviceRepository(private val deviceDao: DeviceDao) {
    fun observeDevices(): Flow<List<DeviceEntity>> = deviceDao.observeAll()
    suspend fun getAll(): List<DeviceEntity> = deviceDao.getAll()
    suspend fun saveDevice(device: DeviceEntity) = deviceDao.upsert(device)
    suspend fun removeDevice(address: String) = deviceDao.delete(address)
    suspend fun getLastConnected(): DeviceEntity? = deviceDao.getLastConnected()
    suspend fun clear() = deviceDao.clear()
}
