package com.focusflow.app.alerts

import android.app.Activity
import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import com.focusflow.app.bluetooth.BlePermissions
import com.focusflow.app.core.NotificationHelper
import com.focusflow.app.data.prefs.AlertPreferences
import com.focusflow.app.data.prefs.AlertSettings
import com.focusflow.app.data.prefs.CountdownSoundType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

enum class AlertKind(val key: String, val label: String) {
    DISTRACTION("distraction", "分心应用持续使用"),
    HR_TIMEOUT("hr_timeout", "心率数据长时间未更新"),
    DISCONNECT("disconnect", "设备意外断连"),
    STRESS("stress", "压力估算持续偏高"),
    LONG_STUDY("long_study", "自习时间过长提醒休息"),
    LOW_FOCUS("low_focus", "专注度持续偏低（未专注提醒）"),
    POMODORO("pomodoro", "番茄钟阶段结束"),
    COUNTDOWN("countdown", "倒计时结束")
}

/**
 * 提醒中心（v5.1 升级，参考 Mehrotra et al. 2016）：
 *  - 提醒滞回（压力进入 ≥65 / 退出 <55；低专注进入 <45 / 退出 ≥55；分心持续 ≥60s 才触发）；
 *  - 心流保护（高专注 ≥75 时抑制非紧急分心/压力/低专注提醒，保留番茄钟/倒计时/断连）；
 *  - 全局最小间隔（90s）与每小时最多提醒次数预算（6 次/小时），防止通知轰炸。
 */
