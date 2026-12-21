package com.focusflow.app.alerts

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.focusflow.app.AppContainer
import com.focusflow.app.FocusFlowApp
import com.focusflow.app.bluetooth.BlePermissions
import com.focusflow.app.core.NotificationHelper
import com.focusflow.app.data.db.TimerRecordEntity
import com.focusflow.app.data.prefs.AlertPreferences
import com.focusflow.app.data.prefs.AlertSettings
import com.focusflow.app.data.prefs.CountdownSoundType
import com.focusflow.app.timer.CountdownTimer
import com.focusflow.app.timer.TimerStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 倒计时结束闹钟调度：基于单调时钟 ELAPSED_REALTIME_WAKEUP 调度，
 * 系统时间被修改不影响触发时刻；持有精确闹钟权限时使用 setExactAndAllowWhileIdle，
 * 否则回退 setAndAllowWhileIdle（可能延迟几分钟）。
 */
object CountdownAlarmScheduler {
    const val ACTION_COUNTDOWN_ALARM = "com.focusflow.app.action.COUNTDOWN_ALARM"
    const val EXTRA_TIMER_ID = "timer_id"
    const val EXTRA_END_AT_ELAPSED = "end_at_elapsed"
    private const val REQUEST_CODE_BASE = 7300

    /** 是否允许精确闹钟（Android 12+ 需要用户在系统设置中授予「闹钟和提醒」权限） */
    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.canScheduleExactAlarms() == true
        } catch (_: Exception) {
            false
        }
    }

    private fun requestCode(timerId: Long): Int =
        REQUEST_CODE_BASE + (timerId % 100_000L).toInt()

    private fun buildPendingIntent(
        context: Context,
        timerId: Long,
        endAtElapsed: Long,
        flags: Int
    ): PendingIntent? {
        val intent = Intent(context, CountdownAlarmReceiver::class.java).apply {
            action = ACTION_COUNTDOWN_ALARM
            putExtra(EXTRA_TIMER_ID, timerId)
            putExtra(EXTRA_END_AT_ELAPSED, endAtElapsed)
        }
        return PendingIntent.getBroadcast(context, requestCode(timerId), intent, flags)
    }

    fun schedule(context: Context, timer: CountdownTimer, nowWall: Long, nowElapsed: Long) {
        if (!timer.running || timer.finished) return
        val remaining = timer.remainingAt(nowWall, nowElapsed)
        if (remaining <= 0L) return
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = buildPendingIntent(
                context,
                timer.id,
                timer.endAtElapsed,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            val triggerAtElapsed = nowElapsed + remaining
            if (canScheduleExact(context)) {
                try {
                    am.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAtElapsed,
                        pi
                    )
                } catch (_: SecurityException) {
                    am.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAtElapsed,
                        pi
                    )
                }
            } else {
                am.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAtElapsed,
                    pi
                )
            }
        } catch (_: Exception) {
        }
    }

    fun cancel(context: Context, timerId: Long) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = buildPendingIntent(
                context,
                timerId,
                0L,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            am.cancel(pi)
            pi.cancel()
        } catch (_: Exception) {
        }
    }

    /** 打开系统「闹钟和提醒」精确闹钟授权页（Android 12+） */
    fun openExactAlarmSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return try {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            try {
                val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}

/**
 * 倒计时结束提醒分发（前台计时引擎与后台 AlarmReceiver 共用）：
 * 发送通知 + 启动前台响铃服务（按设置播放所选提示音与振动）。
 * 后台无法启动前台服务时降级为进程内直接播放。
 */
object CountdownAlertDispatcher {

    suspend fun dispatch(
        context: Context,
        container: AppContainer?,
        fallbackAlertEngine: AlertEngine?,
        label: String
    ) {
        val prefs = container?.alertPreferences ?: AlertPreferences(context)
        val settings = runCatching { prefs.flow.first() }.getOrDefault(AlertSettings())
        if (!AlertEngine.isCountdownAlertEnabled(settings)) return
        if (settings.notify && BlePermissions.hasNotificationPermission(context)) {
            NotificationHelper.showAlert(
                context,
                AlertEngine.countdownNotificationId(),
                AlertEngine.countdownTitle(),
                AlertEngine.countdownBody(label)
            )
        }
        val soundType = settings.countdownSoundType
        val playSound = settings.countdownSoundEffective
        val vibrate = settings.countdownVibrate
        if (!playSound && !vibrate) return
        if (startAlarmService(context, soundType, vibrate)) return
        // 后台启动前台服务受限时的兜底：进程内直接振动 / 响铃
        val alertEngine = container?.alertEngine ?: fallbackAlertEngine ?: return
        if (vibrate) alertEngine.vibrateForCountdown()
        if (playSound) alertEngine.startAlarm(soundType)
    }

    private fun startAlarmService(
        context: Context,
        soundType: CountdownSoundType,
        vibrate: Boolean
    ): Boolean {
        return try {
            val intent = CountdownAlarmService.startIntent(context, soundType, vibrate)
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * 倒计时结束广播：由 AlarmManager 精确闹钟触发，也可在设备重启 / 应用更新后恢复调度。
 * 通过持久化 finished 标记原子认领，同一倒计时只提醒一次。
 */
class CountdownAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    CountdownAlarmScheduler.ACTION_COUNTDOWN_ALARM ->
                        handleAlarm(appContext, intent)
                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_MY_PACKAGE_REPLACED,
                    ACTION_QUICKBOOT_POWERON -> handleRestore(appContext)
                }
            } catch (_: Exception) {
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    private suspend fun handleAlarm(context: Context, intent: Intent) {
        val timerId = intent.getLongExtra(CountdownAlarmScheduler.EXTRA_TIMER_ID, -1L)
        if (timerId <= 0L) return
        val expectedEndElapsed = intent.getLongExtra(CountdownAlarmScheduler.EXTRA_END_AT_ELAPSED, 0L)
        val store = TimerStateStore(context)
        val active = store.loadCountdowns().firstOrNull { it.id == timerId } ?: return
        if (!active.running || active.finished) return
        // 暂停后继续会重排闹钟（endAtElapsed 变化），旧闹钟触发时直接忽略
        if (expectedEndElapsed > 0L && active.endAtElapsed != expectedEndElapsed) return
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        if (active.remainingAt(nowWall, nowElapsed) > 0L) {
            // 极少数提前触发场景：按剩余时间重新调度
            CountdownAlarmScheduler.schedule(context, active, nowWall, nowElapsed)
            return
        }
        finishExpired(context, store, timerId)
    }

    private suspend fun handleRestore(context: Context) {
        val store = TimerStateStore(context)
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val active = store.loadCountdowns().filter { !it.finished && it.running }
        for (timer in active) {
            if (timer.remainingAt(nowWall, nowElapsed) <= 0L) {
                finishExpired(context, store, timer.id)
            } else {
                CountdownAlarmScheduler.schedule(context, timer, nowWall, nowElapsed)
            }
        }
    }

    private suspend fun finishExpired(context: Context, store: TimerStateStore, timerId: Long) {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        // 原子认领：只有首个调用者能拿到非空结果，避免与前台引擎重复提醒
        val claimed = store.claimFinishedTimer(timerId, nowWall, nowElapsed) ?: return
        CountdownAlarmScheduler.cancel(context, claimed.id)
        val container = (context.applicationContext as? FocusFlowApp)?.container
        container?.countdownEngine?.onTimerClaimedExternally(claimed.id)
        runCatching {
            container?.timerRepository?.insertTimerRecord(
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
        CountdownAlertDispatcher.dispatch(context, container, container?.alertEngine, claimed.label)
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    }
}
