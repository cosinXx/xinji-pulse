package com.focusflow.app.widgets

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.focusflow.app.FocusFlowApp
import com.focusflow.app.MainActivity
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.data.prefs.WidgetState
import com.focusflow.app.data.prefs.WidgetStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val WidgetBg = Color(0xFF0A1416)
private val WidgetAccent = Color(0xFF7CF2C8)
private val WidgetText = Color(0xFFF2FAF7)
private val WidgetMuted = Color(0xFF8A9A96)

private fun store(context: Context): WidgetStateStore =
    (context.applicationContext as FocusFlowApp).container.widgetStateStore

private fun modifierBase(): GlanceModifier = GlanceModifier
    .fillMaxSize()
    .cornerRadius(24.dp)
    .background(WidgetBg)
    .padding(14.dp)
    .clickable(actionStartActivity<MainActivity>())

@androidx.compose.runtime.Composable
private fun WidgetTitle(text: String) {
    Text(
        text = text,
        style = TextStyle(
            color = ColorProvider(WidgetMuted),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    )
}

@androidx.compose.runtime.Composable
private fun WidgetValue(text: String, color: Color = WidgetText, size: Int = 24) {
    Text(
        text = text,
        style = TextStyle(
            color = ColorProvider(color),
            fontSize = size.sp,
            fontWeight = FontWeight.Bold
        )
    )
}

@androidx.compose.runtime.Composable
private fun WidgetSub(text: String) {
    Text(
        text = text,
        style = TextStyle(color = ColorProvider(WidgetMuted), fontSize = 11.sp)
    )
}

// ---------------- 1. 专注计时小组件 ----------------

class StudyTimerWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = store(context)
        provideContent {
            GlanceTheme {
                val state by store.flow.collectAsState(initial = WidgetState())
                Column(
                    modifier = modifierBase(),
                    verticalAlignment = Alignment.Vertical.CenterVertically
                ) {
                    WidgetTitle("今日累计专注时长")
                    Spacer(GlanceModifier.height(4.dp))
                    WidgetValue(TimeUtils.formatDurationHuman(state.todayStudySeconds * 1000L), WidgetAccent, 22)
                    Spacer(GlanceModifier.height(4.dp))
                    WidgetSub(
                        when {
                            state.isStudying -> if (state.focusScore != null) {
                                "专注中 · 专注力 ${state.focusScore}"
                            } else {
                                "专注中 · 专注度生成中"
                            }
                            state.isPaused -> "已暂停 · 点击继续"
                            else -> "今日尚未开始专注 · 点击开始"
                        }
                    )
                }
            }
        }
    }
}

class StudyTimerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StudyTimerWidget()
}

// ---------------- 2. 心率小组件 ----------------

class HeartRateWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = store(context)
        provideContent {
            GlanceTheme {
                val state by store.flow.collectAsState(initial = WidgetState())
                Column(
                    modifier = modifierBase(),
                    verticalAlignment = Alignment.Vertical.CenterVertically
                ) {
                    WidgetTitle("最近一次心率")
                    Spacer(GlanceModifier.height(4.dp))
                    if (state.lastHr != null) {
                        WidgetValue("${state.lastHr} BPM", WidgetText, 22)
                    } else {
                        WidgetValue("暂无数据", WidgetMuted, 18)
                    }
                    Spacer(GlanceModifier.height(4.dp))
                    WidgetSub(
                        when {
                            state.deviceConnected && state.lastHr != null ->
                                "已连接 ${state.deviceName ?: "设备"}"
                            state.deviceConnected ->
                                "已连接 · 等待心率读数"
                            state.lastHr != null && state.lastHrAt > 0 ->
                                "设备未连接 · ${TimeUtils.formatClockTime(state.lastHrAt)} 更新"
                            else -> "未连接心率设备"
                        }
                    )
                }
            }
        }
    }
}

class HeartRateWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HeartRateWidget()
}

// ---------------- 3. 专注状态小组件 ----------------

class FocusWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = store(context)
        provideContent {
            GlanceTheme {
                val state by store.flow.collectAsState(initial = WidgetState())
                Column(
                    modifier = modifierBase(),
                    verticalAlignment = Alignment.Vertical.CenterVertically
                ) {
                    WidgetTitle("心迹 PULSE")
                    Spacer(GlanceModifier.height(4.dp))
                    if (state.focusScore != null) {
                        WidgetValue("${state.focusScore}", WidgetAccent, 26)
                    } else {
                        WidgetValue("暂无", WidgetMuted, 20)
                    }
                    Spacer(GlanceModifier.height(4.dp))
                    WidgetSub(
                        if (state.focusScore != null) {
                            "行为估算 · 可信度 ${(state.focusConfidence.coerceIn(0f, 1f) * 100).toInt()}%"
                        } else {
                            "开始专注 1 分钟后生成"
                        }
                    )
                }
            }
        }
    }
}

class FocusWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FocusWidget()
}

// ---------------- 4. 重要日期小组件 ----------------

class ImportantDateWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = store(context)
        provideContent {
            GlanceTheme {
                val state by store.flow.collectAsState(initial = WidgetState())
                Column(
                    modifier = modifierBase(),
                    verticalAlignment = Alignment.Vertical.CenterVertically
                ) {
                    WidgetTitle(state.nextDateTitle?.let { "距离 $it" } ?: "重要日期")
                    Spacer(GlanceModifier.height(4.dp))
                    val epochDay = state.nextDateEpochDay
                    if (epochDay != null) {
                        val days = TimeUtils.daysUntil(epochDay)
                        WidgetValue(
                            when {
                                days > 0 -> "还有 $days 天"
                                days == 0L -> "就是今天"
                                else -> "已过去 ${-days} 天"
                            },
                            WidgetAccent,
                            22
                        )
                        Spacer(GlanceModifier.height(4.dp))
                        WidgetSub(TimeUtils.formatEpochDay(epochDay))
                    } else {
                        WidgetValue("未设置", WidgetMuted, 20)
                        Spacer(GlanceModifier.height(4.dp))
                        WidgetSub("在「专注 → 重要日期」中添加")
                    }
                }
            }
        }
    }
}

class ImportantDateWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ImportantDateWidget()
}

// ---------------- 5. 快捷启动小组件 ----------------

class QuickStartWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = store(context)
        val appContext = context.applicationContext
        provideContent {
            GlanceTheme {
                val state by store.flow.collectAsState(initial = WidgetState())
                val actionValue = when {
                    state.isStudying -> QuickActionReceiver.ACTION_PAUSE
                    state.isPaused -> QuickActionReceiver.ACTION_RESUME
                    else -> QuickActionReceiver.ACTION_START
                }
                val intent = Intent(appContext, QuickActionReceiver::class.java).apply {
                    action = "com.focusflow.app.action.QUICK_TOGGLE"
                    putExtra("action", actionValue)
                }
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .cornerRadius(24.dp)
                        .background(WidgetBg)
                        .padding(14.dp)
                        .clickable(actionSendBroadcast(intent)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        WidgetTitle("心迹 PULSE")
                        Spacer(GlanceModifier.height(6.dp))
                        WidgetValue(
                            when {
                                state.isStudying -> "暂停专注"
                                state.isPaused -> "继续专注"
                                else -> "开始专注"
                            },
                            WidgetAccent,
                            20
                        )
                        Spacer(GlanceModifier.height(4.dp))
                        WidgetSub(
                            when {
                                state.isStudying && state.focusScore != null -> "专注力 ${state.focusScore}"
                                state.isStudying -> "专注中"
                                state.isPaused -> "已暂停 · 点击继续"
                                else -> "点击直接开始"
                            }
                        )
                    }
                }
            }
        }
    }
}

class QuickStartWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickStartWidget()
}

/** 桌面快捷启动小组件的广播接收器：无需打开应用即可开始/暂停/继续专注 */
class QuickActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext as? FocusFlowApp ?: run {
            pending.finish()
            return
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            try {
                val action = intent.getStringExtra("action") ?: when (intent.action) {
                    "com.focusflow.app.action.PAUSE" -> ACTION_PAUSE
                    "com.focusflow.app.action.START" -> ACTION_START
                    else -> null
                }
                val manager = app.container.studySessionManager
                when (action) {
                    ACTION_PAUSE -> manager.togglePauseFromExternal()
                    ACTION_START -> manager.startFromExternal()
                    ACTION_RESUME -> manager.resumeFromExternal()
                }
                app.container.widgetUpdater.requestUpdate(force = true)
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_START = "start"
        const val ACTION_PAUSE = "pause"
        const val ACTION_RESUME = "resume"
    }
}
