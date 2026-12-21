package com.focusflow.app.widgets

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.focusflow.app.FocusFlowApp
import com.focusflow.app.core.TimeUtils
import java.util.concurrent.TimeUnit

/**
 * 桌面小组件周期刷新（WorkManager 最小周期 15 分钟）：
 * 系统小组件本身有刷新频率限制，不能像应用内一样每秒刷新；
 * 关键变化（开始/暂停/结束学习、收到心率）由应用内主动推送，本 Worker 负责兜底刷新日期与今日时长。
 */
class WidgetRefreshWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? FocusFlowApp ?: return Result.success()
        return try {
            val container = app.container
            val todayMs = container.analyticsRepository.todayStudyMs()
            container.widgetStateStore.updateTodayStudy(todayMs / 1000)
            val dates = container.timerRepository.getDates()
            val today = TimeUtils.epochDay(System.currentTimeMillis())
            val next = dates.filter { it.targetEpochDay >= today }.minByOrNull { it.targetEpochDay }
            container.widgetStateStore.updateNextDate(next?.title, next?.targetEpochDay)
            // 仅刷新数据实际变化的小组件；force 仅绕过 4 秒节流，不强制重建全部
            container.widgetUpdater.requestUpdate(force = true)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "widget_periodic_refresh"

        fun schedule(context: Context) {
            try {
                val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            } catch (_: Exception) {
            }
        }
    }
}
