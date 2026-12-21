package com.focusflow.app.timer

import android.content.Context
import android.os.SystemClock
import com.focusflow.app.FocusFlowApp
import com.focusflow.app.alerts.AlertEngine
import com.focusflow.app.alerts.AlertKind
import com.focusflow.app.alerts.CountdownAlarmScheduler
import com.focusflow.app.alerts.CountdownAlertDispatcher
import com.focusflow.app.data.db.TimerRecordEntity
import com.focusflow.app.data.repository.TimerRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * 计时状态持久化：正向计时 / 倒计时 / 番茄钟都保存「时间戳 + 累计值」，
 * 计时进度永远由系统时间差计算，不依赖页面刷新次数；锁屏、切页、进程重建后可恢复。
 */
class TimerStateStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("timer_state", Context.MODE_PRIVATE)

    data class StopwatchSnapshot(
        val running: Boolean,
        val accumulatedMs: Long,
        val startedAt: Long,
        val resumedAt: Long,
        val label: String
    )

    fun loadStopwatch(): StopwatchSnapshot? {
        val raw = prefs.getString(KEY_STOPWATCH, null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            StopwatchSnapshot(
                running = o.optBoolean("running", false),
                accumulatedMs = o.optLong("accumulatedMs", 0L),
                startedAt = o.optLong("startedAt", 0L),
                resumedAt = o.optLong("resumedAt", 0L),
                label = o.optString("label", "正向计时")
            )
        }.getOrNull()
    }

    fun saveStopwatch(state: StopwatchEngine.State) {
        val o = JSONObject().apply {
            put("running", state.running)
            put("accumulatedMs", state.accumulatedMs)
            put("startedAt", state.startedAt)
            put("resumedAt", state.resumedAt)
            put("label", state.label)
        }
        prefs.edit().putString(KEY_STOPWATCH, o.toString()).apply()
    }

    fun clearStopwatch() {
        prefs.edit().remove(KEY_STOPWATCH).apply()
    }

    fun loadCountdowns(): List<CountdownTimer> = synchronized(lock) { loadCountdownsLocked() }

    private fun loadCountdownsLocked(): List<CountdownTimer> {
        val raw = prefs.getString(KEY_COUNTDOWNS, null) ?: return emptyList()
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optLong("id", 0L)
                val targetMs = o.optLong("targetMs", 0L)
                if (id <= 0L || targetMs <= 0L) return@mapNotNull null
                val running = o.optBoolean("running", false)
                val hasAnchor = o.has("endAtWall") || o.has("endAtElapsed") || o.has("remainingMs")
                val remaining: Long
                val endAtWall: Long
                val endAtElapsed: Long
                if (hasAnchor) {
                    remaining = o.optLong("remainingMs", targetMs).coerceIn(0L, targetMs)
                    endAtWall = o.optLong("endAtWall", 0L)
                    endAtElapsed = o.optLong("endAtElapsed", 0L)
                } else {
                    // 兼容旧版本数据：accumulatedMs + resumedAt
                    val accumulated = o.optLong("accumulatedMs", 0L)
                    val resumedAt = o.optLong("resumedAt", 0L)
                    val elapsed = accumulated +
                        if (running && resumedAt > 0L) (nowWall - resumedAt).coerceAtLeast(0L) else 0L
                    remaining = (targetMs - elapsed).coerceIn(0L, targetMs)
                    if (running && remaining > 0L) {
                        endAtWall = nowWall + remaining
                        endAtElapsed = nowElapsed + remaining
                    } else {
                        endAtWall = 0L
                        endAtElapsed = 0L
                    }
                }
                CountdownTimer(
                    id = id,
                    label = o.optString("label", "倒计时"),
                    targetMs = targetMs,
                    createdAt = o.optLong("createdAt", nowWall),
                    running = running,
                    remainingMs = remaining,
                    endAtWall = endAtWall,
                    endAtElapsed = endAtElapsed,
                    finished = o.optBoolean("finished", false),
                    alerted = o.optBoolean("alerted", false)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveCountdowns(list: List<CountdownTimer>) = synchronized(lock) {
        saveCountdownsLocked(list, sync = false)
    }

    private fun saveCountdownsLocked(list: List<CountdownTimer>, sync: Boolean) {
        val finishedIds = loadFinishedIdsLocked()
        // 已被认领（已提醒）的倒计时不再写回，避免并发下复活重复提醒
        val filtered = list.filter { !it.finished && it.id !in finishedIds }
        val editor = prefs.edit().putString(KEY_COUNTDOWNS, serializeCountdowns(filtered))
        if (sync) editor.commit() else editor.apply()
    }

    private fun serializeCountdowns(list: List<CountdownTimer>): String {
        val arr = JSONArray()
        for (t in list) {
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("label", t.label)
                    put("targetMs", t.targetMs)
                    put("createdAt", t.createdAt)
                    put("running", t.running)
                    put("remainingMs", t.remainingMs)
                    put("endAtWall", t.endAtWall)
                    put("endAtElapsed", t.endAtElapsed)
                    put("finished", t.finished)
                    put("alerted", t.alerted)
                }
            )
        }
        return arr.toString()
    }

    /**
     * 原子认领一个已到期倒计时：从持久化列表移除并写入 finished 标记（同步落盘）。
     * 只有首个调用者返回非空，确保同一倒计时只结束一次、只提醒一次。
     */
    fun claimFinishedTimer(id: Long, nowWall: Long, nowElapsed: Long): CountdownTimer? =
        synchronized(lock) {
            val finishedIds = loadFinishedIdsLocked()
            if (id in finishedIds) return null
            val list = loadCountdownsLocked().toMutableList()
            val index = list.indexOfFirst { it.id == id }
            if (index < 0) return null
            val timer = list[index]
            if (timer.finished) return null
            if (timer.remainingAt(nowWall, nowElapsed) > 0L) return null
            list.removeAt(index)
            val updatedIds = (finishedIds + id).takeLast(MAX_FINISHED_IDS)
            prefs.edit()
                .putString(KEY_COUNTDOWNS, serializeCountdowns(list))
                .putString(KEY_FINISHED_IDS, JSONArray(updatedIds).toString())
                .commit()
            timer.copy(running = false, remainingMs = 0L, finished = true, alerted = true)
        }

    fun isCountdownFinished(id: Long): Boolean = synchronized(lock) { id in loadFinishedIdsLocked() }

    private fun loadFinishedIdsLocked(): List<Long> {
        val raw = prefs.getString(KEY_FINISHED_IDS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> arr.optLong(i).takeIf { it > 0L } }
        }.getOrDefault(emptyList())
    }

    fun loadPomodoro(): PomodoroState? {
        val raw = prefs.getString(KEY_POMODORO, null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            val c = o.optJSONObject("config")
            val config = PomodoroConfig(
                focusMin = c?.optInt("focusMin", 25) ?: 25,
                shortBreakMin = c?.optInt("shortBreakMin", 5) ?: 5,
                longBreakMin = c?.optInt("longBreakMin", 15) ?: 15,
                cyclesBeforeLongBreak = c?.optInt("cycles", 4) ?: 4,
                autoAdvance = c?.optBoolean("autoAdvance", true) ?: true
            )
            PomodoroState(
                phase = runCatching { PomodoroPhase.valueOf(o.optString("phase", "FOCUS")) }
                    .getOrDefault(PomodoroPhase.FOCUS),
                cycle = o.optInt("cycle", 0),
                running = o.optBoolean("running", false),
                accumulatedMs = o.optLong("accumulatedMs", 0L),
                resumedAt = o.optLong("resumedAt", 0L),
                config = config,
                startedAt = o.optLong("startedAt", 0L)
            )
        }.getOrNull()
    }

    fun savePomodoro(state: PomodoroState) {
        val o = JSONObject().apply {
            put("phase", state.phase.name)
            put("cycle", state.cycle)
            put("running", state.running)
            put("accumulatedMs", state.accumulatedMs)
            put("resumedAt", state.resumedAt)
            put("startedAt", state.startedAt)
            put(
                "config",
                JSONObject().apply {
                    put("focusMin", state.config.focusMin)
                    put("shortBreakMin", state.config.shortBreakMin)
                    put("longBreakMin", state.config.longBreakMin)
                    put("cycles", state.config.cyclesBeforeLongBreak)
                    put("autoAdvance", state.config.autoAdvance)
                }
            )
        }
        prefs.edit().putString(KEY_POMODORO, o.toString()).apply()
    }

    companion object {
        private const val KEY_STOPWATCH = "stopwatch"
        private const val KEY_COUNTDOWNS = "countdowns"
        private const val KEY_FINISHED_IDS = "countdown_finished_ids"
        private const val KEY_POMODORO = "pomodoro"
        private const val MAX_FINISHED_IDS = 100

        /** 同一进程内引擎与 AlarmReceiver 共用同一把锁，保证认领 / 写回互斥 */
        private val lock = Any()
    }
}

