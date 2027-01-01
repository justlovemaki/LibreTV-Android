package com.libretv.android.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.libretv.android.data.config.AppEndpoints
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
        private val KEY_VOD_SOURCE_ORDER = stringPreferencesKey("vod_source_order")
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

        val BUILTIN_DEFAULT_VOD_SOURCES: List<SourceConfig> = AppEndpoints.BUILTIN_VOD_SOURCES

        fun normalizeVodUrl(url: String): String = url.trim().trimEnd('/').lowercase()

        private val BUILTIN_VOD_URL_SET: Set<String> =
            BUILTIN_DEFAULT_VOD_SOURCES.map { normalizeVodUrl(it.url) }.toSet()

        fun isBuiltinVodUrl(url: String): Boolean =
            BUILTIN_VOD_URL_SET.contains(normalizeVodUrl(url))

        val BUILTIN_DEFAULT_LIVE_SOURCES: List<LiveSourceConfig> = AppEndpoints.BUILTIN_LIVE_SOURCES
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

    /** 全部点播源（含内置与自定义混排）的持久化顺序（存标准化 URL） */
    val vodSourceOrderFlow: Flow<List<String>> = context.dataStore.data.map { prefs ->
        prefs[KEY_VOD_SOURCE_ORDER]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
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

    suspend fun saveVodSourceOrder(orderUrls: List<String>) {
        val cleaned = orderUrls.map { normalizeVodUrl(it) }.filter { it.isNotEmpty() }.distinct()
        context.dataStore.edit { it[KEY_VOD_SOURCE_ORDER] = json.encodeToString(cleaned) }
    }

    /** 在 DataStore 事务内原子调整点播源顺序，避免快速连点上移/下移丢步 */
    suspend fun reorderVodSource(
        currentAllUrls: List<String>,
        targetUrl: String,
        transform: (MutableList<String>, Int) -> Unit,
    ): Boolean {
        var changed = false
        context.dataStore.edit { prefs ->
            val saved = prefs[KEY_VOD_SOURCE_ORDER]?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
            }.orEmpty()
            val allNorm = currentAllUrls.map { normalizeVodUrl(it) }.filter { it.isNotEmpty() }.distinct()
            val merged = if (saved.isEmpty()) {
                allNorm.toMutableList()
            } else {
                val rankMap = saved.withIndex().associate { it.value to it.index }
                allNorm.sortedBy { rankMap[it] ?: Int.MAX_VALUE }.toMutableList()
            }
            val idx = merged.indexOf(normalizeVodUrl(targetUrl))
            if (idx >= 0) {
                val before = merged.toList()
                transform(merged, idx)
                if (merged != before) {
                    prefs[KEY_VOD_SOURCE_ORDER] = json.encodeToString(merged)
                    changed = true
                }
            }
        }
        return changed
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
        context.dataStore.edit { it[KEY_VOD_FAVORITES] = json.encodeToString(items.take(200)) }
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
