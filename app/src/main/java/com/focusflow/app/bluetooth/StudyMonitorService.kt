package com.focusflow.app.bluetooth

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.focusflow.app.FocusFlowApp
import com.focusflow.app.core.NotificationHelper
import com.focusflow.app.timer.StudySessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 学习监测前台服务：
 * - 学习期间 / 设备连接期间保持进程存活，维持 BLE 连接与数据采集；
 * - 通知栏展示当前学习与设备连接状态；
 * - Android 14+ 使用 connectedDevice 前台服务类型（BLE 手环连接与心率 GATT 通知），
 *   心率来自手环而非手机本体传感器，因此不需要 health 类型与身体传感器权限。
 */
class StudyMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var started = false
    private var lastNotifiedTitle: String? = null
    private var lastNotifiedText: String? = null
    private var lastNotifiedState: BleConnectionState? = null
    private var lastNotifiedStudyStatus: StudySessionManager.StudyStatus? = null
    private var lastNotifiedDeviceAddress: String? = null
    private var lastNotifiedDeviceName: String? = null
    private var lastNotifiedMessage: String? = null
    private var lastNotifiedHr: Int? = null
    private var lastHrNotifyAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            if (!startForegroundCompat()) {
                // 必须调用过 startForeground 才能安全退出，否则系统会抛
                // ForegroundServiceDidNotStartInTimeException；前置权限不足时立即降级退出。
                try {
                    startForeground(
                        NotificationHelper.MONITOR_NOTIFICATION_ID,
                        NotificationHelper.buildMonitorNotification(
                            this,
                            "心迹 PULSE · 状态监测",
                            "缺少蓝牙/心率权限，前台监测未启动"
                        )
                    )
                } catch (_: Exception) {
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            started = true
            observeState()
        }
        return START_STICKY
    }

    private fun startForegroundCompat(): Boolean {
        if (!BlePermissions.hasConnectPermission(this)) return false
        val notification = NotificationHelper.buildMonitorNotification(
            this,
            "心迹 PULSE · 状态监测",
            "正在保持心率设备连接"
        )
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NotificationHelper.MONITOR_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NotificationHelper.MONITOR_NOTIFICATION_ID, notification)
            }
            true
        } catch (e: SecurityException) {
            false
        } catch (e: Exception) {
            false
        }
    }

    private fun observeState() {
        val container = (application as? FocusFlowApp)?.container ?: return
        scope.launch {
            val ble = container.bleManager
            combine(
                ble.connectionStatus,
                ble.lastReading,
                container.studySessionManager.state
            ) { status, reading, study ->
                Triple(status, reading, study)
            }.collect { (status, reading, study) ->
                val hr = if (status.state == BleConnectionState.CONNECTED) reading?.bpm else null
                val now = System.currentTimeMillis()
                val deviceAddress = status.device?.address
                val deviceName = status.device?.displayName
                val stateChanged = status.state != lastNotifiedState ||
                    study.status != lastNotifiedStudyStatus ||
                    deviceAddress != lastNotifiedDeviceAddress ||
                    deviceName != lastNotifiedDeviceName ||
                    status.message != lastNotifiedMessage
                // 心率每秒都在变：先做轻量判断，未到刷新节拍时直接跳过文案拼接与通知构建
                if (!stateChanged && (hr == lastNotifiedHr || now - lastHrNotifyAt < 5_000L)) {
                    return@collect
                }
                val studying = study.status != StudySessionManager.StudyStatus.IDLE
                val title = if (studying) {
                    if (study.status == StudySessionManager.StudyStatus.PAUSED) "自习已暂停" else "自习计时进行中"
                } else {
                    "心迹 PULSE · 状态监测"
                }
                val text = when (status.state) {
                    BleConnectionState.CONNECTED -> {
                        val device = deviceName ?: "心率设备"
                        val hrText = reading?.let { " · ${it.bpm} BPM" } ?: ""
                        "已连接 $device$hrText"
                    }
                    BleConnectionState.CONNECTING -> "正在连接 ${deviceName ?: "设备"}…"
                    BleConnectionState.RECONNECTING -> status.message ?: "连接断开，正在重连…"
                    BleConnectionState.FAILED -> status.message ?: "设备连接失败"
                    BleConnectionState.DISCONNECTED -> "未连接心率设备"
                }
                if (title == lastNotifiedTitle && text == lastNotifiedText) {
                    lastNotifiedState = status.state
                    lastNotifiedStudyStatus = study.status
                    lastNotifiedDeviceAddress = deviceAddress
                    lastNotifiedDeviceName = deviceName
                    lastNotifiedMessage = status.message
                    lastNotifiedHr = hr
                    return@collect
                }
                lastNotifiedState = status.state
                lastNotifiedStudyStatus = study.status
                lastNotifiedDeviceAddress = deviceAddress
                lastNotifiedDeviceName = deviceName
                lastNotifiedMessage = status.message
                lastNotifiedTitle = title
                lastNotifiedText = text
                lastNotifiedHr = hr
                lastHrNotifyAt = now
                try {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                    nm.notify(
                        NotificationHelper.MONITOR_NOTIFICATION_ID,
                        NotificationHelper.buildMonitorNotification(this@StudyMonitorService, title, text)
                    )
                } catch (_: Exception) {
                }
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 用户从最近任务划掉应用：自动暂停专注/正向计时/番茄钟，断开手环并结束前台服务，
        // 避免退出后仍在后台一直计时与耗电。
        val container = (application as? FocusFlowApp)?.container
        scope.launch {
            runCatching { container?.studySessionManager?.autoPauseOnAppExit() }
            runCatching { container?.bleManager?.disconnect() }
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        started = false
        scope.cancel()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.focusflow.app.action.STOP_MONITOR"

        fun start(context: Context) {
            try {
                val intent = Intent(context, StudyMonitorService::class.java)
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
                // 后台启动限制等场景下静默失败，不影响计时器与前台功能
            }
        }

        fun stop(context: Context) {
            try {
                // 直接 stopService：服务未运行时为空操作，避免后台 startService 被系统限制或白白拉起服务
                context.stopService(Intent(context, StudyMonitorService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
