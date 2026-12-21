package com.focusflow.app.usage

/**
 * 应用自动分类器：仅依据包名 / 应用名做启发式判断，不读取任何应用内隐私内容。
 * 返回 null 表示暂无法判断，交给用户在「手机使用」页手动选择类别。
 * 用户手动设置的类别始终优先于本分类器。
 * 注意：内置规则为启发式推断，不保证 100% 准确，用户可随时手动修改。
 */
object AppClassifier {

    /** 常见应用内置映射：packageName -> 类别 */
    private val BUILT_IN: Map<String, AppCategory> = mapOf(
        // 学习教育
        "com.zhihu.android" to AppCategory.STUDY,
        "com.luojilab.player" to AppCategory.STUDY,
        "com.tencent.weread" to AppCategory.STUDY,
        "com.shanbay.words" to AppCategory.STUDY,
        "com.maimemo.android.momo" to AppCategory.STUDY,
        "com.ichi2.anki" to AppCategory.STUDY,
        "com.netease.edu.ucmooc" to AppCategory.STUDY,
        "com.chaoxing.mobile" to AppCategory.STUDY,
        "com.youdao.dict" to AppCategory.STUDY,
        "com.eusoft.eudic" to AppCategory.STUDY,
        "com.duolingo" to AppCategory.STUDY,
        "cn.xuexi.android" to AppCategory.STUDY,

        // 效率工具
        "com.alibaba.android.rimet" to AppCategory.PRODUCTIVITY,
        "com.ss.android.lark" to AppCategory.PRODUCTIVITY,
        "com.tencent.wework" to AppCategory.PRODUCTIVITY,
        "com.tencent.docs" to AppCategory.PRODUCTIVITY,
        "com.yuque.mobile" to AppCategory.PRODUCTIVITY,
        "cn.wps.moffice_eng" to AppCategory.PRODUCTIVITY,
        "com.microsoft.office.word" to AppCategory.PRODUCTIVITY,
        "com.microsoft.office.excel" to AppCategory.PRODUCTIVITY,
        "com.microsoft.office.powerpoint" to AppCategory.PRODUCTIVITY,
        "notion.id" to AppCategory.PRODUCTIVITY,
        "md.obsidian" to AppCategory.PRODUCTIVITY,
        "com.github.android" to AppCategory.PRODUCTIVITY,
        "com.Slack" to AppCategory.PRODUCTIVITY,
        "com.todoist" to AppCategory.PRODUCTIVITY,
        "com.evernote" to AppCategory.PRODUCTIVITY,
        "com.trello" to AppCategory.PRODUCTIVITY,
        "com.google.android.calendar" to AppCategory.PRODUCTIVITY,
        "com.google.android.gm" to AppCategory.PRODUCTIVITY,

        // 娱乐影音
        "com.ximalaya.ting.android" to AppCategory.ENTERTAINMENT,
        "com.ss.android.ugc.aweme" to AppCategory.ENTERTAINMENT,
        "com.smile.gifmaker" to AppCategory.ENTERTAINMENT,
        "tv.danmaku.bili" to AppCategory.ENTERTAINMENT,
        "com.tencent.qqlive" to AppCategory.ENTERTAINMENT,
        "com.qiyi.video" to AppCategory.ENTERTAINMENT,
        "com.youku.phone" to AppCategory.ENTERTAINMENT,
        "com.hunantv.imgo.activity" to AppCategory.ENTERTAINMENT,
        "com.netease.cloudmusic" to AppCategory.ENTERTAINMENT,
        "com.tencent.qqmusic" to AppCategory.ENTERTAINMENT,
        "com.kugou.android" to AppCategory.ENTERTAINMENT,
        "com.duowan.kiwi" to AppCategory.ENTERTAINMENT,
        "com.ss.android.article.video" to AppCategory.ENTERTAINMENT,
        "com.ss.android.article.news" to AppCategory.ENTERTAINMENT,
        "com.netease.newsreader.activity" to AppCategory.ENTERTAINMENT,
        "com.kuaishou.nebula" to AppCategory.ENTERTAINMENT,
        "com.tencent.weishi" to AppCategory.ENTERTAINMENT,
        "com.zhiliaoapp.musically" to AppCategory.ENTERTAINMENT,
        "com.douban.frodo" to AppCategory.ENTERTAINMENT,

        // 社交沟通
        "com.tencent.mm" to AppCategory.SOCIAL,
        "com.tencent.mobileqq" to AppCategory.SOCIAL,
        "com.sina.weibo" to AppCategory.SOCIAL,
        "com.xingin.xhs" to AppCategory.SOCIAL,
        "org.telegram.messenger" to AppCategory.SOCIAL,
        "com.whatsapp" to AppCategory.SOCIAL,
        "com.facebook.katana" to AppCategory.SOCIAL,
        "com.instagram.android" to AppCategory.SOCIAL,
        "com.twitter.android" to AppCategory.SOCIAL,
        "com.snapchat.android" to AppCategory.SOCIAL,
        "com.qzone" to AppCategory.SOCIAL,
        "com.baidu.tieba" to AppCategory.SOCIAL,
        "com.immomo.momo" to AppCategory.SOCIAL,

        // 游戏
        "com.tencent.tmgp.sgame" to AppCategory.GAME,
        "com.tencent.tmgp.pubgmhd" to AppCategory.GAME,
        "com.tencent.tmgp.speedmobile" to AppCategory.GAME,
        "com.miHoYo.Yuanshen" to AppCategory.GAME,
        "com.miHoYo.hkrpg" to AppCategory.GAME,
        "com.miHoYo.bh3" to AppCategory.GAME,
        "com.supercell.clashofclans" to AppCategory.GAME,
        "com.supercell.clashroyale" to AppCategory.GAME,
        "com.mojang.minecraftpe" to AppCategory.GAME,
        "com.hypergryph.arknights" to AppCategory.GAME,
        "com.roblox.client" to AppCategory.GAME,

        // 出行交通
        "com.autonavi.minimap" to AppCategory.TRAVEL,
        "com.baidu.BaiduMap" to AppCategory.TRAVEL,
        "com.sdu.didi.psnger" to AppCategory.TRAVEL,
        "ctrip.android.view" to AppCategory.TRAVEL,
        "com.MobileTicket" to AppCategory.TRAVEL,
        "com.jingyao.easybike" to AppCategory.TRAVEL,
        "com.taobao.trip" to AppCategory.TRAVEL,
        "com.Qunar" to AppCategory.TRAVEL,

        // 生活服务
        "com.eg.android.AlipayGphone" to AppCategory.LIFESTYLE,
        "com.sankuai.meituan" to AppCategory.LIFESTYLE,
        "com.sankuai.meituan.takeoutnew" to AppCategory.LIFESTYLE,
        "me.ele" to AppCategory.LIFESTYLE,
        "com.dianping.v1" to AppCategory.LIFESTYLE,
        "com.taobao.taobao" to AppCategory.LIFESTYLE,
        "com.tmall.wireless" to AppCategory.LIFESTYLE,
        "com.jingdong.app.mall" to AppCategory.LIFESTYLE,
        "com.xunmeng.pinduoduo" to AppCategory.LIFESTYLE,
        "com.taobao.idlefish" to AppCategory.LIFESTYLE,
        "com.gotokeep.keep" to AppCategory.LIFESTYLE,

        // 系统工具
        "com.android.chrome" to AppCategory.SYSTEM,
        "com.tencent.mtt" to AppCategory.SYSTEM,
        "com.baidu.searchbox" to AppCategory.SYSTEM,
        "com.android.settings" to AppCategory.SYSTEM,
        "com.android.calculator2" to AppCategory.SYSTEM,
        "com.android.camera" to AppCategory.SYSTEM,
        "com.baidu.netdisk" to AppCategory.SYSTEM,
        "com.android.deskclock" to AppCategory.SYSTEM,
        "com.android.gallery3d" to AppCategory.SYSTEM,
        "com.android.vending" to AppCategory.SYSTEM,
        "com.tencent.android.qqdownloader" to AppCategory.SYSTEM,
        "com.android.contacts" to AppCategory.SYSTEM,
        "com.android.dialer" to AppCategory.SYSTEM
    )

