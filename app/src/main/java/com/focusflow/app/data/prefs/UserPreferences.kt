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

private val Context.prefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "focusflow_prefs")

/** 应用设置 + 个人基线 + 校准偏置（全部本地保存） */
data class UserPrefs(
    /** 玻璃效果档位：full 完整模糊 / balanced 均衡 / lite 轻量 */
    val glassMode: String = "balanced",
    /** 主题：system 跟随系统 / dark 暗色 / light 亮色 */
    val themeMode: String = "system",
    val baselineRestingHr: Float? = null,
    val baselineHrvRmssd: Float? = null,
    val baselineLnRmssd: Float? = null,
    val baselineSdnn: Float? = null,
    val baselineHrMad: Float? = null,
    val baselineHrvMad: Float? = null,
    val baselineUpdatedAt: Long = 0L,
    val baselineSampleCount: Int = 0,
    /** 由用户主观反馈校准得到的偏置（-10..10） */
    val focusBias: Float = 0f,
    val stressBias: Float = 0f,
    /** 每日学习目标（分钟）；0 = 未设置目标（不强制、不参与完成度计算） */
    val dailyGoalMinutes: Int = 0,
    val autoReconnect: Boolean = true,
    /** 是否完成首次启动引导 */
    val onboardingCompleted: Boolean = false,
    /** 是否已阅读并同意《用户协议与隐私政策》（未同意不得进入主界面） */
    val termsAccepted: Boolean = false,
    /** 用户年龄（10–100）；null = 未填写。仅本机保存，用于算法先验与最大心率估算 */
    val userAge: Int? = null,
    /** 用户性别：male / female / other；空串 = 未填写 */
    val userGender: String = "",
    /** v6 规范静息基线会话（RestingBaselineCodec 编码字符串，最多 10 次；空串 = 尚未采集） */
    val restingBaselineSessions: String = "",
    /** v6 规范层已校准模型参数（SpecModelCodec 编码字符串；空串 = 尚未训练） */
    val specModelsRaw: String = "",
    /** v6 标注样本（LabeledSampleCodec 编码字符串；空串 = 尚无标注） */
    val labeledSamplesRaw: String = "",
    /** 首页顶部定制的倒计时日期 id（0 = 未定制，首页不显示重要日期） */
    val pinnedImportantDateId: Long = 0L
)

class UserPreferences(private val context: Context) {
    private val store = context.applicationContext.prefsDataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 内存缓存：只维护一份 DataStore 订阅，避免各页面重复映射/读取 */
    private val cache = MutableStateFlow<UserPrefs?>(null)

    private val source: Flow<UserPrefs> = store.data
        .map { p ->
            UserPrefs(
                glassMode = p[KEY_GLASS_MODE] ?: "balanced",
                themeMode = p[KEY_THEME_MODE] ?: "system",
                baselineRestingHr = p[KEY_BASE_HR],
                baselineHrvRmssd = p[KEY_BASE_HRV],
                baselineLnRmssd = p[KEY_BASE_LN_RMSSD],
                baselineSdnn = p[KEY_BASE_SDNN],
                baselineHrMad = p[KEY_BASE_HR_MAD],
                baselineHrvMad = p[KEY_BASE_HRV_MAD],
                baselineUpdatedAt = p[KEY_BASE_UPDATED] ?: 0L,
                baselineSampleCount = p[KEY_BASE_COUNT] ?: 0,
                focusBias = p[KEY_FOCUS_BIAS] ?: 0f,
                stressBias = p[KEY_STRESS_BIAS] ?: 0f,
                dailyGoalMinutes = p[KEY_DAILY_GOAL] ?: 0,
                autoReconnect = p[KEY_AUTO_RECONNECT] ?: true,
                onboardingCompleted = p[KEY_ONBOARDING_DONE] ?: false,
                termsAccepted = p[KEY_TERMS_ACCEPTED] ?: false,
                userAge = p[KEY_USER_AGE]?.takeIf { it in 10..100 },
                userGender = p[KEY_USER_GENDER] ?: "",
                restingBaselineSessions = p[KEY_RESTING_SESSIONS] ?: "",
                specModelsRaw = p[KEY_SPEC_MODELS] ?: "",
                labeledSamplesRaw = p[KEY_LABELED_SAMPLES] ?: "",
                pinnedImportantDateId = p[KEY_PINNED_DATE] ?: 0L
            )
        }
        .distinctUntilChanged()

    init {
        scope.launch {
            source.catch {
                if (cache.value == null) cache.value = UserPrefs()
            }.collect { cache.value = it }
        }
    }