/** 独立正向计时（Time Studio）：基于时间戳，支持后台计时、进程恢复与自动保存历史记录 */
class StopwatchEngine(
    private val repository: TimerRepository,
    private val store: TimerStateStore
) {

    data class State(
        val running: Boolean = false,
        val accumulatedMs: Long = 0L,
        val startedAt: Long = 0L,
        val resumedAt: Long = 0L,
        val label: String = "正向计时"
    ) {
        fun elapsedMs(now: Long): Long =
            accumulatedMs + if (running && resumedAt > 0) (now - resumedAt).coerceAtLeast(0) else 0L
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        // 进程重建后恢复正向计时：若上次退出时仍在运行，恢复为「已暂停」，
        // 避免应用退出后计时在后台一直继续。
        store.loadStopwatch()?.let { snap ->
            val now = System.currentTimeMillis()
            val pausedAccumulated = if (snap.running && snap.resumedAt > 0L) {
                snap.accumulatedMs + (now - snap.resumedAt).coerceAtLeast(0L)
            } else {
                snap.accumulatedMs
            }
            _state.value = State(
                running = false,
                accumulatedMs = pausedAccumulated,
                startedAt = snap.startedAt,
                resumedAt = 0L,
                label = snap.label
            )
            if (snap.running) store.saveStopwatch(_state.value)
        }
    }

    fun start() {
        val s = _state.value
        if (s.running) return
        val now = System.currentTimeMillis()
        _state.value = if (s.accumulatedMs == 0L && s.startedAt == 0L) {
            s.copy(running = true, startedAt = now, resumedAt = now)
        } else {
            s.copy(running = true, resumedAt = now)
        }
        store.saveStopwatch(_state.value)
    }

    fun pause() {
        val s = _state.value
        if (!s.running) return
        val now = System.currentTimeMillis()
        _state.value = s.copy(
            running = false,
            accumulatedMs = s.elapsedMs(now),
            resumedAt = 0L
        )
        store.saveStopwatch(_state.value)
    }

    fun reset() {
        _state.value = State()
        store.clearStopwatch()
    }

    /** 结束并保存本次正向计时记录，返回保存的记录 */
    fun finishAndSave(): TimerRecordEntity? {
        val s = _state.value
        val now = System.currentTimeMillis()
        val elapsed = s.elapsedMs(now)
        if (elapsed < 1000L) {
            reset()
            return null
        }
        val record = TimerRecordEntity(
            type = "stopwatch",
            label = s.label,
            targetDurationMs = null,
            elapsedMs = elapsed,
            startedAt = if (s.startedAt > 0) s.startedAt else now - elapsed,
            endedAt = now,
            completed = true
        )
        scope.launch { runCatching { repository.insertTimerRecord(record) } }
        reset()
        return record
    }
}

