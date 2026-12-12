package com.qingying.tv.data.parser

import com.qingying.tv.data.model.Channel
import com.qingying.tv.data.model.ChannelLine
import java.security.MessageDigest

/**
 * M3U/M3U8 播放列表解析器（IPTV 扩展属性兼容）
 *
 * 支持：
 *  #EXTM3U x-tvg-url="..."（EPG 地址提取）
 *  #EXTINF:-1 tvg-id="cctv1" tvg-name="CCTV1" tvg-logo="..." group-title="央视频道",CCTV-1 综合
 *  #KODIPROP / #EXTVLCOPT 行忽略
 *  url 后缀管道参数（url|User-Agent=xxx）合并到 URL
 */
object M3UParser {

    data class ParseResult(
        val channels: List<Channel>,
        val epgUrl: String?,
    )

    fun parse(text: String, sourceName: String): ParseResult {
        val epgUrl: MutableMap<String, String> = LinkedHashMap()
        var pendingTvgId = ""
        var pendingTvgName = ""
        var pendingLogo = ""
        var pendingGroup = ""
        var pendingTitle = ""

        val raw = LinkedHashMap<String, Channel>() // key = mergeKey -> channel

        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach

            when {
                line.startsWith("#EXTM3U") -> {
                    extractAttr(line, "x-tvg-url")?.let { if (it.isNotBlank()) epgUrl["default"] = it }
                }

                line.startsWith("#EXTINF") -> {
                    pendingTvgId = extractAttr(line, "tvg-id") ?: ""
                    pendingTvgName = extractAttr(line, "tvg-name") ?: ""
                    pendingLogo = extractAttr(line, "tvg-logo") ?: ""
                    pendingGroup = extractAttr(line, "group-title") ?: "未分组"
                    pendingTitle = line.substringAfterLast(',').trim()
                }

                line.startsWith("#") -> return@forEach // 其他注释/指令行跳过

                else -> {
                    // URL 行
                    if (pendingTitle.isEmpty() && pendingTvgName.isEmpty()) return@forEach
                    val url = normalizeUrl(line)
                    if (!url.startsWith("http") && !url.startsWith("rtmp") && !url.startsWith("rtsp")) return@forEach

                    val name = pendingTitle.ifBlank { pendingTvgName.ifBlank { "未知频道" } }
                    val tvgId = pendingTvgId.ifBlank { pendingTvgName }
                    val key = mergeKey(tvgId, name)

                    val existing = raw[key]
                    val newLine = ChannelLine(url = url, sourceName = sourceName)
                    if (existing == null) {
                        raw[key] = Channel(
                            id = key,
                            name = name,
                            tvgId = pendingTvgId,
                            logo = pendingLogo,
                            groupName = pendingGroup,
                            lines = listOf(newLine),
                        )
                    } else {
                        // 去重：完全相同 URL 不重复加入
                        if (existing.lines.none { it.url == url }) {
                            raw[key] = existing.copy(lines = existing.lines + newLine)
                        }
                    }
                    pendingTvgId = ""; pendingTvgName = ""; pendingLogo = ""
                    pendingGroup = ""; pendingTitle = ""
                }
            }
        }

        val list = raw.values.toList()
        return ParseResult(list, epgUrl["default"])
    }

    /** 解析 url|User-Agent= 之类的管道后缀（第一版仅剥离，UA 全局统一） */
    private fun normalizeUrl(line: String): String {
        val pipe = line.indexOf('|')
        return if (pipe > 0) line.substring(0, pipe).trim() else line.trim()
    }

    private fun extractAttr(line: String, attr: String): String? {
        val idx = line.indexOf("$attr=\"")
        if (idx < 0) return null
        val start = idx + attr.length + 2
        val end = line.indexOf('"', start)
        return if (end > start) line.substring(start, end) else null
    }

    /** 合并键：优先 tvg-id，其次规范化频道名 */
    fun mergeKey(tvgId: String, name: String): String {
        return if (tvgId.isNotBlank()) "id:$tvgId" else "name:${normalizeName(name)}"
    }

    /** 频道名规范化：去空格、去"高清/HD/标清/SD/频道/CCTV-"变体等，提升合并与 EPG 匹配率 */
    fun normalizeName(name: String): String {
        var n = name.trim().uppercase()
        n = n.replace(Regex("[\\s_]+"), "")
        n = n.replace(Regex("(高清|超清|标清|蓝光|4K|8K|HD|FHD|SD|UHD|CHANNEL|频道|-|＋|\\+)+$"), "")
        n = n.replace("CCTV-", "CCTV")
        n = n.replace("CCTV.", "CCTV")
        n = n.replace("CGTN-", "CGTN")
        n = n.replace("卫视+", "卫视")
        return n
    }

    fun md5(s: String): String {
        val d = MessageDigest.getInstance("MD5").digest(s.toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }
}