    /** 包名前缀映射（游戏等以厂商前缀区分） */
    private val PREFIX_RULES: List<Pair<String, AppCategory>> = listOf(
        "com.tencent.tmgp" to AppCategory.GAME,
        "com.miHoYo" to AppCategory.GAME,
        "com.supercell" to AppCategory.GAME,
        "com.netease.g" to AppCategory.GAME,
        "com.hypergryph" to AppCategory.GAME
    )

    /** 包名 / 应用名关键词规则（按顺序匹配，先命中先返回） */
    private val KEYWORD_RULES: List<Pair<List<String>, AppCategory>> = listOf(
        listOf("tmgp", "game", "游戏", "mihoyo", "supercell", "minecraft", "roblox") to AppCategory.GAME,
        listOf(
            "study", "edu.", "edu_", ".edu", "learn", "school", "course", "mooc", "anki",
            "shanbay", "maimemo", "zhihu", "duolingo", "背单词", "词典", "学习", "课程", "单词", "题库"
        ) to AppCategory.STUDY,
        listOf(
            "video", "music", "live", "movie", "douyin", "kuaishou", "bili", "iqiyi", "youku",
            "视频", "音乐", "直播", "影视", "短视频", "听书"
        ) to AppCategory.ENTERTAINMENT,
        listOf(
            "wechat", "tencent.mm", "mobileqq", "telegram", "whatsapp", "weibo", "xiaohongshu",
            "xingin", "instagram", "facebook", "twitter", "社交", "聊天", "微博", "朋友圈"
        ) to AppCategory.SOCIAL,
        listOf(
            "office", "doc", "notion", "obsidian", "slack", "lark", "dingtalk", "feishu", "wps",
            "github", "yuque", "mail", "zoom", "meeting", "calendar", "todo", "note", "evernote",
            "文档", "办公", "效率", "笔记", "邮件", "会议", "日程"
        ) to AppCategory.PRODUCTIVITY,
        listOf(
            "map", "amap", "autonavi", "didi", "metro", "travel", "trip", "12306", "ctrip",
            "qunar", "flight", "train", "地图", "出行", "打车", "铁路", "航班", "导航"
        ) to AppCategory.TRAVEL,
        listOf(
            "meituan", "ele.me", "eleme", "alipay", "taobao", "tmall", "jingdong", "pinduoduo",
            "dianping", "food", "shop", "外卖", "购物", "支付", "生活", "美食", "团购", "商城"
        ) to AppCategory.LIFESTYLE,
        listOf(
            "tool", "calculator", "file", "browser", "chrome", "settings", "camera", "weather",
            "clock", "gallery", "dialer", "launcher", "system",
            "工具", "计算器", "文件", "浏览器", "相机", "时钟", "设置", "天气", "系统"
        ) to AppCategory.SYSTEM
    )

