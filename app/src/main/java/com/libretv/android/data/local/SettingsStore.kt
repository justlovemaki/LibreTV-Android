package com.libretv.android.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.libretv.android.data.model.DownloadTask
import com.libretv.android.data.model.LastLivePlayback
import com.libretv.android.data.model.LiveSourceConfig
import com.libretv.android.data.model.ServerConnectionConfig
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.data.model.VodFavoriteItem
import com.libretv.android.data.model.WatchHistoryItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private val Context.dataStore by preferencesDataStore(name = "libretv_prefs_v1")

class SettingsStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    companion object {
        private val KEY_SERVER_CONFIG = stringPreferencesKey("server_config")
        private val KEY_CUSTOM_VOD_SOURCES = stringPreferencesKey("custom_vod_sources")
        private val KEY_DISABLED_VOD_KEYS = stringPreferencesKey("disabled_vod_keys")
        private val KEY_CUSTOM_LIVE_SOURCES = stringPreferencesKey("custom_live_sources")
        private val KEY_FAVORITE_CHANNELS = stringPreferencesKey("favorite_channels")
        private val KEY_VOD_FAVORITES = stringPreferencesKey("vod_favorites")
        private val KEY_VOD_SKIP_INTROS = stringPreferencesKey("vod_skip_intros")
        private val KEY_VOD_SKIP_OUTROS = stringPreferencesKey("vod_skip_outros")
        private val KEY_LAST_LIVE_PLAYBACK = stringPreferencesKey("last_live_playback")
        private val KEY_WATCH_HISTORY = stringPreferencesKey("watch_history")
        private val KEY_SEARCH_HISTORY = stringPreferencesKey("search_history")
        private val KEY_DOWNLOAD_TASKS = stringPreferencesKey("download_tasks")

        const val MAX_SEARCH_HISTORY = 10

        const val LOCAL_M3U_SCHEME = "localfile://"
        private const val LOCAL_M3U_DIR = "local_m3u"

        val BUILTIN_DEFAULT_VOD_SOURCES = listOf(
            SourceConfig(
                key = "builtin_vod_xigua",
                name = "西瓜",
                url = "https://caiji.xgzyapi.com/api.php/provide/vod",
                isAdult = false,
                origin = "default",
            ),
            SourceConfig(
                key = "builtin_vod_liangzi",
                name = "量子",
                url = "https://cj.lziapi.com/api.php/provide/vod",
                isAdult = false,
                origin = "default",
            ),
            SourceConfig(
                key = "builtin_vod_uku",
                name = "U酷",
                url = "https://api.ukuapi88.com/api.php/provide/vod",
                isAdult = false,
                origin = "default",
            ),
            SourceConfig(
                key = "builtin_vod_dytt",
                name = "电影天堂",
                url = "https://caiji.dyttzyapi.com/api.php/provide/vod",
                isAdult = false,
                origin = "default",
            ),
            SourceConfig(
                key = "builtin_vod_feifan",
                name = "非凡",
                url = "https://api.ffzyapi.com/api.php/provide/vod",
                isAdult = false,
                origin = "default",
            ),
            SourceConfig(
                key = "builtin_vod_ruyi",
                name = "如意",
                url = "https://cj.rycjapi.com/api.php/provide/vod",
                isAdult = false,
                origin = "default",
            ),
            SourceConfig(
                key = "builtin_vod_baofeng",
                name = "暴风",
                url = "https://bfzyapi.com/api.php/provide/vod",
                isAdult = false,
                origin = "default",
            ),
            SourceConfig(
                key = "builtin_vod_modu",
                name = "魔都",
                url = "https://www.mdzyapi.com/api.php/provide/vod",
                isAdult = false,
                origin = "default",
            ),
            SourceConfig(
                key = "builtin_vod_jinying",
                name = "金庸",
                url = "https://jinyingzy.com/api.php/provide/vod",
                isAdult = false,
                origin = "default",
            ),
            SourceConfig(
                key = "builtin_vod_haohua",
                name = "豪华",
                url = "https://hhzyapi.com/api.php/provide/vod",
                isAdult = false,
                origin = "default",
            ),
        )

        private val BUILTIN_VOD_URL_SET: Set<String> =
            BUILTIN_DEFAULT_VOD_SOURCES.map { it.url.trimEnd('/').lowercase() }.toSet()

