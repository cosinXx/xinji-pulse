package com.focusflow.app.core

import androidx.compose.runtime.MutableState
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * 心迹 PULSE 轻量运行时（V6.3「轻量新方法」）。
 *
 * 目标：用零依赖、零轮询、零唤醒、零 Context 持有的方式，为各模块提供可复用的流畅度工具：
 *  - [ValueDeduper] / [FloatDeduper]：状态去重，相同值不触发后续 UI / 副作用更新；
 *  - [AdaptiveThrottle]：自适应刷新节流器，按实际耗时自动放宽 / 收紧节流间隔；
 *  - [FrameBudget]：帧预算控制，限制每秒内可消耗的高成本工作量；
 *  - [LightweightTicker]：轻量后台任务节拍器，由已有事件回调（计时 tick、BLE 读数、帧回调等）驱动，
 *    自身不创建线程、定时器或唤醒源，错过多个周期只补一次、不追帧；
 *  - [runBackground]：一次性轻活（如 WorkManager 首次调度）放到共享低优先级守护线程。
 *
 * 约定：
 *  - 不持有 Context / View / Activity，避免泄漏；
 *  - 默认时钟使用 `System.nanoTime()` 单调递增，无需系统服务、可在纯 JVM 测试中运行；
 *  - 除 [FrameBudget] 与 [runBackground] 外均为单线程轻量对象，按 UI / 主线程使用即可。
 */
object PerformanceRuntime {

    /** 60Hz 一帧的近似时长（毫秒） */
    const val FRAME_16_MS: Long = 16L

    /** 30Hz 一帧的近似时长（毫秒），用于非关键刷新 */
    const val FRAME_33_MS: Long = 33L

    /** 1 秒（毫秒） */
    const val SECOND_MS: Long = 1000L

    /** 单调时钟（毫秒）。不依赖 Android 系统服务，也不受系统时间校准影响 */
    fun nowMs(): Long = System.nanoTime() / 1_000_000L

    /** 创建一个状态去重器；首次值与 [initial] 相同时视为未变化 */
    fun <T> deduper(initial: T? = null): ValueDeduper<T> = ValueDeduper(initial)

    /** 创建一个浮点状态去重器（带容差，适合心率 / 进度等高频小数） */
    fun floatDeduper(initial: Float = Float.NaN, epsilon: Float = 0.01f): FloatDeduper =
        FloatDeduper(initial, epsilon)

    /** 创建自适应刷新节流器：默认最小间隔 16ms，负载升高时自动放宽到最多 120ms */
    fun throttle(
        minIntervalMs: Long = FRAME_16_MS,
        maxIntervalMs: Long = 120L
    ): AdaptiveThrottle = AdaptiveThrottle(minIntervalMs, maxIntervalMs)

    /** 创建帧预算控制器：默认每秒最多消耗 6ms 的高成本工作 */
    fun frameBudget(budgetMsPerSecond: Long = 6L): FrameBudget = FrameBudget(budgetMsPerSecond)

    /** 创建轻量节拍器（不自带定时器，由调用方现有事件驱动） */
    fun ticker(intervalMs: Long): LightweightTicker = LightweightTicker(intervalMs)

    private val backgroundExecutor: Executor by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "pulse-light-bg").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }
    }

    /**
     * 将一次性轻活放到共享后台守护线程执行，绝不阻塞调用线程。
     * 仅用于无需结果回调、彼此独立的轻量任务（如启动阶段的 WorkManager 调度）；
     * 不使用 Handler 定时、不轮询、不持有 Context。
     */
    fun runBackground(task: () -> Unit) {
        try {
            backgroundExecutor.execute {
                try {
                    task()
                } catch (_: Throwable) {
                    // 后台轻活失败不影响主流程
                }
            }
        } catch (_: Throwable) {
            // 进程退出或执行器不可用时静默忽略，不影响主流程
        }
    }
}

/**
 * 通用状态去重器：相同值不重复放行。
 *
 * 典型用法：回调 / Flow 收集 / 传感器读数中先调用 [shouldUpdate]，返回 true 才写入 UI 状态，
 * 避免相同值反复触发重组或副作用。
 */
class ValueDeduper<T>(initial: T? = null) {
    private var last: T? = initial

    /** 当前已记录的值 */
    val current: T? get() = last

    /** 若 [value] 与上次不同则记录并返回 true；相同返回 false */
    fun shouldUpdate(value: T): Boolean {
        if (last == value) return false
        last = value
        return true
    }

    /** 重置去重基线（清空为 null） */
    fun reset() {
        last = null
    }
}

/**
 * 浮点状态去重器：变化幅度小于 [epsilon] 时视为未变化，过滤传感器 / 动画尾部的细微抖动。
 */
class FloatDeduper(
    initial: Float = Float.NaN,
    private val epsilon: Float = 0.01f
) {
    private var last: Float = initial

    /** 当前已记录的值 */
    val current: Float get() = last

    /** 若 [value] 与上次的差值达到 [epsilon]（或 NaN 状态改变）则记录并返回 true */
    fun shouldUpdate(value: Float): Boolean {
        val prev = last
        if (prev.isNaN() && value.isNaN()) return false
        if (!prev.isNaN() && !value.isNaN() && abs(value - prev) < epsilon) return false
        last = value
        return true
    }

    /** 重置为无基线状态 */
    fun reset() {
        last = Float.NaN
    }
}

