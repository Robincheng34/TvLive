package com.qingying.tv.data.model

import kotlinx.serialization.Serializable

/** 一个直播线路（同一频道可有多个线路，来自不同源） */
@Serializable
data class ChannelLine(
    val url: String,
    val sourceName: String,
)

/** 频道：由同名/同 tvg-id 的条目合并而成 */
@Serializable
data class Channel(
    val id: String,            // tvg-id 或规范名 hash
    val name: String,          // 显示名
    val tvgId: String,         // 原始 tvg-id（可能为空）
    val logo: String,          // 台标 url（可能为空）
    val groupName: String,     // 分组名
    val lines: List<ChannelLine>,
)

/** 分组（可带二级子分组：各省频道按省、地方频道按地区） */
@Serializable
data class ChannelGroup(
    val name: String,
    val channels: List<Channel>,
    val subGroups: List<ChannelGroup>? = null,
)

/** 直播源定义（内置或用户订阅） */
@Serializable
data class PlaylistSource(
    val name: String,
    val url: String,
    val builtin: Boolean = false,
    val enabled: Boolean = true,
)

/** XMLTV 的一档节目 */
@Serializable
data class EpgProgramme(
    val channelId: String,
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val desc: String = "",
)

/** XMLTV 频道（display-name 用于与 m3u 频道名模糊匹配） */
@Serializable
data class EpgChannel(
    val id: String,
    val displayNames: List<String>,
)
