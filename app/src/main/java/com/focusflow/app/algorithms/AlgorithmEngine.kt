package com.focusflow.app.algorithms

import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * 算法引擎（v6.1 严格规范重构）：
 *  - 维护最近 120 秒的真实心率 / RR 滑动窗口、5 分钟 RR 长窗口与窗口内无效读数时间戳队列；
 *  - Bluetooth SIG HRS v1.0 同包多 RR 时间戳倒推重建与跨断层标记（>3.5s 标记 discontinuityBefore）；
 *  - 规范第一层（[HrvSpecCalculator]）：真实 RR 质量门控后计算短窗 60s 时域 HRV，
 *    长窗 5 分钟 SDNN 与频域每 30 秒更新（带缓存，避免每 2 秒 tick 重复做 Welch FFT 造成卡顿）；
 *  - 规范第二层（[RelativeActivation]）：相对生理唤醒指数（基于个人静息基线 z 分数，α=0.20 平滑），
 *    仅表示相对生理唤醒，不等同于压力或专注度；无基线或有效心搏不足时不可用（不补零）；
 *  - 规范第三层（[SpecModels]）：压力分数与专注表现估计只能由真实标注数据训练的已校准模型输出；
 *    未加载模型、质量门控失败或协变量缺失时 score = null（绝不把启发式/行为分冒充模型输出）；
 *  - 辅助指标：[AlgorithmSnapshot.behaviorFocus] 为「学习行为分」（auxiliary=true），
 *    保留 0.1 精度 scoreFine 与时间归一化 EWMA，持续缓慢变化，不出现长时间固定平台；
 *  - 运动门控：仅当设备读数携带 motionIntensity 且超过阈值时暂停推断；设备未提供时不做任何猜测；
 *  - 线程安全：所有公开读写方法使用同一监视器同步，BLE 回调线程与定时 tick 并发安全，不卡主线程。
 */
