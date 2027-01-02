package com.fongmi.android.tv.libre.player

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.util.LinkedHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 多线程 HLS 分片预缓冲引擎：
 * - 拦截点播 .m3u8 播放列表，自动提取按序排列的分片 URL；
 * - 当 ExoPlayer 读取第 i 个分片时，在后台以可控并发（老盒子 2 线程 / 常规设备 3 线程）提前并行拉取后续分片；
 * - 使用严格内存上限的 LRU 字节缓存（老盒子 12MB / 常规 24MB），命中后内存零延迟回吐给 ExoPlayer；
 * - 切集 / 停止 / 大幅拖动时立即取消旧预取任务并释放内存，单分片超 8MB 或非完整 GET 请求自动直通透传。
 */
class MediaSegmentPrefetcher(
    private val httpClient: OkHttpClient,
    private val maxCacheBytes: Int,
    private val maxConcurrency: Int,
    private val lookaheadCount: Int,
) {
    companion object {
        private const val TAG = "LibreTV-Prefetch"
        private const val MAX_SINGLE_SEGMENT_BYTES = 8 * 1024 * 1024 // 8MB 上限，避免误缓存整部 MP4
        private const val MAX_PLAYLIST_BYTES = 2 * 1024 * 1024       // 2MB M3U8 上限
        private const val INFLIGHT_JOIN_TIMEOUT_MS = 12_000L
    }

    @Volatile
    var enabled: Boolean = true

    @Volatile
    var liveMode: Boolean = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(maxConcurrency.coerceIn(1, 4))

    /** API 21+ 兼容的轻量同步等待槽，避免在 ExoPlayer IO 线程里使用 runBlocking */
    private class InFlightSlot {
        private val latch = CountDownLatch(1)
        @Volatile
        private var result: ByteArray? = null

        fun complete(data: ByteArray?) {
            if (latch.count > 0L) {
                result = data
                latch.countDown()
            }
        }

        fun await(timeoutMs: Long): ByteArray? {
            return if (runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
                result
            } else null
        }
    }

    private val lock = Any()
    private val cache = LinkedHashMap<String, ByteArray>(16, 0.75f, true)
    private var currentCacheBytes: Int = 0
    private val inFlight = HashMap<String, InFlightSlot>()
    private val inFlightJobs = HashMap<String, Job>()

    private var playlistSegments: List<String> = emptyList()
    private var segmentIndexMap: Map<String, Int> = emptyMap()

    fun reset() {
        val jobsToCancel: List<Job>
        val slotsToFinish: List<InFlightSlot>
        synchronized(lock) {
            jobsToCancel = inFlightJobs.values.toList()
            inFlightJobs.clear()
            slotsToFinish = inFlight.values.toList()
            inFlight.clear()
            cache.clear()
            currentCacheBytes = 0
            playlistSegments = emptyList()
            segmentIndexMap = emptyMap()
        }
        jobsToCancel.forEach { it.cancel() }
        slotsToFinish.forEach { it.complete(null) }
    }

    /** 解析点播媒体播放列表（含 #EXTINF 且非主清单），并立即预取首段后续分片 */
    fun onPlaylistLoaded(resolvedPlaylistUrl: String, rawBytes: ByteArray) {
        if (!enabled || liveMode || rawBytes.isEmpty() || rawBytes.size > MAX_PLAYLIST_BYTES) return
        val text = runCatching { rawBytes.toString(Charsets.UTF_8) }.getOrNull() ?: return
        if (!text.contains("#EXTINF", ignoreCase = true) || text.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
            return
        }
        val baseUri = runCatching { URI(resolvedPlaylistUrl) }.getOrNull() ?: return
        val segments = ArrayList<String>(128)
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val abs = resolveUrl(baseUri, line) ?: return@forEach
            segments.add(abs)
        }
        if (segments.size < 2) return

        val idxMap = HashMap<String, Int>(segments.size * 2)
        segments.forEachIndexed { idx, u -> if (!idxMap.containsKey(u)) idxMap[u] = idx }
        synchronized(lock) {
            playlistSegments = segments
            segmentIndexMap = idxMap
        }
        // 刚加载完播放列表时，后台抢先预取第 2~lookaheadCount 个分片（第 0 个交给 ExoPlayer 自己立刻起播）
        schedulePrefetchFrom(startIndex = 1)
    }

    /** 尝试消费预取缓存（若正在后台下载则短等待合并结果），同时触发后续多路并发预取 */
    fun consumeOrJoin(url: String): ByteArray? {
        if (!enabled || liveMode) return null

        val idx: Int?
        var cached: ByteArray? = null
        var pending: InFlightSlot? = null

        synchronized(lock) {
            idx = segmentIndexMap[url]
            cached = cache.remove(url)
            if (cached != null) {
                currentCacheBytes = (currentCacheBytes - cached!!.size).coerceAtLeast(0)
            } else {
                pending = inFlight[url]
            }
        }

        // 只要命中已知分片序号，立刻推动后台多线程预取接下来的 lookaheadCount 个分片
        if (idx != null) {
            schedulePrefetchFrom(idx + 1)
        }

        if (cached != null) return cached

        val slot = pending ?: return null
        val joined = slot.await(INFLIGHT_JOIN_TIMEOUT_MS)

        if (joined != null) {
            synchronized(lock) {
                val removed = cache.remove(url)
                if (removed != null) {
                    currentCacheBytes = (currentCacheBytes - removed.size).coerceAtLeast(0)
                }
            }
        }
        return joined
    }

    private fun schedulePrefetchFrom(startIndex: Int) {
        if (!enabled || liveMode) return
        val targets: List<String>
        val staleJobs = ArrayList<Job>()
        val staleSlots = ArrayList<InFlightSlot>()

        synchronized(lock) {
            val segs = playlistSegments
            if (segs.isEmpty() || startIndex !in segs.indices) return
            val endExclusive = (startIndex + lookaheadCount).coerceAtMost(segs.size)
            val windowSet = HashSet<String>(lookaheadCount + 2)
            for (i in (startIndex - 1).coerceAtLeast(0) until endExclusive) {
                windowSet.add(segs[i])
            }
            // 用户大幅拖动时，取消已远离当前播放窗口的过期预取任务
            val iter = inFlightJobs.entries.iterator()
            while (iter.hasNext()) {
                val (u, job) = iter.next()
                if (!windowSet.contains(u)) {
                    staleJobs.add(job)
                    iter.remove()
                    inFlight.remove(u)?.let { staleSlots.add(it) }
                }
            }

            targets = buildList {
                for (i in startIndex until endExclusive) {
                    val u = segs[i]
                    if (!cache.containsKey(u) && !inFlight.containsKey(u)) {
                        add(u)
                    }
                }
            }
            targets.forEach { u ->
                val slot = InFlightSlot()
                inFlight[u] = slot
                val job = scope.launch {
                    val bytes = fetchSegment(u)
                    synchronized(lock) {
                        inFlight.remove(u)
                        inFlightJobs.remove(u)
                        if (bytes != null && bytes.isNotEmpty() && bytes.size <= MAX_SINGLE_SEGMENT_BYTES) {
                            putCacheLocked(u, bytes)
                        }
                    }
                    slot.complete(bytes)
                }
                inFlightJobs[u] = job
            }
        }

        staleJobs.forEach { it.cancel() }
        staleSlots.forEach { it.complete(null) }
    }

    private suspend fun fetchSegment(url: String): ByteArray? = semaphore.withPermit {
        if (!enabled || liveMode) return@withPermit null
        runCatching {
            val req = Request.Builder().url(url).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body ?: return@use null
                val contentLen = body.contentLength()
                if (contentLen > MAX_SINGLE_SEGMENT_BYTES) return@use null
                val out = ByteArrayOutputStream(if (contentLen in 1..MAX_SINGLE_SEGMENT_BYTES) contentLen.toInt() else 256 * 1024)
                val buf = ByteArray(16 * 1024)
                var total = 0
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_SINGLE_SEGMENT_BYTES) return@use null
                        out.write(buf, 0, read)
                    }
                }
                out.toByteArray()
            }
        }.onFailure { err ->
            Log.d(TAG, "Prefetch skip $url: ${err.message}")
        }.getOrNull()
    }

    private fun putCacheLocked(url: String, data: ByteArray) {
        if (data.size > maxCacheBytes) return
        cache.remove(url)?.let { currentCacheBytes = (currentCacheBytes - it.size).coerceAtLeast(0) }
        val iter = cache.entries.iterator()
        while (currentCacheBytes + data.size > maxCacheBytes && iter.hasNext()) {
            val oldest = iter.next()
            currentCacheBytes = (currentCacheBytes - oldest.value.size).coerceAtLeast(0)
            iter.remove()
        }
        cache[url] = data
        currentCacheBytes += data.size
    }

    private fun resolveUrl(base: URI, ref: String): String? = runCatching {
        if (ref.startsWith("http://", true) || ref.startsWith("https://", true)) ref
        else base.resolve(ref).toString()
    }.getOrNull()
}

