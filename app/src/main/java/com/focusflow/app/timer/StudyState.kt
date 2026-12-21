package com.focusflow.app.timer

/**
 * 统一学习状态机（页面、计时器、蓝牙模块、算法引擎共用同一套状态）。
 *
 * 状态含义：
 *  - DISCONNECTED：未连接设备（或未开始学习且未连接）——计时仍可作为普通计时器使用；
 *  - CONNECTING：正在连接 / 重连设备；
 *  - CONNECTED_NO_DATA：设备已连接但尚未收到有效心率数据（或未开始采集）；
 *  - CALIBRATING：已收到连续真实心率，正在完成初始校准（约 3 分钟）；
 *  - MONITORING：校准完成，正常输出专注度 / 压力估算；
 *  - PAUSED：用户暂停学习（计时与生理分析同时暂停）；
 *  - DATA_INTERRUPTED：学习进行中但心率数据超时或设备断连，生理分析暂停、计时继续；
 *  - FINISHED：学习刚刚结束（短暂展示）；
 *  - ERROR：设备连接失败。
 */
enum class StudyState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED_NO_DATA,
    CALIBRATING,
    MONITORING,
    PAUSED,
    DATA_INTERRUPTED,
    FINISHED,
    ERROR
}

/** 学习模式：首页卡片左右滑动选择 */
enum class StudyMode {
    /** 连接设备 · 生理监测（需要 BLE 设备已连接，采集真实心率并估算压力/专注） */
    PHYSIOLOGY,
    /** 不连接设备 · 普通计时（只记录学习时长，不做任何生理分析与估算） */
    TIMER_ONLY
}

/** 状态机对外输出：UI 只读这个对象，不自行拼装状态 */
data class StudyUiState(
    val state: StudyState = StudyState.DISCONNECTED,
    val label: String = "未连接设备",
    val detail: String = "连接标准 BLE 心率设备后可进行生理监测；也可以直接使用普通专注计时",
    val mode: StudyMode = StudyMode.PHYSIOLOGY,
    val sessionActive: Boolean = false,
    val monitoringPhysiology: Boolean = false,
    val calibrationProgress: Float = 0f,
    val signalQuality: Float = 0f,
    val hrFresh: Boolean = false,
    val lastHrAt: Long? = null,
    val lastHrBpm: Int? = null,
    val deviceName: String? = null,
    val batteryLevel: Int? = null,
    val updatedAt: Long = 0L
) {
    val isRunning: Boolean get() = sessionActive && state != StudyState.PAUSED
    val isPaused: Boolean get() = state == StudyState.PAUSED
}
