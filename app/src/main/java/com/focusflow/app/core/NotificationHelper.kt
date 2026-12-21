package com.focusflow.app.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.focusflow.app.MainActivity
import com.focusflow.app.R

object NotificationHelper {
    const val CHANNEL_MONITOR = "study_monitor"
    const val CHANNEL_ALERTS = "timer_alerts"
    const val MONITOR_NOTIFICATION_ID = 1001
    const val ALERT_NOTIFICATION_ID = 1002
    private val ALERT_VIBRATION_PATTERN = longArrayOf(0L, 260L, 140L, 260L)

    private val channelLock = Any()
    @Volatile
    private var channelsEnsured = false
    @Volatile
    private var monitorPendingIntent: PendingIntent? = null
    @Volatile
    private var alertPendingIntent: PendingIntent? = null

    fun ensureChannels(context: Context) {
        if (channelsEnsured) return
        synchronized(channelLock) {
            if (channelsEnsured) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val monitor = NotificationChannel(
                CHANNEL_MONITOR,
                "自习状态监测",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "自习期间保持心率设备连接与数据采集"
                setShowBadge(false)
            }
            val alerts = NotificationChannel(
                CHANNEL_ALERTS,
                "提醒与计时",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "未专注提醒、分心提醒、压力/数据异常、倒计时与阶段结束提醒"
                enableVibration(true)
                vibrationPattern = ALERT_VIBRATION_PATTERN
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(true)
            }
            nm.createNotificationChannel(monitor)
            nm.createNotificationChannel(alerts)
            channelsEnsured = true
        }
    }

    private fun contentPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val appContext = context.applicationContext
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            appContext, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun monitorPi(context: Context): PendingIntent =
        monitorPendingIntent ?: contentPendingIntent(context, 0).also { monitorPendingIntent = it }

    private fun alertPi(context: Context): PendingIntent =
        alertPendingIntent ?: contentPendingIntent(context, 1).also { alertPendingIntent = it }

    fun buildMonitorNotification(context: Context, title: String, text: String): Notification {
        ensureChannels(context)
        return NotificationCompat.Builder(context, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_stat_heart)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(monitorPi(context))
            .build()
    }

    /** 倒计时结束提醒（兼容旧调用） */
    fun showTimerAlert(context: Context, title: String, text: String) {
        showAlert(context, ALERT_NOTIFICATION_ID + (title.hashCode() and 0xFF), title, text)
    }

    /** 通用提醒通知（高优先级渠道）；未授权通知时静默跳过 */
    fun showAlert(context: Context, id: Int, title: String, text: String) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val pi = alertPi(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_heart)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setVibrate(ALERT_VIBRATION_PATTERN)
            .setContentIntent(pi)
            .build()
        try {
            nm.notify(id, notification)
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }
    }
}
