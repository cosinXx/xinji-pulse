package com.focusflow.app.data.repository

import com.focusflow.app.data.db.HeartRateDao
import com.focusflow.app.data.db.HeartRateSampleEntity
import com.focusflow.app.data.db.MetricDao
import com.focusflow.app.data.db.MetricSampleEntity

class HealthRepository(
    private val hrDao: HeartRateDao,
    private val metricDao: MetricDao
) {
    suspend fun insertHr(sample: HeartRateSampleEntity): Long = hrDao.insert(sample)
    suspend fun insertMetric(sample: MetricSampleEntity): Long = metricDao.insert(sample)

    suspend fun hrBetween(from: Long, to: Long): List<HeartRateSampleEntity> = hrDao.getBetween(from, to)
    suspend fun hrBySession(sessionId: Long): List<HeartRateSampleEntity> = hrDao.getBySession(sessionId)
    suspend fun recentHr(limit: Int): List<HeartRateSampleEntity> = hrDao.getRecent(limit)
    suspend fun allHr(): List<HeartRateSampleEntity> = hrDao.getAll()
    suspend fun hrCount(): Int = hrDao.count()

    suspend fun metricsBySession(sessionId: Long): List<MetricSampleEntity> = metricDao.getBySession(sessionId)
    suspend fun metricsBetween(from: Long, to: Long): List<MetricSampleEntity> = metricDao.getBetween(from, to)
    suspend fun recentMetrics(limit: Int): List<MetricSampleEntity> = metricDao.getRecent(limit)
    suspend fun allMetrics(): List<MetricSampleEntity> = metricDao.getRecent(Int.MAX_VALUE)

    suspend fun clearAll() {
        hrDao.clear()
        metricDao.clear()
    }
}
