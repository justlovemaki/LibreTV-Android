package com.fongmi.android.tv.libre.server

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale

data class LanHttpRequest(
    val method: String,
    val path: String,
    val queryParams: Map<String, String>,
    val headers: Map<String, String>,
    val body: String,
)

data class LanHttpResponse(
    val statusCode: Int = 200,
    val statusText: String = "OK",
    val contentType: String = "application/json; charset=utf-8",
    val bodyBytes: ByteArray = ByteArray(0),
    val extraHeaders: Map<String, String> = emptyMap(),
) {
    companion object {
        fun json(body: String, statusCode: Int = 200, statusText: String = "OK"): LanHttpResponse =
            LanHttpResponse(
                statusCode = statusCode,
                statusText = statusText,
                contentType = "application/json; charset=utf-8",
                bodyBytes = body.toByteArray(Charsets.UTF_8),
            )

        fun html(body: String): LanHttpResponse =
            LanHttpResponse(
                statusCode = 200,
                statusText = "OK",
                contentType = "text/html; charset=utf-8",
                bodyBytes = body.toByteArray(Charsets.UTF_8),
            )

        fun downloadJson(body: String, fileName: String): LanHttpResponse =
            LanHttpResponse(
                statusCode = 200,
                statusText = "OK",
                contentType = "application/json; charset=utf-8",
                bodyBytes = body.toByteArray(Charsets.UTF_8),
                extraHeaders = mapOf("Content-Disposition" to "attachment; filename=\"$fileName\""),
            )

        fun downloadText(body: String, fileName: String): LanHttpResponse =
            LanHttpResponse(
                statusCode = 200,
                statusText = "OK",
                contentType = "text/plain; charset=utf-8",
                bodyBytes = body.toByteArray(Charsets.UTF_8),
                extraHeaders = mapOf("Content-Disposition" to "attachment; filename=\"$fileName\""),
            )
    }
}

/**
 * 零外部依赖轻量级局域网 HTTP/1.1 服务（用于 TV/手机网页推送配置）：
 * - 基于 JDK ServerSocket + Coroutines，完全兼容 Android 5.0 (API 21) ~ Android 15；
 * - 支持最大 10MB 请求体（方便直接从电脑/手机上传大体积 M3U 列表与 LibreTV JSON 配置）；
 * - 默认仅在用户显式开启时监听，关闭即刻释放端口。
 */
