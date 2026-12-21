package com.focusflow.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 心率采样（BLE 通知原始数据；rrIntervalsMs 仅在设备提供 RR 间期时有值） */
@Entity(
    tableName = "heart_rate_samples",
    indices = [Index("timestamp"), Index("sessionId")]
)
data class HeartRateSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val bpm: Int,
    /** 逗号分隔的 RR 间期（毫秒），设备不支持时为 null */
    val rrIntervalsMs: String? = null,
    /** 传感器接触状态：true 贴合 / false 未贴合 / null 设备不支持 */
    val contactDetected: Boolean? = null,
    val sessionId: Long? = null,
    val source: String = "ble"
)

/** 算法估算指标采样（压力 / 专注度 / HRV） */
@Entity(
    tableName = "metric_samples",
    indices = [Index("timestamp"), Index("sessionId")]
)
data class MetricSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val sessionId: Long? = null,
    /** 0..100 压力估算；null = 数据不足 */
    val stressScore: Float? = null,
    val stressConfidence: Float = 0f,
    /** 0..100 专注度估算；null = 未在学习或数据不足 */
    val focusScore: Float? = null,
    val focusConfidence: Float = 0f,
    /** 当前窗口 RMSSD（毫秒）；无有效 RR 数据时 null */
    val hrvRmssd: Float? = null,
    /** 状态说明 / 原因 */
    val reason: String? = null
)

/** 学习记录（Study Mode 一次完整学习） */
@Entity(
    tableName = "study_sessions",
    indices = [Index("startedAt")]
)
data class StudySessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long? = null,
    /** 有效学习时长（不含暂停） */
    val activeDurationMs: Long = 0,
    val pausedTotalMs: Long = 0,
    val avgHr: Float? = null,
    val minHr: Int? = null,
    val maxHr: Int? = null,
    val avgStress: Float? = null,
    val avgFocus: Float? = null,
    /** 数据有效率 0..1：有效心率采样覆盖时长 / 学习时长 */
    val dataValidity: Float = 0f,
    /** 用户主观感受 1..5 */
    val selfFeedback: Int? = null,
    val feedbackNote: String? = null,
    /** active / completed */
    val status: String = "active",
    /** physiology / timer_only */
    val mode: String = "physiology"
)

/** 计时器历史记录（正向计时 / 倒计时） */
@Entity(
    tableName = "timer_records",
    indices = [Index("startedAt")]
)
data class TimerRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** stopwatch / countdown */
    val type: String,
    val label: String,
    val targetDurationMs: Long? = null,
    val elapsedMs: Long,
    val startedAt: Long,
    val endedAt: Long? = null,
    val completed: Boolean = false
)

/** 重要日期倒计时 */
@Entity(tableName = "important_dates")
data class ImportantDateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    /** LocalDate.toEpochDay() */
    val targetEpochDay: Long,
    val note: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

/** 已连接过的设备 */
@Entity(tableName = "devices")
data class DeviceEntity(
    @PrimaryKey val address: String,
    val name: String,
    val adapterId: String = "standard_hr",
    val lastConnectedAt: Long,
    val supportsHrv: Boolean = false
)

/** 用户主观反馈（用于算法校准） */
@Entity(tableName = "calibration_entries")
data class CalibrationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val sessionId: Long? = null,
    /** 1..5 */
    val selfFocus: Int,
    /** 1..5 */
    val selfStress: Int
)

/** 学习过程事件时间轴（区分真实传感器事件、算法推断事件与用户操作） */
@Entity(
    tableName = "study_events",
    indices = [Index("sessionId"), Index("timestamp")]
)
data class StudyEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long? = null,
    val timestamp: Long,
    /** STUDY_START / CALIBRATION_DONE / HR_INTERRUPTED / HR_RECOVERED / APP_SWITCH / DISTRACTION / ALERT / PAUSED / RESUMED / STUDY_END */
    val type: String,
    val title: String,
    val detail: String? = null,
    /** 来源：sensor（真实传感器/系统事件）/ inferred（算法推断）/ user（用户操作）/ system */
    val source: String = "system"
)
