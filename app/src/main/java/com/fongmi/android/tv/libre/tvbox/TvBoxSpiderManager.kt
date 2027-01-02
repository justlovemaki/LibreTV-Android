package com.fongmi.android.tv.libre.tvbox

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.CookieManager
import android.widget.Toast
import com.github.catvod.crawler.Spider
import com.fongmi.android.tv.libre.data.config.AppEndpoints
import com.fongmi.android.tv.libre.data.local.CrashLogStore
import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.SourceConfig
import com.fongmi.android.tv.libre.data.model.VideoDetail
import com.fongmi.android.tv.libre.data.model.VodSourceHealthOutcome
import com.fongmi.android.tv.libre.data.remote.M3uAndCmsParser
import dalvik.system.DexClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.lang.reflect.Method
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class ResolvedPlayMedia(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
)

/** 标识 TVBox 爬虫正在弹出网盘授权二维码/等待用户扫码，此时不得标记片源失效或自动切源 */
class TvBoxAuthPendingException(message: String = "请完成网盘扫码授权") : IllegalStateException(message)

/**
 * TVBox `type=3` CatVod 爬虫运行时管理器（Phase 1 最小兼容内核）：
 * - 按 MD5 缓存下载 `spider.jar`（自动剥离伪装图片头，Android 14+ 严格只读加载）；
 * - 加载后自动初始化本地 127.0.0.1:9978 代理并调用 `Init.init(appContext)`；
 * - 兼容标准直载 (`com.github.catvod.spider.<Name>`) 与 Guard 壳 (`Init.getSpider(...)`) 两种模式；
 * - 所有第三方 DEX 调用均带超时与强 `Throwable` 隔离，单爬虫异常不会影响主 App 稳定性。
 */
