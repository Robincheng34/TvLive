package com.qingying.tv.data.parser

import com.qingying.tv.data.model.EpgChannel
import com.qingying.tv.data.model.EpgProgramme
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.Reader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * XMLTV 节目单解析器
 *
 * <tv>
 *   <channel id="cctv1"><display-name>CCTV-1</display-name></channel>
 *   <programme start="20261208093000 +0800" stop="20261208100000 +0800" channel="cctv1">
 *     <title>新闻</title><desc>...</desc>
 *   </programme>
 * </tv>
 */
object XmltvParser {

    data class ParseResult(
        val channels: List<EpgChannel>,
        val programmes: List<EpgProgramme>,
    )

    fun parse(reader: Reader): ParseResult {
        val channels = ArrayList<EpgChannel>()
        val programmes = ArrayList<EpgProgramme>()
        val curNames = ArrayList<String>()
        var curChannelId = ""
        var inChannel = false
        var inProgramme = false
        var pStart = ""; var pStop = ""; var pChannelId = ""
        var pTitle = ""; var pDesc = ""
        var inTitle = false; var inDesc = false

        val parser = XmlPullParserFactory.newInstance().newPullParser() as XmlPullParser
        parser.setInput(reader)

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "channel" -> {
                        inChannel = true
                        curNames.clear()
                        curChannelId = parser.getAttributeValue(null, "id") ?: ""
                    }
                    "display-name" -> if (inChannel) curNames.add(parser.nextText().trim())
                    "programme" -> {
                        inProgramme = true
                        pStart = parser.getAttributeValue(null, "start") ?: ""
                        pStop = parser.getAttributeValue(null, "stop") ?: ""
                        pChannelId = parser.getAttributeValue(null, "channel") ?: ""
                        pTitle = ""; pDesc = ""
                    }
                    "title" -> if (inProgramme) { inTitle = true }
                    "desc" -> if (inProgramme) { inDesc = true }
                }

                XmlPullParser.TEXT -> {
                    if (inTitle) pTitle = parser.text?.trim() ?: ""
                    else if (inDesc) pDesc = parser.text?.trim() ?: ""
                }

                XmlPullParser.END_TAG -> when (parser.name) {
                    "channel" -> {
                        if (curChannelId.isNotBlank()) {
                            channels.add(EpgChannel(curChannelId, curNames.toList()))
                        }
                        inChannel = false
                    }
                    "title" -> inTitle = false
                    "desc" -> inDesc = false
                    "programme" -> {
                        val startMs = parseXmltvTime(pStart)
                        val stopMs = parseXmltvTime(pStop)
                        if (pChannelId.isNotBlank() && startMs > 0 && pTitle.isNotBlank()) {
                            programmes.add(
                                EpgProgramme(
                                    channelId = pChannelId,
                                    startMs = startMs,
                                    stopMs = if (stopMs > startMs) stopMs else startMs + 30 * 60_000L,
                                    title = pTitle,
                                    desc = pDesc,
                                )
                            )
                        }
                        inProgramme = false
                    }
                }
            }
            event = parser.next()
        }

        return ParseResult(channels, programmes)
    }

    // SimpleDateFormat 非线程安全：不共享单例，每次局部创建（EPG 虽当前单线程解析，
    // 但作为纯函数工具被并发调用时也不会有隐患）。
    private fun fmt(zone: TimeZone): SimpleDateFormat =
        SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = zone }

    /** XMLTV 时间格式：20261208093000 +0800 / 20261208093000 UTC / 无时区 */
    fun parseXmltvTime(raw: String): Long {
        if (raw.isBlank()) return -1
        val parts = raw.trim().split(" ", limit = 2)
        val dt = parts[0].padEnd(14, '0').take(14)
        val tz = parts.getOrNull(1)?.uppercase() ?: ""
        return try {
            val parsed = when {
                tz.contains("UTC") || tz == "Z" -> fmt(TimeZone.getTimeZone("UTC")).parse(dt)
                tz.matches(Regex("[+-]\\d{4}")) -> {
                    val hours = tz.substring(1, 3).toInt() * (if (tz[0] == '-') -1 else 1)
                    val minutes = tz.substring(3, 5).toInt() * (if (tz[0] == '-') -1 else 1)
                    val sign = if (hours >= 0) "+" else "-"
                    val hh = Math.abs(hours).toString().padStart(2, '0')
                    val mm = Math.abs(minutes).toString().padStart(2, '0')
                    fmt(TimeZone.getTimeZone("GMT$sign$hh:$mm")).parse(dt)
                }
                else -> fmt(TimeZone.getDefault()).parse(dt)
            }
            parsed?.time ?: -1
        } catch (e: Exception) {
            -1
        }
    }
}
