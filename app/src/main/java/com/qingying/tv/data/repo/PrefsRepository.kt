package com.qingying.tv.data.repo

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.qingying.tv.data.model.PlaylistSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore by preferencesDataStore(name = "tvlive_settings")

/** 用户配置存储：订阅源、收藏、上次频道、各项开关 */
class PrefsRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val SUBS = stringPreferencesKey("user_sources")          // JSON 数组
        val FAVORITES = stringPreferencesKey("favorites")        // 换行分隔的频道 id
        val LAST_CHANNEL = stringPreferencesKey("last_channel")  // 频道 id
        val BUILTIN_ENABLED = booleanPreferencesKey("builtin_enabled")
        val EPG_ENABLED = booleanPreferencesKey("epg_enabled")
        val FAILOVER_ENABLED = booleanPreferencesKey("failover_enabled")
        val BACKGROUND_PLAY = booleanPreferencesKey("background_play")  // 退到后台是否继续播放（默认关，TV 省资源）
        val HTTPS_ONLY = booleanPreferencesKey("https_only")             // 仅加载 https/asset 源与线路（默认关，保功能）
        val BOOT_START = booleanPreferencesKey("boot_start")             // 开机自启（默认关，尊重用户选择）
    }

    // ---- 订阅源 ----
    val userSources: Flow<List<PlaylistSource>> = context.dataStore.data.map { prefs ->
        runCatching {
            json.decodeFromString<List<PlaylistSource>>(prefs[Keys.SUBS] ?: "[]")
        }.getOrDefault(emptyList())
    }

    suspend fun saveUserSources(sources: List<PlaylistSource>) {
        context.dataStore.edit { it[Keys.SUBS] = json.encodeToString(sources) }
    }

    suspend fun addSubscription(name: String, url: String) {
        val list = userSources.first().toMutableList()
        if (list.none { it.url == url }) {
            list.add(PlaylistSource(name = name.ifBlank { "订阅${list.size + 1}" }, url = url))
            saveUserSources(list)
        }
    }

    suspend fun clearSubscriptions() = saveUserSources(emptyList())

    // ---- 收藏 ----
    val favoriteIds: Flow<Set<String>> = context.dataStore.data.map { prefs ->
        (prefs[Keys.FAVORITES] ?: "").split('\n').filter { it.isNotBlank() }.toSet()
    }

    suspend fun toggleFavorite(channelId: String): Boolean {
        val cur = favoriteIds.first().toMutableSet()
        val added = if (cur.contains(channelId)) { cur.remove(channelId); false } else { cur.add(channelId); true }
        context.dataStore.edit { it[Keys.FAVORITES] = cur.joinToString("\n") }
        return added
    }

    // ---- 上次播放频道 ----
    suspend fun setLastChannel(channelId: String) {
        context.dataStore.edit { it[Keys.LAST_CHANNEL] = channelId }
    }

    suspend fun getLastChannel(): String? {
        return context.dataStore.data.first()[Keys.LAST_CHANNEL]
    }

    // ---- 开关 ----
    val builtinEnabled: Flow<Boolean> = context.dataStore.data.map { it[Keys.BUILTIN_ENABLED] ?: true }
    val epgEnabled: Flow<Boolean> = context.dataStore.data.map { it[Keys.EPG_ENABLED] ?: true }
    val failoverEnabled: Flow<Boolean> = context.dataStore.data.map { it[Keys.FAILOVER_ENABLED] ?: true }
    val backgroundPlay: Flow<Boolean> = context.dataStore.data.map { it[Keys.BACKGROUND_PLAY] ?: false }
    val httpsOnly: Flow<Boolean> = context.dataStore.data.map { it[Keys.HTTPS_ONLY] ?: false }
    val bootStart: Flow<Boolean> = context.dataStore.data.map { it[Keys.BOOT_START] ?: false }

    suspend fun setBuiltinEnabled(v: Boolean) = context.dataStore.edit { it[Keys.BUILTIN_ENABLED] = v }
    suspend fun setBootStart(v: Boolean) = context.dataStore.edit { it[Keys.BOOT_START] = v }
    suspend fun setEpgEnabled(v: Boolean) = context.dataStore.edit { it[Keys.EPG_ENABLED] = v }
    suspend fun setFailoverEnabled(v: Boolean) = context.dataStore.edit { it[Keys.FAILOVER_ENABLED] = v }
    suspend fun setBackgroundPlay(v: Boolean) = context.dataStore.edit { it[Keys.BACKGROUND_PLAY] = v }
    suspend fun setHttpsOnly(v: Boolean) = context.dataStore.edit { it[Keys.HTTPS_ONLY] = v }

    private val linePrefs by lazy {
        context.getSharedPreferences("channel_preferred_lines", Context.MODE_PRIVATE)
    }

    fun getPreferredLineUrl(channelId: String): String? =
        linePrefs.getString(channelId, null)?.takeIf { it.isNotBlank() }

    fun setPreferredLineUrl(channelId: String, url: String) {
        if (url.isNotBlank()) linePrefs.edit().putString(channelId, url).apply()
    }
}
