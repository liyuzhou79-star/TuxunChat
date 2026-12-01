package com.tuxunchat.android.util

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

    /** Trims and validates a new display name (1–20 chars after trim). */
    fun validate(raw: String): Result {
        val name = raw.trim()
        return when {
            name.isEmpty() -> Result.Error("昵称不能为空")
            name.length > MAX_LENGTH -> Result.Error("昵称最多 $MAX_LENGTH 个字")
            name.any { it == '\n' || it == '\r' } -> Result.Error("昵称不能带换行")
            else -> Result.Ok(name)
        }
    }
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

    const val BODY_TEXT = "发来一条消息"
    /** Realtime rows older than this are backlog, not news. */
    const val FRESH_WINDOW_MS = 5 * 60 * 1000L

    fun titleFor(senderShownName: String?): String =
        senderShownName?.takeIf { it.isNotBlank() } ?: "好友"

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
        conversationMuted: Boolean = false
    ): Boolean {
        if (!notificationsEnabled || !permissionGranted) return false
        // A muted conversation never pops a notification (§11.4).
        if (conversationMuted) return false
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
        groupName?.takeIf { it.isNotBlank() } ?: "群聊"

    /** Notification body for a group message: who wrote, never what. */
    fun groupBodyFor(senderShownName: String?): String =
        "${senderShownName?.takeIf { it.isNotBlank() } ?: "群成员"} $BODY_TEXT"

    /**
     * The group twin of [shouldNotify]: same gates (master switch,
     * permission, mute, my own messages, the group page being on
     * screen in the foreground, stale backlog), minus the per-row
     * read receipts groups do not have.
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
        groupMuted: Boolean = false
    ): Boolean {
        if (!notificationsEnabled || !permissionGranted) return false
        if (groupMuted) return false
        if (myId == null) return false
        if (senderId == myId) return false
        if (appInForeground && openGroupId == groupId) return false
        if (nowMs - createdMs > FRESH_WINDOW_MS) return false
        return true
    }
}
