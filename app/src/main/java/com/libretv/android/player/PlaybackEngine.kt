package com.libretv.android.player

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.util.concurrent.TimeUnit

data class PlaybackEngineState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentPosMs: Long = 0L,
    val durationMs: Long = 0L,
    val errorMessage: String? = null,
    val speedIndex: Int = 1, // 1.0x
    val resizeModeIndex: Int = 0, // FIT
    val reconnectAttempt: Int = 0,
)

/**
 * 共享播放器引擎（Facade + Observer 模式）：
 * - 使用独立的 HTTP/1.1 媒体 OkHttpClient（规避国内 HLS/M3U8 CDN 因 HTTP/2 多路复用引发的「连接关闭 / StreamReset」）；
 * - 生命周期绑定至 MainViewModel，在竖屏/横屏/全屏切换时复用同一个 ExoPlayer 实例，零重载、零进度丢失；
 * - 内置直播断流指数退避重连、点播瞬时 IO 重试与起播失败自动切源，以及缓冲卡死看门狗；
 * - 自动在后台（ON_PAUSE）暂停播放并回写点播观看进度。
 */
@OptIn(UnstableApi::class)
class PlaybackEngine(
    context: Context,
    baseOkHttpClient: OkHttpClient,
    private val scope: CoroutineScope,
    private val onAutoFallback: () -> Boolean,
    private val onAutoSwitchVodSource: () -> Boolean,
    private val onVodEnded: () -> Unit,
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
        private const val PROGRESS_PERSIST_INTERVAL_MS = 5_000L
    }

    /** 媒体专用 OkHttpClient：强制 HTTP/1.1 + 自动补齐 Referer/Accept + 独立短连接池 */
    private val mediaHttpClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(4, 30, TimeUnit.SECONDS))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor { chain ->
            val orig = chain.request()
            val rb = orig.newBuilder()
                .header("User-Agent", MEDIA_UA)
                .header("Accept", "*/*")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            if (orig.header("Referer") == null) {
                val u = orig.url
                val portPart = if ((u.scheme == "http" && u.port == 80) || (u.scheme == "https" && u.port == 443)) "" else ":${u.port}"
                rb.header("Referer", "${u.scheme}://${u.host}$portPart/")
            }
            chain.proceed(rb.build())
        }
        .build()

    val exoPlayer: ExoPlayer = run {
        val dataSourceFactory = OkHttpDataSource.Factory(mediaHttpClient)
            .setUserAgent(MEDIA_UA)
        ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
    }

    private val _state = MutableStateFlow(PlaybackEngineState())
    val state: StateFlow<PlaybackEngineState> = _state.asStateFlow()

    private var activeUrl: String = ""
    private var activeIsLive: Boolean = false
    private var hasRenderedReady: Boolean = false
    private var vodIoRetries: Int = 0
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
                    hasRenderedReady = true
                    vodIoRetries = 0
                    val dur = exoPlayer.duration.coerceAtLeast(0L)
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

        override fun onPlayerError(error: PlaybackException) {
            cancelStallWatchdog()
            reconnectJob?.cancel()
            Log.w(TAG, "Playback error [${error.errorCodeName}] url=$activeUrl cause=${error.cause}", error)

            // 1. 点播瞬时网络抖动/连接关闭：先无缝从当前进度自动重试一次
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

            // 2. 尝试切换下一条代理回退线路（自定义代理 / 服务端代理）
            if (onAutoFallback()) {
                _state.update { it.copy(isBuffering = true, errorMessage = null, reconnectAttempt = 0) }
                return
            }

            // 3. 点播尚未起播就失败：自动尝试下一个同名聚合片源，减少用户手动换源次数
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

    /** 加载新流；若与当前播放地址一致且未强制刷新，则无缝复用（切全屏零重载） */
    fun load(
        playableUrl: String,
        isLive: Boolean,
        startPositionMs: Long = 0L,
        forceReload: Boolean = false,
    ) {
        if (!forceReload && playableUrl == activeUrl && playableUrl.isNotBlank() && _state.value.errorMessage == null) {
            return
        }
        if (!activeIsLive && activeUrl.isNotBlank()) {
            persistProgressNow(force = true)
        }
        reconnectJob?.cancel()
        cancelStallWatchdog()

        activeUrl = playableUrl
        activeIsLive = isLive
        hasRenderedReady = false
        vodIoRetries = 0
        val safeStart = if (isLive) 0L else startPositionMs.coerceAtLeast(0L)
        _state.update {
            it.copy(
                errorMessage = null,
                isBuffering = true,
                currentPosMs = safeStart,
                durationMs = 0L,
                reconnectAttempt = 0,
            )
        }

        val mediaItem = MediaItem.fromUri(playableUrl)
        if (safeStart > 0L) {
            exoPlayer.setMediaItem(mediaItem, safeStart)
        } else {
            exoPlayer.setMediaItem(mediaItem)
        }
        if (isLive) {
            exoPlayer.playbackParameters = PlaybackParameters(1.0f)
            _state.update { it.copy(speedIndex = 1) }
        } else {
            exoPlayer.playbackParameters = PlaybackParameters(PLAYBACK_SPEEDS[_state.value.speedIndex])
        }
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
        startStallWatchdog()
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
        _state.update { it.copy(currentPosMs = target) }
    }

    fun seekBy(deltaMs: Long) {
        if (activeIsLive) return
        seekTo(exoPlayer.currentPosition + deltaMs)
    }

    fun cycleSpeed(): Float {
        if (activeIsLive) return 1.0f
        val nextIdx = (_state.value.speedIndex + 1) % PLAYBACK_SPEEDS.size
        val speed = PLAYBACK_SPEEDS[nextIdx]
        exoPlayer.playbackParameters = PlaybackParameters(speed)
        _state.update { it.copy(speedIndex = nextIdx) }
        return speed
    }

    fun cycleResizeMode(): Pair<Int, String> {
        val nextIdx = (_state.value.resizeModeIndex + 1) % RESIZE_MODES.size
        _state.update { it.copy(resizeModeIndex = nextIdx) }
        return RESIZE_MODES[nextIdx]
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
        activeUrl = ""
        hasRenderedReady = false
        vodIoRetries = 0
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                currentPosMs = 0L,
                durationMs = 0L,
                errorMessage = null,
                reconnectAttempt = 0,
            )
        }
    }

    fun currentPositionMs(): Long = exoPlayer.currentPosition.coerceAtLeast(0L)

    fun release() {
        if (!activeIsLive && activeUrl.isNotBlank()) {
            persistProgressNow(force = true)
        }
        tickerJob?.cancel()
        reconnectJob?.cancel()
        stallJob?.cancel()
        exoPlayer.removeListener(listener)
        exoPlayer.release()
    }

    private fun isTransientIoError(error: PlaybackException): Boolean = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> true
        else -> false
    }

    private fun humanizePlaybackError(error: PlaybackException): String {
        val causeMsg = error.cause?.localizedMessage?.takeIf { it.isNotBlank() }
        val base = when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "源站拒绝连接或已关闭"
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "连接源站超时"
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "源站返回异常状态码（可能已失效或防盗链）"
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "视频流格式不受支持或源站返回非视频页"
            else -> "播放出错（${error.errorCodeName}）"
        }
        return if (causeMsg != null && !causeMsg.equals("Source error", true)) {
            "$base：${causeMsg.take(80)}"
        } else {
            "$base，可尝试切换其他片源或代理线路"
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
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val dur = exoPlayer.duration.coerceAtLeast(0L)
                    _state.update { it.copy(currentPosMs = pos, durationMs = dur) }
                    if (!activeIsLive && exoPlayer.isPlaying && pos > 2_000L) {
                        persistProgressNow(force = false)
                    }
                }
                delay(500)
            }
        }
    }

    private fun persistProgressNow(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPersistedAt < PROGRESS_PERSIST_INTERVAL_MS) return
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val dur = exoPlayer.duration.coerceAtLeast(0L)
        if (pos > 1_000L) {
            lastPersistedAt = now
            onVodProgressPersist(pos, dur)
        }
    }
}