/**
 * 自适应刷新节流器：非阻塞的时间门控，不创建定时器、不挂起协程。
 *
 * 用法：在已有的刷新回调（滚动、传感器、逐帧回调）中调用 [tryAcquire]，放行时才做绘制 / 计算；
 * 实际工作耗时通过 [reportCost] 上报后，间隔会自动放宽到高耗时场景，负载恢复后再缓慢收紧。
 * 允许极端并发下多放行一帧，换取零锁开销。
 */
class AdaptiveThrottle(
    minIntervalMs: Long = PerformanceRuntime.FRAME_16_MS,
    maxIntervalMs: Long = 120L,
    private val clock: () -> Long = { PerformanceRuntime.nowMs() }
) {
    private val minInterval = minIntervalMs.coerceAtLeast(0L)
    private val maxInterval = maxIntervalMs.coerceAtLeast(minInterval)

    @Volatile
    private var intervalMs: Long = minInterval

    @Volatile
    private var lastAtMs: Long = Long.MIN_VALUE

    /** 当前生效的节流间隔（毫秒） */
    val currentIntervalMs: Long get() = intervalMs

    /** 距离上次放行已满足当前间隔时返回 true，并记录本次放行时间 */
    fun tryAcquire(nowMs: Long = clock()): Boolean {
        val last = lastAtMs
        if (last != Long.MIN_VALUE) {
            val elapsed = nowMs - last
            if (elapsed >= 0L && elapsed < intervalMs) return false
        }
        lastAtMs = nowMs
        return true
    }

    /**
     * 上报一次放行后的实际耗时（毫秒）：
     * 耗时超过当前间隔时立刻放宽到 2 倍（封顶 [maxInterval]）；耗时很低时每次收紧 1ms，避免抖动。
     */
    fun reportCost(costMs: Long) {
        if (costMs <= 0L) return
        val current = intervalMs
        intervalMs = when {
            costMs > current -> {
                val target = if (costMs >= maxInterval / 2L) maxInterval else costMs * 2L
                target.coerceIn(minInterval, maxInterval)
            }
            costMs * 4L < current -> (current - 1L).coerceAtLeast(minInterval)
            else -> current
        }
    }

    /** 重置为初始最小间隔与未放行状态 */
    fun reset() {
        lastAtMs = Long.MIN_VALUE
        intervalMs = minInterval
    }
}

/**
 * 帧预算控制器：以 1 秒为滑动窗口限制高成本工作总量（如逐帧图表计算、复杂自绘），
 * 预算耗尽时调用方应跳过非关键工作，保证主线程留出渲染余量。线程安全。
 */
class FrameBudget(
    budgetMsPerSecond: Long = 6L,
    private val clock: () -> Long = { PerformanceRuntime.nowMs() }
) {
    private val budgetMs = budgetMsPerSecond.coerceAtLeast(1L)
    private var windowStartMs = Long.MIN_VALUE
    private var usedMs = 0L

    /** 尝试消费 [costMs] 毫秒预算；超出当前秒窗口预算时返回 false 且不扣减 */
    @Synchronized
    fun tryConsume(costMs: Long = 1L, nowMs: Long = clock()): Boolean {
        val cost = costMs.coerceAtLeast(0L)
        rollWindow(nowMs)
        if (usedMs + cost > budgetMs) return false
        usedMs += cost
        return true
    }

    /** 当前秒窗口剩余预算（毫秒） */
    @Synchronized
    fun remainingMs(nowMs: Long = clock()): Long {
        rollWindow(nowMs)
        return (budgetMs - usedMs).coerceAtLeast(0L)
    }

    /** 重置预算窗口 */
    @Synchronized
    fun reset() {
        windowStartMs = Long.MIN_VALUE
        usedMs = 0L
    }

    private fun rollWindow(nowMs: Long) {
        if (windowStartMs == Long.MIN_VALUE || nowMs - windowStartMs >= PerformanceRuntime.SECOND_MS) {
            windowStartMs = nowMs
            usedMs = 0L
        }
    }
}

/**
 * 轻量后台任务节拍器（不轮询、不唤醒）：
 *
 * 自身不启动线程 / 定时器，只提供时间门控；调用方在已有的事件回调里调用 [tick]，
 * 每满 [intervalMs] 只放行一次，错过多个周期也只补一次，避免恢复前台时集中补跑。
 * 适合节流「日期刷新、小组件同步、低频统计落库」等轻量后台任务。
 */
class LightweightTicker(
    intervalMs: Long,
    private val clock: () -> Long = { PerformanceRuntime.nowMs() }
) {
    private val interval = intervalMs.coerceAtLeast(0L)
    private var lastTickMs = Long.MIN_VALUE

    /** 到点返回 true 并记录本次节拍；未到点返回 false */
    fun tick(nowMs: Long = clock()): Boolean {
        val last = lastTickMs
        if (last != Long.MIN_VALUE) {
            val elapsed = nowMs - last
            if (elapsed >= 0L && elapsed < interval) return false
        }
        lastTickMs = nowMs
        return true
    }

    /** 距离下一次可放行还需等待的毫秒数（0 表示立即可放行） */
    fun remainingMs(nowMs: Long = clock()): Long {
        val last = lastTickMs
        if (last == Long.MIN_VALUE) return 0L
        return (interval - (nowMs - last)).coerceAtLeast(0L)
    }

    /** 重置节拍基准 */
    fun reset() {
        lastTickMs = Long.MIN_VALUE
    }
}

/**
 * Compose 状态去重写入：仅当值确实变化时才写入 [MutableState]，避免相同值触发 UI 更新。
 * 返回 true 表示发生了写入。
 */
fun <T> MutableState<T>.setIfChanged(value: T): Boolean {
    if (this.value == value) return false
    this.value = value
    return true
}
