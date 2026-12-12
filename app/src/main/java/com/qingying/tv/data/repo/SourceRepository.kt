package com.qingying.tv.data.repo

import android.content.Context
import com.qingying.tv.data.model.Channel
import com.qingying.tv.data.model.ChannelGroup
import com.qingying.tv.data.model.PlaylistSource
import com.qingying.tv.data.parser.M3UParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** 内置候选源清单（assets/sources.json 结构） */
@Serializable
data class BuiltinSourceDef(val name: String, val url: String, val note: String = "")

/** 内容统计 */
data class SourceStats(val channelCount: Int, val groupCount: Int, val sourceCount: Int)

/**
 * 直播源仓库：内置源 + 用户订阅 + 本地导入
 * 合并去重后按分组整理，磁盘缓存避免每次冷启动都拉网
 */class SourceRepository(
    private val context: Context,
    private val prefs: PrefsRepository,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val cacheFile get() = File(context.cacheDir, "sources_cache.json")
    private val CACHE_TTL = 6 * 3600_000L

    /** 线路实测结果缓存：url -> 是否可达 + 实测时间（避免每次冷启动重复探活） */
    private val probeCacheFile get() = File(context.cacheDir, "probe_cache_v4.json")
    private val PROBE_TTL = 3 * 24 * 3600_000L
    private val probeCache = java.util.concurrent.ConcurrentHashMap<String, ProbeRecord>()
    private var probeLoaded = false

    private var cachedChannels: List<Channel>? = null
    /** 合并后、尚未按实测结果剔除死链的完整频道集（清理后可反复重过滤） */
    private var mergedChannels: List<Channel>? = null
    private var lastLoadMs: Long = 0
    /** 从各源 m3u 头部 x-tvg-url 发现的 EPG 地址（供 EpgRepository 使用） */
    private var discoveredEpgUrls: List<String> = emptyList()

    /** 供 EpgRepository 使用的节目单地址：源里自带的 x-tvg-url 优先 */
    fun epgUrls(): List<String> = discoveredEpgUrls

    /**
     * URL 是否允许加载。httpsOnly 开启时只放行 https / asset 本地资源，
     * 挡掉明文 http 源与线路——把安全选择权交给用户（默认关以保功能）。
     */
    private fun urlAllowed(url: String, httpsOnly: Boolean): Boolean {
        if (!httpsOnly) return true
        val u = url.substringBefore("|").trim()   // 线路可能带 |User-Agent= 管道参数
        return u.startsWith("https://") || u.startsWith("asset://") ||
            u.startsWith("file:///android_asset/")
    }

    /** 当前生效的全部源定义（内置 + 订阅） */
    suspend fun activeSources(): List<PlaylistSource> {
        val builtinEnabled = prefs.builtinEnabled.first()
        val httpsOnly = prefs.httpsOnly.first()
        val builtins = if (builtinEnabled) loadBuiltinDefs()
            .filter { it.url.isNotBlank() && urlAllowed(it.url, httpsOnly) }
            .map { PlaylistSource(name = it.name, url = it.url, builtin = true) }
        else emptyList()
        val subs = prefs.userSources.first().filter { it.enabled && urlAllowed(it.url, httpsOnly) }
        return builtins + subs
    }

    fun loadBuiltinDefs(): List<BuiltinSourceDef> = runCatching {
        val text = context.assets.open("sources.json").bufferedReader().use { it.readText() }
        json.decodeFromString<List<BuiltinSourceDef>>(text)
    }.getOrDefault(emptyList())

    /**
     * 加载全部频道。forceRefresh = true 时强制联网拉取
     * 返回按原始顺序的频道列表（未分组整理）
     */
    suspend fun loadChannels(forceRefresh: Boolean = false): List<Channel> = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            cachedChannels?.let { return@withContext it }
            // 磁盘缓存未过期直接用
            val cache = readCache()
            if (cache != null && System.currentTimeMillis() - cache.second < CACHE_TTL) {
                mergedChannels = cache.first
                discoveredEpgUrls = cache.third
                val filtered = dropDeadLines(cache.first)
                cachedChannels = filtered
                lastLoadMs = cache.second
                return@withContext filtered
            }
        }

        val sources = activeSources()
        if (sources.isEmpty()) return@withContext emptyList()

        // 并发拉取所有源（按内容自动识别 m3u / txt 格式）
        val results: List<M3UParser.ParseResult> = coroutineScope {
            sources.map { src ->
                async {
                    fetchSource(src).fold(
                        onSuccess = { text ->
                            val parsed = if (text.contains("#genre#") && !text.contains("#EXTM3U")) {
                                com.qingying.tv.data.parser.TxtParser.parse(text, src.name)
                            } else {
                                M3UParser.parse(text, src.name)
                            }
                            android.util.Log.d("TvLiveRepo", "源[${src.name}] 文本=${text.length}B 解析=${parsed.channels.size}频道")
                            parsed
                        },
                        onFailure = {
                            android.util.Log.e("TvLiveRepo", "源[${src.name}] 拉取失败: ${it.message}", it)
                            M3UParser.parse("", src.name)
                        },
                    )
                }
            }.awaitAll()
        }
        android.util.Log.d("TvLiveRepo", "并行拉取完成 ${results.size} 源，原始条目合计=${results.sumOf { it.channels.size }}")

        // ---- 先清掉购物台与低于 720p 的低清条目（整条剔除，不进合并池）----
        // 若开启「仅 HTTPS」，同时在此过滤掉明文 http 线路（源级过滤在 activeSources 已做）
        val httpsOnly = prefs.httpsOnly.first()
        val cleaned: List<M3UParser.ParseResult> = results.map { r ->
            r.copy(
                channels = r.channels.filterNot { isJunkEntry(it.name) }
                    .map { ch ->
                        val kept = ch.lines.filter { urlAllowed(it.url, httpsOnly) }
                        if (kept.size == ch.lines.size) ch else ch.copy(lines = kept)
                    },
            )
        }
        val junkDropped = results.sumOf { it.channels.size } - cleaned.sumOf { it.channels.size }
        android.util.Log.d("TvLiveRepo", "剔除购物/低清条目 $junkDropped 条，剩余 ${cleaned.sumOf { it.channels.size }}")
        if (httpsOnly) android.util.Log.d("TvLiveRepo", "已开启「仅 HTTPS」：明文 http 源与线路已过滤")

        // ---- 目录优先：固定频道清单，源条目按名字归一归位填充线路 ----
        val catalogLines = LinkedHashMap<String, MutableList<com.qingying.tv.data.model.ChannelLine>>()
        val catalogLogos = HashMap<String, String>()
        val unmatched = LinkedHashMap<String, Channel>()

        cleaned.forEach { r ->
            r.channels.forEach { ch ->
                val def = com.qingying.tv.data.catalog.ChannelCatalog.match(ch.name)
                if (def != null) {
                    val bucket = catalogLines.getOrPut(def.key) { mutableListOf() }
                    ch.lines.forEach { line ->
                        if (bucket.none { it.url == line.url }) bucket.add(line)
                    }
                    if ((catalogLogos[def.key] ?: "").isBlank() && ch.logo.isNotBlank()) {
                        catalogLogos[def.key] = ch.logo
                    }
                } else {
                    // 未匹配源条目：按原逻辑合并保留
                    val existing = unmatched[ch.id]
                    if (existing == null) {
                        unmatched[ch.id] = ch
                    } else {
                        val lines = (existing.lines + ch.lines).distinctBy { it.url }
                        unmatched[ch.id] = existing.copy(
                            lines = lines,
                            logo = existing.logo.ifBlank { ch.logo },
                        )
                    }
                }
            }
        }

        // 输出：目录频道（固定序，无线路也保留占位）+ 未匹配源频道（原分组序）
        val channels = com.qingying.tv.data.catalog.ChannelCatalog.defs.map { def ->
            Channel(
                id = "cat:${def.key}",
                name = def.name,
                tvgId = def.key,
                logo = assetLogoIfExists(def.key)
                    ?: catalogLogos[def.key]?.takeIf { it.isNotBlank() }
                    ?: catalogLogoUrl(def.key),
                groupName = def.group,
                lines = sortLinesByQuality(catalogLines[def.key] ?: emptyList()),
            )
        } + unmatched.values.map { ch -> ch.copy(lines = sortLinesByQuality(ch.lines)) }

        // 屏蔽广告条目 + 过滤纯英文名称频道 + 显示名清洗（去 (1080p)/[Not 24/7] 等尾巴）
        // 无台标频道在线补齐：epg 台标服务按净化频道名查询，加载失败自动回退备用库/默认图标
        val hasChinese = Regex("[\\u4e00-\\u9fa5]")
        val withLogos = channels
            .filter { !isBlockedName(it.name) && hasChinese.containsMatchIn(it.name) }
            .map { ch -> ch.copy(name = cleanDisplayName(ch.name)) }
            .map { ch ->
                if (ch.logo.startsWith("file:///android_asset/")) ch
                else assetLogoIfExists(ch.name)?.let { ch.copy(logo = it) }
                    ?: if (ch.logo.isBlank()) ch.copy(logo = logoFallbackUrl(ch.name)) else ch
            }

        // 收集各源 m3u 头部的 x-tvg-url（去重、去空），供 EPG 加载使用
        discoveredEpgUrls = results.mapNotNull { it.epgUrl }.map { it.trim() }
            .filter { it.isNotBlank() }.distinct()
        mergedChannels = withLogos
        val finalChannels = dropDeadLines(withLogos)
        cachedChannels = finalChannels
        lastLoadMs = System.currentTimeMillis()
        writeCache(withLogos)
        finalChannels
    }

    // ================= 购物台 / 低清 清理 =================

    /** 购物、导购、电视商城类频道关键词（命中即整条清除） */
    private val SHOPPING_KEYWORDS = listOf(
        "购物", "商城", "好易购", "快乐购", "优购物", "家有购物", "风尚购物",
        "环球购物", "聚鲨", "惠买", "乐购", "东方购物", "央广购物", "爱购",
        "电视购物", "购物频道", "TELESHOP", "TVSHOP", "SHOPPINGCHANNEL", "SHOPPING",
    )

    /** 条目名里的清晰度标记，如 (1080p)/(576p) */
    private val RES_TAG = Regex("\\((\\d{3,4})[pP]\\)")

    private fun isShoppingName(name: String): Boolean {
        val n = name.uppercase().replace(" ", "")
        return SHOPPING_KEYWORDS.any { n.contains(it.uppercase()) }
    }

    /** 低于 720p 的低清条目（180p/360p/480p/576p 等） */
    private fun isLowResEntry(name: String): Boolean {
        val v = RES_TAG.find(name)?.groupValues?.get(1)?.toIntOrNull() ?: return false
        return v < 720
    }

    /** 需要整条清除的源条目：购物台 / 低清 */
    private fun isJunkEntry(name: String): Boolean = isShoppingName(name) || isLowResEntry(name)

    // ================= 浙江省内频道兜底 =================

    /**
     * 浙江省内频道（省台 / 11 个地级市 / 主要县市区）识别。
     * 这类频道是用户的核心收视范围：即使线路全部判死也保留条目，只降级线路，不做整条删除。
     */
    private val ZJ_CHANNEL = Regex(
        "浙江|杭州|宁波|温州|嘉兴|湖州|绍兴|金华|衢州|舟山|台州|丽水" +
            "|义乌|余姚|慈溪|诸暨|上虞|嵊州|新昌|萧山|富阳|临安|桐庐|建德|淳安|余杭|临平" +
            "|永康|东阳|兰溪|海宁|平湖|桐乡|德清|长兴|安吉|温岭|瑞安|乐清|象山|宁海|奉化" +
            "|临海|玉环|天台|仙居|三门|青田|缙云|遂昌|松阳|云和|庆元|景宁|龙泉|开化|龙游|江山",
    )

    /** 不收进兜底的例外：蜻蜓FM 音频流被误标为电视的条目等 */
    private val ZJ_KEEP_EXCLUDE = setOf("浙江生活")

    /** 是否浙江省内频道（用于兜底保留 + 全线路实测） */
    fun isZhejiangChannel(name: String): Boolean =
        ZJ_CHANNEL.containsMatchIn(name) && name !in ZJ_KEEP_EXCLUDE

    // ================= 线路实测缓存（死链剔除） =================

    @Serializable
    private data class ProbeRecord(val alive: Boolean, val ts: Long, val audio: String = "")

    private fun ensureProbeLoaded() {
        if (probeLoaded) return
        synchronized(this) {
            if (probeLoaded) return
            runCatching {
                if (probeCacheFile.exists()) {
                    json.decodeFromString<Map<String, ProbeRecord>>(probeCacheFile.readText())
                        .forEach { (url, rec) -> probeCache[url] = rec }
                }
            }
            probeLoaded = true
        }
    }

    /** 该线路是否已有 TTL 内有效的实测结果 */
    fun probeResultFresh(url: String): Boolean {
        ensureProbeLoaded()
        val rec = probeCache[url] ?: return false
        return System.currentTimeMillis() - rec.ts < PROBE_TTL
    }

    /** 该线路是否已实测为死链（TTL 内） */
    fun isKnownDead(url: String): Boolean {
        ensureProbeLoaded()
        val rec = probeCache[url] ?: return false
        if (!rec.alive) return System.currentTimeMillis() - rec.ts < PROBE_TTL
        return false
    }

    fun recordProbeResult(url: String, alive: Boolean, audio: String = "") {
        ensureProbeLoaded()
        probeCache[url] = ProbeRecord(alive, System.currentTimeMillis(), audio)
    }

    /** 该线路实测到的音频编码（aac/mp3 可解，mp2/ac3/dts 本机无解码器） */
    fun audioOf(url: String): String {
        ensureProbeLoaded()
        return probeCache[url]?.audio ?: ""
    }

    /** 落盘实测结果 */
    fun commitProbeResults() = runCatching {
        probeCacheFile.writeText(json.encodeToString(probeCache.toMap()))
    }

    /** 按实测结果剔除死链：线路全死的频道整体移除（目录频道、浙江省内频道除外） */
    /**
     * 线路排序权重：手机/盒子上无 MP2、AC-3 解码器，优先把音频可解的线路排到前面，
     * 避免整条频道有画面没声音。权重相同保持原有顺序。
     */
    private fun audioRank(url: String): Int = when (audioOf(url)) {
        "aac", "mp3" -> 0
        "" -> 1
        "mp2" -> 3
        "ac3", "dts" -> 4
        else -> 2
    }

    private fun dropDeadLines(channels: List<Channel>): List<Channel> = channels.mapNotNull { ch ->
        val alive = ch.lines.filterNot { isKnownDead(it.url) }
            .sortedBy { audioRank(it.url) }
        when {
            alive.isNotEmpty() -> ch.copy(lines = alive)
            ch.id.startsWith("cat:") -> ch
            // 浙江兜底：省内频道即使线路全被判死也保留条目（降级为备用线路），保证省内频道不缺项
            isZhejiangChannel(ch.name) && ch.lines.isNotEmpty() -> ch.copy(lines = ch.lines.take(2))
            else -> null
        }
    }

    /** 实测结束后重新过滤并返回最新频道列表（不重新联网拉源） */
    suspend fun applyProbeResults(): List<Channel> = withContext(Dispatchers.IO) {
        val base = mergedChannels ?: cachedChannels ?: emptyList()
        val filtered = dropDeadLines(base)
        cachedChannels = filtered
        commitProbeResults()
        android.util.Log.d(
            "TvLiveRepo",
            "实测清理完成：频道 ${base.size}→${filtered.size}，线路 ${base.sumOf { it.lines.size }}→${filtered.sumOf { it.lines.size }}",
        )
        filtered
    }

    /**
     * 在线台标兜底地址：按净化频道名（去清晰度/括号尾巴）查询公共台标库，
     * 未收录或服务不可达时由图片加载器回退到备用台标库，再回退默认电视图标。
     */
    private fun logoFallbackUrl(name: String): String {
        val clean = name.substringBefore("(").substringBefore("[").trim()
        if (clean.isBlank()) return ""
        val encoded = java.net.URLEncoder.encode(clean, "UTF-8")
        return "https://epg.112114.xyz/logo/$encoded.png"
    }

