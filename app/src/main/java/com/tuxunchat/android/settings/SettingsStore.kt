package com.tuxunchat.android.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler {
        // §51 F4: a damaged preferences file used to throw
        // CorruptionException into every collector — the settings
        // layer was the one persistent layer with no fallback, and
        // the screens reading it could crash on every launch.
        // Resetting to empty preferences keeps the app alive
        // (every read in this store has a default); the recovery
        // is announced through the §51 F2 notice. No Context is
        // available inside the handler, so the record starts in
        // memory and is flushed to disk on the next account bind.
        com.tuxunchat.android.util.StoreRecovery.recordInMemory(
            com.tuxunchat.android.util.StoreRecovery.SETTINGS
        )
        emptyPreferences()
    }
)

/** Small user preferences: haptics master switch + appearance. */
class SettingsStore(context: Context) {

    private val appContext = context.applicationContext
    private val store = context.applicationContext.dataStore

    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    /**
     * Audit D7: the values below describe ONE account, not
     * the device — the moments watermarks, recent searches, the
     * local-only avatar flag, the chat background and (§38) the
     * incoming-call ringtone. They live
     * under per-account keys once an account is bound; the first
     * account bound after the upgrade adopts the legacy global
     * values (same one-way adoption as AccountScope's files).
     */
    @Volatile
    private var boundUid: String? = null

    fun bindAccount(uid: String?) {
        boundUid = uid
        // §51 F4: persist any in-memory recovery records (the
        // corruption handler has no Context of its own).
        com.tuxunchat.android.util.StoreRecovery.flush(appContext)
        if (uid == null) return
        scope.launch {
            store.edit { prefs ->
                adopt(prefs, KEY_AVATAR_LOCAL_ONLY, booleanPreferencesKey("avatar_local_only_$uid"))
                adopt(prefs, KEY_MOMENTS_SEEN, longPreferencesKey("moments_last_seen_ms_$uid"))
                adopt(prefs, KEY_INTERACTIONS_SEEN, longPreferencesKey("moments_interactions_last_seen_ms_$uid"))
                adopt(prefs, KEY_CHAT_BACKGROUND, stringPreferencesKey("chat_background_path_$uid"))
                adopt(prefs, KEY_RECENT_SEARCHES, stringPreferencesKey("recent_searches_$uid"))
                // §130 F2: the recent-status-emojis key is per-account
                // like its siblings — it used to be missing from this
                // adoption list, so the legacy "recently used" row
                // reset on the first bind after the upgrade.
                adopt(prefs, KEY_RECENT_STATUS_EMOJIS, stringPreferencesKey("recent_status_emojis_$uid"))
                adopt(prefs, KEY_CALL_RINGTONE, stringPreferencesKey("call_ringtone_uri_$uid"))
                adopt(prefs, KEY_MEDIA_AUTOCLEAN, longPreferencesKey("media_autoclean_stamp_$uid"))
                adopt(prefs, KEY_MEDIA_OVERSINCE, longPreferencesKey("media_oversince_stamp_$uid"))
                // §121: the two wallet toggles are per-account from
                // the first version (no legacy value ever existed,
                // but adopt() keeps the shape — a fresh account
                // simply starts with the defaults).
                adopt(prefs, KEY_TCPAY_BALANCE_HIDDEN, booleanPreferencesKey("tcpay_balance_hidden_$uid"))
                adopt(prefs, KEY_TCPAY_CHECKIN_REMINDER, booleanPreferencesKey("tcpay_checkin_reminder_$uid"))
            }
        }
    }

    /**
     * Drops every per-account key of [uid] (§51 F3): removing an
     * account from this device deleted its files but used to leave
     * these scoped keys behind as orphans in this store.
     */
    fun forgetAccount(uid: String) {
        scope.launch {
            store.edit { prefs ->
                prefs.remove(booleanPreferencesKey("avatar_local_only_$uid"))
                prefs.remove(longPreferencesKey("moments_last_seen_ms_$uid"))
                prefs.remove(longPreferencesKey("moments_interactions_last_seen_ms_$uid"))
                prefs.remove(stringPreferencesKey("chat_background_path_$uid"))
                prefs.remove(stringPreferencesKey("recent_searches_$uid"))
                // §130 F2: the recent-status-emojis scoped key used to
                // survive account removal while every sibling key was
                // dropped (same class as the §124 F3 file leak).
                prefs.remove(stringPreferencesKey("recent_status_emojis_$uid"))
                // §130 F2: the dismissed-announcements set is global
                // but keyed "uid|hash" — drop this account's entries
                // with it instead of leaving them orphaned.
                prefs[KEY_ANNOUNCEMENT_DISMISSED]
                    ?.split("\n")
                    ?.filter { it.isNotEmpty() && !it.startsWith("$uid|") }
                    ?.joinToString("\n")
                    ?.let { kept ->
                        if (kept.isEmpty()) prefs.remove(KEY_ANNOUNCEMENT_DISMISSED)
                        else prefs[KEY_ANNOUNCEMENT_DISMISSED] = kept
                    }
                prefs.remove(stringPreferencesKey("call_ringtone_uri_$uid"))
                prefs.remove(longPreferencesKey("media_autoclean_stamp_$uid"))
                prefs.remove(longPreferencesKey("media_oversince_stamp_$uid"))
                // §121: the wallet toggles are per-account.
                prefs.remove(booleanPreferencesKey("tcpay_balance_hidden_$uid"))
                prefs.remove(booleanPreferencesKey("tcpay_checkin_reminder_$uid"))
            }
        }
    }