class TvBoxSpiderManager(
    context: Context,
    baseHttpClient: OkHttpClient,
    private val isMainWindowFocused: () -> Boolean = { true },
    private val windowFocusLostSeq: () -> Long = { 0L },
) {
    companion object {
        private const val TAG = "TVBox-Runtime"
        private const val JAR_DIR = "tvbox_spiders"
        private const val DEX_OPT_DIR = "tvbox_dex_opt_v2"
        private const val PAN_AUTH_PREFS = "libretv_pan_auth_prefs"
        private const val KEY_AUTHORIZED_FAMILIES = "authorized_cloud_families"
        private val mainLooperGuardInstalled = AtomicBoolean(false)
        @Volatile
        private var lastMainCrashToastMs: Long = 0L

        internal fun hasCatVodSpiderFrame(throwable: Throwable): Boolean {
            var current: Throwable? = throwable
            var depth = 0
            while (current != null && depth < 8) {
                if (current.stackTrace.any { it.className.startsWith("com.github.catvod.") }) {
                    return true
                }
                current = current.cause
                depth++
            }
            return false
        }

        internal fun isIsolatedCatVodMainCrash(throwable: Throwable): Boolean {
            var hasCatVod = false
            var current: Throwable? = throwable
            var depth = 0
            while (current != null && depth < 8) {
                val trace = current.stackTrace
                if (trace.any { it.className.startsWith("androidx.compose.") }) {
                    return false
                }
                if (trace.any { it.className.startsWith("com.github.catvod.") }) {
                    hasCatVod = true
                }
                current = current.cause
                depth++
            }
            return hasCatVod
        }

        // 缓存 TVBox 图片 URL 附带的 @User-Agent / @Cookie / @Referer 请求头（供 Coil OkHttp 拦截器读取）
        private val imageHeaderCache = object : LinkedHashMap<String, Map<String, String>>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, String>>?): Boolean = size > 512
        }
        private val tvboxHeaderSplitRegex = Regex("""@(?=(?:User-Agent|Referer|Cookie|Origin|Accept|Host|Authorization)=)""", RegexOption.IGNORE_CASE)

        /** 剥离 TVBox 图片地址中的 `@User-Agent=...@Cookie=...` 请求头后缀，返回纯净 URL 并缓存对应请求头 */
        fun extractAndRegisterImageHeaders(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (!trimmed.contains('@') || !tvboxHeaderSplitRegex.containsMatchIn(trimmed)) return trimmed
            val parts = tvboxHeaderSplitRegex.split(trimmed)
            val cleanUrl = parts.firstOrNull()?.trim().orEmpty()
            if (cleanUrl.isEmpty()) return trimmed
            val headers = LinkedHashMap<String, String>()
            for (i in 1 until parts.size) {
                val seg = parts[i]
                val eq = seg.indexOf('=')
                if (eq > 0) {
                    val k = seg.substring(0, eq).trim()
                    val v = seg.substring(eq + 1).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) headers[k] = v
                }
            }
            if (headers.isNotEmpty()) {
                synchronized(imageHeaderCache) {
                    imageHeaderCache[cleanUrl] = headers
                }
            }
            return cleanUrl
        }

        fun lookupImageHeaders(cleanUrl: String): Map<String, String> {
            synchronized(imageHeaderCache) {
                return imageHeaderCache[cleanUrl].orEmpty()
            }
        }

        // 网盘线路/站点精准识别规则（兼容饭太硬/肥猫/王二小常见网盘别名如 夸父/白渡/度娘/优西/阿狸/天意 及 UC4K/BD4K/115原画 等）
        private val CLOUD_DRIVE_PATTERNS: List<Pair<String, Regex>> = listOf(
            "quark" to Regex("""夸克|夸父|夸盘|(?i)quark|(?i)(?<![a-z])kk(?![a-z])"""),
            "uc" to Regex("""(?i)(?<![a-z])uc(?![a-z])|优视|优熙|优西|优盘"""),
            "ali" to Regex("""阿里|阿狸|阿理|(?i)alipan|(?i)aliyundrive|(?i)(?<![a-z])ali(?![a-z])"""),
            "baidu" to Regex("""百度|白度|白渡|百渡|摆渡|度盘|度娘|(?i)baidu|(?i)bdpan|(?i)(?<![a-z])bd(?![a-z])"""),
            "tianyi" to Regex("""天翼|天意|天一|(?i)tianyi|(?i)cloud189|(?<!\d)189(?!(?:\d{2,}))"""),
            "pan115" to Regex("""(?<!\d)115(?!(?:\d{2,}))|一一五"""),
            "pan123" to Regex("""(?<!\d)123(?!(?:\d{2,}))|(?i)pan123"""),
            "xunlei" to Regex("""迅雷|汛雷|雷盘|(?i)xunlei|(?i)xlpan"""),
            "yidong" to Regex("""移动云|移动盘|和彩云|彩云|(?i)caiyun|(?<!\d)139(?!(?:\d{2,}))"""),
            "pikpak" to Regex("""(?i)pikpak"""),
            "generic_pan" to Regex("""网盘|云盘|盘搜|四盘|三盘|双盘|多盘|原画盘|极速盘"""),
        )

        private val CLOUD_SITE_API_REGEX = Regex(
            """(?i)(wogg|mogg|muou|labi|zhizhen|huban|ouge|erxiao|shandian|duoduo|xiaomi|yiso|dovx|paper|seedhub|seed|pansou|pansearch|yunpan|leijing|haimian|nanfeng|panta|quark|alipan|aliyun|baidu|tianyi|xunlei|pikpak|pan115|pan123|cloud189|(^|_)uc($|_)|drive|pan$)"""
        )
        private val CLOUD_SITE_NAME_REGEX = Regex(
            """玩偶|木偶|蜡笔|虎斑|闪电|至臻|欧歌|二小|雷鲸|海绵|南风|盘Ta|小纸条|小米盘|多多盘|盘搜|网盘|云盘|四盘|三盘|双盘|多盘|单盘|夸克|夸父|阿里|阿狸|百度|白渡|度盘|天翼|迅雷|移动云|彩云|(?<!\d)(115|123|189)(?!\d)|(?i)(?<![a-z])uc(?![a-z])|(?i)pikpak"""
        )

        fun detectCloudDriveFamily(text: String?): String? {
            val s = text?.trim().orEmpty()
            if (s.isEmpty()) return null
            for ((family, regex) in CLOUD_DRIVE_PATTERNS) {
                if (regex.containsMatchIn(s)) return family
            }
            return null
        }

        fun cloudDriveDisplayName(family: String): String = when (family) {
            "quark" -> "夸克"
            "uc" -> "UC"
            "ali" -> "阿里"
            "baidu" -> "百度"
            "tianyi" -> "天翼"
            "pan115" -> "115"
            "pan123" -> "123"
            "xunlei" -> "迅雷"
            "yidong" -> "移动云"
            "pikpak" -> "PikPak"
            else -> "网盘"
        }

        /** 根据站点类名与名称预判是否为网盘类爬虫（免登直采爬虫如南瓜/金牌/厂长/瓜子/低端等返回 false） */
        fun looksLikeCloudDriveSite(source: SourceConfig): Boolean {
            if (!source.isSpider) return false
            val api = source.spiderApi.orEmpty().removePrefix("csp_")
            if (api.isNotBlank() && CLOUD_SITE_API_REGEX.containsMatchIn(api)) return true
            if (source.name.isNotBlank() && CLOUD_SITE_NAME_REGEX.containsMatchIn(source.name)) return true
            return false
        }

        /**
         * 判断站点或线路是否可能弹出网盘扫码授权框：
         * 非网盘爬虫（如 csp_GM / .py / .js）在内部打开 WebView 时也会短暂抢占 Activity 焦点，绝不能误判为网盘扫码。
         */
        fun mayTriggerCloudAuthDialog(source: SourceConfig?, flag: String? = null): Boolean {
            if (source == null) return detectCloudDriveFamily(flag) != null
            if (!source.isSpider) return false
            if (source.isPySpider || source.isJsSpider) return false
            if (source.spiderApi.equals("csp_GM", ignoreCase = true)) return false
            return looksLikeCloudDriveSite(source) || detectCloudDriveFamily(flag) != null
        }
    }

    private val appContext: Context = context.applicationContext

    private val jarHttpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private data class LoadedJar(
        val spec: String,
        val classLoader: DexClassLoader,
        val initClass: Class<*>?,
        val getSpiderMethod: Method?,
        val proxyMethod: Method?,
    )

    private val spiderHostParentClassLoader: ClassLoader = SpiderHostFilterClassLoader(appContext.classLoader)

    /**
     * 隔离第三方 spider.jar 与 Kotlin 宿主特有库（kotlinx.coroutines / kotlin.coroutines / compose 等）的命名空间冲突：
     * 部分基于纯 Java 宿主（FongMi TV）做 R8 混淆的 spider.jar（如 csp_GM）内部把 Continuation 混淆为自定义类，
     * 若双亲委派直接命中宿主的 kotlinx.coroutines.AbstractCoroutine，ART 字节码校验器会判定类型不兼容并抛 VerifyError 拒绝加载。
     */
    private class SpiderHostFilterClassLoader(parent: ClassLoader) : ClassLoader(parent) {
        private val blockedPrefixes = arrayOf(
            "kotlinx.coroutines.",
            "kotlin.coroutines.",
            "kotlinx.serialization.",
            "androidx.compose.",
        )

        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            for (prefix in blockedPrefixes) {
                if (name.startsWith(prefix)) {
                    throw ClassNotFoundException("Isolated host class for spider DEX: $name")
                }
            }
            return super.loadClass(name, resolve)
        }
    }

    private val jarCache = ConcurrentHashMap<String, LoadedJar>()
    private val jarLocks = ConcurrentHashMap<String, Any>()
    private val spiderCache = ConcurrentHashMap<String, Spider>()
    private val spiderBySiteKey = ConcurrentHashMap<String, Spider>()
    private val spiderLocks = ConcurrentHashMap<String, Any>()
    @Volatile
    private var activeScriptSpiderKey: String? = null

    init {
        installSpiderThreadCrashGuard()
        installSpiderMainLooperCrashGuard()
    }

    /**
     * 隔离第三方 spider.jar 自建后台线程中抛出的未捕获异常/LinkageError，
     * 仅拦截非主线程且调用栈源自 `com.github.catvod.` 的异常，避免单爬虫拖垮整个宿主进程。
     */
    private fun installSpiderThreadCrashGuard() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is SpiderBackgroundCrashGuard) return
        Thread.setDefaultUncaughtExceptionHandler(SpiderBackgroundCrashGuard(previous))
    }

    /**
     * 主线程第三方爬虫异常隔离护盾：
     * 仅拦截调用栈源自 `com.github.catvod.` 且不包含宿主 Compose UI 帧的未捕获异常（如极少数魔改 spider.jar
     * 在主线程 Handler.post 中调用了宿主未打包的冷门三方库触发 NoClassDefFoundError / LinkageError），
     * 弹出简短提示而不拖垮整个 App；宿主自身异常一律原样抛出，绝不掩盖。
     */
    private fun installSpiderMainLooperCrashGuard() {
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull() ?: return
        if (!mainLooperGuardInstalled.compareAndSet(false, true)) return
        Handler(mainLooper).post {
            while (true) {
                try {
                    Looper.loop()
                    break
                } catch (t: Throwable) {
                    if (isIsolatedCatVodMainCrash(t)) {
                        Log.e(TAG, "Swallowed uncaught spider main-thread crash", t)
                        CrashLogStore.record(threadName = "main", throwable = t, intercepted = true)
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastMainCrashToastMs >= 3_000L) {
                            lastMainCrashToastMs = now
                            runCatching {
                                Toast.makeText(
                                    appContext,
                                    "该 TVBox 爬虫组件不兼容（已自动拦截闪退）",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    } else {
                        throw t
                    }
                }
            }
        }
    }

    private class SpiderBackgroundCrashGuard(
        private val delegate: Thread.UncaughtExceptionHandler?,
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, throwable: Throwable) {
            val isMainThread = thread === runCatching { Looper.getMainLooper()?.thread }.getOrNull()
            if (!isMainThread && hasCatVodSpiderFrame(throwable)) {
                Log.e(TAG, "Swallowed uncaught spider background crash on ${thread.name}", throwable)
                CrashLogStore.record(threadName = thread.name, throwable = throwable, intercepted = true)
                return
            }
            delegate?.uncaughtException(thread, throwable)
        }
    }
    private val detailCache = ConcurrentHashMap<String, Pair<Long, VideoDetail>>()
    private val detailCacheTtlMs = 10 * 60 * 1000L
    // 运行时动态记录实际弹过扫码窗的片源与具体线路（含同前缀族）
    private val authRequiredSourceKeys = ConcurrentHashMap.newKeySet<String>()
    private val authRequiredRouteKeys = ConcurrentHashMap.newKeySet<String>()
    // 持久化记忆用户已成功起播/授权过的网盘家族（如 quark / uc），重启后自动复用，测速时放行已授权网盘并跳过未授权网盘
    private val panAuthPrefs by lazy {
        appContext.getSharedPreferences(PAN_AUTH_PREFS, Context.MODE_PRIVATE)
    }
    private val authorizedCloudFamilies: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply {
        runCatching {
            panAuthPrefs.getStringSet(KEY_AUTHORIZED_FAMILIES, emptySet())?.let(::addAll)
        }
    }

    fun isWindowFocusedNow(): Boolean = isMainWindowFocused()

    fun isCloudDriveAuthorized(family: String): Boolean = authorizedCloudFamilies.contains(family)

    fun hasAnyAuthorizedCloudDrive(): Boolean = authorizedCloudFamilies.isNotEmpty()

    fun getAuthorizedCloudFamilies(): Set<String> = authorizedCloudFamilies.toSet()

    fun markCloudDriveAuthorized(family: String) {
        if (family.isBlank() || family == "generic_pan") return
        if (authorizedCloudFamilies.add(family)) {
            persistAuthorizedCloudFamilies()
            Log.i(TAG, "Persisted authorized cloud drive family: $family (all=$authorizedCloudFamilies)")
        }
    }

    fun markCloudDriveAuthorizedFromFlag(flag: String?) {
        val family = detectCloudDriveFamily(flag) ?: return
        markCloudDriveAuthorized(family)
    }

    fun markCloudDriveUnauthorizedFromFlag(flag: String?) {
        val family = detectCloudDriveFamily(flag) ?: return
        if (authorizedCloudFamilies.remove(family)) {
            persistAuthorizedCloudFamilies()
            Log.i(TAG, "Revoked expired cloud drive family: $family (remaining=$authorizedCloudFamilies)")
        }
    }

    private fun persistAuthorizedCloudFamilies() {
        runCatching {
            panAuthPrefs.edit().putStringSet(KEY_AUTHORIZED_FAMILIES, authorizedCloudFamilies.toSet()).apply()
        }
    }

    /**
     * 判断某个 TVBox 爬虫源能否安全参与自动/并发测速而不弹扫码窗：
     * - 非网盘免登爬虫：直接放行；
     * - 网盘类爬虫：仅当用户已授权过至少一个网盘家族时放行（具体测速时仍只测已授权网盘线路）。
     */
    fun canProbeSpiderSource(source: SourceConfig): Boolean {
        if (!source.isSpider) return true
        if (isSourceAuthRequired(source.key)) return false
        if (!looksLikeCloudDriveSite(source)) return true
        return hasAnyAuthorizedCloudDrive()
    }

    /**
     * 判断爬虫下的某条线路能否安全参与测速/自动选线而不弹扫码窗：
     * - 若站点本身属于网盘类爬虫（如 玩偶/聚剧四盘/木偶等），采用严格白名单：
     *   仅当线路明确命中已授权网盘家族（如夸克）时才放行，哪怕爬虫把百度/UC 起了陌生马甲名也绝不误探；
     * - 若站点属于普通直采爬虫：非网盘线路直接放行，混入的网盘线路同样需属于已授权家族才放行。
     */
    fun canProbeSpiderRoute(source: SourceConfig?, flag: String): Boolean {
        val sourceKey = source?.key.orEmpty()
        if (sourceKey.isNotEmpty() && isRouteAuthRequired(sourceKey, flag)) return false
        val family = detectCloudDriveFamily(flag)
        if (source != null && looksLikeCloudDriveSite(source)) {
            return family != null && family != "generic_pan" && isCloudDriveAuthorized(family)
        }
        if (family == null) return true
        if (family == "generic_pan") return false
        return isCloudDriveAuthorized(family)
    }

    fun canProbeSpiderRoute(sourceKey: String, flag: String): Boolean {
        if (isRouteAuthRequired(sourceKey, flag)) return false
        val family = detectCloudDriveFamily(flag) ?: return true
        if (family == "generic_pan") return false
        return isCloudDriveAuthorized(family)
    }

    /** 关闭 TVBox 爬虫内置弹幕开关（弹幕统一由 App 原生引擎负责，避免爬虫在后台空跑） */
    private fun disableSpiderDanmakuPreference() {
        runCatching {
            val prefs = appContext.getSharedPreferences("${appContext.packageName}_preferences", Context.MODE_PRIVATE)
            prefs.edit().putBoolean("danmu_load", false).apply()
        }
    }

    fun isSourceAuthRequired(sourceKey: String): Boolean = authRequiredSourceKeys.contains(sourceKey)

    fun isRouteAuthRequired(sourceKey: String, flag: String): Boolean {
        if (authRequiredRouteKeys.contains("$sourceKey|$flag")) return true
        val stem = routeStem(flag)
        return stem.length >= 2 && authRequiredRouteKeys.contains("$sourceKey|stem:$stem")
    }

    fun markSourceAuthRequired(sourceKey: String) {
        if (sourceKey.isNotBlank()) authRequiredSourceKeys.add(sourceKey)
    }

    fun markRouteAuthRequired(sourceKey: String, flag: String) {
        if (sourceKey.isNotBlank() && flag.isNotBlank()) {
            authRequiredRouteKeys.add("$sourceKey|$flag")
            val stem = routeStem(flag)
            if (stem.length >= 2) {
                authRequiredRouteKeys.add("$sourceKey|stem:$stem")
            }
        }
    }

    fun clearRouteAuthRequired(sourceKey: String, flag: String) {
        authRequiredSourceKeys.remove(sourceKey)
        if (flag.isNotBlank()) {
            authRequiredRouteKeys.remove("$sourceKey|$flag")
            val stem = routeStem(flag)
            if (stem.length >= 2) {
                authRequiredRouteKeys.remove("$sourceKey|stem:$stem")
            }
        }
    }

    fun routeStem(flag: String): String {
        val cleaned = flag.trim().replace(Regex("[0-9\\s._\\-()（）]+$"), "")
        return cleaned.take(2).lowercase()
    }

    @Volatile
    private var activeJarSpec: String? = null

    private val proxyServer = LocalSpiderProxyServer(
        onProxyRequest = { params -> dispatchLocalProxy(params) },
    )

    private val webViewSniffer = WebViewSniffer(appContext)

    private fun normalizeLocalProxyUrl(rawUrl: String): String {
        val u = rawUrl.trim()
        return if (u.startsWith("proxy://", ignoreCase = true)) {
            val p = proxyServer.ensureStarted()
            "http://127.0.0.1:$p/proxy?" + u.removePrefix("proxy://")
        } else {
            u
        }
    }

    fun release() {
        proxyServer.stop()
        spiderCache.values.forEach { sp -> runCatching { sp.destroy() } }
        spiderCache.clear()
        spiderBySiteKey.clear()
        jarCache.clear()
        detailCache.clear()
    }

    /**
     * 刷新订阅时清理爬虫内存实例与远端脚本磁盘缓存（.py / .js），
     * 保证订阅中脚本内容更新后立即拉取最新版本，不影响已保存的网盘 Cookie 与配置。
     */
    suspend fun invalidateSpiderCache() = withContext(Dispatchers.IO) {
        detailCache.clear()
        spiderCache.values.forEach { sp -> runCatching { sp.destroy() } }
        spiderCache.clear()
        spiderBySiteKey.clear()
        jarCache.clear()
        activeJarSpec = null
        activeScriptSpiderKey = null
        listOf("tvbox_py_spiders", "tvbox_js_spiders").forEach { dirName ->
            runCatching {
                val dir = File(appContext.filesDir, dirName)
                if (dir.exists() && dir.isDirectory) {
                    dir.listFiles()?.forEach { f -> if (f.isFile) f.delete() }
                }
            }
        }
    }

    /**
     * 清理 TVBox 爬虫保存的网盘 Cookie / OAuth 授权文件、SharedPreferences、WebView Cookie 及内存会话，
     * 不影响 LibreTV 自身的片源配置（DataStore）、离线下载与已缓存的 spider.jar。
     * @return 清理的文件与配置项数量
     */
    suspend fun clearCloudDriveCookies(): Int = withContext(Dispatchers.IO) {
        var clearedCount = 0

        // 1. 销毁并清空内存中的爬虫实例与已加载 JAR，避免静态字段继续持有旧 Cookie/Token
        detailCache.clear()
        authRequiredSourceKeys.clear()
        authRequiredRouteKeys.clear()
        authorizedCloudFamilies.clear()
        runCatching { panAuthPrefs.edit().clear().commit() }
        if (spiderCache.isNotEmpty() || jarCache.isNotEmpty()) {
            spiderCache.values.forEach { sp -> runCatching { sp.destroy() } }
            spiderCache.clear()
            jarCache.clear()
            activeJarSpec = null
            clearedCount++
        }

        // 2. 清理 filesDir / cacheDir / externalFilesDir 中网盘爬虫落盘的授权与 Cookie 文件
        val protectedNames = setOf(
            "datastore", "downloads", JAR_DIR, DEX_OPT_DIR, "image_cache",
            "Pizazz", "WebView", "Crash Reports", "profileInstalled",
        )
        val cookieFileRegex = Regex(
            """(^|_|\.)(ali|aliyun|quark|uc|baidu|mybd|pan|115|tianyi|xunlei|cloud|pikpak|wogg|cookie|oauth|token|fid|ck|auth)(_|\.|s|$)""",
            RegexOption.IGNORE_CASE,
        )
        val dirsToScan = listOfNotNull(
            appContext.filesDir,
            appContext.cacheDir,
            runCatching { appContext.getExternalFilesDir(null) }.getOrNull(),
        )
        for (dir in dirsToScan) {
            val children = dir.listFiles() ?: continue
            for (f in children) {
                val name = f.name
                if (name in protectedNames) continue
                if (name.endsWith(".jar", true) || name.endsWith(".so", true) ||
                    name.startsWith("goproxy", true) || name.startsWith("soproxy", true)
                ) continue
                if (f.isFile && cookieFileRegex.containsMatchIn(name)) {
                    if (runCatching { f.delete() }.getOrDefault(false)) {
                        clearedCount++
                    }
                }
            }
        }

        // 3. 清理第三方爬虫写入的 SharedPreferences（实测为 spUtils / ff_sp / <pkg>_preferences 等）
        val knownSpiderPrefs = linkedSetOf(
            "spUtils",
            "ff_sp",
            "${appContext.packageName}_preferences",
            "catvod",
            "tvbox",
            "quark",
            "uc",
            "ali",
            "baidu",
            "pan",
        )
        val sharedPrefsDir = File(appContext.applicationInfo.dataDir, "shared_prefs")
        if (sharedPrefsDir.isDirectory) {
            sharedPrefsDir.listFiles()?.forEach { xml ->
                val baseName = xml.name.removeSuffix(".xml")
                if (xml.name.endsWith(".xml") &&
                    !baseName.equals("WebViewChromiumPrefs", ignoreCase = true) &&
                    !baseName.startsWith("androidx.", ignoreCase = true)
                ) {
                    knownSpiderPrefs.add(baseName)
                }
            }
        }
        for (prefName in knownSpiderPrefs) {
            val prefs = runCatching { appContext.getSharedPreferences(prefName, Context.MODE_PRIVATE) }.getOrNull()
            val hasData = prefs?.all?.isNotEmpty() == true
            if (hasData) {
                prefs?.edit()?.clear()?.commit()
                clearedCount++
            }
            val xmlFile = File(sharedPrefsDir, "$prefName.xml")
            if (xmlFile.exists() && runCatching { xmlFile.delete() }.getOrDefault(false) && !hasData) {
                clearedCount++
            }
        }

        // 4. 清理 WebView CookieManager
        runCatching {
            val cm = CookieManager.getInstance()
            if (cm.hasCookies()) {
                clearedCount++
            }
            cm.removeAllCookies(null)
            cm.flush()
        }

        clearedCount
    }

    private fun dispatchLocalProxy(params: Map<String, String>): Array<Any?>? {
        val doType = params["do"]?.lowercase().orEmpty()
        val reqSiteKey = params["siteKey"]?.trim().orEmpty()

        // 1. 优先路由 Python / QuickJS 爬虫的本地代理（do=py / do=js 或指定 siteKey）
        if (doType == "py" || doType == "js" || (reqSiteKey.isNotEmpty() && spiderBySiteKey.containsKey(reqSiteKey))) {
            val candidates = linkedSetOf<Spider>()
            if (reqSiteKey.isNotEmpty()) {
                spiderBySiteKey[reqSiteKey]?.let(candidates::add)
            }
            activeScriptSpiderKey?.let { spiderBySiteKey[it] }?.let { sp ->
                if ((doType == "py" && sp is PySpider) || (doType == "js" && sp is JsSpider) || doType.isEmpty()) {
                    candidates.add(sp)
                }
            }
            spiderBySiteKey.values.forEach { sp ->
                if ((doType == "py" && sp is PySpider) || (doType == "js" && sp is JsSpider)) {
                    candidates.add(sp)
                }
            }
            for (sp in candidates) {
                try {
                    val res = sp.proxy(LinkedHashMap(params))
                    if (res != null && res.size >= 3) return res
                } catch (t: Throwable) {
                    Log.w(TAG, "Script spider proxy failed (${sp.javaClass.simpleName}): ${t.message}")
                }
            }
        }

        // 2. 路由给当前活跃 JAR 的 Proxy.proxy(params)，失败再遍历其他已加载 JAR
        val orderedJars = buildList {
            activeJarSpec?.let { jarCache[it]?.let(::add) }
            jarCache.values.forEach { if (it.spec != activeJarSpec) add(it) }
        }
        for (jar in orderedJars) {
            val pm = jar.proxyMethod ?: continue
            try {
                @Suppress("UNCHECKED_CAST")
                val res = pm.invoke(null, params) as? Array<Any?>
                if (res != null && res.size >= 3) return res
            } catch (t: Throwable) {
                Log.w(TAG, "Proxy.proxy failed for ${jar.spec}: ${t.message}")
            }
        }
        return null
    }

    private fun parseSpiderSpec(spec: String): Pair<String, String?> {
        val parts = spec.trim().split(';')
        val url = parts.firstOrNull()?.trim().orEmpty()
        var md5: String? = null
        val md5Idx = parts.indexOfFirst { it.equals("md5", ignoreCase = true) }
        if (md5Idx >= 0 && md5Idx + 1 < parts.size) {
            md5 = parts[md5Idx + 1].trim().lowercase().takeIf { it.length == 32 }
        }
        return url to md5
    }

    private fun ensureJarLoaded(spiderSpec: String): LoadedJar {
        val normalizedSpec = spiderSpec.trim()
        jarCache[normalizedSpec]?.let {
            activeJarSpec = normalizedSpec
            return it
        }
        val lock = jarLocks.getOrPut(normalizedSpec) { Any() }
        synchronized(lock) {
            jarCache[normalizedSpec]?.let {
                activeJarSpec = normalizedSpec
                return it
            }

            // 必须在 Init.init 之前启动本地回环代理（肥猫等爬虫初始化时会探测 9978 端口）
            proxyServer.ensureStarted()
            disableSpiderDanmakuPreference()

            val (jarUrl, expectedMd5) = parseSpiderSpec(normalizedSpec)
            require(jarUrl.startsWith("http://", true) || jarUrl.startsWith("https://", true)) {
                "无效的 TVBox spider 地址"
            }

            val jarDir = File(appContext.filesDir, JAR_DIR).apply { if (!exists()) mkdirs() }
            val optDir = File(appContext.codeCacheDir, DEX_OPT_DIR).apply { if (!exists()) mkdirs() }
            val fileKey = expectedMd5 ?: sha256Short(jarUrl)
            val jarFile = File(jarDir, "$fileKey.jar")

            val needDownload = !jarFile.exists() || jarFile.length() < 128L ||
                (expectedMd5 != null && !md5Hex(jarFile).equals(expectedMd5, ignoreCase = true))

            if (needDownload) {
                val req = Request.Builder()
                    .url(jarUrl)
                    .header("User-Agent", AppEndpoints.TVBOX_USER_AGENT)
                    .get()
                    .build()
                val rawBytes = jarHttpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) error("下载 spider.jar 失败 (HTTP ${res.code})")
                    res.body?.bytes() ?: error("spider.jar 响应为空")
                }
                val zipBytes = extractZipPayload(rawBytes)
                    ?: error("spider.jar 不是有效的 ZIP/DEX 文件")
                val tmp = File(jarDir, "$fileKey.tmp")
                if (tmp.exists()) tmp.delete()
                tmp.writeBytes(zipBytes)
                if (jarFile.exists()) {
                    jarFile.setWritable(true, true)
                    jarFile.delete()
                }
                if (!tmp.renameTo(jarFile)) {
                    jarFile.writeBytes(zipBytes)
                    tmp.delete()
                }
            }

            // Android 14+ (API 34+) 强制要求动态加载的 DEX/JAR 文件为只读，否则抛 SecurityException
            jarFile.setWritable(false, false)
            jarFile.setReadOnly()

            val classLoader = DexClassLoader(
                jarFile.absolutePath,
                optDir.absolutePath,
                null,
                spiderHostParentClassLoader,
            )

            val initClass = runCatching { classLoader.loadClass("com.github.catvod.spider.Init") }.getOrNull()
            if (initClass != null) {
                try {
                    val initMethod = initClass.getMethod("init", Context::class.java)
                    initMethod.invoke(null, appContext)
                } catch (t: Throwable) {
                    Log.w(TAG, "Init.init failed for $jarUrl: ${t.cause?.message ?: t.message}")
                }
            }

            val getSpiderMethod = initClass?.let { cls ->
                runCatching { cls.getMethod("getSpider", String::class.java) }.getOrNull()
            }
            val proxyMethod = runCatching {
                val proxyCls = classLoader.loadClass("com.github.catvod.spider.Proxy")
                proxyCls.getMethod("proxy", Map::class.java)
            }.getOrNull()

            val loaded = LoadedJar(
                spec = normalizedSpec,
                classLoader = classLoader,
                initClass = initClass,
                getSpiderMethod = getSpiderMethod,
                proxyMethod = proxyMethod,
            )
            jarCache[normalizedSpec] = loaded
            activeJarSpec = normalizedSpec
            return loaded
        }
    }

    private fun getOrCreateSpider(source: SourceConfig): Spider {
        val rawApi = source.spiderApi?.takeIf { it.isNotBlank() }
            ?: source.url.removePrefix("tvbox://").substringBefore('#').substringBefore('?')
        val ext = source.ext.orEmpty()

        // 1. Python (.py) 爬虫分支（Chaquopy 运行时）
        if (source.isPySpider) {
            val scriptUrl = when {
                rawApi.startsWith("http", true) -> rawApi
                ext.startsWith("http", true) && ext.substringBefore('?').endsWith(".py", true) -> ext
                else -> rawApi
            }
            val cacheKey = "py|$scriptUrl|$ext"
            spiderCache[cacheKey]?.let {
                spiderBySiteKey[source.key] = it
                activeScriptSpiderKey = source.key
                return it
            }
            val lock = spiderLocks.getOrPut(cacheKey) { Any() }
            synchronized(lock) {
                spiderCache[cacheKey]?.let {
                    spiderBySiteKey[source.key] = it
                    activeScriptSpiderKey = source.key
                    return it
                }
                proxyServer.ensureStarted()
                val pySpider = PySpider(
                    appContext = appContext,
                    httpClient = jarHttpClient,
                    scriptUrl = scriptUrl,
                    siteKey = source.key,
                    proxyPortProvider = { proxyServer.ensureStarted() },
                )
                pySpider.init(appContext, ext)
                spiderCache[cacheKey] = pySpider
                spiderBySiteKey[source.key] = pySpider
                activeScriptSpiderKey = source.key
                return pySpider
            }
        }

        // 2. QuickJS (.js / DRPY2) 爬虫分支
        if (source.isJsSpider) {
            val cacheKey = "js|$rawApi|$ext"
            spiderCache[cacheKey]?.let {
                spiderBySiteKey[source.key] = it
                activeScriptSpiderKey = source.key
                return it
            }
            val lock = spiderLocks.getOrPut(cacheKey) { Any() }
            synchronized(lock) {
                spiderCache[cacheKey]?.let {
                    spiderBySiteKey[source.key] = it
                    activeScriptSpiderKey = source.key
                    return it
                }
                proxyServer.ensureStarted()
                val jsSpider = JsSpider(
                    appContext = appContext,
                    httpClient = jarHttpClient,
                    scriptUrl = rawApi,
                    siteKey = source.key,
                    proxyPortProvider = { proxyServer.ensureStarted() },
                )
                jsSpider.init(appContext, ext)
                spiderCache[cacheKey] = jsSpider
                spiderBySiteKey[source.key] = jsSpider
                activeScriptSpiderKey = source.key
                return jsSpider
            }
        }

        // 3. 标准 Java DEX (spider.jar) 爬虫分支
        val spiderSpec = source.spider?.takeIf { it.isNotBlank() }
            ?: error("缺少 spider.jar 配置")
        val cacheKey = "$spiderSpec|$rawApi|$ext"
        spiderCache[cacheKey]?.let {
            activeJarSpec = spiderSpec
            return it
        }

        val lock = spiderLocks.getOrPut(cacheKey) { Any() }
        synchronized(lock) {
            spiderCache[cacheKey]?.let {
                activeJarSpec = spiderSpec
                return it
            }

            val loaded = ensureJarLoaded(spiderSpec)
            val shortName = rawApi.removePrefix("csp_").trim()
            var instance: Spider? = null

            // 1. 优先尝试 Guard 壳的 Init.getSpider(name)（饭太硬 / 王二小等）
            if (loaded.getSpiderMethod != null) {
                for (candidateName in listOf(rawApi, shortName, "com.github.catvod.spider.$shortName").distinct()) {
                    try {
                        val sp = loaded.getSpiderMethod.invoke(null, candidateName) as? Spider
                        if (sp != null) {
                            instance = sp
                            break
                        }
                    } catch (_: Throwable) {
                    }
                }
            }

            // 2. 标准直载 com.github.catvod.spider.<ShortName>（肥猫等标准 CatVod JAR）
            if (instance == null) {
                val clsNames = listOf(
                    "com.github.catvod.spider.$shortName",
                    "com.github.catvod.spider.$rawApi",
                    rawApi,
                ).distinct()
                var lastLoadErr: Throwable? = null
                for (clsName in clsNames) {
                    try {
                        val cls = loaded.classLoader.loadClass(clsName)
                        if (Spider::class.java.isAssignableFrom(cls)) {
                            instance = cls.getDeclaredConstructor().newInstance() as Spider
                            break
                        }
                    } catch (t: Throwable) {
                        lastLoadErr = t
                    }
                }
                if (instance == null) {
                    throw lastLoadErr ?: ClassNotFoundException("找不到爬虫类：$rawApi")
                }
            }

            val spider = instance
            try {
                if (ext.isNotBlank()) {
                    spider.init(appContext, ext)
                } else {
                    spider.init(appContext)
                }
            } catch (_: NoSuchMethodError) {
                spider.init(appContext)
            }

            spiderCache[cacheKey] = spider
            return spider
        }
    }

    // ==================== Public Business Operations ====================

    suspend fun probeSource(source: SourceConfig): VodSourceHealthOutcome = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
            val timeoutMs = if (source.isPySpider || source.isJsSpider) 22_000L else 15_000L
            withTimeout(timeoutMs) {
                val spider = getOrCreateSpider(source)

                fun extractListCount(raw: String?): Int? {
                    val trimmed = raw?.trim().orEmpty()
                    if (trimmed.isEmpty()) return null
                    val parsed = runCatching { lenientJson.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
                        ?: return null
                    return (parsed["list"] as? kotlinx.serialization.json.JsonArray)?.size ?: 0
                }

                // 1. 优先测搜索（依次尝试中文「测试」与通用字母「a」，兼容日系/英文/番号站）
                var bestCount = extractListCount(runCatching { spider.searchContent("测试", true) }.getOrNull())
                if (bestCount == null || bestCount == 0) {
                    val alphaCount = extractListCount(runCatching { spider.searchContent("a", true) }.getOrNull())
                    if (alphaCount != null && (bestCount == null || alphaCount > bestCount)) {
                        bestCount = alphaCount
                    }
                }
                // 2. 若搜索均无真实条目，仅在 homeContent / homeVideoContent 真正拉回影片 list 时才算存活
                // （避免 xBPQ 仅从本地静态规则返回 {"class":[...]} 或报错返回 {"list":[]} 产生「假绿」）
                if (bestCount == null || bestCount == 0) {
                    val homeListCount = extractListCount(runCatching { spider.homeContent(false) }.getOrNull())
                    if (homeListCount != null && (bestCount == null || homeListCount > bestCount)) {
                        bestCount = homeListCount
                    }
                }
                if (bestCount == null || bestCount == 0) {
                    val homeVodCount = extractListCount(runCatching { spider.homeVideoContent() }.getOrNull())
                    if (homeVodCount != null && (bestCount == null || homeVodCount > bestCount)) {
                        bestCount = homeVodCount
                    }
                }

                val ms = (System.currentTimeMillis() - start).toInt()
                when {
                    bestCount == null -> VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = "爬虫无响应")
                    bestCount <= 0 -> VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = "无数据/源站不可达")
                    else -> VodSourceHealthOutcome(source.key, ok = true, ms = ms, count = bestCount)
                }
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val ms = (System.currentTimeMillis() - start).toInt()
            val msg = (t.cause?.message ?: t.message ?: t.javaClass.simpleName).take(28)
            VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = msg)
        }
    }

    suspend fun search(
        source: SourceConfig,
        keyword: String,
        isBatchSearch: Boolean = false,
    ): List<SearchResultItem> = withContext(Dispatchers.IO) {
        val timeoutMs = when {
            isBatchSearch && (source.isPySpider || source.isJsSpider) -> 12_000L
            isBatchSearch -> 8_000L
            source.isPySpider || source.isJsSpider -> 25_000L
            else -> 15_000L
        }
        withTimeout(timeoutMs) {
            val spider = getOrCreateSpider(source)
            val raw = spider.searchContent(keyword, false).orEmpty()
            if (raw.isBlank()) {
                Log.i(TAG, "search empty source=${source.name} kw=$keyword")
                return@withTimeout emptyList()
            }
            val parsed = M3uAndCmsParser.parseCmsSearchList(raw, source)
            Log.i(TAG, "search done source=${source.name} kw=$keyword rawLen=${raw.length} parsed=${parsed.size}")
            parsed
        }
    }

    suspend fun getDetail(source: SourceConfig, vodId: String): VideoDetail = withContext(Dispatchers.IO) {
        val cacheKey = "${source.key}|$vodId"
        val now = System.currentTimeMillis()
        detailCache[cacheKey]?.let { (ts, cached) ->
            if (now - ts <= detailCacheTtlMs) return@withContext cached
        }
        val mayCloudAuth = mayTriggerCloudAuthDialog(source)
        val wasFocused = isMainWindowFocused()
        val startFocusLostSeq = windowFocusLostSeq()
        fun sawAuthPopup(): Boolean = mayCloudAuth && (!isMainWindowFocused() || windowFocusLostSeq() != startFocusLostSeq)
        try {
            withTimeout(15_000L) {
                val spider = getOrCreateSpider(source)
                val raw = spider.detailContent(listOf(vodId)).orEmpty()
                if (raw.isBlank()) {
                    if (mayCloudAuth) {
                        kotlinx.coroutines.delay(260L)
                        if (sawAuthPopup()) {
                            markSourceAuthRequired(source.key)
                            throw TvBoxAuthPendingException("请完成网盘扫码授权")
                        }
                    }
                    error("TVBox 爬虫详情返回为空")
                }
                if (sawAuthPopup()) {
                    markSourceAuthRequired(source.key)
                }
                val parsed = M3uAndCmsParser.parseCmsDetail(raw, source, allowNonHttpEpisodes = true)
                    ?: run {
                        if (sawAuthPopup()) {
                            markSourceAuthRequired(source.key)
                            throw TvBoxAuthPendingException("请完成网盘扫码授权")
                        }
                        error("TVBox 爬虫未解析到播放分集")
                    }
                if (detailCache.size > 60) detailCache.clear()
                detailCache[cacheKey] = System.currentTimeMillis() to parsed
                parsed
            }
        } catch (ae: TvBoxAuthPendingException) {
            markSourceAuthRequired(source.key)
            throw ae
        } catch (te: kotlinx.coroutines.TimeoutCancellationException) {
            if (wasFocused && sawAuthPopup()) {
                markSourceAuthRequired(source.key)
                throw TvBoxAuthPendingException("请完成网盘扫码授权")
            }
            throw te
        } catch (t: Throwable) {
            if (wasFocused && sawAuthPopup()) {
                markSourceAuthRequired(source.key)
                throw TvBoxAuthPendingException("请完成网盘扫码授权")
            }
            throw t
        }
    }

    suspend fun resolvePlayUrl(
        source: SourceConfig,
        flag: String,
        epId: String,
        altTargets: List<com.fongmi.android.tv.libre.data.model.PlayRouteTarget> = emptyList(),
        allowTriggerAuth: Boolean = true,
    ): ResolvedPlayMedia = withContext(Dispatchers.IO) {
        val candidates = buildList {
            add(flag to epId)
            altTargets.forEach { add(it.flag to it.url) }
        }.distinct()

        var lastErr: Throwable? = null
        for ((tryFlag, tryId) in candidates) {
            try {
                return@withContext resolveSinglePlayTarget(source, tryFlag, tryId, allowTriggerAuth)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (ae: TvBoxAuthPendingException) {
                throw ae
            } catch (t: Throwable) {
                if (mayTriggerCloudAuthDialog(source, tryFlag) && !isMainWindowFocused()) {
                    throw TvBoxAuthPendingException("请完成网盘扫码授权")
                }
                lastErr = t
            }
        }
        throw lastErr ?: IllegalStateException("TVBox 线路解析失败")
    }

    /**
     * 当用户手动点选未扫码网盘线路、但缓存爬虫因内部单例残留 dialog/service 冷却态而返回空串且未弹窗时，
     * 仅重建该 jar 的 DexClassLoader 与 Spider 实例（绝不删磁盘 Cookie/SharedPreferences），让二维码能够再次正常弹出。
     */
    private fun resetJarAndSpiderForAuthRetry(source: SourceConfig) {
        val jarSpec = source.spider?.trim().orEmpty()
        if (jarSpec.isBlank()) return
        val lock = jarLocks.getOrPut(jarSpec) { Any() }
        synchronized(lock) {
            jarCache.remove(jarSpec)
            val prefix = "$jarSpec|"
            val toRemove = spiderCache.keys.filter { it.startsWith(prefix) }
            toRemove.forEach { k ->
                spiderCache.remove(k)?.let { sp -> runCatching { sp.destroy() } }
            }
            if (activeJarSpec == jarSpec) activeJarSpec = null
        }
        Log.i("LibreTV-Play", "reset spider jar cache for cloud QR retry: source=${source.name}")
    }

    private suspend fun resolveSinglePlayTarget(
        source: SourceConfig,
        flag: String,
        epId: String,
        allowTriggerAuth: Boolean = true,
        isAuthResetRetry: Boolean = false,
    ): ResolvedPlayMedia {
        val mayCloudAuth = mayTriggerCloudAuthDialog(source, flag)
        val wasFocused = isMainWindowFocused()
        val startFocusLostSeq = windowFocusLostSeq()
        fun sawAuthPopup(): Boolean = mayCloudAuth && (!isMainWindowFocused() || windowFocusLostSeq() != startFocusLostSeq)
        // 后台测速场景（allowTriggerAuth = false）下若屏幕已有弹窗，立即中止避免叠加；
        // 用户主动点选线路（allowTriggerAuth = true）时始终允许调用 playerContent 以正常弹出扫码框。
        if (!allowTriggerAuth && mayCloudAuth && !wasFocused) {
            throw TvBoxAuthPendingException("请先完成当前网盘扫码授权")
        }
        suspend fun awaitCloudAuthPopupIfNeeded(): Boolean {
            if (!mayCloudAuth) return false
            if (sawAuthPopup()) return true
            // 网盘爬虫通常在后台线程请求二维码接口（实测可达 2~3 秒）再 post 弹窗，每 100ms 轮询，弹窗一出现立即返回
            val maxWaitMs = if (allowTriggerAuth) 3_500L else 350L
            var waited = 0L
            while (waited < maxWaitMs) {
                kotlinx.coroutines.delay(100L)
                waited += 100L
                if (sawAuthPopup()) return true
            }
            return sawAuthPopup()
        }
        val t0 = SystemClock.elapsedRealtime()
        if (allowTriggerAuth) {
            Log.i(
                "LibreTV-Play",
                "TVBox resolve start source=${source.name} flag=$flag mayCloudAuth=$mayCloudAuth focused=$wasFocused seq=$startFocusLostSeq retry=$isAuthResetRetry",
            )
        }
        return try {
            withTimeout(25_000L) {
                val spider = getOrCreateSpider(source)
                val raw = spider.playerContent(flag, epId, emptyList()).orEmpty()
                if (allowTriggerAuth) {
                    Log.i(
                        "LibreTV-Play",
                        "TVBox playerContent done flag=$flag ms=${SystemClock.elapsedRealtime() - t0} rawLen=${raw.length} rawHead=${raw.take(90)} focused=${isMainWindowFocused()} seq=${windowFocusLostSeq()}",
                    )
                }
                if (raw.isBlank()) {
                    if (awaitCloudAuthPopupIfNeeded()) {
                        markRouteAuthRequired(source.key, flag)
                        markCloudDriveUnauthorizedFromFlag(flag)
                        throw TvBoxAuthPendingException("请完成网盘扫码授权")
                    }
                    if (allowTriggerAuth && mayCloudAuth && !isAuthResetRetry && !source.spider.isNullOrBlank()) {
                        resetJarAndSpiderForAuthRetry(source)
                        return@withTimeout resolveSinglePlayTarget(
                            source = source,
                            flag = flag,
                            epId = epId,
                            allowTriggerAuth = true,
                            isAuthResetRetry = true,
                        )
                    }
                    error("爬虫未返回播放地址")
                }

                val root = lenientJson.parseToJsonElement(raw).jsonObject
                val parseFlag = root["parse"]?.jsonPrimitive?.intOrNull ?: 0
                val playUrl = extractPlayUrl(root["url"])
                if (playUrl.isBlank()) {
                    if (awaitCloudAuthPopupIfNeeded()) {
                        markRouteAuthRequired(source.key, flag)
                        markCloudDriveUnauthorizedFromFlag(flag)
                        throw TvBoxAuthPendingException("请完成网盘扫码授权")
                    }
                    if (allowTriggerAuth && mayCloudAuth && !isAuthResetRetry && !source.spider.isNullOrBlank()) {
                        resetJarAndSpiderForAuthRetry(source)
                        return@withTimeout resolveSinglePlayTarget(
                            source = source,
                            flag = flag,
                            epId = epId,
                            allowTriggerAuth = true,
                            isAuthResetRetry = true,
                        )
                    }
                    error("爬虫解析出的播放地址为空")
                }

                val headers = parseHeadersElement(root["header"])
                val clickJs = root["click"]?.jsonPrimitive?.contentOrNull?.trim()
                val resolvedMedia = if (parseFlag == 1 && !looksDirectStream(playUrl)) {
                    val sniffed = webViewSniffer.sniff(
                        pageUrl = playUrl,
                        headers = headers,
                        clickJs = clickJs,
                        spider = spider,
                    ) ?: error("网页嗅探超时，未捕获到可播放视频流")
                    sniffed.copy(url = normalizeLocalProxyUrl(sniffed.url))
                } else {
                    ResolvedPlayMedia(
                        url = normalizeLocalProxyUrl(playUrl),
                        headers = headers,
                    )
                }

                clearRouteAuthRequired(source.key, flag)
                markCloudDriveAuthorizedFromFlag(flag)
                Log.i(
                    "LibreTV-Play",
                    "TVBox resolved source=${source.name}(${source.key}) flag=$flag parse=$parseFlag keys=${root.keys} url=${resolvedMedia.url.take(120)}",
                )
                resolvedMedia
            }
        } catch (ae: TvBoxAuthPendingException) {
            markRouteAuthRequired(source.key, flag)
            markCloudDriveUnauthorizedFromFlag(flag)
            throw ae
        } catch (te: kotlinx.coroutines.TimeoutCancellationException) {
            if (wasFocused && sawAuthPopup()) {
                markRouteAuthRequired(source.key, flag)
                markCloudDriveUnauthorizedFromFlag(flag)
                throw TvBoxAuthPendingException("请完成网盘扫码授权")
            }
            throw te
        } catch (t: Throwable) {
            if (wasFocused && sawAuthPopup()) {
                markRouteAuthRequired(source.key, flag)
                markCloudDriveUnauthorizedFromFlag(flag)
                throw TvBoxAuthPendingException("请完成网盘扫码授权")
            }
            throw t
        }
    }

    /** 兼容 TVBox playerContent 的字符串 url 与多清晰度交替数组 `["蓝光", "https://...", "超清", "https://..."]` */
    private fun extractPlayUrl(el: kotlinx.serialization.json.JsonElement?): String {
        return when (el) {
            is JsonPrimitive -> el.contentOrNull?.trim().orEmpty()
            is kotlinx.serialization.json.JsonArray -> {
                el.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                    .firstOrNull { s ->
                        s.startsWith("http://", true) || s.startsWith("https://", true) || s.startsWith("proxy://", true)
                    }
                    .orEmpty()
            }
            else -> ""
        }
    }

    private fun looksDirectStream(url: String): Boolean {
        val lower = url.trim().lowercase()
        if (lower.startsWith("http://127.0.0.1") || lower.startsWith("proxy://")) return true
        val pathPart = lower.substringBefore('?').substringBefore('#')
        return pathPart.endsWith(".m3u8") || pathPart.endsWith(".mp4") || pathPart.endsWith(".mkv") ||
            pathPart.endsWith(".flv") || pathPart.endsWith(".webm") || pathPart.endsWith(".mpd") ||
            pathPart.endsWith(".m4v") || pathPart.endsWith(".mov") || pathPart.endsWith(".ts")
    }

    private fun parseHeadersElement(el: kotlinx.serialization.json.JsonElement?): Map<String, String> {
        if (el == null) return emptyMap()
        val obj = when (el) {
            is JsonObject -> el
            is JsonPrimitive -> {
                val s = el.contentOrNull?.trim().orEmpty()
                if (s.startsWith("{")) runCatching { lenientJson.parseToJsonElement(s).jsonObject }.getOrNull() else null
            }
            else -> null
        } ?: return emptyMap()
        val map = LinkedHashMap<String, String>()
        obj.forEach { (k, v) ->
            val value = (v as? JsonPrimitive)?.contentOrNull?.trim()
            if (!value.isNullOrEmpty()) map[k] = value
        }
        return map
    }

    /** 定位 ZIP 头 `PK\x03\x04`，兼容图片隐写型 spider.jar */
    private fun extractZipPayload(bytes: ByteArray): ByteArray? {
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()
        ) {
            return bytes
        }
        for (i in 0 until (bytes.size - 4)) {
            if (bytes[i] == 0x50.toByte() && bytes[i + 1] == 0x4B.toByte() &&
                bytes[i + 2] == 0x03.toByte() && bytes[i + 3] == 0x04.toByte()
            ) {
                return bytes.copyOfRange(i, bytes.size)
            }
        }
        return null
    }

    private fun md5Hex(file: File): String {
        val md = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256Short(text: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(text.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }
    }
}
