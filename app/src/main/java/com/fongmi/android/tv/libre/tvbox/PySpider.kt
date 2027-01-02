package com.fongmi.android.tv.libre.tvbox

import android.content.Context
import android.util.Log
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.fongmi.android.tv.libre.data.config.AppEndpoints
import com.github.catvod.crawler.Spider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * 基于 Chaquopy (Python 3.12) 的 TVBox `.py` 爬虫宿主实现。
 * 继承标准 [Spider] 抽象类，与 Java DEX 爬虫共享搜索、详情、播放与本地代理管线。
 */
class PySpider(
    private val appContext: Context,
    private val httpClient: OkHttpClient,
    private val scriptUrl: String,
    private val siteKey: String,
    private val proxyPortProvider: () -> Int,
) : Spider() {

    companion object {
        private const val TAG = "TVBox-PySpider"
        private const val PY_DIR = "tvbox_py_spiders"
        private const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L
        private val initLock = Any()

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        private fun ensurePythonStarted(context: Context): Python {
            synchronized(initLock) {
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(context.applicationContext))
                    Log.i(TAG, "Chaquopy Python runtime started")
                }
                return Python.getInstance()
            }
        }
    }

    private val instanceLock = Any()
    @Volatile
    private var pyInstance: PyObject? = null
    @Volatile
    private var pyLoader: PyObject? = null

    private fun ensureLoaded(extend: String = ""): Pair<PyObject, PyObject> {
        val existingLoader = pyLoader
        val existingInst = pyInstance
        if (existingLoader != null && existingInst != null) {
            return existingLoader to existingInst
        }
        synchronized(instanceLock) {
            val l = pyLoader
            val i = pyInstance
            if (l != null && i != null) return l to i

            val py = ensurePythonStarted(appContext)
            val scriptFile = fetchOrReuseScriptFile()
            val loader = py.getModule("py_loader")
            val inst = loader.callAttr(
                "load_spider",
                scriptFile.absolutePath,
                siteKey,
                proxyPortProvider(),
            )
            loader.callAttr("call_init", inst, extend)
            pyLoader = loader
            pyInstance = inst
            Log.i(TAG, "Loaded python spider siteKey=$siteKey file=${scriptFile.name}")
            return loader to inst
        }
    }

    private fun fetchOrReuseScriptFile(): File {
        val dir = File(appContext.filesDir, PY_DIR).apply { if (!exists()) mkdirs() }
        val fileName = "${sha256Short(scriptUrl)}.py"
        val file = File(dir, fileName)

        if (!scriptUrl.startsWith("http://", true) && !scriptUrl.startsWith("https://", true)) {
            val localFile = File(scriptUrl.removePrefix("file://"))
            if (localFile.exists() && localFile.isFile) return localFile
            if (file.exists() && file.length() > 16L) return file
            error("无效的 Python 爬虫地址: $scriptUrl")
        }

        val fresh = file.exists() && file.length() > 16L &&
            (System.currentTimeMillis() - file.lastModified() < CACHE_TTL_MS)
        if (fresh) return file

        try {
            val req = Request.Builder()
                .url(scriptUrl)
                .header("User-Agent", AppEndpoints.TVBOX_USER_AGENT)
                .get()
                .build()
            val bytes = httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("下载 .py 脚本失败 (HTTP ${res.code})")
                res.body?.bytes() ?: error(".py 脚本响应为空")
            }
            if (bytes.size < 16) error(".py 脚本内容过短")
            val tmp = File(dir, "$fileName.tmp")
            tmp.writeBytes(bytes)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                file.writeBytes(bytes)
                tmp.delete()
            }
            return file
        } catch (e: Throwable) {
            if (file.exists() && file.length() > 16L) {
                Log.w(TAG, "Refresh .py failed, using cached ${file.name}: ${e.message}")
                return file
            }
            throw e
        }
    }

    override fun init(context: Context?) {
        ensureLoaded("")
    }

    override fun init(context: Context?, extend: String?) {
        ensureLoaded(extend.orEmpty())
    }

    override fun homeContent(filter: Boolean): String {
        val (loader, inst) = ensureLoaded()
        return loader.callAttr("call_home", inst, filter)?.toString().orEmpty()
    }

    override fun homeVideoContent(): String {
        val (loader, inst) = ensureLoaded()
        return loader.callAttr("call_home_video", inst)?.toString().orEmpty()
    }

    override fun categoryContent(
        tid: String?,
        pg: String?,
        filter: Boolean,
        extend: HashMap<String, String>?,
    ): String {
        val (loader, inst) = ensureLoaded()
        val extJson = buildJsonObject {
            extend?.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
        }.toString()
        return loader.callAttr("call_category", inst, tid.orEmpty(), pg ?: "1", filter, extJson)
            ?.toString().orEmpty()
    }

    override fun detailContent(ids: MutableList<String>?): String {
        val (loader, inst) = ensureLoaded()
        val idsJson = buildJsonArray {
            ids?.forEach { add(JsonPrimitive(it)) }
        }.toString()
        return loader.callAttr("call_detail", inst, idsJson)?.toString().orEmpty()
    }

    override fun searchContent(key: String?, quick: Boolean): String {
        return searchContent(key, quick, "1")
    }

    override fun searchContent(key: String?, quick: Boolean, pg: String?): String {
        val (loader, inst) = ensureLoaded()
        return loader.callAttr("call_search", inst, key.orEmpty(), quick, pg ?: "1")
            ?.toString().orEmpty()
    }

    override fun playerContent(flag: String?, id: String?, vipFlags: MutableList<String>?): String {
        val (loader, inst) = ensureLoaded()
        val vipJson = buildJsonArray {
            vipFlags?.forEach { add(JsonPrimitive(it)) }
        }.toString()
        return loader.callAttr("call_player", inst, flag.orEmpty(), id.orEmpty(), vipJson)
            ?.toString().orEmpty()
    }

    override fun proxy(params: MutableMap<String, String>?): Array<Any?>? {
        val (loader, inst) = ensureLoaded()
        val paramsJson = buildJsonObject {
            params?.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
        }.toString()
        val pyRes = loader.callAttr("call_proxy", inst, paramsJson) ?: return null
        val list = pyRes.asList()
        if (list.size < 3) return null
        val code = runCatching { list[0].toInt() }.getOrDefault(200)
        val mime = runCatching { list[1].toString() }.getOrDefault("application/octet-stream")
        val bodyBytes: ByteArray = runCatching { list[2].toJava(ByteArray::class.java) }
            .getOrElse { list[2].toString().toByteArray(Charsets.UTF_8) }
        val headersMap = linkedMapOf<String, String>()
        if (list.size >= 4) {
            val hJson = list[3].toString()
            runCatching {
                val obj = json.parseToJsonElement(hJson).jsonObject
                obj.forEach { (k, v) ->
                    v.jsonPrimitive.contentOrNull?.let { headersMap[k] = it }
                }
            }
        }
        return if (headersMap.isEmpty()) {
            arrayOf(code, mime, bodyBytes)
        } else {
            arrayOf(code, mime, bodyBytes, headersMap)
        }
    }

    override fun action(action: String?): String {
        val (loader, inst) = ensureLoaded()
        return loader.callAttr("call_action", inst, action.orEmpty())?.toString().orEmpty()
    }

    override fun destroy() {
        val loader = pyLoader
        val inst = pyInstance
        pyLoader = null
        pyInstance = null
        if (loader != null && inst != null) {
            runCatching { loader.callAttr("call_destroy", inst) }
        }
    }

    private fun sha256Short(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