    /** Copies the legacy global value into the per-account key (first binder only) and clears the global. */
    private fun <T> adopt(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        legacy: Preferences.Key<T>,
        scoped: Preferences.Key<T>
    ) {
        if (prefs[scoped] == null) {
            prefs[legacy]?.let { prefs[scoped] = it }
        }
        prefs.remove(legacy)
    }

    private fun avatarLocalOnlyKey(): Preferences.Key<Boolean> =
        boundUid?.let { booleanPreferencesKey("avatar_local_only_$it") } ?: KEY_AVATAR_LOCAL_ONLY

    private fun momentsSeenKey(): Preferences.Key<Long> =
        boundUid?.let { longPreferencesKey("moments_last_seen_ms_$it") } ?: KEY_MOMENTS_SEEN

    private fun interactionsSeenKey(): Preferences.Key<Long> =
        boundUid?.let { longPreferencesKey("moments_interactions_last_seen_ms_$it") } ?: KEY_INTERACTIONS_SEEN

    private fun chatBackgroundKey(): Preferences.Key<String> =
        boundUid?.let { stringPreferencesKey("chat_background_path_$it") } ?: KEY_CHAT_BACKGROUND

    private fun recentSearchesKey(): Preferences.Key<String> =
        boundUid?.let { stringPreferencesKey("recent_searches_$it") } ?: KEY_RECENT_SEARCHES

    private fun recentStatusEmojisKey(): Preferences.Key<String> =
        boundUid?.let { stringPreferencesKey("recent_status_emojis_$it") }
            ?: KEY_RECENT_STATUS_EMOJIS

    private fun callRingtoneKey(): Preferences.Key<String> =
        boundUid?.let { stringPreferencesKey("call_ringtone_uri_$it") } ?: KEY_CALL_RINGTONE

    private fun mediaAutocleanKey(): Preferences.Key<Long> =
        boundUid?.let { longPreferencesKey("media_autoclean_stamp_$it") } ?: KEY_MEDIA_AUTOCLEAN

    private fun mediaOversinceKey(): Preferences.Key<Long> =
        boundUid?.let { longPreferencesKey("media_oversince_stamp_$it") } ?: KEY_MEDIA_OVERSINCE

    // §121: the wallet's two per-account toggles — balance hidden
    // (the eye on the balance card) and the daily 20:00 check-in
    // reminder. Both default off; the wallet screen reads them.
    private fun tcpayBalanceHiddenKey(): Preferences.Key<Boolean> =
        boundUid?.let { booleanPreferencesKey("tcpay_balance_hidden_$it") } ?: KEY_TCPAY_BALANCE_HIDDEN

    private fun tcpayCheckinReminderKey(): Preferences.Key<Boolean> =
        boundUid?.let { booleanPreferencesKey("tcpay_checkin_reminder_$it") } ?: KEY_TCPAY_CHECKIN_REMINDER

    val tcpayBalanceHidden: Flow<Boolean> =
        store.data.map { it[tcpayBalanceHiddenKey()] ?: false }

    suspend fun setTcpayBalanceHidden(value: Boolean) {
        store.edit { it[tcpayBalanceHiddenKey()] = value }
    }

    val tcpayCheckinReminder: Flow<Boolean> =
        store.data.map { it[tcpayCheckinReminderKey()] ?: false }

    suspend fun setTcpayCheckinReminder(value: Boolean) {
        store.edit { it[tcpayCheckinReminderKey()] = value }
    }

    /**
     * When the media-quota auto-clean last ran for the bound
     * account, epoch ms (§60 F9 — the quota grace month must
     * survive restarts). 0 = never.
     */
    val mediaAutocleanStamp: Flow<Long> =
        store.data.map { it[mediaAutocleanKey()] ?: 0L }

