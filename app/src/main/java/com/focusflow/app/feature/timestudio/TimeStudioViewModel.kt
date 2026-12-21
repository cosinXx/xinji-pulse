package com.focusflow.app.feature.timestudio

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusflow.app.AppContainer
import com.focusflow.app.algorithms.AlgorithmSnapshot
import com.focusflow.app.alerts.CountdownAlarmScheduler
import com.focusflow.app.data.db.ImportantDateEntity
import com.focusflow.app.data.db.TimerRecordEntity
import com.focusflow.app.data.prefs.AlertSettings
import com.focusflow.app.data.prefs.CountdownSoundType
import com.focusflow.app.timer.CountdownMath
import com.focusflow.app.timer.CountdownTimer
import com.focusflow.app.timer.PomodoroConfig
import com.focusflow.app.timer.PomodoroState
import com.focusflow.app.timer.StopwatchEngine
import com.focusflow.app.timer.StudySessionManager
import com.focusflow.app.timer.StudyUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TimeStudioViewModel(private val container: AppContainer) : ViewModel() {

    val stopwatch: StateFlow<StopwatchEngine.State> = container.stopwatchEngine.state
    val countdownTimers: StateFlow<List<CountdownTimer>> = container.countdownEngine.timers
    val timerRecords: StateFlow<List<TimerRecordEntity>> = container.timerRepository
        .observeTimerRecords(60)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val dates: StateFlow<List<ImportantDateEntity>> = container.timerRepository
        .observeDates()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val pomodoro: StateFlow<PomodoroState> = container.pomodoroEngine.state
    val studyUi: StateFlow<StudyUiState> = container.studySessionManager.studyUi
    val studyState: StateFlow<StudySessionManager.StudySessionState> = container.studySessionManager.state
    val liveMetrics: StateFlow<AlgorithmSnapshot?> = container.studySessionManager.liveMetrics
    val alertSettings: StateFlow<AlertSettings> = container.alertPreferences.state
    val alarmRinging: StateFlow<Boolean> = container.alertEngine.alarmRinging

    /** 首页顶部定制的倒计时日期 id（0 = 未定制） */
    val pinnedDateId: StateFlow<Long> = container.preferences.state
        .map { it.pinnedImportantDateId }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    private val _exactAlarmAllowed = MutableStateFlow(CountdownAlarmScheduler.canScheduleExact(container.appContext))
    /** 是否已授予精确闹钟权限（Android 12+；未授权时后台提醒可能延迟） */
    val exactAlarmAllowed: StateFlow<Boolean> = _exactAlarmAllowed.asStateFlow()

    // 正向计时
    fun stopwatchStart() = container.stopwatchEngine.start()
    fun stopwatchPause() = container.stopwatchEngine.pause()
    fun stopwatchReset() = container.stopwatchEngine.reset()
    fun stopwatchFinish() {
        container.stopwatchEngine.finishAndSave()
    }

    // 倒计时
    fun addCountdown(label: String, hours: Int, minutes: Int, seconds: Int) {
        val total = CountdownMath.totalDurationMs(hours, minutes, seconds)
        container.countdownEngine.addTimer(label, total)
    }

    fun pauseCountdown(id: Long) = container.countdownEngine.pause(id)
    fun resumeCountdown(id: Long) = container.countdownEngine.resume(id)
    fun cancelCountdown(id: Long) = container.countdownEngine.cancel(id)
    fun stopAlarm() = container.alertEngine.stopAlarm()
    fun setCountdownSoundEnabled(enabled: Boolean) {
        viewModelScope.launch { container.alertPreferences.setCountdownSoundEnabled(enabled) }
    }
    fun setCountdownSoundType(type: CountdownSoundType) {
        viewModelScope.launch { container.alertPreferences.setCountdownSoundType(type) }
    }
    fun setCountdownVibrate(enabled: Boolean) {
        viewModelScope.launch { container.alertPreferences.setCountdownVibrate(enabled) }
    }
    fun refreshExactAlarmStatus() {
        _exactAlarmAllowed.value = CountdownAlarmScheduler.canScheduleExact(container.appContext)
    }
    fun openExactAlarmSettings(context: Context) {
        CountdownAlarmScheduler.openExactAlarmSettings(context)
        refreshExactAlarmStatus()
    }

    // 番茄钟
    fun pomodoroStart() = container.pomodoroEngine.start()
    fun pomodoroPause() = container.pomodoroEngine.pause()
    fun pomodoroReset() = container.pomodoroEngine.reset()
    fun pomodoroSkip() = container.pomodoroEngine.skipPhase()
    fun pomodoroUpdateConfig(config: PomodoroConfig) = container.pomodoroEngine.updateConfig(config)

    // 重要日期
    fun addDate(title: String, targetEpochDay: Long, note: String?) {
        viewModelScope.launch {
            container.timerRepository.addDate(
                ImportantDateEntity(
                    title = title,
                    targetEpochDay = targetEpochDay,
                    note = note
                )
            )
            container.studySessionManager.syncNextDateWidget()
        }
    }

    fun updateDate(date: ImportantDateEntity) {
        viewModelScope.launch {
            container.timerRepository.updateDate(date)
            container.studySessionManager.syncNextDateWidget()
        }
    }

    fun deleteDate(id: Long) {
        viewModelScope.launch {
            container.timerRepository.deleteDate(id)
            if (container.preferences.current().pinnedImportantDateId == id) {
                container.preferences.setPinnedImportantDateId(0L)
            }
            container.studySessionManager.syncNextDateWidget()
        }
    }

    /** 定制 / 取消首页顶部倒计时（传 null 取消定制） */
    fun setPinnedDate(id: Long?) {
        viewModelScope.launch {
            container.preferences.setPinnedImportantDateId(id ?: 0L)
        }
    }

    fun deleteTimerRecord(id: Long) {
        viewModelScope.launch {
            container.timerRepository.deleteTimerRecord(id)
        }
    }
}
