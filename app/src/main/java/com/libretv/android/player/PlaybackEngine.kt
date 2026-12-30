package com.libretv.android.player

import android.content.Context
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
import okhttp3.OkHttpClient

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
 * - 生命周期绑定至 MainViewModel，在竖屏/横屏/全屏切换时复用同一个 ExoPlayer 实例，
 *   彻底解决切换全屏重建播放器导致点播进度归零、直播黑屏重连的问题；
 * - 内置直播断流指数退避重连（上限 3 次，耗尽后自动触发代理回退）与缓冲卡死看门狗；
 * - 自动在后台（ON_PAUSE）暂停播放并回写点播观看进度。
 */
@OptIn(UnstableApi::class)
class PlaybackEngine(
    context: Context,
    okHttpClient: OkHttpClient,
    private val scope: CoroutineScope,
    private val onAutoFallback: () -> Boolean,
    private val onVodEnded: () -> Unit,
    private val onVodProgressPersist: (positionMs: Long, durationMs: Long) -> Unit,
) {
    companion object {
        val PLAYBACK_SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val RESIZE_MODES = listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to "适应",
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "填充",
            AspectRatioFrameLayout.RESIZE_MODE_FILL to "拉伸",
        )
        private const val MAX_LIVE_RECONNECTS = 3
        private const val STALL_TIMEOUT_MS = 18_000L
        private const val PROGRESS_PERSIST_INTERVAL_MS = 5_000L
    }

    val exoPlayer: ExoPlayer = run {
        val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Safari/537.36")
        ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
    }

    private val _state = MutableStateFlow(PlaybackEngineState())
    val state: StateFlow<PlaybackEngineState> = _state.asStateFlow()

    private var activeUrl: String = ""
    private var activeIsLive: Boolean = false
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
            if (onAutoFallback()) {
                _state.update { it.copy(isBuffering = true, errorMessage = null, reconnectAttempt = 0) }
                return
            }
            _state.update {
                it.copy(
                    isBuffering = false,
                    errorMessage = "播放出错：${error.errorCodeName}（${error.localizedMessage ?: "流地址不可达"}）",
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
        // 切源/切集前先把当前点播进度落盘
        if (!activeIsLive && activeUrl.isNotBlank()) {
            persistProgressNow(force = true)
        }
        reconnectJob?.cancel()
        cancelStallWatchdog()

        activeUrl = playableUrl
        activeIsLive = isLive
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

    /** 退到后台或锁屏时立即暂停并落盘进度，防止声音在后台泄漏 */
    fun pauseForBackground() {
        if (!activeIsLive && activeUrl.isNotBlank()) {
            persistProgressNow(force = true)
        }
        if (exoPlayer.isPlaying || exoPlayer.playWhenReady) {
            exoPlayer.pause()
        }
    }

    /** 停止当前播放并清空媒体状态（退出详情页或切换无关 Tab 时调用） */
    fun stop() {
        if (!activeIsLive && activeUrl.isNotBlank()) {
            persistProgressNow(force = true)
        }
        reconnectJob?.cancel()
        cancelStallWatchdog()
        activeUrl = ""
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
        val backoffMs = (1000L shl (nextAttempt - 1)).coerceAtMost(4000L) // 1s → 2s → 4s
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
                } else {
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            errorMessage = "缓冲超时（18秒无响应），源站可能拥堵或不可达",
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