/** 当前时钟快照：wall 用于展示与持久化，elapsedRealtime 用于单调计时 */
fun currentClock(): CountdownMath.Clock =
    CountdownMath.Clock(System.currentTimeMillis(), SystemClock.elapsedRealtime())

/**
 * 倒计时数据模型（支持多个同时运行）。
 * 运行中持久化 endAtWall + endAtElapsed 锚点，暂停时保存剩余毫秒数。
 */
data class CountdownTimer(
    val id: Long,
    val label: String,
    val targetMs: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val running: Boolean = true,
    /** 暂停时保存的剩余毫秒数（运行中为上次已知剩余量） */
    val remainingMs: Long = targetMs,
    val endAtWall: Long = 0L,
    val endAtElapsed: Long = 0L,
    val finished: Boolean = false,
    val alerted: Boolean = false
) {
    fun remainingAt(nowWall: Long, nowElapsed: Long): Long = CountdownMath.remainingMs(
        targetMs = targetMs,
        endAtWall = endAtWall,
        endAtElapsed = endAtElapsed,
        nowWall = nowWall,
        nowElapsed = nowElapsed,
        running = running,
        pausedRemainingMs = remainingMs
    )

    fun remainingAt(clock: CountdownMath.Clock): Long = remainingAt(clock.wallMs, clock.elapsedRealtimeMs)

    fun elapsedAt(nowWall: Long, nowElapsed: Long): Long =
        (targetMs.coerceAtLeast(0L) - remainingAt(nowWall, nowElapsed)).coerceAtLeast(0L)

    fun progressAt(nowWall: Long, nowElapsed: Long): Float =
        CountdownMath.progress(targetMs, remainingAt(nowWall, nowElapsed))

    fun isExpiredAt(nowWall: Long, nowElapsed: Long): Boolean =
        running && !finished && remainingAt(nowWall, nowElapsed) <= 0L
}

