package com.libretv.android.domain

import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.ServerConnectionConfig
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.data.model.VideoDetail
import com.libretv.android.data.model.VodSourceSpeedOutcome
import com.libretv.android.data.remote.LibreTvApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * 点播多片源并发测速服务（Domain Service）：
 * - 对同一影片的全部聚合片源并发拉取分集清单，并对真实播放地址进行首包延迟 + 首分片 64KB 吞吐采样；
 * - 使用与播放器一致的 HTTP/1.1 + Referer 探测策略，能准确筛除「连接关闭 / 404 / 假链接」失效源；
 * - 测速同时缓存各源的 [VideoDetail]，用户点击「选最速」切换片源时零重复请求、瞬间起播。
 */
class VodSpeedTester(
    private val apiClient: LibreTvApiClient,
) {
    companion object {
        private const val PROBE_UA =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        private const val MAX_SAMPLE_BYTES = 256 * 1024 // 256KB 精准采样（限时 2.2s），真实反映视频拉流带宽
        private const val MAX_SAMPLE_TIME_MS = 2_200L
        private const val MAX_CONCURRENCY = 4
        private const val CACHE_TTL_MS = 5 * 60 * 1000L // 测速结果内存缓存 5 分钟
        private const val MAX_CACHE_ENTRIES = 160
    }

    private data class CachedSpeedEntry(
        val savedAtMs: Long,
        val outcome: VodSourceSpeedOutcome,
    )

    private val speedCache = LinkedHashMap<String, CachedSpeedEntry>()

    private fun cacheKey(variantKey: String, episodeIndex: Int): String = "${variantKey}#ep$episodeIndex"

    @Synchronized
    fun getCachedOutcome(variantKey: String, episodeIndex: Int): VodSourceSpeedOutcome? {
        val key = cacheKey(variantKey, episodeIndex)
        val entry = speedCache[key] ?: return null
        if (System.currentTimeMillis() - entry.savedAtMs > CACHE_TTL_MS) {
            speedCache.remove(key)
            return null
        }
        return entry.outcome
    }

    @Synchronized
    fun getCachedOutcomes(
        variants: List<SearchResultItem>,
        episodeIndex: Int,
    ): Map<String, VodSourceSpeedOutcome> {
        val now = System.currentTimeMillis()
        val result = LinkedHashMap<String, VodSourceSpeedOutcome>()
        variants.forEach { v ->
            val vKey = variantKey(v)
            val cKey = cacheKey(vKey, episodeIndex)
            val entry = speedCache[cKey]
            if (entry != null) {
                if (now - entry.savedAtMs <= CACHE_TTL_MS) {
                    result[vKey] = entry.outcome
                } else {
                    speedCache.remove(cKey)
                }
            }
        }
        return result
    }

    @Synchronized
    private fun putCachedOutcome(variantKey: String, episodeIndex: Int, outcome: VodSourceSpeedOutcome) {
        val cKey = cacheKey(variantKey, episodeIndex)
        speedCache.remove(cKey)
        speedCache[cKey] = CachedSpeedEntry(System.currentTimeMillis(), outcome)
        while (speedCache.size > MAX_CACHE_ENTRIES) {
            val oldest = speedCache.keys.firstOrNull() ?: break
            speedCache.remove(oldest)
        }
    }

    private val probeClient: OkHttpClient = apiClient.okHttpClient.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(4, 20, TimeUnit.SECONDS))
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun variantKey(item: SearchResultItem): String = "${item.sourceKey}_${item.vodId}"

    /** 流式并发测速：优先命中 5 分钟缓存，未命中或强制刷新时才并发探测真实流速率 */
    fun probeVariants(
        variants: List<SearchResultItem>,
        allVodSources: List<SourceConfig>,
        episodeIndex: Int,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
        preloadedDetails: Map<String, VideoDetail> = emptyMap(),
        forceRefresh: Boolean = false,
    ): Flow<VodSourceSpeedOutcome> = channelFlow {
        val semaphore = Semaphore(MAX_CONCURRENCY)
        coroutineScope {
            variants.map { variant ->
                async(Dispatchers.IO) {
                    val key = variantKey(variant)
                    if (!forceRefresh) {
                        getCachedOutcome(key, episodeIndex)?.let { cached ->
                            send(cached)
                            return@async
                        }
                    }
                    semaphore.withPermit {
                        val outcome = probeSingleVariant(
                            variant = variant,
                            allVodSources = allVodSources,
                            episodeIndex = episodeIndex,
                            config = config,
                            serverVerified = serverVerified,
                            preloadedDetail = preloadedDetails[key],
                        )
                        putCachedOutcome(key, episodeIndex, outcome)
                        send(outcome)
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun probeSingleVariant(
        variant: SearchResultItem,
        allVodSources: List<SourceConfig>,
        episodeIndex: Int,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
        preloadedDetail: VideoDetail?,
    ): VodSourceSpeedOutcome {
        val key = variantKey(variant)
        val source = allVodSources.find { it.key == variant.sourceKey }
            ?: SourceConfig(
                key = variant.sourceKey,
                name = variant.sourceName,
                url = variant.sourceUrl.orEmpty(),
            )
        if (source.url.isBlank()) {
            return VodSourceSpeedOutcome(
                variantKey = key,
                sourceName = variant.sourceName,
                ok = false,
                error = "缺少源地址",
            )
        }

        val detail = preloadedDetail ?: apiClient.getVodDetail(
            vodId = variant.vodId,
            source = source,
            config = config,
            serverVerified = serverVerified,
        ).getOrElse { err ->
            return VodSourceSpeedOutcome(
                variantKey = key,
                sourceName = variant.sourceName,
                ok = false,
                error = err.message ?: "详情不可达",
            )
        }

        val eps = detail.normalizedEpisodes()
        if (eps.isEmpty()) {
            return VodSourceSpeedOutcome(
                variantKey = key,
                sourceName = variant.sourceName,
                ok = false,
                detail = detail,
                error = "无有效分集",
            )
        }

        val targetEp = eps[episodeIndex.coerceIn(0, eps.lastIndex)]
        val candidates = apiClient.buildVodPlayCandidates(targetEp.url, config, serverVerified)
        val testUrl = candidates.firstOrNull()?.first ?: targetEp.url

        return probeMediaUrl(
            variantKey = key,
            sourceName = variant.sourceName,
            mediaUrl = testUrl,
            detail = detail,
        )
    }

    private fun probeMediaUrl(
        variantKey: String,
        sourceName: String,
        mediaUrl: String,
        detail: VideoDetail,
    ): VodSourceSpeedOutcome {
        val startNs = System.nanoTime()
        return runCatching {
            val req = buildMediaRequest(mediaUrl, withRange = !mediaUrl.contains(".m3u8", true))
            probeClient.newCall(req).execute().use { res ->
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)
                if (!res.isSuccessful) {
                    return@runCatching VodSourceSpeedOutcome(
                        variantKey = variantKey,
                        sourceName = sourceName,
                        ok = false,
                        latencyMs = latencyMs,
                        detail = detail,
                        error = "HTTP ${res.code}",
                    )
                }

                val finalUrl = res.request.url.toString()
                val contentType = res.header("Content-Type").orEmpty()
                val looksLikeM3u8 = finalUrl.contains(".m3u8", true) ||
                    contentType.contains("mpegurl", true)

                if (looksLikeM3u8) {
                    val m3u8Text = res.body?.string().orEmpty()
                    if (!m3u8Text.contains("#EXTM3U", ignoreCase = true)) {
                        return@runCatching VodSourceSpeedOutcome(
                            variantKey = variantKey,
                            sourceName = sourceName,
                            ok = false,
                            latencyMs = latencyMs,
                            detail = detail,
                            error = "非有效 m3u8 清单",
                        )
                    }
                    val nextTarget = extractFirstPlaylistEntry(m3u8Text, finalUrl)
                    val kbps = if (nextTarget != null) {
                        measureSegmentThroughput(nextTarget)
                    } else null
                    // 若清单里的首分片/子清单直接 404 或断连，则判定该源不可用
                    if (nextTarget != null && kbps == -1) {
                        return@runCatching VodSourceSpeedOutcome(
                            variantKey = variantKey,
                            sourceName = sourceName,
                            ok = false,
                            latencyMs = latencyMs,
                            detail = detail,
                            error = "分片不可达",
                        )
                    }
                    VodSourceSpeedOutcome(
                        variantKey = variantKey,
                        sourceName = sourceName,
                        ok = true,
                        latencyMs = latencyMs,
                        kbps = kbps?.takeIf { it > 0 },
                        detail = detail,
                    )
                } else {
                    // 纯响应体下载计时（不含 TCP/TLS 建连），反映真实流媒体持续吞吐
                    val kbps = sampleBodyKbps(res.body?.byteStream())
                    VodSourceSpeedOutcome(
                        variantKey = variantKey,
                        sourceName = sourceName,
                        ok = true,
                        latencyMs = latencyMs,
                        kbps = kbps?.takeIf { it > 0 },
                        detail = detail,
                    )
                }
            }
        }.getOrElse { err ->
            VodSourceSpeedOutcome(
                variantKey = variantKey,
                sourceName = sourceName,
                ok = false,
                detail = detail,
                error = err.message?.take(40) ?: "连接关闭",
            )
        }
    }

    /** 若首条目是二级子清单(.m3u8)，跟进一层后采样首分片 256KB 实测下载速率；失败返回 -1 */
    private fun measureSegmentThroughput(targetUrl: String, depth: Int = 0): Int {
        return runCatching {
            val isSubM3u8 = targetUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
            val req = buildMediaRequest(targetUrl, withRange = !isSubM3u8)
            probeClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching -1
                val resolvedUrl = res.request.url.toString()
                if (isSubM3u8 && depth < 1) {
                    val subText = res.body?.string().orEmpty()
                    val segUrl = extractFirstPlaylistEntry(subText, resolvedUrl) ?: return@runCatching 0
                    return@runCatching measureSegmentThroughput(segUrl, depth + 1)
                }
                sampleBodyKbps(res.body?.byteStream()) ?: 0
            }
        }.getOrDefault(-1)
    }

    private fun sampleBodyKbps(stream: java.io.InputStream?): Int? {
        if (stream == null) return null
        val buf = ByteArray(16384)
        var total = 0
        val startNs = System.nanoTime()
        while (total < MAX_SAMPLE_BYTES) {
            val read = stream.read(buf, 0, minOf(buf.size, MAX_SAMPLE_BYTES - total))
            if (read <= 0) break
            total += read
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            if (elapsedMs >= MAX_SAMPLE_TIME_MS && total >= 16384) break
        }
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        if (total <= 0) return null
        return ((total.toLong() * 1000L) / (1024L * elapsedMs)).toInt().coerceAtLeast(1)
    }

    private fun extractFirstPlaylistEntry(m3u8: String, baseUrl: String): String? {
        val rawLine = m3u8.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
            ?: return null
        if (rawLine.startsWith("http://", true) || rawLine.startsWith("https://", true)) return rawLine
        return runCatching { URI(baseUrl).resolve(rawLine).toString() }.getOrNull()
    }

    private fun buildMediaRequest(url: String, withRange: Boolean): Request {
        val rb = Request.Builder()
            .url(url)
            .header("User-Agent", PROBE_UA)
            .header("Accept", "*/*")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        if (withRange) {
            rb.header("Range", "bytes=0-${MAX_SAMPLE_BYTES - 1}")
        }
        runCatching {
            val uri = URI(url)
            val portPart = if (uri.port > 0 && uri.port != 80 && uri.port != 443) ":${uri.port}" else ""
            if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
                rb.header("Referer", "${uri.scheme}://${uri.host}$portPart/")
            }
        }
        return rb.get().build()
    }
}
