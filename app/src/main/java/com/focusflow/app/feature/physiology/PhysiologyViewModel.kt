package com.focusflow.app.feature.physiology

import androidx.lifecycle.ViewModel
import com.focusflow.app.AppContainer
import com.focusflow.app.algorithms.AlgorithmSnapshot
import com.focusflow.app.bluetooth.BleConnectionStatus
import com.focusflow.app.data.prefs.UserPrefs
import com.focusflow.app.timer.StudySessionManager
import com.focusflow.app.timer.StudyUiState
import kotlinx.coroutines.flow.StateFlow

/**
 * 生理状态页 ViewModel：只消费 StudySessionManager 的实时算法快照与连接状态，
 * 展示真实设备数据（心率 / HRV / 基线对比 / 压力趋势），不做任何伪造或医学诊断。
 */
class PhysiologyViewModel(private val container: AppContainer) : ViewModel() {

    val liveMetrics: StateFlow<AlgorithmSnapshot?> = container.studySessionManager.liveMetrics
    val studyUi: StateFlow<StudyUiState> = container.studySessionManager.studyUi
    val studyState: StateFlow<StudySessionManager.StudySessionState> = container.studySessionManager.state
    val connectionStatus: StateFlow<BleConnectionStatus> = container.bleManager.connectionStatus
    val lastReading = container.bleManager.lastReading
    val prefs: StateFlow<UserPrefs> = container.preferences.state
}
