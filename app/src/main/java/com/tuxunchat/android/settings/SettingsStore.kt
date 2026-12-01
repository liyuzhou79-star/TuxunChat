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

    // ---- quiet hours (design card §31.3.1) ----

    val quietHoursEnabled: Flow<Boolean> =
        store.data.map { it[KEY_QUIET_ENABLED] ?: false }

    val quietHoursStart: Flow<Int> =
        store.data.map { it[KEY_QUIET_START] ?: 23 }

    val quietHoursEnd: Flow<Int> =
        store.data.map { it[KEY_QUIET_END] ?: 7 }

    suspend fun setQuietHours(enabled: Boolean, startHour: Int, endHour: Int) {
        store.edit { prefs ->
            prefs[KEY_QUIET_ENABLED] = enabled
            prefs[KEY_QUIET_START] = startHour.coerceIn(0, 23)
            prefs[KEY_QUIET_END] = endHour.coerceIn(0, 23)
        }
    }

    /** True when quiet hours are switched on and [hourOfDay] is inside the window (§31.3.1). */
    suspend fun quietHoursActiveNow(hourOfDay: Int): Boolean {
        if (!quietHoursEnabled.first()) return false
        return com.tuxunchat.android.util.NotifyRules.inQuietHours(
            hourOfDay, quietHoursStart.first(), quietHoursEnd.first()
        )
    }

    // ---- read receipts (design card §31.3.2) ----

    val sendReadReceipts: Flow<Boolean> =
        store.data.map { it[KEY_SEND_RECEIPTS] ?: true }

    suspend fun setSendReadReceipts(value: Boolean) {
        store.edit { it[KEY_SEND_RECEIPTS] = value }
    }

    // ---- hide in recents (design card §31.3.3) ----

    val hideInRecents: Flow<Boolean> =
        store.data.map { it[KEY_HIDE_RECENTS] ?: false }

    suspend fun setHideInRecents(value: Boolean) {
        store.edit { it[KEY_HIDE_RECENTS] = value }
    }

    // ---- media cache limit (design card §31.3.4); 0 = never trim ----

    val cacheLimitMb: Flow<Int> =
        store.data.map { it[KEY_CACHE_LIMIT_MB] ?: 0 }

    suspend fun setCacheLimitMb(value: Int) {
        store.edit { it[KEY_CACHE_LIMIT_MB] = value }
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

    // ---- moments interaction watermark (design card §12.5) ----

    val momentsInteractionsSeenMs: Flow<Long> =
        store.data.map { it[KEY_INTERACTIONS_SEEN] ?: 0L }

    suspend fun markInteractionsSeen(epochMs: Long) {
        store.edit { prefs ->
            val current = prefs[KEY_INTERACTIONS_SEEN] ?: 0L
            if (epochMs > current) prefs[KEY_INTERACTIONS_SEEN] = epochMs
        }
    }

    // ---- global chat background (design card §12.6) ----

    /** Absolute path of the custom chat background image, or null for the default plain background. */
    val chatBackgroundPath: Flow<String?> =
        store.data.map { it[KEY_CHAT_BACKGROUND] }

    suspend fun setChatBackgroundPath(path: String?) {
        store.edit { prefs ->
            if (path == null) {
                prefs.remove(KEY_CHAT_BACKGROUND)
            } else {
                prefs[KEY_CHAT_BACKGROUND] = path
            }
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

    // ---- dismissed site announcements (design card §30.6) ----

    /**
     * "uid|text-hash" keys of announcements this device has
     * dismissed. Keyed by account AND text: a new announcement
     * (different text, different hash) shows again, and another
     * account on the same phone keeps its own unread state.
     */
    val announcementDismissed: Flow<Set<String>> =
        store.data.map { prefs ->
            prefs[KEY_ANNOUNCEMENT_DISMISSED]
                ?.split("\n")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()
        }

    suspend fun dismissAnnouncement(key: String) {
        val current = announcementDismissed.first()
        if (key in current) return
        val next = (current + key).toList().takeLast(MAX_ANNOUNCEMENT_KEYS)
        store.edit { it[KEY_ANNOUNCEMENT_DISMISSED] = next.joinToString("\n") }
    }

    private companion object {
        val KEY_VIBRATION = booleanPreferencesKey("vibration_enabled")
        val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val KEY_NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        val KEY_NOTIF_ASKED = booleanPreferencesKey("notif_permission_asked")
        val KEY_AVATAR_LOCAL_ONLY = booleanPreferencesKey("avatar_local_only")
        val KEY_MOMENTS_SEEN = longPreferencesKey("moments_last_seen_ms")
        val KEY_INTERACTIONS_SEEN = longPreferencesKey("moments_interactions_last_seen_ms")
        val KEY_CHAT_BACKGROUND = stringPreferencesKey("chat_background_path")
        val KEY_RECENT_SEARCHES = stringPreferencesKey("recent_searches")
        val KEY_ANNOUNCEMENT_DISMISSED = stringPreferencesKey("announcement_dismissed")
        val KEY_QUIET_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        val KEY_QUIET_START = androidx.datastore.preferences.core.intPreferencesKey("quiet_hours_start")
        val KEY_QUIET_END = androidx.datastore.preferences.core.intPreferencesKey("quiet_hours_end")
        val KEY_SEND_RECEIPTS = booleanPreferencesKey("send_read_receipts")
        val KEY_HIDE_RECENTS = booleanPreferencesKey("hide_in_recents")
        val KEY_CACHE_LIMIT_MB = androidx.datastore.preferences.core.intPreferencesKey("cache_limit_mb")
        const val MAX_RECENT_SEARCHES = 8
        const val MAX_ANNOUNCEMENT_KEYS = 32
    }
}
