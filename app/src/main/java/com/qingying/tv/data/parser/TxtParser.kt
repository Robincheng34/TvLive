package com.qingying.tv.data.parser

import com.qingying.tv.data.model.Channel
import com.qingying.tv.data.model.ChannelLine

/**
 * TXT 直播源解析器（#genre# 分组格式，如 kakaxi udpxy 网关源）
 *
 * 格式：
 *   央视频道,#genre#
 *   CCTV-1,http://xxx.m3u8
 *   CCTV-2,http://yyy.m3u8
 *   卫视频道,#genre#
 *   浙江卫视,http://zzz
 */
object TxtParser {

    fun parse(text: String, sourceName: String): M3UParser.ParseResult {
        val raw = LinkedHashMap<String, Channel>()
        var currentGroup = "未分组"

        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach

            if (line.endsWith("#genre#")) {
                currentGroup = line.removeSuffix("#genre#").trim().ifBlank { "未分组" }
                return@forEach
            }

            val comma = line.indexOf(',')
            if (comma <= 0) return@forEach
            val name = line.substring(0, comma).trim()
            // kakaxi 类 txt 形如 "CCTV1,http://ip:port/rtp/239.x:y$安徽电信11"：
            // $ 之后是节点备注而非 URL 的一部分，必须剥掉，否则整条线路不可播
            val url = line.substring(comma + 1).trim().substringBefore('|').substringBefore('$').trim()
            if (name.isBlank()) return@forEach
            if (!url.startsWith("http") && !url.startsWith("rtmp") && !url.startsWith("rtsp")) return@forEach

            val key = M3UParser.mergeKey(name, name)
            val newLine = ChannelLine(url = url, sourceName = sourceName)
            val existing = raw[key]
            if (existing == null) {
                raw[key] = Channel(
                    id = key,
                    name = name,
                    tvgId = name,
                    logo = "",
                    groupName = currentGroup,
                    lines = listOf(newLine),
                )
            } else if (existing.lines.none { it.url == url }) {
                raw[key] = existing.copy(lines = existing.lines + newLine)
            }
        }

        return M3UParser.ParseResult(raw.values.toList(), null)
    }
}