/**
 * 装饰器数据源：包裹标准 HttpDataSource，透明接入 [MediaSegmentPrefetcher]：
 * - 完整分片 GET 命中预取缓存时直接从内存回吐（零网络等待）；
 * - 加载 .m3u8 播放列表时旁路采集分片清单，触发多线程预缓冲；
 * - 其他请求（Range 拖动 / 直播 / 超大分片）100% 透传底层数据源，零兼容风险。
 */
@OptIn(UnstableApi::class)
class PrefetchingDataSourceFactory(
    private val upstreamFactory: DataSource.Factory,
    private val prefetcher: MediaSegmentPrefetcher,
) : DataSource.Factory {
    override fun createDataSource(): DataSource =
        PrefetchingDataSource(upstreamFactory.createDataSource(), prefetcher)
}

@OptIn(UnstableApi::class)
private class PrefetchingDataSource(
    private val upstream: DataSource,
    private val prefetcher: MediaSegmentPrefetcher,
) : DataSource {
    private var activeUri: Uri? = null
    private var cachedBytes: ByteArray? = null
    private var cachedOffset: Int = 0

    private var capturePlaylistUrl: String? = null
    private var playlistCapture: ByteArrayOutputStream? = null

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        cachedBytes = null
        cachedOffset = 0
        capturePlaylistUrl = null
        playlistCapture = null

        val url = dataSpec.uri.toString()
        val isHttp = url.startsWith("http://", true) || url.startsWith("https://", true)
        val isFullGet = dataSpec.position == 0L && dataSpec.length == C.LENGTH_UNSET.toLong()

        if (isHttp && isFullGet && prefetcher.enabled && !prefetcher.liveMode) {
            val hit = prefetcher.consumeOrJoin(url)
            if (hit != null) {
                activeUri = dataSpec.uri
                cachedBytes = hit
                cachedOffset = 0
                return hit.size.toLong()
            }
        }

        val len = upstream.open(dataSpec)
        val resolved = upstream.uri ?: dataSpec.uri
        activeUri = resolved
        val resolvedStr = resolved.toString()
        val pathLower = resolvedStr.substringBefore('?').substringBefore('#').lowercase()
        val looksLikePlaylist = isHttp && isFullGet && prefetcher.enabled && !prefetcher.liveMode &&
            (pathLower.endsWith(".m3u8") || pathLower.endsWith(".m3u") || resolvedStr.contains("m3u8", ignoreCase = true))
        if (looksLikePlaylist) {
            capturePlaylistUrl = resolvedStr
            playlistCapture = ByteArrayOutputStream(16 * 1024)
        }
        return len
    }

    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val mem = cachedBytes
        if (mem != null) {
            if (cachedOffset >= mem.size) return C.RESULT_END_OF_INPUT
            val toCopy = minOf(length, mem.size - cachedOffset)
            System.arraycopy(mem, cachedOffset, buffer, offset, toCopy)
            cachedOffset += toCopy
            return toCopy
        }

        val read = upstream.read(buffer, offset, length)
        val cap = playlistCapture
        if (read > 0 && cap != null) {
            if (cap.size() + read <= 2 * 1024 * 1024) {
                cap.write(buffer, offset, read)
            } else {
                playlistCapture = null
                capturePlaylistUrl = null
            }
        } else if (read == C.RESULT_END_OF_INPUT && cap != null) {
            val plUrl = capturePlaylistUrl
            playlistCapture = null
            capturePlaylistUrl = null
            if (plUrl != null) {
                prefetcher.onPlaylistLoaded(plUrl, cap.toByteArray())
            }
        }
        return read
    }

    override fun getUri(): Uri? = activeUri ?: upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        if (cachedBytes != null) emptyMap() else upstream.responseHeaders

    @Throws(IOException::class)
    override fun close() {
        val cap = playlistCapture
        val plUrl = capturePlaylistUrl
        playlistCapture = null
        capturePlaylistUrl = null
        if (cap != null && plUrl != null && cap.size() > 0) {
            prefetcher.onPlaylistLoaded(plUrl, cap.toByteArray())
        }
        if (cachedBytes != null) {
            cachedBytes = null
            cachedOffset = 0
            activeUri = null
        } else {
            activeUri = null
            upstream.close()
        }
    }
}
