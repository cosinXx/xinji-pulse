package com.focusflow.app

import android.content.Context
import com.focusflow.app.alerts.AlertEngine
import com.focusflow.app.algorithms.AlgorithmEngine
import com.focusflow.app.algorithms.BaselineManager
import com.focusflow.app.analytics.AnalyticsRepository
import com.focusflow.app.bluetooth.BleManager
import com.focusflow.app.data.DataExporter
import com.focusflow.app.data.db.AppDatabase
import com.focusflow.app.data.prefs.AlertPreferences
import com.focusflow.app.data.prefs.UserPreferences
import com.focusflow.app.data.prefs.WidgetStateStore
import com.focusflow.app.data.repository.CachedSpecModelRepository
import com.focusflow.app.data.repository.DeviceRepository
import com.focusflow.app.data.repository.HealthRepository
import com.focusflow.app.data.repository.StudyRepository
import com.focusflow.app.data.repository.TimerRepository
import com.focusflow.app.timer.CountdownEngine
import com.focusflow.app.timer.PomodoroEngine
import com.focusflow.app.timer.StopwatchEngine
import com.focusflow.app.timer.StudySessionManager
import com.focusflow.app.timer.TimerStateStore
import com.focusflow.app.usage.UsagePreferences
import com.focusflow.app.usage.UsageStatsRepository
import com.focusflow.app.widgets.WidgetUpdater

/**
 * 手动依赖容器（替代 Hilt，避免 AGP 9 + KSP 注解处理器额外风险）：
 * 所有单例在此集中创建，生命周期与 Application 一致。
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val database: AppDatabase = AppDatabase.get(appContext)
    val preferences = UserPreferences(appContext)
    val alertPreferences = AlertPreferences(appContext)
    val usagePreferences = UsagePreferences(appContext)
    val widgetStateStore = WidgetStateStore(appContext)

    val healthRepository = HealthRepository(database.heartRateDao(), database.metricDao())
    val timerRepository = TimerRepository(database.timerRecordDao(), database.importantDateDao())
    val deviceRepository = DeviceRepository(database.deviceDao())
    val studyRepository = StudyRepository(
        sessionDao = database.studySessionDao(),
        hrDao = database.heartRateDao(),
        metricDao = database.metricDao(),
        calibrationDao = database.calibrationDao(),
        preferences = preferences
    )
    val usageRepository = UsageStatsRepository(appContext, usagePreferences)
    val analyticsRepository = AnalyticsRepository(
        sessionDao = database.studySessionDao(),
        hrDao = database.heartRateDao(),
        metricDao = database.metricDao(),
        usageRepository = usageRepository
    )

    val bleManager = BleManager(appContext)
    val algorithmEngine = AlgorithmEngine()
    val baselineManager = BaselineManager(preferences, healthRepository)
    val specModelRepository = CachedSpecModelRepository(preferences)
    val widgetUpdater = WidgetUpdater(appContext, widgetStateStore)

    val alertEngine = AlertEngine(appContext, alertPreferences)

    val timerStateStore = TimerStateStore(appContext)
    val stopwatchEngine = StopwatchEngine(timerRepository, timerStateStore)
    val countdownEngine = CountdownEngine(appContext, timerRepository, timerStateStore, alertEngine)
    val pomodoroEngine = PomodoroEngine(timerRepository, timerStateStore, alertEngine)

    val dataExporter = DataExporter(appContext, database, healthRepository, studyRepository, timerRepository, deviceRepository)

    val studySessionManager = StudySessionManager(appContext, this)
}
