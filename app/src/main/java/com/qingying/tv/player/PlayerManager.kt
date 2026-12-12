package com.qingying.tv.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.util.EventLogger
import com.qingying.tv.BuildConfig
import com.qingying.tv.data.model.Channel
import com.qingying.tv.data.repo.SourceRepository
import com.qingying.tv.metrics.LiveMetrics
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * ExoPlayer 播放管理：单频道多线路自动切换
 *
 * 事件流：
 *  onState(PLAYING)    -> 成功
 *  onTimeout()         -> 8 秒仍在缓冲，判定线路劣化
 *  onError()           -> 线路出错
 *  由上层决定切换到下一线路（failover）
 */
class PlayerManager(context: Context) {

    interface Listener {
        fun onPlaying()
        fun onBuffering()
        fun onIdle()
        fun onError(message: String)
        fun onTimeout()

        /** 画面正常但该线路没有可解码的音频（MP2/AC-3 等本机无解码器） */
        fun onSilentLine()
    }

    var listener: Listener? = null

    private val player: ExoPlayer = run {
        val dataSourceFactory = OkHttpDataSource.Factory(
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
        ).setUserAgent(SourceRepository.DEFAULT_UA)

        ExoPlayer.Builder(context)
            .setRenderersFactory(
                androidx.media3.exoplayer.DefaultRenderersFactory(context)
                    // 优先使用 FFmpeg 软解扩展：手机没有 MP2 / E-AC-3 / DTS 硬解时兜底
                    .setExtensionRendererMode(
                        androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                    )
            )
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(dataSourceFactory)
                    .setLiveTargetOffsetMs(8_000)
            )
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        /* minBufferMs = */ 15_000,
                        /* maxBufferMs = */ 50_000,
                        /* bufferForPlaybackMs = */ 1_200,
                        /* bufferForPlaybackAfterRebufferMs = */ 3_000,
                    ).build()
            )
            .build()
    }

    private val timeoutHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var timeoutRunnable: Runnable? = null
    private var silentCheckRunnable: Runnable? = null
    private var isPreparing = false
    private var currentLineIndex = 0
    private var silentReported = false
    @Volatile private var videoFrameRendered = false  // 当前线路是否已真正渲染出视频帧
    @Volatile private var playStartMs = 0L            // 本次起播起始时刻，用于首帧耗时埋点
    private var activeChannelName = ""                // 当前频道名（埋点用）
    private var activeIsRetry = false                  // 本次起播是否为重试/换源

    val playerInstance: ExoPlayer get() = player

    /** 播放指定线路 */
    fun playLine(channel: Channel, lineIndex: Int, isRetry: Boolean = false) {
        if (channel.lines.isEmpty()) return
        currentLineIndex = lineIndex.coerceIn(0, channel.lines.size - 1)
        val line = channel.lines[currentLineIndex]

        activeChannelName = channel.name
        activeIsRetry = isRetry
        playStartMs = System.currentTimeMillis()
        LiveMetrics.playAttempt(channel.name, currentLineIndex, isRetry)

        isPreparing = true
        silentReported = false
        videoFrameRendered = false
        cancelSilentCheck()
        armTimeout()

        player.setMediaItem(
            MediaItem.Builder()
                .setUri(line.url)
                .build()
        )
        player.prepare()
        player.playWhenReady = true
    }

    fun currentLine(): Int = currentLineIndex

    /** 有视频轨道且有任一可解码音频轨道才算「有声」 */
    private fun hasDecodableAudio(): Boolean {
        val groups = player.currentTracks.groups
        val hasVideo = groups.any { it.type == C.TRACK_TYPE_VIDEO }
        if (!hasVideo) return true
        return groups.any { g ->
            g.type == C.TRACK_TYPE_AUDIO && (0 until g.length).any { g.isTrackSupported(it) }
        }
    }

    fun stop() {
        cancelTimeout()
        cancelSilentCheck()
        isPreparing = false
        player.stop()
        player.clearMediaItems()
    }

    fun release() {
        cancelTimeout()
        cancelSilentCheck()
        player.release()
    }

    private fun cancelSilentCheck() {
        silentCheckRunnable?.let { timeoutHandler.removeCallbacks(it) }
        silentCheckRunnable = null
    }

    /**
     * 无声检测（治本）：不能用 STATE_READY 瞬间的 currentTracks 判定——
     * HLS 多轨/软解初始化时轨道可能尚未就绪，会误判成无声从而错误换线。
     * 改为“首帧渲染后延迟 + 二次确认”：给轨道选择和解码器初始化留出时间，
     * 两次检查都没有“支持的音频轨”才上报。
     */
    private fun scheduleSilentCheck() {
        cancelSilentCheck()
        silentCheckRunnable = Runnable {
            if (silentReported || !videoFrameRendered) return@Runnable
            if (!hasDecodableAudio()) {
                // 第一次无音轨：再给一点时间让 HLS 备用轨/软解就绪，二次确认
                silentCheckRunnable = Runnable {
                    if (!silentReported && videoFrameRendered && !hasDecodableAudio()) {
                        silentReported = true
                        listener?.onSilentLine()
                    }
                }.also { timeoutHandler.postDelayed(it, SILENT_CONFIRM_MS) }
            }
        }.also { timeoutHandler.postDelayed(it, SILENT_CHECK_DELAY_MS) }
    }

    fun setVolume(muted: Boolean) {
        player.volume = if (muted) 0f else 1f
    }

    private fun armTimeout() {
        cancelTimeout()
        timeoutRunnable = Runnable {
            if (isPreparing) {
                isPreparing = false
                listener?.onTimeout()
            }
        }.also { timeoutHandler.postDelayed(it, PLAY_TIMEOUT_MS) }
    }

    private fun cancelTimeout() {
        timeoutRunnable?.let { timeoutHandler.removeCallbacks(it) }
        timeoutRunnable = null
    }

    init {
        if (BuildConfig.DEBUG) {
            // 调试：打印轨道/解码器/错误详情（adb logcat -s TvLive）
            player.addAnalyticsListener(EventLogger("TvLive"))
        }
        // 首帧真正渲染才启动无声检测：比 STATE_READY 更可信的“已起播”信号，
        // 避免轨道尚未就绪时误判无声。
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onEvents(
                player: androidx.media3.common.Player,
                events: androidx.media3.exoplayer.analytics.AnalyticsListener.Events,
            ) {
                if (!videoFrameRendered &&
                    events.contains(androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_RENDERED_FIRST_FRAME)
                ) {
                    videoFrameRendered = true
                    val elapsed = if (playStartMs > 0) System.currentTimeMillis() - playStartMs else -1
                    LiveMetrics.firstFrame(activeChannelName, elapsed)
                    timeoutHandler.post { scheduleSilentCheck() }
                }
            }
        })
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> {
                        isPreparing = false
                        cancelTimeout()
                        listener?.onPlaying()
                        // 不在这里判无声——轨道/软解可能还没就绪。
                        // 真正的无声检测由 onVideoFrameRendered 触发（延迟+二次确认）。
                    }
                    Player.STATE_BUFFERING -> {
                        // 首次起播期间由超时机制兜底；播放中卡顿则提示
                        listener?.onBuffering()
                    }
                    Player.STATE_IDLE -> listener?.onIdle()
                    Player.STATE_ENDED -> { /* 直播流一般不会 END */ }
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                isPreparing = false
                cancelTimeout()
                LiveMetrics.playError(activeChannelName, error.errorCodeName)
                listener?.onError(error.errorCodeName)
            }
        })
    }

    companion object {
        const val PLAY_TIMEOUT_MS = 8_000L
        const val SILENT_CHECK_DELAY_MS = 1_500L  // 出帧后延迟，等音频轨/软解就绪
        const val SILENT_CONFIRM_MS = 2_000L      // 二次确认间隔，防偶发空轨误判
    }
}