    suspend fun setMediaAutocleanStamp(stampMs: Long) {
        store.edit { it[mediaAutocleanKey()] = stampMs }
    }

    /** Fire-and-forget variant for non-suspend callbacks (§60 F9). */
    fun persistMediaAutocleanStamp(stampMs: Long) {
        scope.launch { setMediaAutocleanStamp(stampMs) }
    }

    /**
     * Local mirror of the media-quota red-line crossing stamp
     * (§68 F2): the server column profiles.media_over_since is
     * the shared record, but a failed write to it must not reset
     * the grace clock — this per-account copy survives restarts
     * and the policy pass prefers whichever side has the stamp.
     * 0 = not over the line.
     */
    val mediaOversinceStamp: Flow<Long> =
        store.data.map { it[mediaOversinceKey()] ?: 0L }

    suspend fun setMediaOversinceStamp(stampMs: Long) {
        store.edit { it[mediaOversinceKey()] = stampMs }
    }

    /** Fire-and-forget variant for non-suspend callbacks (§68 F2). */
    fun persistMediaOversinceStamp(stampMs: Long) {
        scope.launch { setMediaOversinceStamp(stampMs) }
    }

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

    // ---- incoming call ringtone (design card §38.3) ----

    /**
     * The per-account custom incoming-call ringtone URI, or null
     * for the system default. Stored as a plain string; whether it
     * still resolves is re-checked at ring time (§38.4), so a
     * deleted file degrades to the default instead of silence.
     * Deliberately independent of the quiet-hours keys: the
     * ringtone decides WHAT rings, quiet hours decide WHETHER
     * message notifications pop — neither reads the other.
     */
    val callRingtoneUri: Flow<String?> =
        store.data.map { it[callRingtoneKey()] }