    /** 首次真实数据加载完成前不发射默认值，避免启动状态机误判为新用户 */
    val flow: Flow<UserPrefs> = cache.filterNotNull()

    /** 共享 StateFlow 快照（UI 可直接收集，避免每个 ViewModel 重复建立订阅） */
    val state: StateFlow<UserPrefs> = cache.filterNotNull()
        .stateIn(scope, SharingStarted.Eagerly, UserPrefs())

    /** 读取当前设置快照（一次性，走内存缓存，不重复读盘） */
    suspend fun current(): UserPrefs = cache.filterNotNull().first()

    suspend fun setOnboardingCompleted(done: Boolean) {
        if (current().onboardingCompleted == done) return
        store.edit { it[KEY_ONBOARDING_DONE] = done }
    }

    suspend fun setTermsAccepted(accepted: Boolean) {
        if (current().termsAccepted == accepted) return
        store.edit { it[KEY_TERMS_ACCEPTED] = accepted }
    }

    suspend fun setGlassMode(mode: String) {
        if (current().glassMode == mode) return
        store.edit { it[KEY_GLASS_MODE] = mode }
    }

    suspend fun setThemeMode(mode: String) {
        val normalized = when (mode) {
            "light" -> "light"
            "dark" -> "dark"
            else -> "system"
        }
        if (current().themeMode == normalized) return
        store.edit { it[KEY_THEME_MODE] = normalized }
    }

    suspend fun setBaseline(
        restingHr: Float?,
        hrvRmssd: Float?,
        sampleCount: Int,
        updatedAt: Long,
        lnRmssd: Float? = null,
        sdnn: Float? = null,
        hrMad: Float? = null,
        hrvMad: Float? = null
    ) {
        store.edit { p ->
            if (restingHr != null) p[KEY_BASE_HR] = restingHr else p.remove(KEY_BASE_HR)
            if (hrvRmssd != null) p[KEY_BASE_HRV] = hrvRmssd else p.remove(KEY_BASE_HRV)
            if (lnRmssd != null) p[KEY_BASE_LN_RMSSD] = lnRmssd else p.remove(KEY_BASE_LN_RMSSD)
            if (sdnn != null) p[KEY_BASE_SDNN] = sdnn else p.remove(KEY_BASE_SDNN)
            if (hrMad != null) p[KEY_BASE_HR_MAD] = hrMad else p.remove(KEY_BASE_HR_MAD)
            if (hrvMad != null) p[KEY_BASE_HRV_MAD] = hrvMad else p.remove(KEY_BASE_HRV_MAD)
            p[KEY_BASE_COUNT] = sampleCount
            p[KEY_BASE_UPDATED] = updatedAt
        }
    }

    suspend fun setBias(focusBias: Float, stressBias: Float) {
        val cur = current()
        if (cur.focusBias == focusBias && cur.stressBias == stressBias) return
        store.edit { p ->
            p[KEY_FOCUS_BIAS] = focusBias
            p[KEY_STRESS_BIAS] = stressBias
        }
    }

    suspend fun setDailyGoalMinutes(minutes: Int) {
        if (current().dailyGoalMinutes == minutes) return
        store.edit { it[KEY_DAILY_GOAL] = minutes }
    }

    suspend fun setAutoReconnect(enabled: Boolean) {
        if (current().autoReconnect == enabled) return
        store.edit { it[KEY_AUTO_RECONNECT] = enabled }
    }

    /** 写入/清除用户基础信息（年龄、性别）；传 null 表示不修改，空串表示清除性别 */
    suspend fun setUserProfile(age: Int?, gender: String?) {
        val cur = current()
        val nextAge = if (age != null) age.takeIf { it in 10..100 } else cur.userAge
        val nextGender = if (gender != null) {
            if (gender in setOf("male", "female", "other")) gender else ""
        } else cur.userGender
        if (nextAge == cur.userAge && nextGender == cur.userGender) return
        store.edit { p ->
            if (age != null) {
                if (age in 10..100) p[KEY_USER_AGE] = age else p.remove(KEY_USER_AGE)
            }
            if (gender != null) {
                if (gender in setOf("male", "female", "other")) p[KEY_USER_GENDER] = gender
                else p.remove(KEY_USER_GENDER)
            }
        }
    }

    /** 仅更新年龄；null 或超出 10..100 视为清除 */
    suspend fun setUserAge(age: Int?) {
        val normalized = age?.takeIf { it in 10..100 }
        if (current().userAge == normalized) return
        store.edit { p ->
            if (normalized != null) p[KEY_USER_AGE] = normalized else p.remove(KEY_USER_AGE)
        }
    }

