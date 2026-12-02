package com.tuxunchat.android.util

import com.tuxunchat.android.R

/**
 * Pure profile-editing logic: display-name validation, the avatar /
 * cover storage-path conventions and the notification text rules.
 * Everything here is unit-tested; Android glue lives elsewhere.
 */
object DisplayNameRules {

    const val MAX_LENGTH = 20

    sealed interface Result {
        data class Ok(val name: String) : Result
        data class Error(val message: String) : Result
    }

    /** Trims and validates a new display name (1–20 chars after trim).
     *  Copy comes from string resources (§17.4) via [Str]; the
     *  Chinese literals are fallbacks for uninitialised [Str]
     *  (JVM unit tests). */
    fun validate(raw: String): Result {
        val name = raw.trim()
        return when {
            name.isEmpty() -> Result.Error(
                Str.get(R.string.validation_name_empty).ifEmpty { "昵称不能为空" }
            )
            name.length > MAX_LENGTH -> Result.Error(
                Str.get(R.string.validation_name_too_long, MAX_LENGTH)
                    .ifEmpty { "昵称最多 $MAX_LENGTH 个字" }
            )
            name.any { it == '\n' || it == '\r' } -> Result.Error(
                Str.get(R.string.validation_name_newline).ifEmpty { "昵称不能带换行" }
            )
            else -> Result.Ok(name)
        }
    }
}

/**
 * Rules for the one-line profile description (design card §23.3):
 * at most [MAX_LENGTH] characters, stored trimmed, and an empty
 * description is stored as NULL ("no line shown"). The database
 * carries the same 60-char cap as a backstop (schema-v8); this is
 * the check the UI counts and enforces before submitting.
 */
object BioRules {

    const val MAX_LENGTH = 60

    sealed interface Result {
        /** [value] is what gets stored: trimmed text, or null to clear. */
        data class Ok(val value: String?) : Result
        data class Error(val message: String) : Result
    }

    fun validate(raw: String): Result {
        val cleaned = raw.trim()
        return when {
            cleaned.length > MAX_LENGTH -> Result.Error(
                Str.get(R.string.validation_bio_too_long, MAX_LENGTH)
                    .ifEmpty { "主页说明最多 $MAX_LENGTH 个字" }
            )
            else -> Result.Ok(cleaned.takeIf { it.isNotEmpty() })
        }
    }

    /** Character count for the editor counter, on the trimmed text. */
    fun count(raw: String): Int = raw.trim().length
}

/**
 * Rules for the pat-a-pat suffix (design card §29.3): at most
 * [MAX_LENGTH] characters on one line, stored trimmed, and an
 * empty suffix is stored as NULL ("pats render plain"). The
 * database carries the same 16-char cap as a backstop
 * (schema-v10); this is the check the editor enforces first.
 */
object PatRules {

    const val MAX_LENGTH = 16

    sealed interface Result {
        /** [value] is what gets stored: trimmed text, or null to clear. */
        data class Ok(val value: String?) : Result
        data class Error(val message: String) : Result
    }

    fun validate(raw: String): Result {
        val cleaned = raw.trim()
        return when {
            cleaned.length > MAX_LENGTH -> Result.Error(
                Str.get(R.string.validation_pat_too_long, MAX_LENGTH)
                    .ifEmpty { "拍一拍后缀最多 $MAX_LENGTH 个字" }
            )
            cleaned.any { it == '\n' || it == '\r' } -> Result.Error(
                Str.get(R.string.validation_pat_newline)
                    .ifEmpty { "拍一拍后缀不能带换行" }
            )
            else -> Result.Ok(cleaned.takeIf { it.isNotEmpty() })
        }
    }

    /** Character count for the editor counter, on the trimmed text. */
    fun count(raw: String): Int = raw.trim().length
}

/**
 * Storage-path conventions inside the `moments` bucket (schema-v2).
 * The bucket policies allow: write/delete only under your own
 * `<uid>/` folder; read your own folder plus accepted friends'
 * folders — which is exactly what avatars and covers need.
 *
 * Avatars get a unique file name per upload (the bucket has no
 * UPDATE policy, so overwriting in place is not possible); the
 * current path lives in profiles.avatar_path. The cover keeps one
 * fixed path and is replaced delete-then-insert.
 */
object ProfileMediaPaths {

    const val AVATAR_SIZE_PX = 512
    const val AVATAR_PREFIX = "avatar-"
    const val COVER_FILE = "cover.jpg"

    fun avatarPath(userId: String, epochMs: Long): String =
        "$userId/$AVATAR_PREFIX$epochMs.jpg"

    fun coverPath(userId: String): String = "$userId/$COVER_FILE"

    /** True for files produced by [avatarPath] (safe to clean up). */
    fun isAvatarFileOf(path: String?, userId: String): Boolean {
        if (path == null) return false
        val prefix = "$userId/$AVATAR_PREFIX"
        return path.startsWith(prefix) && path.endsWith(".jpg")
    }
}

/**
 * Local-notification rules for incoming messages. The notification
 * only ever says WHO wrote — never any message content (privacy
 * rule), because message bodies are end-to-end encrypted anyway.
 */
