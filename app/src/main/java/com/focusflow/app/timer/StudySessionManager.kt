package com.focusflow.app.timer

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import com.focusflow.app.AppContainer
import com.focusflow.app.alerts.AlertKind
import com.focusflow.app.algorithms.AlgorithmSnapshot
import com.focusflow.app.algorithms.Availability
import com.focusflow.app.algorithms.BaselineCalculator
import com.focusflow.app.algorithms.BaselineProfile
import com.focusflow.app.algorithms.BehaviorSignals
import com.focusflow.app.algorithms.BehaviorTracker
import com.focusflow.app.algorithms.FocusState
import com.focusflow.app.algorithms.ForegroundEvent
import com.focusflow.app.algorithms.ForegroundEventType
import com.focusflow.app.algorithms.ForegroundState
import com.focusflow.app.algorithms.ForegroundTracker
import com.focusflow.app.algorithms.HrReading
import com.focusflow.app.algorithms.LabeledSample
import com.focusflow.app.algorithms.PersonalBaseline
import com.focusflow.app.algorithms.RestingBaselineCodec
import com.focusflow.app.algorithms.RestingBaselineCollector
import com.focusflow.app.algorithms.SpecFeatureExtractor
import com.focusflow.app.algorithms.SpecModelCodec
import com.focusflow.app.algorithms.SpecModels
import com.focusflow.app.algorithms.StudyProgress
import com.focusflow.app.algorithms.SustainedCondition
import com.focusflow.app.algorithms.UserProfile
import com.focusflow.app.bluetooth.BleConnectionState
import com.focusflow.app.bluetooth.BleConnectionStatus
import com.focusflow.app.bluetooth.StudyMonitorService
import com.focusflow.app.core.NotificationHelper
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.data.db.DeviceEntity
import com.focusflow.app.data.db.HeartRateSampleEntity
import com.focusflow.app.data.db.MetricSampleEntity
import com.focusflow.app.data.db.StudyEventEntity
import com.focusflow.app.data.prefs.UserPrefs
import com.focusflow.app.data.repository.joinToStringOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/**
 * 学习状态联动中枢（Study Mode）：
 * - 管理学习会话：开始 / 暂停 / 继续 / 结束；
 * - 统一状态机 StudyUiState：把会话状态、BLE 连接、数据新鲜度、校准进度合成一个状态；
 * - 订阅 BLE 心率读数：落库、喂给算法引擎（仅学习进行中）、驱动桌面小组件；
 * - 每 5 秒把「真实可用的」压力 / 专注度估算写入当前学习记录，数据不足不写假分数；
 * - 学习事件时间轴：开始、校准完成、数据中断、分心应用、提醒、暂停、结束；
 * - 结合 UsageStats（用户授权后）生成行为信号并触发分心提醒；
 * - 控制学习监测前台服务；应用重启后可恢复未结束的学习会话。
 */
