package com.focusflow.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface HeartRateDao {
    @Insert
    suspend fun insert(sample: HeartRateSampleEntity): Long

    @Query("SELECT * FROM heart_rate_samples WHERE timestamp >= :from AND timestamp <= :to ORDER BY timestamp ASC")
    suspend fun getBetween(from: Long, to: Long): List<HeartRateSampleEntity>

    @Query("SELECT * FROM heart_rate_samples WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getBySession(sessionId: Long): List<HeartRateSampleEntity>

    @Query("SELECT * FROM heart_rate_samples ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecent(limit: Int): List<HeartRateSampleEntity>

    @Query("SELECT * FROM heart_rate_samples WHERE timestamp >= :from ORDER BY timestamp ASC")
    suspend fun getSince(from: Long): List<HeartRateSampleEntity>

    @Query("SELECT * FROM heart_rate_samples ORDER BY timestamp ASC")
    suspend fun getAll(): List<HeartRateSampleEntity>

    @Query("SELECT COUNT(*) FROM heart_rate_samples")
    suspend fun count(): Int

    @Query("DELETE FROM heart_rate_samples")
    suspend fun clear()
}

@Dao
interface MetricDao {
    @Insert
    suspend fun insert(sample: MetricSampleEntity): Long

    @Query("SELECT * FROM metric_samples WHERE timestamp >= :from AND timestamp <= :to ORDER BY timestamp ASC")
    suspend fun getBetween(from: Long, to: Long): List<MetricSampleEntity>

    @Query("SELECT * FROM metric_samples WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getBySession(sessionId: Long): List<MetricSampleEntity>

    @Query("SELECT * FROM metric_samples ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecent(limit: Int): List<MetricSampleEntity>

    @Query("SELECT * FROM metric_samples WHERE timestamp >= :from ORDER BY timestamp ASC")
    suspend fun getSince(from: Long): List<MetricSampleEntity>

    @Query("DELETE FROM metric_samples")
    suspend fun clear()
}

@Dao
interface StudySessionDao {
    @Insert
    suspend fun insert(session: StudySessionEntity): Long

    @Update
    suspend fun update(session: StudySessionEntity)

    @Query("SELECT * FROM study_sessions WHERE id = :id")
    suspend fun getById(id: Long): StudySessionEntity?

    @Query("SELECT * FROM study_sessions WHERE id = :id")
    fun observeById(id: Long): Flow<StudySessionEntity?>

    @Query("SELECT * FROM study_sessions ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<StudySessionEntity>>

    @Query("SELECT * FROM study_sessions WHERE status = 'active' ORDER BY startedAt DESC LIMIT 1")
    suspend fun getActive(): StudySessionEntity?

    @Query("SELECT * FROM study_sessions WHERE status = 'completed' ORDER BY startedAt DESC")
    suspend fun getCompleted(): List<StudySessionEntity>

    @Query("SELECT * FROM study_sessions WHERE startedAt >= :from ORDER BY startedAt ASC")
    suspend fun getSince(from: Long): List<StudySessionEntity>

    @Query("SELECT * FROM study_sessions ORDER BY startedAt ASC")
    suspend fun getAll(): List<StudySessionEntity>

    @Query("SELECT COUNT(*) FROM study_sessions")
    suspend fun count(): Int

    @Query("DELETE FROM study_sessions")
    suspend fun clear()
}

@Dao
interface TimerRecordDao {
    @Insert
    suspend fun insert(record: TimerRecordEntity): Long

    @Query("SELECT * FROM timer_records ORDER BY startedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int = 100): Flow<List<TimerRecordEntity>>

    @Query("SELECT * FROM timer_records ORDER BY startedAt DESC")
    suspend fun getAll(): List<TimerRecordEntity>

    @Query("DELETE FROM timer_records WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM timer_records")
    suspend fun clear()
}

@Dao
interface ImportantDateDao {
    @Insert
    suspend fun insert(date: ImportantDateEntity): Long

    @Update
    suspend fun update(date: ImportantDateEntity)

    @Query("DELETE FROM important_dates WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM important_dates ORDER BY targetEpochDay ASC")
    fun observeAll(): Flow<List<ImportantDateEntity>>

    @Query("SELECT * FROM important_dates ORDER BY targetEpochDay ASC")
    suspend fun getAll(): List<ImportantDateEntity>

    @Query("DELETE FROM important_dates")
    suspend fun clear()
}

@Dao
interface DeviceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: DeviceEntity)

    @Query("DELETE FROM devices WHERE address = :address")
    suspend fun delete(address: String)

    @Query("SELECT * FROM devices ORDER BY lastConnectedAt DESC")
    fun observeAll(): Flow<List<DeviceEntity>>

    @Query("SELECT * FROM devices ORDER BY lastConnectedAt DESC")
    suspend fun getAll(): List<DeviceEntity>

    @Query("SELECT * FROM devices ORDER BY lastConnectedAt DESC LIMIT 1")
    suspend fun getLastConnected(): DeviceEntity?

    @Query("DELETE FROM devices")
    suspend fun clear()
}

@Dao
interface StudyEventDao {
    @Insert
    suspend fun insert(event: StudyEventEntity): Long

    @Query("SELECT * FROM study_events WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getBySession(sessionId: Long): List<StudyEventEntity>

    @Query("SELECT * FROM study_events WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    fun observeBySession(sessionId: Long): Flow<List<StudyEventEntity>>

    @Query("SELECT * FROM study_events ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 200): List<StudyEventEntity>

    @Query("DELETE FROM study_events")
    suspend fun clear()
}

@Dao
interface CalibrationDao {
    @Insert
    suspend fun insert(entry: CalibrationEntity): Long

    @Query("SELECT * FROM calibration_entries ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 50): List<CalibrationEntity>

    @Query("SELECT * FROM calibration_entries ORDER BY timestamp DESC")
    suspend fun getAll(): List<CalibrationEntity>

    @Query("SELECT COUNT(*) FROM calibration_entries")
    suspend fun count(): Int

    @Query("DELETE FROM calibration_entries")
    suspend fun clear()
}
