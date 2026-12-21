package com.focusflow.app.alerts

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.focusflow.app.FocusFlowApp
import com.focusflow.app.core.NotificationHelper
import com.focusflow.app.data.prefs.CountdownSoundType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 倒计时结束响铃前台服务（mediaPlayback）：
 * - 进程被杀 / 锁屏 / 后台时由 AlarmReceiver 拉起，保持进程存活并播放提示音；
 * - 实际播放 / 停止由 AlertEngine 管理（循环约 30 秒、AudioFocus、回前台自动停）；
 * - 响铃停止或超时后自动 stopSelf。
 */
class CountdownAlarmService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopAlarmAndSelf()
            return START_NOT_STICKY
        }
        val soundType = CountdownSoundType.fromKey(intent?.getStringExtra(EXTRA_SOUND_TYPE))
        val vibrate = intent?.getBooleanExtra(EXTRA_VIBRATE, false) ?: false

        val notification = NotificationHelper.buildMonitorNotification(
            this,
            "倒计时结束 · 响铃中",
            "点击返回心迹 PULSE 可停止响铃"
        )
        val foregroundStarted = startForegroundCompat(notification)

        val container = (application as? FocusFlowApp)?.container
        val alertEngine = container?.alertEngine
        if (alertEngine == null) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        if (vibrate) alertEngine.vibrateForCountdown()
        val playSound = soundType != CountdownSoundType.SILENT
        if (playSound) alertEngine.startAlarm(soundType)
        // 前台服务启动失败（如系统限制）：响铃已交给 AlertEngine 进程内播放，服务直接退出
        if (!foregroundStarted) {
            stopSelf()
            return START_NOT_STICKY
        }
        // 静音或铃声无法播放（无可用铃声 / 未获得音频焦点）：振动已触发，立即结束服务
        if (!playSound || !alertEngine.alarmRinging.value) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!observing) {
            observing = true
            scope.launch {
                alertEngine.alarmRinging.collect { ringing ->
                    if (!ringing) {
                        stopForegroundCompat()
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: Exception) {
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (_: Exception) {
            }
            false
        }
    }

    private fun stopForegroundCompat() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
    }

    private fun stopAlarmAndSelf() {
        val alertEngine = (application as? FocusFlowApp)?.container?.alertEngine
        alertEngine?.stopAlarm()
        stopForegroundCompat()
        stopSelf()
    }

    override fun onDestroy() {
        observing = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.focusflow.app.action.STOP_COUNTDOWN_ALARM"
        const val EXTRA_SOUND_TYPE = "sound_type"
        const val EXTRA_VIBRATE = "vibrate"
        private const val NOTIFICATION_ID = 1020

        fun startIntent(context: Context, soundType: CountdownSoundType, vibrate: Boolean): Intent =
            Intent(context, CountdownAlarmService::class.java).apply {
                putExtra(EXTRA_SOUND_TYPE, soundType.key)
                putExtra(EXTRA_VIBRATE, vibrate)
            }

        fun stop(context: Context) {
            try {
                val intent = Intent(context, CountdownAlarmService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            } catch (_: Exception) {
            }
        }
    }
}
