package com.fongmi.android.tv.libre.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.fongmi.android.tv.libre.LibreTvApp
import com.fongmi.android.tv.libre.MainActivity
import com.fongmi.android.tv.libre.R
import com.fongmi.android.tv.libre.data.model.DownloadStatus
import com.fongmi.android.tv.libre.data.model.DownloadTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 离线缓存前台服务（Foreground Service, dataSync）：
 * - 当下载队列存在 DOWNLOADING / QUEUED 任务时保持前台保活并展示实时进度通知；
 * - 支持在通知栏一键「全部暂停」，点击通知直达 App；
 * - 全部任务完成/暂停/清空后自动撤销前台通知并 stopSelf，不后台常驻耗电。
 */
class DownloadForegroundService : Service() {

    companion object {
        private const val TAG = "LibreTV-DlService"
        private const val CHANNEL_ID = "libretv_downloads"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_START = "com.fongmi.android.tv.libre.download.ACTION_START"
        private const val ACTION_PAUSE_ALL = "com.fongmi.android.tv.libre.download.ACTION_PAUSE_ALL"

        fun ensureRunning(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, DownloadForegroundService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }.onFailure { err ->
                Log.w(TAG, "Start foreground service skipped: ${err.message}")
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null
    private var lastNotifyAt: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val dm = (application as? LibreTvApp)?.downloadManager
        if (intent?.action == ACTION_PAUSE_ALL) {
            dm?.pauseAll()
            stopSelfGracefully()
            return START_NOT_STICKY
        }

        val snapshot = dm?.tasks?.value.orEmpty()
        val notification = buildNotification(snapshot)
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.isSuccess
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (observeJob == null && dm != null) {
            observeJob = serviceScope.launch {
                dm.tasks.collect { tasks ->
                    val hasActive = tasks.any {
                        it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
                    }
                    if (!hasActive) {
                        stopSelfGracefully()
                        return@collect
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastNotifyAt >= 700L) {
                        lastNotifyAt = now
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                        runCatching { nm?.notify(NOTIFICATION_ID, buildNotification(tasks)) }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        observeJob?.cancel()
        observeJob = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun stopSelfGracefully() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(
            CHANNEL_ID,
            "离线视频缓存",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "离线下载剧集时的实时进度通知"
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(tasks: List<DownloadTask>): Notification {
        val active = tasks.firstOrNull { it.status == DownloadStatus.DOWNLOADING }
            ?: tasks.firstOrNull { it.status == DownloadStatus.QUEUED }
        val queuedCount = tasks.count { it.status == DownloadStatus.QUEUED }
        val pct = ((active?.progress ?: 0f) * 100f).toInt().coerceIn(0, 100)
        val titleText = if (active != null) {
            "正在缓存 · ${active.title} ${active.episodeName}".trim()
        } else {
            "LibreTV 离线缓存"
        }
        val speedText = active?.speedBytesPerSec?.takeIf { it > 0L }?.let { formatSpeed(it) }
        val subText = buildList {
            if (active != null) add("$pct%")
            if (speedText != null) add(speedText)
            if (queuedCount > 0) add("等待中 ${queuedCount} 集")
        }.joinToString(" · ").ifBlank { "准备缓存任务..." }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseIntent = Intent(this, DownloadForegroundService::class.java).apply {
            action = ACTION_PAUSE_ALL
        }
        val pausePending = PendingIntent.getService(
            this,
            1,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(titleText)
            .setContentText(subText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .setProgress(100, pct, active == null || (pct == 0 && active.downloadedBytes == 0L))
            .addAction(0, "全部暂停", pausePending)
            .build()
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        val kb = bytesPerSec / 1024.0
        return if (kb >= 1024.0) String.format("%.1f MB/s", kb / 1024.0)
        else String.format("%.0f KB/s", kb)
    }
}
