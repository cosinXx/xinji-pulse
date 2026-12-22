package com.focusflow.app.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusflow.app.AppContainer
import com.focusflow.app.algorithms.AlgorithmSnapshot
import com.focusflow.app.analytics.TodayOverview
import com.focusflow.app.bluetooth.BleConnectionStatus
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.data.db.ImportantDateEntity
import com.focusflow.app.data.db.StudySessionEntity
import com.focusflow.app.data.prefs.UserPrefs
import com.focusflow.app.timer.StudyMode
import com.focusflow.app.timer.StudySessionManager
import com.focusflow.app.timer.StudyUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class HomeViewModel(private val container: AppContainer) : ViewModel() {

    val studyState: StateFlow<StudySessionManager.StudySessionState> = container.studySessionManager.state
    val studyUi: StateFlow<StudyUiState> = container.studySessionManager.studyUi
    val liveMetrics: StateFlow<AlgorithmSnapshot?> = container.studySessionManager.liveMetrics
    val baseline: StateFlow<com.focusflow.app.algorithms.BaselineProfile?> = container.studySessionManager.baseline
    val connectionStatus: StateFlow<BleConnectionStatus> = container.bleManager.connectionStatus
    val lastReading = container.bleManager.lastReading
    val prefs: StateFlow<UserPrefs> = container.preferences.state

    /** 共享一份 Room 会话观察流，避免多个 StateFlow 各自订阅同一查询 */
    private val sessions: StateFlow<List<StudySessionEntity>> =
        container.analyticsRepository.observeSessions()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 今日累计专注时长与目标进度（来自分析域，包含进行中的会话） */
    private val _todayOverview = MutableStateFlow<TodayOverview?>(null)
    val todayOverview: StateFlow<TodayOverview?> = _todayOverview.asStateFlow()

    /** 最近 7 天每日专注时长（用于首页周柱状图） */
    private val _weeklyStats = MutableStateFlow<List<com.focusflow.app.analytics.DailyStat>>(emptyList())
    val weeklyStats: StateFlow<List<com.focusflow.app.analytics.DailyStat>> = _weeklyStats.asStateFlow()

    /** 跨天边界刷新（避免午夜后仍显示昨日累计；不轮询数据库） */
    private val dayBoundaryTicker: Flow<Long> = flow {
        while (true) {
            val now = System.currentTimeMillis()
            emit(now)
            val zone = ZoneId.systemDefault()
            val nextMidnight = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                .plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            delay((nextMidnight - now).coerceAtLeast(1_000L))
        }
    }

    /** 今日已完成专注的累计时长（不含当前进行中的会话，避免重复计算；按 startedAt 归属日） */
    val todayCompletedMs: StateFlow<Long> = combine(
        sessions,
        dayBoundaryTicker
    ) { list, now ->
        val zone = ZoneId.systemDefault()
        val start = LocalDate.ofEpochDay(TimeUtils.epochDay(now, zone))
            .atStartOfDay(zone).toInstant().toEpochMilli()
        list.filter { it.startedAt >= start && it.status == "completed" }
            .sumOf { it.activeDurationMs }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    val lastSession: StateFlow<StudySessionEntity?> = sessions
        .map { list -> list.firstOrNull { it.status == "completed" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val nextImportantDate: StateFlow<ImportantDateEntity?> = container.timerRepository.observeDates()
        .map { dates ->
            val today = TimeUtils.epochDay(System.currentTimeMillis())
            dates.filter { it.targetEpochDay >= today }.minByOrNull { it.targetEpochDay }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 用户长按定制的重要日期（仅定制后在首页顶部显示；未定制或已删除时为 null） */
    val pinnedImportantDate: StateFlow<ImportantDateEntity?> = combine(
        container.timerRepository.observeDates(),
        container.preferences.state.map { it.pinnedImportantDateId }.distinctUntilChanged()
    ) { dates, pinnedId ->
        if (pinnedId <= 0L) null else dates.firstOrNull { it.id == pinnedId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _ending = MutableStateFlow(false)
    val ending: StateFlow<Boolean> = _ending.asStateFlow()

    init {
        // 仅在会话集合/完成状态变化或目标变化时刷新今日概览：
        // 进行中会话每 2 秒的时长 checkpoint 不影响已完成统计，避免重复查库
        viewModelScope.launch {
            combine(
                sessions.map { list ->
                    list.map { s ->
                        Triple(s.id, s.status, if (s.status == "completed") s.activeDurationMs else 0L)
                    }
                }.distinctUntilChanged(),
                container.preferences.flow.map { it.dailyGoalMinutes }.distinctUntilChanged()
            ) { _, goal -> goal }.collectLatest { goal -> loadTodayOverview(goal) }
        }
        viewModelScope.launch {
            dayBoundaryTicker.drop(1).collect {
                loadTodayOverview(container.preferences.current().dailyGoalMinutes)
            }
        }
    }

    private suspend fun loadTodayOverview(goalMinutesRaw: Int) {
        val goalMinutes = goalMinutesRaw.takeIf { it > 0 }
        withContext(Dispatchers.IO) {
            runCatching {
                container.analyticsRepository.todayOverview(goalMinutes)
            }.onSuccess { _todayOverview.value = it }
            runCatching {
                container.analyticsRepository.dailyStats(7)
            }.onSuccess { _weeklyStats.value = it }
        }
    }

    fun refreshTodayOverview() {
        viewModelScope.launch {
            loadTodayOverview(container.preferences.current().dailyGoalMinutes)
        }
    }

    fun start(mode: StudyMode, onBlocked: (String) -> Unit = {}) {
        viewModelScope.launch {
            val ok = container.studySessionManager.startStudy(mode)
            if (!ok) {
                onBlocked(
                    when (mode) {
                        StudyMode.PHYSIOLOGY -> "未连接心率设备：请先连接设备，或切换到「普通专注计时」后点击「开始计时」。"
                        StudyMode.TIMER_ONLY -> "暂时无法开始，请稍后重试。"
                    }
                )
            }
        }
    }

    /** 专注进行中从普通计时切换到生理监测：设备已连接则原地升级，否则提示去连接 */
    fun enablePhysiologyForSession(onBlocked: (String) -> Unit = {}) {
        viewModelScope.launch {
            val ok = container.studySessionManager.enablePhysiologyForActiveSession()
            if (!ok) {
                onBlocked("正在普通专注计时：连接心率设备后会自动开启生理监测，也可以点击「去连接」。")
            }
        }
    }

    fun pause() {
        viewModelScope.launch { container.studySessionManager.pauseStudy() }
    }

    fun resume() {
        viewModelScope.launch { container.studySessionManager.resumeStudy() }
    }

    fun endStudy(onDone: (Long?) -> Unit) {
        if (_ending.value) return
        _ending.value = true
        viewModelScope.launch {
            val id = container.studySessionManager.endStudy()
            _ending.value = false
            loadTodayOverview(container.preferences.current().dailyGoalMinutes)
            onDone(id)
        }
    }
}
