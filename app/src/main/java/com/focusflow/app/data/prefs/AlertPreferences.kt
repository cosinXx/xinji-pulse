package com.focusflow.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val Context.alertDataStore: DataStore<Preferences> by preferencesDataStore(name = "alert_prefs")

/** 倒计时结束提示音类型（对应 key `countdown_sound_type`） */
enum class CountdownSoundType(val key: String, val label: String) {
    ALARM("ALARM", "系统闹钟"),
    NOTIFICATION("NOTIFICATION", "系统通知"),
    RINGTONE("RINGTONE", "系统来电铃声"),
    SILENT("SILENT", "静音");

    companion object {
        fun fromKey(key: String?): CountdownSoundType =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: ALARM
    }
}

/** 提醒中心设置（全部本地保存） */
data class AlertSettings(
    /** 提醒方式：通知 / 震动 / 声音，可任意组合 */
    val notify: Boolean = true,
    val vibrate: Boolean = true,
    val sound: Boolean = true,
    /** 一键暂停全部提醒 */
    val paused: Boolean = false,
    /** 各场景独立开关 */
    val distraction: Boolean = true,
    val hrTimeout: Boolean = true,
    val disconnect: Boolean = true,
    val stress: Boolean = true,
    val longStudy: Boolean = true,
    val pomodoro: Boolean = true,
    val countdown: Boolean = true,
    /** 倒计时结束播放提示音（兼容旧开关；关闭等价于静音） */
    val countdownSoundEnabled: Boolean = true,
    /** 倒计时结束提示音类型：系统闹钟 / 系统通知 / 系统来电铃声 / 静音 */
    val countdownSoundType: CountdownSoundType = CountdownSoundType.ALARM,
    /** 倒计时结束是否振动 */
    val countdownVibrate: Boolean = true,
    /** 未专注提醒：专注度估算持续偏低时通知 + 震动 */
    val lowFocus: Boolean = true,
    /** 同类提醒冷却时间（秒） */
    val cooldownSec: Int = 120,
    /** 压力持续偏高提醒阈值（0..100） */
    val stressThreshold: Int = 65,
    /** 长时间自习提醒（分钟） */
    val longStudyMin: Int = 90,
    /** 分心应用持续使用提醒（秒） */
    val distractionSec: Int = 30,
    /** 未专注提醒阈值（0..100，专注度低于等于该值视为未专注） */
    val lowFocusThreshold: Int = 45,
    /** 未专注持续多久后提醒（秒） */
    val lowFocusSec: Int = 30
) {
    /** 倒计时实际是否出声：旧开关关闭或类型为静音时都不出声 */
    val countdownSoundEffective: Boolean
        get() = countdownSoundEnabled && countdownSoundType != CountdownSoundType.SILENT
}

class AlertPreferences(private val context: Context) {
    private val store = context.applicationContext.alertDataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = MutableStateFlow<AlertSettings?>(null)

    private val source: Flow<AlertSettings> = store.data.map { p ->
        val soundEnabledRaw = p[KEY_COUNTDOWN_SOUND]
        val soundTypeRaw = p[KEY_COUNTDOWN_SOUND_TYPE]
        // 兼容旧数据：旧开关 countdown_sound_enabled=false 且未设置新类型时视为静音
        val resolvedSoundType = when {
            soundTypeRaw != null -> CountdownSoundType.fromKey(soundTypeRaw)
            soundEnabledRaw == false -> CountdownSoundType.SILENT
            else -> CountdownSoundType.ALARM
        }
        AlertSettings(
            notify = p[KEY_NOTIFY] ?: true,
            vibrate = p[KEY_VIBRATE] ?: true,
            sound = p[KEY_SOUND] ?: true,
            paused = p[KEY_PAUSED] ?: false,
            distraction = p[KEY_DISTRACTION] ?: true,
            hrTimeout = p[KEY_HR_TIMEOUT] ?: true,
            disconnect = p[KEY_DISCONNECT] ?: true,
            stress = p[KEY_STRESS] ?: true,
            longStudy = p[KEY_LONG_STUDY] ?: true,
            pomodoro = p[KEY_POMODORO] ?: true,
            countdown = p[KEY_COUNTDOWN] ?: true,
            countdownSoundEnabled = soundEnabledRaw ?: (resolvedSoundType != CountdownSoundType.SILENT),
            countdownSoundType = resolvedSoundType,
            countdownVibrate = p[KEY_COUNTDOWN_VIBRATE] ?: true,
            lowFocus = p[KEY_LOW_FOCUS] ?: true,
            cooldownSec = p[KEY_COOLDOWN] ?: 120,
            stressThreshold = p[KEY_STRESS_THRESHOLD] ?: 65,
            longStudyMin = p[KEY_LONG_STUDY_MIN] ?: 90,
            distractionSec = p[KEY_DISTRACTION_SEC] ?: 30,
            lowFocusThreshold = p[KEY_LOW_FOCUS_THRESHOLD] ?: 45,
            lowFocusSec = p[KEY_LOW_FOCUS_SEC] ?: 30
        )
    }.distinctUntilChanged()

    init {
        scope.launch {
            source.catch {
                if (cache.value == null) cache.value = AlertSettings()
            }.collect { cache.value = it }
        }
    }

