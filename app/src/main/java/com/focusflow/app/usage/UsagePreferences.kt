package com.focusflow.app.usage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.usageDataStore: DataStore<Preferences> by preferencesDataStore(name = "usage_prefs")

/** 应用分类（用户可自行修改，未设置时使用 [AppClassifier] 自动推断） */
enum class AppCategory(val key: String, val label: String) {
    STUDY("STUDY", "学习教育"),
    PRODUCTIVITY("PRODUCTIVITY", "效率工具"),
    ENTERTAINMENT("ENTERTAINMENT", "娱乐影音"),
    SOCIAL("SOCIAL", "社交沟通"),
    GAME("GAME", "游戏"),
    TRAVEL("TRAVEL", "出行交通"),
    LIFESTYLE("LIFESTYLE", "生活服务"),
    SYSTEM("SYSTEM", "系统工具"),
    OTHER("OTHER", "其他"),
    UNKNOWN("UNKNOWN", "暂无法判断");

    companion object {
        fun fromKey(key: String?): AppCategory = when (key) {
            // 兼容旧版本 key：WORK（工作）→ PRODUCTIVITY，TOOL（工具）→ SYSTEM
            "WORK" -> PRODUCTIVITY
            "TOOL" -> SYSTEM
            else -> entries.firstOrNull { it.key == key } ?: OTHER
        }
    }
}

/**
 * 专注属性：与「应用类别」相互独立。
 * 类别描述应用是「什么」，专注属性描述它对自习是「专注 / 中性 / 分心 / 不参与统计」。
 */
enum class AppFocusAttribute(val key: String, val label: String) {
    FOCUS("FOCUS", "专注应用"),
    NEUTRAL("NEUTRAL", "中性应用"),
    DISTRACTION("DISTRACTION", "分心应用"),
    EXCLUDED("EXCLUDED", "不参与统计");

    companion object {
        fun fromKey(key: String?): AppFocusAttribute =
            entries.firstOrNull { it.key == key } ?: NEUTRAL
    }
}

data class UsageSettings(
    /** 用户手动指定的类别：packageName -> AppCategory.key（优先级高于自动分类） */
    val categories: Map<String, String> = emptyMap(),
    /** 用户手动指定的专注属性：packageName -> AppFocusAttribute.key（优先级最高） */
    val focusAttributes: Map<String, String> = emptyMap(),
    /** 自习白名单：允许在自习期间正常使用，不记为分心（旧版本设置，保留兼容） */
    val whitelist: Set<String> = emptySet(),
    /** 用户手动勾选的分心应用（旧版本设置，保留兼容） */
    val distraction: Set<String> = emptySet(),
    /** 用户手动取消的分心应用（旧版本设置，保留兼容） */
    val distractionOptOut: Set<String> = emptySet()
) {
    /** 用户手动设置的类别；未设置返回 null */
    fun manualCategoryOf(pkg: String): AppCategory? = categories[pkg]?.let { AppCategory.fromKey(it) }

    /** 生效类别：用户手动设置优先，其次自动分类，无法判断归入「暂无法判断」 */
    fun categoryOf(pkg: String, label: String? = null): AppCategory =
        manualCategoryOf(pkg) ?: AppClassifier.classify(pkg, label) ?: AppCategory.UNKNOWN

    /** 类别是否来自自动推断（用于 UI 标注「自动」） */
    fun isAutoCategory(pkg: String): Boolean = categories[pkg] == null

    fun isWhitelisted(pkg: String): Boolean = whitelist.contains(pkg)

    /** 用户手动设置的专注属性；未设置或值非法返回 null */
    fun manualFocusAttributeOf(pkg: String): AppFocusAttribute? =
        focusAttributes[pkg]?.let { key -> AppFocusAttribute.entries.firstOrNull { it.key == key } }

    /**
     * 生效专注属性：
     * 1. 用户手动设置的专注属性（新设置）优先级最高；
     * 2. 旧版本设置（仅当无新属性时生效）：白名单 → 专注，手动分心 → 分心，手动取消 → 中性；
     * 3. 默认建议（基于生效类别）：学习教育 → 专注；娱乐影音 / 游戏 / 社交沟通 → 分心；其余 → 中性。
     */
    fun focusAttributeOf(pkg: String, label: String? = null): AppFocusAttribute {
        manualFocusAttributeOf(pkg)?.let { return it }
        if (isWhitelisted(pkg)) return AppFocusAttribute.FOCUS
        if (distraction.contains(pkg)) return AppFocusAttribute.DISTRACTION
        if (distractionOptOut.contains(pkg)) return AppFocusAttribute.NEUTRAL
        return when (categoryOf(pkg, label)) {
            AppCategory.STUDY -> AppFocusAttribute.FOCUS
            AppCategory.ENTERTAINMENT, AppCategory.GAME, AppCategory.SOCIAL -> AppFocusAttribute.DISTRACTION
            else -> AppFocusAttribute.NEUTRAL
        }
    }

    /** 是否计为分心应用：属性为分心且不在白名单中 */
    fun isDistraction(pkg: String, label: String? = null): Boolean =
        focusAttributeOf(pkg, label) == AppFocusAttribute.DISTRACTION && !isWhitelisted(pkg)
}