/**
 * 倒计时引擎：多计时器管理 + 持久化恢复 + AlarmManager 调度 + 结束提醒（幂等）+ 历史记录。
 * 计时进度由持久化锚点 + 系统单调时钟计算，不依赖界面刷新次数；锁屏/后台/进程重建后恢复。
 */
class CountdownEngine(
    private val context: Context,
    private val repository: TimerRepository,
    private val store: TimerStateStore,
    private val alertEngine: AlertEngine
) {
    private val _timers = MutableStateFlow<List<CountdownTimer>>(emptyList())
    val timers: StateFlow<List<CountdownTimer>> = _timers.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val idGen = AtomicLong(System.currentTimeMillis())
    /** 计时器列表变化时唤醒到期监测协程，避免无计时器时 4Hz 空转轮询 */
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    init {
        // 恢复未完成的倒计时：过期的立即结束并提醒一次，未过期的重新登记系统闹钟
        val restored = store.loadCountdowns().filter { !it.finished }
        if (restored.isNotEmpty()) {
            _timers.value = restored
            restored.maxOfOrNull { it.id }?.let { maxId ->
                if (maxId > idGen.get()) idGen.set(maxId)
            }
            val nowWall = System.currentTimeMillis()
            val nowElapsed = SystemClock.elapsedRealtime()
            restored.forEach { timer ->
                if (!timer.running) return@forEach
                if (timer.remainingAt(nowWall, nowElapsed) <= 0L) {
                    scope.launch { runCatching { finishTimer(timer.id) } }
                } else {
                    CountdownAlarmScheduler.schedule(context, timer, nowWall, nowElapsed)
                }
            }
        }
        scope.launch { monitorLoop() }
    }

    /** 事件驱动到期监测：只在最近一个运行中计时器到期前唤醒，无运行中计时器时挂起等待 */
    private suspend fun monitorLoop() {
        while (true) {
            val nowWall = System.currentTimeMillis()
            val nowElapsed = SystemClock.elapsedRealtime()
            var minRemaining: Long? = null
            for (timer in _timers.value) {
                if (!timer.running || timer.finished) continue
                val remaining = timer.remainingAt(nowWall, nowElapsed)
                if (remaining <= 0L) {
                    minRemaining = 0L
                    break
                }
                if (minRemaining == null || remaining < minRemaining) minRemaining = remaining
            }
            if (minRemaining == null) {
                wakeSignal.receive()
                continue
            }
            if (minRemaining <= 0L) {
                runCatching { checkFinished() }
                delay(50)
            } else {
                val waitMs = minRemaining.coerceIn(50L, 60_000L)
                withTimeoutOrNull(waitMs) { wakeSignal.receive() }
                runCatching { checkFinished() }
            }
        }
    }

    private fun persist() {
        store.saveCountdowns(_timers.value)
    }

    fun addTimer(label: String, targetMs: Long) {
        if (targetMs <= 0L) return
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val anchor = CountdownMath.anchor(targetMs, targetMs, nowWall, nowElapsed)
        val timer = CountdownTimer(
            id = idGen.incrementAndGet(),
            label = label.ifBlank { "倒计时" },
            targetMs = targetMs,
            createdAt = nowWall,
            running = true,
            remainingMs = targetMs,
            endAtWall = anchor.endAtWall,
            endAtElapsed = anchor.endAtElapsed
        )
        _timers.update { it + timer }
        persist()
        wakeSignal.trySend(Unit)
        CountdownAlarmScheduler.schedule(context, timer, nowWall, nowElapsed)
    }

    fun pause(id: Long) {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val target = _timers.value.firstOrNull { it.id == id } ?: return
        if (!target.running || target.finished) return
        val remaining = target.remainingAt(nowWall, nowElapsed)
        if (remaining <= 0L) {
            scope.launch { runCatching { finishTimer(id) } }
            return
        }
        val updated = target.copy(
            running = false,
            remainingMs = remaining,
            endAtWall = 0L,
            endAtElapsed = 0L
        )
        _timers.update { list -> list.map { if (it.id == id) updated else it } }
        persist()
        wakeSignal.trySend(Unit)
        CountdownAlarmScheduler.cancel(context, id)
    }

    fun resume(id: Long) {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val target = _timers.value.firstOrNull { it.id == id } ?: return
        if (target.running || target.finished) return
        val remaining = target.remainingMs.coerceIn(0L, target.targetMs)
        if (remaining <= 0L) {
            scope.launch { runCatching { finishTimer(id) } }
            return
        }
        val anchor = CountdownMath.anchor(target.targetMs, remaining, nowWall, nowElapsed)
        val updated = target.copy(
            running = true,
            remainingMs = remaining,
            endAtWall = anchor.endAtWall,
            endAtElapsed = anchor.endAtElapsed
        )
        _timers.update { list -> list.map { if (it.id == id) updated else it } }
        persist()
        wakeSignal.trySend(Unit)
        CountdownAlarmScheduler.schedule(context, updated, nowWall, nowElapsed)
    }

    /** 取消（删除）倒计时，保存为未完成记录 */
    fun cancel(id: Long) {
        val timer = _timers.value.firstOrNull { it.id == id } ?: return
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        _timers.update { list -> list.filterNot { it.id == id } }
        persist()
        wakeSignal.trySend(Unit)
        CountdownAlarmScheduler.cancel(context, id)
        val elapsed = timer.elapsedAt(nowWall, nowElapsed)
        scope.launch {
            runCatching {
                repository.insertTimerRecord(
                    TimerRecordEntity(
                        type = "countdown",
                        label = timer.label,
                        targetDurationMs = timer.targetMs,
                        elapsedMs = elapsed,
                        startedAt = timer.createdAt,
                        endedAt = nowWall,
                        completed = false
                    )
                )
            }
        }
    }

    /** AlarmReceiver 已在后台认领并提醒该倒计时：同步移除内存中的卡片 */
    fun onTimerClaimedExternally(id: Long) {
        _timers.update { list -> list.filterNot { it.id == id } }
        wakeSignal.trySend(Unit)
    }

    private suspend fun checkFinished() {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val expired = _timers.value.filter { it.isExpiredAt(nowWall, nowElapsed) }
        if (expired.isEmpty()) return
        for (timer in expired) {
            runCatching { finishTimer(timer.id) }
        }
    }

    private suspend fun finishTimer(id: Long): CountdownTimer? {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        // 原子认领：若 AlarmReceiver 已先处理则返回 null，直接同步内存状态即可
        val claimed = store.claimFinishedTimer(id, nowWall, nowElapsed) ?: run {
            _timers.update { list -> list.filterNot { it.id == id } }
            return null
        }
        _timers.update { list -> list.filterNot { it.id == id } }
        CountdownAlarmScheduler.cancel(context, claimed.id)
        runCatching {
            repository.insertTimerRecord(
                TimerRecordEntity(
                    type = "countdown",
                    label = claimed.label,
                    targetDurationMs = claimed.targetMs,
                    elapsedMs = claimed.targetMs,
                    startedAt = claimed.createdAt,
                    endedAt = nowWall,
                    completed = true
                )
            )
        }
        val container = (context.applicationContext as? FocusFlowApp)?.container
        runCatching {
            CountdownAlertDispatcher.dispatch(context, container, alertEngine, claimed.label)
        }
        return claimed
    }
}

