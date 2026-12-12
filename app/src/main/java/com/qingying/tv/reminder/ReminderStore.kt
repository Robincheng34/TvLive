package com.qingying.tv.reminder

import android.content.Context
import com.qingying.tv.data.model.EpgProgramme
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** 预约提醒的持久化记录（应用重启后仍保留状态） */
object ReminderStore {

    private fun file(context: Context) = File(context.filesDir, "reminders.json")

    @Serializable
    data class Record(
        val channelId: String,
        val channelName: String,
        val startMs: Long,
        val title: String,
    )

    /** 已设置（且未过期）的提醒 startMs 集合，用于 EPG 面板标记 */
    fun load(context: Context): Set<Long> = runCatching {
        raw(context)
            .filter { it.startMs > System.currentTimeMillis() } // 过滤已过期的
            .map { it.startMs }
            .toSet()
    }.getOrDefault(emptySet())

    fun add(context: Context, startMs: Long, channelId: String, channelName: String, title: String) = runCatching {
        val list = raw(context).toMutableList()
        if (list.none { it.startMs == startMs }) {
            list.add(Record(channelId, channelName, startMs, title))
            write(context, list)
        }
    }

    /** 清空全部提醒记录（不负责取消已注册的 Alarm） */
    fun clearAll(context: Context) = write(context, emptyList())

    /** 取回未过期的完整记录，用于权限状态变化后重建 Alarm（如精确闹钟权限刚被授予） */
    fun activeRecords(context: Context): List<Record> = runCatching {
        raw(context).filter { it.startMs > System.currentTimeMillis() }
    }.getOrDefault(emptyList())

    private fun raw(context: Context): List<Record> = runCatching {
        val f = file(context)
        if (!f.exists()) return@runCatching emptyList()
        Json.decodeFromString<List<Record>>(f.readText())
    }.getOrDefault(emptyList())

    private fun write(context: Context, list: List<Record>) = runCatching {
        file(context).writeText(Json.encodeToString(list))
    }
}
