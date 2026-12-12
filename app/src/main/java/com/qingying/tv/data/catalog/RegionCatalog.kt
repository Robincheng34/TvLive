package com.qingying.tv.data.catalog

/**
 * 地区词表：各省频道二级划分 + 地方频道按地区归组
 * 词表顺序按目标观众地区定制：示例将浙江排省级第一、杭州排市级第一，复用时按需调整
 */
object RegionCatalog {

    /** 省级行政区（各省频道子地区排序依据，浙江第一） */
    val PROVINCES = listOf(
        "浙江", "北京", "上海", "天津", "重庆", "广东", "江苏", "湖南", "湖北",
        "河南", "山东", "安徽", "福建", "江西", "辽宁", "吉林", "黑龙江",
        "河北", "山西", "陕西", "甘肃", "青海", "宁夏", "新疆", "内蒙古",
        "贵州", "云南", "四川", "海南", "广西", "西藏", "深圳", "香港", "澳门", "台湾",
    )

    /** 主要市级行政区（地方频道二级划分，杭州第一） */
    val CITIES = listOf(
        // 浙江市县（用户重点，最全）
        "杭州", "宁波", "温州", "嘉兴", "湖州", "绍兴", "金华", "衢州", "舟山", "台州", "丽水",
        "余杭", "萧山", "富阳", "临安", "桐庐", "淳安", "建德", "慈溪", "余姚", "瑞安", "乐清",
        "海宁", "平湖", "桐乡", "诸暨", "嵊州", "兰溪", "义乌", "东阳", "永康", "江山",
        "临海", "温岭", "龙泉", "安吉", "德清", "长兴", "嘉善", "海盐", "平阳", "苍南",
        // 其他主要城市
        "广州", "深圳", "东莞", "佛山", "珠海", "南京", "苏州", "无锡", "常州", "南通",
        "成都", "武汉", "西安", "厦门", "青岛", "济南", "大连", "沈阳", "哈尔滨", "长春",
        "石家庄", "郑州", "合肥", "福州", "南昌", "长沙", "南宁", "海口", "贵阳", "昆明",
        "太原", "兰州", "西宁", "银川", "乌鲁木齐", "拉萨", "景德镇", "洛阳", "株洲",
    )

    /** 区县 → 所属地级市（浙江完整映射，用于省内二级排序） */
    val COUNTY_TO_CITY = mapOf(
        "余杭" to "杭州", "萧山" to "杭州", "富阳" to "杭州", "临安" to "杭州",
        "桐庐" to "杭州", "淳安" to "杭州", "建德" to "杭州",
        "慈溪" to "宁波", "余姚" to "宁波",
        "瑞安" to "温州", "乐清" to "温州", "平阳" to "温州", "苍南" to "温州",
        "海宁" to "嘉兴", "平湖" to "嘉兴", "桐乡" to "嘉兴", "嘉善" to "嘉兴", "海盐" to "嘉兴",
        "诸暨" to "绍兴", "嵊州" to "绍兴",
        "义乌" to "金华", "东阳" to "金华", "永康" to "金华", "兰溪" to "金华",
        "江山" to "衢州",
        "临海" to "台州", "温岭" to "台州",
        "龙泉" to "丽水", "遂昌" to "丽水",
        "安吉" to "湖州", "德清" to "湖州", "长兴" to "湖州",
    )

    /** 主要城市 → 所属省（地方频道省内归位用） */
    val CITY_TO_PROVINCE = mapOf(
        "杭州" to "浙江", "宁波" to "浙江", "温州" to "浙江", "嘉兴" to "浙江", "湖州" to "浙江",
        "绍兴" to "浙江", "金华" to "浙江", "衢州" to "浙江", "舟山" to "浙江", "台州" to "浙江", "丽水" to "浙江",
        "广州" to "广东", "深圳" to "广东", "东莞" to "广东", "佛山" to "广东", "珠海" to "广东",
        "南京" to "江苏", "苏州" to "江苏", "无锡" to "江苏", "常州" to "江苏", "南通" to "江苏",
        "成都" to "四川", "武汉" to "湖北", "西安" to "陕西", "厦门" to "福建",
        "青岛" to "山东", "济南" to "山东", "大连" to "辽宁", "沈阳" to "辽宁",
        "哈尔滨" to "黑龙江", "长春" to "吉林", "石家庄" to "河北", "郑州" to "河南", "洛阳" to "河南",
        "合肥" to "安徽", "福州" to "福建", "南昌" to "江西", "景德镇" to "江西",
        "长沙" to "湖南", "株洲" to "湖南", "南宁" to "广西", "海口" to "海南",
        "贵阳" to "贵州", "昆明" to "云南", "太原" to "山西", "兰州" to "甘肃",
        "西宁" to "青海", "银川" to "宁夏", "乌鲁木齐" to "新疆", "拉萨" to "西藏",
    )

