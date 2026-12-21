package com.focusflow.app.feature.report

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusflow.app.AppContainer
import com.focusflow.app.data.db.StudyEventEntity
import com.focusflow.app.data.db.StudySessionEntity
import com.focusflow.app.design.components.ChartPoint
import com.focusflow.app.usage.UsageStatsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReportViewModel(
    private val container: AppContainer,
    private val sessionId: Long
) : ViewModel() {

    data class Timeline(
        val hr: List<ChartPoint> = emptyList(),
        val stress: List<ChartPoint> = emptyList(),
        val focus: List<ChartPoint> = emptyList()
    )

    val session: StateFlow<StudySessionEntity?> = container.studyRepository
        .observeSession(sessionId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 专注事件时间轴（真实传感器事件 / 算法推断 / 用户操作分别标注来源） */
    val events: StateFlow<List<StudyEventEntity>> = container.database.studyEventDao()
        .observeBySession(sessionId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _timeline = MutableStateFlow(Timeline())
    val timeline: StateFlow<Timeline> = _timeline.asStateFlow()

    private val _usage = MutableStateFlow<UsageStatsRepository.UsageSummary?>(null)
    val usage: StateFlow<UsageStatsRepository.UsageSummary?> = _usage.asStateFlow()

    private val _usageAccess = MutableStateFlow(false)
    val usageAccess: StateFlow<Boolean> = _usageAccess.asStateFlow()

    private val _submitting = MutableStateFlow(false)
    val submitting: StateFlow<Boolean> = _submitting.asStateFlow()

    private val _submitResult = MutableStateFlow<String?>(null)
    val submitResult: StateFlow<String?> = _submitResult.asStateFlow()

    init {
        // 会话落库/更新（如结束时补全 endedAt）后自动重算时间轴与使用统计；反馈更新不触发重算
        viewModelScope.launch {
            session
                .map { s -> s?.let { Triple(it.id, it.startedAt, it.endedAt) } }
                .distinctUntilChanged()
                .filterNotNull()
                .collectLatest { (_, startedAt, endedAt) ->
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val points = container.analyticsRepository.sessionTimeline(sessionId)
                            val start = startedAt.takeIf { it > 0L }
                                ?: points.firstOrNull()?.timestamp ?: 0L
                            _timeline.value = Timeline(
                                hr = points.mapNotNull { p ->
                                    p.bpm?.let { ChartPoint(p.timestamp - start, it.toFloat()) }
                                },
                                stress = points.mapNotNull { p ->
                                    p.stress?.let { ChartPoint(p.timestamp - start, it) }
                                },
                                focus = points.mapNotNull { p ->
                                    p.focus?.let { ChartPoint(p.timestamp - start, it) }
                                }
                            )
                            // 专注期间应用使用统计（仅授权后读取真实 UsageStats；未授权保持 null）
                            val access = container.usageRepository.hasUsageAccess()
                            _usageAccess.value = access
                            if (access) {
                                val end = endedAt ?: System.currentTimeMillis()
                                _usage.value = container.usageRepository.usageBetween(startedAt, end)
                            } else {
                                _usage.value = null
                            }
                        }
                    }
                }
        }
    }

    fun submitFeedback(selfFocus: Int, selfStress: Int, note: String) {
        if (_submitting.value) return
        _submitting.value = true
        viewModelScope.launch {
            val ok = runCatching {
                container.studyRepository.submitFeedback(sessionId, selfFocus, selfStress, note.ifBlank { null })
            }.isSuccess
            _submitting.value = false
            _submitResult.value = if (ok) {
                "反馈已保存，将用于校准你的个人算法模型"
            } else {
                "保存失败，请稍后重试"
            }
        }
    }
}
