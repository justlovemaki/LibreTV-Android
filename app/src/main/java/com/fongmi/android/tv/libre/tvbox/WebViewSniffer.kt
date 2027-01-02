package com.fongmi.android.tv.libre.tvbox

import android.annotation.SuppressLint
import android.content.Context
import android.net.http.SslError
import android.util.Log
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.github.catvod.crawler.Spider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * TVBox 无头 WebView 视频流嗅探器（用于处理 `playerContent` 返回 `parse=1` 的网页解析线路）：
 * - 在主线程创建离屏 WebView 加载目标网页，禁用图片加载以加速解析；
 * - 通过 `shouldInterceptRequest` 监听所有子资源与 iframe 请求，命中真实视频流后立即中止加载并返回 URL + 请求头 + Cookie；
 * - 兼容爬虫自带的 `manualVideoCheck()` / `isVideoFormat(url)` 与 `click` 触发脚本。
 */
class WebViewSniffer(
    private val appContext: Context,
) {
    companion object {
        private const val TAG = "TVBox-Sniffer"
        private const val DEFAULT_TIMEOUT_MS = 12_000L
        private const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        private val EXCLUDED_EXTENSIONS = listOf(
            ".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".ico",
            ".woff", ".woff2", ".ttf", ".otf", ".eot", ".map", ".txt", ".vtt", ".srt",
            ".html", ".htm", ".shtml", ".jsp", ".asp", ".aspx",
        )

        private val DIRECT_MEDIA_EXTENSIONS = listOf(
            ".m3u8", ".mp4", ".flv", ".mkv", ".webm", ".mpd", ".m4v", ".mov", ".ts",
        )

        private val IGNORED_HOST_KEYWORDS = listOf(
            "google-analytics", "googletagmanager", "doubleclick", "googlesyndication",
            "baidu.com/hm", "cnzz.com", "umeng.com", "sentry.io", "favicon",
        )

        private val MEDIA_PATH_REGEX = Regex(
            """(?i)(\.(m3u8|mp4|flv|mkv|webm|mpd|m4v|mov)(\?|$|#)|/hls/|/m3u8/|/videoplayback|mime=video)""",
        )

        fun isLikelyMediaUrl(rawUrl: String): Boolean {
            val url = rawUrl.trim()
            if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
            val lower = url.lowercase()
            if (IGNORED_HOST_KEYWORDS.any { lower.contains(it) }) return false

            val pathPart = lower.substringBefore('?').substringBefore('#')
            // 排除以静态网页/资源扩展名结尾的 URL（即使 query 参数里带了 ?url=xxx.m3u8 也不误判）
            if (EXCLUDED_EXTENSIONS.any { pathPart.endsWith(it) }) return false

            // 排除单一片段 .ts（HLS 分片不应替代主 m3u8；但如果确实只有 .ts 也仅放行明确非分片或由 m3u8 优先）
            if (pathPart.endsWith(".ts")) return false

            if (DIRECT_MEDIA_EXTENSIONS.any { pathPart.endsWith(it) }) return true
            if (MEDIA_PATH_REGEX.containsMatchIn(lower)) {
                // 避免把外层解析页 `https://jx.com/?url=https://a.com/1.m3u8` 误判为直链
                val query = lower.substringAfter('?', "")
                if (query.contains("http://") || query.contains("https://") || query.contains("http%3a") || query.contains("https%3a")) {
                    return false
                }
                return true
            }
            return false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun sniff(
        pageUrl: String,
        headers: Map<String, String> = emptyMap(),
        clickJs: String? = null,
        spider: Spider? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): ResolvedPlayMedia? {
        val targetUrl = pageUrl.trim()
        if (!targetUrl.startsWith("http://", true) && !targetUrl.startsWith("https://", true)) {
            return null
        }

        val manualCheck = runCatching { spider?.manualVideoCheck() == true }.getOrDefault(false)
        val resultDeferred = CompletableDeferred<ResolvedPlayMedia>()
        val finished = AtomicBoolean(false)
        var webView: WebView? = null

        fun tryComplete(mediaUrl: String, reqHeaders: Map<String, String>) {
            if (!finished.compareAndSet(false, true)) return
            val merged = LinkedHashMap<String, String>()
            // 1. 保留爬虫传入的基础请求头
            headers.forEach { (k, v) -> if (v.isNotBlank()) merged[k] = v }
            // 2. 合并 WebView 实际发出的请求头（Referer / Origin / User-Agent 等）
            reqHeaders.forEach { (k, v) ->
                if (v.isNotBlank() && (
                        k.equals("Referer", true) ||
                        k.equals("Origin", true) ||
                        k.equals("User-Agent", true) ||
                        k.equals("Cookie", true) ||
                        k.equals("Authorization", true)
                    )
                ) {
                    merged[k] = v
                }
            }
            // 3. 补充 WebView CookieManager 中该域名的 Cookie
            if (merged.keys.none { it.equals("Cookie", true) }) {
                val cookie = runCatching { CookieManager.getInstance().getCookie(mediaUrl) }.getOrNull()
                if (!cookie.isNullOrBlank()) {
                    merged["Cookie"] = cookie
                }
            }
            // 4. 若无 Referer，默认补目标嗅探页作为 Referer
            if (merged.keys.none { it.equals("Referer", true) }) {
                merged["Referer"] = targetUrl
            }
            Log.i(TAG, "Sniffed media url=${mediaUrl.take(140)} headers=${merged.keys}")
            resultDeferred.complete(ResolvedPlayMedia(url = mediaUrl, headers = merged))
        }

        fun matchesMedia(candidateUrl: String): Boolean {
            if (candidateUrl.equals(targetUrl, ignoreCase = true)) return false
            if (manualCheck && spider != null) {
                val spiderAccepted = runCatching { spider.isVideoFormat(candidateUrl) }.getOrDefault(false)
                if (spiderAccepted) return true
            }
            return isLikelyMediaUrl(candidateUrl)
        }

        try {
            withContext(Dispatchers.Main.immediate) {
                val wv = WebView(appContext)
                webView = wv
                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    blockNetworkImage = true
                    loadsImagesAutomatically = false
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    val customUa = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
                    userAgentString = customUa?.takeIf { it.isNotBlank() } ?: DEFAULT_UA
                }

                runCatching {
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(wv, true)
                    val initCookie = headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value
                    if (!initCookie.isNullOrBlank()) {
                        cm.setCookie(targetUrl, initCookie)
                    }
                }

                wv.webChromeClient = WebChromeClient()
                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString()?.trim().orEmpty()
                        if (reqUrl.isEmpty() || finished.get()) {
                            return super.shouldInterceptRequest(view, request)
                        }
                        if (matchesMedia(reqUrl)) {
                            tryComplete(reqUrl, request?.requestHeaders.orEmpty())
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (finished.get() || view == null) return
                        // 执行爬虫声明的 click 触发脚本（部分站点需点击播放按钮才发起视频流请求）
                        if (!clickJs.isNullOrBlank()) {
                            runCatching { view.evaluateJavascript(clickJs, null) }
                        }
                        // 兜底检查 DOM 中的 <video>/<source> 静态直链
                        val domProbeJs = """
                            (function(){
                                try {
                                    var v = document.querySelector('video');
                                    if (v) {
                                        if (v.currentSrc && v.currentSrc.indexOf('http') === 0) return v.currentSrc;
                                        if (v.src && v.src.indexOf('http') === 0) return v.src;
                                        var s = v.querySelector('source');
                                        if (s && s.src && s.src.indexOf('http') === 0) return s.src;
                                        try { v.play(); } catch(e) {}
                                    }
                                } catch(e) {}
                                return '';
                            })();
                        """.trimIndent()
                        runCatching {
                            view.evaluateJavascript(domProbeJs) { raw ->
                                if (finished.get() || raw.isNullOrBlank()) return@evaluateJavascript
                                val candidate = raw.trim().trim('"').replace("\\/", "/")
                                if (candidate.isNotBlank() && matchesMedia(candidate)) {
                                    tryComplete(candidate, emptyMap())
                                }
                            }
                        }
                    }

                    @SuppressLint("WebViewClientOnReceivedSslError")
                    override fun onReceivedSslError(
                        view: WebView?,
                        handler: SslErrorHandler?,
                        error: SslError?,
                    ) {
                        handler?.proceed()
                    }
                }

                Log.i(TAG, "Start WebView sniff url=${targetUrl.take(140)}")
                if (headers.isNotEmpty()) {
                    wv.loadUrl(targetUrl, headers)
                } else {
                    wv.loadUrl(targetUrl)
                }
            }

            return withTimeoutOrNull(timeoutMs) {
                resultDeferred.await()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "WebView sniff failed for ${targetUrl.take(120)}: ${t.message}")
            return null
        } finally {
            finished.set(true)
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                webView?.let { wv ->
                    runCatching { wv.stopLoading() }
                    runCatching { wv.loadUrl("about:blank") }
                    runCatching { wv.clearHistory() }
                    runCatching { wv.removeAllViews() }
                    runCatching { wv.destroy() }
                }
                webView = null
            }
        }
    }
}