    /** 英文/拼音地区名 → 省（iptv-org 英文命名频道归省用，contains 匹配） */
    val EN_REGION = mapOf(
        "HARBIN" to "黑龙江", "CHAOZHOU" to "广东", "CHIFENG" to "内蒙古", "CHUXIONG" to "云南",
        "JIANGXI" to "江西", "HUNAN" to "湖南", "ZHEJIANG" to "浙江", "GUANGDONG" to "广东",
        "SHANGHAI" to "上海", "BEIJING" to "北京", "TIANJIN" to "天津", "CHONGQING" to "重庆",
        "JIANGSU" to "江苏", "ANHUI" to "安徽", "FUJIAN" to "福建", "SHANDONG" to "山东",
        "HENAN" to "河南", "HUBEI" to "湖北", "SICHUAN" to "四川", "GUIZHOU" to "贵州",
        "YUNNAN" to "云南", "SHAANXI" to "陕西", "GANSU" to "甘肃", "LIAONING" to "辽宁",
        "JILIN" to "吉林", "HEBEI" to "河北", "SHANXI" to "山西", "QINGHAI" to "青海",
        "NINGXIA" to "宁夏", "XINJIANG" to "新疆", "GUANGXI" to "广西", "HAINAN" to "海南",
        "TIBET" to "西藏", "SHENZHEN" to "广东", "HANGZHOU" to "浙江", "NINGBO" to "浙江",
        "WENZHOU" to "浙江", "JINHUA" to "浙江", "SHAOXING" to "浙江", "HUZHOU" to "浙江",
        "JIAXING" to "浙江", "QUZHOU" to "浙江", "TAIZHOU" to "浙江",
        "LONGQUAN" to "浙江", "YUHANG" to "浙江", "XIAOSHAN" to "浙江", "FUYANG" to "浙江",
        "CIXI" to "浙江", "YUYAO" to "浙江", "RUIAN" to "浙江", "HAINING" to "浙江",
        "ZHUJI" to "浙江", "YIWU" to "浙江", "DONGYANG" to "浙江", "LINHAI" to "浙江",
        "ANJI" to "浙江", "DEQING" to "浙江", "SUZHOU" to "江苏", "WUHAN" to "湖北",
        "CHENGDU" to "四川", "XIAMEN" to "福建", "QINGDAO" to "山东", "JINAN" to "山东",
        "DALIAN" to "辽宁", "SHENYANG" to "辽宁", "KUNMING" to "云南", "GUIYANG" to "贵州",
        "NANNING" to "广西", "XILINGOL" to "内蒙古", "BAOTOU" to "内蒙古", "ORDOS" to "内蒙古",
        "TANGSHAN" to "河北", "BAODING" to "河北", "WEIFANG" to "山东", "ZIBO" to "山东",
        "YANTAI" to "山东", "HAIYAN" to "浙江", "TONGXIANG" to "浙江", "PINGHU" to "浙江",
        "CHANGXING" to "浙江", "LINAN" to "浙江", "SHENGZHOU" to "浙江", "YONGKANG" to "浙江",
        "JIANGSHAN" to "浙江", "WENLING" to "浙江", "LEQING" to "浙江", "YONGJIA" to "浙江",
    )

    private val MATCH_POOL: List<String> = (CITIES + PROVINCES).sortedByDescending { it.length }

