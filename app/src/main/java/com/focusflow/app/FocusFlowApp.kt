package com.focusflow.app

import android.app.Application
import com.focusflow.app.core.PerformanceRuntime
import com.focusflow.app.widgets.WidgetRefreshWorker

class FocusFlowApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // 关键状态恢复保持在主线程：仅做轻量回调注册与协程派发，重活在各自 Default / IO 线程执行
        container.alertEngine.initialize()
        container.studySessionManager.initialize()
        // WorkManager 首次获取实例与入队可能触发磁盘 / 调度器初始化，
        // 交给轻量后台守护线程，避免占用冷启动主线程；任务自带异常兜底，不回调主线程。
        PerformanceRuntime.runBackground {
            WidgetRefreshWorker.schedule(this)
        }
    }
}