enum class PomodoroPhase(val label: String) {
    FOCUS("专注"),
    SHORT_BREAK("短休息"),
    LONG_BREAK("长休息")
}

data class PomodoroConfig(
    val focusMin: Int = 25,
    val shortBreakMin: Int = 5,
    val longBreakMin: Int = 15,
    val cyclesBeforeLongBreak: Int = 4,
    val autoAdvance: Boolean = true
)

data class PomodoroState(
    val phase: PomodoroPhase = PomodoroPhase.FOCUS,
    /** 当前循环中已完成的专注阶段数（0..cyclesBeforeLongBreak-1） */
    val cycle: Int = 0,
    val running: Boolean = false,
    val accumulatedMs: Long = 0L,
    val resumedAt: Long = 0L,
    val config: PomodoroConfig = PomodoroConfig(),
    val startedAt: Long = 0L
) {
    fun phaseDurationMs(): Long = when (phase) {
        PomodoroPhase.FOCUS -> config.focusMin * 60_000L
        PomodoroPhase.SHORT_BREAK -> config.shortBreakMin * 60_000L
        PomodoroPhase.LONG_BREAK -> config.longBreakMin * 60_000L
    }

    fun elapsedMs(now: Long): Long =
        accumulatedMs + if (running && resumedAt > 0) (now - resumedAt).coerceAtLeast(0L) else 0L

    fun remainingMs(now: Long): Long = (phaseDurationMs() - elapsedMs(now)).coerceAtLeast(0L)

    fun progress(now: Long): Float =
        if (phaseDurationMs() <= 0) 0f else (elapsedMs(now).toFloat() / phaseDurationMs()).coerceIn(0f, 1f)
}