    /**
     * 频道名 → 所属地区（最长前缀匹配）
     * 增强：省级前缀后跟市/县名时优先归市县（"浙江绍兴影视"→绍兴，实为绍兴频道非省级）
     * 增强：英文名 contains 匹配（"Harbin Movie Channel"→黑龙江）
     */
    fun matchRegion(name: String): String? {
        MATCH_POOL.firstOrNull { name.startsWith(it) }?.let { hit ->
            if (PROVINCES.contains(hit)) {
                // 省名开头但名字中含具体市/县名 → 归市县
                COUNTY_TO_CITY.keys.firstOrNull { name.indexOf(it) > 0 }?.let { return it }
                CITIES.firstOrNull { name.indexOf(it) > 0 && it != hit }?.let { return it }
            }
            return hit
        }
        val latin = name.uppercase().replace(Regex("[^A-Z]"), "")
        if (latin.length >= 4) {
            EN_REGION.entries.firstOrNull { latin.contains(it.key) }?.let { return it.value }
        }
        return null
    }

    /**
     * 省内子组的频道显示名：省名开头且归属为省内市/县时去掉省前缀
     * （"浙江绍兴影视"→"绍兴影视"；省台"浙江民生"无市名，保留原名）
     */
    fun displayNameInProvince(name: String, prov: String): String {
        val region = matchRegion(name) ?: return name
        if (region == prov) return name                       // 省级台，保留
        return if (name.startsWith(prov) && name.contains(region)) {
            name.removePrefix(prov).ifBlank { name }
        } else name
    }

    /**
     * 地区名 → 所属省：省直接返回；市/县查映射链（县→市→省）
     */
    fun provinceOfRegion(region: String): String? {
        if (PROVINCES.contains(region)) return region
        val city = COUNTY_TO_CITY[region] ?: region
        return CITY_TO_PROVINCE[city]
    }

    /** 省内排序键：(地级市序, 区县序) —— 地级市在前，属县紧随其后 */
    fun intraProvinceOrder(region: String): Int {
        val city = COUNTY_TO_CITY[region] ?: region
        val cityIdx = CITIES.indexOf(city)
        val subIdx = CITIES.indexOf(region)
        return (if (cityIdx < 0) 9000 else cityIdx) * 10000 + (if (subIdx < 0) 5000 else subIdx)
    }

    /** 浙江地级市车牌序：浙A杭州 → 浙B宁波 → 浙C温州 → 浙D绍兴 → 浙E湖州 → 浙F嘉兴 → 浙G金华 → 浙H衢州 → 浙J台州 → 浙K丽水 → 浙L舟山 */
    val ZHEJIANG_PLATE_ORDER = listOf(
        "杭州", "宁波", "温州", "绍兴", "湖州", "嘉兴", "金华", "衢州", "台州", "丽水", "舟山",
    )

    /**
     * 浙江子组内排序键：省级台(0) → 浙A(杭州) → 浙B(宁波) → … 按车牌序；
     * 属县（余杭/萧山…）紧跟其地级市之后；无地区特征按名字殿后。
     * 车牌字母仅作排序依据，不显示。
     */
    fun zhejiangOrder(region: String): Int = when {
        region == "浙江" -> 0                       // 省级频道
        ZHEJIANG_PLATE_ORDER.contains(region) ->     // 地级市（浙A~浙L）
            1000 + ZHEJIANG_PLATE_ORDER.indexOf(region) * 100
        COUNTY_TO_CITY.contains(region) -> {         // 属县：紧跟其市
            val city = COUNTY_TO_CITY[region]!!
            1000 + ZHEJIANG_PLATE_ORDER.indexOf(city) * 100 + CITIES.indexOf(region)
        }
        else -> 9000                                 // 无地区特征
    }

    /** 源分组名 → 省名（去 emoji/杂字符后按省名前缀匹配） */
    fun provinceOf(groupName: String): String? {
        val clean = groupName.replace(Regex("[^\\u4e00-\\u9fa5]"), "")
        return PROVINCES.firstOrNull { clean.startsWith(it) }
    }

    /** 二级地区排序键：浙江市县最前 → 其他市 → 省 → 其他 */
    fun regionOrder(region: String): Int = when {
        region == "其他" -> 9999
        CITIES.contains(region) -> CITIES.indexOf(region)
        PROVINCES.contains(region) -> 1000 + PROVINCES.indexOf(region)
        else -> 5000
    }

    /** 各省频道子组排序键：浙江第一，其余按表序 */
    fun provinceOrder(prov: String): Int = PROVINCES.indexOf(prov).let { if (it < 0) 9000 else it }
}
