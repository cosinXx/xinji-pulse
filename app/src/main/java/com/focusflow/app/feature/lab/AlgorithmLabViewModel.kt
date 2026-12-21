package com.focusflow.app.feature.lab

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusflow.app.AppContainer
import com.focusflow.app.algorithms.AlgorithmEngine
import com.focusflow.app.algorithms.AlgorithmSnapshot
import com.focusflow.app.algorithms.Availability
import com.focusflow.app.algorithms.BaselineProfile
import com.focusflow.app.algorithms.BehaviorSignals
import com.focusflow.app.algorithms.FocusState
import com.focusflow.app.algorithms.HrReading
import com.focusflow.app.algorithms.LabeledModels
import com.focusflow.app.algorithms.LabeledSample
import com.focusflow.app.algorithms.PersonalBaseline
import com.focusflow.app.algorithms.RestingBaselineCodec
import com.focusflow.app.algorithms.SignalQualityResult
import com.focusflow.app.algorithms.SpecModels
import com.focusflow.app.algorithms.UserProfile
import com.focusflow.app.data.db.HeartRateSampleEntity
import com.focusflow.app.timer.StudyUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sin

/**
 * 算法实验室 ViewModel：
 *  - 查看真实原始数据、数据质量、HRV、基线、各算法模块输出；
 *  - 回放最近一次专注的真实心率采样，用不同窗口离线重算并对比；
 *  - 运行合成测试序列（仅用于验证算法链路，界面明确标注非真实数据）。
 */
class AlgorithmLabViewModel(private val container: AppContainer) : ViewModel() {

    data class VariantResult(
        val windowMs: Long,
        val calibrated: Boolean,
        val calibrationProgress: Float,
        val focusScore: Int?,
        val focusConfidence: Float,
        val focusAvailability: Availability,
        val focusReason: String,
        val stressScore: Int?,
        val stressConfidence: Float,
        val stressAvailability: Availability,
        val stressReason: String,
        val rmssd: Float?,
        val dataQuality: Float,
        val hrCount: Int,
        val fatigueScore: Int?,
        val fatigueLevel: String,
        val fatigueConfidence: Float,
        val fatigueTrend: String,
        val fatigueAvailability: Availability,
        val fatigueReason: String,
        val timeOnTaskScore: Float?,
        val hrvDeclineScore: Float?,
        val hrDriftScore: Float?,
        /** 辅助「学习行为分」（auxiliary=true，不等同于规范专注度） */
        val behaviorFocusScore: Int?,
        val behaviorFocusFine: Float?,
        val behaviorFocusAvailability: Availability,
        val behaviorFocusConfidence: Float,
        val behaviorFocusTrend: String,
        val behaviorFocusReason: String,
        val signalQualityDetail: SignalQualityResult?,
        /** v6 规范层：相对生理唤醒指数（不是压力，也不是专注度） */
        val activationIndex: Float?,
        val activationSmoothed: Float?,
        val activationAvailability: Availability,
        val activationReason: String,
        /** v6 规范层：质量门控后的 HR / RMSSD / SDNN / pNN50 / SD1 / SD2 与频域 */
        val specHr: Float?,
        val specRmssd: Float?,
        val specSdnn: Float?,
        val specPnn50: Float?,
        val specSd1: Float?,
        val specSd2: Float?,
        val lfPower: Float?,
        val hfPower: Float?,
        val lfHfRatio: Float?,
        val specShortValid: Boolean,
        val specShortReason: String
    )

    data class ReplayResult(
        val title: String,
        val sessionId: Long?,
        val sampleCount: Int,
        val durationMs: Long,
        val message: String,
        val variants: List<VariantResult> = emptyList()
    )

