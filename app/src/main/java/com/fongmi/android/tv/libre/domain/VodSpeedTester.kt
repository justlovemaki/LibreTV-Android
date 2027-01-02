package com.fongmi.android.tv.libre.domain

import com.fongmi.android.tv.libre.data.model.PlayRouteGroup
import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.ServerConnectionConfig
import com.fongmi.android.tv.libre.data.model.SourceConfig
import com.fongmi.android.tv.libre.data.model.VideoDetail
import com.fongmi.android.tv.libre.data.model.VodSourceSpeedOutcome
import com.fongmi.android.tv.libre.data.remote.LibreTvApiClient
import com.fongmi.android.tv.libre.data.remote.safeHeader
import com.fongmi.android.tv.libre.tvbox.TvBoxAuthPendingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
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
    // TVBox 爬虫测速串行互斥：确保一旦某条线路弹出扫码窗，能 100% 精准归因并跳过该线路，不会误伤并发测速中的其他源
    private val spiderProbeMutex = Mutex()

    @Synchronized
    fun clearCache() {
        speedCache.clear()
    }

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

        val spiderManager = apiClient.tvBoxSpiderManager
        // 未授权网盘爬虫或已明确触发过扫码窗的片源直接跳过测速，绝不在后台弹二维码
        if (source.isSpider && spiderManager != null && preloadedDetail == null && !spiderManager.canProbeSpiderSource(source)) {
            return VodSourceSpeedOutcome(
                variantKey = key,
                sourceName = variant.sourceName,
                ok = false,
                detail = preloadedDetail,
                error = "需扫码",
                authRequired = true,
            )
        }

        val detail = preloadedDetail ?: run {
            val detailResult = if (source.isSpider) {
                spiderProbeMutex.withLock {
                    apiClient.getVodDetail(
                        vodId = variant.vodId,
                        source = source,
                        config = config,
                        serverVerified = serverVerified,
                    )
                }
            } else {
                apiClient.getVodDetail(
                    vodId = variant.vodId,
                    source = source,
                    config = config,
                    serverVerified = serverVerified,
                )
            }
            detailResult.getOrElse { err ->
                val isAuth = err is TvBoxAuthPendingException
                val msg = if (isAuth) "需扫码" else (err.message ?: "详情不可达")
                return VodSourceSpeedOutcome(
                    variantKey = key,
                    sourceName = variant.sourceName,
                    ok = false,
                    error = msg,
                    authRequired = isAuth,
                )
            }
        }

        val routesToProbe: List<PlayRouteGroup> = detail.routes.ifEmpty {
            val fallbackEps = detail.normalizedEpisodes()
            if (fallbackEps.isEmpty()) emptyList() else listOf(PlayRouteGroup(flag = "默认", episodes = fallbackEps))
        }
        if (routesToProbe.isEmpty()) {
            return VodSourceSpeedOutcome(
                variantKey = key,
                sourceName = variant.sourceName,
                ok = false,
                detail = detail,
                error = "无有效分集",
            )
        }

        // 逐条探测该片源下的线路：
        // - 对 type=1 直链源探测全部线路选最快；
        // - 对 type=3 爬虫源优先探测可安全测速的线路（免登直采线路或已持久化授权的网盘家族，如夸克），
        //   直接跳过未授权网盘线路（如未登的百度/UC/阿里/115），彻底杜绝测速乱弹二维码；
        // - 一旦触发扫码弹窗立即终止该爬虫剩余线路探测。
        val indexedRoutes = routesToProbe.withIndex().toList()
        val orderedRoutes = if (source.isSpider && indexedRoutes.size > 1) {
            val anchorIdx = detail.selectedRouteIndex.coerceIn(0, indexedRoutes.lastIndex)
            val anchorStem = spiderManager?.routeStem(indexedRoutes[anchorIdx].value.flag).orEmpty()
            indexedRoutes.sortedWith(
                compareBy<IndexedValue<PlayRouteGroup>>(
                    { spiderManager?.canProbeSpiderRoute(source, it.value.flag) != true },
                    { it.index != anchorIdx },
                    { anchorStem.length < 2 || spiderManager?.routeStem(it.value.flag) != anchorStem },
                    { it.index },
                )
            )
        } else {
            indexedRoutes
        }

        var bestRouteIdx = -1
        var bestRouteStem = ""
        var bestOutcome: VodSourceSpeedOutcome? = null
        var lastFailure: VodSourceSpeedOutcome? = null
        var authSkippedCount = 0
        val skippedCloudFamilies = LinkedHashSet<String>()

        for ((routeIdx, route) in orderedRoutes) {
            if (route.episodes.isEmpty()) continue
            if (source.isSpider) {
                if (spiderManager?.isWindowFocusedNow() == false) {
                    // 屏幕当前正有扫码/授权弹窗，绝不再继续探测其他爬虫线路叠加弹窗
                    authSkippedCount++
                    break
                }
                if (spiderManager?.canProbeSpiderRoute(source, route.flag) == false) {
                    authSkippedCount++
                    com.fongmi.android.tv.libre.tvbox.TvBoxSpiderManager.detectCloudDriveFamily(route.flag)
                        ?.let { skippedCloudFamilies.add(it) }
                    continue
                }
                val curStem = spiderManager?.routeStem(route.flag).orEmpty()
                if (bestOutcome != null && bestRouteStem.length >= 2 && curStem != bestRouteStem) {
                    // 当前爬虫已有可用线路，跳过其他不同线路族减少多余请求
                    continue
                }
                android.util.Log.i(
                    "TVBox-Probe",
                    "probing source=${source.name} api=${source.spiderApi} flag=${route.flag} cloudSite=${com.fongmi.android.tv.libre.tvbox.TvBoxSpiderManager.looksLikeCloudDriveSite(source)} family=${com.fongmi.android.tv.libre.tvbox.TvBoxSpiderManager.detectCloudDriveFamily(route.flag)}",
                )
            }
            val targetEp = route.episodes[episodeIndex.coerceIn(0, route.episodes.lastIndex)]
            val resolved = if (source.isSpider) {
                val playResult = spiderProbeMutex.withLock {
                    if (spiderManager?.isWindowFocusedNow() == false) {
                        Result.failure(TvBoxAuthPendingException("已有授权弹窗"))
                    } else {
                        apiClient.resolveVodEpisodePlay(source, targetEp, allowTriggerAuth = false)
                    }
                }
                val err = playResult.exceptionOrNull()
                if (err != null) {
                    if (err is TvBoxAuthPendingException) {
                        authSkippedCount++
                        // 触发了扫码弹窗，立即停止探测该爬虫后续线路
                        break
                    } else {
                        lastFailure = VodSourceSpeedOutcome(
                            variantKey = key,
                            sourceName = variant.sourceName,
                            ok = false,
                            detail = detail,
                            error = err.message ?: "播放解析失败",
                        )
                    }
                    continue
                }
                playResult.getOrNull() ?: continue
            } else {
                com.fongmi.android.tv.libre.tvbox.ResolvedPlayMedia(url = targetEp.url, headers = emptyMap())
            }

            val candidates = apiClient.buildVodPlayCandidates(resolved.url, config, serverVerified)
            val testUrl = candidates.firstOrNull()?.first ?: resolved.url
            val routeOutcome = probeMediaUrl(
                variantKey = key,
                sourceName = variant.sourceName,
                mediaUrl = testUrl,
                detail = detail,
                extraHeaders = resolved.headers,
            )
            if (routeOutcome.ok) {
                if (bestOutcome == null || routeOutcome.rankScore() < bestOutcome.rankScore()) {
                    bestOutcome = routeOutcome
                    bestRouteIdx = routeIdx
                    bestRouteStem = spiderManager?.routeStem(route.flag).orEmpty()
                }
            } else {
                lastFailure = routeOutcome
            }
        }

        if (bestOutcome != null && bestRouteIdx in routesToProbe.indices) {
            val winRoute = routesToProbe[bestRouteIdx]
            val bestDetail = if (detail.routes.isNotEmpty() && bestRouteIdx in detail.routes.indices) {
                detail.copy(
                    selectedRouteIndex = bestRouteIdx,
                    episodes = winRoute.episodes.map { it.url },
                    episodeItems = winRoute.episodes,
                )
            } else {
                detail
            }
            return bestOutcome.copy(detail = bestDetail)
        }

        if (authSkippedCount > 0 && lastFailure == null) {
            val authMsg = if (skippedCloudFamilies.size == 1) {
                "需扫码(${com.fongmi.android.tv.libre.tvbox.TvBoxSpiderManager.cloudDriveDisplayName(skippedCloudFamilies.first())})"
            } else {
                "需扫码"
            }
            return VodSourceSpeedOutcome(
                variantKey = key,
                sourceName = variant.sourceName,
                ok = false,
                detail = detail,
                error = authMsg,
                authRequired = true,
            )
        }

        return lastFailure ?: VodSourceSpeedOutcome(
            variantKey = key,
            sourceName = variant.sourceName,
            ok = false,
            detail = detail,
            error = "所有线路均不可用",
        )
    }

    private fun probeMediaUrl(
        variantKey: String,
        sourceName: String,
        mediaUrl: String,
        detail: VideoDetail,
        extraHeaders: Map<String, String> = emptyMap(),
    ): VodSourceSpeedOutcome {
        val startNs = System.nanoTime()
        return runCatching {
            val req = buildMediaRequest(
                url = mediaUrl,
                withRange = !mediaUrl.contains(".m3u8", true),
                extraHeaders = extraHeaders,
            )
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
                if (contentType.contains("text/html", ignoreCase = true)) {
                    return@runCatching VodSourceSpeedOutcome(
                        variantKey = variantKey,
                        sourceName = sourceName,
                        ok = false,
                        latencyMs = latencyMs,
                        detail = detail,
                        error = "非直连视频流",
                    )
                }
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
                        measureSegmentThroughput(nextTarget, extraHeaders = extraHeaders)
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
    private fun measureSegmentThroughput(
        targetUrl: String,
        depth: Int = 0,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Int {
        return runCatching {
            val isSubM3u8 = targetUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
            val req = buildMediaRequest(targetUrl, withRange = !isSubM3u8, extraHeaders = extraHeaders)
            probeClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching -1
                val resolvedUrl = res.request.url.toString()
                if (isSubM3u8 && depth < 1) {
                    val subText = res.body?.string().orEmpty()
                    val segUrl = extractFirstPlaylistEntry(subText, resolvedUrl) ?: return@runCatching 0
                    return@runCatching measureSegmentThroughput(segUrl, depth + 1, extraHeaders)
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

    private fun buildMediaRequest(
        url: String,
        withRange: Boolean,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Request {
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
        extraHeaders.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                rb.safeHeader(k, v)
            }
        }
        return rb.get().build()
    }
}