    suspend fun setCallRingtoneUri(uri: String?) {
        val key = callRingtoneKey()
        store.edit { prefs ->
            if (uri.isNullOrBlank()) {
                prefs.remove(key)
            } else {
                prefs[key] = uri
            }
        }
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
        store.data.map { it[avatarLocalOnlyKey()] ?: false }

    suspend fun setAvatarLocalOnly(value: Boolean) {
        store.edit { it[avatarLocalOnlyKey()] = value }
    }

    // ---- moments unread watermark (design card §5) ----

    val momentsLastSeenMs: Flow<Long> =
        store.data.map { it[momentsSeenKey()] ?: 0L }

    suspend fun markMomentsSeen(epochMs: Long) {
        val key = momentsSeenKey()
        store.edit { prefs ->
            val current = prefs[key] ?: 0L
            if (epochMs > current) prefs[key] = epochMs
        }
    }

    // ---- moments interaction watermark (design card §12.5) ----

    val momentsInteractionsSeenMs: Flow<Long> =
        store.data.map { it[interactionsSeenKey()] ?: 0L }

    suspend fun markInteractionsSeen(epochMs: Long) {
        val key = interactionsSeenKey()
        store.edit { prefs ->
            val current = prefs[key] ?: 0L
            if (epochMs > current) prefs[key] = epochMs
        }
    }

    // ---- global chat background (design card §12.6) ----

    /** Absolute path of the custom chat background image, or null for the default plain background. */
    val chatBackgroundPath: Flow<String?> =
        store.data.map { it[chatBackgroundKey()] }

    suspend fun setChatBackgroundPath(path: String?) {
        val key = chatBackgroundKey()
        store.edit { prefs ->
            if (path == null) {
                prefs.remove(key)
            } else {
                prefs[key] = path
            }
        }
    }

    // ---- recent global searches (design card §9) ----

    val recentSearches: Flow<List<String>> =
        store.data.map { prefs ->
            prefs[recentSearchesKey()]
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
        store.edit { it[recentSearchesKey()] = next.joinToString("\n") }
    }

    /** Clears this account's recent searches (§56 F5). */
    suspend fun clearRecentSearches() {
        store.edit { it.remove(recentSearchesKey()) }
    }

    // ---- recent status emojis (§84.3: the editor's 最近使用 row) ----

    val recentStatusEmojis: Flow<List<String>> =
        store.data.map { prefs ->
            prefs[recentStatusEmojisKey()]
                ?.split("\n")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()
        }

    /** Records a just-published status emoji at the head of the list. */
    suspend fun rememberStatusEmoji(emoji: String) {
        val value = emoji.trim()
        if (value.isEmpty()) return
        val current = recentStatusEmojis.first()
        val next = (listOf(value) + current.filter { it != value })
            .take(MAX_RECENT_STATUS_EMOJIS)
        store.edit { it[recentStatusEmojisKey()] = next.joinToString("\n") }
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

    // ---- recall note decoration (§59.15) ----

    /**
     * My recall-note prefix/suffix (§59.15): the two editable
     * decoration segments around the fixed "recalled a message"
     * fact segment. Global (not per-account): it is a writing
     * style, and the store's other style settings are global too.
     */
    val recallPrefix: Flow<String> =
        store.data.map { it[KEY_RECALL_PREFIX] ?: "" }

    val recallSuffix: Flow<String> =
        store.data.map { it[KEY_RECALL_SUFFIX] ?: "" }

    suspend fun setRecallNote(prefix: String, suffix: String) {
        store.edit {
            it[KEY_RECALL_PREFIX] =
                prefix.trim().take(com.tuxunchat.android.data.RecallNoteLogic.SEGMENT_MAX)
            it[KEY_RECALL_SUFFIX] =
                suffix.trim().take(com.tuxunchat.android.data.RecallNoteLogic.SEGMENT_MAX)
        }
    }

    // ---- own bubble colour (§74.7) ----

    /**
     * The user's own-bubble colour preset id ("theme" = follow
     * the theme). A style choice like the recall-note decoration,
     * so it is global rather than per-account.
     */
    val ownBubbleColor: Flow<String> =
        store.data.map {
            it[KEY_OWN_BUBBLE]
                ?: com.tuxunchat.android.util.OwnBubbleColors.THEME_ID
        }

    suspend fun setOwnBubbleColor(id: String) {
        store.edit { it[KEY_OWN_BUBBLE] = id }
    }

    // ---- status image expiry reminder (§59.13) ----

    /** "Never remind me again" for the status-image expiry full-screen reminder. */
    val statusImageWarnMuted: Flow<Boolean> =
        store.data.map { it[KEY_STATUS_WARN_MUTED] ?: false }

    suspend fun setStatusImageWarnMuted(value: Boolean) {
        store.edit { it[KEY_STATUS_WARN_MUTED] = value }
    }

    /** Status ids already reminded about on this device (fire once per image). */
    val statusImageWarnedIds: Flow<Set<String>> =
        store.data.map { prefs ->
            prefs[KEY_STATUS_WARNED_IDS]
                ?.split("\n")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()
        }

    suspend fun markStatusImageWarned(id: String) {
        val current = statusImageWarnedIds.first()
        if (id in current) return
        val next = (current + id).toList().takeLast(64)
        store.edit { it[KEY_STATUS_WARNED_IDS] = next.joinToString("\n") }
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
        val KEY_RECENT_STATUS_EMOJIS = stringPreferencesKey("recent_status_emojis")
        val KEY_CALL_RINGTONE = stringPreferencesKey("call_ringtone_uri")
        val KEY_MEDIA_AUTOCLEAN = longPreferencesKey("media_autoclean_stamp")
        val KEY_MEDIA_OVERSINCE = longPreferencesKey("media_oversince_stamp")
        val KEY_TCPAY_BALANCE_HIDDEN = booleanPreferencesKey("tcpay_balance_hidden")
        val KEY_TCPAY_CHECKIN_REMINDER = booleanPreferencesKey("tcpay_checkin_reminder")
        val KEY_ANNOUNCEMENT_DISMISSED = stringPreferencesKey("announcement_dismissed")
        val KEY_RECALL_PREFIX = stringPreferencesKey("recall_note_prefix")
        val KEY_RECALL_SUFFIX = stringPreferencesKey("recall_note_suffix")
        val KEY_OWN_BUBBLE = stringPreferencesKey("own_bubble_color")
        val KEY_STATUS_WARN_MUTED = booleanPreferencesKey("status_image_warn_muted")
        val KEY_STATUS_WARNED_IDS = stringPreferencesKey("status_image_warned_ids")
        val KEY_QUIET_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        val KEY_QUIET_START = androidx.datastore.preferences.core.intPreferencesKey("quiet_hours_start")
        val KEY_QUIET_END = androidx.datastore.preferences.core.intPreferencesKey("quiet_hours_end")
        val KEY_SEND_RECEIPTS = booleanPreferencesKey("send_read_receipts")
        val KEY_HIDE_RECENTS = booleanPreferencesKey("hide_in_recents")
        val KEY_CACHE_LIMIT_MB = androidx.datastore.preferences.core.intPreferencesKey("cache_limit_mb")
        const val MAX_RECENT_SEARCHES = 8
        const val MAX_RECENT_STATUS_EMOJIS = 8
        const val MAX_ANNOUNCEMENT_KEYS = 32
    }
}
