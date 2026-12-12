package com.qingying.tv.data.catalog

import com.qingying.tv.data.parser.M3UParser

/**
 * 固定频道目录：央视 + CGTN + 全国卫视
 *
 * 核心原则：频道是固定的（频道号稳定），直播源只是线路适配者。
 * 源里任何名字变体（CCTV1综合 / CCTV-1高清 / CCTV1 / 湖南卫视超清）
 * 都会被归一化并归位到目录频道；未匹配的源条目保留原分组。
 */
object ChannelCatalog {

    data class Def(
        val key: String,     // 归一化唯一键（如 CCTV1 / 湖南卫视）
        val name: String,    // 显示名
        val group: String,   // 分组（央视 / CGTN / 卫视）
        val aliases: Set<String> = emptySet(),  // 额外归一化别名
    )

    // ---- 尾缀剥离词表（必须先于 defs/byName 声明，normalize 依赖它们）----
    private val QUALITY_SUFFIX = listOf(
        "超高清", "高清", "超清", "标清", "蓝光", "1080P", "1080I", "720P",
        "1080", "720", "FHD", "UHD", "HD", "SD", "4K", "8K", "VIP", "50",
        "60", "120", "测试", "备份", "备用",
    )

    private val CCTV_SUFFIX = listOf(
        "综合", "财经", "综艺", "中文国际", "欧洲", "美洲", "体育", "体育赛事",
        "电影", "国防军事", "军事", "农业", "电视剧", "纪录", "科教", "戏曲",
        "社会与法", "法", "新闻", "少儿", "音乐", "奥林匹克", "农业农村",
        "怀旧剧场", "第一剧场", "风云剧场", "风云音乐", "风云足球", "高尔夫网球",
        "高尔夫·网球", "世界地理", "世界地理频道", "兵器科技", "电视指南",
        "央视精品", "老故事", "教育", "频道", "台",
    )