class AlgorithmEngine(
    private val stressEstimator: StressEstimator = StressEstimator(),
    private val focusEstimator: FocusEstimator = FocusEstimator(),
    private val fatigueEstimator: FatigueEstimator = FatigueEstimator(),
    private val windowMs: Long = 120_000L
) {
    private val hrWindow = ArrayDeque<HrReading>()
    private val rrWindow = ArrayDeque<RrSample>()
    /** 5 分钟 RR 长窗口：用于 SDNN 与频域分析（每 30s 更新） */
    private val longRrWindow = ArrayDeque<RrSample>()
    private val invalidTimestamps = ArrayDeque<Long>()

    /** 复用缓冲：每次快照切分 60s 短窗 / 60–120s 前窗，避免每 2 秒分配新 ArrayList */
    private val shortRrScratch = ArrayList<RrSample>(256)
    private val prevShortRrScratch = ArrayList<RrSample>(128)
    /** 长窗内容版本号：用于相同时间戳重复快照时判断缓存是否仍对应当前长窗 */
    private var longWindowRevision: Long = 0L
    private var cachedLongRevision: Long = -1L

    private var smoothBehaviorFine: Float? = null
    private var smoothFatigue: Float? = null
    private var smoothActivation: Float? = null

    /** 5 分钟长窗（SDNN / 频域）30 秒缓存，避免每个 tick 重复计算 */
    private var lastLongHrvAt: Long = 0L
    private var cachedFiveMinute: HrvSpecCalculator.TimeDomain? = null
    private var cachedFrequency: HrvSpecCalculator.FrequencyResult? = null

    private var lastSmoothBehaviorAt: Long = 0L
    private var lastSmoothFatigueAt: Long = 0L
    private var lastState: FocusState = FocusState.IDLE

    /** 会话早期生理参考（前 5 分钟）用于疲劳模块的 HRV / 心率变化趋势参照 */
    private var fatigueSessionStartAt: Long = 0L
    private var earlyHrSum: Double = 0.0
    private var earlyHrCount: Int = 0
    private var earlyRmssdSum: Double = 0.0
    private var earlyRmssdCount: Int = 0

    /** 学习行为分「分心占比持续升高」CUSUM 检测器：仅累计持续偏高，单点尖峰不触发 */
    private val focusCusum = CusumDetector(threshold = CUSUM_THRESHOLD, drift = CUSUM_DRIFT)

    /** 本次连续有效数据段的起始时间（断连/中断后重置） */
    private var firstReadingAt: Long = 0L
    private var lastReadingAt: Long = 0L
    private var lastRrTimestampAt: Long = 0L

    @Synchronized
    fun reset() {
        clearWindowsAndSmoothing()
        firstReadingAt = 0L
        lastReadingAt = 0L
        lastRrTimestampAt = 0L
    }

    private fun clearWindowsAndSmoothing() {
        hrWindow.clear()
        rrWindow.clear()
        longRrWindow.clear()
        invalidTimestamps.clear()
        shortRrScratch.clear()
        prevShortRrScratch.clear()
        longWindowRevision++
        cachedLongRevision = -1L
        smoothBehaviorFine = null
        smoothActivation = null
        lastLongHrvAt = 0L
        cachedFiveMinute = null
        cachedFrequency = null
        lastSmoothBehaviorAt = 0L
        lastState = FocusState.IDLE
        focusCusum.reset()
        focusEstimator.reset()
        stressEstimator.reset()
        resetFatigueSession()
    }

    private fun resetFatigueSession() {
        smoothFatigue = null
        lastSmoothFatigueAt = 0L
        fatigueSessionStartAt = 0L
        earlyHrSum = 0.0
        earlyHrCount = 0
        earlyRmssdSum = 0.0
        earlyRmssdCount = 0
        fatigueEstimator.reset()
    }

    /** 设备断连：清空窗口与校准进度，重连后必须重新校准 */
    @Synchronized
    fun onDisconnected() {
        reset()
    }

    @Synchronized
    fun onReading(reading: HrReading) {
        val valid = reading.bpm in 35..220 && reading.contactDetected != false
        if (!valid) {
            invalidTimestamps.addLast(reading.timestamp)
            prune(reading.timestamp)
            return
        }

        // 数据中断超过 STALE_MS 后再来读数：视为新数据段，重新校准
        if (lastReadingAt > 0 && reading.timestamp - lastReadingAt > STALE_MS) {
            clearWindowsAndSmoothing()
            firstReadingAt = reading.timestamp
            lastRrTimestampAt = 0L
        }

        if (firstReadingAt == 0L) firstReadingAt = reading.timestamp
        lastReadingAt = reading.timestamp
        hrWindow.addLast(reading)

        // Bluetooth SIG HRS v1.0：同包多 RR 时间戳倒推重建与跨断层标记
        if (reading.rrIntervalsMs.isNotEmpty()) {
            val rrList = reading.rrIntervalsMs
            var totalRrMs = 0.0
            for (rr in rrList) {
                if (rr.isFinite() && rr > 0f) totalRrMs += rr
            }
            var cursorTs = (reading.timestamp - totalRrMs.toLong()).coerceAtLeast(firstReadingAt)
            for ((idx, rr) in rrList.withIndex()) {
                val discontinuity = if (idx == 0) {
                    reading.rrDiscontinuityBefore ||
                        (lastRrTimestampAt > 0L && cursorTs - lastRrTimestampAt > MAX_RR_GAP_MS)
                } else {
                    false
                }
                val sample = RrSample(timestampMs = cursorTs, rrMs = rr, discontinuityBefore = discontinuity)
                rrWindow.addLast(sample)
                longRrWindow.addLast(sample)
                longWindowRevision++
                lastRrTimestampAt = cursorTs
                if (rr.isFinite() && rr > 0f) cursorTs += rr.toLong()
            }
        }

        prune(reading.timestamp)
    }

    @Synchronized
    fun prune(now: Long) {
        while (hrWindow.isNotEmpty() && now - hrWindow.first().timestamp > windowMs) {
            hrWindow.removeFirst()
        }
        while (rrWindow.isNotEmpty() && now - rrWindow.first().timestampMs > windowMs) {
            rrWindow.removeFirst()
        }
        while (longRrWindow.isNotEmpty() && now - longRrWindow.first().timestampMs > LONG_RR_WINDOW_MS) {
            longRrWindow.removeFirst()
            longWindowRevision++
        }
        while (invalidTimestamps.isNotEmpty() && now - invalidTimestamps.first() > windowMs) {
            invalidTimestamps.removeFirst()
        }
        // 防御性上限：极端高频设备读数不应让窗口无界增长（正常 1–4Hz 远低于上限）
        while (hrWindow.size > MAX_HR_WINDOW_SAMPLES) hrWindow.removeFirst()
        while (rrWindow.size > MAX_RR_WINDOW_SAMPLES) rrWindow.removeFirst()
        while (longRrWindow.size > MAX_LONG_RR_SAMPLES) {
            longRrWindow.removeFirst()
            longWindowRevision++
        }
        while (invalidTimestamps.size > MAX_INVALID_TIMESTAMPS) invalidTimestamps.removeFirst()
    }

    @Synchronized
    fun snapshot(
        now: Long,
        state: FocusState,
        elapsedStudyMs: Long,
        baseline: BaselineProfile?,
        focusBias: Float = 0f,
        stressBias: Float = 0f,
        behavior: BehaviorSignals? = null,
        userProfile: UserProfile? = null,
        personalBaseline: PersonalBaseline? = null,
        specModels: SpecModels? = null
    ): AlgorithmSnapshot {
        prune(now)
        // 窗口本身按时间有序且在快照期间不修改：直接只读遍历，避免每次快照复制 toList()
        val recent: List<HrReading> = hrWindow

        val dataAge = lastReadingAt.takeIf { it > 0 }?.let { (now - it).coerceAtLeast(0L) }
        val stale = dataAge == null || dataAge > STALE_MS
        val dataSpan = if (!stale && firstReadingAt > 0) (now - firstReadingAt).coerceAtLeast(0L) else 0L
        val calibrationProgress = if (stale) 0f else (dataSpan.toFloat() / CALIBRATION_MS).coerceIn(0f, 1f)
        val calibrated = !stale && dataSpan >= CALIBRATION_MS && recent.size >= MIN_CALIBRATION_SAMPLES

        // 单遍统计 HR（平均 / 最小 / 最大，避免 List<Int> 装箱）与运动强度（不创建中间列表）
        var hrSum = 0.0
        var minBpm = Int.MAX_VALUE
        var maxBpm = Int.MIN_VALUE
        var motionSum = 0.0
        var motionCount = 0
        var motionHigh = false
        for (i in 0 until recent.size) {
            val r = recent[i]
            val bpmValue = r.bpm
            hrSum += bpmValue
            if (bpmValue < minBpm) minBpm = bpmValue
            if (bpmValue > maxBpm) maxBpm = bpmValue
            val motion = r.motionIntensity
            if (motion != null && motion.isFinite()) {
                motionSum += motion
                motionCount++
                if (motion >= HIGH_MOTION_THRESHOLD) motionHigh = true
            }
        }
        val motionLevel = if (motionCount > 0) (motionSum / motionCount).toFloat() else null
        val avgHr = if (recent.isEmpty()) null else (hrSum / recent.size).toFloat()
        val minHr = if (recent.isEmpty()) null else minBpm
        val maxHr = if (recent.isEmpty()) null else maxBpm
        // 个人基线优先使用 ≥3 次 5 分钟静息会话，缺失时适配既有基线（provisional 会被标注）
        var effectivePersonalBaseline = personalBaseline ?: PersonalBaseline.fromProfile(baseline)

        // 单遍拆分 60s 短窗与 60–120s 前窗（复用实例缓冲；前窗用于 ΔHR，始终计算以便算法实验室记录标注样本）
        shortRrScratch.clear()
        prevShortRrScratch.clear()
        var shortRrCount = 0
        for (i in 0 until rrWindow.size) {
            val s = rrWindow[i]
            val ageMs = now - s.timestampMs
            if (ageMs <= SHORT_HRV_WINDOW_MS) {
                shortRrCount++
                if (!motionHigh) shortRrScratch.add(s)
            } else if (!motionHigh && ageMs <= windowMs) {
                prevShortRrScratch.add(s)
            }
        }

        // 规范第一层：60s 短窗时域 HRV（真实 RR，质量门控失败即无效，不补零）
        val specShort = if (motionHigh) {
            MOTION_INVALID_TIME_DOMAIN
        } else {
            HrvSpecCalculator.computeTimeDomain(shortRrScratch)
        }

        // 自动临时个人基线：只有静息心率（尚未产生 HRV 基线或 ≥3 次静息会话）时，
        // 以当前有效 lnRMSSD 作为 HRV 基线锚点，使相对唤醒指数与自动模型训练无需用户额外操作即可启动。
        if (effectivePersonalBaseline == null && specShort.valid && specShort.lnRmssd != null) {
            val hr = baseline?.restingHr?.takeIf { it.isFinite() && it > 0f }
            val ln = specShort.lnRmssd?.takeIf { it.isFinite() }
            if (hr != null && ln != null) {
                effectivePersonalBaseline = PersonalBaseline(
                    hrMedianBpm = hr,
                    hrScaleBpm = kotlin.math.max(
                        PersonalBaseline.MIN_HR_SCALE,
                        baseline.hrMad?.takeIf { it.isFinite() && it > 0f } ?: 0f
                    ),
                    lnRmssdMedian = ln,
                    lnRmssdScale = kotlin.math.max(
                        PersonalBaseline.MIN_LN_SCALE,
                        baseline.hrvMad?.takeIf { it.isFinite() && it > 0f } ?: 0f
                    ),
                    sessionCount = baseline.sampleCount,
                    provisional = true
                )
            }
        }

        // 5 分钟长窗 SDNN 与频域每 30 秒更新（缓存，避免每个 tick 重复做 Welch FFT）
        val specFiveMinute: HrvSpecCalculator.TimeDomain
        val specFrequency: HrvSpecCalculator.FrequencyResult
        if (motionHigh) {
            specFiveMinute = MOTION_INVALID_TIME_DOMAIN
            specFrequency = MOTION_INVALID_FREQUENCY
            cachedFiveMinute = specFiveMinute
            cachedFrequency = specFrequency
            lastLongHrvAt = 0L
        } else if (
            lastLongHrvAt == 0L || now < lastLongHrvAt ||
            now - lastLongHrvAt >= LONG_WINDOW_INTERVAL_MS ||
            cachedFiveMinute == null || cachedFrequency == null ||
            (now == lastLongHrvAt && cachedLongRevision != longWindowRevision)
        ) {
            val longSize = longRrWindow.size
            val rawFive = HrvSpecCalculator.computeTimeDomain(longRrWindow)
            val longSpanMs = if (longSize >= 2) {
                (longRrWindow[longSize - 1].timestampMs - longRrWindow[0].timestampMs).coerceAtLeast(0L)
            } else {
                0L
            }
            // 规范：5min SDNN 必须来自约 5 分钟连续有效数据；不足时标无效，不拿 2 分钟数据冒充 5min
            specFiveMinute = if (rawFive.valid && longSpanMs < LONG_RR_MIN_SPAN_MS) {
                rawFive.copy(
                    valid = false,
                    reason = "5 分钟长窗数据不足（当前约 ${longSpanMs / 1000} 秒，需约 5 分钟连续有效 RR）"
                )
            } else {
                rawFive
            }
            specFrequency = HrvSpecCalculator.computeFrequency(longRrWindow)
            cachedFiveMinute = specFiveMinute
            cachedFrequency = specFrequency
            cachedLongRevision = longWindowRevision
            lastLongHrvAt = now
        } else {
            specFiveMinute = cachedFiveMinute!!
            specFrequency = cachedFrequency!!
        }
        val hrvSpec = HrvSpecCalculator.Summary(
            shortWindow = specShort,
            fiveMinute = specFiveMinute,
            frequency = specFrequency
        )

        val rmssd = if (specShort.valid) specShort.rmssdMs else null
        val hrvQuality = if (shortRrCount > 0) specShort.validBeatFraction.coerceIn(0f, 1f) else 0f

        // 窗口化有效/无效计数（仅统计当前 120s 窗口内读数）
        val windowValidCount = recent.size
        val windowInvalidCount = invalidTimestamps.size
        val quality = DataQualityEngine.assess(
            recent = recent,
            now = now,
            hrvQuality = hrvQuality,
            validCount = windowValidCount,
            invalidCount = windowInvalidCount
        )
        val hrQuality = if (windowValidCount + windowInvalidCount == 0) {
            0f
        } else {
            windowValidCount.toFloat() / (windowValidCount + windowInvalidCount)
        }
        val signalQuality = if (stale) 0f else (hrQuality * quality.freshness * quality.continuity).coerceIn(0f, 1f)

        if (state != lastState) {
            smoothBehaviorFine = null
            lastSmoothBehaviorAt = 0L
            lastState = state
            focusCusum.reset()
            stressEstimator.reset()
            resetFatigueSession()
            focusEstimator.reset()
        }

        // 规范第二层：相对生理唤醒指数
        val activationOut = buildActivation(
            now = now,
            stale = stale,
            motionHigh = motionHigh,
            short = specShort,
            baseline = effectivePersonalBaseline
        )

        // 规范第三层：已校准模型输出（压力 / 专注只能来自真实标注训练的模型）
        val prevShort = if (!motionHigh && prevShortRrScratch.isNotEmpty()) {
            HrvSpecCalculator.computeTimeDomain(prevShortRrScratch)
        } else null
        val specModelOut = evaluateSpecModels(
            now = now,
            stale = stale,
            motionHigh = motionHigh,
            short = specShort,
            fiveMinute = specFiveMinute,
            prevShort = prevShort,
            baseline = effectivePersonalBaseline,
            userProfile = userProfile,
            models = specModels,
            motionLevel = motionLevel
        )

        val stressOut = buildModelStress(
            now = now,
            stale = stale,
            motionHigh = motionHigh,
            dataAge = dataAge,
            specShort = specShort,
            specModelOut = specModelOut,
            qualityOverall = quality.overall,
            sampleCount = recent.size
        )

        val focusOut = buildModelFocus(
            now = now,
            state = state,
            stale = stale,
            motionHigh = motionHigh,
            dataAge = dataAge,
            specShort = specShort,
            specModelOut = specModelOut,
            hasFocusModel = specModels?.focus != null,
            qualityOverall = quality.overall,
            sampleCount = recent.size
        )

        // 辅助「学习行为分」：只使用行为信号 + 有效时长 + 目标进度，明确标记 auxiliary=true
        val rawBehaviorFocus = if (motionHigh) {
            FocusResult(
                score = null,
                scoreFine = null,
                auxiliary = true,
                confidence = 0f,
                reason = "检测到高运动（加速度强度 ≥ $HIGH_MOTION_THRESHOLD），暂停学习行为分推断",
                sufficient = false,
                state = state,
                level = "运动干扰",
                trend = MetricTrend.STABLE,
                components = emptyList(),
                availability = Availability.UNAVAILABLE,
                sampleCount = recent.size,
                windowMs = windowMs,
                timestamp = now,
                dataQuality = quality.overall
            )
        } else {
            focusEstimator.estimate(
                state = state,
                elapsedStudyMs = elapsedStudyMs,
                behavior = behavior,
                calibrationDone = calibrated,
                timestamp = now,
                windowMs = windowMs,
                dataQuality = quality.overall
            )
        }
        val biasedBehaviorFocus = if (motionHigh) rawBehaviorFocus else applyFocusBias(rawBehaviorFocus, focusBias)

        // 分心占比持续升高检测：心率数据中断 / 非专注 / 未授权 / 无占比时清零。
        val behaviorAuthorized = behavior != null && behavior.usageAccessGranted
        val distractionRatio = behavior?.distractionRatio
            ?.takeIf { it.isFinite() }
            ?.coerceIn(0f, 1f)
        val hrInterrupted = lastReadingAt > 0L && dataAge != null && dataAge > STALE_MS
        if (motionHigh) {
            smoothBehaviorFine = null
            lastSmoothBehaviorAt = 0L
        }
        if (motionHigh || hrInterrupted || state != FocusState.STUDYING || !behaviorAuthorized || distractionRatio == null) {
            focusCusum.reset()
        } else {
            // distractionRatio 已是行为窗口聚合值（天然时间归一化），直接映射为 CUSUM 输入
            val z = ((distractionRatio - CUSUM_DISTRACTION_OFFSET) / CUSUM_DISTRACTION_SCALE)
                .coerceIn(-CUSUM_Z_CLAMP, CUSUM_Z_CLAMP)
            focusCusum.update(z)
        }
        val cusumPenalty = if (focusCusum.isPositiveAlarm) {
            val strength = ((focusCusum.value() - CUSUM_THRESHOLD) / CUSUM_THRESHOLD)
                .coerceIn(0f, 1f)
            CUSUM_MIN_PENALTY + (CUSUM_MAX_PENALTY - CUSUM_MIN_PENALTY) * strength
        } else 0f

        val smoothedBehaviorFocus = if (motionHigh) biasedBehaviorFocus else smoothBehaviorFocus(biasedBehaviorFocus, now)
        val behaviorFocusOut = if (motionHigh) smoothedBehaviorFocus else applyCusumPenalty(smoothedBehaviorFocus, cusumPenalty)

        val physiology = buildPhysiology(
            now = now,
            recent = recent,
            short = specShort,
            fiveMinute = specFiveMinute,
            shortSampleCount = shortRrCount,
            baseline = baseline,
            stale = stale,
            dataAge = dataAge,
            calibrated = calibrated,
            qualityOverall = quality.overall,
            userProfile = userProfile
        )

        // 生理信号质量详细评估：供疲劳模块门控与算法实验面板解释使用
        val sqDetail = if (recent.isNotEmpty()) {
            SignalQuality.evaluate(readings = recent, windowMs = windowMs, now = now)
        } else null
        val sqQuality = sqDetail?.qualityScore?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f

        // 记录会话前 5 分钟的生理参考，用于疲劳模块的 HRV / 心率变化趋势参照
        if (state == FocusState.STUDYING && !stale) {
            if (fatigueSessionStartAt == 0L) fatigueSessionStartAt = now
            val withinEarlyWindow = now - fatigueSessionStartAt <= EARLY_REFERENCE_WINDOW_MS
            if (withinEarlyWindow) {
                if (avgHr != null && earlyHrCount < MAX_EARLY_REF_COUNT) {
                    earlyHrSum += avgHr
                    earlyHrCount++
                }
                if (rmssd != null && hrvQuality > 0f && earlyRmssdCount < MAX_EARLY_REF_COUNT) {
                    earlyRmssdSum += rmssd
                    earlyRmssdCount++
                }
            }
        }

        // 疲劳独立模块：仅基于持续任务时长 + HRV/心率趋势 + 信号质量，不使用分心行为作为证据
        val rawFatigue = when {
            motionHigh -> FatigueResult.unavailable(
                reason = "检测到高运动（加速度强度 ≥ $HIGH_MOTION_THRESHOLD），暂不评估疲劳",
                timestamp = now,
                sampleCount = recent.size,
                dataQuality = sqQuality,
                windowMs = windowMs
            )
            state != FocusState.STUDYING -> FatigueResult.unavailable(
                reason = if (state == FocusState.PAUSED) "自习已暂停，暂不评估疲劳" else "未处于自习状态，暂不评估疲劳",
                timestamp = now,
                sampleCount = recent.size,
                dataQuality = sqQuality,
                windowMs = windowMs
            )
            stale -> {
                val ageText = dataAge?.let { "${it / 1000} 秒" } ?: "未知时长"
                FatigueResult.unavailable(
                    reason = if (lastReadingAt > 0L) "心率数据已超过 $ageText 未更新，疲劳评估暂不可用" else "暂无有效心率采样，暂不评估疲劳",
                    timestamp = now,
                    sampleCount = recent.size,
                    dataQuality = sqQuality,
                    windowMs = windowMs
                )
            }
            else -> fatigueEstimator.estimate(
                elapsedTaskMs = elapsedStudyMs,
                recentReadings = recent,
                baseline = baseline,
                recentRmssd = rmssd,
                earlierRmssd = earlyRmssdCount.takeIf { it > 0 }?.let { (earlyRmssdSum / it).toFloat() },
                earlierAvgHr = earlyHrCount.takeIf { it > 0 }?.let { (earlyHrSum / it).toFloat() },
                microBreakMs = behavior?.microBreakMs ?: 0L,
                signalQuality = sqDetail,
                timestamp = now,
                windowMs = windowMs,
                userProfile = userProfile
            )
        }
        val fatigueOut = if (rawFatigue.score != null) smoothFatigue(rawFatigue, now) else rawFatigue

        return AlgorithmSnapshot(
            stress = stressOut,
            focus = focusOut,
            rmssd = rmssd,
            hrvQuality = hrvQuality,
            avgHr = avgHr,
            minHr = minHr,
            maxHr = maxHr,
            hrCount = recent.size,
            dataAgeMs = dataAge,
            hrQuality = hrQuality,
            calibrated = calibrated,
            calibrationProgress = calibrationProgress,
            dataSpanMs = dataSpan,
            signalQuality = signalQuality,
            physiology = physiology,
            fatigue = fatigueOut,
            signalQualityDetail = sqDetail,
            behaviorFocus = behaviorFocusOut,
            hrvSpec = hrvSpec,
            activation = activationOut,
            specModel = specModelOut
        )
    }

    /** 规范压力输出：只接受已校准模型分数；无模型 / 门控失败 / 数据过期时为 null */
    private fun buildModelStress(
        now: Long,
        stale: Boolean,
        motionHigh: Boolean,
        dataAge: Long?,
        specShort: HrvSpecCalculator.TimeDomain,
        specModelOut: SpecModelOutput,
        qualityOverall: Float,
        sampleCount: Int
    ): StressResult {
        if (motionHigh) {
            return StressResult(
                score = null,
                scoreFine = null,
                confidence = 0f,
                level = "",
                reason = "检测到高运动（加速度强度 ≥ $HIGH_MOTION_THRESHOLD），暂停压力推断",
                sufficient = false,
                availability = Availability.UNAVAILABLE,
                sampleCount = sampleCount,
                windowMs = windowMs,
                timestamp = now,
                dataQuality = qualityOverall
            )
        }
        if (stale) {
            val ageText = dataAge?.let { "${it / 1000} 秒" } ?: "未知时长"
            val reason = if (dataAge != null) {
                "心率数据已超过 $ageText 未更新，压力估算暂不可用"
            } else {
                "暂无有效心率采样，压力估算暂不可用"
            }
            return StressResult(
                score = null,
                scoreFine = null,
                confidence = 0f,
                level = "",
                reason = reason,
                sufficient = false,
                availability = Availability.UNAVAILABLE,
                sampleCount = sampleCount,
                windowMs = windowMs,
                timestamp = now,
                dataQuality = qualityOverall
            )
        }
        val raw = specModelOut.stressScore
        if (raw == null) {
            return StressResult(
                score = null,
                scoreFine = null,
                confidence = 0f,
                level = "",
                reason = specModelOut.stressReason,
                sufficient = false,
                availability = Availability.UNAVAILABLE,
                sampleCount = specShort.nValidIntervals,
                windowMs = SHORT_HRV_WINDOW_MS,
                timestamp = now,
                dataQuality = qualityOverall
            )
        }
        val fine = FocusEstimator.quantize(raw.coerceIn(0f, 100f))
        val score = fine.roundToInt().coerceIn(0, 100)
        return StressResult(
            score = score,
            scoreFine = fine,
            confidence = MODEL_CONFIDENCE,
            level = StressEstimator.levelOf(score),
            reason = specModelOut.stressReason,
            sufficient = true,
            availability = Availability.AVAILABLE,
            sampleCount = specShort.nValidIntervals,
            windowMs = SHORT_HRV_WINDOW_MS,
            timestamp = now,
            dataQuality = qualityOverall
        )
    }

    /** 规范专注输出：只接受已校准模型分数；未学习 / 无模型 / 门控失败 / 数据过期时为 null */
    private fun buildModelFocus(
        now: Long,
        state: FocusState,
        stale: Boolean,
        motionHigh: Boolean,
        dataAge: Long?,
        specShort: HrvSpecCalculator.TimeDomain,
        specModelOut: SpecModelOutput,
        hasFocusModel: Boolean,
        qualityOverall: Float,
        sampleCount: Int
    ): FocusResult {
        if (motionHigh) {
            return FocusResult(
                score = null,
                scoreFine = null,
                auxiliary = false,
                confidence = 0f,
                reason = "检测到高运动（加速度强度 ≥ $HIGH_MOTION_THRESHOLD），暂停专注度推断",
                sufficient = false,
                state = state,
                level = "运动干扰",
                trend = MetricTrend.STABLE,
                components = emptyList(),
                availability = Availability.UNAVAILABLE,
                sampleCount = sampleCount,
                windowMs = windowMs,
                timestamp = now,
                dataQuality = qualityOverall
            )
        }
        if (state != FocusState.STUDYING) {
            return FocusResult(
                score = null,
                scoreFine = null,
                auxiliary = false,
                confidence = 0f,
                reason = if (state == FocusState.PAUSED) "自习已暂停" else "未处于自习状态",
                sufficient = false,
                state = state,
                level = "",
                trend = MetricTrend.STABLE,
                components = emptyList(),
                availability = Availability.UNAVAILABLE,
                sampleCount = sampleCount,
                windowMs = windowMs,
                timestamp = now,
                dataQuality = qualityOverall
            )
        }
        // 未加载已校准模型：无论是否有心率数据，都明确说明「规范专注度不可用（需模型）」
        if (!hasFocusModel) {
            return FocusResult(
                score = null,
                scoreFine = null,
                auxiliary = false,
                confidence = 0f,
                reason = specModelOut.focusReason,
                sufficient = false,
                state = state,
                level = "",
                trend = MetricTrend.STABLE,
                components = emptyList(),
                availability = Availability.UNAVAILABLE,
                sampleCount = sampleCount,
                windowMs = windowMs,
                timestamp = now,
                dataQuality = qualityOverall
            )
        }
        if (stale) {
            val ageText = dataAge?.let { "${it / 1000} 秒" } ?: "未知时长"
            val reason = if (dataAge != null) {
                "心率数据已超过 $ageText 未更新，专注度估算暂不可用"
            } else {
                "暂无有效心率采样，专注度估算暂不可用"
            }
            return FocusResult(
                score = null,
                scoreFine = null,
                auxiliary = false,
                confidence = 0f,
                reason = reason,
                sufficient = false,
                state = state,
                level = "",
                trend = MetricTrend.STABLE,
                components = emptyList(),
                availability = Availability.UNAVAILABLE,
                sampleCount = sampleCount,
                windowMs = windowMs,
                timestamp = now,
                dataQuality = qualityOverall
            )
        }
        val raw = specModelOut.focusScore
        if (raw == null) {
            return FocusResult(
                score = null,
                scoreFine = null,
                auxiliary = false,
                confidence = 0f,
                reason = specModelOut.focusReason,
                sufficient = false,
                state = state,
                level = "",
                trend = MetricTrend.STABLE,
                components = emptyList(),
                availability = Availability.UNAVAILABLE,
                sampleCount = specShort.nValidIntervals,
                windowMs = SHORT_HRV_WINDOW_MS,
                timestamp = now,
                dataQuality = qualityOverall
            )
        }
        val fine = FocusEstimator.quantize(raw.coerceIn(0f, 100f))
        val score = fine.roundToInt().coerceIn(0, 100)
        return FocusResult(
            score = score,
            scoreFine = fine,
            auxiliary = false,
            confidence = MODEL_CONFIDENCE,
            reason = specModelOut.focusReason,
            sufficient = true,
            state = state,
            level = FocusEstimator.levelOf(score),
            trend = MetricTrend.STABLE,
            components = emptyList(),
            availability = Availability.AVAILABLE,
            sampleCount = specShort.nValidIntervals,
            windowMs = SHORT_HRV_WINDOW_MS,
            timestamp = now,
            dataQuality = qualityOverall
        )
    }

    private fun evaluateSpecModels(
        now: Long,
        stale: Boolean,
        motionHigh: Boolean,
        short: HrvSpecCalculator.TimeDomain,
        fiveMinute: HrvSpecCalculator.TimeDomain,
        prevShort: HrvSpecCalculator.TimeDomain?,
        baseline: PersonalBaseline?,
        userProfile: UserProfile?,
        models: SpecModels?,
        motionLevel: Float?
    ): SpecModelOutput {
        val stressModel = models?.stress
        val focusModel = models?.focus
        // 用户可跳过年龄/性别：缺失时使用中性默认值，保证自动训练模型可正常输出；补全资料后自动使用真实值
        val age = userProfile?.validAge ?: SpecFeatureExtractor.DEFAULT_AGE
        val gender = userProfile?.gender?.takeIf { it == "male" || it == "female" || it == "other" }
            ?: SpecFeatureExtractor.DEFAULT_GENDER
        val shortHr = short.hrMeanBpm?.takeIf { it.isFinite() }
        val lnRmssd = short.lnRmssd?.takeIf { it.isFinite() }
        val deltaHr = if (shortHr != null && prevShort?.valid == true &&
            prevShort.hrMeanBpm?.takeIf { it.isFinite() } != null
        ) {
            shortHr - prevShort.hrMeanBpm!!
        } else null
        val standardized = if (baseline != null && shortHr != null && lnRmssd != null) {
            baseline.standardize(shortHr, lnRmssd)
        } else null

        val defaultStressReason = "压力模型自动积累数据中（系统会在专注时自动采样并训练，无需手动操作）"
        val defaultFocusReason = "专注模型自动积累数据中（系统会在专注时自动采样并训练，无需手动操作）"
        val gatedReason: String? = when {
            stale -> "心率数据未更新或已过期"
            motionHigh -> "检测到高运动（加速度强度 ≥ $HIGH_MOTION_THRESHOLD）"
            !short.valid -> short.reason.ifEmpty { "最近 60 秒有效搏间期不足或质量不达标" }
            baseline == null -> "尚未建立个人静息基线（完成一次生理监测自习或 ≥3 次 5 分钟静息会话）"
            deltaHr == null -> "缺少 60 秒前心率对比（ΔHR 需要至少 2 分钟连续有效数据）"
            standardized == null -> "个人基线或当前 HR / lnRMSSD 无效"
            else -> null
        }

        if (stressModel == null && focusModel == null) {
            return SpecModelOutput(
                stressScore = null,
                stressAvailability = Availability.UNAVAILABLE,
                stressReason = defaultStressReason,
                focusScore = null,
                focusAvailability = Availability.UNAVAILABLE,
                focusReason = defaultFocusReason,
                ageUsed = age,
                genderUsed = gender,
                deltaHrBpm = deltaHr,
                timestamp = now
            )
        }
        if (gatedReason != null) {
            return SpecModelOutput(
                stressScore = null,
                stressAvailability = Availability.UNAVAILABLE,
                stressReason = if (stressModel == null) defaultStressReason else gatedReason,
                focusScore = null,
                focusAvailability = Availability.UNAVAILABLE,
                focusReason = if (focusModel == null) defaultFocusReason else gatedReason,
                ageUsed = age,
                genderUsed = gender,
                deltaHrBpm = deltaHr,
                timestamp = now
            )
        }

        fun buildVector(dimension: Int): Pair<DoubleArray?, String?> {
            val includeMotion: Boolean
            val includeSdnn: Boolean
            when (dimension) {
                LabeledModels.FeatureSchema.SHORT_DIMENSION -> {
                    includeSdnn = false
                    includeMotion = false
                }
                LabeledModels.FeatureSchema.CORE_DIMENSION -> {
                    includeSdnn = true
                    includeMotion = false
                }
                LabeledModels.FeatureSchema.MOTION_DIMENSION -> {
                    includeSdnn = true
                    includeMotion = true
                }
                else -> return null to "模型特征维度 $dimension 与规范特征（11/12/13）不一致"
            }
            if (includeSdnn && !fiveMinute.valid) {
                return null to "5 分钟长窗无效（${fiveMinute.reason.ifEmpty { "有效搏间期不足" }}）"
            }
            if (includeMotion && motionLevel == null) {
                return null to "模型需要运动强度特征，但设备未提供运动数据"
            }
            val vector = LabeledModels.FeatureSchema.build(
                hrMeanBpm = shortHr,
                deltaHrBpm = deltaHr,
                lnRmssd = lnRmssd,
                sdnnMs = fiveMinute.sdnnMs,
                pnn50Percent = short.pnn50Percent,
                sd1Ms = short.sd1Ms,
                sd2Ms = short.sd2Ms,
                zHr = standardized!!.zHr,
                zHrvDown = standardized!!.zHrvDown,
                age = age,
                gender = gender,
                motionIntensity = motionLevel,
                includeMotion = includeMotion,
                includeSdnn = includeSdnn
            )
            return if (vector == null) null to "规范特征不完整" else vector to null
        }

        var stressBuild: Pair<DoubleArray?, String?>? = null
        var stressScore: Float? = null
        var stressAvail = Availability.UNAVAILABLE
        var stressReason = defaultStressReason
        if (stressModel != null) {
            val build = buildVector(stressModel.featureDimension)
            stressBuild = build
            val vector = build.first
            val err = build.second
            if (vector == null) {
                stressReason = err ?: "规范特征不完整"
            } else {
                stressScore = stressModel.predictScore(vector)
                stressAvail = Availability.AVAILABLE
                stressReason = "已加载已校准压力模型：StressScore = 100 × p_stress（特征与标注数据训练一致）"
            }
        }

        var focusScore: Float? = null
        var focusAvail = Availability.UNAVAILABLE
        var focusReason = defaultFocusReason
        if (focusModel != null) {
            // 压力 / 专注模型维度相同时复用同一条特征向量，避免同一 tick 重复构造
            val build = if (stressBuild != null && stressModel?.featureDimension == focusModel.featureDimension) {
                stressBuild!!
            } else {
                buildVector(focusModel.featureDimension)
            }
            val vector = build.first
            val err = build.second
            if (vector == null) {
                focusReason = err ?: "规范特征不完整"
            } else {
                focusScore = focusModel.predictScore(vector)
                focusAvail = Availability.AVAILABLE
                focusReason = "已加载已校准专注模型：输出截断到 [0,100] 的专注表现估计"
            }
        }

        return SpecModelOutput(
            stressScore = stressScore,
            stressAvailability = stressAvail,
            stressReason = stressReason,
            focusScore = focusScore,
            focusAvailability = focusAvail,
            focusReason = focusReason,
            ageUsed = age,
            genderUsed = gender,
            deltaHrBpm = deltaHr,
            timestamp = now
        )
    }

    /**
     * 相对生理唤醒指数（v6 规范层）：
     * 最近 60s 有效搏间期 → HR 均值 / lnRMSSD → 与个人静息基线做稳健 z 标准化（截断 ±4）
     * → A = 100 × σ(0.5 z_HR + 0.5 z_HRV_down) → α=0.20 指数平滑。
     * 数据过期、有效心搏不足或没有个人基线时返回不可用，绝不补零；该指数不是压力，也不是专注度。
     */
    private fun buildActivation(
        now: Long,
        stale: Boolean,
        motionHigh: Boolean,
        short: HrvSpecCalculator.TimeDomain,
        baseline: PersonalBaseline?
    ): RelativeActivationResult {
        if (motionHigh) {
            smoothActivation = null
            return RelativeActivationResult.unavailable(
                reason = "检测到高运动（加速度强度 ≥ $HIGH_MOTION_THRESHOLD），相对生理唤醒指数暂不可用",
                timestamp = now,
                sampleCount = short.nValidIntervals,
                windowMs = SHORT_HRV_WINDOW_MS
            )
        }
        if (stale) {
            smoothActivation = null
            return RelativeActivationResult.unavailable(
                reason = "心率数据未更新或已过期，相对生理唤醒指数暂不可用",
                timestamp = now,
                sampleCount = short.nValidIntervals,
                windowMs = SHORT_HRV_WINDOW_MS
            )
        }
        val hrMean = short.hrMeanBpm?.takeIf { it.isFinite() && it > 0f }
        val lnRmssd = short.lnRmssd?.takeIf { it.isFinite() }
        if (!short.valid || hrMean == null || lnRmssd == null) {
            smoothActivation = null
            val detail = short.reason.ifEmpty { "最近 60 秒有效搏间期不足" }
            return RelativeActivationResult.unavailable(
                reason = "$detail，暂不计算相对生理唤醒指数",
                timestamp = now,
                sampleCount = short.nValidIntervals,
                windowMs = SHORT_HRV_WINDOW_MS
            )
        }
        val personalBaseline = baseline
            ?: run {
                smoothActivation = null
                return RelativeActivationResult.unavailable(
                    reason = "尚未建立个人静息基线（建议完成 ≥3 次 5 分钟静息会话），相对生理唤醒指数暂不可用",
                    timestamp = now,
                    sampleCount = short.nValidIntervals,
                    windowMs = SHORT_HRV_WINDOW_MS
                )
            }
        val detail = personalBaseline.relativeActivation(hrMean, lnRmssd)
            ?: run {
                smoothActivation = null
                return RelativeActivationResult.unavailable(
                    reason = "个人基线参数无效，相对生理唤醒指数暂不可用",
                    timestamp = now,
                    sampleCount = short.nValidIntervals,
                    windowMs = SHORT_HRV_WINDOW_MS
                )
            }
        val smoothed = RelativeActivation.smooth(detail.index, smoothActivation)
        smoothActivation = smoothed
        return RelativeActivationResult(
            availability = Availability.AVAILABLE,
            index = detail.index,
            smoothedIndex = smoothed,
            zHr = detail.zHr,
            zHrvDown = detail.zHrvDown,
            hrMeanBpm = hrMean,
            lnRmssd = lnRmssd,
            baselineAvailable = true,
            provisionalBaseline = personalBaseline.provisional,
            reason = "基于最近 60 秒有效搏间期与个人静息基线计算；仅表示相对生理唤醒，不等同于压力或专注度",
            sampleCount = short.nValidIntervals,
            windowMs = SHORT_HRV_WINDOW_MS,
            timestamp = now
        )
    }

    /** 生理状态结果（独立模块，仅展示真实设备数据；不参与专注度评分） */
    private fun buildPhysiology(
        now: Long,
        recent: List<HrReading>,
        short: HrvSpecCalculator.TimeDomain,
        fiveMinute: HrvSpecCalculator.TimeDomain,
        shortSampleCount: Int,
        baseline: BaselineProfile?,
        stale: Boolean,
        dataAge: Long?,
        calibrated: Boolean,
        qualityOverall: Float,
        userProfile: UserProfile? = null
    ): PhysiologyResult {
        val restingHr = baseline?.restingHr?.takeIf { it > 0f }
        val baselineRmssd = baseline?.hrvRmssd?.takeIf { it > 0f }
        val weightedHr = timeWeightedAvgHr(recent)
        val rmssd = if (short.valid) short.rmssdMs else null
        val sdnn = if (fiveMinute.valid) fiveMinute.sdnnMs else null
        val pnn50 = if (short.valid) short.pnn50Percent?.let { it / 100f } else null
        val lnRmssd = if (short.valid) short.lnRmssd else null
        val meanRr = if (short.valid) short.meanRrMs else null
        val cvrr = if (short.valid && short.sdnnMs != null && meanRr != null && meanRr > 0f) {
            short.sdnnMs / meanRr * 100f
        } else null
        val artifactRate = if (shortSampleCount > 0) {
            (1f - short.validBeatFraction).coerceIn(0f, 1f)
        } else null
        val rmssdRatio = if (rmssd != null && baselineRmssd != null) rmssd / baselineRmssd else null
        val hrDeltaPct = if (weightedHr != null && restingHr != null) {
            (weightedHr - restingHr) / restingHr
        } else null
        // 按年龄估算最大心率与当前心率储备（%HRR）；缺年龄/静息基线时为 null，不猜数
        val estimatedMaxHr = userProfile?.estimatedMaxHr
        val hrReservePct = if (weightedHr != null && restingHr != null && estimatedMaxHr != null &&
            estimatedMaxHr > restingHr + 20f
        ) {
            ((weightedHr - restingHr) / (estimatedMaxHr - restingHr)).coerceIn(-0.2f, 1f)
        } else null

        val base = PhysiologyResult(
            availability = Availability.UNAVAILABLE,
            avgHr = weightedHr,
            restingHr = restingHr,
            hrDeltaPct = hrDeltaPct,
            rmssd = rmssd,
            sdnn = sdnn,
            pnn50 = pnn50,
            lnRmssd = lnRmssd,
            cvrr = cvrr,
            artifactRate = artifactRate,
            baselineRmssd = baselineRmssd,
            rmssdRatio = rmssdRatio,
            rrCount = short.nValidIntervals,
            hrSampleCount = recent.size,
            dataQuality = qualityOverall.coerceIn(0f, 1f),
            calibrated = calibrated,
            trend = MetricTrend.STABLE,
            reason = "",
            timestamp = now,
            windowMs = windowMs,
            estimatedMaxHr = estimatedMaxHr,
            hrReservePct = hrReservePct
        )

        if (recent.isEmpty()) {
            return base.copy(
                availability = Availability.UNAVAILABLE,
                reason = "暂无有效心率采样，生理状态暂不可评估"
            )
        }
        if (stale) {
            val ageText = dataAge?.let { "${it / 1000} 秒" } ?: "未知时长"
            return base.copy(
                availability = Availability.UNAVAILABLE,
                reason = "心率数据已超过 $ageText 未更新，生理状态暂不可评估"
            )
        }
        if (!calibrated) {
            return base.copy(
                availability = Availability.CALIBRATING,
                reason = "正在校准生理基线，请保持佩戴并静候片刻"
            )
        }
        if (restingHr == null) {
            return base.copy(
                availability = Availability.UNAVAILABLE,
                reason = "尚未建立个人静息基线，生理状态暂不可评估"
            )
        }

        val hrPct = hrDeltaPct?.let { (it * 100).roundToInt() }
        val reason = buildString {
            if (hrPct != null) {
                append(
                    when {
                        hrPct >= 10 -> "心率较静息基线 +$hrPct%"
                        hrPct <= -10 -> "心率较静息基线 $hrPct%"
                        else -> "心率接近静息基线"
                    }
                )
            }
            if (rmssd != null) {
                append("；HRV 指标可用")
            } else if (shortSampleCount == 0) {
                append("；设备未提供 RR 间期，HRV 暂不可用")
            } else if (short.reason.isNotEmpty()) {
                append("；${short.reason}")
            } else {
                append("；最近 60 秒有效搏间期不足，HRV 暂不可用")
            }
            if (hrReservePct != null && estimatedMaxHr != null) {
                val pct = (hrReservePct * 100f).roundToInt()
                append("；心率储备 $pct%（按年龄估算最大心率 ${estimatedMaxHr.roundToInt()} BPM）")
            }
        }

        val trend = computeHrTrend(recent)
        return base.copy(
            availability = Availability.AVAILABLE,
            trend = trend,
            reason = reason
        )
    }

    private fun applyFocusBias(focus: FocusResult, bias: Float): FocusResult {
        val fine = focus.scoreFine ?: return focus
        if (bias == 0f) return focus
        val adjustedFine = FocusEstimator.quantize((fine + bias).coerceIn(0f, 100f))
        val score = adjustedFine.roundToInt().coerceIn(0, 100)
        return focus.copy(scoreFine = adjustedFine, score = score, level = FocusEstimator.levelOf(score))
    }

    private fun applyCusumPenalty(focus: FocusResult, penalty: Float): FocusResult {
        val fine = focus.scoreFine ?: return focus
        if (penalty <= 0f) return focus
        val adjustedFine = FocusEstimator.quantize((fine - penalty).coerceIn(0f, 100f))
        val score = adjustedFine.roundToInt().coerceIn(0, 100)
        val reason = if (focus.reason.isEmpty()) {
            "检测到分心占比持续升高，已温和下调"
        } else {
            "${focus.reason}；检测到分心占比持续升高，已温和下调"
        }
        return focus.copy(
            scoreFine = adjustedFine,
            score = score,
            level = FocusEstimator.levelOf(score),
            reason = reason
        )
    }

    /**
     * 时间归一化 EWMA（α = 1 - exp(-dt / tau)），作用于 0.1 精度 scoreFine，与采样率解耦：
     *  - dt <= 0（同一时间戳重复快照）不推进平滑状态，避免无时间流逝却产生漂移/抖动；
     *  - 趋势基于平滑后的增量判定（阈值 0.5 分），避免原始单点小幅波动造成 RISING/FALLING 抖动；
     *  - 首次/重置后的快照趋势固定为 STABLE，不继承上一段状态。
     */
    private fun smoothBehaviorFocus(result: FocusResult, now: Long): FocusResult {
        val raw = result.scoreFine ?: result.score?.toFloat() ?: return result
        val prev = smoothBehaviorFine
        if (prev == null) {
            smoothBehaviorFine = raw
            lastSmoothBehaviorAt = now
            val fine = FocusEstimator.quantize(raw.coerceIn(0f, 100f))
            val score = fine.roundToInt().coerceIn(0, 100)
            return result.copy(
                scoreFine = fine,
                score = score,
                level = FocusEstimator.levelOf(score),
                trend = MetricTrend.STABLE
            )
        }
        val dt = if (lastSmoothBehaviorAt > 0L) (now - lastSmoothBehaviorAt).coerceAtLeast(0L) else 10_000L
        if (dt <= 0L) {
            val fine = FocusEstimator.quantize(prev.coerceIn(0f, 100f))
            val score = fine.roundToInt().coerceIn(0, 100)
            return result.copy(
                scoreFine = fine,
                score = score,
                level = FocusEstimator.levelOf(score),
                trend = MetricTrend.STABLE
            )
        }
        val alpha = (1.0 - exp(-dt.coerceAtMost(60_000L).toDouble() / EWMA_TAU_MS)).toFloat().coerceIn(0f, 0.85f)
        val next = prev + (raw - prev) * alpha
        val delta = next - prev
        smoothBehaviorFine = next
        lastSmoothBehaviorAt = now
        val fine = FocusEstimator.quantize(next.coerceIn(0f, 100f))
        val score = fine.roundToInt().coerceIn(0, 100)
        val trend = when {
            delta >= TREND_DELTA_SMOOTHED -> MetricTrend.RISING
            delta <= -TREND_DELTA_SMOOTHED -> MetricTrend.FALLING
            else -> MetricTrend.STABLE
        }
        return result.copy(scoreFine = fine, score = score, level = FocusEstimator.levelOf(score), trend = trend)
    }

    private fun smoothFatigue(result: FatigueResult, now: Long): FatigueResult {
        val raw = result.score ?: return result
        val prev = smoothFatigue
        if (prev == null) {
            smoothFatigue = raw.toFloat()
            lastSmoothFatigueAt = now
            return result
        }
        val dt = if (lastSmoothFatigueAt > 0L) (now - lastSmoothFatigueAt).coerceAtLeast(0L) else 10_000L
        if (dt <= 0L) {
            val rounded = prev.roundToInt().coerceIn(0, 100)
            return result.copy(score = rounded, level = FatigueEstimator.levelOf(rounded))
        }
        val alpha = (1.0 - exp(-dt.coerceAtMost(60_000L).toDouble() / EWMA_TAU_MS)).toFloat().coerceIn(0f, 0.85f)
        val next = prev + (raw - prev) * alpha
        smoothFatigue = next
        lastSmoothFatigueAt = now
        val rounded = next.roundToInt().coerceIn(0, 100)
        return result.copy(score = rounded, level = FatigueEstimator.levelOf(rounded))
    }

    private fun timeWeightedAvgHr(readings: List<HrReading>): Float? {
        val n = readings.size
        if (n == 0) return null
        if (n == 1) return readings[0].bpm.toFloat()
        var weightedSum = 0.0
        var totalWeight = 0.0
        for (i in 0 until n) {
            val dt: Double = when (i) {
                0 -> (readings[1].timestamp - readings[0].timestamp).coerceIn(1_000L, 10_000L).toDouble()
                n - 1 -> (readings[n - 1].timestamp - readings[n - 2].timestamp).coerceIn(1_000L, 10_000L).toDouble()
                else -> (readings[i + 1].timestamp - readings[i - 1].timestamp).coerceIn(1_000L, 20_000L) / 2.0
            }
            weightedSum += readings[i].bpm * dt
            totalWeight += dt
        }
        return if (totalWeight > 0.0) (weightedSum / totalWeight).toFloat() else {
            var sum = 0.0
            for (i in 0 until n) sum += readings[i].bpm
            (sum / n).toFloat()
        }
    }

    private fun computeHrTrend(recent: List<HrReading>): MetricTrend {
        val n = recent.size
        if (n < 4) return MetricTrend.STABLE
        val half = n / 2
        var firstSum = 0.0
        for (i in 0 until half) firstSum += recent[i].bpm
        var secondSum = 0.0
        for (i in half until n) secondSum += recent[i].bpm
        val diff = secondSum / (n - half) - firstSum / half
        return when {
            diff >= 3.0 -> MetricTrend.RISING
            diff <= -3.0 -> MetricTrend.FALLING
            else -> MetricTrend.STABLE
        }
    }

    companion object {
        const val STALE_MS = 30_000L
        const val CALIBRATION_MS = 180_000L
        const val MIN_CALIBRATION_SAMPLES = 10
        private const val MAX_RR_GAP_MS = 3_500L
        private const val LONG_RR_WINDOW_MS = 5 * 60_000L
        private const val LONG_RR_MIN_SPAN_MS = 285_000L
        private const val SHORT_HRV_WINDOW_MS = 60_000L
        private const val LONG_WINDOW_INTERVAL_MS = 30_000L
        /** 高运动门控阈值（运动强度 0..1，工程初筛参数，需按设备验证） */
        const val HIGH_MOTION_THRESHOLD = 0.6f
        private const val EWMA_TAU_MS = 15_000.0
        private const val TREND_DELTA_SMOOTHED = 0.5f
        /** 防御性窗口上限（正常 1–4Hz 读数远低于该值） */
        private const val MAX_HR_WINDOW_SAMPLES = 2_000
        private const val MAX_RR_WINDOW_SAMPLES = 4_000
        private const val MAX_LONG_RR_SAMPLES = 8_000
        private const val MAX_INVALID_TIMESTAMPS = 2_000
        /** 高运动时的共享无效结果（不可变，避免每 2 秒重复构造） */
        private val MOTION_INVALID_TIME_DOMAIN = HrvSpecCalculator.TimeDomain(
            valid = false,
            reason = "检测到高运动，暂停心理状态推断"
        )
        private val MOTION_INVALID_FREQUENCY = HrvSpecCalculator.FrequencyResult(
            valid = false,
            reason = "检测到高运动，暂停频域分析"
        )
        private const val EARLY_REFERENCE_WINDOW_MS = 5 * 60_000L
        private const val MAX_EARLY_REF_COUNT = 300
        private const val CUSUM_THRESHOLD = 4f
        private const val CUSUM_DRIFT = 0.5f
        private const val CUSUM_DISTRACTION_OFFSET = 0.35f
        private const val CUSUM_DISTRACTION_SCALE = 0.1875f
        private const val CUSUM_Z_CLAMP = 2.5f
        private const val CUSUM_MIN_PENALTY = 4f
        private const val CUSUM_MAX_PENALTY = 10f
        private const val MODEL_CONFIDENCE = 0.8f
    }
}

/**
 * 单侧 CUSUM 变点检测器：仅累计超过漂移阈值的正向偏移，单点尖峰不触发。
 */
class CusumDetector(
    private val threshold: Float = 4f,
    private val drift: Float = 0.5f
) {
    private var value: Float = 0f

    val isPositiveAlarm: Boolean
        get() = value >= threshold

    fun value(): Float = value

    fun update(x: Float): Boolean {
        value = (value + x - drift).coerceAtLeast(0f)
        return value >= threshold
    }

    fun reset() {
        value = 0f
    }
}

/**
 * 连续条件满足计数器：连续 N 次满足条件才触发，避免瞬时抖动误报。
 */
class SustainedCondition(private val requiredCount: Int) {
    private var count: Int = 0

    fun update(condition: Boolean): Boolean {
        if (condition) {
            count++
        } else {
            count = 0
        }
        return count >= requiredCount
    }

    fun reset() {
        count = 0
    }
}