    suspend fun setRestingBaselineSessions(raw: String) = store.edit { p ->
        if (raw.isEmpty()) p.remove(KEY_RESTING_SESSIONS) else p[KEY_RESTING_SESSIONS] = raw
    }

    suspend fun setSpecModelsRaw(raw: String) = store.edit { p ->
        if (raw.isEmpty()) p.remove(KEY_SPEC_MODELS) else p[KEY_SPEC_MODELS] = raw
    }

    suspend fun setLabeledSamplesRaw(raw: String) = store.edit { p ->
        if (raw.isEmpty()) p.remove(KEY_LABELED_SAMPLES) else p[KEY_LABELED_SAMPLES] = raw
    }

    /** 定制首页顶部倒计时的重要日期；0 表示取消定制（首页不显示） */
    suspend fun setPinnedImportantDateId(id: Long) {
        val normalized = id.coerceAtLeast(0L)
        if (current().pinnedImportantDateId == normalized) return
        store.edit { p ->
            if (normalized > 0L) p[KEY_PINNED_DATE] = normalized else p.remove(KEY_PINNED_DATE)
        }
    }

    /** 合并写入规范模型与标注样本（单次 DataStore 事务，避免连续两次写盘） */
    suspend fun setSpecState(modelsRaw: String, samplesRaw: String? = null) {
        store.edit { p ->
            if (modelsRaw.isEmpty()) p.remove(KEY_SPEC_MODELS) else p[KEY_SPEC_MODELS] = modelsRaw
            if (samplesRaw != null) {
                if (samplesRaw.isEmpty()) p.remove(KEY_LABELED_SAMPLES) else p[KEY_LABELED_SAMPLES] = samplesRaw
            }
        }
    }

    suspend fun clearBaseline() {
        store.edit { p ->
            p.remove(KEY_BASE_HR)
            p.remove(KEY_BASE_HRV)
            p.remove(KEY_BASE_LN_RMSSD)
            p.remove(KEY_BASE_SDNN)
            p.remove(KEY_BASE_HR_MAD)
            p.remove(KEY_BASE_HRV_MAD)
            p.remove(KEY_BASE_COUNT)
            p.remove(KEY_BASE_UPDATED)
            p.remove(KEY_FOCUS_BIAS)
            p.remove(KEY_STRESS_BIAS)
            p.remove(KEY_RESTING_SESSIONS)
        }
    }

    companion object {
        private val KEY_GLASS_MODE = stringPreferencesKey("glass_mode")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_BASE_HR = floatPreferencesKey("baseline_resting_hr")
        private val KEY_BASE_HRV = floatPreferencesKey("baseline_hrv_rmssd")
        private val KEY_BASE_LN_RMSSD = floatPreferencesKey("baseline_ln_rmssd")
        private val KEY_BASE_SDNN = floatPreferencesKey("baseline_sdnn")
        private val KEY_BASE_HR_MAD = floatPreferencesKey("baseline_hr_mad")
        private val KEY_BASE_HRV_MAD = floatPreferencesKey("baseline_hrv_mad")
        private val KEY_BASE_UPDATED = longPreferencesKey("baseline_updated_at")
        private val KEY_BASE_COUNT = intPreferencesKey("baseline_sample_count")
        private val KEY_FOCUS_BIAS = floatPreferencesKey("focus_bias")
        private val KEY_STRESS_BIAS = floatPreferencesKey("stress_bias")
        private val KEY_DAILY_GOAL = intPreferencesKey("daily_goal_minutes")
        private val KEY_AUTO_RECONNECT = booleanPrefsKey("auto_reconnect")
        private val KEY_ONBOARDING_DONE = booleanPrefsKey("onboarding_completed")
        private val KEY_TERMS_ACCEPTED = booleanPrefsKey("terms_accepted")
        private val KEY_USER_AGE = intPreferencesKey("user_age")
        private val KEY_USER_GENDER = stringPreferencesKey("user_gender")
        private val KEY_RESTING_SESSIONS = stringPreferencesKey("resting_baseline_sessions")
        private val KEY_SPEC_MODELS = stringPreferencesKey("spec_models_raw")
        private val KEY_LABELED_SAMPLES = stringPreferencesKey("labeled_samples_raw")
        private val KEY_PINNED_DATE = longPreferencesKey("pinned_important_date_id")
    }
}

private fun booleanPrefsKey(name: String) =
    androidx.datastore.preferences.core.booleanPreferencesKey(name)
