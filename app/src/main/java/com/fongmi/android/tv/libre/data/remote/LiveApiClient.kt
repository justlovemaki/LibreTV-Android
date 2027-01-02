package com.fongmi.android.tv.libre.data.remote

import com.fongmi.android.tv.libre.data.model.LiveEpgResponse
import com.fongmi.android.tv.libre.data.model.LivePlaylistResponse
import com.fongmi.android.tv.libre.data.model.LiveProbeOutcome
import com.fongmi.android.tv.libre.data.model.ProbeRequestBody
import com.fongmi.android.tv.libre.data.model.ServerConnectionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * IPTV 电视直播、并发测活与 EPG 节目单独立客户端（从 LibreTvApiClient 拆出）。
 */
internal class LiveApiClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val jsonMediaType: MediaType,
    private val defaultUa: String,
    private val buildServerRequest: (ServerConnectionConfig, String, Boolean) -> Request.Builder,
    private val buildTextFetchCandidates: (String, ServerConnectionConfig) -> List<String>,
    private val fetchTextWithFallback: (String, ServerConnectionConfig, Map<String, String>) -> String,
) {
    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    suspend fun loadLivePlaylist(
        url: String,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
        force: Boolean = false,
        localFileReader: ((String) -> String?)? = null,
        cachedM3uReader: ((String) -> String?)? = null,
        cachedM3uWriter: ((String, String) -> Unit)? = null,
    ): Result<LivePlaylistResponse> = withContext(Dispatchers.IO) {
        runCatching {
            if (url.startsWith("localfile://")) {
                val localText = localFileReader?.invoke(url) ?: error("本地 M3U 文件不存在或已被移除")
                val parsed = M3uAndCmsParser.parseM3u(localText, null)
                if (parsed.channels.isEmpty()) error("本地 M3U 文件未解析到有效频道")
                return@runCatching parsed
            }
            // 非强制刷新时优先读取本地持久化 M3U 缓存，实现重启后秒开直播频道
            if (!force && cachedM3uReader != null) {
                val cachedText = runCatching { cachedM3uReader(url) }.getOrNull()
                if (!cachedText.isNullOrBlank()) {
                    val cachedParsed = runCatching { M3uAndCmsParser.parseM3u(cachedText, url) }.getOrNull()
                    if (cachedParsed != null && cachedParsed.channels.isNotEmpty()) {
                        return@runCatching cachedParsed
                    }
                }
            }
            val direct = runCatching {
                val text = fetchTextWithFallback(url, config, emptyMap())
                val parsed = M3uAndCmsParser.parseM3u(text, url)
                if (parsed.channels.isNotEmpty()) {
                    cachedM3uWriter?.invoke(url, text)
                }
                parsed
            }
            if (direct.isSuccess && direct.getOrNull()?.channels?.isNotEmpty() == true) {
                return@runCatching direct.getOrThrow()
            }

            if (serverVerified && config.baseUrl.isNotBlank()) {
                val forceQ = if (force) "&force=1" else ""
                val req = buildServerRequest(config, "/api/live/playlist?url=${enc(url)}$forceQ", false).get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("服务端解析失败 (HTTP ${res.code})")
                    return@runCatching json.decodeFromString<LivePlaylistResponse>(text)
                }
            }
            throw direct.exceptionOrNull() ?: IllegalStateException("加载 M3U 直播列表失败")
        }
    }

    fun probeLiveUrls(
        urls: List<String>,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Flow<LiveProbeOutcome> {
        if (serverVerified && config.useServerProbe && config.baseUrl.isNotBlank()) {
            return flow {
                for (batch in urls.distinct().chunked(50)) {
                    val body = json.encodeToString(ProbeRequestBody(batch)).toRequestBody(jsonMediaType)
                    val req = buildServerRequest(config, "/api/live/probe?stream=1", false).post(body).build()
                    okHttpClient.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) {
                            batch.forEach { u -> emit(LiveProbeOutcome(url = u, ok = false, error = "HTTP ${res.code}")) }
                            return@use
                        }
                        val source = res.body?.source() ?: return@use
                        while (!source.exhausted()) {
                            val line = source.readUtf8Line()?.trim() ?: break
                            if (line.isEmpty()) continue
                            runCatching { json.decodeFromString<LiveProbeOutcome>(line) }
                                .getOrNull()
                                ?.let { emit(it) }
                        }
                    }
                }
            }.flowOn(Dispatchers.IO)
        }

        return channelFlow {
            val probeClient = okHttpClient.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            for (batch in urls.distinct().chunked(8)) {
                batch.map { u ->
                    async(Dispatchers.IO) {
                        val start = System.currentTimeMillis()
                        val outcome = runCatching {
                            if (u.startsWith("rtsp://", true) || u.startsWith("rtmp://", true) || u.startsWith("rtmps://", true)) {
                                val uri = java.net.URI(u)
                                val host = uri.host ?: error("无效主机名")
                                val port = if (uri.port > 0) uri.port else when {
                                    u.startsWith("rtsp://", true) -> 554
                                    u.startsWith("rtmps://", true) -> 443
                                    else -> 1935
                                }
                                java.net.Socket().use { sock ->
                                    sock.connect(java.net.InetSocketAddress(host, port), 3500)
                                }
                                val ms = (System.currentTimeMillis() - start).toInt()
                                LiveProbeOutcome(url = u, ok = true, status = 200, ms = ms, level = "tcp")
                            } else {
                                val req = Request.Builder()
                                    .url(u)
                                    .header("User-Agent", defaultUa)
                                    .header("Range", "bytes=0-1")
                                    .get()
                                    .build()
                                probeClient.newCall(req).execute().use { res ->
                                    val ms = (System.currentTimeMillis() - start).toInt()
                                    LiveProbeOutcome(url = u, ok = res.isSuccessful, status = res.code, ms = ms, level = "head")
                                }
                            }
                        }.getOrElse { err ->
                            LiveProbeOutcome(url = u, ok = false, error = err.message)
                        }
                        send(outcome)
                    }
                }.awaitAll()
            }
        }
    }

    suspend fun getLiveEpg(
        epgUrl: String,
        channelKey: String,
        channelAliases: List<String>,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Result<LiveEpgResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val cached = XmltvLocalParser.getCached(epgUrl)
            if (cached != null) {
                return@runCatching XmltvLocalParser.queryChannel(cached, channelKey, channelAliases)
            }

            val direct = runCatching {
                val candidates = buildTextFetchCandidates(epgUrl, config)
                var lastErr: Throwable? = null
                for (target in candidates) {
                    try {
                        val req = Request.Builder().url(target).header("User-Agent", defaultUa).get().build()
                        okHttpClient.newCall(req).execute().use { res ->
                            if (!res.isSuccessful) error("HTTP ${res.code}")
                            val bytes = res.body?.bytes() ?: error("空响应")
                            val parsed = XmltvLocalParser.parseAndCache(epgUrl, bytes)
                            return@runCatching XmltvLocalParser.queryChannel(parsed, channelKey, channelAliases)
                        }
                    } catch (t: Throwable) {
                        lastErr = t
                    }
                }
                throw lastErr ?: IllegalStateException("EPG 下载失败")
            }
            if (direct.isSuccess) return@runCatching direct.getOrThrow()

            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(
                    config,
                    "/api/live/epg?url=${enc(epgUrl)}&channel=${enc(channelKey)}",
                    false,
                ).get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    return@runCatching json.decodeFromString<LiveEpgResponse>(text)
                }
            }
            throw direct.exceptionOrNull() ?: IllegalStateException("EPG 加载失败")
        }
    }
}
