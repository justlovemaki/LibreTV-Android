package com.libretv.android.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.libretv.android.data.model.LiveSourceConfig
import com.libretv.android.data.model.ServerConnectionConfig
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.data.model.WatchHistoryItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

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
        private val KEY_WATCH_HISTORY = stringPreferencesKey("watch_history")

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
            LiveSourceConfig(
                key = "builtin_rivens7",
                name = "Rivens7 直播源",
                url = "https://cdn.jsdmirror.com/gh/Rivens7/Livelist@main/IPTV.m3u",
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

    val watchHistoryFlow: Flow<List<WatchHistoryItem>> = context.dataStore.data.map { prefs ->
        prefs[KEY_WATCH_HISTORY]?.let { raw ->
            runCatching { json.decodeFromString<List<WatchHistoryItem>>(raw) }.getOrNull()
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

    suspend fun saveWatchHistory(items: List<WatchHistoryItem>) {
        context.dataStore.edit { it[KEY_WATCH_HISTORY] = json.encodeToString(items.take(40)) }
    }
}