class LanConfigHttpServer(
    private val handler: suspend (LanHttpRequest) -> LanHttpResponse,
) {
    companion object {
        private const val TAG = "LibreTV-WebPush"
        private const val DEFAULT_PORT = 9978
        private const val MAX_PORT = 9992
        private const val MAX_BODY_BYTES = 10 * 1024 * 1024 // 10 MB
        private const val SOCKET_TIMEOUT_MS = 15_000

        /** 检测当前设备所有可用局域网 IPv4 地址（优先 Wi-Fi / 以太网内网地址） */
        fun detectLanIpv4Addresses(): List<String> {
            val ranked = mutableListOf<Pair<Int, String>>()
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
                while (ifaces.hasMoreElements()) {
                    val nif = ifaces.nextElement()
                    if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                    val name = nif.name.lowercase(Locale.ROOT)
                    if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("dummy")) {
                        continue
                    }
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr !is Inet4Address || addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                        val ip = addr.hostAddress ?: continue
                        val priority = when {
                            name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("ap") -> 0
                            name.startsWith("eth") || name.startsWith("en") -> 1
                            addr.isSiteLocalAddress -> 2
                            else -> 3
                        }
                        ranked.add(priority to ip)
                    }
                }
            }
            return ranked.sortedBy { it.first }.map { it.second }.distinct()
        }
    }

    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null
    private var acceptJob: Job? = null

    @Volatile
    var boundPort: Int = 0
        private set

    val isRunning: Boolean
        get() = serverSocket?.let { !it.isClosed } == true

    @Synchronized
    fun start(preferredPort: Int = DEFAULT_PORT): Int {
        if (isRunning) return boundPort
        var lastError: Throwable? = null
        var socket: ServerSocket? = null
        for (port in preferredPort..MAX_PORT) {
            try {
                socket = ServerSocket(port, 32, InetAddress.getByName("0.0.0.0")).apply {
                    reuseAddress = true
                }
                boundPort = port
                break
            } catch (t: Throwable) {
                lastError = t
            }
        }
        val ss = socket ?: throw IllegalStateException("无法绑定局域网端口 (${lastError?.message})")
        serverSocket = ss
        val srvScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = srvScope
        acceptJob = srvScope.launch {
            Log.i(TAG, "LAN Config HTTP Server started on port $boundPort")
            while (isActive && !ss.isClosed) {
                val client = try {
                    ss.accept()
                } catch (_: Throwable) {
                    break
                }
                launch { handleClient(client) }
            }
        }
        return boundPort
    }

    @Synchronized
    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        scope?.cancel()
        scope = null
        boundPort = 0
        Log.i(TAG, "LAN Config HTTP Server stopped")
    }

    private suspend fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream(), 16 * 1024)
            val output = socket.getOutputStream()

            val request = readHttpRequest(input) ?: return
            val response = if (request.method.equals("OPTIONS", ignoreCase = true)) {
                LanHttpResponse(statusCode = 204, statusText = "No Content")
            } else {
                try {
                    handler(request)
                } catch (t: Throwable) {
                    Log.w(TAG, "Handler error on ${request.method} ${request.path}", t)
                    val msg = (t.message ?: "服务内部错误").replace("\"", "\\\"")
                    LanHttpResponse.json("""{"ok":false,"error":"$msg"}""", 500, "Internal Server Error")
                }
            }
            writeHttpResponse(output, response)
        } catch (_: Throwable) {
            // 客户端主动断开或超时，忽略
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun readHttpRequest(input: BufferedInputStream): LanHttpRequest? {
        val requestLine = readLineCrlf(input) ?: return null
        if (requestLine.isBlank()) return null
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0].uppercase(Locale.ROOT)
        val rawTarget = parts[1]

        val path = rawTarget.substringBefore('?')
        val queryString = rawTarget.substringAfter('?', "")
        val queryParams = parseQueryParams(queryString)

        val headers = LinkedHashMap<String, String>()
        var headerCount = 0
        while (headerCount < 64) {
            val line = readLineCrlf(input) ?: break
            if (line.isEmpty()) break
            val sep = line.indexOf(':')
            if (sep > 0) {
                val key = line.substring(0, sep).trim().lowercase(Locale.ROOT)
                val value = line.substring(sep + 1).trim()
                headers[key] = value
            }
            headerCount++
        }

        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_BODY_BYTES) ?: 0
        val body = if (contentLength > 0) {
            val buf = ByteArray(contentLength)
            var readTotal = 0
            while (readTotal < contentLength) {
                val n = input.read(buf, readTotal, contentLength - readTotal)
                if (n <= 0) break
                readTotal += n
            }
            String(buf, 0, readTotal, Charsets.UTF_8)
        } else ""

        return LanHttpRequest(
            method = method,
            path = path,
            queryParams = queryParams,
            headers = headers,
            body = body,
        )
    }

    private fun readLineCrlf(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream(128)
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
            if (out.size() > 16 * 1024) break
            b = input.read()
        }
        return out.toString("UTF-8")
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        query.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx >= 0) {
                val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrDefault(pair.substring(0, idx))
                val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault(pair.substring(idx + 1))
                map[k] = v
            } else {
                val k = runCatching { URLDecoder.decode(pair, "UTF-8") }.getOrDefault(pair)
                map[k] = ""
            }
        }
        return map
    }

    private fun writeHttpResponse(output: OutputStream, response: LanHttpResponse) {
        val sb = StringBuilder(256)
        sb.append("HTTP/1.1 ").append(response.statusCode).append(' ').append(response.statusText).append("\r\n")
        sb.append("Content-Type: ").append(response.contentType).append("\r\n")
        sb.append("Content-Length: ").append(response.bodyBytes.size).append("\r\n")
        sb.append("Cache-Control: no-store, no-cache, must-revalidate\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
        sb.append("Access-Control-Allow-Headers: Content-Type, X-Config-Pin\r\n")
        sb.append("Connection: close\r\n")
        response.extraHeaders.forEach { (k, v) ->
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.UTF_8))
        if (response.bodyBytes.isNotEmpty()) {
            output.write(response.bodyBytes)
        }
        output.flush()
    }
}
