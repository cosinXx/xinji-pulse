package com.focusflow.app.algorithms

/**
 * 前台应用事件（由 UsageStats 事件流转换而来）。
 */
data class ForegroundEvent(
    val timestamp: Long,
    val packageName: String,
    val type: ForegroundEventType
)

enum class ForegroundEventType { FOREGROUND, BACKGROUND }

/** 当前前台应用采样结果 */
data class ForegroundState(
    val packageName: String?,
    val isSelf: Boolean,
    val known: Boolean
)

/**
 * 前台应用追踪器：按时间顺序应用 FOREGROUND / BACKGROUND 事件，维护当前前台包名。
 */
class ForegroundTracker {
    var currentPackage: String? = null
        private set

    fun apply(events: List<ForegroundEvent>): String? {
        for (e in events.sortedBy { it.timestamp }) {
            when (e.type) {
                ForegroundEventType.FOREGROUND -> currentPackage = e.packageName
                ForegroundEventType.BACKGROUND -> {
                    if (currentPackage == e.packageName) currentPackage = null
                }
            }
        }
        return currentPackage
    }

    fun reset() {
        currentPackage = null
    }
}

/**
 * 行为追踪器（v5.1 升级，参考 Mark et al. 2005/2008/2014 / Bailey & Konstan 2006 /
 * Okoshi et al. 2015 / Ariga & Lleras 2011 / Leroy 2009）：
 *  - 时钟回拨防护（now < lastSampleAt 时自动钳位，防止负时长）；
 *  - 辅助工具切换识别（查词/计算器/笔记/日历等，低权重计入连续性，不计入分心）；
 *  - 跨暂停边界与分心段合并（暂停前处于分心状态，恢复后仍在同一分心应用时合并为同一段）；
 *  - 有效微休息统计（30s..300s 暂停记为心流恢复微休息）；
 *  - 记录最近一次离开分心应用的时间戳（供注意力残留指数衰减使用）。
 */
class BehaviorTracker {

    var switchCount: Int = 0
        private set

    /** 辅助工具切换次数（查词/计算器/笔记等，低权重计入连续性） */
    var toolSwitchCount: Int = 0
        private set

    var distractionCount: Int = 0
        private set

    var distractionAccumulatedMs: Long = 0L
        private set

    var distractionSince: Long = 0L
        private set

    var lastForegroundPkg: String? = null
        private set

    /** 最近一次离开分心应用的时间戳（毫秒，Leroy 2009 注意力残留衰减起点） */
    var lastDistractionEndedAt: Long? = null
        private set

    /** 有效微休息累计时长（毫秒，Ariga & Lleras 2011） */
    var microBreakAccumulatedMs: Long = 0L
        private set

    private var lastSampleAt: Long = 0L
    private var pausedAt: Long = 0L
    private var pausedInDistraction: Boolean = false
    private var pausedDistractionPkg: String? = null

    data class SampleResult(
        val switchAdded: Boolean,
        val toolSwitchAdded: Boolean = false,
        val distractionStarted: Boolean,
        val distractionEnded: Boolean,
        val distractionEntryAdded: Boolean
    )

