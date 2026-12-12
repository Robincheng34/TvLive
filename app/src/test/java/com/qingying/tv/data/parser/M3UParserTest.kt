package com.qingying.tv.data.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** M3U 解析纯函数单测：归一化、合并键、基本解析——改动分组/合并规则时的回归护栏 */
class M3UParserTest {

    @Test
    fun normalizeName_stripsQualityAndSuffixes() {
        assertEquals("CCTV1综合", M3UParser.normalizeName("CCTV-1 综合高清"))
        // "+" 在中间（CCTV5+体育）不剥离，仅尾部的 + 才去；HD 后缀剥离
        assertEquals("CCTV5+体育", M3UParser.normalizeName("CCTV-5+ 体育HD"))
        assertEquals("浙江卫视", M3UParser.normalizeName("浙江卫视 高清"))
    }

    @Test
    fun mergeKey_prefersTvgId() {
        assertEquals("id:cctv1", M3UParser.mergeKey("cctv1", "CCTV-1 综合"))
        // 无 tvg-id 时按规范名；"综合"是频道标识的一部分不剥离，避免综合/新闻频道误合并
        assertEquals("name:CCTV1综合", M3UParser.mergeKey("", "CCTV-1 综合"))
    }

    @Test
    fun parse_mergesSameChannelLinesAndExtractsEpgUrl() {
        val m3u = """
            #EXTM3U x-tvg-url="https://epg.test/xmltv.xml"
            #EXTINF:-1 tvg-id="cctv1" tvg-name="CCTV1" group-title="央视",CCTV-1 综合
            http://a.test/1.m3u8
            #EXTINF:-1 tvg-id="cctv1" tvg-name="CCTV1" group-title="央视",CCTV-1 综合
            http://b.test/1.m3u8
        """.trimIndent()
        val r = M3UParser.parse(m3u, "测试源")
        assertEquals(1, r.channels.size)
        assertEquals(2, r.channels[0].lines.size)
        assertEquals("https://epg.test/xmltv.xml", r.epgUrl)
    }

    @Test
    fun parse_ignoresNonHttpUrls() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1,测试频道
            file:///local/path
        """.trimIndent()
        assertTrue(M3UParser.parse(m3u, "测试源").channels.isEmpty())
    }
}
