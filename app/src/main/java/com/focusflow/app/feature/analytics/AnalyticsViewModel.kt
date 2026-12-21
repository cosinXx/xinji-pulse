package com.focusflow.app.feature.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusflow.app.AppContainer
import com.focusflow.app.algorithms.AlgorithmSnapshot
import com.focusflow.app.analytics.DailyFocusStat
import com.focusflow.app.analytics.FocusDeepAnalysis
import com.focusflow.app.analytics.FocusInsight
import com.focusflow.app.analytics.InsightGenerator
import com.focusflow.app.analytics.TodayOverview
import com.focusflow.app.bluetooth.BleConnectionStatus
import com.focusflow.app.data.db.StudySessionEntity
import com.focusflow.app.timer.StudySessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AnalyticsViewModel(private val container: AppContainer) : ViewModel() {

    enum class Range(val label: String) {
        WEEK("7天"),
        MONTH("30天"),
        CUSTOM("自定义")
    }

    data class UiState(
        val range: Range = Range.WEEK,
        val loading: Boolean = true,
        val today: TodayOverview? = null,
        val daily: List<DailyFocusStat> = emptyList(),
        val deep: FocusDeepAnalysis? = null,
        val insights: List<FocusInsight> = emptyList(),
        val sessions: List<StudySessionEntity> = emptyList(),
        val customFromEpochDay: Long? = null,
        val customToEpochDay: Long? = null
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    val liveMetrics: StateFlow<AlgorithmSnapshot?> = container.studySessionManager.liveMetrics
    val connectionStatus: StateFlow<BleConnectionStatus> = container.bleManager.connectionStatus
    val studyState: StateFlow<StudySessionManager.StudySessionState> = container.studySessionManager.state

    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            // 会话列表每 2 秒的 checkpoint 更新不代表分析结果变化：仅在集合/完成状态/目标变化时重算
            combine(
                container.analyticsRepository.observeSessions().map { list ->
                    list.map { s ->
                        Triple(s.id, s.status, if (s.status == "completed") s.activeDurationMs else 0L)
                    }
                }.distinctUntilChanged(),
                container.preferences.flow.map { it.dailyGoalMinutes }.distinctUntilChanged()
            ) { _, _ -> Unit }.collect { triggerLoad() }
        }
    }

    private fun triggerLoad() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch { runCatching { load() } }
    }

    fun refresh() {
        triggerLoad()
    }

    fun setRange(range: Range) {
        if (range == Range.CUSTOM) return
        _state.update { it.copy(range = range, loading = true) }
        triggerLoad()
    }

    /** 自定义范围：起止日期均为 epochDay，调用 dailyFocusStatsRange */
    fun setCustomRange(fromEpochDay: Long, toEpochDay: Long) {
        if (fromEpochDay > toEpochDay) return
        _state.update {
            it.copy(
                range = Range.CUSTOM,
                customFromEpochDay = fromEpochDay,
                customToEpochDay = toEpochDay,
                loading = true
            )
        }
        triggerLoad()
    }

    private suspend fun load() = withContext(Dispatchers.IO) {
        val snapshot = _state.value
        val goalMinutes = container.preferences.current().dailyGoalMinutes.takeIf { it > 0 }
        val now = System.currentTimeMillis()

        val today = container.analyticsRepository.todayOverview(goalMinutes, now)
        val daily = when (snapshot.range) {
            Range.WEEK -> container.analyticsRepository.dailyFocusStats(7, goalMinutes, now)
            Range.MONTH -> container.analyticsRepository.dailyFocusStats(30, goalMinutes, now)
            Range.CUSTOM -> {
                val from = snapshot.customFromEpochDay
                val to = snapshot.customToEpochDay
                if (from != null && to != null) {
                    container.analyticsRepository.dailyFocusStatsRange(from, to, goalMinutes)
                } else {
                    emptyList()
                }
            }
        }
        val days = when (snapshot.range) {
            Range.WEEK -> 7
            Range.MONTH -> 30
            Range.CUSTOM -> {
                val from = snapshot.customFromEpochDay
                val to = snapshot.customToEpochDay
                if (from != null && to != null) (to - from + 1).toInt().coerceIn(1, 366) else 7
            }
        }
        val deep = container.analyticsRepository.deepAnalysis(days, goalMinutes, now)
        val insights = InsightGenerator.generate(today, daily, deep)
        val sessions = container.analyticsRepository.todaySessions(now)

        _state.update {
            it.copy(
                loading = false,
                today = today,
                daily = daily,
                deep = deep,
                insights = insights,
                sessions = sessions
            )
        }
    }
}