    data class UiState(
        val live: AlgorithmSnapshot? = null,
        val baseline: BaselineProfile? = null,
        val ui: StudyUiState = StudyUiState(),
        val recentHr: List<HeartRateSampleEntity> = emptyList(),
        val lastReading: HrReading? = null,
        val replay: ReplayResult? = null,
        val synthetic: ReplayResult? = null,
        val replaying: Boolean = false,
        val usageAccess: Boolean = false,
        val behavior: BehaviorSignals? = null,
        val userProfile: UserProfile = UserProfile.EMPTY,
        /** 规范模型与标注状态 */
        val stressModelLoaded: Boolean = false,
        val focusModelLoaded: Boolean = false,
        val labeledSampleCount: Int = 0,
        val stressLabeledCount: Int = 0,
        val stressPosCount: Int = 0,
        val stressNegCount: Int = 0,
        val focusLabeledCount: Int = 0,
        val training: Boolean = false,
        val trainMessage: String = "",
        /** 规范静息基线（≥3 次 5 分钟静息会话）是否已就绪（响应式） */
        val restingBaselineReady: Boolean = false
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** 算法实验室独立实时引擎：不依赖自习会话，连接手环即可在实验室内采集规范特征并记录标注 */
    private val labEngine = AlgorithmEngine()
    private var labFirstReadingAt = 0L
    private var labLastReadingAt = 0L
    private var studyLive: AlgorithmSnapshot? = null
    @Volatile
    private var currentSpecModels: SpecModels? = null
    @Volatile
    private var currentPersonalBaseline: PersonalBaseline? = null
    private var lastLabelAt = 0L

    init {
        viewModelScope.launch {
            container.studySessionManager.liveMetrics.collect { live ->
                studyLive = live
                _state.update { it.copy(live = live ?: _state.value.live) }
            }
        }
        // 实验室实时采样：订阅 BLE 真实读数喂给独立引擎，用于展示特征与记录标注（后台线程，避免主线程卡顿）
        viewModelScope.launch(Dispatchers.Default) {
            container.bleManager.readings.collect { reading ->
                labEngine.onReading(reading)
                if (labFirstReadingAt == 0L) labFirstReadingAt = reading.timestamp
                labLastReadingAt = reading.timestamp
            }
        }
        viewModelScope.launch(Dispatchers.Default) {
            while (true) {
                try {
                    val now = System.currentTimeMillis()
                    val baseline = container.studySessionManager.baseline.value
                    val models = currentSpecModels
                    val elapsed = if (labFirstReadingAt > 0L) (now - labFirstReadingAt).coerceAtLeast(0L) else 0L
                    val snap = labEngine.snapshot(
                        now = now,
                        state = FocusState.STUDYING,
                        elapsedStudyMs = elapsed,
                        baseline = baseline,
                        behavior = null,
                        userProfile = _state.value.userProfile,
                        personalBaseline = currentPersonalBaseline,
                        specModels = models
                    )
                    if (studyLive == null) {
                        _state.update { it.copy(live = snap) }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // 单次快照失败不终止循环，下个周期重试
                }
                delay(2_000)
            }
        }
        viewModelScope.launch {
            container.studySessionManager.baseline.collect { baseline ->
                _state.update { it.copy(baseline = baseline) }
            }
        }
        viewModelScope.launch {
            container.studySessionManager.studyUi.collect { ui ->
                _state.update { it.copy(ui = ui) }
            }
        }
        viewModelScope.launch {
            container.bleManager.lastReading.collect { reading ->
                _state.update { it.copy(lastReading = reading) }
            }
        }
        // 模型与样本直接来自仓库内存缓存（自动训练/清除后即时响应，无需每次解码 DataStore 字符串）
        viewModelScope.launch {
            container.specModelRepository.state.collect { snap ->
                currentSpecModels = snap.models
                val samples = snap.samples
                _state.update {
                    it.copy(
                        stressModelLoaded = snap.models?.stress != null,
                        focusModelLoaded = snap.models?.focus != null,
                        labeledSampleCount = samples.size,
                        stressLabeledCount = samples.count { s -> s.stressLabel != null },
                        stressPosCount = samples.count { s -> s.stressLabel == 1 },
                        stressNegCount = samples.count { s -> s.stressLabel == 0 },
                        focusLabeledCount = samples.count { s -> s.focusLabel != null }
                    )
                }
            }
        }
        // 仅用户画像/规范静息基线变化时更新，避免其他偏好变化触发重复解码
        viewModelScope.launch {
            container.preferences.flow
                .map { Triple(it.userAge, it.userGender, it.restingBaselineSessions) }
                .distinctUntilChanged()
                .collect { (age, gender, restingRaw) ->
                    val personal = runCatching {
                        PersonalBaseline.fromRestingSessions(RestingBaselineCodec.decode(restingRaw))
                    }.getOrNull()
                    currentPersonalBaseline = personal
                    _state.update {
                        it.copy(
                            userProfile = UserProfile(age = age, gender = gender),
                            restingBaselineReady = personal != null
                        )
                    }
                }
        }
        // 原始心率采样按「有新读数」才查询数据库，权限状态低频刷新，避免固定轮询查库
        viewModelScope.launch {
            var lastHrTs = Long.MIN_VALUE
            var tick = 0
            while (true) {
                runCatching {
                    val readingTs = container.bleManager.lastReading.value?.timestamp ?: 0L
                    if (readingTs != lastHrTs) {
                        lastHrTs = readingTs
                        val recent = withContext(Dispatchers.IO) { container.healthRepository.recentHr(40) }
                        _state.update { it.copy(recentHr = recent) }
                    }
                    if (tick % 5 == 0) {
                        val access = withContext(Dispatchers.IO) { container.usageRepository.hasUsageAccess() }
                        if (_state.value.usageAccess != access) {
                            _state.update { it.copy(usageAccess = access) }
                        }
                    }
                }
                tick++
                delay(2_000)
            }
        }
    }

    /** 回放最近一次完成专注的真实心率采样，用 60/120/180 秒窗口离线重算并对比 */
    fun replayLastSession() {
        viewModelScope.launch(Dispatchers.Default) {
            _state.update { it.copy(replaying = true) }
            runCatching {
                val session = container.studyRepository.getCompletedSessions().firstOrNull()
                if (session == null) {
                    _state.update {
                        it.copy(
                            replaying = false,
                            replay = ReplayResult(
                                title = "历史回放",
                                sessionId = null,
                                sampleCount = 0,
                                durationMs = 0,
                                message = "还没有完成的专注记录"
                            )
                        )
                    }
                    return@launch
                }
                val samples = container.healthRepository.hrBySession(session.id)
                if (samples.isEmpty()) {
                    _state.update {
                        it.copy(
                            replaying = false,
                            replay = ReplayResult(
                                title = "历史回放",
                                sessionId = session.id,
                                sampleCount = 0,
                                durationMs = 0,
                                message = "该次专注没有真实心率采样（未连接设备或未收到数据），无法回放"
                            )
                        )
                    }
                    return@launch
                }
                val readings = samples.map { s ->
                    HrReading(
                        timestamp = s.timestamp,
                        bpm = s.bpm,
                        rrIntervalsMs = parseRr(s.rrIntervalsMs),
                        contactDetected = s.contactDetected
                    )
                }
                val baseline = _state.value.baseline
                val personalBaseline = runCatching { container.baselineManager.personalBaseline() }.getOrNull()
                val variants = listOf(60_000L, 120_000L, 180_000L).map { window ->
                    runReplay(readings, window, baseline, session.activeDurationMs, personalBaseline)
                }
                _state.update {
                    it.copy(
                        replaying = false,
                        replay = ReplayResult(
                            title = "最近一次专注回放（真实数据）",
                            sessionId = session.id,
                            sampleCount = readings.size,
                            durationMs = (readings.last().timestamp - readings.first().timestamp).coerceAtLeast(0),
                            message = "使用离线 AlgorithmEngine 重新计算，不同窗口结果对比如下",
                            variants = variants
                        )
                    )
                }
            }.onFailure {
                _state.update { it.copy(replaying = false) }
            }
        }
    }

    /** 合成测试序列：验证校准门槛、HRV 计算与输出链路（明确标注非真实数据） */
    fun runSyntheticTest() {
        viewModelScope.launch(Dispatchers.Default) {
            _state.update { it.copy(replaying = true) }
            runCatching {
                val now = System.currentTimeMillis()
                val readings = ArrayList<HrReading>()
                // 260 秒合成序列：心率围绕 72 BPM 小幅波动，RR ≈ 833ms 带轻微呼吸性变异
                for (i in 0 until 260) {
                    val t = now - (259 - i) * 1000L
                    val bpm = (72 + (2.2 * sin(i / 7.0)).toInt()).coerceIn(60, 90)
                    val baseRr = 60_000f / bpm
                    val rr = listOf(
                        baseRr + (18f * sin(i / 3.0)).toFloat(),
                        baseRr - (14f * sin(i / 3.0)).toFloat()
                    )
                    readings.add(HrReading(t, bpm, rr, true))
                }
                val syntheticBaseline = BaselineProfile(
                    restingHr = 64f,
                    hrvRmssd = 46f,
                    sampleCount = 200,
                    updatedAt = now
                )
                val variants = listOf(60_000L, 120_000L).map { window ->
                    runReplay(readings, window, syntheticBaseline, 260_000L)
                }
                _state.update {
                    it.copy(
                        replaying = false,
                        synthetic = ReplayResult(
                            title = "合成测试序列（非真实数据）",
                            sessionId = null,
                            sampleCount = readings.size,
                            durationMs = 259_000L,
                            message = "仅用于验证校准门槛、HRV 与输出链路；合成数据不是真实数据，不会写入数据库，也不会显示在首页或报告",
                            variants = variants
                        )
                    )
                }
            }.onFailure {
                _state.update { it.copy(replaying = false) }
            }
        }
    }

    private fun runReplay(
        readings: List<HrReading>,
        windowMs: Long,
        baseline: BaselineProfile?,
        elapsedMs: Long,
        personalBaseline: PersonalBaseline? = null
    ): VariantResult {
        val engine = AlgorithmEngine(windowMs = windowMs)
        for (r in readings) engine.onReading(r)
        val lastTs = readings.last().timestamp
        val snapshot = engine.snapshot(
            now = lastTs,
            state = FocusState.STUDYING,
            elapsedStudyMs = elapsedMs,
            baseline = baseline,
            behavior = null,
            userProfile = _state.value.userProfile,
            personalBaseline = personalBaseline,
            specModels = currentSpecModels
        )
        return VariantResult(
            windowMs = windowMs,
            calibrated = snapshot.calibrated,
            calibrationProgress = snapshot.calibrationProgress,
            focusScore = snapshot.focus.score,
            focusConfidence = snapshot.focus.confidence,
            focusAvailability = snapshot.focus.availability,
            focusReason = snapshot.focus.reason,
            stressScore = snapshot.stress.score,
            stressConfidence = snapshot.stress.confidence,
            stressAvailability = snapshot.stress.availability,
            stressReason = snapshot.stress.reason,
            rmssd = snapshot.rmssd,
            dataQuality = snapshot.signalQuality,
            hrCount = snapshot.hrCount,
            fatigueScore = snapshot.fatigue.score,
            fatigueLevel = snapshot.fatigue.level,
            fatigueConfidence = snapshot.fatigue.confidence,
            fatigueTrend = snapshot.fatigue.trend.name,
            fatigueAvailability = snapshot.fatigue.availability,
            fatigueReason = snapshot.fatigue.reasons.joinToString("；"),
            timeOnTaskScore = snapshot.fatigue.timeOnTaskScore,
            hrvDeclineScore = snapshot.fatigue.hrvDeclineScore,
            hrDriftScore = snapshot.fatigue.hrDriftScore,
            behaviorFocusScore = snapshot.behaviorFocus?.score,
            behaviorFocusFine = snapshot.behaviorFocus?.scoreFine,
            behaviorFocusAvailability = snapshot.behaviorFocus?.availability ?: Availability.UNAVAILABLE,
            behaviorFocusConfidence = snapshot.behaviorFocus?.confidence ?: 0f,
            behaviorFocusTrend = snapshot.behaviorFocus?.trend?.name ?: "STABLE",
            behaviorFocusReason = snapshot.behaviorFocus?.reason ?: "学习行为分未输出",
            signalQualityDetail = snapshot.signalQualityDetail,
            activationIndex = snapshot.activation.index,
            activationSmoothed = snapshot.activation.smoothedIndex,
            activationAvailability = snapshot.activation.availability,
            activationReason = snapshot.activation.reason,
            specHr = snapshot.hrvSpec?.shortWindow?.hrMeanBpm,
            specRmssd = snapshot.hrvSpec?.shortWindow?.rmssdMs,
            specSdnn = snapshot.hrvSpec?.fiveMinute?.sdnnMs ?: snapshot.hrvSpec?.shortWindow?.sdnnMs,
            specPnn50 = snapshot.hrvSpec?.shortWindow?.pnn50Percent,
            specSd1 = snapshot.hrvSpec?.shortWindow?.sd1Ms,
            specSd2 = snapshot.hrvSpec?.shortWindow?.sd2Ms,
            lfPower = snapshot.hrvSpec?.frequency?.lfPowerMs2,
            hfPower = snapshot.hrvSpec?.frequency?.hfPowerMs2,
            lfHfRatio = snapshot.hrvSpec?.frequency?.lfHfRatio,
            specShortValid = snapshot.hrvSpec?.shortWindow?.valid == true,
            specShortReason = snapshot.hrvSpec?.shortWindow?.reason ?: ""
        )
    }

    /**
     * 记录当前规范特征为标注样本（仅当特征齐备时写入；不做插补）。
     * 压力标签 0/1 或专注标签 0..100 至少提供一个。
     */
    fun recordLabeledSample(stressLabel: Int?, focusLabel: Float?) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            if (now - lastLabelAt < LABEL_COOLDOWN_MS) {
                _state.update {
                    it.copy(trainMessage = "请间隔至少 ${LABEL_COOLDOWN_MS / 1000} 秒再记录下一条，确保特征随状态变化")
                }
                return@launch
            }
            val live = _state.value.live
            val profile = _state.value.userProfile
            if (live == null) {
                _state.update {
                    it.copy(trainMessage = "暂无实时心率数据：请先连接手环并保持佩戴，在算法实验室等待 2 分钟以上再记录标注")
                }
                return@launch
            }
            val features = buildSpecFeatures(live, profile)
            if (features == null) {
                _state.update {
                    it.copy(trainMessage = "当前特征不完整：${describeMissingFeatures(live, profile)}")
                }
                return@launch
            }
            if (stressLabel == null && focusLabel == null) {
                _state.update { it.copy(trainMessage = "请至少提供压力或专注标注") }
                return@launch
            }
            runCatching {
                container.specModelRepository.addSample(
                    LabeledSample(
                        timestamp = now,
                        features = features.toList(),
                        stressLabel = stressLabel?.takeIf { it == 0 || it == 1 },
                        focusLabel = focusLabel?.takeIf { it.isFinite() }?.coerceIn(0f, 100f)
                    )
                )
            }.onSuccess {
                lastLabelAt = now
                _state.update { it.copy(trainMessage = "已记录 1 条标注样本（共 ${features.size} 维规范特征）") }
            }.onFailure { err ->
                _state.update { it.copy(trainMessage = "保存标注失败：${err.message}") }
            }
        }
    }

