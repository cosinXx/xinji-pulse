package com.focusflow.app.feature.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusflow.app.AppContainer
import com.focusflow.app.data.prefs.UserPrefs
import com.focusflow.app.timer.StudySessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProfileViewModel(private val container: AppContainer) : ViewModel() {

    data class Stats(val hrSamples: Int = 0, val sessions: Int = 0, val calibrationCount: Int = 0)

    val prefs: StateFlow<UserPrefs> = container.preferences.state

    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** 使用情况访问权限（响应式，供 UI 观察；同步入口 hasUsageAccess() 仍保留兼容） */
    private val _usageAccess = MutableStateFlow(false)
    val usageAccess: StateFlow<Boolean> = _usageAccess.asStateFlow()

    /** v6 规范静息基线采集状态（≥3 次独立 5 分钟静息会话） */
    val restingBaselineUi: StateFlow<StudySessionManager.RestingBaselineUiState> =
        container.studySessionManager.restingBaselineUi

    fun startRestingBaselineCapture() {
        container.studySessionManager.startRestingBaselineCapture()
    }

    fun cancelRestingBaselineCapture() {
        container.studySessionManager.cancelRestingBaselineCapture()
    }

    init {
        refreshStats()
    }

    fun refreshStats() {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    Stats(
                        hrSamples = container.healthRepository.hrCount(),
                        sessions = container.studyRepository.getSessionCount(),
                        calibrationCount = container.studyRepository.getCalibrationCount()
                    )
                }
            }.onSuccess { _stats.value = it }
            _usageAccess.value = runCatching { container.usageRepository.hasUsageAccess() }.getOrDefault(false)
        }
    }

    fun setGlassMode(mode: String) {
        viewModelScope.launch { container.preferences.setGlassMode(mode) }
    }

    fun setUserAge(age: Int?) {
        viewModelScope.launch { container.preferences.setUserAge(age) }
    }

    fun setUserGender(gender: String) {
        viewModelScope.launch { container.preferences.setUserProfile(age = null, gender = gender) }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { container.preferences.setThemeMode(mode) }
    }

    fun setDailyGoal(minutes: Int) {
        // 0 = 不设目标；自定义目标接受 10 分钟–24 小时的整数
        if (minutes != 0 && minutes !in com.focusflow.app.algorithms.StudyProgress.MIN_DAILY_GOAL_MINUTES..com.focusflow.app.algorithms.StudyProgress.MAX_DAILY_GOAL_MINUTES) return
        viewModelScope.launch { container.preferences.setDailyGoalMinutes(minutes) }
    }

    fun recomputeBaseline() {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { container.baselineManager.recompute() }
            }.onSuccess { p ->
                refreshStats()
                _message.value = if (p.restingHr != null) {
                    "基线已更新：静息心率 ${p.restingHr.toInt()} BPM" +
                        (p.hrvRmssd?.let { "，HRV 基线 ${it.toInt()} ms" } ?: "（HRV 需更多 RR 数据）")
                } else {
                    "采样不足（${p.sampleCount}/${com.focusflow.app.algorithms.BaselineCalculator.MIN_HR_SAMPLES} 次），继续采集心率后再试"
                }
            }.onFailure { err ->
                _message.value = "基线重算失败：${err.message ?: "请稍后重试"}"
            }
        }
    }

    fun resetCalibration() {
        viewModelScope.launch {
            container.preferences.setBias(0f, 0f)
            _message.value = "已重置算法校准偏置"
        }
    }

    fun exportData() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { container.dataExporter.exportToFile() }.getOrNull()
            }
            _message.value = result ?: "导出失败，请检查存储空间"
        }
    }

    fun clearAllData() {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    container.dataExporter.clearAllData()
                    container.preferences.clearBaseline()
                    container.specModelRepository.clearAll()
                    container.usagePreferences.clear()
                }
                refreshStats()
                _message.value = "已清空全部本地数据（心率、自习记录、计时记录、事件、日期、设备、使用分类、规范模型与校准）"
            }.onFailure { err ->
                _message.value = "清空失败：${err.message ?: "请稍后重试"}"
            }
        }
    }

    fun hasUsageAccess(): Boolean {
        val granted = runCatching { container.usageRepository.hasUsageAccess() }.getOrDefault(false)
        if (_usageAccess.value != granted) _usageAccess.value = granted
        return granted
    }

    fun openUsageAccessSettings() {
        container.usageRepository.openUsageAccessSettings()
    }

    fun consumeMessage() {
        _message.value = null
    }
}