    val flow: Flow<AlertSettings> = cache.filterNotNull()

    val state: StateFlow<AlertSettings> = cache.filterNotNull()
        .stateIn(scope, SharingStarted.Eagerly, AlertSettings())

    suspend fun setNotify(v: Boolean) = store.edit { it[KEY_NOTIFY] = v }
    suspend fun setVibrate(v: Boolean) = store.edit { it[KEY_VIBRATE] = v }
    suspend fun setSound(v: Boolean) = store.edit { it[KEY_SOUND] = v }
    suspend fun setPaused(v: Boolean) = store.edit { it[KEY_PAUSED] = v }
    suspend fun setDistraction(v: Boolean) = store.edit { it[KEY_DISTRACTION] = v }
    suspend fun setHrTimeout(v: Boolean) = store.edit { it[KEY_HR_TIMEOUT] = v }
    suspend fun setDisconnect(v: Boolean) = store.edit { it[KEY_DISCONNECT] = v }
    suspend fun setStress(v: Boolean) = store.edit { it[KEY_STRESS] = v }
    suspend fun setLongStudy(v: Boolean) = store.edit { it[KEY_LONG_STUDY] = v }
    suspend fun setPomodoro(v: Boolean) = store.edit { it[KEY_POMODORO] = v }
    suspend fun setCountdown(v: Boolean) = store.edit { it[KEY_COUNTDOWN] = v }
    suspend fun setCountdownSoundEnabled(v: Boolean) = store.edit { p ->
        p[KEY_COUNTDOWN_SOUND] = v
        val current = p[KEY_COUNTDOWN_SOUND_TYPE]
        if (!v) {
            p[KEY_COUNTDOWN_SOUND_TYPE] = CountdownSoundType.SILENT.key
        } else if (current == null || current == CountdownSoundType.SILENT.key) {
            p[KEY_COUNTDOWN_SOUND_TYPE] = CountdownSoundType.ALARM.key
        }
    }
    suspend fun setCountdownSoundType(type: CountdownSoundType) = store.edit { p ->
        p[KEY_COUNTDOWN_SOUND_TYPE] = type.key
        p[KEY_COUNTDOWN_SOUND] = type != CountdownSoundType.SILENT
    }
    suspend fun setCountdownVibrate(v: Boolean) = store.edit { it[KEY_COUNTDOWN_VIBRATE] = v }
    suspend fun setLowFocus(v: Boolean) = store.edit { it[KEY_LOW_FOCUS] = v }
    suspend fun setCooldown(sec: Int) = store.edit { it[KEY_COOLDOWN] = sec.coerceIn(30, 1800) }
    suspend fun setStressThreshold(v: Int) = store.edit { it[KEY_STRESS_THRESHOLD] = v.coerceIn(45, 90) }
    suspend fun setLongStudyMin(v: Int) = store.edit { it[KEY_LONG_STUDY_MIN] = v.coerceIn(30, 240) }
    suspend fun setDistractionSec(v: Int) = store.edit { it[KEY_DISTRACTION_SEC] = v.coerceIn(10, 600) }
    suspend fun setLowFocusThreshold(v: Int) = store.edit { it[KEY_LOW_FOCUS_THRESHOLD] = v.coerceIn(25, 70) }
    suspend fun setLowFocusSec(v: Int) = store.edit { it[KEY_LOW_FOCUS_SEC] = v.coerceIn(10, 300) }

    companion object {
        private val KEY_NOTIFY = booleanPreferencesKey("notify")
        private val KEY_VIBRATE = booleanPreferencesKey("vibrate")
        private val KEY_SOUND = booleanPreferencesKey("sound")
        private val KEY_PAUSED = booleanPreferencesKey("paused")
        private val KEY_DISTRACTION = booleanPreferencesKey("distraction")
        private val KEY_HR_TIMEOUT = booleanPreferencesKey("hr_timeout")
        private val KEY_DISCONNECT = booleanPreferencesKey("disconnect")
        private val KEY_STRESS = booleanPreferencesKey("stress")
        private val KEY_LONG_STUDY = booleanPreferencesKey("long_study")
        private val KEY_POMODORO = booleanPreferencesKey("pomodoro")
        private val KEY_COUNTDOWN = booleanPreferencesKey("countdown")
        private val KEY_COUNTDOWN_SOUND = booleanPreferencesKey("countdown_sound_enabled")
        private val KEY_COUNTDOWN_SOUND_TYPE = stringPreferencesKey("countdown_sound_type")
        private val KEY_COUNTDOWN_VIBRATE = booleanPreferencesKey("countdown_vibrate")
        private val KEY_LOW_FOCUS = booleanPreferencesKey("low_focus")
        private val KEY_LOW_FOCUS_THRESHOLD = intPreferencesKey("low_focus_threshold")
        private val KEY_LOW_FOCUS_SEC = intPreferencesKey("low_focus_sec")
        private val KEY_COOLDOWN = intPreferencesKey("cooldown_sec")
        private val KEY_STRESS_THRESHOLD = intPreferencesKey("stress_threshold")
        private val KEY_LONG_STUDY_MIN = intPreferencesKey("long_study_min")
        private val KEY_DISTRACTION_SEC = intPreferencesKey("distraction_sec")
    }
}