object NotifyRules {

    /** Default-locale body text; production code should prefer
     *  [bodyText], which resolves the localised string resource.
     *  Kept as the fallback for uninitialised [Str] (unit tests). */
    const val BODY_TEXT = "发来一条消息"

    /** Localised one-to-one notification body (§17.4). */
    fun bodyText(): String =
        Str.get(R.string.notif_body).ifEmpty { BODY_TEXT }

    /** Realtime rows older than this are backlog, not news. */
    const val FRESH_WINDOW_MS = 5 * 60 * 1000L

    fun titleFor(senderShownName: String?): String =
        senderShownName?.takeIf { it.isNotBlank() }
            ?: Str.get(R.string.notif_friend_fallback).ifEmpty { "未知用户" }

    /**
     * Quiet hours (§31.3.1): true when [hourOfDay] falls inside the
     * [startHour]–[endHour] window. The window may wrap midnight
     * (23→7); start == end means an empty window (never quiet).
     * Pure and unit-tested.
     */
    fun inQuietHours(hourOfDay: Int, startHour: Int, endHour: Int): Boolean {
        val hour = hourOfDay.coerceIn(0, 23)
        val start = startHour.coerceIn(0, 23)
        val end = endHour.coerceIn(0, 23)
        return when {
            start == end -> false
            start < end -> hour in start until end
            else -> hour >= start || hour < end
        }
    }

    fun shouldNotify(
        appInForeground: Boolean,
        openPeerId: String?,
        senderId: String,
        recipientId: String,
        myId: String?,
        alreadyRead: Boolean,
        createdMs: Long,
        nowMs: Long,
        notificationsEnabled: Boolean,
        permissionGranted: Boolean,
        conversationMuted: Boolean = false,
        quietHoursActive: Boolean = false,
        inCall: Boolean = false,
        strongReminder: Boolean = false
    ): Boolean {
        if (!notificationsEnabled || !permissionGranted) return false
        // §71 F3: while a call owns the screen, no message banner
        // may pop over the call page. The row still lands and the
        // unread count still grows — only the system pop is held.
        if (inCall) return false
        // §76.1: a strong reminder for this peer breaks through the
        // two soft suppressions below — quiet hours and the
        // per-conversation mute. Every other gate (master switch,
        // permission, in-call, the on-screen conversation) still
        // applies exactly as before.
        if (!strongReminder) {
            // Quiet hours (§31.3.1): the message still lands, it just
            // does not pop a notification.
            if (quietHoursActive) return false
            // A muted conversation never pops a notification (§11.4).
            if (conversationMuted) return false
        }
        if (myId == null || recipientId != myId) return false
        if (senderId == myId) return false
        if (alreadyRead) return false
        // On the very chat page with this person, the message is seen
        // the moment it lands — a notification would be noise.
        if (appInForeground && openPeerId == senderId) return false
        // Backlog replay after a reconnect is not news.
        if (nowMs - createdMs > FRESH_WINDOW_MS) return false
        return true
    }

    // ---- group notifications (design card §11.5) ----

    /** Notification title for a group message: the group name, nothing else. */
    fun groupTitleFor(groupName: String?): String =
        groupName?.takeIf { it.isNotBlank() }
            ?: Str.get(R.string.notif_group_fallback).ifEmpty { "群聊" }

    /** Notification body for a group message: who wrote, never what. */
    fun groupBodyFor(senderShownName: String?): String {
        val name = senderShownName?.takeIf { it.isNotBlank() }
            ?: Str.get(R.string.notif_member_fallback).ifEmpty { "未知用户" }
        val formatted = Str.get(R.string.notif_group_body, name)
        return formatted.ifEmpty { "$name $BODY_TEXT" }
    }

    /**
     * The group twin of [shouldNotify]: same gates (master switch,
     * permission, mute, my own messages, the group page being on
     * screen in the foreground, stale backlog), minus the per-row
     * read receipts groups do not have.
     *
     * §53 F5: a muted group still notifies when THIS row @-mentions
     * me — mute is "don't chase me for chatter", not "make me miss
     * being summoned" (the WeChat rule). The exception breaks the
     * mute gate only: the master switch, permission and quiet hours
     * all stay above it.
     */
    fun shouldNotifyGroup(
        appInForeground: Boolean,
        openGroupId: String?,
        groupId: String,
        senderId: String,
        myId: String?,
        createdMs: Long,
        nowMs: Long,
        notificationsEnabled: Boolean,
        permissionGranted: Boolean,
        groupMuted: Boolean = false,
        quietHoursActive: Boolean = false,
        mentionsMe: Boolean = false,
        inCall: Boolean = false
    ): Boolean {
        if (!notificationsEnabled || !permissionGranted) return false
        // §71 F3: the call gate sits above even the @-mention
        // exception below — mid-call, nothing pops over the call.
        if (inCall) return false
        if (quietHoursActive) return false
        if (groupMuted && !mentionsMe) return false
        if (myId == null) return false
        if (senderId == myId) return false
        if (appInForeground && openGroupId == groupId) return false
        if (nowMs - createdMs > FRESH_WINDOW_MS) return false
        return true
    }
}
