package com.libretv.android.download

import android.content.Context
import android.net.Uri
import android.util.Log
import com.libretv.android.data.local.SettingsStore
import com.libretv.android.data.model.DownloadStatus
import com.libretv.android.data.model.DownloadTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 离线缓存与下载管理引擎（支持 HLS `.m3u8` 多分片并发 + AES-128 密钥本地化 & MP4/MKV 断点续传）：
 * - HLS 剧集下载后自动重写为完全自包含的本地 `file://.../index.m3u8`，断网也能在 ExoPlayer 零延迟离线播放与拖动进度；
 * - 支持最多 2 任务并发、单任务 4 分片并发、暂停/断点续传、失败重试、单条/批量删除并清理磁盘空间；
 * - 全量任务队列持久化在 DataStore，重启 App 后已完成缓存与暂停任务不丢失。
 */
class VideoDownloadManager(
    private val context: Context,
    private val store: SettingsStore,
    baseOkHttpClient: OkHttpClient,
) {
    companion object {
        private const val TAG = "LibreTV-Download"
        private const val MAX_CONCURRENT_TASKS = 2
        private const val HLS_SEGMENT_CONCURRENCY = 4
        private const val MEDIA_UA =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }

    private val downloadClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(8, 30, TimeUnit.SECONDS))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor { chain ->
            val orig = chain.request()
            val rb = orig.newBuilder()
                .header("User-Agent", MEDIA_UA)
                .header("Accept", "*/*")
            if (orig.header("Referer") == null) {
                val u = orig.url
                val portPart = if ((u.scheme == "http" && u.port == 80) || (u.scheme == "https" && u.port == 443)) "" else ":${u.port}"
                rb.header("Referer", "${u.scheme}://${u.host}$portPart/")
            }
            chain.proceed(rb.build())
        }
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    @Volatile
    private var lastPersistAt: Long = 0L

    init {
        scope.launch {
            val saved = store.downloadTasksFlow.first()
            // 进程重启后，上次未完成的下载自动恢复为 PAUSED 状态（不偷跑流量，用户可随时续传）
            val normalized = saved.map { t ->
                if (t.status == DownloadStatus.DOWNLOADING || t.status == DownloadStatus.QUEUED) {
                    t.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L)
                } else if (t.status == DownloadStatus.COMPLETED && !localTargetExists(t.localPlayPath)) {
                    t.copy(status = DownloadStatus.FAILED, errorMessage = "本地缓存文件已丢失")
                } else t
            }
            _tasks.value = normalized
            if (normalized != saved) {
                store.saveDownloadTasks(normalized)
            }
        }
    }

    private fun downloadsRoot(): File = File(context.filesDir, "downloads").apply { if (!exists()) mkdirs() }
    private fun taskDir(id: String): File = File(downloadsRoot(), id).apply { if (!exists()) mkdirs() }

    private fun localTargetExists(uriStr: String): Boolean {
        if (uriStr.isBlank()) return false
        val path = uriStr.removePrefix("file://")
        return File(path).let { it.exists() && it.length() > 0L }
    }

    /** 加入单个或多个缓存任务（按 rawUrl 去重，若已失败/暂停则自动恢复排队） */
    fun enqueue(
        title: String,
        episodeName: String,
        rawUrl: String,
        cover: String = "",
        sourceName: String = "",
    ): String {
        val url = rawUrl.trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            return "仅支持缓存 http/https 在线视频流"
        }
        val existing = _tasks.value.find { it.rawUrl == url }
        if (existing != null) {
            return when (existing.status) {
                DownloadStatus.COMPLETED -> "「$episodeName」已完成离线缓存"
                DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> "「$episodeName」已在下载队列中"
                DownloadStatus.PAUSED, DownloadStatus.FAILED -> {
                    resume(existing.id)
                    "已继续缓存「$episodeName」"
                }
            }
        }

        val id = "dl_${System.currentTimeMillis()}_${(Math.random() * 10000).toInt()}"
        val task = DownloadTask(
            id = id,
            title = title,
            episodeName = episodeName,
            cover = cover,
            sourceName = sourceName,
            rawUrl = url,
            status = DownloadStatus.QUEUED,
            isHls = url.contains(".m3u8", ignoreCase = true),
            createdAt = System.currentTimeMillis(),
        )
        _tasks.update { listOf(task) + it }
        persistNow(force = true)
        scheduleNext()
        return "已加入离线缓存：$title · $episodeName"
    }

    fun pause(taskId: String) {
        activeJobs.remove(taskId)?.cancel()
        updateTask(taskId) {
            if (it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED) {
                it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L)
            } else it
        }
        persistNow(force = true)
        scheduleNext()
    }

    fun pauseAll() {
        java.util.Collections.list(activeJobs.keys()).forEach { id -> activeJobs.remove(id)?.cancel() }
        _tasks.update { list ->
            list.map {
                if (it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED) {
                    it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L)
                } else it
            }
        }
        persistNow(force = true)
    }

    fun resume(taskId: String) {
        updateTask(taskId) {
            if (it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED) {
                it.copy(status = DownloadStatus.QUEUED, errorMessage = null, speedBytesPerSec = 0L)
            } else it
        }
        persistNow(force = true)
        scheduleNext()
    }

    fun delete(taskId: String) {
        activeJobs.remove(taskId)?.cancel()
        _tasks.update { it.filterNot { t -> t.id == taskId } }
        scope.launch {
            runCatching { File(downloadsRoot(), taskId).deleteRecursively() }
            store.saveDownloadTasks(_tasks.value)
        }
        scheduleNext()
    }

    fun clearCompleted() {
        val completedIds = _tasks.value.filter { it.status == DownloadStatus.COMPLETED }.map { it.id }.toSet()
        if (completedIds.isEmpty()) return
        _tasks.update { it.filterNot { t -> completedIds.contains(t.id) } }
        scope.launch {
            completedIds.forEach { id -> runCatching { File(downloadsRoot(), id).deleteRecursively() } }
            store.saveDownloadTasks(_tasks.value)
        }
    }

    fun totalCachedBytes(): Long = _tasks.value.sumOf { it.downloadedBytes }

    private fun scheduleNext() {
        synchronized(activeJobs) {
            val runningCount = activeJobs.size
            if (runningCount >= MAX_CONCURRENT_TASKS) return
            val slots = MAX_CONCURRENT_TASKS - runningCount
            val queued = _tasks.value
                .filter { it.status == DownloadStatus.QUEUED && !activeJobs.containsKey(it.id) }
                .take(slots)
            queued.forEach { task ->
                val job = scope.launch {
                    runDownloadTask(task.id)
                }
                activeJobs[task.id] = job
            }
        }
    }

    private suspend fun runDownloadTask(taskId: String) {
        val task = _tasks.value.find { it.id == taskId } ?: return
        updateTask(taskId) { it.copy(status = DownloadStatus.DOWNLOADING, errorMessage = null) }
        persistNow(force = true)

        try {
            val isHls = task.rawUrl.contains(".m3u8", ignoreCase = true) || probeIsM3u8(task.rawUrl)
            if (isHls) {
                downloadHlsTask(task.copy(isHls = true))
            } else {
                downloadProgressiveTask(task.copy(isHls = false))
            }
        } catch (_: CancellationException) {
            // 用户主动暂停或删除，保持已更新的状态
        } catch (t: Throwable) {
            Log.w(TAG, "Download failed for ${task.title} ${task.episodeName}", t)
            updateTask(taskId) {
                it.copy(
                    status = DownloadStatus.FAILED,
                    speedBytesPerSec = 0L,
                    errorMessage = t.message?.take(80) ?: "下载失败",
                )
            }
            persistNow(force = true)
        } finally {
            activeJobs.remove(taskId)
            scheduleNext()
        }
    }

    private suspend fun probeIsM3u8(url: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(url).header("Range", "bytes=0-128").get().build()
            downloadClient.newCall(req).execute().use { res ->
                val ct = res.header("Content-Type").orEmpty().lowercase()
                if (ct.contains("mpegurl") || ct.contains("m3u8")) return@use true
                val head = res.body?.string()?.trimStart().orEmpty()
                head.startsWith("#EXTM3U")
            }
        }.getOrDefault(false)
    }

    private suspend fun downloadHlsTask(task: DownloadTask) = withContext(Dispatchers.IO) {
        val dir = taskDir(task.id)
        // 1. 拉取并解析 M3U8（若是主列表 Master Playlist 自动下钻选最高清晰度子列表）
        var currentUrl = task.rawUrl
        var manifestText = fetchText(currentUrl)
        if (manifestText.contains("#EXT-X-STREAM-INF")) {
            val bestVariant = pickBestHlsVariant(manifestText, currentUrl)
                ?: error("未找到可用的 HLS 清晰度流")
            currentUrl = bestVariant
            manifestText = fetchText(currentUrl)
        }

        val lines = manifestText.lines()
        val segmentEntries = mutableListOf<Pair<Int, String>>() // (lineIndex, resolvedUrl)
        var keyUrl: String? = null
        var mapUrl: String? = null
        var segCounter = 0

        lines.forEachIndexed { idx, rawLine ->
            val line = rawLine.trim()
            when {
                line.startsWith("#EXT-X-KEY:") && line.contains("URI=\"") -> {
                    val uri = extractAttrUri(line)
                    if (!uri.isNullOrBlank()) keyUrl = resolveUri(currentUrl, uri)
                }
                line.startsWith("#EXT-X-MAP:") && line.contains("URI=\"") -> {
                    val uri = extractAttrUri(line)
                    if (!uri.isNullOrBlank()) mapUrl = resolveUri(currentUrl, uri)
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    segmentEntries.add(idx to resolveUri(currentUrl, line))
                    segCounter++
                }
            }
        }

        if (segmentEntries.isEmpty()) error("M3U8 中未解析到有效视频分片")

        // 2. 如存在 AES-128 加密密钥或 fMP4 初始化头，优先下载到本地
        val localKeyFile = File(dir, "key.bin")
        if (!keyUrl.isNullOrBlank() && (!localKeyFile.exists() || localKeyFile.length() == 0L)) {
            downloadFileAtomic(keyUrl!!, localKeyFile)
        }
        val localMapFile = File(dir, "init.mp4")
        if (!mapUrl.isNullOrBlank() && (!localMapFile.exists() || localMapFile.length() == 0L)) {
            downloadFileAtomic(mapUrl!!, localMapFile)
        }

        val totalSegs = segmentEntries.size
        val doneSegs = AtomicInteger(0)
        val totalBytesAcc = AtomicLong(0L)
        val windowBytes = AtomicLong(0L)
        var windowStart = System.currentTimeMillis()
        val segFileNames = HashMap<Int, String>(totalSegs)

        // 先统计已断点缓存的分片
        segmentEntries.forEachIndexed { seqIdx, (lineIdx, _) ->
            val fname = String.format("seg_%05d.ts", seqIdx)
            segFileNames[lineIdx] = fname
            val f = File(dir, fname)
            if (f.exists() && f.length() > 0L) {
                doneSegs.incrementAndGet()
                totalBytesAcc.addAndGet(f.length())
            }
        }

        updateTask(task.id) {
            it.copy(
                isHls = true,
                totalSegments = totalSegs,
                completedSegments = doneSegs.get(),
                downloadedBytes = totalBytesAcc.get(),
                progress = doneSegs.get().toFloat() / totalSegs.toFloat(),
            )
        }

        // 3. 并发下载剩余分片（4 协程并行 + 单分片 2 次重试）
        val sem = Semaphore(HLS_SEGMENT_CONCURRENCY)
        coroutineScope {
            segmentEntries.mapIndexed { seqIdx, (lineIdx, segUrl) ->
                async(Dispatchers.IO) {
                    val fname = segFileNames[lineIdx]!!
                    val target = File(dir, fname)
                    if (target.exists() && target.length() > 0L) return@async
                    sem.withPermit {
                        val bytes = downloadFileWithRetry(segUrl, target, retries = 2)
                        val done = doneSegs.incrementAndGet()
                        val accBytes = totalBytesAcc.addAndGet(bytes)
                        val wBytes = windowBytes.addAndGet(bytes)
                        val now = System.currentTimeMillis()
                        val elapsed = (now - windowStart).coerceAtLeast(1L)
                        val speed = if (elapsed >= 600L) {
                            val s = (wBytes * 1000L) / elapsed
                            windowBytes.set(0L)
                            windowStart = now
                            s
                        } else {
                            _tasks.value.find { it.id == task.id }?.speedBytesPerSec ?: 0L
                        }
                        updateTask(task.id) {
                            it.copy(
                                completedSegments = done,
                                totalSegments = totalSegs,
                                downloadedBytes = accBytes,
                                progress = (done.toFloat() / totalSegs.toFloat()).coerceIn(0f, 1f),
                                speedBytesPerSec = speed,
                            )
                        }
                        persistNow(force = false)
                    }
                }
            }.awaitAll()
        }

        // 4. 生成 100% 本地自包含的 index.m3u8（离线断网即可直接播）
        val rewritten = buildString {
            lines.forEachIndexed { idx, rawLine ->
                val line = rawLine.trim()
                when {
                    line.startsWith("#EXT-X-KEY:") && line.contains("URI=\"") && localKeyFile.exists() -> {
                        appendLine(line.replace(Regex("URI=\"[^\"]+\""), "URI=\"key.bin\""))
                    }
                    line.startsWith("#EXT-X-MAP:") && line.contains("URI=\"") && localMapFile.exists() -> {
                        appendLine(line.replace(Regex("URI=\"[^\"]+\""), "URI=\"init.mp4\""))
                    }
                    segFileNames.containsKey(idx) -> {
                        appendLine(segFileNames[idx])
                    }
                    else -> appendLine(rawLine)
                }
            }
        }
        val localIndex = File(dir, "index.m3u8")
        localIndex.writeText(rewritten, Charsets.UTF_8)

        val finalSize = dir.listFiles()?.sumOf { it.length() } ?: totalBytesAcc.get()
        updateTask(task.id) {
            it.copy(
                status = DownloadStatus.COMPLETED,
                progress = 1f,
                completedSegments = totalSegs,
                totalSegments = totalSegs,
                downloadedBytes = finalSize,
                totalBytes = finalSize,
                speedBytesPerSec = 0L,
                localPlayPath = Uri.fromFile(localIndex).toString(),
                errorMessage = null,
            )
        }
        persistNow(force = true)
    }

    private suspend fun downloadProgressiveTask(task: DownloadTask) = withContext(Dispatchers.IO) {
        val dir = taskDir(task.id)
        val ext = task.rawUrl.substringBefore('?').substringAfterLast('.', "mp4")
            .lowercase().takeIf { it in setOf("mp4", "mkv", "ts", "flv", "webm", "mov") } ?: "mp4"
        val target = File(dir, "video.$ext")
        val existingBytes = if (target.exists()) target.length() else 0L

        val rb = Request.Builder().url(task.rawUrl).get()
        if (existingBytes > 0L) {
            rb.header("Range", "bytes=$existingBytes-")
        }

        downloadClient.newCall(rb.build()).execute().use { res ->
            if (!res.isSuccessful && res.code != 206) error("HTTP ${res.code}")
            val isResume = res.code == 206 && existingBytes > 0L
            val contentLen = res.body?.contentLength()?.takeIf { it > 0L } ?: 0L
            val totalLen = if (isResume && contentLen > 0L) existingBytes + contentLen else contentLen
            val input = res.body?.byteStream() ?: error("空响应流")

            var downloaded = if (isResume) existingBytes else 0L
            var windowBytes = 0L
            var windowStart = System.currentTimeMillis()
            val buf = ByteArray(16 * 1024)

            FileOutputStream(target, isResume).use { out ->
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    downloaded += n
                    windowBytes += n
                    val now = System.currentTimeMillis()
                    val elapsed = now - windowStart
                    if (elapsed >= 500L) {
                        val speed = (windowBytes * 1000L) / elapsed.coerceAtLeast(1L)
                        windowBytes = 0L
                        windowStart = now
                        val prog = if (totalLen > 0L) (downloaded.toFloat() / totalLen.toFloat()).coerceIn(0f, 1f) else 0f
                        updateTask(task.id) {
                            it.copy(
                                downloadedBytes = downloaded,
                                totalBytes = totalLen,
                                progress = prog,
                                speedBytesPerSec = speed,
                            )
                        }
                        persistNow(force = false)
                    }
                }
                out.flush()
            }

            updateTask(task.id) {
                it.copy(
                    status = DownloadStatus.COMPLETED,
                    progress = 1f,
                    downloadedBytes = downloaded,
                    totalBytes = downloaded,
                    speedBytesPerSec = 0L,
                    localPlayPath = Uri.fromFile(target).toString(),
                    errorMessage = null,
                )
            }
            persistNow(force = true)
        }
    }

    private fun fetchText(url: String): String {
        val req = Request.Builder().url(url).get().build()
        downloadClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) error("HTTP ${res.code}")
            return res.body?.string()?.takeIf { it.isNotBlank() } ?: error("响应内容为空")
        }
    }

    private fun downloadFileWithRetry(url: String, target: File, retries: Int): Long {
        var lastErr: Throwable? = null
        repeat(retries + 1) {
            try {
                return downloadFileAtomic(url, target)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                lastErr = t
            }
        }
        throw lastErr ?: IllegalStateException("分片下载失败")
    }

    private fun downloadFileAtomic(url: String, target: File): Long {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        val req = Request.Builder().url(url).get().build()
        downloadClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) error("HTTP ${res.code}")
            val body = res.body ?: error("空分片")
            var total = 0L
            val buf = ByteArray(16 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(tmp).use { out ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                    out.flush()
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            return total
        }
    }

    private fun pickBestHlsVariant(masterText: String, baseUrl: String): String? {
        val lines = masterText.lines()
        var bestBw = -1L
        var bestUrl: String? = null
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val bw = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val nextUri = lines.drop(i + 1).firstOrNull { it.trim().isNotEmpty() && !it.trim().startsWith("#") }?.trim()
                if (!nextUri.isNullOrBlank() && bw >= bestBw) {
                    bestBw = bw
                    bestUrl = resolveUri(baseUrl, nextUri)
                }
            }
        }
        return bestUrl
    }

    private fun extractAttrUri(line: String): String? =
        Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)

    private fun resolveUri(baseUrl: String, relative: String): String {
        if (relative.contains("://")) return relative
        return runCatching { URI(baseUrl).resolve(relative).toString() }.getOrDefault(relative)
    }

    private fun updateTask(taskId: String, transform: (DownloadTask) -> DownloadTask) {
        _tasks.update { list -> list.map { if (it.id == taskId) transform(it) else it } }
    }

    private fun persistNow(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPersistAt < 2_500L) return
        lastPersistAt = now
        val snapshot = _tasks.value
        scope.launch { store.saveDownloadTasks(snapshot) }
    }
}