    val defs: List<Def> = buildList {
        // ---- 央视（19）----
        add(Def("CCTV1", "CCTV-1 综合", "央视"))
        add(Def("CCTV2", "CCTV-2 财经", "央视"))
        add(Def("CCTV3", "CCTV-3 综艺", "央视"))
        add(Def("CCTV4", "CCTV-4 中文国际", "央视"))
        add(Def("CCTV5", "CCTV-5 体育", "央视"))
        add(Def("CCTV5+", "CCTV-5+ 体育赛事", "央视"))
        add(Def("CCTV6", "CCTV-6 电影", "央视"))
        add(Def("CCTV7", "CCTV-7 国防军事", "央视"))
        add(Def("CCTV8", "CCTV-8 电视剧", "央视"))
        add(Def("CCTV9", "CCTV-9 纪录", "央视"))
        add(Def("CCTV10", "CCTV-10 科教", "央视"))
        add(Def("CCTV11", "CCTV-11 戏曲", "央视"))
        add(Def("CCTV12", "CCTV-12 社会与法", "央视"))
        add(Def("CCTV13", "CCTV-13 新闻", "央视"))
        add(Def("CCTV14", "CCTV-14 少儿", "央视"))
        add(Def("CCTV15", "CCTV-15 音乐", "央视"))
        add(Def("CCTV16", "CCTV-16 奥林匹克", "央视"))
        add(Def("CCTV17", "CCTV-17 农业农村", "央视"))
        add(Def("CCTV4K", "CCTV-4K 超高清", "央视", aliases = setOf("CCTV4K超高清", "CCTV4K ULTRA HD")))
        // ---- CGTN（6）----
        add(Def("CGTN", "CGTN 英语", "CGTN", aliases = setOf("CGTN1", "CGTNENGLISH", "CGTNMAINLAND")))
        add(Def("CGTNDOC", "CGTN 纪录", "CGTN", aliases = setOf("CGTNDOCUMENTARY", "CGTN纪录")))
        add(Def("CGTNSPA", "CGTN 西班牙语", "CGTN", aliases = setOf("CGTNSPANISH", "CGTNE", "CGTN西班牙语", "CGTN西语")))
        add(Def("CGTNFRA", "CGTN 法语", "CGTN", aliases = setOf("CGTNFRENCH", "CGTNF", "CGTN法语")))
        add(Def("CGTNRUS", "CGTN 俄语", "CGTN", aliases = setOf("CGTNRUSSIAN", "CGTNR", "CGTN俄语")))
        add(Def("CGTNARA", "CGTN 阿拉伯语", "CGTN", aliases = setOf("CGTNARABIC", "CGTNA", "CGTN阿拉伯语", "CGTN阿语")))
        // ---- 卫视（36）----
        add(Def("湖南卫视", "湖南卫视", "卫视", aliases = setOf("HUNANTV", "HUNANSATELLITETV")))
        add(Def("浙江卫视", "浙江卫视", "卫视", aliases = setOf("ZHEJIANGTV", "ZHEJIANGSATELLITETV")))
        add(Def("东方卫视", "东方卫视", "卫视", aliases = setOf("DRAGONTV", "SHANGHAITV", "SHANGHAISATELLITETV")))
        add(Def("江苏卫视", "江苏卫视", "卫视", aliases = setOf("JIANGSUTV", "JIANGSUSATELLITETV")))
        add(Def("北京卫视", "北京卫视", "卫视", aliases = setOf("BEIJINGTV", "BTV", "BEIJINGSATELLITETV")))
        add(Def("广东卫视", "广东卫视", "卫视", aliases = setOf("GUANGDONGTV", "GDTV", "GUANGDONGSATELLITETV")))
        add(Def("深圳卫视", "深圳卫视", "卫视", aliases = setOf("SHENZHENTV", "SHENZHEN SATELLITE TV")))
        add(Def("山东卫视", "山东卫视", "卫视", aliases = setOf("SHANDONGTV", "SHANDONGSATELLITETV")))
        add(Def("天津卫视", "天津卫视", "卫视", aliases = setOf("TIANJINTV", "TIANJINSATELLITETV")))
        add(Def("安徽卫视", "安徽卫视", "卫视", aliases = setOf("ANHUITV", "ANHUISATELLITETV")))
        add(Def("江西卫视", "江西卫视", "卫视", aliases = setOf("JIANGXITV", "JIANGXISATELLITETV")))
        add(Def("湖北卫视", "湖北卫视", "卫视", aliases = setOf("HUBEITV", "HUBEISATELLITETV")))
        add(Def("河南卫视", "河南卫视", "卫视", aliases = setOf("HENANTV", "HENANSATELLITETV")))
        add(Def("东南卫视", "东南卫视", "卫视", aliases = setOf("DONGNANTV", "SOUTHEASTTV", "FUJIANDONGNANTV")))
        add(Def("辽宁卫视", "辽宁卫视", "卫视", aliases = setOf("LIAONINGTV", "LIAONINGSATELLITETV")))
        add(Def("黑龙江卫视", "黑龙江卫视", "卫视", aliases = setOf("HEILONGJIANGTV", "HEILONGJIANGSATELLITETV")))
        add(Def("吉林卫视", "吉林卫视", "卫视", aliases = setOf("JILINTV", "JILINSATELLITETV")))
        add(Def("河北卫视", "河北卫视", "卫视", aliases = setOf("HEBEITV", "HEBEISATELLITETV")))
        add(Def("山西卫视", "山西卫视", "卫视", aliases = setOf("SHANXITV")))
        add(Def("陕西卫视", "陕西卫视", "卫视", aliases = setOf("SHAANXITV", "SHAANXISATELLITETV")))
        add(Def("甘肃卫视", "甘肃卫视", "卫视", aliases = setOf("GANSUTV", "GANSUSATELLITETV")))
        add(Def("青海卫视", "青海卫视", "卫视", aliases = setOf("QINGHAITV", "QINGHAISATELLITETV")))
        add(Def("宁夏卫视", "宁夏卫视", "卫视", aliases = setOf("NINGXIATV", "NINGXIASATELLITETV")))
        add(Def("新疆卫视", "新疆卫视", "卫视", aliases = setOf("XINJIANGTV", "XINJIANGSATELLITETV")))
        add(Def("内蒙古卫视", "内蒙古卫视", "卫视", aliases = setOf("NEIMENGGUTV", "INNERMONGOLIATV", "INNERMONGOLIASATELLITETV")))
        add(Def("贵州卫视", "贵州卫视", "卫视", aliases = setOf("GUIZHOUTV", "GUIZHOSATELLITETV")))
        add(Def("云南卫视", "云南卫视", "卫视", aliases = setOf("YUNNANTV", "YUNNANSATELLITETV")))
        add(Def("四川卫视", "四川卫视", "卫视", aliases = setOf("SICHUANTV", "SICHUANSATELLITETV")))
        add(Def("重庆卫视", "重庆卫视", "卫视", aliases = setOf("CHONGQINGTV", "CHONGQINGSATELLITETV")))
        add(Def("海南卫视", "海南卫视", "卫视", aliases = setOf("HAINANTV", "HAINANSATELLITETV")))
        add(Def("广西卫视", "广西卫视", "卫视", aliases = setOf("GUANGXITV", "GUANGXISATELLITETV")))
        add(Def("西藏卫视", "西藏卫视", "卫视", aliases = setOf("XIZANGTV", "TIBETTV", "TIBETSATELLITETV")))
        add(Def("兵团卫视", "兵团卫视", "卫视", aliases = setOf("BINGTUANTV", "XINJIANGBINGTUANTV")))
        add(Def("厦门卫视", "厦门卫视", "卫视", aliases = setOf("XIAMENTV", "XIAMENSATELLITETV")))
        add(Def("三沙卫视", "三沙卫视", "卫视", aliases = setOf("SANSHATV", "SANSHASATELLITETV")))
        add(Def("延边卫视", "延边卫视", "卫视", aliases = setOf("YANBIANTV", "YANBIANSATELLITETV")))
    }