class AlertEngine(
    private val context: Context,
    private val preferences: AlertPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var settings = AlertSettings()
    private val lastTriggered = ConcurrentHashMap<AlertKind, Long>()
    private val recentTriggerTimestamps = ArrayDeque<Long>()
    private var lastGlobalTriggerAt: Long = 0L

    // 滞回状态机
    private var stressLatched: Boolean = false
    private var lowFocusLatched: Boolean = false
    private var distractionSince: Long = 0L

    private var ringtone: Ringtone? = null

    private val alarmLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var alarmPlayer: MediaPlayer? = null
    @Volatile
    private var alarmRingtone: Ringtone? = null
    @Volatile
    private var alarmStopRunnable: Runnable? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private val _alarmRinging = MutableStateFlow(false)
    /** 倒计时闹钟是否正在响铃（UI 可据此显示「停止响铃」入口） */
    val alarmRinging: StateFlow<Boolean> = _alarmRinging.asStateFlow()

    fun initialize() {
        scope.launch {
            runCatching {
                preferences.flow.collect { settings = it }
            }
        }
        registerForegroundStop()
    }

    fun currentSettings(): AlertSettings = settings

    fun isEnabled(kind: AlertKind, s: AlertSettings = settings): Boolean {
        if (s.paused) return false
        return when (kind) {
            AlertKind.DISTRACTION -> s.distraction
            AlertKind.HR_TIMEOUT -> s.hrTimeout
            AlertKind.DISCONNECT -> s.disconnect
            AlertKind.STRESS -> s.stress
            AlertKind.LONG_STUDY -> s.longStudy
            AlertKind.LOW_FOCUS -> s.lowFocus
            AlertKind.POMODORO -> s.pomodoro
            AlertKind.COUNTDOWN -> s.countdown
        }
    }

    /**
     * 触发提醒（受场景开关、暂停、单类冷却、全局冷却与每小时预算限制）；返回是否实际触发。
     */
    fun trigger(
        kind: AlertKind,
        title: String,
        body: String,
        now: Long = System.currentTimeMillis(),
        currentFocusScore: Int? = null
    ): Boolean {
        val s = settings
        // 倒计时结束是一次性事件：不参与同类冷却与预算，按倒计时专属声音/振动设置提醒
        if (kind == AlertKind.COUNTDOWN) {
            return triggerCountdown(title, body, now, s)
        }
        if (!isEnabled(kind, s)) return false

        // 心流保护（Mehrotra et al. 2016）：高专注（≥75）时抑制非紧急分心/压力/低专注提醒
        val isFlowProtectedKind = kind == AlertKind.DISTRACTION ||
            kind == AlertKind.STRESS ||
            kind == AlertKind.LOW_FOCUS
        if (isFlowProtectedKind && currentFocusScore != null && currentFocusScore >= FLOW_PROTECTION_THRESHOLD) {
            return false
        }

        // 单类冷却
        val last = lastTriggered[kind] ?: 0L
        if (now - last < s.cooldownSec * 1000L) return false

        // 全局最小间隔（紧急断连除外）
        if (kind != AlertKind.DISCONNECT && lastGlobalTriggerAt > 0L && now - lastGlobalTriggerAt < GLOBAL_COOLDOWN_MS) {
            return false
        }

        // 每小时提醒预算（紧急断连除外）
        if (kind != AlertKind.DISCONNECT) {
            pruneHourlyBudget(now)
            if (recentTriggerTimestamps.size >= MAX_ALERTS_PER_HOUR) return false
        }

        lastTriggered[kind] = now
        lastGlobalTriggerAt = now
        recentTriggerTimestamps.addLast(now)
        deliver(title, body, s, kind.ordinal)
        return true
    }

    /**
     * 基于滞回状态机评估压力提醒（进入 ≥65，退出 <55）。
     */
    fun evaluateStressAlert(
        stressScore: Int?,
        currentFocusScore: Int?,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (stressScore == null) {
            stressLatched = false
            return false
        }
        if (stressScore < STRESS_EXIT_THRESHOLD) {
            stressLatched = false
            return false
        }
        if (stressScore >= STRESS_ENTER_THRESHOLD && !stressLatched) {
            val fired = trigger(
                kind = AlertKind.STRESS,
                title = "压力估算偏高",
                body = "当前压力估算持续偏高（$stressScore 分），建议暂停片刻、深呼吸放松。",
                now = now,
                currentFocusScore = currentFocusScore
            )
            if (fired) stressLatched = true
            return fired
        }
        return false
    }

    /**
     * 基于滞回状态机评估低专注提醒（进入 <45，退出 ≥55）。
     */
    fun evaluateLowFocusAlert(
        focusScore: Int?,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (focusScore == null) {
            lowFocusLatched = false
            return false
        }
        if (focusScore >= LOW_FOCUS_EXIT_THRESHOLD) {
            lowFocusLatched = false
            return false
        }
        if (focusScore < LOW_FOCUS_ENTER_THRESHOLD && !lowFocusLatched) {
            val fired = trigger(
                kind = AlertKind.LOW_FOCUS,
                title = "专注度偏低",
                body = "当前专注度偏低（$focusScore 分），试着收起干扰应用，重新进入专注节奏。",
                now = now,
                currentFocusScore = focusScore
            )
            if (fired) lowFocusLatched = true
            return fired
        }
        return false
    }

    /**
     * 基于持续时长评估分心提醒（持续 ≥60s 才触发，避免瞬时切屏误报）。
     */
    fun evaluateDistractionAlert(
        isCurrentlyDistracted: Boolean,
        currentFocusScore: Int?,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isCurrentlyDistracted) {
            distractionSince = 0L
            return false
        }
        if (distractionSince == 0L) {
            distractionSince = now
            return false
        }
        if (now - distractionSince >= DISTRACTION_SUSTAIN_MS) {
            return trigger(
                kind = AlertKind.DISTRACTION,
                title = "分心应用持续使用",
                body = "检测到分心应用已持续使用超过 1 分钟，建议回到学习任务。",
                now = now,
                currentFocusScore = currentFocusScore
            )
        }
        return false
    }

    /**
     * 倒计时结束提醒：按提醒中心设置发送通知，按倒计时专属设置振动与播放所选提示音。
     * 提示音循环播放约 30 秒，直到用户停止、回到应用或超时。
     */
    fun triggerCountdown(
        title: String,
        body: String,
        now: Long = System.currentTimeMillis(),
        s: AlertSettings = settings
    ): Boolean {
        if (!isEnabled(AlertKind.COUNTDOWN, s)) return false
        lastTriggered[AlertKind.COUNTDOWN] = now
        if (s.notify && BlePermissions.hasNotificationPermission(context)) {
            NotificationHelper.showAlert(context, countdownNotificationId(), title, body)
        }
        if (s.countdownVibrate) vibrate()
        if (s.countdownSoundEffective) startAlarm(s.countdownSoundType)
        return true
    }

    /** 测试提醒：忽略暂停与冷却，按当前方式设置发送 */
    fun test() {
        deliver("测试提醒", "这是心迹 PULSE 的测试提醒：通知 / 震动 / 声音会按你的设置生效。", settings, 90)
    }

    /** 开始新的自习时重置冷却与滞回状态，避免上一场自习影响本场 */
    fun resetCooldowns() {
        lastTriggered.clear()
        recentTriggerTimestamps.clear()
        lastGlobalTriggerAt = 0L
        stressLatched = false
        lowFocusLatched = false
        distractionSince = 0L
    }

    private fun pruneHourlyBudget(now: Long) {
        while (recentTriggerTimestamps.isNotEmpty() && now - recentTriggerTimestamps.first() > ONE_HOUR_MS) {
            recentTriggerTimestamps.removeFirst()
        }
    }

    private fun deliver(
        title: String,
        body: String,
        s: AlertSettings,
        idOffset: Int,
        playAlertSound: Boolean = true
    ) {
        if (s.notify && BlePermissions.hasNotificationPermission(context)) {
            NotificationHelper.showAlert(
                context,
                NotificationHelper.ALERT_NOTIFICATION_ID + idOffset,
                title,
                body
            )
        }
        if (s.vibrate) vibrate()
        if (playAlertSound && s.sound) playSound()
    }

    /** 倒计时结束振动（供前台响铃服务调用） */
    fun vibrateForCountdown() {
        vibrate()
    }

    /**
     * 开始播放倒计时提示音：按所选类型使用系统闹钟 / 通知 / 来电铃声，循环播放约 30 秒，
     * 直到用户点击「停止响铃」、回到应用或超时；任何异常都不会导致崩溃。
     */
    fun startAlarm(soundType: CountdownSoundType = CountdownSoundType.ALARM) {
        if (soundType == CountdownSoundType.SILENT) {
            stopAlarm()
            return
        }
        synchronized(alarmLock) {
            stopAlarmInternal()
            val profile = profileFor(soundType)
            val uris = candidateAlarmUris(soundType)
            if (uris.isEmpty()) return
            requestAlarmAudioFocus(profile)
            if (!playAlarmLoop(profile, uris)) {
                abandonAlarmAudioFocus()
                return
            }
            _alarmRinging.value = true
            val stopTask = Runnable { stopAlarm() }
            alarmStopRunnable = stopTask
            mainHandler.postDelayed(stopTask, ALARM_MAX_DURATION_MS)
        }
    }

    /** 停止倒计时闹钟铃声（用户点击停止 / 回到应用 / 响铃超时） */
    fun stopAlarm() {
        synchronized(alarmLock) {
            stopAlarmInternal()
        }
    }

    private fun stopAlarmInternal() {
        alarmStopRunnable?.let { mainHandler.removeCallbacks(it) }
        alarmStopRunnable = null
        try {
            alarmPlayer?.let { player ->
                if (player.isPlaying) player.stop()
                player.release()
            }
        } catch (_: Exception) {
        }
        alarmPlayer = null
        try {
            alarmRingtone?.stop()
        } catch (_: Exception) {
        }
        alarmRingtone = null
        if (_alarmRinging.value) _alarmRinging.value = false
        abandonAlarmAudioFocus()
    }

    private data class SoundProfile(
        val usage: Int,
        val contentType: Int,
        val streamType: Int,
        val ringtoneType: Int
    )

    private fun profileFor(type: CountdownSoundType): SoundProfile = when (type) {
        CountdownSoundType.NOTIFICATION -> SoundProfile(
            usage = AudioAttributes.USAGE_NOTIFICATION,
            contentType = AudioAttributes.CONTENT_TYPE_SONIFICATION,
            streamType = AudioManager.STREAM_NOTIFICATION,
            ringtoneType = RingtoneManager.TYPE_NOTIFICATION
        )
        CountdownSoundType.RINGTONE -> SoundProfile(
            usage = AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
            contentType = AudioAttributes.CONTENT_TYPE_SONIFICATION,
            streamType = AudioManager.STREAM_RING,
            ringtoneType = RingtoneManager.TYPE_RINGTONE
        )
        else -> SoundProfile(
            usage = AudioAttributes.USAGE_ALARM,
            contentType = AudioAttributes.CONTENT_TYPE_SONIFICATION,
            streamType = AudioManager.STREAM_ALARM,
            ringtoneType = RingtoneManager.TYPE_ALARM
        )
    }

    private fun audioAttributes(profile: SoundProfile): AudioAttributes =
        AudioAttributes.Builder()
            .setUsage(profile.usage)
            .setContentType(profile.contentType)
            .build()

    /** 候选铃声 URI：所选类型的系统默认铃声 → 闹钟 → 通知 → 来电铃声兜底 */
    private fun candidateAlarmUris(type: CountdownSoundType): List<Uri> {
        if (type == CountdownSoundType.SILENT) return emptyList()
        val list = ArrayList<Uri>(4)
        fun add(uri: Uri?) {
            if (uri != null && uri !in list) list.add(uri)
        }
        val primaryType = profileFor(type).ringtoneType
        runCatching { add(RingtoneManager.getDefaultUri(primaryType)) }
        if (type == CountdownSoundType.ALARM) {
            runCatching { add(Settings.System.DEFAULT_ALARM_ALERT_URI) }
        }
        runCatching { add(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)) }
        runCatching { add(Settings.System.DEFAULT_ALARM_ALERT_URI) }
        runCatching { add(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)) }
        runCatching { add(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)) }
        return list
    }

    private fun playAlarmLoop(profile: SoundProfile, uris: List<Uri>): Boolean {
        val attrs = audioAttributes(profile)
        for (uri in uris) {
            try {
                val player = MediaPlayer()
                try {
                    player.setAudioAttributes(attrs)
                    player.setDataSource(context, uri)
                    player.isLooping = true
                    player.prepare()
                    player.start()
                } catch (e: Exception) {
                    runCatching { player.release() }
                    throw e
                }
                alarmPlayer = player
                return true
            } catch (_: Exception) {
            }
            try {
                val r = RingtoneManager.getRingtone(context, uri) ?: continue
                r.audioAttributes = attrs
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    r.isLooping = true
                }
                r.play()
                if (r.isPlaying) {
                    alarmRingtone = r
                    return true
                }
            } catch (_: Exception) {
            }
        }
        return false
    }

    private fun requestAlarmAudioFocus(profile: SoundProfile): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            val attrs = audioAttributes(profile)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener { }
                    .build()
                audioFocusRequest = request
                am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    null,
                    profile.streamType,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun abandonAlarmAudioFocus() {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am?.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am?.abandonAudioFocus(null)
            }
        } catch (_: Exception) {
        }
        audioFocusRequest = null
    }

    /** 应用回到前台（含点击通知栏提醒）时自动停止倒计时闹钟 */
    private fun registerForegroundStop() {
        try {
            val app = context.applicationContext as? Application ?: return
            app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
                override fun onActivityStarted(activity: Activity) {}
                override fun onActivityResumed(activity: Activity) {
                    if (_alarmRinging.value) stopAlarm()
                }

                override fun onActivityPaused(activity: Activity) {}
                override fun onActivityStopped(activity: Activity) {}
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
                override fun onActivityDestroyed(activity: Activity) {}
            })
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val ALARM_MAX_DURATION_MS = 30_000L
        private const val GLOBAL_COOLDOWN_MS = 90_000L
        private const val MAX_ALERTS_PER_HOUR = 6
        private const val ONE_HOUR_MS = 3_600_000L
        private const val FLOW_PROTECTION_THRESHOLD = 75
        private const val STRESS_ENTER_THRESHOLD = 65
        private const val STRESS_EXIT_THRESHOLD = 55
        private const val LOW_FOCUS_ENTER_THRESHOLD = 45
        private const val LOW_FOCUS_EXIT_THRESHOLD = 55
        private const val DISTRACTION_SUSTAIN_MS = 60_000L

        fun countdownNotificationId(): Int =
            NotificationHelper.ALERT_NOTIFICATION_ID + AlertKind.COUNTDOWN.ordinal

        fun countdownTitle(): String = "倒计时结束"

        fun countdownBody(label: String): String =
            "「$label」时间到了，点击返回心迹 PULSE 可停止响铃"

        fun isCountdownAlertEnabled(s: AlertSettings): Boolean = !s.paused && s.countdown
    }

    private fun vibrate() {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return
            val pattern = longArrayOf(0L, 260L, 140L, 260L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        } catch (_: Exception) {
        }
    }

    private fun playSound() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val r = ringtone ?: RingtoneManager.getRingtone(context, uri).also { ringtone = it }
            if (r != null && !r.isPlaying) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    r.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                }
                r.play()
            }
        } catch (_: Exception) {
        }
    }
}