    /** 明确告诉用户记录标注还缺哪一项，避免只显示「特征不完整」 */
    private fun describeMissingFeatures(live: AlgorithmSnapshot, profile: UserProfile): String {
        val missing = ArrayList<String>(4)
        val short = live.hrvSpec?.shortWindow
        if (short == null || !short.valid) {
            missing.add("最近 60 秒有效 RR 不足（${short?.reason ?: "暂无 RR 数据"}）")
        }
        if (live.specModel?.deltaHrBpm == null) missing.add("60 秒前心率对比（需连续 2 分钟数据）")
        val baseline = currentPersonalBaseline
            ?: PersonalBaseline.fromProfile(container.studySessionManager.baseline.value)
        if (baseline == null) missing.add("个人静息基线（完成一次生理监测自习或 3 次 5 分钟静息采集）")
        if (live.activation.zHr == null || live.activation.zHrvDown == null) missing.add("相对生理唤醒 z 分数")
        if (profile.validAge == null) missing.add("年龄（个人资料）")
        if (profile.gender.isBlank()) missing.add("性别（个人资料）")
        return if (missing.isEmpty()) "规范特征缺失" else missing.joinToString("、")
    }

    /** 使用全部真实标注样本训练规范压力/专注模型并持久化 */
    fun trainSpecModels() {
        viewModelScope.launch(Dispatchers.Default) {
            _state.update { it.copy(training = true, trainMessage = "正在训练…") }
            runCatching {
                container.specModelRepository.trainAndSave()
            }.onSuccess { result ->
                _state.update {
                    it.copy(
                        training = false,
                        trainMessage = if (result.models != null) {
                            "训练完成：${result.message}"
                        } else {
                            "未生成模型：${result.message}"
                        }
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(training = false, trainMessage = "训练失败：${err.message}") }
            }
        }
    }

    fun clearSpecModels() {
        viewModelScope.launch {
            runCatching { container.specModelRepository.clearAll() }
                .onSuccess { _state.update { it.copy(trainMessage = "已清除标注样本与模型") } }
                .onFailure { err -> _state.update { it.copy(trainMessage = "清除失败：${err.message}") } }
        }
    }

    /**
     * 按规范特征顺序构建特征向量（不做插补）：
     *  - 5min 长窗有效时使用 12 维（含 SDNN）；
     *  - 仅有 60s 窗口时按规范 §7.1 使用 11 维（不含 SDNN），便于更快开始标注训练。
     */
    private fun buildSpecFeatures(live: AlgorithmSnapshot?, profile: UserProfile): DoubleArray? {
        if (live == null) return null
        val short = live.hrvSpec?.shortWindow ?: return null
        if (!short.valid) return null
        val five = live.hrvSpec?.fiveMinute
        val includeSdnn = five?.valid == true && five.sdnnMs != null
        val act = live.activation
        val deltaHr = live.specModel?.deltaHrBpm
        return LabeledModels.FeatureSchema.build(
            hrMeanBpm = short.hrMeanBpm,
            deltaHrBpm = deltaHr,
            lnRmssd = short.lnRmssd,
            sdnnMs = if (includeSdnn) five!!.sdnnMs else null,
            pnn50Percent = short.pnn50Percent,
            sd1Ms = short.sd1Ms,
            sd2Ms = short.sd2Ms,
            zHr = act.zHr,
            zHrvDown = act.zHrvDown,
            age = profile.validAge,
            gender = profile.gender.takeIf { it.isNotBlank() },
            includeMotion = false,
            includeSdnn = includeSdnn
        )
    }

    companion object {
        private const val LABEL_COOLDOWN_MS = 5_000L
    }

    private fun parseRr(raw: String?): List<Float> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.trim().toFloatOrNull() }
    }
}
