package com.focusflow.app.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppClassifierTest {

    @Test
    fun classifyStudyApps() {
        assertEquals(AppCategory.STUDY, AppClassifier.classify("com.zhihu.android"))
        assertEquals(AppCategory.STUDY, AppClassifier.classify("com.tencent.weread"))
        assertEquals(AppCategory.STUDY, AppClassifier.classify("com.chaoxing.mobile"))
        assertEquals(AppCategory.STUDY, AppClassifier.classify("com.ichi2.anki"))
    }

    @Test
    fun classifyProductivityApps() {
        assertEquals(AppCategory.PRODUCTIVITY, AppClassifier.classify("com.alibaba.android.rimet"))
        assertEquals(AppCategory.PRODUCTIVITY, AppClassifier.classify("com.ss.android.lark"))
        assertEquals(AppCategory.PRODUCTIVITY, AppClassifier.classify("notion.id"))
        assertEquals(AppCategory.PRODUCTIVITY, AppClassifier.classify("cn.wps.moffice_eng"))
    }

    @Test
    fun classifyEntertainmentApps() {
        assertEquals(AppCategory.ENTERTAINMENT, AppClassifier.classify("tv.danmaku.bili"))
        assertEquals(AppCategory.ENTERTAINMENT, AppClassifier.classify("com.ss.android.ugc.aweme"))
        assertEquals(AppCategory.ENTERTAINMENT, AppClassifier.classify("com.netease.cloudmusic"))
        assertEquals(AppCategory.ENTERTAINMENT, AppClassifier.classify("com.ximalaya.ting.android"))
    }

    @Test
    fun classifySocialApps() {
        assertEquals(AppCategory.SOCIAL, AppClassifier.classify("com.tencent.mm"))
        assertEquals(AppCategory.SOCIAL, AppClassifier.classify("com.tencent.mobileqq"))
        assertEquals(AppCategory.SOCIAL, AppClassifier.classify("com.xingin.xhs"))
        assertEquals(AppCategory.SOCIAL, AppClassifier.classify("com.sina.weibo"))
    }

    @Test
    fun classifyGameApps() {
        assertEquals(AppCategory.GAME, AppClassifier.classify("com.tencent.tmgp.sgame"))
        assertEquals(AppCategory.GAME, AppClassifier.classify("com.miHoYo.Yuanshen"))
        assertEquals(AppCategory.GAME, AppClassifier.classify("com.supercell.clashofclans"))
        // 前缀规则
        assertEquals(AppCategory.GAME, AppClassifier.classify("com.miHoYo.othergame"))
        assertEquals(AppCategory.GAME, AppClassifier.classify("com.tencent.tmgp.anything"))
    }

    @Test
    fun classifyTravelApps() {
        assertEquals(AppCategory.TRAVEL, AppClassifier.classify("com.autonavi.minimap"))
        assertEquals(AppCategory.TRAVEL, AppClassifier.classify("com.baidu.BaiduMap"))
        assertEquals(AppCategory.TRAVEL, AppClassifier.classify("com.sdu.didi.psnger"))
        assertEquals(AppCategory.TRAVEL, AppClassifier.classify("com.MobileTicket"))
    }

    @Test
    fun classifyLifestyleApps() {
        assertEquals(AppCategory.LIFESTYLE, AppClassifier.classify("com.eg.android.AlipayGphone"))
        assertEquals(AppCategory.LIFESTYLE, AppClassifier.classify("com.sankuai.meituan"))
        assertEquals(AppCategory.LIFESTYLE, AppClassifier.classify("me.ele"))
        assertEquals(AppCategory.LIFESTYLE, AppClassifier.classify("com.taobao.taobao"))
    }

    @Test
    fun classifySystemApps() {
        assertEquals(AppCategory.SYSTEM, AppClassifier.classify("com.android.settings"))
        assertEquals(AppCategory.SYSTEM, AppClassifier.classify("com.android.chrome"))
        assertEquals(AppCategory.SYSTEM, AppClassifier.classify("com.android.calculator2"))
    }

    @Test
    fun classifyByLabelKeyword() {
        assertEquals(AppCategory.ENTERTAINMENT, AppClassifier.classify("com.foo.unknown", "网易云音乐"))
        assertEquals(AppCategory.STUDY, AppClassifier.classify("com.foo.unknown", "背单词"))
        assertEquals(AppCategory.LIFESTYLE, AppClassifier.classify("com.foo.unknown", "外卖"))
    }

    @Test
    fun classifyUnknownReturnsNull() {
        assertNull(AppClassifier.classify("com.example.unknown"))
        assertNull(AppClassifier.classify("com.foo.bar"))
        assertNull(AppClassifier.classify(""))
    }

    @Test
    fun categoryFromKeySupportsLegacyKeys() {
        assertEquals(AppCategory.PRODUCTIVITY, AppCategory.fromKey("WORK"))
        assertEquals(AppCategory.SYSTEM, AppCategory.fromKey("TOOL"))
        assertEquals(AppCategory.STUDY, AppCategory.fromKey("STUDY"))
        assertEquals(AppCategory.UNKNOWN, AppCategory.fromKey("UNKNOWN"))
        assertEquals(AppCategory.OTHER, AppCategory.fromKey(null))
        assertEquals(AppCategory.OTHER, AppCategory.fromKey("NOT_A_CATEGORY"))
    }

    @Test
    fun categoryLabelsMatchContract() {
        assertEquals("学习教育", AppCategory.STUDY.label)
        assertEquals("效率工具", AppCategory.PRODUCTIVITY.label)
        assertEquals("娱乐影音", AppCategory.ENTERTAINMENT.label)
        assertEquals("社交沟通", AppCategory.SOCIAL.label)
        assertEquals("游戏", AppCategory.GAME.label)
        assertEquals("出行交通", AppCategory.TRAVEL.label)
        assertEquals("生活服务", AppCategory.LIFESTYLE.label)
        assertEquals("系统工具", AppCategory.SYSTEM.label)
        assertEquals("其他", AppCategory.OTHER.label)
        assertEquals("暂无法判断", AppCategory.UNKNOWN.label)
    }

    @Test
    fun defaultFocusAttributesFollowCategory() {
        val settings = UsageSettings()
        assertEquals(AppFocusAttribute.FOCUS, settings.focusAttributeOf("com.zhihu.android"))
        assertEquals(AppFocusAttribute.DISTRACTION, settings.focusAttributeOf("tv.danmaku.bili"))
        assertEquals(AppFocusAttribute.DISTRACTION, settings.focusAttributeOf("com.tencent.tmgp.sgame"))
        assertEquals(AppFocusAttribute.DISTRACTION, settings.focusAttributeOf("com.tencent.mm"))
        assertEquals(AppFocusAttribute.NEUTRAL, settings.focusAttributeOf("com.autonavi.minimap"))
        assertEquals(AppFocusAttribute.NEUTRAL, settings.focusAttributeOf("me.ele"))
        assertEquals(AppFocusAttribute.NEUTRAL, settings.focusAttributeOf("com.android.settings"))
        assertEquals(AppFocusAttribute.NEUTRAL, settings.focusAttributeOf("com.example.unknown"))
        assertEquals(AppCategory.UNKNOWN, settings.categoryOf("com.example.unknown"))
        assertTrue(settings.isAutoCategory("com.example.unknown"))
    }

    @Test
    fun manualCategoryOverridesAutoAndAffectsDefaultAttribute() {
        val settings = UsageSettings(
            categories = mapOf(
                "com.example.unknown" to "STUDY",
                "com.tencent.mm" to "ENTERTAINMENT"
            )
        )
        assertEquals(AppCategory.STUDY, settings.categoryOf("com.example.unknown"))
        assertFalse(settings.isAutoCategory("com.example.unknown"))
        assertEquals(AppFocusAttribute.FOCUS, settings.focusAttributeOf("com.example.unknown"))
        // 手动把微信改为娱乐影音 → 默认建议变为分心
        assertEquals(AppCategory.ENTERTAINMENT, settings.categoryOf("com.tencent.mm"))
        assertEquals(AppFocusAttribute.DISTRACTION, settings.focusAttributeOf("com.tencent.mm"))
        assertTrue(settings.isDistraction("com.tencent.mm"))
    }

    @Test
    fun legacyCategoryKeysAreMapped() {
        val settings = UsageSettings(
            categories = mapOf(
                "com.foo.work" to "WORK",
                "com.foo.tool" to "TOOL"
            )
        )
        assertEquals(AppCategory.PRODUCTIVITY, settings.manualCategoryOf("com.foo.work"))
        assertEquals(AppCategory.SYSTEM, settings.manualCategoryOf("com.foo.tool"))
        assertEquals(AppCategory.PRODUCTIVITY, settings.categoryOf("com.foo.work"))
        assertEquals(AppCategory.SYSTEM, settings.categoryOf("com.foo.tool"))
    }

    @Test
    fun manualFocusAttributeOverridesDefault() {
        val settings = UsageSettings(
            focusAttributes = mapOf(
                "com.tencent.mm" to "DISTRACTION",
                "tv.danmaku.bili" to "FOCUS",
                "com.tencent.tmgp.sgame" to "EXCLUDED"
            )
        )
        assertEquals(AppFocusAttribute.DISTRACTION, settings.focusAttributeOf("com.tencent.mm"))
        assertTrue(settings.isDistraction("com.tencent.mm"))
        assertEquals(AppFocusAttribute.FOCUS, settings.focusAttributeOf("tv.danmaku.bili"))
        assertFalse(settings.isDistraction("tv.danmaku.bili"))
        assertEquals(AppFocusAttribute.EXCLUDED, settings.focusAttributeOf("com.tencent.tmgp.sgame"))
        assertFalse(settings.isDistraction("com.tencent.tmgp.sgame"))
    }

    @Test
    fun excludedAttributeIsNotDistraction() {
        val settings = UsageSettings(
            focusAttributes = mapOf("com.tencent.tmgp.sgame" to "EXCLUDED")
        )
        assertEquals(AppFocusAttribute.EXCLUDED, settings.focusAttributeOf("com.tencent.tmgp.sgame"))
        assertFalse(settings.isDistraction("com.tencent.tmgp.sgame"))
        // 即使旧分心名单里也有该应用，新属性仍优先
        val legacy = UsageSettings(
            focusAttributes = mapOf("com.tencent.tmgp.sgame" to "EXCLUDED"),
            distraction = setOf("com.tencent.tmgp.sgame")
        )
        assertEquals(AppFocusAttribute.EXCLUDED, legacy.focusAttributeOf("com.tencent.tmgp.sgame"))
        assertFalse(legacy.isDistraction("com.tencent.tmgp.sgame"))
    }

    @Test
    fun invalidManualFocusAttributeFallsBackToDefault() {
        val settings = UsageSettings(
            focusAttributes = mapOf("tv.danmaku.bili" to "BOGUS")
        )
        assertNull(settings.manualFocusAttributeOf("tv.danmaku.bili"))
        assertEquals(AppFocusAttribute.DISTRACTION, settings.focusAttributeOf("tv.danmaku.bili"))
    }

    @Test
    fun legacyWhitelistDistractionAndOptOutAreCompatible() {
        // 旧白名单 → 专注应用，且不计为分心
        val whitelisted = UsageSettings(whitelist = setOf("tv.danmaku.bili"))
        assertEquals(AppFocusAttribute.FOCUS, whitelisted.focusAttributeOf("tv.danmaku.bili"))
        assertFalse(whitelisted.isDistraction("tv.danmaku.bili"))

        // 旧手动分心 → 分心应用
        val manualDistraction = UsageSettings(distraction = setOf("com.tencent.mm"))
        assertEquals(AppFocusAttribute.DISTRACTION, manualDistraction.focusAttributeOf("com.tencent.mm"))
        assertTrue(manualDistraction.isDistraction("com.tencent.mm"))

        // 旧取消分心 → 中性应用
        val optOut = UsageSettings(distractionOptOut = setOf("tv.danmaku.bili"))
        assertEquals(AppFocusAttribute.NEUTRAL, optOut.focusAttributeOf("tv.danmaku.bili"))
        assertFalse(optOut.isDistraction("tv.danmaku.bili"))
    }

    @Test
    fun manualFocusAttributeWinsOverLegacyButWhitelistStillBlocksDistraction() {
        val settings = UsageSettings(
            focusAttributes = mapOf("tv.danmaku.bili" to "DISTRACTION"),
            whitelist = setOf("tv.danmaku.bili")
        )
        // 新手动属性优先于旧白名单
        assertEquals(AppFocusAttribute.DISTRACTION, settings.focusAttributeOf("tv.danmaku.bili"))
        // isDistraction = 属性为分心 && 不在白名单
        assertFalse(settings.isDistraction("tv.danmaku.bili"))
    }
}