class StudySessionManager(
    private val context: Context,
    private val container: AppContainer
) {
    enum class StudyStatus { IDLE, RUNNING, PAUSED }

    data class StudySessionState(
        val status: StudyStatus = StudyStatus.IDLE,
        val sessionId: Long? = null,
        val startedAt: Long = 0L,
        val accumulatedActiveMs: Long = 0L,
        val accumulatedPausedMs: Long = 0L,
        val resumedAt: Long = 0L,
        val pausedAt: Long = 0L,
        val mode: StudyMode = StudyMode.PHYSIOLOGY
    ) {
        fun elapsedMs(now: Long): Long =
            accumulatedActiveMs + if (status == StudyStatus.RUNNING && resumedAt > 0) {
                (now - resumedAt).coerceAtLeast(0)
            } else 0L

        fun pausedMs(now: Long): Long =
            accumulatedPausedMs + if (status == StudyStatus.PAUSED && pausedAt > 0) {
                (now - pausedAt).coerceAtLeast(0)
            } else 0L
    }

    /** v6 规范静息基线采集状态（≥3 次独立 5 分钟静息会话建立个体基线） */
    data class RestingBaselineUiState(
        val collecting: Boolean = false,
        val progress: Float = 0f,
        val elapsedMs: Long = 0L,
        val requiredMs: Long = RestingBaselineCollector.DEFAULT_DURATION_MS,
        val sessionCount: Int = 0,
        val requiredSessions: Int = PersonalBaseline.MIN_SESSIONS,
        val collectingValid: Boolean = false,
        val message: String = ""
    )

    /**
     * 状态收集、BLE 读数处理与周期 tick 共用单并发调度器：
     * 避免多线程同时改写行为信号/窗口状态造成竞态与偶发卡顿；耗时 DB 写入仍显式切到 Dispatchers.IO。
     */
    private val workDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + workDispatcher)

    private val _state = MutableStateFlow(StudySessionState())
    val state: StateFlow<StudySessionState> = _state.asStateFlow()

    private val _studyUi = MutableStateFlow(StudyUiState())
    val studyUi: StateFlow<StudyUiState> = _studyUi.asStateFlow()

    private val _liveMetrics = MutableStateFlow<AlgorithmSnapshot?>(null)
    val liveMetrics: StateFlow<AlgorithmSnapshot?> = _liveMetrics.asStateFlow()

    private val _baseline = MutableStateFlow<BaselineProfile?>(null)
    val baseline: StateFlow<BaselineProfile?> = _baseline.asStateFlow()

    private val _restingBaselineUi = MutableStateFlow(RestingBaselineUiState())
    val restingBaselineUi: StateFlow<RestingBaselineUiState> = _restingBaselineUi.asStateFlow()

    @Volatile
    private var restingCollector: RestingBaselineCollector? = null
    @Volatile
    private var restingStartedAt = 0L
    @Volatile
    private var restingSessionCount = 0
    @Volatile
    private var personalBaseline: PersonalBaseline? = null

    @Volatile
    private var currentPrefs = UserPrefs()

    @Volatile
    private var currentProfile = UserProfile.EMPTY

    /** v6 规范层：已校准压力/专注模型（由真实标注数据训练并持久化，无模型时为 null） */
    @Volatile
    private var currentSpecModels: SpecModels? = null
    private var initialized = false
    private var lastRecordedAt = 0L
    private var lastWidgetHrAt = 0L
    private var lastWidgetStudyAt = 0L
    private var lastMetricPersistAt = 0L
    private var lastAutoSampleAt = 0L
    private var autoSamplesSinceTrain = 0
    /** 自动压力标注用的近期唤醒指数窗口（相对本人本次会话中位数，保证正负样本都能自然产生） */
    private val autoActivationHistory = ArrayDeque<Float>()
    private var lastReadingUiRefreshAt = 0L
    private var finishedAt = 0L
    private var lastCheckpointAt = 0L
    private var lastSnapshotStatus: StudyStatus? = null
    private var lastTodayFocusBaseRefreshAt = 0L
    private var lastRestingSessionsRaw: String? = null
    private var lastSpecModelsRaw: String? = null
    private var lastWidgetTodaySec: Long? = null
    private var lastWidgetStudyFlags: Int? = null
    private var lastWidgetFocus: WidgetFocusSnapshot? = null

    private data class WidgetFocusSnapshot(val score: Int?, val confidence: Float)

    // 事件去重 / 状态跟踪
    private var calibrationLogged = false
    private var hrInterruptedLogged = false
    private var hrRecoveredPending = false
    private var disconnectLogged = false
    private var lastLongStudyAlertAt = 0L
    private val sustainedStress = SustainedCondition(3)
    private var lowFocusSince = 0L
    private var lowFocusAlerted = false

    // 临时基线：首次使用时尚无个人基线，先用本次前 30 次有效心率建立临时基线，避免首场学习无压力/专注输出
    private val sessionValidBpms = ArrayList<Int>()
    private var provisionalBaselineLogged = false

    // 行为监测（仅用户授权 UsageStats 后生效；仅计时模式同样采样行为，不采集生理数据）
    private var behaviorSignals: BehaviorSignals? = null
    private val behaviorTracker = BehaviorTracker()
    private val foregroundTracker = ForegroundTracker()
    private var lastUsageQueryAt = 0L
    private var lastUsagePollAt = 0L
    private var distractionAlerted = false
    private var lastBehaviorSampleAt = 0L

    // 行为分心占比滑动窗口（最近 5 分钟）：与 AlgorithmEngine 约定一致，
    // 避免长会话按整场累计被稀释后专注度长期几乎不变
    private data class BehaviorWindowSample(val at: Long, val dtMs: Long, val distracted: Boolean)
    private val behaviorWindow = ArrayDeque<BehaviorWindowSample>()
    private var behaviorWindowLastAt = 0L

    /** 今日其他会话累计专注时长缓存（不含当前进行中会话；当前会话 elapsed 实时叠加，跨天自动重算） */
    @Volatile
    private var todayFocusBaseMs = 0L
    @Volatile
    private var todayFocusBaseDay = Long.MIN_VALUE

    fun initialize() {
        if (initialized) return
        initialized = true
        scope.launch { runCatching { NotificationHelper.ensureChannels(context) } }

        scope.launch {
            container.preferences.flow.collect { prefs ->
                currentPrefs = prefs
                currentProfile = UserProfile(age = prefs.userAge, gender = prefs.userGender)
                val baselineProfile = BaselineProfile(
                    restingHr = prefs.baselineRestingHr,
                    hrvRmssd = prefs.baselineHrvRmssd,
                    sampleCount = prefs.baselineSampleCount,
                    updatedAt = prefs.baselineUpdatedAt,
                    hrMad = prefs.baselineHrMad,
                    hrvMad = prefs.baselineHrvMad,
                    lnRmssd = prefs.baselineLnRmssd,
                    sdnn = prefs.baselineSdnn,
                    isProvisional = prefs.baselineSampleCount in 1 until BaselineCalculator.MIN_SAMPLES
                )
                if (_baseline.value != baselineProfile) _baseline.value = baselineProfile
                // 仅在对应原始数据变化时解码，避免主题/目标等无关设置变更触发 JSON 解析
                if (prefs.restingBaselineSessions != lastRestingSessionsRaw) {
                    lastRestingSessionsRaw = prefs.restingBaselineSessions
                    val sessions = runCatching { RestingBaselineCodec.decode(prefs.restingBaselineSessions) }
                        .getOrDefault(emptyList())
                    restingSessionCount = sessions.size
                    personalBaseline = PersonalBaseline.fromRestingSessions(sessions)
                    if (_restingBaselineUi.value.sessionCount != sessions.size) {
                        _restingBaselineUi.value = _restingBaselineUi.value.copy(sessionCount = sessions.size)
                    }
                }
                if (prefs.specModelsRaw != lastSpecModelsRaw) {
                    lastSpecModelsRaw = prefs.specModelsRaw
                    // 规范模型：训练/清除后经 DataStore 流即时生效，无需重启会话
                    currentSpecModels = runCatching { SpecModelCodec.decode(prefs.specModelsRaw) }
                        .onFailure { logError("decodeSpecModels", it) }
                        .getOrNull()
                }
                container.bleManager.autoReconnect = prefs.autoReconnect
            }
        }
        scope.launch {
            container.bleManager.readings.collect { reading -> handleReading(reading) }
        }
        scope.launch {
            container.bleManager.connectionStatus.collect { status -> handleConnectionStatus(status) }
        }
        scope.launch {
            runCatching {
                restoreActiveSession()
                container.baselineManager.refreshIfStale()
                refreshWidgetFromDb()
                syncNextDateWidget()
            }
        }
        scope.launch {
            while (true) {
                // 自适应节拍：学习进行中 2s；空闲 / 暂停 / 已连接待机自动降频，减少后台唤醒与计算
                delay(nextTickDelayMs())
                try {
                    tick()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logError("tick", e)
                }
            }
        }
    }

    // ---------------- 学习会话控制 ----------------

    /**
     * 开始学习。
     * @return 是否成功开始；生理监测模式要求设备已连接，否则返回 false 由 UI 引导连接或切换普通计时。
     */
    suspend fun startStudy(mode: StudyMode = StudyMode.PHYSIOLOGY): Boolean = withContext(workDispatcher) {
        if (_state.value.status != StudyStatus.IDLE) return@withContext false
        if (mode == StudyMode.PHYSIOLOGY &&
            container.bleManager.connectionStatus.value.state != BleConnectionState.CONNECTED
        ) {
            return@withContext false
        }
        val now = System.currentTimeMillis()
        val id = runCatching {
            container.studyRepository.createSession(
                now,
                if (mode == StudyMode.PHYSIOLOGY) "physiology" else "timer_only"
            )
        }.getOrNull() ?: return@withContext false
        container.algorithmEngine.reset()
        resetSessionTracking()
        finishedAt = 0L
        container.alertEngine.resetCooldowns()
        _state.value = StudySessionState(
            status = StudyStatus.RUNNING,
            sessionId = id,
            startedAt = now,
            resumedAt = now,
            mode = mode
        )
        if (mode == StudyMode.PHYSIOLOGY) {
            logEvent(id, "STUDY_START", "开始自习（生理监测）", "自习计时与真实心率采集开始", "user", now)
        } else {
            logEvent(id, "STUDY_START", "开始自习（普通专注计时）", "记录自习时长与行为专注度估算，不采集心率", "user", now)
        }
        syncMonitorService()
        updateWidgetNow()
        tick()
        true
    }

    suspend fun pauseStudy() = withContext(workDispatcher) {
        pauseStudyInternal(autoExit = false)
    }

    /**
     * 专注进行中把「普通专注计时」升级为「生理监测」：
     * 保留已记录时长与会话，不中断计时；设备已连接时立即开始采集心率并重新校准。
     * @return true = 当前已是生理监测（或会话不存在，无需处理）；false = 仍未连接设备，无法升级
     */
    suspend fun enablePhysiologyForActiveSession(): Boolean = withContext(workDispatcher) {
        val s = _state.value
        if (s.status == StudyStatus.IDLE) return@withContext true
        if (s.mode == StudyMode.PHYSIOLOGY) return@withContext true
        if (container.bleManager.connectionStatus.value.state != BleConnectionState.CONNECTED) {
            return@withContext false
        }
        upgradeActiveSessionToPhysiology(
            now = System.currentTimeMillis(),
            title = "手动开启生理监测",
            detail = "在普通专注计时中切换为生理监测：保留已计时长，开始采集心率并重新校准",
            source = "user"
        )
        true
    }

    /** 普通计时中连接设备 / 手动切换时，将会话原地升级为生理监测（不重置计时） */
    private suspend fun upgradeActiveSessionToPhysiology(
        now: Long,
        title: String,
        detail: String,
        source: String
    ): Boolean {
        val s = _state.value
        if (s.status == StudyStatus.IDLE || s.mode == StudyMode.PHYSIOLOGY) return false
        _state.value = s.copy(mode = StudyMode.PHYSIOLOGY)
        // 生理分析从升级时刻重新开始，需要重新完成初始校准
        container.algorithmEngine.reset()
        calibrationLogged = false
        hrInterruptedLogged = false
        disconnectLogged = false
        hrRecoveredPending = false
        sessionValidBpms.clear()
        provisionalBaselineLogged = false
        sustainedStress.reset()
        lowFocusSince = 0L
        lowFocusAlerted = false
        lastReadingUiRefreshAt = 0L
        lastSnapshotStatus = null
        logEvent(s.sessionId, "MODE_UPGRADED", title, detail, source, now)
        val id = s.sessionId
        if (id != null) {
            runCatching {
                val session = container.studyRepository.getSession(id)
                if (session != null) container.studyRepository.updateSession(session.copy(mode = "physiology"))
            }.onFailure { logError("upgradeMode", it) }
        }
        syncMonitorService()
        updateWidgetNow()
        refreshStudyUi(now, _liveMetrics.value)
        return true
    }

    /**
     * 应用退出时自动暂停（由 Activity.onDestroy(isFinishing) / Service.onTaskRemoved 触发）：
     * 暂停正在进行的专注会话、独立正向计时与番茄钟；倒计时保持后台提醒不受影响。
     */
    suspend fun autoPauseOnAppExit() = withContext(workDispatcher) {
        if (_state.value.status == StudyStatus.RUNNING) {
            pauseStudyInternal(autoExit = true)
        }
        runCatching { container.stopwatchEngine.pause() }
        runCatching { container.pomodoroEngine.pause() }
    }

    /** 异步触发退出自动暂停（供 Activity onDestroy 等非挂起生命周期回调使用） */
    fun requestAutoPauseOnAppExit() {
        scope.launch { runCatching { autoPauseOnAppExit() } }
    }

    private suspend fun pauseStudyInternal(autoExit: Boolean) {
        val s = _state.value
        if (s.status != StudyStatus.RUNNING) return
        val now = System.currentTimeMillis()
        // 暂停前立即结算分心段，避免暂停时长被计入分心
        behaviorTracker.onPause(now)
        behaviorSignals = null
        distractionAlerted = false
        lowFocusSince = 0L
        lowFocusAlerted = false
        sustainedStress.reset()
        lastBehaviorSampleAt = 0L
        lastUsagePollAt = 0L
        resetBehaviorWindow()
        _state.value = s.copy(
            status = StudyStatus.PAUSED,
            accumulatedActiveMs = s.elapsedMs(now),
            resumedAt = 0L,
            pausedAt = now
        )
        if (autoExit) {
            logEvent(s.sessionId, "PAUSED", "应用退出，自动暂停", "检测到应用退出，计时与生理分析已自动暂停", "system", now)
        } else {
            logEvent(s.sessionId, "PAUSED", "暂停自习", "计时与生理分析已暂停", "user", now)
        }
        runCatching { persistCheckpoint(now) }
        lastCheckpointAt = now
        // 立即刷新 liveMetrics 为 PAUSED（专注分 null），并同步小组件
        lastWidgetStudyAt = 0L
        tick()
    }

    suspend fun resumeStudy() = withContext(workDispatcher) {
        val s = _state.value
        if (s.status != StudyStatus.PAUSED) return@withContext
        val now = System.currentTimeMillis()
        behaviorTracker.onResume(now)
        behaviorSignals = null
        distractionAlerted = false
        lowFocusSince = 0L
        lowFocusAlerted = false
        sustainedStress.reset()
        lastBehaviorSampleAt = 0L
        lastUsagePollAt = 0L
        resetBehaviorWindow()
        _state.value = s.copy(
            status = StudyStatus.RUNNING,
            accumulatedPausedMs = s.pausedMs(now),
            pausedAt = 0L,
            resumedAt = now
        )
        logEvent(
            s.sessionId, "RESUMED", "继续自习",
            if (s.mode == StudyMode.TIMER_ONLY) "恢复计时与行为专注度采样" else "恢复计时与生理数据采集",
            "user", now
        )
        runCatching { persistCheckpoint(now) }
        lastCheckpointAt = now
        lastWidgetStudyAt = 0L
        tick()
    }

    /** 结束学习并生成报告，返回 sessionId（供跳转报告页） */
    suspend fun endStudy(): Long? = withContext(workDispatcher) {
        val s = _state.value
        if (s.status == StudyStatus.IDLE) return@withContext null
        val now = System.currentTimeMillis()
        val elapsed = s.elapsedMs(now)
        val paused = s.pausedMs(now)
        val id = s.sessionId
        if (id != null) {
            logEvent(id, "STUDY_END", "结束自习", "本次自习结束，生成自习报告", "user", now)
        }
        _state.value = StudySessionState()
        if (id != null) {
            runCatching {
                container.studyRepository.finalizeSession(id, now, elapsed, paused)
            }.onFailure { logError("finalizeSession", it) }
            // 会话结束后真正重算个人基线（含 HR/HRV 稳健统计），否则压力/专注规范模型会一直缺基线
            scope.launch(Dispatchers.IO) {
                runCatching { container.baselineManager.recompute() }
                    .onSuccess { profile ->
                        _baseline.value = profile
                        personalBaseline = runCatching { container.baselineManager.personalBaseline() }.getOrNull()
                    }
                    .onFailure { logError("recomputeBaseline", it) }
            }
        }
        container.algorithmEngine.reset()
        _liveMetrics.value = null
        finishedAt = now
        resetSessionTracking()
        syncMonitorService()
        ensureTodayFocusBase(now, force = true)
        updateWidgetNow()
        refreshStudyUi(now, null)
        id
    }

    // 供桌面小组件快捷操作使用：已连接设备则生理监测，否则普通计时
    suspend fun startFromExternal() {
        withContext(workDispatcher) {
            if (_state.value.status != StudyStatus.IDLE) return@withContext
            val connected = container.bleManager.connectionStatus.value.state == BleConnectionState.CONNECTED
            startStudy(if (connected) StudyMode.PHYSIOLOGY else StudyMode.TIMER_ONLY)
        }
    }

    suspend fun togglePauseFromExternal() {
        withContext(workDispatcher) {
            when (_state.value.status) {
                StudyStatus.RUNNING -> pauseStudy()
                StudyStatus.PAUSED -> resumeStudy()
                StudyStatus.IDLE -> startFromExternal()
            }
        }
    }

    suspend fun resumeFromExternal() {
        withContext(workDispatcher) {
            if (_state.value.status == StudyStatus.PAUSED) resumeStudy()
        }
    }

    private suspend fun restoreActiveSession() {
        val active = container.studyRepository.getActiveSession() ?: return
        if (_state.value.status != StudyStatus.IDLE) return
        val now = System.currentTimeMillis()
        // 上次进程退出时未结束的会话恢复为「已暂停」，不再自动继续计时，等待用户手动继续
        _state.value = StudySessionState(
            status = StudyStatus.PAUSED,
            sessionId = active.id,
            startedAt = active.startedAt,
            accumulatedActiveMs = active.activeDurationMs,
            accumulatedPausedMs = active.pausedTotalMs,
            resumedAt = 0L,
            pausedAt = now,
            mode = if (active.mode == "timer_only") StudyMode.TIMER_ONLY else StudyMode.PHYSIOLOGY
        )
        container.algorithmEngine.reset()
        resetSessionTracking()
        behaviorTracker.onPause(now)
        logEvent(
            active.id,
            "SESSION_RESTORED",
            "恢复未结束的自习（已自动暂停）",
            "上次退出应用时自习未结束，已自动暂停，可手动继续",
            "system",
            now
        )
        syncMonitorService()
        refreshStudyUi(now, null)
    }

    private suspend fun persistCheckpoint(now: Long) {
        val s = _state.value
        val id = s.sessionId ?: return
        val session = container.studyRepository.getSession(id) ?: return
        if (session.status != "active") return
        container.studyRepository.updateSession(
            session.copy(
                activeDurationMs = s.elapsedMs(now),
                pausedTotalMs = s.pausedMs(now)
            )
        )
    }

    private fun resetSessionTracking() {
        calibrationLogged = false
        hrInterruptedLogged = false
        hrRecoveredPending = false
        disconnectLogged = false
        lastLongStudyAlertAt = 0L
        sustainedStress.reset()
        lowFocusSince = 0L
        lowFocusAlerted = false
        sessionValidBpms.clear()
        provisionalBaselineLogged = false
        behaviorSignals = null
        autoActivationHistory.clear()
        behaviorTracker.reset()
        foregroundTracker.reset()
        lastUsageQueryAt = 0L
        distractionAlerted = false
        lastBehaviorSampleAt = 0L
        lastUsagePollAt = 0L
        lastMetricPersistAt = 0L
        lastCheckpointAt = 0L
        lastSnapshotStatus = null
        resetBehaviorWindow()
    }

    /** 清空行为分心占比滑动窗口（开场 / 暂停 / 继续 / 未授权时调用） */
    private fun resetBehaviorWindow() {
        synchronized(behaviorWindow) {
            behaviorWindow.clear()
            behaviorWindowLastAt = 0L
        }
    }

    /**
     * 记录一次前台采样并返回最近 5 分钟窗口内的分心占比。
     * distracted 为 null 表示本次前台状态未知，该区间不计入分子与分母。
     */
    private fun recordBehaviorWindow(now: Long, distracted: Boolean?): Float? {
        synchronized(behaviorWindow) {
            val prev = behaviorWindowLastAt
            val dt = if (prev > 0L && prev <= now) (now - prev).coerceAtMost(BEHAVIOR_WINDOW_MS) else 0L
            behaviorWindowLastAt = now
            if (dt > 0L && distracted != null) {
                behaviorWindow.addLast(BehaviorWindowSample(now, dt, distracted))
            }
            while (behaviorWindow.isNotEmpty() && now - behaviorWindow.first().at > BEHAVIOR_WINDOW_MS) {
                behaviorWindow.removeFirst()
            }
            var trackedMs = 0L
            var distractedMs = 0L
            for (sample in behaviorWindow) {
                trackedMs += sample.dtMs
                if (sample.distracted) distractedMs += sample.dtMs
            }
            return StudyProgress.distractionRatio(distractedMs, trackedMs)
        }
    }

    // ---------------- 规范静息基线采集（≥3 次独立 5 分钟静息会话） ----------------

    /**
     * 开始一次 5 分钟静息基线采集（不受学习会话状态限制，但需要设备已连接并输出 RR/IBI）。
     * 采集期间无论是否在自习，有效 RR/IBI 读数都会进入规范质量门控收集器。
     */
    fun startRestingBaselineCapture() {
        // 与 tick / 心率处理统一在单线程调度器上执行，避免并发改写采集状态
        scope.launch { startRestingBaselineCaptureInternal() }
    }

    private fun startRestingBaselineCaptureInternal() {
        if (restingCollector != null) return
        val now = System.currentTimeMillis()
        restingCollector = RestingBaselineCollector()
        restingStartedAt = now
        _restingBaselineUi.value = _restingBaselineUi.value.copy(
            collecting = true,
            progress = 0f,
            elapsedMs = 0L,
            requiredMs = RestingBaselineCollector.DEFAULT_DURATION_MS,
            collectingValid = false,
            message = if (container.bleManager.connectionStatus.value.state == BleConnectionState.CONNECTED) {
                "正在等待有效 RR/IBI 数据：请静坐放松，保持设备贴合"
            } else {
                "请先连接心率设备；连接后将自动开始接收 RR/IBI 数据"
            }
        )
    }

    fun cancelRestingBaselineCapture() {
        scope.launch { cancelRestingBaselineCaptureInternal() }
    }

    private fun cancelRestingBaselineCaptureInternal() {
        if (restingCollector == null && !_restingBaselineUi.value.collecting) return
        restingCollector = null
        restingStartedAt = 0L
        _restingBaselineUi.value = _restingBaselineUi.value.copy(
            collecting = false,
            progress = 0f,
            elapsedMs = 0L,
            collectingValid = false,
            message = "已取消本次静息基线采集"
        )
    }

    private fun handleRestingBaselineReading(reading: HrReading, now: Long) {
        val collector = restingCollector ?: return
        val before = collector.sampleCount
        collector.addReading(reading)
        if (collector.sampleCount > before && !_restingBaselineUi.value.collectingValid) {
            _restingBaselineUi.value = _restingBaselineUi.value.copy(collectingValid = true)
        }
        if (collector.isDataComplete()) {
            restingCollector = null
            restingStartedAt = 0L
            scope.launch { finishRestingBaseline(collector) }
        }
    }

    private suspend fun finishRestingBaseline(collector: RestingBaselineCollector) {
        val session = collector.finish()
        if (session == null) {
            if (restingCollector == null) {
                _restingBaselineUi.value = _restingBaselineUi.value.copy(
                    collecting = false,
                    progress = 0f,
                    elapsedMs = 0L,
                    collectingValid = false,
                    message = "本次静息采集未达标（有效心搏比例、时间覆盖或数据跨度不足），未保存，请重新采集"
                )
            }
            return
        }
        val appended = runCatching { container.baselineManager.appendRestingSession(session) }
        val pb = appended.getOrNull() ?: personalBaseline
        if (appended.isSuccess) personalBaseline = pb
        val count = runCatching { container.baselineManager.restingSessions().size }
            .getOrDefault((restingSessionCount + 1).coerceAtMost(RestingBaselineCodec.MAX_SESSIONS))
        restingSessionCount = count
        val msg = if (appended.isFailure) {
            "静息会话保存失败，请稍后重试"
        } else if (pb != null) {
            "静息会话已保存（$count/${PersonalBaseline.MIN_SESSIONS}）：个体静息基线已生效"
        } else {
            val remain = (PersonalBaseline.MIN_SESSIONS - count).coerceAtLeast(1)
            "静息会话已保存（$count/${PersonalBaseline.MIN_SESSIONS}）：还需完成 $remain 次 5 分钟静息采集以建立个体基线"
        }
        if (restingCollector == null) {
            _restingBaselineUi.value = _restingBaselineUi.value.copy(
                collecting = false,
                progress = 1f,
                elapsedMs = RestingBaselineCollector.DEFAULT_DURATION_MS,
                collectingValid = false,
                sessionCount = count,
                message = msg
            )
        } else {
            // 用户已开启新一轮采集：只同步已完成次数，不覆盖新一轮进度
            _restingBaselineUi.value = _restingBaselineUi.value.copy(sessionCount = count)
        }
    }

    private fun updateRestingCaptureTick(now: Long) {
        val collector = restingCollector ?: return
        val elapsed = (now - restingStartedAt).coerceAtLeast(0L)
        val hasData = collector.sampleCount > 0
        val progress = if (hasData) collector.progress(now) else 0f
        val connected = container.bleManager.connectionStatus.value.state == BleConnectionState.CONNECTED
        val msg = when {
            !connected -> "设备未连接：请重新连接心率设备以继续静息采集"
            !hasData -> "等待有效 RR/IBI 数据：请静坐放松，保持设备贴合（若设备不支持 RR 间期将无法建立规范基线）"
            else -> "正在采集静息基线：请保持静坐、勿说话或移动（已获得有效 RR 数据）"
        }
        val updated = _restingBaselineUi.value.copy(
            collecting = true,
            progress = progress,
            elapsedMs = elapsed,
            collectingValid = hasData,
            message = msg
        )
        if (updated != _restingBaselineUi.value) _restingBaselineUi.value = updated
        if (elapsed >= RESTING_CAPTURE_TIMEOUT_MS) {
            restingCollector = null
            restingStartedAt = 0L
            _restingBaselineUi.value = _restingBaselineUi.value.copy(
                collecting = false,
                collectingValid = false,
                message = "静息采集超时（未获取到足量有效 RR/IBI 数据），已取消，请确认设备支持 RR 间期后重试"
            )
        }
    }

    // ---------------- BLE 数据接入 ----------------

    private fun handleReading(reading: HrReading) {
        val now = reading.timestamp
        // 同一秒内多条通知去重（保留首条）
        if (now - lastRecordedAt < 800L) return
        lastRecordedAt = now

        // 静息基线采集独立于学习会话：只要正在采集就接收有效读数
        handleRestingBaselineReading(reading, now)

        val s = _state.value
        val running = s.status == StudyStatus.RUNNING
        val physiology = running && s.mode == StudyMode.PHYSIOLOGY
        // 只有「生理监测模式」且学习进行中才喂给算法引擎；普通计时/暂停/空闲时不分析
        if (physiology) {
            container.algorithmEngine.onReading(reading)
            trackProvisionalBaseline(reading, now, s.sessionId)
            if (hrRecoveredPending || hrInterruptedLogged) {
                hrRecoveredPending = false
                if (hrInterruptedLogged) {
                    hrInterruptedLogged = false
                    logEvent(s.sessionId, "HR_RECOVERED", "心率数据恢复", "重新接收真实心率，校准将重新开始", "sensor", now)
                }
            }
        }
        // 普通计时模式不把心率样本挂到本次会话，避免记录混淆
        val sessionId = if (physiology) s.sessionId else null
        scope.launch(Dispatchers.IO) {
            runCatching {
                container.healthRepository.insertHr(
                    HeartRateSampleEntity(
                        timestamp = reading.timestamp,
                        bpm = reading.bpm,
                        rrIntervalsMs = reading.rrIntervalsMs.joinToStringOrNull(),
                        contactDetected = reading.contactDetected,
                        sessionId = sessionId
                    )
                )
            }.onFailure { logError("insertHr", it) }
        }
        if (now - lastWidgetHrAt >= 30_000L) {
            lastWidgetHrAt = now
            scope.launch {
                runCatching {
                    val name = container.bleManager.connectionStatus.value.device?.displayName
                    container.widgetStateStore.updateHeartRate(reading.bpm, true, name)
                    container.widgetUpdater.requestUpdate()
                }.onFailure { logError("widgetHeartRate", it) }
            }
        }
        if (running && now - lastReadingUiRefreshAt >= 2_000L) {
            lastReadingUiRefreshAt = now
            refreshStudyUi(now, _liveMetrics.value)
        }
    }

    /**
     * 临时基线：首次使用（DataStore 尚无静息心率基线）时，用本次前 30 次有效真实心率
     * 计算 20 分位数作为临时静息基线，让第一场学习在 3 分钟校准后就能输出压力/专注估算；
     * 学习结束后 [BaselineManager] 会用全部历史数据重新计算并覆盖。
     */
    private fun trackProvisionalBaseline(reading: HrReading, now: Long, sessionId: Long?) {
        if (reading.bpm !in 35..220 || reading.contactDetected == false) return
        val current = _baseline.value
        val resting = current?.restingHr
        if (resting != null && resting > 0f) return
        if (sessionValidBpms.size >= BaselineCalculator.MIN_HR_SAMPLES) return
        sessionValidBpms.add(reading.bpm)
        if (sessionValidBpms.size < BaselineCalculator.MIN_HR_SAMPLES) return

        val sorted = sessionValidBpms.sorted()
        val rawMedianHr = sorted[sorted.size / 2].toFloat()
        // 小样本临时基线：如填写了性别，用其静息心率群体先验做贝叶斯收缩（权重 3 个样本），
        // 样本增多后观测值自然占主导，不伪造个人基线；未填性别时与原始中位数一致。
        val prior = currentProfile.restingHrPrior
        val medianHr = if (prior != null) {
            (rawMedianHr * sorted.size + prior * 3f) / (sorted.size + 3f)
        } else rawMedianHr
        val profile = BaselineProfile(
            restingHr = medianHr,
            hrvRmssd = current?.hrvRmssd,
            sampleCount = sorted.size,
            updatedAt = now,
            isProvisional = true
        )
        _baseline.value = profile
        if (!provisionalBaselineLogged) {
            provisionalBaselineLogged = true
            logEvent(
                sessionId, "BASELINE_PROVISIONAL", "建立临时个人基线",
                "基于本次前 ${sorted.size} 次有效心率采样估算静息基线 ${medianHr.toInt()} BPM；自习结束后将用全部历史数据自动更新",
                "inferred", now
            )
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                container.preferences.setBaseline(
                    restingHr = profile.restingHr,
                    hrvRmssd = profile.hrvRmssd,
                    sampleCount = profile.sampleCount,
                    updatedAt = profile.updatedAt
                )
            }.onFailure { logError("setBaseline", it) }
        }
    }

    private suspend fun handleConnectionStatus(status: BleConnectionStatus) {
        try {
            val s = _state.value
            val active = s.status != StudyStatus.IDLE
            when (status.state) {
                BleConnectionState.CONNECTED -> {
                    val device = status.device
                    if (device != null) {
                        container.deviceRepository.saveDevice(
                            DeviceEntity(
                                address = device.address,
                                name = device.displayName,
                                lastConnectedAt = System.currentTimeMillis(),
                                supportsHrv = status.hrvSupported
                            )
                        )
                    }
                    container.widgetStateStore.updateHeartRate(null, true, device?.displayName)
                    container.widgetUpdater.requestUpdate()
                    StudyMonitorService.start(context)
                    if (active && s.mode == StudyMode.PHYSIOLOGY) {
                        // 重连后必须重新校准
                        container.algorithmEngine.reset()
                        hrRecoveredPending = true
                        if (disconnectLogged) {
                            logEvent(
                                s.sessionId, "DEVICE_RECONNECTED", "设备已重新连接",
                                "重新开始采集，需要重新完成初始校准", "sensor"
                            )
                        }
                        disconnectLogged = false
                    } else if (active && s.mode == StudyMode.TIMER_ONLY) {
                        // 普通计时期间连接设备：自动升级为生理监测，保留已计时长
                        upgradeActiveSessionToPhysiology(
                            now = System.currentTimeMillis(),
                            title = "已连接设备，自动开启生理监测",
                            detail = "普通专注计时期间连接心率设备：保留已计时长，自动升级为生理监测并开始采集心率",
                            source = "sensor"
                        )
                    }
                }
                BleConnectionState.DISCONNECTED,
                BleConnectionState.FAILED,
                BleConnectionState.RECONNECTING -> {
                    container.widgetStateStore.updateHeartRate(null, false, null)
                    container.widgetUpdater.requestUpdate()
                    if (active && s.status == StudyStatus.RUNNING && s.mode == StudyMode.PHYSIOLOGY) {
                        container.algorithmEngine.onDisconnected()
                        if (!disconnectLogged) {
                            disconnectLogged = true
                            hrInterruptedLogged = true
                            hrRecoveredPending = false
                            val reason = status.message ?: "设备连接断开"
                            logEvent(
                                s.sessionId, "HR_INTERRUPTED", "设备断连，暂停生理分析",
                                "$reason；自习计时继续", "sensor"
                            )
                            container.alertEngine.trigger(
                                AlertKind.DISCONNECT,
                                "心率设备已断开",
                                "已暂停生理数据分析，自习计时继续。请检查设备连接。"
                            )
                        }
                    }
                    syncMonitorService()
                }
                else -> Unit
            }
            refreshStudyUi(System.currentTimeMillis(), _liveMetrics.value)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            logError("connectionStatus", e)
        }
    }

    // ---------------- 周期计算 ----------------

    private suspend fun tick() {
        val now = System.currentTimeMillis()
        val s = _state.value
        val bleState = container.bleManager.connectionStatus.value.state
        val bleActive = bleState == BleConnectionState.CONNECTED ||
            bleState == BleConnectionState.CONNECTING ||
            bleState == BleConnectionState.RECONNECTING

        runCatching { updateRestingCaptureTick(now) }.onFailure { logError("restingTick", it) }

        if (s.status == StudyStatus.IDLE && !bleActive) {
            if (_liveMetrics.value != null) _liveMetrics.value = null
            refreshStudyUi(now, null)
            return
        }

        val prefs = currentPrefs
        val elapsed = s.elapsedMs(now)

        // 学习期间：行为信号采样（仅计时与生理监测模式都采样；未授权时只提供时长与目标进度）
        if (s.status == StudyStatus.RUNNING &&
            (lastUsagePollAt == 0L || now < lastUsagePollAt || now - lastUsagePollAt >= USAGE_POLL_MS)
        ) {
            lastUsagePollAt = now
            runCatching { pollBehavior(now, elapsed) }.onFailure { logError("pollBehavior", it) }
        }

        // 规范专注度仅由已校准模型输出；辅助「学习行为分」在仅计时模式同样输出；无心率时压力/生理状态自然为 UNAVAILABLE。
        // 仅在学习进行中或状态刚切换（如暂停瞬间需要把专注分置空）时重算快照，
        // 空闲 / 暂停保持上次结果，避免反复做 HRV/模型计算并向 UI 发射无意义新值。
        val snapshot: AlgorithmSnapshot? = when {
            s.status == StudyStatus.RUNNING -> {
                lastSnapshotStatus = StudyStatus.RUNNING
                val snap = container.algorithmEngine.snapshot(
                    now = now,
                    state = FocusState.STUDYING,
                    elapsedStudyMs = elapsed,
                    baseline = _baseline.value,
                    focusBias = prefs.focusBias,
                    stressBias = prefs.stressBias,
                    behavior = behaviorSignals,
                    userProfile = currentProfile,
                    personalBaseline = personalBaseline,
                    specModels = currentSpecModels
                )
                if (snap != _liveMetrics.value) _liveMetrics.value = snap
                snap
            }
            s.status == StudyStatus.PAUSED && lastSnapshotStatus != StudyStatus.PAUSED -> {
                lastSnapshotStatus = StudyStatus.PAUSED
                val snap = container.algorithmEngine.snapshot(
                    now = now,
                    state = FocusState.PAUSED,
                    elapsedStudyMs = elapsed,
                    baseline = _baseline.value,
                    focusBias = prefs.focusBias,
                    stressBias = prefs.stressBias,
                    behavior = null,
                    userProfile = currentProfile,
                    personalBaseline = personalBaseline,
                    specModels = currentSpecModels
                )
                if (snap != _liveMetrics.value) _liveMetrics.value = snap
                snap
            }
            else -> {
                if (s.status == StudyStatus.IDLE) lastSnapshotStatus = StudyStatus.IDLE
                _liveMetrics.value
            }
        }

        // 产品自动采样与自动训练：无需用户在实验室手动标注或点击训练
        runCatching { autoCollectAndTrain(now, snapshot, s) }.onFailure { logError("autoModel", it) }

        if (s.status == StudyStatus.RUNNING && s.sessionId != null && snapshot != null) {
            // 仅持久化规范模型真实可用的估算结果（行为分是辅助指标，不写入 focusScore 冒充专注度）
            val hasRealResult = snapshot.focus.availability == Availability.AVAILABLE ||
                snapshot.stress.availability == Availability.AVAILABLE ||
                snapshot.rmssd != null
            if (hasRealResult && now - lastMetricPersistAt >= METRIC_PERSIST_MS) {
                lastMetricPersistAt = now
                runCatching {
                    container.healthRepository.insertMetric(
                        MetricSampleEntity(
                            timestamp = now,
                            sessionId = s.sessionId,
                            stressScore = snapshot.stress.score?.toFloat(),
                            stressConfidence = snapshot.stress.confidence,
                            focusScore = snapshot.focus.score?.toFloat(),
                            focusConfidence = snapshot.focus.confidence,
                            hrvRmssd = snapshot.rmssd,
                            reason = snapshot.focus.reason
                        )
                    )
                }.onFailure { logError("insertMetric", it) }
            }
            runCatching { detectEvents(now, s, snapshot, elapsed) }.onFailure { logError("detectEvents", it) }
            // 断点持久化降频到 15s（暂停/继续/结束仍即时落库），避免每 2s 读+写一次数据库
            if (lastCheckpointAt == 0L || now < lastCheckpointAt ||
                now - lastCheckpointAt >= CHECKPOINT_INTERVAL_MS
            ) {
                lastCheckpointAt = now
                runCatching { persistCheckpoint(now) }.onFailure { logError("persistCheckpoint", it) }
            }
        }
        refreshStudyUi(now, snapshot)
        if (now - lastWidgetStudyAt >= 10_000L) {
            runCatching { updateWidgetNow() }.onFailure { logError("updateWidget", it) }
        }
    }

    /** 自适应 tick 间隔：学习进行中 2s，空闲 / 暂停 / 已连接待机按需降频 */
    private fun nextTickDelayMs(): Long {
        val now = System.currentTimeMillis()
        if (_state.value.status == StudyStatus.RUNNING || restingCollector != null) return TICK_MS
        if (finishedAt > 0L) {
            val remaining = finishedAt + FINISHED_DISPLAY_MS - now
            if (remaining > 0L) return remaining.coerceIn(200L, TICK_MS)
        }
        val bleState = container.bleManager.connectionStatus.value.state
        val bleActive = bleState == BleConnectionState.CONNECTED ||
            bleState == BleConnectionState.CONNECTING ||
            bleState == BleConnectionState.RECONNECTING
        return if (bleActive) IDLE_BLE_TICK_MS else IDLE_TICK_MS
    }

    /**
     * 产品自动标注与自动训练（在专注进行中后台完成，用户无需任何手动操作）：
     *  - 专注标签：由行为信号/时长/分心控制生成的专注力（0–100）；
     *  - 压力标签：由相对生理唤醒指数（个人基线对比）自动生成二分类（≥55 为有压力，≤45 为放松）；
     *  - 每累计 5 条新样本自动重训并持久化，训练完成后经 DataStore 流即时生效。
     * 自动标签仅用于产品内自校准，不作为医学或心理诊断依据。
     */
    private suspend fun autoCollectAndTrain(now: Long, snapshot: AlgorithmSnapshot?, s: StudySessionState) {
        if (s.status != StudyStatus.RUNNING || snapshot == null) return
        if (now - lastAutoSampleAt < AUTO_SAMPLE_INTERVAL_MS) return
        val features = SpecFeatureExtractor.extract(snapshot, currentProfile) ?: return
        val act = snapshot.activation
        val actIndex = if (act.availability == Availability.AVAILABLE) {
            (act.smoothedIndex ?: act.index)?.takeIf { it.isFinite() }
        } else null
        // 自动压力标签：以本次会话近期唤醒指数中位数为参照，高于中位数记 1（有压力），低于记 0（放松）；
        // 前几条样本用绝对阈值 51/49 起步，避免只出现单一类别导致模型无法训练。
        val stressLabel = actIndex?.let { idx ->
            val history = autoActivationHistory
            if (history.size >= 3) {
                val sorted = history.sorted()
                val median = sorted[sorted.size / 2]
                when {
                    idx >= median + 0.75f -> 1
                    idx <= median - 0.75f -> 0
                    else -> null
                }
            } else {
                when {
                    idx >= 51f -> 1
                    idx <= 49f -> 0
                    else -> null
                }
            }
        }
        if (actIndex != null) {
            autoActivationHistory.addLast(actIndex)
            while (autoActivationHistory.size > 60) autoActivationHistory.removeFirst()
        }
        val focusLabel = snapshot.behaviorFocus
            ?.takeIf { it.availability == Availability.AVAILABLE }
            ?.scoreFine
        if (stressLabel == null && focusLabel == null) return
        lastAutoSampleAt = now
        runCatching {
            container.specModelRepository.addSample(
                LabeledSample(
                    timestamp = now,
                    features = features.toList(),
                    stressLabel = stressLabel,
                    focusLabel = focusLabel,
                    participantId = "auto"
                )
            )
            autoSamplesSinceTrain++
            if (autoSamplesSinceTrain >= AUTO_TRAIN_EVERY_SAMPLES) {
                autoSamplesSinceTrain = 0
                container.specModelRepository.trainAndSave()
            }
        }.onFailure { logError("autoSample", it) }
    }

    /** 学习期间的行为信号采样：只读取前台应用包名与分心名单，不读取任何内容 */
    private suspend fun pollBehavior(now: Long, elapsed: Long) {
        ensureTodayFocusBase(now)
        val goalProgress = currentGoalProgress(now, elapsed)
        val hasAccess = runCatching { container.usageRepository.hasUsageAccess() }.getOrDefault(false)
        if (!hasAccess) {
            // 未授权：不读取任何使用数据，仅提供会话内可用的有效专注时长与目标进度
            behaviorTracker.reset()
            resetBehaviorWindow()
            distractionAlerted = false
            behaviorSignals = BehaviorSignals(
                distractionRatio = null,
                switchCount = null,
                currentAppIsDistraction = null,
                distractionCount = null,
                distractionMs = null,
                trackedUsageMs = null,
                effectiveFocusMs = elapsed,
                goalProgress = goalProgress,
                usageAccessGranted = false
            )
            lastBehaviorSampleAt = now
            return
        }
        val settings = runCatching { container.usagePreferences.flow.first() }.getOrNull()
        if (settings == null) {
            resetBehaviorWindow()
            behaviorSignals = BehaviorSignals(
                effectiveFocusMs = elapsed,
                goalProgress = goalProgress,
                usageAccessGranted = true
            )
            lastBehaviorSampleAt = now
            return
        }
        val foreground = sampleForeground(now)
        val pkg = foreground.packageName
        val label = when {
            pkg != null -> runCatching { container.usageRepository.labelOf(pkg) }.getOrNull() ?: "未知应用"
            foreground.isSelf -> "自习专注度"
            else -> "未知应用"
        }
        val isDistraction = pkg != null && settings.isDistraction(pkg, label)
        val outcome = behaviorTracker.onSample(
            now = now,
            pkg = pkg,
            isDistraction = isDistraction,
            known = foreground.known
        )
        val sessionId = _state.value.sessionId

        if (outcome.distractionEntryAdded) {
            logEvent(
                sessionId, "APP_SWITCH", "切换至分心应用",
                "当前应用：$label（在分心名单中）", "sensor", now
            )
        }
        if (outcome.distractionEnded) {
            distractionAlerted = false
            logEvent(sessionId, "APP_RETURN", "返回自习 / 其他应用", "当前应用：$label", "sensor", now)
        }
        if (isDistraction) {
            if (outcome.distractionStarted) distractionAlerted = false
            val alertSec = container.alertEngine.currentSettings().distractionSec
            val since = behaviorTracker.distractionSince
            if (!distractionAlerted && since > 0L && now - since >= alertSec * 1000L) {
                distractionAlerted = true
                val triggered = container.alertEngine.trigger(
                    AlertKind.DISTRACTION,
                    "持续使用分心应用",
                    "「$label」已连续使用超过 ${alertSec} 秒，试着回到自习任务。",
                    now = now,
                    currentFocusScore = _liveMetrics.value?.let { live ->
                        live.focus.score ?: live.behaviorFocus?.score
                    }
                )
                if (triggered) {
                    logEvent(sessionId, "ALERT", "已发送分心提醒", "分心应用：$label", "system", now)
                }
            }
        }

        // 估算学习期间分心占比（基于前台应用采样，不是精确计时）：
        // 分子与分母都只统计会话有效时长（不含暂停）
        val activeDistractionMs = if (foreground.known) {
            behaviorTracker.activeDistractionMs(now)
        } else {
            behaviorTracker.distractionAccumulatedMs
        }
        val trackedMs = elapsed.coerceAtLeast(0L)
        // 分心占比取最近 5 分钟滑动窗口（整场累计在长会话中会把新增分心稀释到 1 分以内，表现为专注度卡住不动）
        val ratio = recordBehaviorWindow(now, if (foreground.known) isDistraction else null)
        behaviorSignals = BehaviorSignals(
            distractionRatio = ratio,
            switchCount = behaviorTracker.switchCount,
            currentAppIsDistraction = if (foreground.known) isDistraction else null,
            distractionCount = behaviorTracker.distractionCount,
            distractionMs = activeDistractionMs,
            trackedUsageMs = trackedMs,
            effectiveFocusMs = elapsed,
            goalProgress = goalProgress,
            usageAccessGranted = true,
            toolSwitchCount = behaviorTracker.toolSwitchCount,
            microBreakMs = behaviorTracker.microBreakAccumulatedMs,
            lastDistractionEndedAt = behaviorTracker.lastDistractionEndedAt,
            nowMs = now
        )
        lastBehaviorSampleAt = now
    }

    /**
     * 读取会话期间的前台应用（包含本应用）。
     * 增量消费 UsageEvents（仅包名、时间戳、前后台事件类型），避免旧实现只回看 120 秒导致
     * 长时间停留在同一应用时检测失效、以及切回本应用时仍把上一个应用当作前台的问题。
     */
    private fun sampleForeground(now: Long): ForegroundState {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return ForegroundState(null, false, false)
        val from = if (lastUsageQueryAt > 0L && lastUsageQueryAt <= now) {
            lastUsageQueryAt
        } else {
            (now - FOREGROUND_LOOKBACK_MS).coerceAtLeast(0L)
        }
        val events = ArrayList<ForegroundEvent>()
        try {
            val usageEvents = usm.queryEvents(from, now)
            val event = UsageEvents.Event()
            while (usageEvents.hasNextEvent()) {
                usageEvents.getNextEvent(event)
                val pkg = event.packageName ?: continue
                val type = when (event.eventType) {
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> ForegroundEventType.FOREGROUND
                    UsageEvents.Event.MOVE_TO_BACKGROUND -> ForegroundEventType.BACKGROUND
                    else -> continue
                }
                events.add(ForegroundEvent(event.timeStamp, pkg, type))
            }
        } catch (_: Exception) {
            return ForegroundState(null, false, false)
        }
        lastUsageQueryAt = now
        foregroundTracker.apply(events)
        val current = foregroundTracker.currentPackage
        val isSelf = current == context.packageName
        return ForegroundState(
            packageName = if (current == null || isSelf) null else current,
            isSelf = isSelf,
            known = true
        )
    }

    /** 今日累计专注进度（今日累计专注时长 / 今日目标；未设置目标返回 null） */
    private fun currentGoalProgress(now: Long, elapsed: Long): Float? =
        StudyProgress.goalProgress(currentTodayFocusMs(now, elapsed), currentPrefs.dailyGoalMinutes)

    /** 今日累计专注时长：今日已完成/其他会话 activeDurationMs + 当前会话实时 elapsed（按 startedAt 归属日） */
    private fun currentTodayFocusMs(now: Long, elapsed: Long): Long {
        val today = TimeUtils.epochDay(now)
        val base = if (todayFocusBaseDay == today) todayFocusBaseMs else 0L
        val s = _state.value
        val includeCurrent = s.status != StudyStatus.IDLE &&
            StudyProgress.currentSessionCountsForDay(s.startedAt, TimeUtils.startOfDay(now))
        return StudyProgress.todayFocusMs(base, elapsed, includeCurrent)
    }

    /** 刷新今日其他会话累计（排除当前进行中会话）；跨天时由 ensureTodayFocusBase 触发重算 */
    private suspend fun refreshTodayFocusBase(now: Long) {
        val zone = ZoneId.systemDefault()
        val today = TimeUtils.epochDay(now, zone)
        val start = TimeUtils.startOfDay(now, zone)
        val end = LocalDate.ofEpochDay(today + 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val currentId = _state.value.sessionId
        val base = runCatching {
            container.studyRepository.getAllSessions()
                .filter { it.id != currentId && it.startedAt >= start && it.startedAt < end }
                .sumOf { it.activeDurationMs }
        }.getOrDefault(0L)
        todayFocusBaseMs = base
        todayFocusBaseDay = today
        lastTodayFocusBaseRefreshAt = now
    }

    private suspend fun ensureTodayFocusBase(now: Long, force: Boolean = false) {
        val today = TimeUtils.epochDay(now)
        if (force || todayFocusBaseDay != today || now < lastTodayFocusBaseRefreshAt ||
            now - lastTodayFocusBaseRefreshAt >= TODAY_BASE_REFRESH_MS
        ) {
            refreshTodayFocusBase(now)
        }
    }

    /** 持续异常 / 校准完成 / 数据中断 / 长时间学习 事件与提醒 */
    private fun detectEvents(now: Long, s: StudySessionState, snapshot: AlgorithmSnapshot, elapsed: Long) {
        val alertSettings = container.alertEngine.currentSettings()
        val timerOnly = s.mode == StudyMode.TIMER_ONLY
        if (!timerOnly) {
            // 校准完成
            if (snapshot.calibrated && !calibrationLogged) {
                calibrationLogged = true
                logEvent(
                    s.sessionId, "CALIBRATION_DONE", "完成初始数据校准",
                    "已采集连续真实心率约 ${AlgoConst.CALIBRATION_MINUTES} 分钟，开始输出状态估算", "sensor", now
                )
            }

            // 数据超时（设备仍连接但长时间没有新读数）
            val dataAge = snapshot.dataAgeMs
            if (snapshot.hrCount > 0 && dataAge != null && dataAge > AlgoConst.STALE_MS && !hrInterruptedLogged) {
                hrInterruptedLogged = true
                hrRecoveredPending = true
                logEvent(
                    s.sessionId, "HR_INTERRUPTED", "心率数据中断",
                    "超过 ${AlgoConst.STALE_MS / 1000} 秒未收到有效心率，已暂停生理分析；计时继续", "sensor", now
                )
                val triggered = container.alertEngine.trigger(
                    AlertKind.HR_TIMEOUT,
                    "心率数据中断",
                    "已超过 ${AlgoConst.STALE_MS / 1000} 秒未收到有效心率数据，请检查设备佩戴与连接。"
                )
                if (triggered) {
                    logEvent(s.sessionId, "ALERT", "已发送数据中断提醒", "心率数据长时间未更新", "system", now)
                }
            }

            // 压力持续偏高：连续 3 个 tick 超过阈值才提醒
            val stressScore = snapshot.stress.score
            val threshold = alertSettings.stressThreshold
            val high = stressScore != null && stressScore >= threshold
            if (sustainedStress.update(high) && high) {
                sustainedStress.reset()
                val triggered = container.alertEngine.trigger(
                    AlertKind.STRESS,
                    "压力估算持续偏高",
                    "最近一段时间压力估算持续高于 $threshold，可以适当休息、调整呼吸或暂停一下。"
                )
                if (triggered) {
                    logEvent(s.sessionId, "ALERT", "已发送状态提醒", "压力估算持续偏高（$stressScore）", "inferred", now)
                }
            }
        } else {
            // 仅计时模式没有心率 / 压力数据，不触发心率与压力相关事件
            sustainedStress.reset()
        }

        // 长时间学习（两种模式都适用）
        val longStudyMin = alertSettings.longStudyMin
        if (elapsed >= longStudyMin * 60_000L && now - lastLongStudyAlertAt >= 20 * 60_000L) {
            lastLongStudyAlertAt = now
            val triggered = container.alertEngine.trigger(
                AlertKind.LONG_STUDY,
                "自习已持续较长时间",
                "已连续自习约 $longStudyMin 分钟，建议起身活动、休息片刻再继续。"
            )
            if (triggered) {
                logEvent(s.sessionId, "ALERT", "已发送休息提醒", "连续自习约 $longStudyMin 分钟", "system", now)
            }
        }

        // 未专注提醒：专注度估算持续低于阈值达到设定时长后，发通知 + 震动（手环开启通知同步时也会震动）
        // 行为专注度在仅计时模式同样可用，因此两种模式都按真实可用的专注度判断
        // 规范模型专注可用时用模型分；未加载模型时回退到辅助学习行为分，保证提醒仍基于真实行为数据
        val focus = if (snapshot.focus.availability == Availability.AVAILABLE) {
            snapshot.focus
        } else {
            snapshot.behaviorFocus ?: snapshot.focus
        }
        val focusScore = focus.score
        val lowFocus = focus.availability == Availability.AVAILABLE &&
            focusScore != null && focusScore <= alertSettings.lowFocusThreshold
        if (lowFocus) {
            if (lowFocusSince == 0L) lowFocusSince = now
            if (!lowFocusAlerted && now - lowFocusSince >= alertSettings.lowFocusSec * 1000L) {
                lowFocusAlerted = true
                val triggered = container.alertEngine.trigger(
                    AlertKind.LOW_FOCUS,
                    "专注度持续偏低",
                    "最近 ${alertSettings.lowFocusSec} 秒专注度估算持续偏低（当前 $focusScore，阈值 ${alertSettings.lowFocusThreshold}）。试着放下手机、做几次深呼吸，或短暂休息一下。"
                )
                if (triggered) {
                    logEvent(
                        s.sessionId, "ALERT", "已发送未专注提醒",
                        "专注度持续偏低（当前 $focusScore，阈值 ${alertSettings.lowFocusThreshold}）",
                        "inferred", now
                    )
                }
            }
        } else {
            lowFocusSince = 0L
            if (focus.availability == Availability.AVAILABLE) lowFocusAlerted = false
        }
    }

    /** 统一状态机计算：把会话、BLE、数据新鲜度、校准进度合成一个状态 */
    private fun refreshStudyUi(now: Long, snapshot: AlgorithmSnapshot?) {
        val s = _state.value
        val ble = container.bleManager.connectionStatus.value
        val last = container.bleManager.lastReading.value
        val readingFresh = last != null && now - last.timestamp <= HR_FRESH_MS
        val deviceName = ble.device?.displayName
        val base = StudyUiState(
            lastHrAt = last?.timestamp,
            lastHrBpm = if (readingFresh) last?.bpm else null,
            deviceName = deviceName,
            batteryLevel = ble.batteryLevel,
            updatedAt = now,
            mode = s.mode
        )

        val ui: StudyUiState = when {
            s.status != StudyStatus.IDLE && s.mode == StudyMode.TIMER_ONLY -> {
                if (s.status == StudyStatus.PAUSED) {
                    base.copy(
                        state = StudyState.PAUSED,
                        label = "已暂停计时",
                        detail = "普通专注计时已暂停，点击继续恢复；连接设备后可开启生理监测",
                        sessionActive = true,
                        monitoringPhysiology = false
                    )
                } else {
                    base.copy(
                        state = StudyState.DISCONNECTED,
                        label = "普通专注计时模式",
                        detail = "记录时长与行为专注度；连接心率设备后会自动开启生理监测",
                        sessionActive = true,
                        monitoringPhysiology = false
                    )
                }
            }
            finishedAt > 0 && now - finishedAt < FINISHED_DISPLAY_MS && s.status == StudyStatus.IDLE -> {
                base.copy(
                    state = StudyState.FINISHED,
                    label = "自习已结束",
                    detail = "已生成本次自习报告",
                    sessionActive = false,
                    monitoringPhysiology = false
                )
            }
            s.status == StudyStatus.IDLE -> when (ble.state) {
                BleConnectionState.CONNECTED -> base.copy(
                    state = StudyState.CONNECTED_NO_DATA,
                    label = "设备已连接",
                    detail = "开始自习后采集真实心率；校准约 3 分钟后输出状态估算",
                    monitoringPhysiology = false,
                    signalQuality = snapshot?.signalQuality ?: 0f,
                    calibrationProgress = snapshot?.calibrationProgress ?: 0f
                )
                BleConnectionState.CONNECTING, BleConnectionState.RECONNECTING -> base.copy(
                    state = StudyState.CONNECTING,
                    label = "正在连接设备",
                    detail = ble.message ?: "正在连接 ${deviceName ?: "心率设备"}…"
                )
                BleConnectionState.FAILED -> base.copy(
                    state = StudyState.ERROR,
                    label = "设备连接失败",
                    detail = ble.message ?: "请检查蓝牙权限与设备状态"
                )
                else -> base.copy(
                    state = StudyState.DISCONNECTED,
                    label = "未连接设备",
                    detail = "连接标准 BLE 心率设备后可进行生理监测；也可以直接使用普通专注计时（首页左右滑动卡片切换）"
                )
            }
            s.status == StudyStatus.PAUSED -> base.copy(
                state = StudyState.PAUSED,
                label = "已暂停自习",
                detail = "计时与生理分析已暂停，点击继续恢复",
                sessionActive = true,
                monitoringPhysiology = false,
                hrFresh = readingFresh
            )
            else -> { // RUNNING
                when (ble.state) {
                    BleConnectionState.CONNECTED -> {
                        val dataAge = snapshot?.dataAgeMs
                        val hasWindowData = snapshot != null && snapshot.hrCount > 0
                        when {
                            !hasWindowData || (!readingFresh && (dataAge == null || dataAge > AlgoConst.STALE_MS)) -> {
                                if (hrInterruptedLogged) {
                                    base.copy(
                                        state = StudyState.DATA_INTERRUPTED,
                                        label = "数据中断",
                                        detail = "心率数据超过 ${AlgoConst.STALE_MS / 1000} 秒未更新；计时继续",
                                        sessionActive = true,
                                        monitoringPhysiology = false,
                                        hrFresh = readingFresh
                                    )
                                } else {
                                    base.copy(
                                        state = StudyState.CONNECTED_NO_DATA,
                                        label = "等待心率数据",
                                        detail = "设备已连接，正在等待有效心率读数",
                                        sessionActive = true,
                                        monitoringPhysiology = false,
                                        hrFresh = readingFresh
                                    )
                                }
                            }
                            snapshot.calibrated -> base.copy(
                                state = StudyState.MONITORING,
                                label = "监测中",
                                detail = "基于真实心率与个人基线估算（非医疗诊断）",
                                sessionActive = true,
                                monitoringPhysiology = true,
                                calibrationProgress = 1f,
                                signalQuality = snapshot.signalQuality,
                                hrFresh = readingFresh
                            )
                            else -> base.copy(
                                state = StudyState.CALIBRATING,
                                label = "初始校准中",
                                detail = "正在采集连续真实心率建立本次参考窗口（约 3 分钟）",
                                sessionActive = true,
                                monitoringPhysiology = true,
                                calibrationProgress = snapshot.calibrationProgress,
                                signalQuality = snapshot.signalQuality,
                                hrFresh = readingFresh
                            )
                        }
                    }
                    BleConnectionState.CONNECTING, BleConnectionState.RECONNECTING -> {
                        val interrupted = hrInterruptedLogged || disconnectLogged
                        base.copy(
                            state = if (interrupted) StudyState.DATA_INTERRUPTED else StudyState.CONNECTING,
                            label = if (interrupted) "数据中断 · 正在重连" else "正在连接设备",
                            detail = ble.message ?: "正在连接 ${deviceName ?: "心率设备"}…；计时继续",
                            sessionActive = true,
                            monitoringPhysiology = false,
                            hrFresh = false
                        )
                    }
                    BleConnectionState.FAILED -> base.copy(
                        state = StudyState.ERROR,
                        label = "设备连接失败",
                        detail = (ble.message ?: "连接失败") + "；计时继续，未进行生理监测",
                        sessionActive = true,
                        monitoringPhysiology = false,
                        hrFresh = false
                    )
                    else -> base.copy(
                        state = StudyState.DISCONNECTED,
                        label = "普通专注计时模式",
                        detail = "未连接心率设备，未进行生理监测；计时正常进行",
                        sessionActive = true,
                        monitoringPhysiology = false,
                        hrFresh = false
                    )
                }
            }
        }
        val prev = _studyUi.value
        val normalized = if (ui.updatedAt == now && prev.copy(updatedAt = now) == ui) {
            prev
        } else {
            ui
        }
        if (normalized != prev) {
            _studyUi.value = normalized
        }
    }

    private suspend fun updateWidgetNow() {
        val now = System.currentTimeMillis()
        lastWidgetStudyAt = now
        val s = _state.value
        val elapsed = s.elapsedMs(now)
        ensureTodayFocusBase(now)
        val todayMs = currentTodayFocusMs(now, elapsed)
        val snapshot = _liveMetrics.value
        runCatching {
            var changed = false
            val todaySec = todayMs / 1000
            if (lastWidgetTodaySec != todaySec) {
                container.widgetStateStore.updateTodayStudy(todaySec)
                lastWidgetTodaySec = todaySec
                changed = true
            }
            val studying = s.status != StudyStatus.IDLE
            val paused = s.status == StudyStatus.PAUSED
            val flags = (if (studying) 1 else 0) or (if (paused) 2 else 0)
            if (lastWidgetStudyFlags != flags) {
                container.widgetStateStore.updateStudyState(isStudying = studying, isPaused = paused)
                lastWidgetStudyFlags = flags
                changed = true
            }
            val widgetFocus = snapshot?.focus?.takeIf { it.score != null } ?: snapshot?.behaviorFocus
            val focusKey = WidgetFocusSnapshot(widgetFocus?.score, widgetFocus?.confidence ?: 0f)
            if (lastWidgetFocus != focusKey) {
                container.widgetStateStore.updateFocus(focusKey.score, focusKey.confidence)
                lastWidgetFocus = focusKey
                changed = true
            }
            // 值未变化时不重复写 DataStore、不无意义刷新小组件
            if (changed) container.widgetUpdater.requestUpdate()
        }.onFailure { logError("updateWidget", it) }
    }

    private suspend fun refreshWidgetFromDb() {
        val todayMs = runCatching { container.analyticsRepository.todayStudyMs() }.getOrDefault(0L)
        val todaySec = todayMs / 1000
        runCatching {
            container.widgetStateStore.updateTodayStudy(todaySec)
            lastWidgetTodaySec = todaySec
            container.widgetUpdater.requestUpdate()
        }
    }

    /** 同步最近的重要日期到桌面小组件 */
    suspend fun syncNextDateWidget() {
        withContext(workDispatcher) {
            val dates = runCatching { container.timerRepository.getDates() }.getOrDefault(emptyList())
            val today = TimeUtils.epochDay(System.currentTimeMillis())
            val next = dates.filter { it.targetEpochDay >= today }.minByOrNull { it.targetEpochDay }
            runCatching {
                container.widgetStateStore.updateNextDate(next?.title, next?.targetEpochDay)
                container.widgetUpdater.requestUpdate()
            }
        }
    }

    /** 统一异常日志：不静默吞异常，便于定位卡顿/崩溃根因 */
    private fun logError(tag: String, t: Throwable) {
        android.util.Log.e("StudySessionManager", "[$tag] ${t.javaClass.simpleName}: ${t.message}", t)
    }

    private fun logEvent(
        sessionId: Long?,
        type: String,
        title: String,
        detail: String? = null,
        source: String = "system",
        timestamp: Long = System.currentTimeMillis()
    ) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                container.database.studyEventDao().insert(
                    StudyEventEntity(
                        sessionId = sessionId,
                        timestamp = timestamp,
                        type = type,
                        title = title,
                        detail = detail,
                        source = source
                    )
                )
            }
        }
    }

    private fun syncMonitorService() {
        val bleState = container.bleManager.connectionStatus.value.state
        val bleActive = bleState == BleConnectionState.CONNECTED ||
            bleState == BleConnectionState.CONNECTING ||
            bleState == BleConnectionState.RECONNECTING
        val studying = _state.value.status != StudyStatus.IDLE
        // 没有蓝牙连接权限时不能启动前台服务（否则系统会因未满足前置条件抛异常），
        // 此时仅依靠应用内时间戳计时与 DB checkpoint。
        val canStartForeground = com.focusflow.app.bluetooth.BlePermissions.hasConnectPermission(context)
        if ((bleActive || studying) && canStartForeground) {
            StudyMonitorService.start(context)
        } else {
            StudyMonitorService.stop(context)
        }
    }

    companion object {
        private const val TICK_MS = 2_000L
        /** 已连接但空闲/暂停时的降频 tick 间隔 */
        private const val IDLE_BLE_TICK_MS = 5_000L
        /** 未连接且空闲时的降频 tick 间隔 */
        private const val IDLE_TICK_MS = 15_000L
        /** 学习中断点持久化最小间隔（暂停/继续/结束仍即时落库） */
        private const val CHECKPOINT_INTERVAL_MS = 15_000L
        /** 今日其他会话累计专注时长的最小重算间隔（跨天或结束时立即重算） */
        private const val TODAY_BASE_REFRESH_MS = 60_000L
        private const val METRIC_PERSIST_MS = 5_000L
        private const val USAGE_POLL_MS = 5_000L
        private const val BEHAVIOR_WINDOW_MS = 300_000L
        /** 自动采样间隔：专注进行中每 20 秒最多采集一条规范特征样本 */
        private const val AUTO_SAMPLE_INTERVAL_MS = 20_000L
        /** 每累计 5 条新样本自动重训一次模型 */
        private const val AUTO_TRAIN_EVERY_SAMPLES = 5
        /** 首次前台应用查询的回看窗口（之后增量消费 UsageEvents） */
        private const val FOREGROUND_LOOKBACK_MS = 10 * 60_000L
        /** 最近一次心率读数在 10 秒内视为新鲜（用于 UI 显示） */
        const val HR_FRESH_MS = 10_000L
        /** 学习结束后 FINISHED 状态短暂展示时长 */
        private const val FINISHED_DISPLAY_MS = 4_000L
        /** 静息基线采集墙钟安全上限（超过仍未凑满 5 分钟有效数据则取消） */
        private const val RESTING_CAPTURE_TIMEOUT_MS = 10 * 60_000L
    }
}

/** 算法引擎校准窗口换算成分钟，用于事件文案 */
private object AlgoConst {
    const val STALE_MS = com.focusflow.app.algorithms.AlgorithmEngine.STALE_MS
    const val CALIBRATION_MINUTES =
        com.focusflow.app.algorithms.AlgorithmEngine.CALIBRATION_MS / 60_000
}
