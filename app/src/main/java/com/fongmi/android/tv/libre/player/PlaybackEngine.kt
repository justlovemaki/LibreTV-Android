package com.fongmi.android.tv.libre.player

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.rtmp.RtmpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.ui.AspectRatioFrameLayout
import com.fongmi.android.tv.libre.data.remote.HttpHeaderSanitizer
import com.fongmi.android.tv.libre.data.remote.safeHeader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.util.concurrent.TimeUnit

/** 低频结构状态：稳态播放期间零发射，避免触发整页 Compose 每秒重组导致老旧盒子掉帧 */
data class PlaybackEngineState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0L,
    val errorMessage: String? = null,
    val speedIndex: Int = 1, // 1.0x
    val resizeModeIndex: Int = 0, // FIT
    val reconnectAttempt: Int = 0,
    val videoQualityLabel: String = "",
)

/** 独立进度流：仅在进度条可见时由叶子组件订阅，彻底隔离高频重组 */
data class PlaybackProgress(
    val currentPosMs: Long = 0L,
    val bufferedPosMs: Long = 0L,
    val durationMs: Long = 0L,
)

/**
 * 全格式共享播放器引擎（Facade + Strategy + Observer 模式）：
 * - 启用 Jellyfin Media3 FFmpeg 音频软解扩展（`EXTENSION_RENDERER_MODE_ON` + `enableDecoderFallback`），
 *   硬解优先，遇 AC3 / E-AC3 / DTS / TrueHD / MP2 / FLAC 等系统缺失解码器时无缝软解，告别“有画无声”；
 * - 协议路由支持 HLS / DASH / SmoothStreaming / MP4 / MKV / FLV / TS / RTSP（含 TCP 回退）/ RTMP；
 * - 遇到无 `.m3u8` 后缀的动态流报容器解析错误时，自动切 `HlsMediaSource`（chunkless）兜底重试；
 * - 独立 HTTP/1.1 媒体 OkHttpClient 规避国内 CDN HTTP/2 连接重置，并在全屏/横竖屏切换时零重建复用。
 */
