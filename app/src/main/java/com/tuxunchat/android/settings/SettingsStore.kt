package com.tuxunchat.android.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Small user preferences: haptics master switch + appearance. */
class SettingsStore(context: Context) {

    private val store = context.applicationContext.dataStore

    val vibrationEnabled: Flow<Boolean> =
        store.data.map { it[KEY_VIBRATION] ?: true }

    val dynamicColor: Flow<Boolean> =
        store.data.map { it[KEY_DYNAMIC_COLOR] ?: false }

    suspend fun setVibrationEnabled(value: Boolean) {
        store.edit { it[KEY_VIBRATION] = value }
    }

    suspend fun setDynamicColor(value: Boolean) {
        store.edit { it[KEY_DYNAMIC_COLOR] = value }
    }

    // ---- message notifications ----

    val notificationsEnabled: Flow<Boolean> =
        store.data.map { it[KEY_NOTIFICATIONS] ?: true }

    suspend fun setNotificationsEnabled(value: Boolean) {
        store.edit { it[KEY_NOTIFICATIONS] = value }
    }

    /** The runtime permission prompt is shown at most once, ever. */
    val notifPermissionAsked: Flow<Boolean> =
        store.data.map { it[KEY_NOTIF_ASKED] ?: false }

    suspend fun setNotifPermissionAsked() {
        store.edit { it[KEY_NOTIF_ASKED] = true }
    }

    // ---- local-only avatar fallback ----

    /**
     * True when the newest avatar only exists on this device because
     * its upload failed (bucket not open yet, or no network). The
     * profile page says so in plain words while this is set.
     */
    val avatarLocalOnly: Flow<Boolean> =
        store.data.map { it[KEY_AVATAR_LOCAL_ONLY] ?: false }

    suspend fun setAvatarLocalOnly(value: Boolean) {
        store.edit { it[KEY_AVATAR_LOCAL_ONLY] = value }
    }

    // ---- moments unread watermark (design card §5) ----

    val momentsLastSeenMs: Flow<Long> =
        store.data.map { it[KEY_MOMENTS_SEEN] ?: 0L }

    suspend fun markMomentsSeen(epochMs: Long) {
        store.edit { prefs ->
            val current = prefs[KEY_MOMENTS_SEEN] ?: 0L
            if (epochMs > current) prefs[KEY_MOMENTS_SEEN] = epochMs
        }
    }

    // ---- recent global searches (design card §9) ----

    val recentSearches: Flow<List<String>> =
        store.data.map { prefs ->
            prefs[KEY_RECENT_SEARCHES]
                ?.split("\n")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()
        }

    suspend fun rememberSearch(rawQuery: String) {
        val query = rawQuery.trim()
        if (query.isEmpty()) return
        val current = recentSearches.first()
        val next = (listOf(query) + current.filter { it != query }).take(MAX_RECENT_SEARCHES)
        store.edit { it[KEY_RECENT_SEARCHES] = next.joinToString("\n") }
    }

    private companion object {
        val KEY_VIBRATION = booleanPreferencesKey("vibration_enabled")
        val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val KEY_NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        val KEY_NOTIF_ASKED = booleanPreferencesKey("notif_permission_asked")
        val KEY_AVATAR_LOCAL_ONLY = booleanPreferencesKey("avatar_local_only")
        val KEY_MOMENTS_SEEN = longPreferencesKey("moments_last_seen_ms")
        val KEY_RECENT_SEARCHES = stringPreferencesKey("recent_searches")
        const val MAX_RECENT_SEARCHES = 8
    }
}
