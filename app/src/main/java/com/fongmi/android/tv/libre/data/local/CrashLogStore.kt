package com.fongmi.android.tv.libre.data.local

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Immutable
import com.fongmi.android.tv.libre.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

@Immutable
data class CrashLogEntry(
    val fileName: String,
    val timestampMs: Long,
    val timeText: String,
    val summary: String,
    val intercepted: Boolean,
    val sizeBytes: Long,
)

/**
 * 纯本地崩溃日志记录器（零网络上报）：
 * - 在 Application.onCreate 最早阶段挂载默认 UncaughtExceptionHandler，闪退时同步将完整堆栈与设备/版本信息落盘；
 * - 同步支持记录被爬虫护盾拦截的第三方 spider 异常（标记 intercepted），便于排查不兼容爬虫；
 * - 仅保留最近 10 条记录（单条截断上限 256KB），可在 App「设置」或「局域网网页控制台」直接查看/复制/下载。
 */
object CrashLogStore {
    private const val TAG = "LibreTV-CrashLog"
    private const val DIR_NAME = "crash_logs"
    private const val MAX_FILES = 10
    private const val MAX_LOG_CHARS = 256 * 1024
    private val SAFE_FILE_REGEX = Regex("""^crash_[A-Za-z0-9_.-]+\.txt$""")

    private val installed = AtomicBoolean(false)

    @Volatile
    private var logDir: File? = null

    fun install(context: Context) {
        val dir = File(context.applicationContext.filesDir, DIR_NAME)
        dir.mkdirs()
        logDir = dir
        if (!installed.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is CrashLogUncaughtHandler) return
        Thread.setDefaultUncaughtExceptionHandler(CrashLogUncaughtHandler(previous))
    }

    /** 仅供本地单元测试指定临时目录 */
    internal fun initForTest(dir: File) {
        dir.mkdirs()
        logDir = dir
    }

