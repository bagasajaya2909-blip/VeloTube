package app.velotube.player.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.velotube.player.core.model.AccentKey
import app.velotube.player.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.veloDataStore: DataStore<Preferences> by preferencesDataStore(name = "velotube_prefs")

data class VeloPreferencesState(
    val activeProfileId: String = DEFAULT_PROFILE_ID,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val useDynamicColor: Boolean = false,
    val accentKey: AccentKey = AccentKey.CRIMSON,
    val historyPaused: Boolean = false,
    val incognitoMode: Boolean = false,
    val wifiOnlyDownload: Boolean = true,
    val sponsorBlockEnabled: Boolean = true,
    val syncedPlaylistsJson: String = "[]",
    val lastYouTubeSyncMs: Long = 0L,
) {
    companion object {
        const val DEFAULT_PROFILE_ID = "default"
    }
}

class VeloPreferences(private val context: Context) {

    private object Keys {
        val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val ACCENT_KEY = stringPreferencesKey("accent_key")
        val HISTORY_PAUSED = booleanPreferencesKey("history_paused")
        val INCOGNITO_MODE = booleanPreferencesKey("incognito_mode")
        val WIFI_ONLY_DOWNLOAD = booleanPreferencesKey("wifi_only_download")
        val SPONSOR_BLOCK_ENABLED = booleanPreferencesKey("sponsor_block_enabled")
        val SYNCED_PLAYLISTS_JSON = stringPreferencesKey("synced_playlists_json")
        val LAST_YOUTUBE_SYNC_MS = longPreferencesKey("last_youtube_sync_ms")
    }

    val state: Flow<VeloPreferencesState> = context.veloDataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .map { prefs ->
            VeloPreferencesState(
                activeProfileId = prefs[Keys.ACTIVE_PROFILE_ID] ?: VeloPreferencesState.DEFAULT_PROFILE_ID,
                themeMode = runCatching {
                    ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name)
                }.getOrDefault(ThemeMode.DARK),
                useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: false,
                accentKey = runCatching {
                    AccentKey.valueOf(prefs[Keys.ACCENT_KEY] ?: AccentKey.CRIMSON.name)
                }.getOrDefault(AccentKey.CRIMSON),
                historyPaused = prefs[Keys.HISTORY_PAUSED] ?: false,
                incognitoMode = prefs[Keys.INCOGNITO_MODE] ?: false,
                wifiOnlyDownload = prefs[Keys.WIFI_ONLY_DOWNLOAD] ?: true,
                sponsorBlockEnabled = prefs[Keys.SPONSOR_BLOCK_ENABLED] ?: true,
                syncedPlaylistsJson = prefs[Keys.SYNCED_PLAYLISTS_JSON] ?: "[]",
                lastYouTubeSyncMs = prefs[Keys.LAST_YOUTUBE_SYNC_MS] ?: 0L,
            )
        }

    suspend fun setActiveProfileId(profileId: String) {
        context.veloDataStore.edit { it[Keys.ACTIVE_PROFILE_ID] = profileId }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.veloDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        context.veloDataStore.edit { it[Keys.USE_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setAccentKey(accent: AccentKey) {
        context.veloDataStore.edit { it[Keys.ACCENT_KEY] = accent.name }
    }

    suspend fun setHistoryPaused(paused: Boolean) {
        context.veloDataStore.edit { it[Keys.HISTORY_PAUSED] = paused }
    }

    suspend fun setIncognitoMode(enabled: Boolean) {
        context.veloDataStore.edit { it[Keys.INCOGNITO_MODE] = enabled }
    }

    suspend fun setWifiOnlyDownload(wifiOnly: Boolean) {
        context.veloDataStore.edit { it[Keys.WIFI_ONLY_DOWNLOAD] = wifiOnly }
    }

    suspend fun setSponsorBlockEnabled(enabled: Boolean) {
        context.veloDataStore.edit { it[Keys.SPONSOR_BLOCK_ENABLED] = enabled }
    }

    suspend fun setSyncedPlaylistsJson(json: String) {
        context.veloDataStore.edit { it[Keys.SYNCED_PLAYLISTS_JSON] = json }
    }

    suspend fun setLastYouTubeSyncMs(timestampMs: Long) {
        context.veloDataStore.edit { it[Keys.LAST_YOUTUBE_SYNC_MS] = timestampMs }
    }
}