@OptIn(UnstableApi::class)
class PlaybackEngine(
    context: Context,
    baseOkHttpClient: OkHttpClient,
    private val scope: CoroutineScope,
    private val onAutoFallback: () -> Boolean,
    private val onAutoSwitchVodSource: () -> Boolean,
    private val onVodPlaybackReady: () -> Unit = {},
    private val onVodEnded: () -> Unit,
    private val onVodOutroSkip: () -> Boolean = { false },
    private val onVodProgressPersist: (positionMs: Long, durationMs: Long) -> Unit,
) {
    companion object {
        private const val TAG = "LibreTV-Player"
        private const val MEDIA_UA =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        val PLAYBACK_SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val RESIZE_MODES = listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to "适应",
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "填充",
            AspectRatioFrameLayout.RESIZE_MODE_FILL to "拉伸",
        )
        private const val MAX_LIVE_RECONNECTS = 3
        private const val MAX_VOD_IO_RETRIES = 1
        private const val STALL_TIMEOUT_MS = 18_000L
        private const val PROGRESS_PERSIST_INTERVAL_MS = 15_000L
    }

    /** 识别老旧/低内存电视盒子（<=2.5GB 内存或 Android 9 以下），启用轻量缓冲与防 GC 卡顿策略 */
    private val isLowEndDevice: Boolean = run {
        val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        val totalMem = if (am != null) {
            am.getMemoryInfo(memInfo)
            memInfo.totalMem
        } else 0L
        (am?.isLowRamDevice == true) ||
            (totalMem in 1L..2_600_000_000L) ||
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
    }

    @Volatile
    private var activeHeaders: Map<String, String> = emptyMap()

    /** 媒体专用 OkHttpClient：强制 HTTP/1.1 + 提高单域名并发上限支持多线程预缓冲 + 自动补齐/透传自定义请求头 */
    private val mediaHttpClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .dispatcher(Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 8
        })
        .connectionPool(ConnectionPool(8, 45, TimeUnit.SECONDS))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor { chain ->
            val orig = chain.request()
            val custom = activeHeaders
            val hasCustomUa = custom.keys.any { it.equals("User-Agent", ignoreCase = true) }
            val hasCustomReferer = custom.keys.any { it.equals("Referer", ignoreCase = true) }
            val rb = orig.newBuilder()
                .header("Accept", "*/*")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            if (!hasCustomUa) {
                rb.header("User-Agent", MEDIA_UA)
            }
            custom.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) {
                    rb.safeHeader(k, v)
                }
            }
            if (!hasCustomReferer && orig.header("Referer") == null) {
                val u = orig.url
                val portPart = if ((u.scheme == "http" && u.port == 80) || (u.scheme == "https" && u.port == 443)) "" else ":${u.port}"
                rb.safeHeader("Referer", "${u.scheme}://${u.host}$portPart/")
            }
            chain.proceed(rb.build())
        }
        .build()

    /** 多线程 HLS 分片预缓冲器（老盒子 2 线程/12MB，常规设备 3 线程/24MB） */
    private val segmentPrefetcher: MediaSegmentPrefetcher = MediaSegmentPrefetcher(
        httpClient = mediaHttpClient,
        maxCacheBytes = if (isLowEndDevice) 12 * 1024 * 1024 else 24 * 1024 * 1024,
        maxConcurrency = if (isLowEndDevice) 2 else 3,
        lookaheadCount = if (isLowEndDevice) 3 else 4,
    )

    private val httpDataSourceFactory: OkHttpDataSource.Factory =
        OkHttpDataSource.Factory(mediaHttpClient).setUserAgent(MEDIA_UA)

    private val prefetchingHttpFactory: PrefetchingDataSourceFactory =
        PrefetchingDataSourceFactory(httpDataSourceFactory, segmentPrefetcher)

    /** 统一数据源（包裹多线程预取 HttpDataSource + FileDataSource）：同时支持 http(s) 在线流与 file:// 本地离线缓存 */
    private val unifiedDataSourceFactory: DefaultDataSource.Factory =
        DefaultDataSource.Factory(context.applicationContext, prefetchingHttpFactory)

    /** 兼容型 HttpURLConnection 数据源：专治 OkHttp 遇非标 IPTV / udpxy / HTTP-TS / ICY 流抛 java.io.IOException */
    private val compatHttpDataSourceFactory: DefaultHttpDataSource.Factory =
        DefaultHttpDataSource.Factory()
            .setUserAgent(MEDIA_UA)
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(25_000)
            .setAllowCrossProtocolRedirects(true)

    private val loadErrorPolicy = DefaultLoadErrorHandlingPolicy(3)

    private val defaultMediaSourceFactory: DefaultMediaSourceFactory =
        DefaultMediaSourceFactory(unifiedDataSourceFactory).setLoadErrorHandlingPolicy(loadErrorPolicy)

    private val compatMediaSourceFactory: DefaultMediaSourceFactory =
        DefaultMediaSourceFactory(compatHttpDataSourceFactory).setLoadErrorHandlingPolicy(loadErrorPolicy)

    private val hlsMediaSourceFactory: HlsMediaSource.Factory =
        HlsMediaSource.Factory(unifiedDataSourceFactory)
            .setAllowChunklessPreparation(true)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)

    private val compatHlsMediaSourceFactory: HlsMediaSource.Factory =
        HlsMediaSource.Factory(compatHttpDataSourceFactory)
            .setAllowChunklessPreparation(true)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)

    private val rtmpMediaSourceFactory: ProgressiveMediaSource.Factory =
        ProgressiveMediaSource.Factory(RtmpDataSource.Factory())

    private val rtspUdpMediaSourceFactory: RtspMediaSource.Factory =
        RtspMediaSource.Factory().setForceUseRtpTcp(false)

    private val rtspTcpMediaSourceFactory: RtspMediaSource.Factory =
        RtspMediaSource.Factory().setForceUseRtpTcp(true)

    val exoPlayer: ExoPlayer = run {
        val appCtx = context.applicationContext
        val renderersFactory = DefaultRenderersFactory(appCtx)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
            .setAllowedVideoJoiningTimeMs(5_000L)

        // 限制内存缓冲上限，防止老旧 1-2GB 盒子被默认 50 秒大缓冲触发频繁 ART GC 卡顿
        val loadControl = DefaultLoadControl.Builder()
            .setAllocator(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE))
            .setBufferDurationsMs(
                if (isLowEndDevice) 6_000 else 10_000,
                if (isLowEndDevice) 15_000 else 30_000,
                1_500,
                3_000,
            )
            .setTargetBufferBytes(if (isLowEndDevice) 16 * 1024 * 1024 else 36 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .setBackBuffer(if (isLowEndDevice) 0 else 5_000, false)
            .build()

        val trackSelector = DefaultTrackSelector(appCtx).apply {
            val paramsBuilder = buildUponParameters()
                .setTunnelingEnabled(false)
                .setExceedRendererCapabilitiesIfNecessary(true)
                .setExceedVideoConstraintsIfNecessary(true)
                .setAllowVideoMixedMimeTypeAdaptiveness(true)
                .setAllowVideoNonSeamlessAdaptiveness(true)
            if (isLowEndDevice) {
                // 多码率自适应流下老盒子优先 1080p，避免 4K 软硬解吃满掉帧（单流 4K 仍可正常播放）
                paramsBuilder.setMaxVideoSize(1920, 1080)
            }
            setParameters(paramsBuilder)
        }

        ExoPlayer.Builder(appCtx, renderersFactory)
            .setMediaSourceFactory(defaultMediaSourceFactory)
            .setLoadControl(loadControl)
            .setTrackSelector(trackSelector)
            .build().apply {
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
            }
    }

    private val _state = MutableStateFlow(PlaybackEngineState())
    val state: StateFlow<PlaybackEngineState> = _state.asStateFlow()

    private val _progress = MutableStateFlow(PlaybackProgress())
    val progress: StateFlow<PlaybackProgress> = _progress.asStateFlow()

    private var activeUrl: String = ""
    private var activeIsLive: Boolean = false
    private var hasRenderedReady: Boolean = false
    private var vodIoRetries: Int = 0
    private var forcedHlsAttempted: Boolean = false
    private var forcedRtspTcpAttempted: Boolean = false
    private var forcedCompatHttpAttempted: Boolean = false
    private var skipOutroMs: Long = 0L
    private var outroTriggeredForCurrentLoad: Boolean = false
    private var lastPersistedAt: Long = 0L
    private var tickerJob: Job? = null
    private var reconnectJob: Job? = null
    private var stallJob: Job? = null

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    _state.update { it.copy(isBuffering = true) }
                    startStallWatchdog()
                }
                Player.STATE_READY -> {
                    cancelStallWatchdog()
                    reconnectJob?.cancel()
                    val firstReady = !hasRenderedReady
                    hasRenderedReady = true
                    vodIoRetries = 0
                    if (firstReady && !activeIsLive) {
                        onVodPlaybackReady()
                    }
                    val dur = exoPlayer.duration.coerceAtLeast(0L)
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val buf = exoPlayer.bufferedPosition.coerceAtLeast(pos)
                    _progress.value = PlaybackProgress(currentPosMs = pos, bufferedPosMs = buf, durationMs = dur)
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            errorMessage = null,
                            durationMs = dur,
                            reconnectAttempt = 0,
                        )
                    }
                }
                Player.STATE_ENDED -> {
                    cancelStallWatchdog()
                    if (activeIsLive) {
                        scheduleLiveReconnect("直播流中断")
                    } else {
                        persistProgressNow(force = true)
                        onVodEnded()
                    }
                }
                Player.STATE_IDLE -> {
                    cancelStallWatchdog()
                    _state.update { it.copy(isBuffering = false) }
                }
            }
        }

        override fun onIsPlayingChanged(playing: Boolean) {
            _state.update { it.copy(isPlaying = playing) }
            if (!playing && !activeIsLive) {
                persistProgressNow(force = true)
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            updateVideoQualityLabel(videoSize.width, videoSize.height)
        }

        override fun onTracksChanged(tracks: Tracks) {
            updateVideoQualityLabel(exoPlayer.videoSize.width, exoPlayer.videoSize.height)
        }

        override fun onPlayerError(error: PlaybackException) {
            cancelStallWatchdog()
            reconnectJob?.cancel()
            Log.w(TAG, "Playback error [${error.errorCodeName}] url=$activeUrl cause=${error.cause}", error)

            // 0. 直播窗口滞后（BehindLiveWindow）：静默跳到最新直播位置无缝恢复
            if (activeIsLive && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                Log.i(TAG, "Behind live window, seeking to default live position for $activeUrl")
                _state.update { it.copy(isBuffering = true, errorMessage = null) }
                exoPlayer.seekToDefaultPosition()
                exoPlayer.prepare()
                exoPlayer.playWhenReady = true
                startStallWatchdog()
                return
            }

            // 0a. RTSP 遇 NAT/防火墙丢包：自动从 UDP 切换为 RTP over TCP 重试
            if (activeUrl.startsWith("rtsp://", ignoreCase = true) && !forcedRtspTcpAttempted) {
                forcedRtspTcpAttempted = true
                Log.i(TAG, "Retrying RTSP over TCP for $activeUrl")
                _state.update { it.copy(isBuffering = true, errorMessage = null) }
                prepareCurrentSource(startPositionMs = 0L, forceHls = false, forceRtspTcp = true, useCompatHttp = false)
                return
            }

            // 0b. HTTP(S) 直播/点播遇 OkHttp 严格校验抛 java.io.IOException / ProtocolException（常见于 udpxy / HTTP-TS / 非标响应头）：
            //     自动切换宽容度更高的 DefaultHttpDataSource 重试
            if (
                !forcedCompatHttpAttempted &&
                (activeUrl.startsWith("http://", true) || activeUrl.startsWith("https://", true)) &&
                isHttpIoOrProtocolError(error)
            ) {
                forcedCompatHttpAttempted = true
                val resumePos = if (activeIsLive) 0L else exoPlayer.currentPosition.coerceAtLeast(0L)
                Log.i(TAG, "Retrying with compat DefaultHttpDataSource for $activeUrl")
                _state.update { it.copy(isBuffering = true, errorMessage = null) }
                prepareCurrentSource(
                    startPositionMs = resumePos,
                    forceHls = forcedHlsAttempted,
                    forceRtspTcp = false,
                    useCompatHttp = true,
                )
                return
            }

            // 0c. 无 .m3u8 后缀的 HTTP(S) 动态流报格式解析错时，自动强制以 HlsMediaSource 重试
            if (
                !forcedHlsAttempted &&
                (activeUrl.startsWith("http://", true) || activeUrl.startsWith("https://", true)) &&
                isContainerOrManifestError(error)
            ) {
                forcedHlsAttempted = true
                val resumePos = if (activeIsLive) 0L else exoPlayer.currentPosition.coerceAtLeast(0L)
                Log.i(TAG, "Retrying extensionless stream as HLS for $activeUrl")
                _state.update { it.copy(isBuffering = true, errorMessage = null) }
                prepareCurrentSource(
                    startPositionMs = resumePos,
                    forceHls = true,
                    forceRtspTcp = false,
                    useCompatHttp = forcedCompatHttpAttempted,
                )
                return
            }

            // 1a. 直播已起播后的瞬时网络抖动 / 流断开：自动退避重连，避免直接弹出 IO 报错
            if (activeIsLive && hasRenderedReady && isTransientIoError(error)) {
                scheduleLiveReconnect("直播流连接波动")
                return
            }

            // 1b. 点播瞬时网络抖动/连接关闭：先无缝从当前进度自动重试一次
            if (!activeIsLive && isTransientIoError(error) && vodIoRetries < MAX_VOD_IO_RETRIES) {
                vodIoRetries++
                val resumePos = exoPlayer.currentPosition.coerceAtLeast(0L)
                _state.update { it.copy(isBuffering = true, errorMessage = null, reconnectAttempt = vodIoRetries) }
                reconnectJob = scope.launch {
                    delay(700)
                    if (activeUrl.isNotBlank()) {
                        if (resumePos > 0L) exoPlayer.seekTo(resumePos)
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                        startStallWatchdog()
                    }
                }
                return
            }

            // 2. 尝试切换下一条代理回退线路（内置代理 / 服务端代理）
            if (onAutoFallback()) {
                _state.update { it.copy(isBuffering = true, errorMessage = null, reconnectAttempt = 0) }
                return
            }

            // 3. 点播尚未起播就失败：自动尝试下一个同名聚合片源
            if (!activeIsLive && !hasRenderedReady && onAutoSwitchVodSource()) {
                _state.update { it.copy(isBuffering = true, errorMessage = null, reconnectAttempt = 0) }
                return
            }

            val rootReason = humanizePlaybackError(error)
            _state.update {
                it.copy(
                    isBuffering = false,
                    errorMessage = rootReason,
                )
            }
        }
    }

    init {
        exoPlayer.addListener(listener)
        startTicker()
    }

    fun setMultiThreadBufferingEnabled(enabled: Boolean) {
        segmentPrefetcher.enabled = enabled
        if (!enabled) segmentPrefetcher.reset()
    }

    /** 设置当前点播影片的跳过片尾剩余时长（毫秒，0 表示关闭） */
    fun setSkipOutroMs(ms: Long) {
        skipOutroMs = ms.coerceAtLeast(0L)
        if (skipOutroMs == 0L) outroTriggeredForCurrentLoad = false
    }

    /** 加载新流；若与当前播放地址一致且未强制刷新，则无缝复用（切全屏零重载） */
    fun load(
        playableUrl: String,
        isLive: Boolean,
        startPositionMs: Long = 0L,
        forceReload: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ) {
        val safeHeaders = HttpHeaderSanitizer.sanitizeHeaders(headers)
        if (!forceReload && playableUrl == activeUrl && safeHeaders == activeHeaders && playableUrl.isNotBlank() && _state.value.errorMessage == null) {
            return
        }
        if (!activeIsLive && activeUrl.isNotBlank()) {
            persistProgressNow(force = true)
        }
        reconnectJob?.cancel()
        cancelStallWatchdog()
        segmentPrefetcher.reset()
        segmentPrefetcher.liveMode = isLive

        activeUrl = playableUrl
        activeHeaders = safeHeaders
        compatHttpDataSourceFactory.setDefaultRequestProperties(safeHeaders)
        activeIsLive = isLive
        hasRenderedReady = false
        vodIoRetries = 0
        val alreadyM3u8 = looksLikeHlsUrl(playableUrl)
        forcedHlsAttempted = alreadyM3u8
        forcedRtspTcpAttempted = false
        forcedCompatHttpAttempted = false
        outroTriggeredForCurrentLoad = false
        val safeStart = if (isLive) 0L else startPositionMs.coerceAtLeast(0L)
        _progress.value = PlaybackProgress(currentPosMs = safeStart, bufferedPosMs = safeStart, durationMs = 0L)
        _state.update {
            it.copy(
                errorMessage = null,
                isBuffering = true,
                durationMs = 0L,
                reconnectAttempt = 0,
                videoQualityLabel = "",
            )
        }

        if (isLive) {
            exoPlayer.playbackParameters = PlaybackParameters(1.0f)
            _state.update { it.copy(speedIndex = 1) }
        } else {
            exoPlayer.playbackParameters = PlaybackParameters(PLAYBACK_SPEEDS[_state.value.speedIndex])
        }
        prepareCurrentSource(
            startPositionMs = safeStart,
            forceHls = alreadyM3u8,
            forceRtspTcp = false,
            useCompatHttp = false,
        )
    }

    private fun updateVideoQualityLabel(width: Int, height: Int) {
        val fmt = exoPlayer.videoFormat
        val h = if (height > 0) height else (fmt?.height ?: 0)
        val w = if (width > 0) width else (fmt?.width ?: 0)
        val resTag = when {
            h >= 2000 || w >= 3600 -> "4K"
            h >= 1400 || w >= 2400 -> "2K"
            h >= 1000 || w >= 1800 -> "1080P"
            h >= 680 || w >= 1200 -> "720P"
            h >= 440 -> "480P"
            h > 0 -> "${h}P"
            else -> ""
        }
        val mime = fmt?.sampleMimeType?.lowercase().orEmpty()
        val codecTag = when {
            mime.contains("hevc") || mime.contains("h265") -> "HEVC"
            mime.contains("av01") -> "AV1"
            mime.contains("vp9") -> "VP9"
            mime.contains("avc") || mime.contains("h264") -> "H.264"
            else -> ""
        }
        val label = listOf(resTag, codecTag).filter { it.isNotBlank() }.joinToString(" · ")
        if (label != _state.value.videoQualityLabel) {
            _state.update { it.copy(videoQualityLabel = label) }
        }
    }

    private fun prepareCurrentSource(
        startPositionMs: Long,
        forceHls: Boolean,
        forceRtspTcp: Boolean,
        useCompatHttp: Boolean,
    ) {
        val source = buildMediaSource(
            url = activeUrl,
            forceHls = forceHls,
            forceRtspTcp = forceRtspTcp,
            useCompatHttp = useCompatHttp,
        )
        if (startPositionMs > 0L) {
            exoPlayer.setMediaSource(source, startPositionMs)
        } else {
            exoPlayer.setMediaSource(source)
        }
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
        startStallWatchdog()
    }

    private fun buildMediaSource(
        url: String,
        forceHls: Boolean,
        forceRtspTcp: Boolean,
        useCompatHttp: Boolean,
    ): MediaSource {
        val mediaItem = MediaItem.fromUri(url)
        val lower = url.lowercase()
        return when {
            lower.startsWith("rtmp://") || lower.startsWith("rtmps://") ->
                rtmpMediaSourceFactory.createMediaSource(mediaItem)
            lower.startsWith("rtsp://") ->
                (if (forceRtspTcp) rtspTcpMediaSourceFactory else rtspUdpMediaSourceFactory).createMediaSource(mediaItem)
            forceHls ->
                (if (useCompatHttp) compatHlsMediaSourceFactory else hlsMediaSourceFactory).createMediaSource(mediaItem)
            else ->
                (if (useCompatHttp) compatMediaSourceFactory else defaultMediaSourceFactory).createMediaSource(mediaItem)
        }
    }

    private fun looksLikeHlsUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".m3u8") || url.contains(".m3u8", ignoreCase = true)
    }

    fun retry() {
        if (activeUrl.isBlank()) return
        reconnectJob?.cancel()
        vodIoRetries = 0
        _state.update { it.copy(errorMessage = null, isBuffering = true, reconnectAttempt = 0) }
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
        startStallWatchdog()
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        } else {
            if (exoPlayer.playbackState == Player.STATE_IDLE || exoPlayer.playbackState == Player.STATE_ENDED) {
                exoPlayer.prepare()
            }
            exoPlayer.play()
        }
    }

    fun seekTo(positionMs: Long) {
        if (activeIsLive) return
        val maxDur = exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = positionMs.coerceIn(0L, maxDur)
        exoPlayer.seekTo(target)
        val buf = exoPlayer.bufferedPosition.coerceAtLeast(target)
        _progress.value = PlaybackProgress(
            currentPosMs = target,
            bufferedPosMs = buf,
            durationMs = exoPlayer.duration.coerceAtLeast(0L),
        )
    }

    fun seekBy(deltaMs: Long) {
        if (activeIsLive) return
        seekTo(exoPlayer.currentPosition + deltaMs)
    }

    fun cycleSpeed(): Float {
        if (activeIsLive) return 1.0f
        val nextIdx = (_state.value.speedIndex + 1) % PLAYBACK_SPEEDS.size
        return setSpeedIndex(nextIdx)
    }

    fun setSpeedIndex(index: Int): Float {
        if (activeIsLive) return 1.0f
        val safeIdx = index.coerceIn(0, PLAYBACK_SPEEDS.lastIndex)
        val speed = PLAYBACK_SPEEDS[safeIdx]
        exoPlayer.playbackParameters = PlaybackParameters(speed)
        _state.update { it.copy(speedIndex = safeIdx) }
        return speed
    }

    fun cycleResizeMode(): Pair<Int, String> {
        val nextIdx = (_state.value.resizeModeIndex + 1) % RESIZE_MODES.size
        return setResizeModeIndex(nextIdx)
    }

    fun setResizeModeIndex(index: Int): Pair<Int, String> {
        val safeIdx = index.coerceIn(0, RESIZE_MODES.lastIndex)
        _state.update { it.copy(resizeModeIndex = safeIdx) }
        return RESIZE_MODES[safeIdx]
    }

    fun pauseForBackground() {
        if (!activeIsLive && activeUrl.isNotBlank()) {
            persistProgressNow(force = true)
        }
        if (exoPlayer.isPlaying || exoPlayer.playWhenReady) {
            exoPlayer.pause()
        }
    }

    fun stop() {
        if (!activeIsLive && activeUrl.isNotBlank()) {
            persistProgressNow(force = true)
        }
        reconnectJob?.cancel()
        cancelStallWatchdog()
        segmentPrefetcher.reset()
        activeUrl = ""
        hasRenderedReady = false
        vodIoRetries = 0
        forcedHlsAttempted = false
        forcedRtspTcpAttempted = false
        forcedCompatHttpAttempted = false
        outroTriggeredForCurrentLoad = false
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        _progress.value = PlaybackProgress()
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                durationMs = 0L,
                errorMessage = null,
                reconnectAttempt = 0,
            )
        }
    }

    fun currentPositionMs(): Long = exoPlayer.currentPosition.coerceAtLeast(0L)

    fun bufferedPositionMs(): Long = exoPlayer.bufferedPosition.coerceAtLeast(0L)

    fun release() {
        if (!activeIsLive && activeUrl.isNotBlank()) {
            persistProgressNow(force = true)
        }
        tickerJob?.cancel()
        reconnectJob?.cancel()
        stallJob?.cancel()
        segmentPrefetcher.reset()
        exoPlayer.removeListener(listener)
        exoPlayer.release()
    }

    private fun isContainerOrManifestError(error: PlaybackException): Boolean = when (error.errorCode) {
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> true
        else -> false
    }

    private fun isHttpIoOrProtocolError(error: PlaybackException): Boolean = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> true
        else -> {
            val causeName = error.cause?.javaClass?.simpleName.orEmpty()
            causeName.contains("Protocol", true) || causeName.contains("EOF", true) || causeName.contains("IOException", true)
        }
    }

    private fun isTransientIoError(error: PlaybackException): Boolean = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> true
        else -> false
    }

    private fun humanizePlaybackError(error: PlaybackException): String {
        val rootCause = generateSequence(error.cause) { it.cause }.lastOrNull() ?: error.cause
        val causeClass = rootCause?.javaClass?.simpleName.orEmpty()
        val rawMsg = rootCause?.localizedMessage?.trim().orEmpty()
        return when {
            causeClass.contains("UnknownHost", true) -> "域名解析失败，请检查网络或切换线路"
            causeClass.contains("SocketTimeout", true) || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                "连接源站超时，可尝试切换其他线路或换台"
            causeClass.contains("SSL", true) || causeClass.contains("Cert", true) ->
                "源站 HTTPS 证书异常，可尝试切换代理线路"
            causeClass.contains("Protocol", true) ->
                "直播流协议头不兼容，请切换线路或换台"
            causeClass.contains("EOF", true) || rawMsg.contains("unexpected end of stream", true) ->
                "源站提前中断了数据流，请重试或换台"
            causeClass.contains("Connect", true) || causeClass.contains("Socket", true) ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
                "源站拒绝连接或已失效，请切换线路或换台"
            error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                "源站拒绝访问（可能已失效或存在防盗链），可切换线路"
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
                error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ->
                "视频流格式不受支持或源站返回非视频页"
            error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED || causeClass.contains("IOException", true) ->
                "网络流读取中断，请重试或切换其他线路"
            else -> "播放出错（${error.errorCodeName}），可尝试切换线路或换台"
        }
    }

    private fun scheduleLiveReconnect(reason: String) {
        val nextAttempt = _state.value.reconnectAttempt + 1
        if (nextAttempt > MAX_LIVE_RECONNECTS) {
            if (onAutoFallback()) {
                _state.update { it.copy(isBuffering = true, errorMessage = null, reconnectAttempt = 0) }
                return
            }
            _state.update {
                it.copy(
                    isBuffering = false,
                    errorMessage = "$reason，已重连 $MAX_LIVE_RECONNECTS 次均失败，请尝试切换线路或换台",
                )
            }
            return
        }
        val backoffMs = (1000L shl (nextAttempt - 1)).coerceAtMost(4000L)
        _state.update { it.copy(isBuffering = true, reconnectAttempt = nextAttempt, errorMessage = null) }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(backoffMs)
            if (activeUrl.isNotBlank()) {
                exoPlayer.prepare()
                exoPlayer.playWhenReady = true
                startStallWatchdog()
            }
        }
    }

    private fun startStallWatchdog() {
        stallJob?.cancel()
        stallJob = scope.launch {
            delay(STALL_TIMEOUT_MS)
            if (exoPlayer.playbackState == Player.STATE_BUFFERING && activeUrl.isNotBlank()) {
                if (onAutoFallback()) {
                    _state.update { it.copy(isBuffering = true, errorMessage = null, reconnectAttempt = 0) }
                } else if (!activeIsLive && !hasRenderedReady && onAutoSwitchVodSource()) {
                    _state.update { it.copy(isBuffering = true, errorMessage = null, reconnectAttempt = 0) }
                } else {
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            errorMessage = "缓冲超时（18秒无响应），请尝试切换片源或线路",
                        )
                    }
                }
            }
        }
    }

    private fun cancelStallWatchdog() {
        stallJob?.cancel()
        stallJob = null
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (true) {
                if (activeUrl.isNotBlank()) {
                    val isPlaying = exoPlayer.isPlaying
                    val isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val dur = exoPlayer.duration.coerceAtLeast(0L)
                    val buf = exoPlayer.bufferedPosition.coerceAtLeast(pos)
                    val prev = _progress.value
                    if (isPlaying || isBuffering || buf != prev.bufferedPosMs || dur != prev.durationMs) {
                        _progress.value = PlaybackProgress(currentPosMs = pos, bufferedPosMs = buf, durationMs = dur)
                    }
                    if (dur > 0L && _state.value.durationMs != dur) {
                        _state.update { it.copy(durationMs = dur) }
                    }
                    if (!activeIsLive && isPlaying && pos > 2_000L) {
                        persistProgressNow(force = false)
                    }
                    if (
                        !activeIsLive &&
                        isPlaying &&
                        hasRenderedReady &&
                        !outroTriggeredForCurrentLoad &&
                        skipOutroMs > 0L &&
                        dur > skipOutroMs + 30_000L &&
                        pos >= dur - skipOutroMs
                    ) {
                        outroTriggeredForCurrentLoad = true
                        if (onVodOutroSkip()) {
                            delay(1000)
                            continue
                        }
                    }
                }
                delay(1000)
            }
        }
    }

    private fun persistProgressNow(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPersistedAt < PROGRESS_PERSIST_INTERVAL_MS) return
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val dur = exoPlayer.duration.coerceAtLeast(0L)
        if (pos > 1_000L || (force && dur > 0L)) {
            lastPersistedAt = now
            onVodProgressPersist(pos, dur)
        }
    }
}
