package com.focusflow.app.widgets

import android.content.Context
import android.os.SystemClock
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.updateAll
import com.focusflow.app.data.prefs.WidgetState
import com.focusflow.app.data.prefs.WidgetStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 统一刷新 5 个桌面小组件（V6.3 轻量化）：
 *  - 内部 4 秒节流，避免高频刷新触发系统限制；
 *  - 对比上一次推送的 WidgetState 快照，只刷新数据真正变化的小组件，
 *    避免每次心率/专注度更新都重建全部 5 个 Glance 组件；
 *  - force=true 时忽略节流窗口（仍只刷新数据变化的小组件；首次无快照时刷新全部）。
 */
class WidgetUpdater(
    private val context: Context,
    private val store: WidgetStateStore? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastUpdate = AtomicLong(0L)
    private val lastPushed = AtomicReference<WidgetState?>(null)

    private fun stateStore(): WidgetStateStore? =
        store ?: (context.applicationContext as? com.focusflow.app.FocusFlowApp)?.container?.widgetStateStore

    fun requestUpdate(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        val last = lastUpdate.get()
        if (!force && now - last < 4_000L) return
        if (!lastUpdate.compareAndSet(last, now)) return
        scope.launch {
            runCatching {
                val current = stateStore()?.snapshot() ?: WidgetState()
                val previous = lastPushed.getAndSet(current)
                val targets = if (previous == null) {
                    allWidgets()
                } else {
                    changedWidgets(previous, current)
                }
                for (widget in targets) widget.updateAll(context)
            }.onFailure {
                // 刷新失败时不保留 lastPushed 推进，下次请求会重新尝试
                lastPushed.set(null)
            }
        }
    }

    private fun allWidgets(): List<GlanceAppWidget> = listOf(
        StudyTimerWidget(),
        HeartRateWidget(),
        FocusWidget(),
        ImportantDateWidget(),
        QuickStartWidget()
    )

    private fun changedWidgets(prev: WidgetState, cur: WidgetState): List<GlanceAppWidget> {
        val out = ArrayList<GlanceAppWidget>(5)
        if (prev.todayStudySeconds != cur.todayStudySeconds ||
            prev.isStudying != cur.isStudying ||
            prev.isPaused != cur.isPaused ||
            prev.focusScore != cur.focusScore
        ) {
            out.add(StudyTimerWidget())
        }
        if (prev.lastHr != cur.lastHr ||
            prev.lastHrAt != cur.lastHrAt ||
            prev.deviceConnected != cur.deviceConnected ||
            prev.deviceName != cur.deviceName
        ) {
            out.add(HeartRateWidget())
        }
        if (prev.focusScore != cur.focusScore || prev.focusConfidence != cur.focusConfidence) {
            out.add(FocusWidget())
        }
        if (prev.nextDateTitle != cur.nextDateTitle || prev.nextDateEpochDay != cur.nextDateEpochDay) {
            out.add(ImportantDateWidget())
        }
        if (prev.isStudying != cur.isStudying ||
            prev.isPaused != cur.isPaused ||
            prev.focusScore != cur.focusScore
        ) {
            out.add(QuickStartWidget())
        }
        return out
    }
}
