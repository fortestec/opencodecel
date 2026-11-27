package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.SavedTunnel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "opencode_remote_prefs")

class ConnectionPreferences(private val context: Context) {

    private object Keys {
        val ACTIVE_URL = stringPreferencesKey("active_ngrok_url")
        val RECENT_TUNNELS = stringPreferencesKey("recent_tunnels_json")
        val LAST_SESSION_ID = stringPreferencesKey("last_session_id")
        val CUSTOM_DIRECTORY = stringPreferencesKey("custom_directory")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
    }

    val activeUrl: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[Keys.ACTIVE_URL] ?: ""
    }

    val recentTunnels: Flow<List<SavedTunnel>> = context.dataStore.data.map { prefs ->
        parseTunnels(prefs[Keys.RECENT_TUNNELS])
    }

    val lastSessionId: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[Keys.LAST_SESSION_ID]
    }

    val customDirectory: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[Keys.CUSTOM_DIRECTORY]?.takeIf { it.isNotBlank() }
    }

    val isDarkTheme: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.DARK_THEME] ?: true
    }

    suspend fun saveConnection(url: String, label: String) {
        val cleanUrl = url.trim().trimEnd('/')
        context.dataStore.edit { prefs ->
            prefs[Keys.ACTIVE_URL] = cleanUrl
            val existing = parseTunnels(prefs[Keys.RECENT_TUNNELS]).toMutableList()
            existing.removeAll { it.url.equals(cleanUrl, ignoreCase = true) }
            existing.add(
                0,
                SavedTunnel(
                    url = cleanUrl,
                    label = label.ifBlank { extractHostLabel(cleanUrl) },
                    lastConnectedAt = System.currentTimeMillis()
                )
            )
            prefs[Keys.RECENT_TUNNELS] = serializeTunnels(existing.take(8))
        }
    }

    suspend fun removeSavedTunnel(url: String) {
        context.dataStore.edit { prefs ->
            val existing = parseTunnels(prefs[Keys.RECENT_TUNNELS]).toMutableList()
            existing.removeAll { it.url.equals(url, ignoreCase = true) }
            prefs[Keys.RECENT_TUNNELS] = serializeTunnels(existing)
            if (prefs[Keys.ACTIVE_URL].equals(url, ignoreCase = true)) {
                prefs.remove(Keys.ACTIVE_URL)
            }
        }
    }

    suspend fun saveLastSessionId(sessionId: String?) {
        context.dataStore.edit { prefs ->
            if (sessionId.isNullOrBlank()) {
                prefs.remove(Keys.LAST_SESSION_ID)
            } else {
                prefs[Keys.LAST_SESSION_ID] = sessionId
            }
        }
    }

    suspend fun saveCustomDirectory(directory: String?) {
        context.dataStore.edit { prefs ->
            if (directory.isNullOrBlank()) {
                prefs.remove(Keys.CUSTOM_DIRECTORY)
            } else {
                prefs[Keys.CUSTOM_DIRECTORY] = directory.trim()
            }
        }
    }

    suspend fun setDarkTheme(dark: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DARK_THEME] = dark
        }
    }

    private fun parseTunnels(raw: String?): List<SavedTunnel> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val url = obj.optString("url")
                    if (url.isNotBlank()) {
                        add(
                            SavedTunnel(
                                url = url,
                                label = obj.optString("label", extractHostLabel(url)),
                                lastConnectedAt = obj.optLong("lastConnectedAt", 0L)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializeTunnels(tunnels: List<SavedTunnel>): String {
        val arr = JSONArray()
        tunnels.forEach { tunnel ->
            arr.put(
                JSONObject().apply {
                    put("url", tunnel.url)
                    put("label", tunnel.label)
                    put("lastConnectedAt", tunnel.lastConnectedAt)
                }
            )
        }
        return arr.toString()
    }

    private fun extractHostLabel(url: String): String {
        return url.removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .ifBlank { "Meu PC" }
    }
}