class UsagePreferences(private val context: Context) {
    private val store = context.applicationContext.usageDataStore

    val flow: Flow<UsageSettings> = store.data.map { p ->
        UsageSettings(
            categories = parsePairs(p[KEY_CATEGORIES]),
            focusAttributes = parsePairs(p[KEY_FOCUS_ATTRIBUTES]),
            whitelist = p[KEY_WHITELIST] ?: emptySet(),
            distraction = p[KEY_DISTRACTION] ?: emptySet(),
            distractionOptOut = p[KEY_DISTRACTION_OPT_OUT] ?: emptySet()
        )
    }

    suspend fun setCategory(pkg: String, category: AppCategory) {
        store.edit { p ->
            val current = (p[KEY_CATEGORIES] ?: emptySet()).filterNot { it.startsWith("$pkg|") }.toMutableSet()
            // 始终写入用户选择（包括「其他」），保证用户选择优先于自动分类
            current.add("$pkg|${category.key}")
            p[KEY_CATEGORIES] = current
        }
    }

    /** 清除手动分类，恢复自动推断 */
    suspend fun clearCategory(pkg: String) {
        store.edit { p ->
            val current = (p[KEY_CATEGORIES] ?: emptySet()).filterNot { it.startsWith("$pkg|") }.toSet()
            p[KEY_CATEGORIES] = current
        }
    }

    suspend fun setFocusAttribute(pkg: String, attr: AppFocusAttribute) {
        store.edit { p ->
            val current = (p[KEY_FOCUS_ATTRIBUTES] ?: emptySet())
                .filterNot { it.startsWith("$pkg|") }
                .toMutableSet()
            current.add("$pkg|${attr.key}")
            p[KEY_FOCUS_ATTRIBUTES] = current
        }
    }

    /** 清除手动专注属性，恢复默认建议 / 旧版本兼容规则 */
    suspend fun clearFocusAttribute(pkg: String) {
        store.edit { p ->
            val current = (p[KEY_FOCUS_ATTRIBUTES] ?: emptySet())
                .filterNot { it.startsWith("$pkg|") }
                .toSet()
            p[KEY_FOCUS_ATTRIBUTES] = current
        }
    }

    suspend fun setWhitelist(pkg: String, enabled: Boolean) {
        store.edit { p ->
            val current = (p[KEY_WHITELIST] ?: emptySet()).toMutableSet()
            if (enabled) current.add(pkg) else current.remove(pkg)
            p[KEY_WHITELIST] = current
        }
    }

    suspend fun setDistraction(pkg: String, enabled: Boolean) {
        store.edit { p ->
            val distraction = (p[KEY_DISTRACTION] ?: emptySet()).toMutableSet()
            val optOut = (p[KEY_DISTRACTION_OPT_OUT] ?: emptySet()).toMutableSet()
            if (enabled) {
                distraction.add(pkg)
                optOut.remove(pkg)
            } else {
                distraction.remove(pkg)
                optOut.add(pkg)
            }
            p[KEY_DISTRACTION] = distraction
            p[KEY_DISTRACTION_OPT_OUT] = optOut
        }
    }

    suspend fun clear() {
        store.edit { it.clear() }
    }

    private fun parsePairs(raw: Set<String>?): Map<String, String> =
        (raw ?: emptySet()).mapNotNull { entry ->
            val idx = entry.indexOf('|')
            if (idx <= 0 || idx >= entry.length - 1) null else entry.substring(0, idx) to entry.substring(idx + 1)
        }.toMap()

    companion object {
        private val KEY_CATEGORIES = stringSetPreferencesKey("categories")
        private val KEY_FOCUS_ATTRIBUTES = stringSetPreferencesKey("focus_attributes")
        private val KEY_WHITELIST = stringSetPreferencesKey("whitelist")
        private val KEY_DISTRACTION = stringSetPreferencesKey("distraction")
        private val KEY_DISTRACTION_OPT_OUT = stringSetPreferencesKey("distraction_opt_out")
    }
}