/**
 * 番茄钟引擎：自定义专注 / 短休息 / 长休息 / 循环次数，自动进入下一阶段、可跳过休息，
 * 状态持久化，锁屏/进程重建后按真实时间戳恢复。
 */
class PomodoroEngine(
    private val repository: TimerRepository,
    private val store: TimerStateStore,
    private val alertEngine: AlertEngine
) {
    private val _state = MutableStateFlow(PomodoroState())
    val state: StateFlow<PomodoroState> = _state.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** 状态变化时唤醒阶段监测协程，未运行时完全挂起、不空转轮询 */
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    init {
        store.loadPomodoro()?.let { restored ->
            if (restored.running) {
                // 应用退出后恢复时自动暂停，不继续后台跑番茄钟
                val now = System.currentTimeMillis()
                val paused = restored.copy(
                    running = false,
                    accumulatedMs = restored.elapsedMs(now),
                    resumedAt = 0L
                )
                _state.value = paused
                store.savePomodoro(paused)
            } else {
                _state.value = restored
            }
        }
        scope.launch { monitorLoop() }
    }

    /** 事件驱动阶段结束监测：仅在运行中按剩余时长定时唤醒 */
    private suspend fun monitorLoop() {
        while (true) {
            val s = _state.value
            if (!s.running) {
                wakeSignal.receive()
                continue
            }
            val remaining = s.remainingMs(System.currentTimeMillis())
            if (remaining <= 0L) {
                runCatching { checkPhaseEnd() }
                delay(100)
            } else {
                val waitMs = remaining.coerceIn(50L, 60_000L)
                withTimeoutOrNull(waitMs) { wakeSignal.receive() }
                runCatching { checkPhaseEnd() }
            }
        }
    }

    private fun persist() {
        store.savePomodoro(_state.value)
    }

    fun start() {
        val s = _state.value
        if (s.running) return
        val now = System.currentTimeMillis()
        _state.value = s.copy(
            running = true,
            resumedAt = now,
            startedAt = if (s.startedAt > 0) s.startedAt else now
        )
        persist()
        wakeSignal.trySend(Unit)
    }

    fun pause() {
        val s = _state.value
        if (!s.running) return
        val now = System.currentTimeMillis()
        _state.value = s.copy(
            running = false,
            accumulatedMs = s.elapsedMs(now),
            resumedAt = 0L
        )
        persist()
        wakeSignal.trySend(Unit)
    }

    fun reset() {
        val config = _state.value.config
        _state.value = PomodoroState(config = config)
        persist()
        wakeSignal.trySend(Unit)
    }

    fun updateConfig(config: PomodoroConfig) {
        val s = _state.value
        val safe = config.copy(
            focusMin = config.focusMin.coerceIn(1, 180),
            shortBreakMin = config.shortBreakMin.coerceIn(1, 60),
            longBreakMin = config.longBreakMin.coerceIn(1, 120),
            cyclesBeforeLongBreak = config.cyclesBeforeLongBreak.coerceIn(1, 12)
        )
        _state.value = if (s.running) {
            s.copy(config = safe)
        } else {
            // 未运行时应用新配置并回到当前阶段起点
            s.copy(config = safe, accumulatedMs = 0L, resumedAt = 0L, startedAt = 0L)
        }
        persist()
        wakeSignal.trySend(Unit)
    }

    /** 跳过当前阶段（通常用于跳过休息）；专注阶段也可跳过，但不会记为完成 */
    fun skipPhase() {
        val s = _state.value
        val now = System.currentTimeMillis()
        val wasRunning = s.running
        if (s.phase == PomodoroPhase.FOCUS) {
            // 跳过专注：直接进入休息，不增加完成循环计数
            val next = if (s.cycle + 1 >= s.config.cyclesBeforeLongBreak) {
                PomodoroPhase.LONG_BREAK
            } else {
                PomodoroPhase.SHORT_BREAK
            }
            _state.value = s.copy(
                phase = next,
                running = wasRunning,
                accumulatedMs = 0L,
                resumedAt = if (wasRunning) now else 0L,
                startedAt = if (wasRunning) now else 0L
            )
        } else {
            _state.value = s.copy(
                phase = PomodoroPhase.FOCUS,
                running = wasRunning,
                accumulatedMs = 0L,
                resumedAt = if (wasRunning) now else 0L,
                startedAt = if (wasRunning) now else 0L
            )
        }
        persist()
        wakeSignal.trySend(Unit)
    }

    private suspend fun checkPhaseEnd() {
        val s = _state.value
        if (!s.running) return
        val now = System.currentTimeMillis()
        if (s.remainingMs(now) > 0L) return
        completePhase(s, now)
    }

    private suspend fun completePhase(s: PomodoroState, now: Long) {
        val duration = s.phaseDurationMs()
        val phaseLabel = s.phase.label
        runCatching {
            repository.insertTimerRecord(
                TimerRecordEntity(
                    type = "pomodoro",
                    label = phaseLabel,
                    targetDurationMs = duration,
                    elapsedMs = duration,
                    startedAt = if (s.startedAt > 0) s.startedAt else now - duration,
                    endedAt = now,
                    completed = true
                )
            )
        }
        val body = when (s.phase) {
            PomodoroPhase.FOCUS -> "专注阶段结束，${if (s.config.autoAdvance) "已自动进入休息" else "休息一下再继续"}"
            PomodoroPhase.SHORT_BREAK, PomodoroPhase.LONG_BREAK -> "休息结束，准备开始下一段专注"
        }
        alertEngine.trigger(AlertKind.POMODORO, "番茄钟 · ${phaseLabel}结束", body, now)

        val nextPhase: PomodoroPhase
        val nextCycle: Int
        when (s.phase) {
            PomodoroPhase.FOCUS -> {
                val completed = s.cycle + 1
                if (completed >= s.config.cyclesBeforeLongBreak) {
                    nextPhase = PomodoroPhase.LONG_BREAK
                    nextCycle = 0
                } else {
                    nextPhase = PomodoroPhase.SHORT_BREAK
                    nextCycle = completed
                }
            }
            PomodoroPhase.SHORT_BREAK -> {
                nextPhase = PomodoroPhase.FOCUS
                nextCycle = s.cycle
            }
            PomodoroPhase.LONG_BREAK -> {
                nextPhase = PomodoroPhase.FOCUS
                nextCycle = 0
            }
        }
        val auto = s.config.autoAdvance
        _state.value = s.copy(
            phase = nextPhase,
            cycle = nextCycle,
            running = auto,
            accumulatedMs = 0L,
            resumedAt = if (auto) now else 0L,
            startedAt = if (auto) now else 0L
        )
        persist()
    }
}