    fun onSample(
        now: Long,
        pkg: String?,
        isDistraction: Boolean,
        known: Boolean
    ): SampleResult {
        if (!known) {
            return SampleResult(
                switchAdded = false,
                toolSwitchAdded = false,
                distractionStarted = false,
                distractionEnded = false,
                distractionEntryAdded = false
            )
        }

        // 时钟回拨防护
        val safeNow = if (lastSampleAt > 0L && now < lastSampleAt) lastSampleAt else now
        lastSampleAt = safeNow

        var switchAdded = false
        var toolSwitchAdded = false
        var distractionStarted = false
        var distractionEnded = false
        var distractionEntryAdded = false

        // 跨暂停边界合并：若暂停前处于分心状态且恢复后仍在同一分心应用，合并为同一分心段
        if (pausedInDistraction) {
            pausedInDistraction = false
            if (isDistraction && pkg != null && pkg == pausedDistractionPkg) {
                if (distractionSince == 0L) {
                    distractionSince = safeNow
                }
                lastForegroundPkg = pkg
                pausedDistractionPkg = null
                return SampleResult(
                    switchAdded = false,
                    toolSwitchAdded = false,
                    distractionStarted = false,
                    distractionEnded = false,
                    distractionEntryAdded = false
                )
            } else {
                // 暂停期间已离开分心应用：结算暂停前已累计的分心段
                if (distractionSince > 0L) {
                    distractionAccumulatedMs += (pausedAt - distractionSince).coerceAtLeast(0L)
                    distractionSince = 0L
                }
                lastDistractionEndedAt = pausedAt
                distractionEnded = true
                pausedDistractionPkg = null
                lastForegroundPkg = null
            }
        }

        // 前台应用切换统计（切回本应用 pkg == null 不计数）
        val prevPkg = lastForegroundPkg
        if (pkg != null) {
            if (prevPkg != null && prevPkg != pkg) {
                if (isAuxiliaryTool(pkg)) {
                    toolSwitchCount++
                    toolSwitchAdded = true
                } else {
                    switchCount++
                    switchAdded = true
                }
            }
            lastForegroundPkg = pkg
        }

        // 分心状态机
        if (isDistraction) {
            if (distractionSince == 0L) {
                distractionSince = safeNow
                distractionStarted = true
                distractionCount++
                distractionEntryAdded = true
            } else if (pkg != null && prevPkg != null && prevPkg != pkg) {
                distractionCount++
                distractionEntryAdded = true
            }
        } else {
            if (distractionSince > 0L) {
                distractionAccumulatedMs += (safeNow - distractionSince).coerceAtLeast(0L)
                distractionSince = 0L
                lastDistractionEndedAt = safeNow
                distractionEnded = true
            }
        }

        return SampleResult(
            switchAdded = switchAdded,
            toolSwitchAdded = toolSwitchAdded,
            distractionStarted = distractionStarted,
            distractionEnded = distractionEnded,
            distractionEntryAdded = distractionEntryAdded
        )
    }

    fun onPause(now: Long) {
        val safeNow = if (lastSampleAt > 0L && now < lastSampleAt) lastSampleAt else now
        pausedAt = safeNow
        if (distractionSince > 0L) {
            distractionAccumulatedMs += (safeNow - distractionSince).coerceAtLeast(0L)
            distractionSince = 0L
            pausedInDistraction = true
            pausedDistractionPkg = lastForegroundPkg
        } else {
            lastForegroundPkg = null
        }
    }

    fun onResume(now: Long = 0L) {
        if (now > 0L && pausedAt > 0L) {
            val pauseDuration = (now - pausedAt).coerceAtLeast(0L)
            // Ariga & Lleras (2011)：30s..300s 暂停记为有效微休息
            if (pauseDuration in MIN_MICRO_BREAK_MS..MAX_MICRO_BREAK_MS) {
                microBreakAccumulatedMs += pauseDuration
            }
        }
        pausedAt = 0L
    }

    fun activeDistractionMs(now: Long): Long {
        val ongoing = if (distractionSince > 0L) (now - distractionSince).coerceAtLeast(0L) else 0L
        return distractionAccumulatedMs + ongoing
    }

    fun reset() {
        switchCount = 0
        toolSwitchCount = 0
        distractionCount = 0
        distractionAccumulatedMs = 0L
        distractionSince = 0L
        lastForegroundPkg = null
        lastDistractionEndedAt = null
        microBreakAccumulatedMs = 0L
        lastSampleAt = 0L
        pausedAt = 0L
        pausedInDistraction = false
        pausedDistractionPkg = null
    }

    companion object {
        private const val MIN_MICRO_BREAK_MS = 30_000L
        private const val MAX_MICRO_BREAK_MS = 300_000L

        /** 辅助学习工具包名关键词（查词/计算器/笔记/日历等，低权重计入连续性） */
        private val AUXILIARY_KEYWORDS = listOf(
            "calculator", "dict", "youdao", "iciba", "notebook", "notes",
            "notion", "obsidian", "calendar", "clock", "alarm"
        )

        fun isAuxiliaryTool(pkg: String): Boolean {
            val lower = pkg.lowercase()
            return AUXILIARY_KEYWORDS.any { lower.contains(it) }
        }
    }
}
