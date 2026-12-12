package com.qingying.tv.probe

import com.qingying.tv.data.model.Channel
import com.qingying.tv.data.model.ChannelLine
import com.qingying.tv.data.repo.SourceRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 线路实测：不只看 HTTP 200，而是真正取到可解码的媒体数据。
 *
 * 判定链路：
 *  1. 请求目标地址，2xx 才继续；
 *  2. 若是 HLS 播放列表（#EXTM3U）：取最高码率变体 → 取首个切片；
 *  3. 切片必须是有效的 MPEG-TS（188 字节包首 0x47）或 fMP4（ftyp/moof/mdat），
 *     且体积达到最低量级——能连上但切片 404 / 返回错误页的“假活”线路一律判死。
 *  4. 裸 TS / 组播转 HTTP 流：直接校验同步字节。
 */
object ChannelProbe {

    /** 实测结果：可播性 + 音频编码（aac/mp3 本机可解，mp2/ac3 无解码器会无声） */
    data class Probe(val alive: Boolean, val audio: String = "")

    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(7, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()

    private const val MIN_SEGMENT_BYTES = 4096

    suspend fun probeLines(lines: List<ChannelLine>, maxProbe: Int = 4): List<Int> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                lines.take(maxProbe).mapIndexed { idx, line ->
                    async {
                        if (isAlive(line.url)) idx else null
                    }
                }.awaitAll().filterNotNull()
            }
        }

    /** 对一批频道做批量实测（设置页手动触发用），返回 频道id -> 可用线路索引 */
    suspend fun probeChannels(channels: List<Channel>, concurrency: Int = 12): Map<String, List<Int>> =
        withContext(Dispatchers.IO) {
            val semaphore = java.util.concurrent.Semaphore(concurrency)
            val results = java.util.concurrent.ConcurrentHashMap<String, List<Int>>()
            coroutineScope {
                channels.forEach { ch ->
                    semaphore.acquire()
                    async {
                        try {
                            val ok = probeLines(ch.lines, maxProbe = 3)
                            if (ok.isNotEmpty()) results[ch.id] = ok
                        } finally {
                            semaphore.release()
                        }
                    }
                }
            }
            results.toMap()
        }

    /** 单条线路实测：可播放返回 true */
    fun isAlive(url: String): Boolean = probe(url).alive

    /** 单条线路实测：返回可播性与音频编码 */
    fun probe(url: String): Probe = runCatching { checkStream(url) }.getOrDefault(Probe(false))

    private data class Resp(val code: Int, val bytes: ByteArray)

    private fun get(url: String, range: String?, maxBytes: Int): Resp? = runCatching {
        val builder = Request.Builder().url(url).header("User-Agent", SourceRepository.DEFAULT_UA)
        if (range != null) builder.header("Range", range)
        client.newCall(builder.build()).execute().use { resp ->
            val stream = resp.body?.byteStream()
            val buf = ByteArray(maxBytes)
            var read = 0
            if (stream != null) {
                while (read < maxBytes) {
                    val n = stream.read(buf, read, maxBytes - read)
                    if (n <= 0) break
                    read += n
                }
            }
            Resp(resp.code, buf.copyOf(read))
        }
    }.getOrNull()

    private fun checkStream(url: String): Probe {
        val head = get(url, "bytes=0-32767", 32 * 1024) ?: return Probe(false)
        if (head.code !in 200..299 || head.bytes.size < 64) return Probe(false)
        val isPlaylist = String(
            head.bytes, 0, minOf(head.bytes.size, 16), Charsets.ISO_8859_1,
        ).trimStart().startsWith("#EXTM3U")
        return if (isPlaylist) {
            checkHls(url, String(head.bytes, Charsets.UTF_8))
        } else {
            if (!isMediaChunk(head.bytes, head.bytes.size)) return Probe(false)
            // 裸 TS 前 32 KB 未必含 PMT，补拉一次更大切片再判定音频编码
            var audio = audioCodec(head.bytes)
            if (audio.isEmpty()) {
                val more = get(url, "bytes=0-262143", 256 * 1024)
                if (more != null && more.code in 200..299) audio = audioCodec(more.bytes)
            }
            Probe(true, audio)
        }
    }

    /**
     * 解析 TS 首个 PMT，按 stream_type 判定音频编码：
     * 0x0F/0x11 = AAC，0x03/0x04 = MPEG-1/2 Layer I/II（本机无解码器），0x81/0x87 = AC-3/E-AC-3（本机无解码器）
     */
    private fun audioCodec(b: ByteArray): String {
        var i = 0
        while (i + 188 <= b.size) {
            if (b[i].toInt() and 0xFF != 0x47) {
                i++
                continue
            }
            val pusi = (b[i + 1].toInt() and 0x40) != 0
            val afc = (b[i + 3].toInt() shr 4) and 0x3
            var off = i + 4
            if (afc == 3) off = i + 5 + (b[i + 4].toInt() and 0xFF)
            if (pusi && off + 12 < i + 188) {
                val ptr = b[off].toInt() and 0xFF
                val sec = off + 1 + ptr
                if (sec + 12 < b.size && (b[sec].toInt() and 0xFF) == 0x02) {
                    val secLen = ((b[sec + 1].toInt() and 0x0F) shl 8) or (b[sec + 2].toInt() and 0xFF)
                    val infoLen = ((b[sec + 10].toInt() and 0x0F) shl 8) or (b[sec + 11].toInt() and 0xFF)
                    var p = sec + 12 + infoLen
                    val end = minOf(sec + 3 + secLen - 4, b.size - 1)
                    while (p + 5 <= end) {
                        val st = b[p].toInt() and 0xFF
                        val esLen = ((b[p + 3].toInt() and 0x0F) shl 8) or (b[p + 4].toInt() and 0xFF)
                        when (st) {
                            0x0F, 0x11 -> return "aac"
                            0x03, 0x04 -> return "mp2"
                            0x81, 0x87 -> return "ac3"
                            0x82, 0x8A -> return "dts"
                        }
                        p += 5 + esLen
                    }
                }
            }
            i += 188
        }
        return ""
    }

    private fun checkHls(baseUrl: String, playlist: String): Probe {
        val variants = ArrayList<String>()
        val segments = ArrayList<String>()
        var expectVariant = false
        playlist.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { ln ->
            when {
                ln.startsWith("#EXT-X-STREAM-INF") -> expectVariant = true
                ln.startsWith("#") -> Unit
                expectVariant -> {
                    variants.add(ln)
                    expectVariant = false
                }
                !ln.contains(".m3u8") -> segments.add(ln)
            }
        }

        // 主播放列表：从码率最高（末位）的变体开始试
        if (segments.isEmpty()) {
            val ordered = if (variants.isEmpty()) emptyList() else variants.reversed()
            for (v in ordered) {
                val variantUrl = resolve(baseUrl, v)
                val r = get(variantUrl, "bytes=0-65535", 64 * 1024) ?: continue
                if (r.code !in 200..299) continue
                val text = String(r.bytes, Charsets.UTF_8)
                if (!text.contains("#EXTINF")) continue
                val segs = text.lineSequence().map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .toList()
                for (s in segs.take(2)) {
                    val probe = verifySegment(resolve(variantUrl, s))
                    if (probe.alive) return probe
                }
            }
            return Probe(false)
        }

        for (s in segments.take(2)) {
            val probe = verifySegment(resolve(baseUrl, s))
            if (probe.alive) return probe
        }
        return Probe(false)
    }

    private fun verifySegment(segUrl: String): Probe {
        val r = get(segUrl, "bytes=0-65535", 64 * 1024) ?: return Probe(false)
        if (r.code !in 200..299 || r.bytes.size < MIN_SEGMENT_BYTES) return Probe(false)
        if (!isMediaChunk(r.bytes, r.bytes.size)) return Probe(false)
        return Probe(true, audioCodec(r.bytes))
    }

    /** TS 同步字节 / fMP4 盒子判定：能解出容器结构才算真能播 */
    private fun isMediaChunk(b: ByteArray, len: Int): Boolean {
        if (len < MIN_SEGMENT_BYTES) return false
        val headStr = String(b, 0, minOf(len, 64), Charsets.ISO_8859_1)
        if (listOf("ftyp", "styp", "moof", "mdat", "moov").any { headStr.contains(it) }) return true
        // 容忍少量非对齐前缀，按 188 字节包长校验连续同步字节
        val maxOffset = minOf(187, len - 188 * 3 - 1)
        for (off in 0..maxOffset) {
            if (b[off] == 0x47.toByte() &&
                b[off + 188] == 0x47.toByte() &&
                b[off + 376] == 0x47.toByte()
            ) return true
        }
        return false
    }

    private fun resolve(base: String, ref: String): String {
        if (ref.startsWith("http://") || ref.startsWith("https://")) return ref
        return runCatching {
            val u = java.net.URL(base)
            when {
                ref.startsWith("/") -> "${u.protocol}://${u.authority}$ref"
                else -> base.substringBeforeLast('/') + "/" + ref
            }
        }.getOrDefault(ref)
    }
}


