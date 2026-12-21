package com.focusflow.app.data.repository

import com.focusflow.app.data.db.ImportantDateDao
import com.focusflow.app.data.db.ImportantDateEntity
import com.focusflow.app.data.db.TimerRecordDao
import com.focusflow.app.data.db.TimerRecordEntity
import kotlinx.coroutines.flow.Flow

class TimerRepository(
    private val timerRecordDao: TimerRecordDao,
    private val importantDateDao: ImportantDateDao
) {
    fun observeTimerRecords(limit: Int = 100): Flow<List<TimerRecordEntity>> =
        timerRecordDao.observeRecent(limit)

    suspend fun insertTimerRecord(record: TimerRecordEntity): Long = timerRecordDao.insert(record)
    suspend fun deleteTimerRecord(id: Long) = timerRecordDao.delete(id)
    suspend fun getAllTimerRecords(): List<TimerRecordEntity> = timerRecordDao.getAll()
    suspend fun clearTimerRecords() = timerRecordDao.clear()

    fun observeDates(): Flow<List<ImportantDateEntity>> = importantDateDao.observeAll()
    suspend fun getDates(): List<ImportantDateEntity> = importantDateDao.getAll()
    suspend fun addDate(date: ImportantDateEntity): Long = importantDateDao.insert(date)
    suspend fun updateDate(date: ImportantDateEntity) = importantDateDao.update(date)
    suspend fun deleteDate(id: Long) = importantDateDao.delete(id)
    suspend fun clearDates() = importantDateDao.clear()
}
