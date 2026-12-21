package com.focusflow.app.algorithms

import com.focusflow.app.data.db.HeartRateSampleEntity
import com.focusflow.app.data.prefs.UserPreferences
import com.focusflow.app.data.repository.HealthRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * 个人基线管理器（v5.1 升级）：
 *  - 21 天滚动时间窗，避免数月前旧数据永久锁死基线；
 *  - 按会话分组剔除前 2 分钟佩戴/坐下过渡段；
 *  - 稳健 Median/MAD 计算 HRV 基线与几何均值 lnRMSSD；
 *  - Mutex 并发锁防止并发重算竞争；
 *  - 与已有基线按样本量加权平滑融合，避免单次异常会话导致基线跳变。
 */
class BaselineManager(
    private val prefs: UserPreferences,
    private val healthRepository: HealthRepository
) {
    private val recomputeMutex = Mutex()

    suspend fun current(): BaselineProfile {
        val p = prefs.flow.first()
        return BaselineProfile(
            restingHr = p.baselineRestingHr,
            hrvRmssd = p.baselineHrvRmssd,
            sampleCount = p.baselineSampleCount,
            updatedAt = p.baselineUpdatedAt,
            hrMad = p.baselineHrMad,
            hrvMad = p.baselineHrvMad,
            lnRmssd = p.baselineLnRmssd,
            sdnn = p.baselineSdnn,
            isProvisional = p.baselineSampleCount in 1 until BaselineCalculator.MIN_SAMPLES
        )
    }

    suspend fun recompute(now: Long = System.currentTimeMillis()): BaselineProfile = recomputeMutex.withLock {
        val existing = current()
        val since = now - ROLLING_WINDOW_MS
        val hrSamples = healthRepository.hrBetween(since, now)
        val metricSamples = healthRepository.metricsBetween(since, now)

        // 按会话分组，剔除每个会话前 2 分钟过渡段（佩戴适应/刚坐下）
        val sessionStartMap = HashMap<Long, Long>()
        for (s in hrSamples) {
            val sid = s.sessionId ?: continue
            val prev = sessionStartMap[sid]
            if (prev == null || s.timestamp < prev) {
                sessionStartMap[sid] = s.timestamp
            }
        }

        val filteredHr = hrSamples.filter { s ->
            val sid = s.sessionId
            if (sid == null) {
                true
            } else {
                val start = sessionStartMap[sid] ?: s.timestamp
                s.timestamp - start >= WARMUP_EXCLUDE_MS
            }
        }

        val readings = filteredHr.map { s ->
            s.toReading()
        }

        val computed = BaselineCalculator.compute(readings, now)

        // 过滤过渡段后的有效 HRV 样本，计算稳健中位数与几何均值 lnRMSSD
        val validHrv = metricSamples.mapNotNull { m ->
            val sid = m.sessionId
            val inWarmup = sid != null && (m.timestamp - (sessionStartMap[sid] ?: m.timestamp)) < WARMUP_EXCLUDE_MS
            if (inWarmup) null else m.hrvRmssd?.takeIf { it.isFinite() && it > 0f }
        }

        // 与已有成熟基线按样本量加权平滑融合（避免单次异常会话导致基线跳变）
        val existingHr = existing.restingHr
        val finalProfile = if (computed.restingHr == null) {
            computed
        } else {
            val hrvRmssd = if (validHrv.isNotEmpty()) {
                medianOf(validHrv)
            } else computed.hrvRmssd

            val hrvMad = if (validHrv.size >= 5) {
                val med = medianOf(validHrv)
                medianOf(validHrv.map { abs(it - med) })
            } else computed.hrvMad

            val lnRmssd = if (validHrv.isNotEmpty()) {
                val meanLn = validHrv.map { ln(it.toDouble()) }.average()
                exp(meanLn).toFloat()
            } else computed.lnRmssd

            val merged = computed.copy(
                hrvRmssd = hrvRmssd,
                hrvMad = hrvMad,
                lnRmssd = lnRmssd
            )

            if (existingHr != null && existing.sampleCount >= BaselineCalculator.MIN_SAMPLES) {
                val oldWeight = existing.sampleCount.coerceAtMost(300).toFloat()
                val newWeight = merged.sampleCount.coerceAtMost(300).toFloat()
                val totalW = oldWeight + newWeight
                val blendedHr = (existingHr * oldWeight + computed.restingHr * newWeight) / totalW
                val blendedRmssd = if (existing.hrvRmssd != null && merged.hrvRmssd != null) {
                    (existing.hrvRmssd * oldWeight + merged.hrvRmssd * newWeight) / totalW
                } else merged.hrvRmssd ?: existing.hrvRmssd
                val blendedLn = if (existing.lnRmssd != null && merged.lnRmssd != null) {
                    (existing.lnRmssd * oldWeight + merged.lnRmssd * newWeight) / totalW
                } else merged.lnRmssd ?: existing.lnRmssd
                val blendedSdnn = if (existing.sdnn != null && merged.sdnn != null) {
                    (existing.sdnn * oldWeight + merged.sdnn * newWeight) / totalW
                } else merged.sdnn ?: existing.sdnn
                merged.copy(
                    restingHr = blendedHr,
                    hrvRmssd = blendedRmssd,
                    lnRmssd = blendedLn,
                    sdnn = blendedSdnn
                )
            } else {
                merged
            }
        }

        prefs.setBaseline(
            restingHr = finalProfile.restingHr,
            hrvRmssd = finalProfile.hrvRmssd,
            sampleCount = finalProfile.sampleCount,
            updatedAt = finalProfile.updatedAt,
            lnRmssd = finalProfile.lnRmssd,
            sdnn = finalProfile.sdnn,
            hrMad = finalProfile.hrMad,
            hrvMad = finalProfile.hrvMad
        )
        finalProfile
    }

    /** 已采集的规范静息基线会话（按时间顺序，最多 MAX_SESSIONS 次） */
    suspend fun restingSessions(): List<RestingBaselineSession> {
        val p = prefs.flow.first()
        return RestingBaselineCodec.decode(p.restingBaselineSessions)
    }

    /** 规范个人静息基线：需 ≥3 次独立 5 分钟静息会话，不足返回 null */
    suspend fun personalBaseline(): PersonalBaseline? =
        PersonalBaseline.fromRestingSessions(restingSessions())

    /** 追加一次 5 分钟静息会话并持久化，返回最新的规范个人基线 */
    suspend fun appendRestingSession(session: RestingBaselineSession): PersonalBaseline? =
        recomputeMutex.withLock {
            val current = RestingBaselineCodec.decode(prefs.flow.first().restingBaselineSessions)
            val updated = (current + session).takeLast(RestingBaselineCodec.MAX_SESSIONS)
            prefs.setRestingBaselineSessions(RestingBaselineCodec.encode(updated))
            PersonalBaseline.fromRestingSessions(updated)
        }

    suspend fun refreshIfStale(now: Long = System.currentTimeMillis()): BaselineProfile {
        val existing = current()
        if (existing.updatedAt > 0L && now - existing.updatedAt < STALE_MS) {
            return existing
        }
        return recompute(now)
    }

    fun recomputeAsync() {
        // 由调用方在协程作用域中调用 recompute()；保留兼容入口
    }

    private fun HeartRateSampleEntity.toReading(): HrReading = HrReading(
        timestamp = timestamp,
        bpm = bpm,
        // 历史采样落库时 RR 以逗号分隔保存，基线重算必须还原真实 RR，否则基线永远缺 HRV
        rrIntervalsMs = rrIntervalsMs?.split(',')
            ?.mapNotNull { it.trim().toFloatOrNull() }
            ?: emptyList(),
        contactDetected = contactDetected
    )

    private fun medianOf(values: List<Float>): Float {
        val sorted = values.sorted()
        val m = sorted.size
        return if (m % 2 == 1) sorted[m / 2] else (sorted[m / 2 - 1] + sorted[m / 2]) / 2f
    }

    companion object {
        /** 21 天滚动时间窗 */
        const val ROLLING_WINDOW_MS = 21L * 24L * 3600L * 1000L

        /** 剔除每个会话前 2 分钟过渡段 */
        const val WARMUP_EXCLUDE_MS = 120_000L

        /** 基线过期重算间隔（6 小时） */
        const val STALE_MS = 6L * 3600L * 1000L
    }
}
