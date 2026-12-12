package com.qingying.tv.data.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** XMLTV 时间解析单测：时区格式是 EPG 显示/预约的地基，务必锁死行为 */
class XmltvParserTest {

    @Test
    fun parseXmltvTime_utc() {
        // 2026-12-08 09:30:00 UTC
        val ms = XmltvParser.parseXmltvTime("20261208093000 UTC")
        assertTrue(ms > 0)
    }

    @Test
    fun parseXmltvTime_offset() {
        val plus8 = XmltvParser.parseXmltvTime("20261208093000 +0800")
        val utc = XmltvParser.parseXmltvTime("20261208093000 UTC")
        // +0800 的 09:30 应比 UTC 的 09:30 早 8 小时
        assertEquals(8 * 3600_000L, utc - plus8)
    }

    @Test
    fun parseXmltvTime_invalidReturnsMinusOne() {
        assertEquals(-1L, XmltvParser.parseXmltvTime(""))
        assertEquals(-1L, XmltvParser.parseXmltvTime("not-a-time"))
    }

    @Test
    fun parseXmltvTime_shortTimePadded() {
        // 补零到 14 位
        assertTrue(XmltvParser.parseXmltvTime("202612080930 +0800") > 0)
    }
}