/** 台标备用库（epg 库加载失败时由列表项二次尝试）——常量见 companion */
    // 频道别名归一表：变体名 → 规范名（同频道合并用，源自治理报告的错名归一）
    private val CHANNEL_ALIASES = mapOf(
        "浙江休闲" to "浙江民生",
        "浙江休闲台" to "浙江民生",
        "民生休闲" to "浙江民生",
        "浙江民生休闲频道" to "浙江民生",
        "浙江教科影视" to "浙江教科",
        "浙江教育科技" to "浙江教科",
        "浙江经济生活" to "浙江经视",
        "央视文化精品" to "CCTV文化精品",
    )

    /** 英文台名 → 中文名（iptv-org 英文命名条目归并回中文频道） */
    private val EN_CHANNEL_ALIAS = listOf(
        "ZHEJIANG EDUCATION TECHNOLOGY" to "浙江教科",
        "ZHEJIANG CHILDREN" to "浙江少儿",
        "ZHEJIANG ECONOMIC" to "浙江经视",
        "ZHEJIANG INTERNATIONAL" to "浙江国际",
        "ZHEJIANG PUBLIC" to "浙江公共",
        "ZHEJIANG NEWS" to "浙江新闻",
        "ZHEJIANG LIFE" to "浙江生活",
        "ZHEJIANG MOVIE" to "浙江影视",
        "QIANJIANG" to "钱江",
        "ZHEJIANG TV" to "浙江卫视",
    )

    /** 屏蔽频道名（源内广告/伪装条目） */
    private val BLOCKED_NAMES = listOf("支持作者", "SUPPORT THE AUTHOR", "SUPPORTTHEAUTHOR")

    /**
     * 省内子组变体合并：
     *  1. 别名/英文映射归一后同名的合并；
     *  2. 核心名（去省前缀）前缀互含且余尾为频道通用后缀（休闲/都市/频道/台/高清…）的合并；
     *  合并时显示名与台标优先取有台标者，全部线路并作备用源。
     */
    private fun mergeVariants(list: List<Channel>): List<Channel> {
        data class Slot(var ch: Channel)

        val slots = mutableListOf<Slot>()
        val ordered = list.sortedByDescending { it.logo.isNotBlank() } // 有台标优先做锚

        for (ch in ordered) {
            val core = coreName(ch.name)
            val anchor = slots.firstOrNull { s ->
                val a = coreName(s.ch.name)
                val b = core
                if (a == b) true
                else {
                    val (short, long) = if (a.length <= b.length) a to b else b to a
                    short.length >= 2 && long.startsWith(short) && tailCompatible(long.removePrefix(short))
                }
            }
            if (anchor == null) {
                slots.add(Slot(ch))
            } else {
                val t = anchor.ch
                anchor.ch = if (t.logo.isBlank() && ch.logo.isNotBlank()) {
                    t.copy(name = ch.name, logo = ch.logo, lines = (t.lines + ch.lines).distinctBy { it.url })
                } else {
                    t.copy(lines = (t.lines + ch.lines).distinctBy { it.url })
                }
            }
        }
        return slots.map { it.ch }
    }

    /** 别名归一（剥标签括号 → 英文映射 → 基础 normalize → 别名表） */
    private fun aliasNorm(name: String): String {
        val upper = name.uppercase()
        EN_CHANNEL_ALIAS.firstOrNull { upper.contains(it.first) }?.let { return it.second }
        val base = com.qingying.tv.data.catalog.ChannelCatalog.normalize(name.substringBefore("[").trim())
        return CHANNEL_ALIASES[base]
            ?: CHANNEL_ALIASES.entries.firstOrNull { base.contains(it.key) }?.value
            ?: base
    }

    /** 核心名：别名归一后去掉省级前缀（浙江钱江→钱江） */
    private fun coreName(name: String): String {
        val n = aliasNorm(name)
        for (p in com.qingying.tv.data.catalog.RegionCatalog.PROVINCES) {
            if (n.startsWith(p) && n.length > p.length) return n.removePrefix(p)
        }
        return n
    }

    /** 前缀互含的余尾是否为频道通用后缀（决定能否合并） */
    private fun tailCompatible(tail: String): Boolean {
        if (tail.isBlank()) return true
        return tail in setOf(
            "休闲", "都市", "频道", "台", "高清", "超清", "标清", "综合", "直播", "旗舰", "HD", "影视", "新闻",
        )
    }

    /** 显示名清洗：循环去掉尾部的括号段（"(1080p)"、"[Not 24/7]"等） */
    private fun cleanDisplayName(name: String): String {
        var n = name
        while (true) {
            val m = n.replace(Regex("\\s*[\\[（(][^\\]）)]*[\\]）)]\\s*$"), "").trim()
            if (m == n) break
            n = m
        }
        return n.ifBlank { name }
    }

    /** 屏蔽广告/伪装条目 */
    private fun isBlockedName(name: String): Boolean {
        val n = name.uppercase().replace(Regex("[^\\u4e00-\\u9fa5A-Z]"), "")
        return BLOCKED_NAMES.any { b ->
            val bn = b.uppercase().replace(Regex("[^\\u4e00-\\u9fa5A-Z]"), "")
            n == bn || n.contains(bn)
        }
    }

    /**
     * 过滤明显广告/低质线路，并按画质（4K > 1080P > 720P > 组播 > 标清）与主力源优先级降序排列。
     */
    private fun sortLinesByQuality(lines: List<com.qingying.tv.data.model.ChannelLine>): List<com.qingying.tv.data.model.ChannelLine> {
        if (lines.size <= 1) return lines
        val adKeywords = listOf("购物", "广告", "promo")
        val filtered = lines.filterNot { line ->
            val text = "${line.sourceName} ${line.url}".lowercase()
            adKeywords.any { text.contains(it) }
        }.ifEmpty { lines }

        return filtered.sortedByDescending { line ->
            val u = line.url.lowercase()
            val lbl = line.sourceName.lowercase()
            var score = 0
            when {
                u.contains("4k") || u.contains("2160") || lbl.contains("4k") -> score += 400
                u.contains("1080") || u.contains("fhd") || lbl.contains("1080") -> score += 300
                u.contains("720") || u.contains("hd") || lbl.contains("720") -> score += 200
            }
            if (u.contains("/udp/") || u.contains("/rtp/") || u.contains("udpxy")) score += 150
            if (lbl.contains("guovin") || lbl.contains("kakaxi") || lbl.contains("vbskycn")) score += 80
            score
        }
    }

    /** 本地内置台标（assets/logos/<key>.png），存在则返回 file:///android_asset/ 路径 */
    private fun assetLogoIfExists(key: String): String? = try {
        context.assets.open("logos/$key.png").close()
        "file:///android_asset/logos/$key.png"
    } catch (_: Exception) {
        null
    }

    /** 目录频道台标兜底（epg.112114.xyz 国内台标库，按目录 key 命名） */
    private fun catalogLogoUrl(key: String): String =
        "https://epg.112114.xyz/logo/" +
            java.net.URLEncoder.encode(key, "UTF-8") + ".png"

    /**
     * 整理分组（v1.4.2 分组体系）：
     *  1. 央视频道 = 目录央视 + 目录CGTN + 源"央视"系分组（含付费频道）+ 香港卫视
     *  2. 卫视频道 = 目录卫视 + 源"卫视"系分组
     *  3. 各省频道 = 源省级分组 + 未分组/地方频道里的省内频道，二级按省（浙江第一），省内按地级市排序
     *  4. 地方频道 = 无法归省的市县级频道，二级按地区
     *  5. 华数 = 频道名含"华数"（udpxy 网关系列）独立大项
     *  6. 其余源分组（电影/儿童/纪录…）按原序；组名归一合并
     *  收藏组置顶（仅视图，不参与 flatChannels 重排）
     */
    fun groupChannels(channels: List<Channel>, favorites: Set<String>): List<ChannelGroup> {
        val groupsOut = ArrayList<ChannelGroup>()

        val catalogCctv = channels.filter { it.groupName == "央视" }
        val catalogCgtn = channels.filter { it.groupName == "CGTN" }
        val catalogSat = channels.filter { it.groupName == "卫视" }
        val unmatchedAll = channels.filter { !it.id.startsWith("cat:") }

        // ---- 0a. 华数系频道抽取（频道名含"华数"，独立大项）----
        val wasuChannels = unmatchedAll.filter { it.name.contains("华数") }
        val restChannels = unmatchedAll.filter { !it.name.contains("华数") }

        val byGroup = restChannels.groupBy { it.groupName }
            .mapValues { (_, v) -> v.toMutableList() }
            .toMutableMap()

        // ---- 0b. 未分组自动分类：地区归位走省桶/地方桶，其余走主题 ----
        val unknownKeys = byGroup.keys.filter { k ->
            val clean = k.replace(Regex("[^\\u4e00-\\u9fa5A-Za-z]"), "")
            clean.isBlank() || clean == "未分组" || clean.equals("Undefined", ignoreCase = true) || clean == "其他"
        }
        val unknownChannels = unknownKeys.flatMap { byGroup.remove(it)!! }
        val unknownProvince = HashMap<String, MutableList<Channel>>()  // 地区归位：省
        val unknownLocal = mutableListOf<Channel>()                    // 地区归位：市级（暂存）
        unknownChannels.forEach { ch ->
            val region = com.qingying.tv.data.catalog.RegionCatalog.matchRegion(ch.name)
            val prov = region?.let { com.qingying.tv.data.catalog.RegionCatalog.provinceOfRegion(it) }
            if (prov != null) {
                unknownProvince.getOrPut(prov) { mutableListOf() }.add(ch)
            } else {
                val target = classifyChannel(ch.name)
                if (target != null) byGroup.getOrPut(target) { mutableListOf() }.add(ch)
                else byGroup.getOrPut("未分组") { mutableListOf() }.add(ch)
            }
        }

        // ---- 1. 央视频道（含 CGTN / 央视付费系 / 香港卫视）----
        val hkSat = restChannels.filter {
            com.qingying.tv.data.catalog.ChannelCatalog.normalize(it.name).contains("香港卫视")
        }
        val cctvSourceKeys = byGroup.keys.filter { it.contains("央视") }
        val cctvSource = cctvSourceKeys.flatMap { byGroup.remove(it)!! } + hkSat
        groupsOut.add(
            ChannelGroup(
                "央视频道",
                catalogCctv + catalogCgtn + cctvSource.distinctBy { it.id },
            )
        )

        // ---- 2. 卫视频道（目录卫视 + 源卫视系，排除已并入央视的香港卫视）----
        val satSourceKeys = byGroup.keys.filter { it.contains("卫视") }
        val satSource = satSourceKeys.flatMap { byGroup.remove(it)!! }
            .filter { !it.name.contains("香港卫视") }
        groupsOut.add(ChannelGroup("卫视频道", catalogSat + satSource.distinctBy { it.id }))

        // ---- 3. 各省频道（源省级组 + unknown 地区归位 + 地方频道省内归位；二级按省，省内按地级市排）----
        val provinceBuckets = LinkedHashMap<String, MutableList<Channel>>()
        val provinceKeys = byGroup.keys.filter { k ->
            com.qingying.tv.data.catalog.RegionCatalog.provinceOf(k) != null
        }
        provinceKeys.forEach { k ->
            val prov = com.qingying.tv.data.catalog.RegionCatalog.provinceOf(k)!!
            provinceBuckets.getOrPut(prov) { mutableListOf() }.addAll(byGroup.remove(k)!!)
        }
        unknownProvince.forEach { (prov, chs) ->
            provinceBuckets.getOrPut(prov) { mutableListOf() }.addAll(chs)
        }

        // 地方频道组拆分：省内频道归各省，剩余保留在地方频道
        val localKeys = byGroup.keys.filter {
            it.contains("地方") || it.contains("市县") || it.contains("县级")
        }
        val localAll = localKeys.flatMap { byGroup.remove(it)!! }
        val localLeft = mutableListOf<Channel>()
        localAll.forEach { ch ->
            val region = com.qingying.tv.data.catalog.RegionCatalog.matchRegion(ch.name)
            val prov = region?.let { com.qingying.tv.data.catalog.RegionCatalog.provinceOfRegion(it) }
            if (prov != null) provinceBuckets.getOrPut(prov) { mutableListOf() }.add(ch)
            else localLeft.add(ch)
        }

    if (provinceBuckets.isNotEmpty()) {
        val subs = provinceBuckets.entries.map { (prov, chs) ->
            // 省内排序：浙江用"省级→浙A→浙B…"车牌序；其余省按地级市序；无地区特征按名字殿后
            // 显示名：省名开头且归属省内市县时去省前缀（浙江绍兴影视→绍兴影视）
            // 合并：同名/前缀互含且余尾相容的变体合并为单频道多线路，台标优先锚定
            val renamed = chs.map { ch ->
                val displayName = com.qingying.tv.data.catalog.RegionCatalog.displayNameInProvince(ch.name, prov)
                ch.copy(name = displayName)
            }
            val sorted = mergeVariants(renamed).sortedWith(
                compareBy(
                    { ch ->
                        val region = com.qingying.tv.data.catalog.RegionCatalog.matchRegion(ch.name) ?: ""
                        if (prov == "浙江") com.qingying.tv.data.catalog.RegionCatalog.zhejiangOrder(region)
                        else com.qingying.tv.data.catalog.RegionCatalog.intraProvinceOrder(region)
                    },
                    { it.name },
                )
            )
            ChannelGroup(prov, sorted)
        }.sortedBy { com.qingying.tv.data.catalog.RegionCatalog.provinceOrder(it.name) }
        if (subs.isNotEmpty()) {
            groupsOut.add(ChannelGroup("各省频道", subs.flatMap { it.channels }, subs))
        }
    }

        // ---- 4. 地方频道（无法归省的市县级 → 二级按地区，其他殿后）----
        if (localLeft.isNotEmpty()) {
            val byRegion = localLeft.groupBy {
                com.qingying.tv.data.catalog.RegionCatalog.matchRegion(it.name) ?: "其他"
            }
            val subs = byRegion.entries
                .sortedBy { com.qingying.tv.data.catalog.RegionCatalog.regionOrder(it.key) }
                .map { (region, chs) -> ChannelGroup(region, chs.distinctBy { it.id }) }
            groupsOut.add(ChannelGroup("地方频道", localLeft.distinctBy { it.id }, subs))
        }

        // ---- 5. 华数独立大项 ----
        if (wasuChannels.isNotEmpty()) {
            groupsOut.add(ChannelGroup("华数", wasuChannels.distinctBy { it.id }))
        }

        // ---- 6. 其余源分组按首次出现顺序（unknown 主题新组随后补齐）----
        val remainingOrder = restChannels.map { it.groupName }.distinct().filter { byGroup.containsKey(it) }
        remainingOrder.forEach { gname ->
            val chs = byGroup.remove(gname)!!
            if (chs.isNotEmpty()) groupsOut.add(ChannelGroup(gname, chs))
        }
        byGroup.keys.toList().forEach { gname ->
            val chs = byGroup.remove(gname)!!
            if (chs.isNotEmpty()) groupsOut.add(ChannelGroup(gname, chs))
        }

        // ---- 7. 组名归一合并：剥掉 emoji/符号后同名的组合并（如"🌊港·澳·台"与"港澳台"）----
        val merged = LinkedHashMap<String, ChannelGroup>()
        groupsOut.forEach { g ->
            val key = g.name.replace(Regex("[^\\u4e00-\\u9fa5A-Za-z0-9★]"), "").ifBlank { g.name }
            val existing = merged[key]
            merged[key] = if (existing == null) {
                g.copy(name = key)
            } else {
                existing.copy(
                    channels = existing.channels + g.channels,
                    subGroups = existing.subGroups ?: g.subGroups,
                )
            }
        }

        // 收藏组置顶（仅视图层）
        if (favorites.isNotEmpty()) {
            val favs = channels.filter { favorites.contains(it.id) }
            if (favs.isNotEmpty()) {
                val favGroup = ChannelGroup("★ 我的收藏", favs)
                val out = ArrayList<ChannelGroup>()
                out.add(favGroup)
                out.addAll(merged.values)
                return out
            }
        }
        return merged.values.toList()
    }

    /**
     * 未分组频道名 → 目标源组名（null = 无法识别，留在未分组）。
     * 地区归位由 groupChannels 主流程处理，这里只做主题关键词。
     */
    private fun classifyChannel(name: String): String? {
        val n = com.qingying.tv.data.catalog.ChannelCatalog.normalize(name)
        val raw = name.uppercase()

        // 港澳台优先于主题
        if (listOf("凤凰", "香港", "澳门", "台湾", "TVB", "翡翠", "本港", "明珠", "三立", "中天", "东森", "民视", "华视", "八大", "纬来", "年代", "壹电视")
            .any { n.contains(it) || raw.contains(it) }
        ) return "港澳台"

        return when {
            n.contains("4K") || n.contains("8K") -> "4K8K频道"
            n.contains("春晚") || n.contains("晚会") -> "春晚频道"
            listOf("少儿", "卡通", "动漫", "动画", "亲子", "宝贝", "KIDS", "幼儿").any { n.contains(it) || raw.contains(it) } -> "儿童频道"
            listOf("纪录", "纪实", "DOC", "DOCUMENTARY").any { n.contains(it) || raw.contains(it) } -> "纪录频道"
            n.contains("解说") -> "解说频道"
            listOf("音乐", "MUSIC", "MTV", "歌曲").any { n.contains(it) || raw.contains(it) } -> "音乐频道"
            listOf("体育", "赛事", "足球", "篮球", "网球", "高尔夫", "赛车", "奥运", "搏击", "格斗", "电竞", "棋牌").any { n.contains(it) || raw.contains(it) } -> "体育频道"
            listOf("电影", "影院", "MOVIE", "CINEMA").any { n.contains(it) || raw.contains(it) } -> "电影频道"
            listOf("剧场", "电视剧", "影视", "戏剧", "相声", "小品", "戏曲").any { n.contains(it) || raw.contains(it) } -> "影视剧场"
            n.contains("教育") -> "教育频道"
            else -> null
        }
    }

    /** 下载源文本；失败返回 Failure（保留其他源可用性）。支持 asset:// 本地兜底 */
    private fun fetchSource(src: PlaylistSource): Result<String> = runCatching {
        if (src.url.startsWith("asset://")) {
            val assetPath = src.url.removePrefix("asset://")
            return@runCatching context.assets.open(assetPath).bufferedReader().use { it.readText() }
        }
        val req = Request.Builder()
            .url(src.url)
            .header("User-Agent", DEFAULT_UA)
            .build()
        client.newCall(req).execute().use { resp ->
            require(resp.isSuccessful) { "HTTP ${resp.code}" }
            resp.body?.string().orEmpty()
        }
    }

    // ---- 磁盘缓存 ----
    private fun readCache(): Triple<List<Channel>, Long, List<String>>? = runCatching {
        if (!cacheFile.exists()) return null
        val wrapper = json.decodeFromString<CacheWrapper>(cacheFile.readText())
        Triple(wrapper.channels, wrapper.savedAt, wrapper.epgUrls)
    }.getOrNull()

    private fun writeCache(channels: List<Channel>) = runCatching {
        cacheFile.writeText(
            json.encodeToString(CacheWrapper(System.currentTimeMillis(), channels, discoveredEpgUrls))
        )
    }

    @Serializable
    private data class CacheWrapper(
        val savedAt: Long,
        val channels: List<Channel>,
        val epgUrls: List<String> = emptyList(), // 兼容旧缓存（旧版无此字段）
    )

    /** 导入本地文件（U 盘 / SAF Uri）并作为订阅保存 */
    suspend fun importLocalFile(name: String, text: String): Int {
        val parsed = M3UParser.parse(text, name)
        // 本地导入内容转存为缓存内的独立文件订阅（内容持久化到 filesDir）
        if (parsed.channels.isEmpty()) return 0
        val dir = File(context.filesDir, "local_sources")
        dir.mkdirs()
        val safe = name.replace(Regex("[^A-Za-z0-9\\u4e00-\\u9fa5._-]"), "_")
        File(dir, "$safe.m3u").writeText(text)
        val list = prefs.userSources.first().toMutableList()
        val url = File(dir, "$safe.m3u").toURI().toString()
        if (list.none { it.url == url }) {
            list.add(PlaylistSource(name = name, url = url))
            prefs.saveUserSources(list)
        }
        return parsed.channels.size
    }

    fun invalidateCache() {
        cachedChannels = null
        mergedChannels = null
        cacheFile.delete()
    }

    companion object {
        const val DEFAULT_UA = "Lavf/60.3.100"

        /** 台标主库（与 m3u tvg-logo / 内置兜底同源） */
        const val LOGO_FALLBACK_BASE = "https://epg.112114.xyz/logo/"

        /**
         * 台标备用库：与主库不同域名、不同 CDN（fanmingming 公益台标库，CloudFlare）。
         * 主库不可达时由列表项二次尝试，构成真正的双源冗余。
         */
        fun logoAltUrl(name: String): String =
            "https://live.fanmingming.cn/tv/" +
                java.net.URLEncoder.encode(name, "UTF-8") + ".png"
    }
}


