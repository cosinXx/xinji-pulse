package com.focusflow.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val Context.widgetDataStore: DataStore<Preferences> by preferencesDataStore(name = "widget_state")

/** 桌面小组件共享快照（Glance 小组件不能直接读 Room，用 DataStore 做单一数据源） */
data class WidgetState(
    val todayStudySeconds: Long = 0L,
    val isStudying: Boolean = false,
    val isPaused: Boolean = false,
    val lastHr: Int? = null,
    val lastHrAt: Long = 0L,
    val deviceConnected: Boolean = false,
    val deviceName: String? = null,
    val focusScore: Int? = null,
    val focusConfidence: Float = 0f,
    val nextDateTitle: String? = null,
    val nextDateEpochDay: Long? = null
)

class WidgetStateStore(private val context: Context) {
    private val store = context.applicationContext.widgetDataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = MutableStateFlow<WidgetState?>(null)

    private val source: Flow<WidgetState> = store.data.map { p ->
        WidgetState(
            todayStudySeconds = p[KEY_TODAY_STUDY] ?: 0L,
            isStudying = p[KEY_STUDYING] ?: false,
            isPaused = p[KEY_PAUSED] ?: false,
            lastHr = p[KEY_LAST_HR],
            lastHrAt = p[KEY_LAST_HR_AT] ?: 0L,
            deviceConnected = p[KEY_DEVICE_CONNECTED] ?: false,
            deviceName = p[KEY_DEVICE_NAME],
            focusScore = p[KEY_FOCUS_SCORE],
            focusConfidence = p[KEY_FOCUS_CONFIDENCE] ?: 0f,
            nextDateTitle = p[KEY_NEXT_DATE_TITLE],
            nextDateEpochDay = p[KEY_NEXT_DATE_EPOCH]
        )
    }.distinctUntilChanged()

    init {
        scope.launch {
            source.catch {
                if (cache.value == null) cache.value = WidgetState()
            }.collect { cache.value = it }
        }
    }

    val flow: Flow<WidgetState> = cache.filterNotNull()

    /** 共享 StateFlow 快照：WidgetUpdater 用它对比变化，只刷新受影响的小组件 */
    val state: StateFlow<WidgetState> = cache.filterNotNull()
        .stateIn(scope, SharingStarted.Eagerly, WidgetState())

    /** 读取最新快照（直接取 DataStore 内存态，保证写完立刻可见） */
    suspend fun snapshot(): WidgetState = source.first()

    suspend fun updateTodayStudy(seconds: Long) {
        if (cache.value?.todayStudySeconds == seconds) return
        store.edit { it[KEY_TODAY_STUDY] = seconds }
    }

    suspend fun updateStudyState(isStudying: Boolean, isPaused: Boolean) {
        val cur = cache.value
        if (cur != null && cur.isStudying == isStudying && cur.isPaused == isPaused) return
        store.edit {
            it[KEY_STUDYING] = isStudying
            it[KEY_PAUSED] = isPaused
        }
    }

    suspend fun updateHeartRate(hr: Int?, connected: Boolean, deviceName: String?) = store.edit {
        if (hr != null) {
            it[KEY_LAST_HR] = hr
            it[KEY_LAST_HR_AT] = System.currentTimeMillis()
        }
        it[KEY_DEVICE_CONNECTED] = connected
        if (deviceName != null) it[KEY_DEVICE_NAME] = deviceName
    }

    suspend fun updateFocus(score: Int?, confidence: Float) {
        val cur = cache.value
        if (cur != null && cur.focusScore == score && cur.focusConfidence == confidence) return
        store.edit {
            if (score != null) it[KEY_FOCUS_SCORE] = score else it.remove(KEY_FOCUS_SCORE)
            it[KEY_FOCUS_CONFIDENCE] = confidence
        }
    }

    suspend fun updateNextDate(title: String?, epochDay: Long?) {
        val cur = cache.value
        if (cur != null) {
            if (title != null && epochDay != null) {
                if (cur.nextDateTitle == title && cur.nextDateEpochDay == epochDay) return
            } else if (cur.nextDateTitle == null && cur.nextDateEpochDay == null) {
                return
            }
        }
        store.edit {
            if (title != null && epochDay != null) {
                it[KEY_NEXT_DATE_TITLE] = title
                it[KEY_NEXT_DATE_EPOCH] = epochDay
            } else {
                it.remove(KEY_NEXT_DATE_TITLE)
                it.remove(KEY_NEXT_DATE_EPOCH)
            }
        }
    }

    companion object {
        private val KEY_TODAY_STUDY = longPreferencesKey("today_study_seconds")
        private val KEY_STUDYING = androidx.datastore.preferences.core.booleanPreferencesKey("is_studying")
        private val KEY_PAUSED = androidx.datastore.preferences.core.booleanPreferencesKey("is_paused")
        private val KEY_LAST_HR = intPreferencesKey("last_hr")
        private val KEY_LAST_HR_AT = longPreferencesKey("last_hr_at")
        private val KEY_DEVICE_CONNECTED = androidx.datastore.preferences.core.booleanPreferencesKey("device_connected")
        private val KEY_DEVICE_NAME = stringPreferencesKey("device_name")
        private val KEY_FOCUS_SCORE = intPreferencesKey("focus_score")
        private val KEY_FOCUS_CONFIDENCE = floatPreferencesKey("focus_confidence")
        private val KEY_NEXT_DATE_TITLE = stringPreferencesKey("next_date_title")
        private val KEY_NEXT_DATE_EPOCH = longPreferencesKey("next_date_epoch_day")
    }
}
