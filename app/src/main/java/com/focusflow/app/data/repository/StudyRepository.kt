package com.focusflow.app.data.repository

import com.focusflow.app.data.db.CalibrationDao
import com.focusflow.app.data.db.CalibrationEntity
import com.focusflow.app.data.db.HeartRateDao
import com.focusflow.app.data.db.MetricDao
import com.focusflow.app.data.db.StudySessionDao
import com.focusflow.app.data.db.StudySessionEntity
import com.focusflow.app.data.prefs.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class StudyRepository(
    private val sessionDao: StudySessionDao,
    private val hrDao: HeartRateDao,
    private val metricDao: MetricDao,
    private val calibrationDao: CalibrationDao,
    private val preferences: UserPreferences
) {
    fun observeSessions(): Flow<List<StudySessionEntity>> = sessionDao.observeAll()
    fun observeSession(id: Long): Flow<StudySessionEntity?> = sessionDao.observeById(id)

    suspend fun createSession(startedAt: Long, mode: String): Long =
        sessionDao.insert(StudySessionEntity(startedAt = startedAt, status = "active", mode = mode))

    suspend fun updateSession(session: StudySessionEntity) = sessionDao.update(session)
    suspend fun getSession(id: Long): StudySessionEntity? = sessionDao.getById(id)
    suspend fun getActiveSession(): StudySessionEntity? = sessionDao.getActive()
    suspend fun getCompletedSessions(): List<StudySessionEntity> = sessionDao.getCompleted()
    suspend fun getAllSessions(): List<StudySessionEntity> = sessionDao.getAll()
    suspend fun getSessionCount(): Int = sessionDao.count()
    suspend fun getCalibrationCount(): Int = calibrationDao.count()

    /** 结束学习：汇总本次心率 / 指标采样，生成学习报告并落库 */
    suspend fun finalizeSession(
        sessionId: Long,
        endedAt: Long,
        activeDurationMs: Long,
        pausedTotalMs: Long
    ): StudySessionEntity? {
        val session = sessionDao.getById(sessionId) ?: return null
        val hrSamples = hrDao.getBySession(sessionId)
        val metrics = metricDao.getBySession(sessionId)
        val bpmList = hrSamples.map { it.bpm }
        val avgHr = if (bpmList.isEmpty()) null else bpmList.average().toFloat()
        val stressList = metrics.mapNotNull { it.stressScore }
        val focusList = metrics.mapNotNull { it.focusScore }
        // 数据有效率：有效心率采样（约 1 次/秒）× 1 秒 / 学习时长，上限 1
        val validity = if (activeDurationMs > 0) {
            (hrSamples.size * 1000f / activeDurationMs).coerceIn(0f, 1f)
        } else 0f
        val updated = session.copy(
            endedAt = endedAt,
            activeDurationMs = activeDurationMs,
            pausedTotalMs = pausedTotalMs,
            avgHr = avgHr,
            minHr = bpmList.minOrNull(),
            maxHr = bpmList.maxOrNull(),
            avgStress = if (stressList.isEmpty()) null else stressList.average().toFloat(),
            avgFocus = if (focusList.isEmpty()) null else focusList.average().toFloat(),
            dataValidity = validity,
            status = "completed"
        )
        sessionDao.update(updated)
        return updated
    }

    /**
     * 提交学习后主观反馈（1..5），用于校准算法：
     * 计算目标分数与本次算法均值的偏差，按 30% 步长平滑更新偏置（限制在 ±10 内）。
     */
    suspend fun submitFeedback(sessionId: Long, selfFocus: Int, selfStress: Int, note: String?) {
        val session = sessionDao.getById(sessionId) ?: return
        calibrationDao.insert(
            CalibrationEntity(
                timestamp = System.currentTimeMillis(),
                sessionId = sessionId,
                selfFocus = selfFocus,
                selfStress = selfStress
            )
        )
        sessionDao.update(session.copy(selfFeedback = selfFocus, feedbackNote = note))
        val prefs = preferences.flow.first()
        var focusBias = prefs.focusBias
        var stressBias = prefs.stressBias
        val avgFocus = session.avgFocus
        val avgStress = session.avgStress
        if (avgFocus != null) {
            val target = selfFocus * 20f
            val diff = (target - avgFocus).coerceIn(-20f, 20f)
            focusBias = (focusBias + diff * 0.3f).coerceIn(-10f, 10f)
        }
        if (avgStress != null) {
            // 主观压力越高 → 目标分数越高
            val target = selfStress * 20f
            val diff = (target - avgStress).coerceIn(-20f, 20f)
            stressBias = (stressBias + diff * 0.3f).coerceIn(-10f, 10f)
        }
        preferences.setBias(round1(focusBias), round1(stressBias))
    }

    private fun round1(v: Float): Float = (v * 10).let { kotlin.math.round(it) / 10f }

    suspend fun clearAll() {
        sessionDao.clear()
    }

    /** 指定时间范围内处于专注（进行中或已完成）的会话区间，用于把分心统计限制在专注期间 */
    suspend fun focusIntervals(
        from: Long,
        to: Long,
        now: Long = System.currentTimeMillis()
    ): List<LongRange> = focusIntervals(sessionDao.getAll(), from, to, now)

    companion object {
        /**
         * 由会话列表计算专注区间（闭区间，裁剪到 [from, to)）：
         *  - 已完成：startedAt..endedAt；
         *  - 进行中：用已累计的 active + paused 时长估算实际结束点，避免把退出/暂停期间算进去；
         *  - 其它状态忽略。
         */
        fun focusIntervals(
            sessions: List<StudySessionEntity>,
            from: Long,
            to: Long,
            now: Long = System.currentTimeMillis()
        ): List<LongRange> {
            if (to <= from) return emptyList()
            return sessions.mapNotNull { s ->
                val end = when (s.status) {
                    "completed" -> s.endedAt ?: return@mapNotNull null
                    "active" -> {
                        if (s.endedAt != null) {
                            s.endedAt
                        } else {
                            val accumulated = s.startedAt + s.activeDurationMs + s.pausedTotalMs
                            if (accumulated > s.startedAt) accumulated.coerceAtMost(now) else now
                        }
                    }
                    else -> return@mapNotNull null
                }
                val start = maxOf(s.startedAt, from)
                val clippedEnd = minOf(end, to)
                if (clippedEnd > start) start..(clippedEnd - 1) else null
            }
        }
    }
}
