package com.qingying.tv.data.repo

import android.content.Context
import com.qingying.tv.data.model.Channel
import com.qingying.tv.data.model.EpgProgramme
import com.qingying.tv.data.parser.M3UParser
import com.qingying.tv.data.parser.XmltvParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.StringReader
import java.util.concurrent.TimeUnit

/**
 * EPG（XMLTV）仓库：
 * - EPG 地址优先取 m3u 头部 x-tvg-url，其次用户在订阅里自带（内置默认源）
 * - 解析后建 双索引：channelId -> programmes；规范化频道名 -> channelId
 * - 磁盘缓存 + 内存缓存
 */
class EpgRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val cacheFile get() = File(context.cacheDir, "epg_cache.json")
    private val CACHE_TTL = 6 * 3600_000L

    private var byChannelId: Map<String, List<EpgProgramme>> = emptyMap()
    private var byName: Map<String, List<String>> = emptyMap()  // 规范化频道名 -> 候选 epg channelId（按节目数降序）
    private var loaded = false
    private var lastLoadMs = 0L

    /** 从内置源定义/传入地址拉取并解析 */
    suspend fun load(epgUrls: List<String>, force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (!force && loaded) return@withContext true
        val cache = if (!force) readCache() else null
        if (cache != null && System.currentTimeMillis() - cache.savedAt < CACHE_TTL) {
            android.util.Log.d("TvLive", "EPG 用缓存: ${cache.channels.size} 频道 / ${cache.programmes.size} 节目")
            index(cache.channels, cache.programmes)
            return@withContext true
        }

        val allProgrammes = ArrayList<EpgProgramme>()
        val allChannels = ArrayList<com.qingying.tv.data.model.EpgChannel>()
        var ok = false
        for (url in epgUrls.filter { it.isNotBlank() }.take(4)) { // 最多拉 4 个，避免超时太久
            runCatching {
                val req = Request.Builder().url(url)
                    .header("User-Agent", SourceRepository.DEFAULT_UA).build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching
                    val text = resp.body?.string() ?: return@runCatching
                    val result = XmltvParser.parse(StringReader(text))
                    allChannels.addAll(result.channels)
                    allProgrammes.addAll(result.programmes)
                    ok = true
                }
            }
        }

        if (ok) {
            index(allChannels, allProgrammes)
            writeCache(allChannels, allProgrammes)
            android.util.Log.d("TvLive", "EPG 网络拉取成功: ${allChannels.size} 频道 / ${allProgrammes.size} 节目")
        } else if (cache != null) {
            // 网络失败时用过期缓存兜底，至少能显示节目单
            android.util.Log.d("TvLive", "EPG 网络失败，回退过期缓存 ${cache.channels.size} 频道")
            index(cache.channels, cache.programmes)
            return@withContext true
        }
        ok
    }

    private fun index(
        channels: List<com.qingying.tv.data.model.EpgChannel>,
        programmes: List<EpgProgramme>,
    ) {
        byChannelId = programmes.groupBy { it.channelId }
            .mapValues { (_, v) -> v.sortedBy { it.startMs } }
        // 同一节目名在 xmltv 里可能出现多个 channel id（如「CCTV-1 综合」545932 有节目，
        // 而「CCTV1」583631 一条节目都没有）。按节目数降序建多值索引，查询时优先取有节目的那个。
        val progCount = programmes.groupingBy { it.channelId }.eachCount()
        val nameMap = HashMap<String, MutableList<String>>()
        channels.sortedByDescending { progCount[it.id] ?: 0 }.forEach { ch ->
            ch.displayNames.forEach { dn ->
                val keys = listOf(
                    com.qingying.tv.data.catalog.ChannelCatalog.normalize(dn),
                    M3UParser.normalizeName(dn),
                )
                keys.forEach { k ->
                    if (k.isBlank()) return@forEach
                    val list = nameMap.getOrPut(k) { mutableListOf() }
                    if (ch.id !in list) list.add(ch.id)
                }
            }
        }
        byName = nameMap
        loaded = true
        lastLoadMs = System.currentTimeMillis()
    }

    /** 查询某频道在指定时间附近的节目单（当天前后各延伸 12 小时） */
    fun programmesFor(channel: Channel, nowMs: Long): List<EpgProgramme> {
        val ids = candidateEpgIds(channel)
        if (ids.isEmpty()) {
            android.util.Log.d("TvLive", "EPG 未匹配: ${channel.name} (tvgId=${channel.tvgId})")
            return emptyList()
        }
        var fallback: List<EpgProgramme>? = null
        for (id in ids) {
            val list = byChannelId[id] ?: continue
            if (list.isEmpty()) continue
            val out = list.filter { it.stopMs > nowMs - 12 * 3600_000L && it.startMs < nowMs + 12 * 3600_000L }
            if (out.isNotEmpty()) {
                android.util.Log.d("TvLive", "EPG 命中 ${channel.name} -> id=$id, 节目 ${out.size}/${list.size}")
                return out
            }
            if (fallback == null) fallback = out
        }
        android.util.Log.d("TvLive", "EPG 命中但无当前节目: ${channel.name} ids=${ids.take(3)}")
        return fallback ?: emptyList()
    }

    fun currentProgramme(channel: Channel, nowMs: Long): EpgProgramme? =
        programmesFor(channel, nowMs).firstOrNull { nowMs in it.startMs until it.stopMs }

    fun nextProgramme(channel: Channel, nowMs: Long): EpgProgramme? =
        programmesFor(channel, nowMs).firstOrNull { it.startMs > nowMs }

    /** m3u 频道 -> xmltv 频道候选 id：tvg-id 直配优先，其次增强归一化名（剥离画质/节目尾缀） */
    private fun candidateEpgIds(channel: Channel): List<String> {
        val ids = ArrayList<String>(3)
        if (channel.tvgId.isNotBlank() && byChannelId.containsKey(channel.tvgId)) ids.add(channel.tvgId)
        byName[com.qingying.tv.data.catalog.ChannelCatalog.normalize(channel.name)]?.let {
            it.forEach { id -> if (id !in ids) ids.add(id) }
        }
        return ids
    }

    fun isLoaded() = loaded

    fun invalidate() {
        loaded = false
        byChannelId = emptyMap()
        byName = emptyMap()
        cacheFile.delete()
    }

    private fun readCache(): EpgCache? = runCatching {
        if (!cacheFile.exists()) return null
        json.decodeFromString<EpgCache>(cacheFile.readText())
    }.getOrNull()

    private fun writeCache(
        channels: List<com.qingying.tv.data.model.EpgChannel>,
        programmes: List<EpgProgramme>,
    ) = runCatching {
        // 只缓存未来 3 天内的节目，控制体积
        val now = System.currentTimeMillis()
        val trimmed = programmes.filter { it.stopMs > now - 3600_000L && it.startMs < now + 3 * 24 * 3600_000L }
        cacheFile.writeText(json.encodeToString(EpgCache(System.currentTimeMillis(), channels, trimmed)))
    }

    @kotlinx.serialization.Serializable
    private data class EpgCache(
        val savedAt: Long,
        val channels: List<com.qingying.tv.data.model.EpgChannel>,
        val programmes: List<EpgProgramme>,
    )
}