    /** 分组列表（固定序）：央视 → CGTN → 卫视 */
    val groups: List<String> = defs.map { it.group }.distinct()

    /** 频道显示名（含全称尾缀）→ Def 索引 */
    private val byName: Map<String, Def> = defs.associateBy {
        normalize(it.name)
    }

    /** 归一化键 → Def（含别名索引） */
    private val byKeyOrAlias: Map<String, Def> = buildMap {
        defs.forEach { d ->
            put(d.key, d)
            d.aliases.forEach { a -> put(normalize(a), d) }
        }
    }

    /**
     * 源频道名 → 目录频道匹配
     * 例：CCTV1综合 / CCTV-1高清 / CCTV1 / CCTV-1 综合 全部 → CCTV1
     */
    fun match(rawName: String): Def? {
        val n = normalize(rawName)
        if (n.isBlank()) return null
        return byName[n]
            ?: byKeyOrAlias[n]
            ?: n.let { key ->
                // 尾缀剥离后再查一次（CCTV 节目类型尾缀）
                if (key.startsWith("CCTV") || key.startsWith("CGTN")) {
                    byKeyOrAlias[stripCctvSuffix(key)]
                } else null
            }
    }

    /** 归一化（增强版，供全链路统一使用） */
    fun normalize(raw: String): String {
        var n = raw.trim().uppercase()
        n = n.replace(Regex("[\\s_.··()（）\\[\\]【】\\-—]+"), "")
        n = n.replace("CCTV-", "CCTV").replace("CGTN-", "CGTN")
        n = n.replace(Regex("^CCTV\\s*"), "CCTV")

        // 循环剥离：画质 → CCTV 节目尾缀 → 再画质，直到稳定
        var prev: String
        do {
            prev = n
            n = stripSuffix(n, QUALITY_SUFFIX)
            if (n.startsWith("CCTV") || n.startsWith("CGTN")) {
                n = stripSuffix(n, CCTV_SUFFIX)
            }
        } while (n != prev)
        return n
    }

    private fun stripSuffix(name: String, suffixes: List<String>): String {
        var n = name
        var changed = true
        while (changed) {
            changed = false
            for (s in suffixes) {
                if (n.endsWith(s) && n.length > s.length) {
                    n = n.removeSuffix(s)
                    changed = true
                }
            }
        }
        return n
    }

    private fun stripCctvSuffix(name: String): String = stripSuffix(name, CCTV_SUFFIX)
}
