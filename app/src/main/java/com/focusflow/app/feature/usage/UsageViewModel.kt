package com.focusflow.app.feature.usage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusflow.app.AppContainer
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.data.db.StudySessionEntity
import com.focusflow.app.usage.AppCategory
import com.focusflow.app.usage.AppFocusAttribute
import com.focusflow.app.usage.UsageSettings
import com.focusflow.app.usage.UsageStatsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UsageViewModel(private val container: AppContainer) : ViewModel() {

    data class UiState(
        val hasAccess: Boolean = false,
        val loading: Boolean = true,
        val todayUsage: List<UsageStatsRepository.AppUsageInfo> = emptyList(),
        val distractionReport: UsageStatsRepository.DistractionReport? = null,
        val settings: UsageSettings = UsageSettings(),
        val lastSession: StudySessionEntity? = null,
        val lastSessionUsage: UsageStatsRepository.UsageSummary? = null,
        val lastSessionLoading: Boolean = false
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.usagePreferences.flow.collect { settings ->
                _state.update { it.copy(settings = settings) }
            }
        }
        refresh()
    }

    private var refreshSeq = 0

    fun refresh() {
        val seq = ++refreshSeq
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val hasAccess = container.usageRepository.hasUsageAccess()
                    if (seq != refreshSeq) return@withContext
                    _state.update { it.copy(hasAccess = hasAccess, loading = true) }
                    if (!hasAccess) {
                        _state.update {
                            it.copy(
                                loading = false,
                                todayUsage = emptyList(),
                                distractionReport = null,
                                lastSession = null,
                                lastSessionUsage = null,
                                lastSessionLoading = false
                            )
                        }
                        return@withContext
                    }
                    val now = System.currentTimeMillis()
                    val today = container.usageRepository.todayUsage()
                    val dayStart = TimeUtils.startOfDay(now)
                    // 分心统计只覆盖今日专注会话期间，不把一整天非专注时段的应用使用算作分心
                    val focusIntervals = container.studyRepository.focusIntervals(dayStart, now, now)
                    val report = container.usageRepository.distractionReportWithin(focusIntervals, dayStart, now)
                    val lastSession = container.studyRepository.getCompletedSessions().firstOrNull()
                    if (seq != refreshSeq) return@withContext
                    _state.update {
                        it.copy(
                            hasAccess = true,
                            loading = false,
                            todayUsage = today,
                            distractionReport = report,
                            lastSession = lastSession,
                            lastSessionUsage = if (lastSession == null) null else it.lastSessionUsage,
                            lastSessionLoading = lastSession != null
                        )
                    }
                    if (lastSession != null) {
                        val end = lastSession.endedAt ?: System.currentTimeMillis()
                        val summary = container.usageRepository.usageBetween(lastSession.startedAt, end)
                        if (seq != refreshSeq) return@withContext
                        _state.update { it.copy(lastSessionUsage = summary, lastSessionLoading = false) }
                    } else {
                        _state.update { it.copy(lastSessionUsage = null, lastSessionLoading = false) }
                    }
                }
            }.onFailure {
                if (seq == refreshSeq) _state.update { it.copy(loading = false) }
            }
        }
    }

    fun openUsageAccessSettings() {
        container.usageRepository.openUsageAccessSettings()
    }

    fun setCategory(packageName: String, category: AppCategory) {
        viewModelScope.launch {
            container.usagePreferences.setCategory(packageName, category)
            refresh()
        }
    }

    fun clearCategory(packageName: String) {
        viewModelScope.launch {
            container.usagePreferences.clearCategory(packageName)
            refresh()
        }
    }

    fun setFocusAttribute(packageName: String, attribute: AppFocusAttribute) {
        viewModelScope.launch {
            container.usagePreferences.setFocusAttribute(packageName, attribute)
            refresh()
        }
    }

    fun clearFocusAttribute(packageName: String) {
        viewModelScope.launch {
            container.usagePreferences.clearFocusAttribute(packageName)
            refresh()
        }
    }

    fun setWhitelist(packageName: String, enabled: Boolean) {
        viewModelScope.launch {
            container.usagePreferences.setWhitelist(packageName, enabled)
            refresh()
        }
    }

    fun setDistraction(packageName: String, enabled: Boolean) {
        viewModelScope.launch {
            container.usagePreferences.setDistraction(packageName, enabled)
            refresh()
        }
    }

    fun labelOf(packageName: String): String = container.usageRepository.labelOf(packageName)

    fun iconOf(packageName: String): android.graphics.drawable.Drawable? =
        container.usageRepository.iconOf(packageName)
}
