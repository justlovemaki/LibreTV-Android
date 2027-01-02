package com.fongmi.android.tv.libre.tvbox

import android.util.Log
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

/**
 * 极简本地回环代理服务（监听 127.0.0.1:9978）：
 * - 响应 `/proxy?do=ck` -> `ok`（供 CatVod/TVBox 爬虫探测本地代理存活与端口）；
 * - 将 `/proxy?...` 请求参数与请求头转发给当前 spider.jar 的 `Proxy.proxy(Map<String, String>)`，
 *   并将返回的 `[statusCode, mimeType, InputStream/ByteArray/String, (optional) headers]` 流式回传给播放器。
 */
class LocalSpiderProxyServer(
    private val onProxyRequest: (Map<String, String>) -> Array<Any?>?,
    private val onActionRequest: ((Map<String, String>) -> Unit)? = null,
) {
    companion object {
        private const val TAG = "TVBox-Proxy"
        const val DEFAULT_PORT = 9978
        private const val MAX_PORT_TRY = 9985
    }

    private val running = AtomicBoolean(false)
    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    var port: Int = DEFAULT_PORT
        private set

    private val executor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "tvbox-proxy-worker").apply {
            isDaemon = true
            setUncaughtExceptionHandler { _, t ->
                Log.w(TAG, "Uncaught proxy worker error: ${t.message}")
            }
        }
    }

    @Synchronized
    fun ensureStarted(): Int {
        if (running.get() && serverSocket?.isClosed == false) return port
        val loopback = InetAddress.getByName("127.0.0.1")
        var bound: ServerSocket? = null
        for (p in DEFAULT_PORT..MAX_PORT_TRY) {
            try {
                bound = ServerSocket(p, 32, loopback)
                port = p
                break
            } catch (_: Throwable) {
                // 端口被占，尝试顺延端口
            }
        }
        val sock = bound ?: return port
        serverSocket = sock
        running.set(true)
        Thread({
            while (running.get() && !sock.isClosed) {
                try {
                    val client = sock.accept()
                    executor.execute {
                        try {
                            handleClient(client)
                        } catch (e: java.io.IOException) {
                            // 播放器拖动进度/切集/停止时会主动断开本地 HTTP Range 连接，属于正常现象，直接静默忽略
                            Log.d(TAG, "Proxy client closed: ${e.message}")
                        } catch (t: Throwable) {
                            Log.w(TAG, "Proxy client error: ${t.message}")
                        }
                    }
                } catch (_: Throwable) {
                    if (!running.get()) break
                }
            }
        }, "tvbox-proxy-accept").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "Local TVBox proxy started on 127.0.0.1:$port")
        return port
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 20_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]

            // 读取 HTTP 请求头（小写键传入 params，供爬虫读取 range/user-agent/referer/cookie）
            val params = LinkedHashMap<String, String>()
            var contentLength = 0
            var contentType = ""
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val k = line.substring(0, colon).trim().lowercase()
                    val v = line.substring(colon + 1).trim()
                    if (k == "content-length") {
                        contentLength = v.toIntOrNull()?.coerceIn(0, 1024 * 1024) ?: 0
                    } else if (k == "content-type") {
                        contentType = v.lowercase()
                    }
                    if (k in setOf("range", "user-agent", "referer", "cookie", "origin", "accept")) {
                        params[k] = v
                    }
                }
            }

            if (method == "OPTIONS") {
                writeSimpleResponse(output, 200, "text/plain; charset=utf-8", ByteArray(0))
                return
            }

            val path = target.substringBefore('?')
            val query = target.substringAfter('?', "")
            if (query.isNotEmpty()) {
                parseFormParams(query, params)
            }

            // 读取 POST 请求体（兼容 TVBox / FongMi 爬虫的 POST /action 与 POST /proxy）
            if (method == "POST" && contentLength > 0) {
                val bodyBytes = ByteArray(contentLength)
                var readTotal = 0
                while (readTotal < contentLength) {
                    val n = input.read(bodyBytes, readTotal, contentLength - readTotal)
                    if (n <= 0) break
                    readTotal += n
                }
                val bodyStr = String(bodyBytes, 0, readTotal, Charsets.UTF_8).trim()
                if (bodyStr.isNotEmpty()) {
                    if (contentType.contains("application/x-www-form-urlencoded")) {
                        parseFormParams(bodyStr, params)
                    } else {
                        params["postData"] = bodyStr
                    }
                }
            }

            if (path.startsWith("/proxy") && params["do"] == "ck") {
                writeSimpleResponse(output, 200, "text/plain; charset=utf-8", "ok".toByteArray(Charsets.UTF_8))
                return
            }

            // 兼容 FongMi / TVBox 宿主的 /action（如弹幕推送 do=refresh&type=danmaku&path=...）与根路径健康探测
            if (path == "/" || path.startsWith("/action") || path == "/ck" || path == "/ping" || path == "/health") {
                Log.i(TAG, "host endpoint $method $path do=${params["do"]} type=${params["type"]} path=${params["path"]?.take(100)}")
                if (path.startsWith("/action")) {
                    runCatching { onActionRequest?.invoke(params) }
                }
                writeSimpleResponse(output, 200, "text/plain; charset=utf-8", "ok".toByteArray(Charsets.UTF_8))
                return
            }

            if (!path.startsWith("/proxy")) {
                Log.w(TAG, "unhandled path $method $target")
                writeSimpleResponse(output, 404, "text/plain; charset=utf-8", "not found".toByteArray(Charsets.UTF_8))
                return
            }

            Log.i(TAG, "proxy req $method $path do=${params["do"]} type=${params["type"]}")
            val result = try {
                onProxyRequest(params)
            } catch (t: Throwable) {
                Log.w(TAG, "Proxy invoke failed: ${t.message}", t)
                null
            }

            if (result == null || result.size < 3) {
                Log.w(TAG, "proxy empty for $method $target")
                writeSimpleResponse(output, 502, "text/plain; charset=utf-8", "proxy empty".toByteArray(Charsets.UTF_8))
                return
            }

            val statusCode = (result[0] as? Number)?.toInt() ?: 200
            val mimeType = (result[1] as? String)?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
            val bodyObj = result[2]
            @Suppress("UNCHECKED_CAST")
            val extraHeaders = if (result.size >= 4) (result[3] as? Map<String, String>).orEmpty() else emptyMap()

            val bodyStream: InputStream = when (bodyObj) {
                is InputStream -> bodyObj
                is ByteArray -> ByteArrayInputStream(bodyObj)
                is String -> ByteArrayInputStream(bodyObj.toByteArray(Charsets.UTF_8))
                else -> ByteArrayInputStream(ByteArray(0))
            }

            bodyStream.use { stream ->
                val headerSb = StringBuilder()
                headerSb.append("HTTP/1.1 ").append(statusCode).append(' ').append(statusText(statusCode)).append("\r\n")
                headerSb.append("Content-Type: ").append(mimeType).append("\r\n")
                extraHeaders.forEach { (k, v) ->
                    if (!k.equals("Content-Type", ignoreCase = true) && !k.equals("Transfer-Encoding", ignoreCase = true)) {
                        headerSb.append(k).append(": ").append(v).append("\r\n")
                    }
                }
                headerSb.append("Access-Control-Allow-Origin: *\r\n")
                headerSb.append("Connection: close\r\n\r\n")
                output.write(headerSb.toString().toByteArray(Charsets.ISO_8859_1))

                val buf = ByteArray(16 * 1024)
                var zeroReads = 0
                while (true) {
                    val read = try {
                        stream.read(buf)
                    } catch (_: Throwable) {
                        break
                    }
                    if (read == -1) break
                    if (read == 0) {
                        zeroReads++
                        if (zeroReads > 300 || Thread.currentThread().isInterrupted) break
                        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(15))
                        continue
                    }
                    zeroReads = 0
                    try {
                        output.write(buf, 0, read)
                    } catch (_: java.io.IOException) {
                        // 客户端（播放器）已取消或断开连接，立即退出流式回传并关闭上游流
                        break
                    }
                }
                runCatching { output.flush() }
            }
        }
    }

    private fun writeSimpleResponse(output: OutputStream, code: Int, mime: String, body: ByteArray) {
        val header = buildString {
            append("HTTP/1.1 ").append(code).append(' ').append(statusText(code)).append("\r\n")
            append("Content-Type: ").append(mime).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.ISO_8859_1))
        output.write(body)
        output.flush()
    }

    private fun statusText(code: Int): String = when (code) {
        200 -> "OK"
        206 -> "Partial Content"
        301 -> "Moved Permanently"
        302 -> "Found"
        400 -> "Bad Request"
        403 -> "Forbidden"
        404 -> "Not Found"
        else -> "Error"
    }

    private fun parseFormParams(encoded: String, out: MutableMap<String, String>) {
        encoded.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val eq = pair.indexOf('=')
            val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
            val rawVal = if (eq >= 0) pair.substring(eq + 1) else ""
            val key = runCatching { URLDecoder.decode(rawKey, "UTF-8") }.getOrDefault(rawKey)
            val value = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal)
            out[key] = value
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder()
        var any = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (any) sb.toString() else null
            any = true
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 8192) break
        }
        return sb.toString()
    }
}
