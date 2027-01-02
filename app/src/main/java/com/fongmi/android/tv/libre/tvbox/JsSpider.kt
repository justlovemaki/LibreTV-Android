package com.fongmi.android.tv.libre.tvbox

import android.content.Context
import android.util.Base64
import android.util.Log
import com.fongmi.android.tv.libre.data.config.AppEndpoints
import com.fongmi.android.tv.libre.data.remote.safeHeader
import com.github.catvod.crawler.Spider
import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.JSCallFunction
import com.whl.quickjs.wrapper.QuickJSContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 基于 QuickJS (wang.harlon.quickjs:wrapper-android) 的 TVBox `.js` / DRPY2 爬虫宿主实现。
 * - 每个实例独占单线程 Executor，严格满足 QuickJS 上下文线程亲和性；
 * - 支持 ES Module（`assets://js/lib/` 内置库 + `http(s)://` 远程模块缓存加载 + 相对路径解析）；
 * - 注入 TVBox / FongMi / DRPY2 宿主全局能力：`req`、`local`、`console`、`joinUrl`、`getProxy`、`js2Proxy`、`atob`/`btoa`。
 */
class JsSpider(
    private val appContext: Context,
    private val httpClient: OkHttpClient,
    private val scriptUrl: String,
    private val siteKey: String,
    private val proxyPortProvider: () -> Int,
) : Spider() {

    companion object {
        private const val TAG = "TVBox-JsSpider"
        private const val JS_CACHE_DIR = "tvbox_js_spiders"
        private const val JS_LOCAL_PREFS = "tvbox_js_local_storage"
        private const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L
        private const val ENTRY_MODULE = "__libretv_spider_entry__.js"
        private val quickJsInited = AtomicBoolean(false)

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        private fun ensureQuickJsInitialized() {
            if (quickJsInited.compareAndSet(false, true)) {
                QuickJSLoader.init()
                Log.i(TAG, "QuickJS native engine initialized")
            }
        }
    }

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tvbox-qjs-${siteKey.take(16)}").apply { isDaemon = true }
    }

    private val localPrefs by lazy {
        appContext.getSharedPreferences(JS_LOCAL_PREFS, Context.MODE_PRIVATE)
    }

    private var jsContext: QuickJSContext? = null
    private var initialized = false
    private var initExtend: String = ""

    private fun <T> runOnJsThread(timeoutSec: Long = 30L, block: () -> T): T {
        val future = executor.submit(Callable { block() })
        return future.get(timeoutSec, TimeUnit.SECONDS)
    }

    private fun ensureContextOnJsThread(extend: String = initExtend): QuickJSContext {
        val existing = jsContext
        if (existing != null && initialized) return existing

        ensureQuickJsInitialized()
        val ctx = existing ?: QuickJSContext.create().also { jsContext = it }
        if (!initialized) {
            initExtend = extend
            installHostBridge(ctx)
            installModuleLoader(ctx)

            val bootstrapModule = """
                import * as __mod from "$ENTRY_MODULE";
                const __candidate = (__mod && __mod.default && typeof __mod.default === "object") ? __mod.default : __mod;
                let __sp = __candidate;
                if (__candidate && typeof __candidate.__jsEvalReturn === "function") {
                    __sp = __candidate.__jsEvalReturn();
                } else if (__mod && typeof __mod.__jsEvalReturn === "function") {
                    __sp = __mod.__jsEvalReturn();
                } else if (__candidate && typeof __candidate.DRPY === "function" && typeof __candidate.init !== "function") {
                    __sp = __candidate.DRPY();
                }
                globalThis.__spider = __sp;
            """.trimIndent()

            ctx.evaluateModule(bootstrapModule, "__libretv_bootstrap__.js")

            invokeSpiderOnJsThread(ctx, listOf("init"), buildJsonArray {
                add(JsonPrimitive(extend))
            }.toString())
            initialized = true
            Log.i(TAG, "Loaded QuickJS spider siteKey=$siteKey script=${scriptUrl.take(80)}")
        }
        return ctx
    }

    private fun installHostBridge(ctx: QuickJSContext) {
        val global = ctx.globalObject

        global.setProperty("__hostLog", JSCallFunction { args ->
            val level = args?.getOrNull(0)?.toString() ?: "d"
            val msg = args?.getOrNull(1)?.toString().orEmpty()
            when (level) {
                "e" -> Log.e(TAG, "[$siteKey] $msg")
                "w" -> Log.w(TAG, "[$siteKey] $msg")
                else -> Log.d(TAG, "[$siteKey] $msg")
            }
            null
        })

        global.setProperty("__hostReq", JSCallFunction { args ->
            val url = args?.getOrNull(0)?.toString().orEmpty()
            val optJson = args?.getOrNull(1)?.toString() ?: "{}"
            performHostHttpRequest(url, optJson)
        })

        global.setProperty("__hostLocalGet", JSCallFunction { args ->
            val k = args?.getOrNull(0)?.toString().orEmpty()
            val sk = args?.getOrNull(1)?.toString().orEmpty()
            localPrefs.getString("$k::$sk", "") ?: ""
        })

        global.setProperty("__hostLocalSet", JSCallFunction { args ->
            val k = args?.getOrNull(0)?.toString().orEmpty()
            val sk = args?.getOrNull(1)?.toString().orEmpty()
            val v = args?.getOrNull(2)?.toString().orEmpty()
            localPrefs.edit().putString("$k::$sk", v).apply()
            null
        })

        global.setProperty("__hostLocalDelete", JSCallFunction { args ->
            val k = args?.getOrNull(0)?.toString().orEmpty()
            val sk = args?.getOrNull(1)?.toString().orEmpty()
            localPrefs.edit().remove("$k::$sk").apply()
            null
        })

        global.setProperty("__hostJoinUrl", JSCallFunction { args ->
            val parent = args?.getOrNull(0)?.toString().orEmpty()
            val child = args?.getOrNull(1)?.toString().orEmpty()
            joinUrl(parent, child)
        })

        global.setProperty("__hostGetProxy", JSCallFunction { _ ->
            "http://127.0.0.1:${proxyPortProvider()}/proxy"
        })

        global.setProperty("__hostAtob", JSCallFunction { args ->
            val src = args?.getOrNull(0)?.toString().orEmpty()
            runCatching {
                val decoded = Base64.decode(src, Base64.DEFAULT)
                String(decoded, Charsets.ISO_8859_1)
            }.getOrDefault("")
        })

        global.setProperty("__hostBtoa", JSCallFunction { args ->
            val src = args?.getOrNull(0)?.toString().orEmpty()
            runCatching {
                Base64.encodeToString(src.toByteArray(Charsets.ISO_8859_1), Base64.NO_WRAP)
            }.getOrDefault("")
        })

        val prelude = """
            (function() {
                const _fmt = (args) => args.map(a => {
                    if (typeof a === "string") return a;
                    try { return JSON.stringify(a); } catch (_) { return String(a); }
                }).join(" ");
                globalThis.console = {
                    log: (...a) => __hostLog("d", _fmt(a)),
                    info: (...a) => __hostLog("d", _fmt(a)),
                    debug: (...a) => __hostLog("d", _fmt(a)),
                    warn: (...a) => __hostLog("w", _fmt(a)),
                    error: (...a) => __hostLog("e", _fmt(a))
                };
                globalThis.req = function(url, opt) {
                    const raw = __hostReq(String(url || ""), opt ? JSON.stringify(opt) : "{}");
                    return JSON.parse(raw);
                };
                globalThis.local = {
                    get: function(k, sk) { return __hostLocalGet(String(k || ""), String(sk || "")); },
                    set: function(k, sk, v) { __hostLocalSet(String(k || ""), String(sk || ""), v == null ? "" : String(v)); },
                    delete: function(k, sk) { __hostLocalDelete(String(k || ""), String(sk || "")); }
                };
                globalThis.joinUrl = function(parent, child) {
                    return __hostJoinUrl(String(parent || ""), String(child || ""));
                };
                globalThis.getProxy = function(isLocal) {
                    return __hostGetProxy(isLocal !== false);
                };
                globalThis.js2Proxy = function(dynamic, siteType, siteKey, url, headers) {
                    const base = __hostGetProxy(true);
                    const params = [
                        "do=js",
                        "siteKey=" + encodeURIComponent(String(siteKey || "")),
                        "url=" + encodeURIComponent(String(url || ""))
                    ];
                    if (headers) {
                        params.push("headers=" + encodeURIComponent(typeof headers === "string" ? headers : JSON.stringify(headers)));
                    }
                    return base + "?" + params.join("&");
                };
                globalThis.atob = function(s) { return __hostAtob(String(s || "")); };
                globalThis.btoa = function(s) { return __hostBtoa(String(s || "")); };
                globalThis.setTimeout = function(fn) {
                    try { if (typeof fn === "function") fn(); } catch (e) {}
                    return 0;
                };
                globalThis.clearTimeout = function() {};
                globalThis.key = ${JsonPrimitive(siteKey)};

                globalThis.__invokeSpider = function(namesJson, argsJson) {
                    globalThis.__asyncDone = false;
                    globalThis.__asyncVal = undefined;
                    globalThis.__asyncErr = null;
                    const sp = globalThis.__spider;
                    if (!sp) {
                        globalThis.__asyncDone = true;
                        globalThis.__asyncErr = "Spider module not initialized";
                        return;
                    }
                    const names = JSON.parse(namesJson);
                    const args = JSON.parse(argsJson);
                    let fn = null;
                    for (const n of names) {
                        if (typeof sp[n] === "function") {
                            fn = sp[n];
                            break;
                        }
                    }
                    if (!fn) {
                        globalThis.__asyncDone = true;
                        globalThis.__asyncVal = "";
                        return;
                    }
                    try {
                        const res = fn.apply(sp, args);
                        if (res && typeof res.then === "function") {
                            res.then(
                                (v) => { globalThis.__asyncVal = v; globalThis.__asyncDone = true; },
                                (e) => { globalThis.__asyncErr = String(e && e.stack ? e.stack : e); globalThis.__asyncDone = true; }
                            );
                        } else {
                            globalThis.__asyncVal = res;
                            globalThis.__asyncDone = true;
                        }
                    } catch (e) {
                        globalThis.__asyncErr = String(e && e.stack ? e.stack : e);
                        globalThis.__asyncDone = true;
                    }
                };

                globalThis.__readInvokeResult = function() {
                    if (globalThis.__asyncErr) {
                        return JSON.stringify({ ok: false, error: globalThis.__asyncErr });
                    }
                    const v = globalThis.__asyncVal;
                    if (v == null) return JSON.stringify({ ok: true, value: "" });
                    if (typeof v === "string") return JSON.stringify({ ok: true, value: v });
                    return JSON.stringify({ ok: true, value: JSON.stringify(v) });
                };
            })();
        """.trimIndent()

        ctx.evaluate(prelude, "__libretv_prelude__.js")
    }

    private fun installModuleLoader(ctx: QuickJSContext) {
        ctx.setModuleLoader(object : QuickJSContext.DefaultModuleLoader() {
            override fun moduleNormalizeName(baseName: String?, name: String?): String {
                val raw = name?.trim().orEmpty()
                if (raw == ENTRY_MODULE) return ENTRY_MODULE
                if (raw.startsWith("assets://") || raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
                    return raw
                }
                val base = baseName?.trim().orEmpty()
                if (base.startsWith("http://", true) || base.startsWith("https://", true)) {
                    return joinUrl(base, raw)
                }
                if (base == ENTRY_MODULE && (scriptUrl.startsWith("http://", true) || scriptUrl.startsWith("https://", true))) {
                    return joinUrl(scriptUrl, raw)
                }
                if (base.startsWith("assets://")) {
                    val parentDir = base.substringBeforeLast('/', "assets://js/lib")
                    val clean = raw.removePrefix("./")
                    return "$parentDir/$clean"
                }
                return super.moduleNormalizeName(baseName, name)
            }

            override fun getModuleStringCode(moduleName: String?): String {
                val name = moduleName?.trim().orEmpty()
                if (name == ENTRY_MODULE) {
                    return loadEntryScriptCode()
                }
                if (name.startsWith("assets://")) {
                    return loadAssetJs(name.removePrefix("assets://"))
                }
                if (name.startsWith("http://", true) || name.startsWith("https://", true)) {
                    return fetchOrCacheRemoteText(name)
                }
                // 兜底尝试从 assets/js/lib/ 加载
                runCatching { loadAssetJs("js/lib/${name.substringAfterLast('/')}") }.getOrNull()?.let { return it }
                error("Cannot resolve QuickJS module: $name")
            }
        })
    }

    private fun loadEntryScriptCode(): String {
        val trimmed = scriptUrl.trim()
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            return fetchOrCacheRemoteText(trimmed)
        }
        if (trimmed.startsWith("assets://")) {
            return loadAssetJs(trimmed.removePrefix("assets://"))
        }
        // 内置 DRPY2 引擎兜底（如 api="csp_DRPY" 或 "drpy2.min.js"）
        return loadAssetJs("js/lib/drpy2.min.js")
    }

    private fun loadAssetJs(assetPath: String): String {
        val normalized = assetPath.trimStart('/')
        val candidates = linkedSetOf(normalized)
        when {
            normalized.endsWith("crypto-js.min.js", true) -> candidates.add("js/lib/crypto-js.js")
            normalized.endsWith("crypto-js.js", true) -> candidates.add("js/lib/crypto-js.js")
            normalized.endsWith("cheerio.js", true) -> candidates.add("js/lib/cheerio.min.js")
            normalized.endsWith("cheerio.min.js", true) -> candidates.add("js/lib/cheerio.min.js")
            normalized.endsWith("uri.js", true) -> candidates.add("js/lib/uri.min.js")
            normalized.endsWith("gbk.js", true) -> candidates.add("js/lib/gbk.js")
            normalized.endsWith("drpy2.min.js", true) -> candidates.add("js/lib/drpy2.min.js")
        }
        for (cand in candidates) {
            try {
                return appContext.assets.open(cand).bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (_: Throwable) {
                // try next candidate
            }
        }
        error("Bundled JS asset not found: $assetPath")
    }

    private fun fetchOrCacheRemoteText(url: String): String {
        val dir = File(appContext.filesDir, JS_CACHE_DIR).apply { if (!exists()) mkdirs() }
        val file = File(dir, "${sha256Short(url)}.js")
        val fresh = file.exists() && file.length() > 8L &&
            (System.currentTimeMillis() - file.lastModified() < CACHE_TTL_MS)
        if (fresh) {
            return file.readText(Charsets.UTF_8)
        }
        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", AppEndpoints.TVBOX_USER_AGENT)
                .get()
                .build()
            val bodyText = httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("下载 JS 模块失败 (HTTP ${res.code}): $url")
                res.body?.string() ?: error("JS 模块响应为空: $url")
            }
            if (bodyText.isNotEmpty()) {
                val tmp = File(dir, "${file.name}.tmp")
                tmp.writeText(bodyText, Charsets.UTF_8)
                if (file.exists()) file.delete()
                if (!tmp.renameTo(file)) {
                    file.writeText(bodyText, Charsets.UTF_8)
                    tmp.delete()
                }
            }
            return bodyText
        } catch (e: Throwable) {
            if (file.exists() && file.length() > 8L) {
                Log.w(TAG, "Refresh JS module failed, using cached ${file.name}: ${e.message}")
                return file.readText(Charsets.UTF_8)
            }
            throw e
        }
    }

    private fun performHostHttpRequest(url: String, optJson: String): String {
        if (url.isBlank()) {
            return buildJsonObject {
                put("code", JsonPrimitive(0))
                put("headers", JsonObject(emptyMap()))
                put("content", JsonPrimitive(""))
            }.toString()
        }
        return try {
            val opt = runCatching { json.parseToJsonElement(optJson).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
            val method = opt["method"]?.jsonPrimitive?.contentOrNull?.uppercase()?.ifBlank { "GET" } ?: "GET"
            val timeoutMs = opt["timeout"]?.jsonPrimitive?.intOrNull?.coerceIn(1000, 30_000) ?: 10_000
            val redirectFlag = opt["redirect"]?.jsonPrimitive?.intOrNull ?: 1
            val bufferMode = opt["buffer"]?.jsonPrimitive?.intOrNull ?: 0
            val postType = opt["postType"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            val encoding = (opt["encoding"] ?: opt["charset"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

            val reqBuilder = Request.Builder().url(url)
            var hasUa = false
            var explicitContentType: String? = null
            (opt["headers"] as? JsonObject)?.forEach { (k, v) ->
                val vStr = v.jsonPrimitive.contentOrNull ?: return@forEach
                if (k.equals("user-agent", ignoreCase = true)) hasUa = true
                if (k.equals("content-type", ignoreCase = true)) explicitContentType = vStr
                reqBuilder.safeHeader(k, vStr)
            }
            if (!hasUa) {
                reqBuilder.header("User-Agent", AppEndpoints.TVBOX_USER_AGENT)
            }

            if (method == "POST" || method == "PUT" || method == "PATCH") {
                val dataEl = opt["data"]
                val bodyEl = opt["body"]
                val reqBody = when {
                    postType == "form" && dataEl is JsonObject -> {
                        FormBody.Builder().apply {
                            dataEl.forEach { (k, v) ->
                                add(k, v.jsonPrimitive.contentOrNull ?: v.toString())
                            }
                        }.build()
                    }
                    postType == "form" && bodyEl is JsonPrimitive -> {
                        bodyEl.content.toRequestBody("application/x-www-form-urlencoded; charset=utf-8".toMediaTypeOrNull())
                    }
                    dataEl is JsonObject -> {
                        val ct = explicitContentType ?: "application/json; charset=utf-8"
                        dataEl.toString().toRequestBody(ct.toMediaTypeOrNull())
                    }
                    bodyEl != null -> {
                        val rawBody = if (bodyEl is JsonPrimitive) bodyEl.content else bodyEl.toString()
                        val ct = explicitContentType ?: if (rawBody.trimStart().startsWith("{")) {
                            "application/json; charset=utf-8"
                        } else {
                            "application/x-www-form-urlencoded; charset=utf-8"
                        }
                        rawBody.toRequestBody(ct.toMediaTypeOrNull())
                    }
                    else -> ByteArray(0).toRequestBody(null)
                }
                reqBuilder.method(method, reqBody)
            } else if (method == "HEAD") {
                reqBuilder.head()
            } else if (method == "DELETE") {
                reqBuilder.delete()
            } else {
                reqBuilder.get()
            }

            val client = httpClient.newBuilder()
                .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .followRedirects(redirectFlag != 0)
                .followSslRedirects(redirectFlag != 0)
                .build()

            client.newCall(reqBuilder.build()).execute().use { res ->
                val rawBytes = res.body?.bytes() ?: ByteArray(0)
                val headersObj = buildJsonObject {
                    val grouped = linkedMapOf<String, MutableList<String>>()
                    for (i in 0 until res.headers.size) {
                        val name = res.headers.name(i).lowercase()
                        grouped.getOrPut(name) { mutableListOf() }.add(res.headers.value(i))
                    }
                    grouped.forEach { (k, vals) ->
                        if (vals.size == 1) {
                            put(k, JsonPrimitive(vals[0]))
                        } else {
                            put(k, buildJsonArray { vals.forEach { add(JsonPrimitive(it)) } })
                        }
                    }
                }
                buildJsonObject {
                    put("code", JsonPrimitive(res.code))
                    put("headers", headersObj)
                    when (bufferMode) {
                        1 -> put("content", buildJsonArray {
                            rawBytes.forEach { b -> add(JsonPrimitive(b.toInt() and 0xFF)) }
                        })
                        2 -> put("content", JsonPrimitive(Base64.encodeToString(rawBytes, Base64.NO_WRAP)))
                        else -> {
                            val cs = resolveCharset(encoding, res.header("Content-Type"))
                            put("content", JsonPrimitive(String(rawBytes, cs)))
                        }
                    }
                }.toString()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "req($url) failed: ${e.message}")
            buildJsonObject {
                put("code", JsonPrimitive(0))
                put("headers", JsonObject(emptyMap()))
                put("content", JsonPrimitive(""))
                put("error", JsonPrimitive(e.message ?: "request failed"))
            }.toString()
        }
    }

    private fun resolveCharset(explicit: String, contentType: String?): Charset {
        val candidate = explicit.ifBlank {
            contentType?.let { ct ->
                Regex("""charset=([^\s;]+)""", RegexOption.IGNORE_CASE).find(ct)?.groupValues?.getOrNull(1)
            }.orEmpty()
        }
        if (candidate.isNotBlank()) {
            runCatching { return Charset.forName(candidate) }
        }
        return Charsets.UTF_8
    }

    private fun invokeSpiderOnJsThread(ctx: QuickJSContext, methodNames: List<String>, argsJson: String): String {
        val namesJson = buildJsonArray { methodNames.forEach { add(JsonPrimitive(it)) } }.toString()
        ctx.evaluate(
            "globalThis.__invokeSpider(${JsonPrimitive(namesJson)}, ${JsonPrimitive(argsJson)});",
            "__invoke__.js",
        )
        // QuickJS wrapper-android 在每次 evaluate 内部自动执行 JS_ExecutePendingJob；补一次轻量 evaluate 确保链式微任务已结算
        val raw = ctx.evaluate("globalThis.__readInvokeResult();", "__read_result__.js")?.toString().orEmpty()
        val parsed = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return ""
        val ok = parsed["ok"]?.jsonPrimitive?.booleanOrNull ?: false
        if (!ok) {
            val err = parsed["error"]?.jsonPrimitive?.contentOrNull ?: "QuickJS spider error"
            Log.w(TAG, "JS call ${methodNames.firstOrNull()} failed: $err")
            error(err)
        }
        return parsed["value"]?.jsonPrimitive?.contentOrNull.orEmpty()
    }

    override fun init(context: Context?) {
        runOnJsThread { ensureContextOnJsThread("") }
    }

    override fun init(context: Context?, extend: String?) {
        runOnJsThread { ensureContextOnJsThread(extend.orEmpty()) }
    }

    override fun homeContent(filter: Boolean): String = runOnJsThread {
        val ctx = ensureContextOnJsThread()
        val args = buildJsonArray { add(JsonPrimitive(filter)) }.toString()
        invokeSpiderOnJsThread(ctx, listOf("home", "homeContent"), args)
    }

    override fun homeVideoContent(): String = runOnJsThread {
        val ctx = ensureContextOnJsThread()
        invokeSpiderOnJsThread(ctx, listOf("homeVod", "homeVideoContent"), "[]")
    }

    override fun categoryContent(
        tid: String?,
        pg: String?,
        filter: Boolean,
        extend: HashMap<String, String>?,
    ): String = runOnJsThread {
        val ctx = ensureContextOnJsThread()
        val args = buildJsonArray {
            add(JsonPrimitive(tid.orEmpty()))
            add(JsonPrimitive(pg ?: "1"))
            add(JsonPrimitive(filter))
            add(buildJsonObject {
                extend?.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
            })
        }.toString()
        invokeSpiderOnJsThread(ctx, listOf("category", "categoryContent"), args)
    }

    override fun detailContent(ids: MutableList<String>?): String = runOnJsThread {
        val ctx = ensureContextOnJsThread()
        val firstId = ids?.firstOrNull().orEmpty()
        val args = buildJsonArray { add(JsonPrimitive(firstId)) }.toString()
        invokeSpiderOnJsThread(ctx, listOf("detail", "detailContent"), args)
    }

    override fun searchContent(key: String?, quick: Boolean): String {
        return searchContent(key, quick, "1")
    }

    override fun searchContent(key: String?, quick: Boolean, pg: String?): String = runOnJsThread {
        val ctx = ensureContextOnJsThread()
        val args = buildJsonArray {
            add(JsonPrimitive(key.orEmpty()))
            add(JsonPrimitive(quick))
            add(JsonPrimitive(pg ?: "1"))
        }.toString()
        invokeSpiderOnJsThread(ctx, listOf("search", "searchContent"), args)
    }

    override fun playerContent(flag: String?, id: String?, vipFlags: MutableList<String>?): String = runOnJsThread {
        val ctx = ensureContextOnJsThread()
        val args = buildJsonArray {
            add(JsonPrimitive(flag.orEmpty()))
            add(JsonPrimitive(id.orEmpty()))
            add(buildJsonArray { vipFlags?.forEach { add(JsonPrimitive(it)) } })
        }.toString()
        invokeSpiderOnJsThread(ctx, listOf("play", "playerContent"), args)
    }

    override fun proxy(params: MutableMap<String, String>?): Array<Any?>? = runOnJsThread {
        val ctx = ensureContextOnJsThread()
        val args = buildJsonArray {
            add(buildJsonObject {
                params?.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
            })
        }.toString()
        val raw = runCatching { invokeSpiderOnJsThread(ctx, listOf("proxy", "localProxy"), args) }.getOrNull()
        if (raw.isNullOrBlank()) return@runOnJsThread null
        val arr = runCatching { json.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return@runOnJsThread null
        if (arr.size < 3) return@runOnJsThread null
        val code = arr[0].jsonPrimitive.intOrNull ?: 200
        val mime = arr[1].jsonPrimitive.contentOrNull ?: "application/octet-stream"
        val bodyEl = arr[2]
        val bodyBytes: ByteArray = when {
            bodyEl is JsonArray -> ByteArray(bodyEl.size) { i -> (bodyEl[i].jsonPrimitive.intOrNull ?: 0).toByte() }
            else -> bodyEl.jsonPrimitive.contentOrNull.orEmpty().toByteArray(Charsets.UTF_8)
        }
        val headersMap = linkedMapOf<String, String>()
        if (arr.size >= 4) {
            (arr[3] as? JsonObject)?.forEach { (k, v) ->
                v.jsonPrimitive.contentOrNull?.let { headersMap[k] = it }
            }
        }
        if (headersMap.isEmpty()) arrayOf(code, mime, bodyBytes) else arrayOf(code, mime, bodyBytes, headersMap)
    }

    override fun destroy() {
        runCatching {
            executor.submit {
                runCatching { jsContext?.destroy() }
                jsContext = null
                initialized = false
            }.get(3, TimeUnit.SECONDS)
        }
        executor.shutdownNow()
    }

    private fun joinUrl(parent: String, child: String): String {
        if (child.isBlank()) return parent
        if (child.startsWith("http://", true) || child.startsWith("https://", true)) return child
        if (child.startsWith("//")) {
            val scheme = parent.substringBefore("://", "https")
            return "$scheme:$child"
        }
        return runCatching { URI(parent).resolve(child).toString() }.getOrDefault(child)
    }

    private fun sha256Short(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
