package com.qingying.tv.metrics

import android.util.Log

/**
 * 可观测性最小埋点集（对标 NeoVideoHub 经验：没有埋点就没有后面所有定位）。
 *
 * 设计要点：
 * - 结构化单行日志，固定前缀 [LIVE_METRIC]，adb logcat 一行抓取、可脚本解析；
 * - 只记"事件 + 关键数字"，不记隐私、不记大对象；
 * - 首帧耗时用 ground-truth 的 onRenderedFirstFrame 计时，P50/P95 由 dump() 的样本序列离线算；
 * - 单例、无锁竞争写入（事件在各自线程调用，仅累加计数器用 AtomicLong）。
 */
object LiveMetrics {

    private const val TAG = "LIVE_METRIC"

    // ---- 会话内累计计数（原子，跨线程安全）----
    private val playAttempts = java.util.concurrent.atomic.AtomicLong()      // 起播尝试次数（含换源/换台后的重播）
    private val playSuccess = java.util.concurrent.atomic.AtomicLong()       // 真正出首帧的次数
    private val playErrors = java.util.concurrent.atomic.AtomicLong()        // 播放错误次数
    private val switchSourceCount = java.util.concurrent.atomic.AtomicLong() // 换源次数
    private val switchChannelCount = java.util.concurrent.atomic.AtomicLong()// 换台次数
    private val stallCount = java.util.concurrent.atomic.AtomicLong()        // 卡顿检测次数
    private val recoverL1 = java.util.concurrent.atomic.AtomicLong()         // 分级恢复：重播
    private val recoverL2 = java.util.concurrent.atomic.AtomicLong()         // 分级恢复：换源
    private val recoverL3 = java.util.concurrent.atomic.AtomicLong()         // 分级恢复：换台
    private val netLostCount = java.util.concurrent.atomic.AtomicLong()      // 断网次数
    private val netReplayCount = java.util.concurrent.atomic.AtomicLong()    // 联网重播次数
    private val fallbackHit = java.util.concurrent.atomic.AtomicLong()       // 兜底命中次数

    // 首帧耗时样本（毫秒），容量上限防止无限增长
    private val firstFrameSamples = java.util.Collections.synchronizedList(ArrayList<Long>())
    private const val MAX_SAMPLES = 500

    private fun emit(line: String) = Log.i(TAG, line)

    // ---- 事件方法 ----

    fun playAttempt(channel: String, lineIdx: Int, isRetry: Boolean) {
        playAttempts.incrementAndGet()
        emit("event=play_attempt ch=$channel line=$lineIdx retry=$isRetry")
    }

    /** 首帧真正渲染，记录耗时（从起播起算） */
    fun firstFrame(channel: String, elapsedMs: Long) {
        playSuccess.incrementAndGet()
        synchronized(firstFrameSamples) {
            if (firstFrameSamples.size < MAX_SAMPLES) firstFrameSamples.add(elapsedMs)
        }
        emit("event=first_frame ch=$channel elapsed_ms=$elapsedMs")
    }

    fun playError(channel: String, code: String) {
        playErrors.incrementAndGet()
        emit("event=play_error ch=$channel code=$code")
    }

    fun switchSource(from: Int, to: Int, total: Int, user: Boolean) {
        switchSourceCount.incrementAndGet()
        emit("event=switch_source from=$from to=$to total=$total user=$user")
    }

    fun switchChannel(from: String, to: String) {
        switchChannelCount.incrementAndGet()
        emit("event=switch_channel from=$from to=$to")
    }

    fun stallDetected(channel: String, kind: String) {
        stallCount.incrementAndGet()
        emit("event=stall ch=$channel kind=$kind")
    }

    fun recover(level: Int, channel: String) {
        when (level) {
            1 -> recoverL1.incrementAndGet()
            2 -> recoverL2.incrementAndGet()
            3 -> recoverL3.incrementAndGet()
        }
        emit("event=recover level=L$level ch=$channel")
    }

    fun networkLost() {
        netLostCount.incrementAndGet()
        emit("event=net_lost")
    }

    fun networkReplay() {
        netReplayCount.incrementAndGet()
        emit("event=net_replay")
    }

    fun fallback(kind: String) {
        fallbackHit.incrementAndGet()
        emit("event=fallback kind=$kind")
    }

    /** 把首帧耗时样本与累计计数一次性 dump 出来（adb logcat -s LIVE_METRIC 抓取） */
    fun dump() {
        val sorted: List<Long>
        synchronized(firstFrameSamples) { sorted = firstFrameSamples.sorted() }
        fun pct(p: Int): Long = if (sorted.isEmpty()) -1
            else sorted[(sorted.size * p / 100).coerceIn(0, sorted.size - 1)]
        emit(
            "summary attempts=${playAttempts.get()} success=${playSuccess.get()} " +
                "errors=${playErrors.get()} switch_src=${switchSourceCount.get()} " +
                "switch_ch=${switchChannelCount.get()} stall=${stallCount.get()} " +
                "recoverL1=${recoverL1.get()} recoverL2=${recoverL2.get()} recoverL3=${recoverL3.get()} " +
                "net_lost=${netLostCount.get()} net_replay=${netReplayCount.get()} " +
                "fallback=${fallbackHit.get()} firstframe_n=${sorted.size} " +
                "firstframe_p50=${pct(50)}ms firstframe_p95=${pct(95)}ms"
        )
    }

    /** 会话切换时重置（可选，便于分段统计） */
    fun reset() {
        listOf(playAttempts, playSuccess, playErrors, switchSourceCount, switchChannelCount,
            stallCount, recoverL1, recoverL2, recoverL3, netLostCount, netReplayCount, fallbackHit)
            .forEach { it.set(0) }
        synchronized(firstFrameSamples) { firstFrameSamples.clear() }
    }
}