        fun isBuiltinVodUrl(url: String): Boolean =
            BUILTIN_VOD_URL_SET.contains(url.trim().trimEnd('/').lowercase())

        val BUILTIN_DEFAULT_LIVE_SOURCES = listOf(
            LiveSourceConfig(
                key = "builtin_guovin",
                name = "Guovin (主力)",
                url = "https://cdn.jsdmirror.com/gh/Guovin/iptv-api@gd/output/result.m3u",
                origin = "default",
            ),
            LiveSourceConfig(
                key = "builtin_iptv_org",
                name = "iptv-org (国际)",
                url = "https://cdn.jsdmirror.com/gh/iptv-org/iptv@gh-pages/index.m3u",
                origin = "default",
            ),
        )
    }

    val serverConfigFlow: Flow<ServerConnectionConfig> = context.dataStore.data.map { prefs ->
        prefs[KEY_SERVER_CONFIG]?.let { raw ->
            runCatching { json.decodeFromString<ServerConnectionConfig>(raw) }.getOrNull()
        } ?: ServerConnectionConfig()
    }

    val customVodSourcesFlow: Flow<List<SourceConfig>> = context.dataStore.data.map { prefs ->
        prefs[KEY_CUSTOM_VOD_SOURCES]?.let { raw ->
            runCatching { json.decodeFromString<List<SourceConfig>>(raw) }.getOrNull()
        } ?: emptyList()
    }

    val disabledVodKeysFlow: Flow<Set<String>> = context.dataStore.data.map { prefs ->
        prefs[KEY_DISABLED_VOD_KEYS]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw).toSet() }.getOrNull()
        } ?: emptySet()
    }

    val customLiveSourcesFlow: Flow<List<LiveSourceConfig>> = context.dataStore.data.map { prefs ->
        prefs[KEY_CUSTOM_LIVE_SOURCES]?.let { raw ->
            runCatching { json.decodeFromString<List<LiveSourceConfig>>(raw) }.getOrNull()
        } ?: emptyList()
    }

    val favoriteChannelsFlow: Flow<Set<String>> = context.dataStore.data.map { prefs ->
        prefs[KEY_FAVORITE_CHANNELS]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw).toSet() }.getOrNull()
        } ?: emptySet()
    }

    val vodFavoritesFlow: Flow<List<VodFavoriteItem>> = context.dataStore.data.map { prefs ->
        prefs[KEY_VOD_FAVORITES]?.let { raw ->
            runCatching { json.decodeFromString<List<VodFavoriteItem>>(raw) }.getOrNull()
        } ?: emptyList()
    }

    /** 按标准化片名独立存储的「跳过片头秒数」映射 */
    val vodSkipIntrosFlow: Flow<Map<String, Int>> = context.dataStore.data.map { prefs ->
        prefs[KEY_VOD_SKIP_INTROS]?.let { raw ->
            runCatching { json.decodeFromString<Map<String, Int>>(raw) }.getOrNull()
        } ?: emptyMap()
    }

    /** 按标准化片名独立存储的「跳过片尾剩余秒数」映射 */
    val vodSkipOutrosFlow: Flow<Map<String, Int>> = context.dataStore.data.map { prefs ->
        prefs[KEY_VOD_SKIP_OUTROS]?.let { raw ->
            runCatching { json.decodeFromString<Map<String, Int>>(raw) }.getOrNull()
        } ?: emptyMap()
    }

    val lastLivePlaybackFlow: Flow<LastLivePlayback?> = context.dataStore.data.map { prefs ->
        prefs[KEY_LAST_LIVE_PLAYBACK]?.let { raw ->
            runCatching { json.decodeFromString<LastLivePlayback>(raw) }.getOrNull()
        }
    }

    val watchHistoryFlow: Flow<List<WatchHistoryItem>> = context.dataStore.data.map { prefs ->
        prefs[KEY_WATCH_HISTORY]?.let { raw ->
            runCatching { json.decodeFromString<List<WatchHistoryItem>>(raw) }.getOrNull()
        } ?: emptyList()
    }

    val searchHistoryFlow: Flow<List<String>> = context.dataStore.data.map { prefs ->
        prefs[KEY_SEARCH_HISTORY]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        } ?: emptyList()
    }

    val downloadTasksFlow: Flow<List<DownloadTask>> = context.dataStore.data.map { prefs ->
        prefs[KEY_DOWNLOAD_TASKS]?.let { raw ->
            runCatching { json.decodeFromString<List<DownloadTask>>(raw) }.getOrNull()
        } ?: emptyList()
    }

    suspend fun saveServerConfig(config: ServerConnectionConfig) {
        context.dataStore.edit { it[KEY_SERVER_CONFIG] = json.encodeToString(config) }
    }

    suspend fun saveCustomVodSources(sources: List<SourceConfig>) {
        context.dataStore.edit { it[KEY_CUSTOM_VOD_SOURCES] = json.encodeToString(sources) }
    }

    suspend fun saveDisabledVodKeys(keys: Set<String>) {
        context.dataStore.edit { it[KEY_DISABLED_VOD_KEYS] = json.encodeToString(keys.toList()) }
    }

    suspend fun saveCustomLiveSources(sources: List<LiveSourceConfig>) {
        context.dataStore.edit { it[KEY_CUSTOM_LIVE_SOURCES] = json.encodeToString(sources) }
    }

    suspend fun saveFavoriteChannels(urls: Set<String>) {
        context.dataStore.edit { it[KEY_FAVORITE_CHANNELS] = json.encodeToString(urls.toList()) }
    }

    suspend fun saveVodFavorites(items: List<VodFavoriteItem>) {
        context.dataStore.edit { it[KEY_VOD_FAVORITES] = json.encodeToString(items.take(80)) }
    }

    suspend fun saveVodSkipIntros(map: Map<String, Int>) {
        val trimmed = if (map.size > 200) {
            map.entries.toList().takeLast(200).associate { it.key to it.value }
        } else map
        context.dataStore.edit { it[KEY_VOD_SKIP_INTROS] = json.encodeToString(trimmed) }
    }

    suspend fun saveVodSkipOutros(map: Map<String, Int>) {
        val trimmed = if (map.size > 200) {
            map.entries.toList().takeLast(200).associate { it.key to it.value }
        } else map
        context.dataStore.edit { it[KEY_VOD_SKIP_OUTROS] = json.encodeToString(trimmed) }
    }

    suspend fun saveLastLivePlayback(last: LastLivePlayback) {
        context.dataStore.edit { it[KEY_LAST_LIVE_PLAYBACK] = json.encodeToString(last) }
    }

    suspend fun saveWatchHistory(items: List<WatchHistoryItem>) {
        context.dataStore.edit { it[KEY_WATCH_HISTORY] = json.encodeToString(items.take(40)) }
    }

    suspend fun saveSearchHistory(items: List<String>) {
        val cleaned = items.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_SEARCH_HISTORY)
        context.dataStore.edit { it[KEY_SEARCH_HISTORY] = json.encodeToString(cleaned) }
    }

    suspend fun saveDownloadTasks(tasks: List<DownloadTask>) {
        context.dataStore.edit { it[KEY_DOWNLOAD_TASKS] = json.encodeToString(tasks) }
    }

    // ==================== Local M3U File Persistence ====================

    private fun localM3uDir(): File {
        return File(context.filesDir, LOCAL_M3U_DIR).apply { if (!exists()) mkdirs() }
    }

    suspend fun saveLocalM3uFile(displayName: String, content: String): String = withContext(Dispatchers.IO) {
        val safeBase = displayName
            .substringBeforeLast('.')
            .replace(Regex("[^a-zA-Z0-9_\\u4e00-\\u9fa5-]"), "_")
            .take(40)
            .ifBlank { "playlist" }
        val fileName = "${safeBase}_${System.currentTimeMillis()}.m3u"
        File(localM3uDir(), fileName).writeText(content, Charsets.UTF_8)
        "$LOCAL_M3U_SCHEME$fileName"
    }

    fun readLocalM3uFile(localUri: String): String? {
        if (!localUri.startsWith(LOCAL_M3U_SCHEME)) return null
        val fileName = localUri.removePrefix(LOCAL_M3U_SCHEME).substringAfterLast('/')
        val file = File(localM3uDir(), fileName)
        return if (file.exists() && file.isFile) file.readText(Charsets.UTF_8) else null
    }

    fun deleteLocalM3uFile(localUri: String) {
        if (!localUri.startsWith(LOCAL_M3U_SCHEME)) return
        val fileName = localUri.removePrefix(LOCAL_M3U_SCHEME).substringAfterLast('/')
        runCatching { File(localM3uDir(), fileName).delete() }
    }
}
