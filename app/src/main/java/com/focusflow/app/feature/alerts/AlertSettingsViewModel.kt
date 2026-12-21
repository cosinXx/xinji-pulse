package com.focusflow.app.feature.alerts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusflow.app.AppContainer
import com.focusflow.app.data.prefs.AlertSettings
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class AlertSettingsViewModel(private val container: AppContainer) : ViewModel() {

    val settings: StateFlow<AlertSettings> = container.alertPreferences.state

    private fun update(block: suspend () -> Unit) {
        viewModelScope.launch { runCatching { block() } }
    }

    fun setNotify(v: Boolean) = update { container.alertPreferences.setNotify(v) }
    fun setVibrate(v: Boolean) = update { container.alertPreferences.setVibrate(v) }
    fun setSound(v: Boolean) = update { container.alertPreferences.setSound(v) }
    fun setPaused(v: Boolean) = update { container.alertPreferences.setPaused(v) }
    fun setDistraction(v: Boolean) = update { container.alertPreferences.setDistraction(v) }
    fun setHrTimeout(v: Boolean) = update { container.alertPreferences.setHrTimeout(v) }
    fun setDisconnect(v: Boolean) = update { container.alertPreferences.setDisconnect(v) }
    fun setStress(v: Boolean) = update { container.alertPreferences.setStress(v) }
    fun setLongStudy(v: Boolean) = update { container.alertPreferences.setLongStudy(v) }
    fun setPomodoro(v: Boolean) = update { container.alertPreferences.setPomodoro(v) }
    fun setCountdown(v: Boolean) = update { container.alertPreferences.setCountdown(v) }
    fun setLowFocus(v: Boolean) = update { container.alertPreferences.setLowFocus(v) }
    fun setCooldown(sec: Int) = update { container.alertPreferences.setCooldown(sec) }
    fun setStressThreshold(v: Int) = update { container.alertPreferences.setStressThreshold(v) }
    fun setLongStudyMin(v: Int) = update { container.alertPreferences.setLongStudyMin(v) }
    fun setDistractionSec(v: Int) = update { container.alertPreferences.setDistractionSec(v) }
    fun setLowFocusThreshold(v: Int) = update { container.alertPreferences.setLowFocusThreshold(v) }
    fun setLowFocusSec(v: Int) = update { container.alertPreferences.setLowFocusSec(v) }

    /** 测试提醒：忽略暂停与冷却，按当前勾选的方式发送一次 */
    fun testAlert() {
        container.alertEngine.test()
    }
}