    fun record(
        threadName: String,
        throwable: Throwable,
        intercepted: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): File? {
        val dir = logDir ?: return null
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            val fileStamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(nowMs))
            val suffix = if (intercepted) "_guarded" else ""
            val file = File(dir, "crash_${fileStamp}${suffix}.txt")
            val content = formatCrashReport(
                threadName = threadName,
                throwable = throwable,
                intercepted = intercepted,
                nowMs = nowMs,
            )
            file.writeText(content.take(MAX_LOG_CHARS), Charsets.UTF_8)
            pruneOldLogs(dir)
            file
        }.onFailure { err ->
            runCatching { Log.e(TAG, "Failed to persist crash log", err) }
        }.getOrNull()
    }

    fun formatCrashReport(
        threadName: String,
        throwable: Throwable,
        intercepted: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val timeText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(nowMs))
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stack = sw.toString().trimEnd()
        val deviceLine = runCatching {
            val brand = Build.BRAND.orEmpty()
            val model = Build.MODEL.orEmpty()
            val abis = Build.SUPPORTED_ABIS?.joinToString(",").orEmpty()
            "$brand $model (Android ${Build.VERSION.RELEASE ?: "?"}, API ${Build.VERSION.SDK_INT}, ABI=$abis)".trim()
        }.getOrElse { "Unknown Device" }
        val appLine = runCatching {
            "${BuildConfig.APPLICATION_ID} v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})"
        }.getOrElse { "LibreTV Android" }
        val kind = if (intercepted) "INTERCEPTED_SPIDER_ERROR" else "FATAL_CRASH"
        val summary = buildExceptionSummary(throwable)

        return buildString {
            appendLine("=== LibreTV Crash Report ===")
            appendLine("Type: $kind")
            appendLine("Time: $timeText")
            appendLine("App: $appLine")
            appendLine("Device: $deviceLine")
            appendLine("Thread: $threadName")
            appendLine("Summary: $summary")
            appendLine("--- StackTrace ---")
            appendLine(stack)
        }
    }

    fun listLogs(): List<CrashLogEntry> {
        val dir = logDir ?: return emptyList()
        if (!dir.exists()) return emptyList()
        val files = dir.listFiles { f -> f.isFile && SAFE_FILE_REGEX.matches(f.name) }
            ?.sortedByDescending { it.lastModified().takeIf { ts -> ts > 0L } ?: 0L }
            ?.sortedByDescending { it.name }
            .orEmpty()
        return files.map { f -> parseEntry(f) }
    }

    fun count(): Int {
        val dir = logDir ?: return 0
        if (!dir.exists()) return 0
        return dir.listFiles { f -> f.isFile && SAFE_FILE_REGEX.matches(f.name) }?.size ?: 0
    }

    fun readLog(fileName: String): String? {
        val dir = logDir ?: return null
        if (!SAFE_FILE_REGEX.matches(fileName)) return null
        val file = File(dir, fileName)
        if (!file.exists() || !file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    fun deleteLog(fileName: String): Boolean {
        val dir = logDir ?: return false
        if (!SAFE_FILE_REGEX.matches(fileName)) return false
        val file = File(dir, fileName)
        return file.exists() && file.delete()
    }

    fun clearAll(): Int {
        val dir = logDir ?: return 0
        if (!dir.exists()) return 0
        var removed = 0
        dir.listFiles { f -> f.isFile && SAFE_FILE_REGEX.matches(f.name) }?.forEach { f ->
            if (f.delete()) removed++
        }
        return removed
    }

    fun exportAllText(): String {
        val entries = listLogs()
        if (entries.isEmpty()) return "暂无本地崩溃日志。\n"
        return buildString {
            entries.forEachIndexed { idx, entry ->
                if (idx > 0) appendLine("\n========================================\n")
                appendLine("File: ${entry.fileName}")
                append(readLog(entry.fileName).orEmpty().trimEnd())
                appendLine()
            }
        }
    }

    private fun pruneOldLogs(dir: File) {
        val files = dir.listFiles { f -> f.isFile && SAFE_FILE_REGEX.matches(f.name) }
            ?.sortedByDescending { it.name }
            ?: return
        if (files.size <= MAX_FILES) return
        files.drop(MAX_FILES).forEach { runCatching { it.delete() } }
    }

    private fun parseEntry(file: File): CrashLogEntry {
        var timeText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(file.lastModified()))
        var summary = file.name
        var intercepted = file.name.contains("_guarded")
        runCatching {
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                var linesRead = 0
                while (linesRead < 12) {
                    val line = reader.readLine() ?: break
                    linesRead++
                    when {
                        line.startsWith("Time: ") -> timeText = line.removePrefix("Time: ").trim().substringBefore('.')
                        line.startsWith("Type: ") -> intercepted = line.contains("INTERCEPTED", ignoreCase = true)
                        line.startsWith("Summary: ") -> {
                            val s = line.removePrefix("Summary: ").trim()
                            if (s.isNotEmpty()) summary = s
                        }
                    }
                }
            }
        }
        return CrashLogEntry(
            fileName = file.name,
            timestampMs = file.lastModified(),
            timeText = timeText,
            summary = summary,
            intercepted = intercepted,
            sizeBytes = file.length(),
        )
    }

    private fun buildExceptionSummary(throwable: Throwable): String {
        val root = generateSequence(throwable) { it.cause }.lastOrNull() ?: throwable
        val cls = root.javaClass.simpleName.ifBlank { root.javaClass.name }
        val msg = root.message?.lineSequence()?.firstOrNull()?.trim().orEmpty()
        return if (msg.isNotEmpty()) "$cls: $msg".take(160) else cls
    }

    private class CrashLogUncaughtHandler(
        private val delegate: Thread.UncaughtExceptionHandler?,
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, throwable: Throwable) {
            runCatching {
                record(threadName = thread.name, throwable = throwable, intercepted = false)
            }
            delegate?.uncaughtException(thread, throwable)
        }
    }
}