    /** 分类结果缓存：轮询与报表反复查询同一包名时免去关键词遍历与字符串拼接 */
    private val classifyCache = object : LinkedHashMap<String, AppCategory?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AppCategory?>?): Boolean = size > 512
    }

    /**
     * 推断应用类别；无法判断返回 null（由用户手动指定）。
     * @param packageName 应用包名
     * @param label 应用显示名（可选，用于中文关键词匹配）
     */
    fun classify(packageName: String, label: String? = null): AppCategory? {
        if (packageName.isBlank()) return null
        val key = if (label == null) packageName else packageName + "\u0000" + label
        synchronized(classifyCache) {
            if (classifyCache.containsKey(key)) return classifyCache[key]
        }
        val result = classifyUncached(packageName, label)
        synchronized(classifyCache) { classifyCache[key] = result }
        return result
    }

    private fun classifyUncached(packageName: String, label: String?): AppCategory? {
        BUILT_IN[packageName]?.let { return it }
        for ((prefix, category) in PREFIX_RULES) {
            if (packageName.startsWith(prefix)) return category
        }
        val text = (packageName + " " + (label ?: "")).lowercase()
        for ((keywords, category) in KEYWORD_RULES) {
            if (keywords.any { text.contains(it) }) return category
        }
        return null
    }
}
