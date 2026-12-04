package com.tuxunchat.android.data

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One message as kept on this device. Only the ciphertext is stored —
 * plaintext exists in memory while the UI shows it, never on disk.
 */
@Serializable
data class LocalMessage(
    val id: String,
    val senderId: String,
    val recipientId: String,
    val msgType: String = MessageRow.TYPE_TEXT,
    val ciphertext: String,
    val createdAt: String,
    val createdMs: Long,
    val deliveredAt: String? = null,
    val readAt: String? = null,
    /** Recall stamp (schema-v6); when set the row renders as a recall system line. */
    val recalledAt: String? = null,
    /** Recaller's notice parts (schema-v15, §59.15); see RecallNoteLogic. */
    val recallNote: String? = null,
    /** Burn-after-reading seconds snapshot (schema-v15, §59.16); null = no burn. */
    val burnSeconds: Int? = null,
    /** Temp conversation id (schema-v15, §59.17); null = ordinary conversation. */
    val tempId: String? = null,
    /** True while the insert has not been confirmed by the server yet. */
    val pending: Boolean = false,
    /** True when the last send attempt failed; the bubble offers a retry. */
    val failed: Boolean = false
) {
    fun peerId(myId: String): String =
        if (senderId == myId) recipientId else senderId

    fun isMine(myId: String): Boolean = senderId == myId

    /**
     * Voice rows ride in the table as msg_type 'image' (the check
     * constraint only allows text/image); the aud1:/aud2: ciphertext
     * prefix is what marks them (design card §11.3, §12.3).
     */
    fun isVoice(): Boolean =
        msgType == MessageRow.TYPE_IMAGE &&
            com.tuxunchat.android.crypto.MessageCrypto.isVoicePayload(ciphertext)

    /** Video rows also ride as msg_type 'image', marked by vid1:/vid2: (§13.1). */
    fun isVideo(): Boolean =
        msgType == MessageRow.TYPE_IMAGE &&
            com.tuxunchat.android.crypto.MessageCrypto.isVideoPayload(ciphertext)

    /** Custom-sticker rows ride as msg_type 'image', marked by stk1: (§17.6). */
    fun isSticker(): Boolean =
        msgType == MessageRow.TYPE_IMAGE &&
            com.tuxunchat.android.crypto.MessageCrypto.isStickerPayload(ciphertext)

    fun isImage(): Boolean =
        msgType == MessageRow.TYPE_IMAGE && !isVoice() && !isVideo() && !isSticker()

    /** A recalled row shows the recall system line instead of its content. */
    val isRecalled: Boolean get() = recalledAt != null

    /**
     * The local friend-establishment notice (§28.8): a synthetic row
     * built in memory only — never persisted, never sent, never
     * decrypted. Recognised purely by its id prefix.
     */
    fun isFriendNotice(): Boolean = id.startsWith(ChatLogic.FRIEND_NOTICE_ID_PREFIX)

    fun isWipeNotice(): Boolean = id.startsWith(ChatLogic.WIPE_NOTICE_ID_PREFIX)

    /** The peer-key-rotation system line (§74.13). */
    fun isKeyRotationNotice(): Boolean =
        id.startsWith(ChatLogic.KEY_ROTATION_ID_PREFIX)

    /** The key-authorization gate card (§75.6). */
    fun isKeyGateCard(): Boolean =
        id.startsWith(ChatLogic.KEY_GATE_ID_PREFIX)
}

/** Per-conversation local preferences. */
@Serializable
data class ConvState(
    val pinned: Boolean = false,
    /** "Delete conversation" hides everything up to this moment; newer messages resurface it. */
    val hiddenUntilMs: Long = 0L,
    /** Do-not-disturb for this conversation only (design card §11.4): unread still counts on the row, but no notification and no share of the nav badge. */
    val muted: Boolean = false,
    /**
     * Strong reminder for this peer (§76.1): their messages break
     * through this conversation's mute and the quiet-hours window
     * on the loudest channel the system allows. Local-only, like
     * [muted]; wins over [muted] when both are set.
     */
    val strongReminder: Boolean = false,
    /**
     * When the friendship with this peer was established, as first
     * observed on this device (§28.8). Drives the local "you are
     * now friends" system notice and lets an otherwise empty
     * conversation exist in the list. 0 = never observed here.
     */
    val friendNoticeMs: Long = 0L,
    /** An unread group message @-mentions me (design card §17.6): the conversation row shows the red "[有人@我]" tag until the group is opened. */
    val mentionAlert: Boolean = false,
    /**
     * Marked unread from the conversation list (§99.1): a local-only
     * reminder — the row badges 1 until any mark-read path clears
     * it. Never touches message rows or the server, so an already
     * sent read receipt is not taken back.
     */
    val markedUnread: Boolean = false,
    /**
     * Two-way-delete barrier (schema-v15, §59.14): server rows of
     * this pair created at or before this moment were wiped on
     * both sides and must never be merged back in, however late
     * they arrive locally. 0 = no wipe observed.
     */
    val wipedBeforeMs: Long = 0L,
    /** When the last wipe happened (the synthetic notice line renders at this time). */
    val wipeNoticeMs: Long = 0L,
    /** True when I initiated the last wipe (notice wording differs per side). */
    val wipeNoticeByMe: Boolean = false,
    /**
     * When this device last observed the peer's public key
     * CHANGE (§74.13): stamped by the key cache when a
     * revalidation replaces a different cached key. Drives the
     * local "peer changed their key" system line. Local-only
     * knowledge — the other side gets no such line from this.
     */
    val keyRotationMs: Long = 0L,
    /**
     * When the key-authorization gate (§75.6) opened for this
     * peer — they appeared under a public key this device has
     * never seen. 0 = no gate pending. While non-zero, their
     * new-era messages render frozen and sends keep sealing to
     * the last authorized key.
     */
    val pendingKeyMs: Long = 0L,
    /**
     * Timeline stamps of the gate's authorization cards: one at
     * the moment the gate opened, then one per five further held
     * messages (§75.6). Cleared when the key is authorized.
     */
    val keyGateCardMs: List<Long> = emptyList(),
    /** Held-message count at the moment the last gate card was stamped. */
    val keyGateHeldAtLastCard: Int = 0,
    /**
     * When the missing-own-key recovery prompt (§75.8) last
     * showed for this conversation; it re-arms after 24 hours.
     */
    val recoveryPromptMs: Long = 0L
)

/** Send-state of one of my bubbles (design card §3). */
enum class BubbleState { SENDING, FAILED, SENT, READ }

/**
 * Pure chat logic: time parsing, row conversion, the bubble state
 * machine, conversation aggregation, unread counting and the chat
 * timeline. Everything here is unit-tested.
 */
object ChatLogic {

    /** Id prefix of the in-memory friend-establishment notice (§28.8). */
    const val FRIEND_NOTICE_ID_PREFIX = "friend-notice-"

    /**
     * The synthetic notice row for a friendship established at
     * [atMs]. senderId is the peer and readAt is pre-stamped, so it
     * can never count as unread; the empty ciphertext is never
     * decrypted because every render path checks
     * [LocalMessage.isFriendNotice] first.
     */
    fun friendNoticeMessage(peerId: String, myId: String, atMs: Long): LocalMessage =
        LocalMessage(
            id = FRIEND_NOTICE_ID_PREFIX + peerId,
            senderId = peerId,
            recipientId = myId,
            msgType = MessageRow.TYPE_TEXT,
            ciphertext = "",
            createdAt = isoOf(atMs),
            createdMs = atMs,
            readAt = isoOf(atMs)
        )

    const val WIPE_NOTICE_ID_PREFIX = "wipe-notice-"

    /**
     * The two-way-delete notice (§59.14): a synthetic local row at
     * the wipe moment. The sender is whoever wiped, so each side
     * renders its own wording ("你已…" vs the mandated
     * "对方已将您双向删除"). Id carries the stamp — a second wipe
     * gets its own line.
     */
    fun wipeNoticeMessage(peerId: String, myId: String, atMs: Long, byMe: Boolean): LocalMessage =
        LocalMessage(
            id = WIPE_NOTICE_ID_PREFIX + peerId + "-" + atMs,
            senderId = if (byMe) myId else peerId,
            recipientId = if (byMe) peerId else myId,
            msgType = MessageRow.TYPE_TEXT,
            ciphertext = "",
            createdAt = isoOf(atMs),
            createdMs = atMs,
            readAt = isoOf(atMs)
        )

    const val KEY_GATE_ID_PREFIX = "key-gate-"

    /**
     * One showing of the key-authorization card (§75.6): a
     * synthetic local row at the moment the card was stamped —
     * the gate opening, then every five further held messages.
     * Pre-read and empty-ciphertext like the other synthetic rows;
     * the chat screen renders it as the authorization card.
     */
    fun keyGateMessage(peerId: String, myId: String, atMs: Long): LocalMessage =
        LocalMessage(
            id = KEY_GATE_ID_PREFIX + peerId + "-" + atMs,
            senderId = peerId,
            recipientId = myId,
            msgType = MessageRow.TYPE_TEXT,
            ciphertext = "",
            createdAt = isoOf(atMs),
            createdMs = atMs,
            readAt = isoOf(atMs)
        )

    const val KEY_ROTATION_ID_PREFIX = "key-rotation-"

    /**
     * The peer-key-rotation notice (§74.13): a synthetic local
     * row at the moment this device observed the peer's public
     * key change. The sender is the peer (they rotated); the row
     * is pre-read so it never counts as unread, and its empty
     * ciphertext never reaches the decrypt path (every render
     * path checks [LocalMessage.isKeyRotationNotice] first).
     */
    fun keyRotationMessage(peerId: String, myId: String, atMs: Long): LocalMessage =
        LocalMessage(
            id = KEY_ROTATION_ID_PREFIX + peerId + "-" + atMs,
            senderId = peerId,
            recipientId = myId,
            msgType = MessageRow.TYPE_TEXT,
            ciphertext = "",
            createdAt = isoOf(atMs),
            createdMs = atMs,
            readAt = isoOf(atMs)
        )

    // ---- time ----

    /** Parses a PostgREST timestamptz (ISO-8601, any offset) to epoch millis. */
    fun parseIsoMs(text: String?): Long {
        if (text.isNullOrBlank()) return 0L
        val trimmed = text.trim()
        return try {
            OffsetDateTime.parse(trimmed).toInstant().toEpochMilli()
        } catch (e: Exception) {
            try {
                Instant.parse(trimmed).toEpochMilli()
            } catch (e2: Exception) {
                0L
            }
        }
    }

    fun isoOf(epochMs: Long): String = Instant.ofEpochMilli(epochMs).toString()

    fun nowIso(): String = Instant.now().toString()

    // ---- conversion ----

    fun toLocal(row: MessageRow): LocalMessage = LocalMessage(
        id = row.id,
        senderId = row.senderId,
        recipientId = row.recipientId,
        msgType = row.msgType,
        ciphertext = row.ciphertext,
        createdAt = row.createdAt ?: "",
        createdMs = parseIsoMs(row.createdAt),
        deliveredAt = row.deliveredAt,
        readAt = row.readAt,
        recalledAt = row.recalledAt,
        recallNote = row.recallNote,
        burnSeconds = row.burnSeconds,
        tempId = row.tempId
    )

    /**
     * Merges a server row into the local copy. Receipt timestamps never
     * move backwards: a stale server row must not resurrect "unread"
     * after the user already read the message on this device.
     */
    fun mergeRow(local: LocalMessage, row: MessageRow): LocalMessage {
        val server = toLocal(row)
        return local.copy(
            ciphertext = server.ciphertext,
            msgType = server.msgType,
            createdAt = server.createdAt,
            createdMs = server.createdMs,
            deliveredAt = local.deliveredAt ?: server.deliveredAt,
            readAt = local.readAt ?: server.readAt,
            recalledAt = local.recalledAt ?: server.recalledAt,
            recallNote = local.recallNote ?: server.recallNote,
            burnSeconds = local.burnSeconds ?: server.burnSeconds,
            tempId = local.tempId ?: server.tempId,
            pending = false,
            failed = false
        )
    }

    // ---- bubble state machine ----

    /** Null for incoming messages (they carry no send state). */
    fun bubbleState(message: LocalMessage, myId: String): BubbleState? {
        if (!message.isMine(myId)) return null
        return when {
            message.failed -> BubbleState.FAILED
            message.pending -> BubbleState.SENDING
            message.readAt != null -> BubbleState.READ
            else -> BubbleState.SENT
        }
    }

    // ---- unread ----

    fun isUnreadIncoming(message: LocalMessage, myId: String): Boolean =
        message.recipientId == myId && message.readAt == null

    fun totalUnread(messages: List<LocalMessage>, myId: String): Int =
        messages.count { isUnreadIncoming(it, myId) }

    /**
     * What the bottom navigation badge shows (design card §11.4):
     * unread of muted conversations is left out; every other
     * conversation counts in full.
     */
    fun totalUnreadBadge(
        messages: List<LocalMessage>,
        myId: String,
        convStates: Map<String, ConvState>,
        // §147 F2b: data rows (message edits) are not new messages —
        // they never count toward the badge.
        dataRowIds: Set<String> = emptySet()
    ): Int = messages.count {
        // The self-chat never contributes to the badge (§17.6).
        // Temp-room rows never do either (§62 F1): the ordinary
        // list leaves them out and the room rows show no count,
        // so a badge share for them could never be reconciled
        // with anything on screen.
        // §154 F1: a deleted conversation's old unread never
        // badges either — the row is gone, so a share for it
        // could never be reconciled either; the markedUnread
        // branch below already read hiddenUntilMs this way.
        // Messages newer than the hide moment still count: the
        // row resurfaces with them, exactly like unreadFor.
        it.tempId == null && it.peerId(myId) != myId &&
            it.id !in dataRowIds &&
            it.createdMs > (convStates[it.peerId(myId)]?.hiddenUntilMs ?: 0L) &&
            isUnreadIncoming(it, myId) && convStates[it.peerId(myId)]?.muted != true
    } + convStates.entries.count { (peerId, state) ->
        // §99.1: a conversation marked unread badges 1 even with
        // no genuinely unread rows — but only when it has a visible
        // message (a rowless state must never inflate the badge),
        // and never on top of real unread (those are counted above).
        // §147 F2b: a data row alone is not a visible message.
        state.markedUnread && peerId != myId && state.muted != true &&
            messages.any {
                it.tempId == null && it.peerId(myId) == peerId &&
                    it.id !in dataRowIds &&
                    it.createdMs > state.hiddenUntilMs
            } &&
            messages.none {
                it.tempId == null && it.peerId(myId) == peerId &&
                    it.id !in dataRowIds &&
                    isUnreadIncoming(it, myId)
            }
    }

    fun unreadFor(
        messages: List<LocalMessage>,
        myId: String,
        peerId: String,
        // §147 F2b: data rows (message edits) are not new messages.
        dataRowIds: Set<String> = emptySet()
    ): Int =
        messages.count {
            it.senderId == peerId && it.id !in dataRowIds &&
                isUnreadIncoming(it, myId)
        }

    // ---- conversation aggregation ----

    data class ConversationSummary(
        val peerId: String,
        val lastMessage: LocalMessage,
        val unread: Int,
        val pinned: Boolean
    )

    /** Local lifetime of a temp-room message (§60 F4): the room itself
     * lives 30 days from ITS creation, which precedes every message
     * in it, so a message older than 31 days belongs to a dead room
     * for certain. */
    const val TEMP_LOCAL_LIFE_MS = 31L * 24 * 60 * 60 * 1000

    /** True when [message] is a temp-room row past its local lifetime. */
    fun isExpiredTempMessage(message: LocalMessage, nowMs: Long): Boolean =
        message.tempId != null && message.createdMs > 0L &&
            message.createdMs + TEMP_LOCAL_LIFE_MS <= nowMs

    /**
     * Groups messages into conversations: pinned first, then newest
     * first. A conversation hidden with "delete" only comes back when
     * a message newer than the hide moment exists.
     */
    fun buildConversations(
        messages: List<LocalMessage>,
        myId: String,
        convStates: Map<String, ConvState>,
        // §147 F2b: data rows (message edits) are not new messages —
        // they must not lift the conversation to the top or count
        // unread. Filtered out of `visible` before the last row is
        // picked; a conversation with only data rows yields no row.
        dataRowIds: Set<String> = emptySet()
    ): List<ConversationSummary> {
        // §60 F5: temp-room rows (§59.17) never surface in the
        // ordinary conversation list — not as preview, not in the
        // unread count, not for ordering. They have their own rows.
        val byPeer = messages.filter { it.tempId == null }.groupBy { it.peerId(myId) }
        val summaries = byPeer.mapNotNull { (peerId, msgs) ->
            val state = convStates[peerId] ?: ConvState()
            val visible = msgs.filter {
                it.createdMs > state.hiddenUntilMs && it.id !in dataRowIds
            }
            if (visible.isEmpty()) return@mapNotNull null
            val last = visible.maxWithOrNull(
                compareBy<LocalMessage> { it.createdMs }.thenBy { it.id }
            ) ?: return@mapNotNull null
            ConversationSummary(
                peerId = peerId,
                lastMessage = last,
                // The self-chat (§17.6) never badges: notes to myself
                // are read by definition once they land in the list.
                // §99.1: marked-unread badges 1 on top of real unread.
                unread = if (peerId == myId) 0 else maxOf(
                    unreadFor(visible, myId, peerId, dataRowIds),
                    if (state.markedUnread) 1 else 0
                ),
                pinned = state.pinned
            )
        }
        // §28.8: a friendship established on this device gives the
        // conversation a list row even before any message exists —
        // unless the user deleted the conversation after the
        // establishment (notice at or before the hide moment stays
        // hidden; a LATER re-establishment is a new event and may
        // resurface it). Peers with visible messages keep their real
        // summary untouched.
        val present = summaries.mapTo(HashSet()) { it.peerId }
        val noticeSummaries = convStates.entries.mapNotNull { (peerId, state) ->
            if (peerId == myId || peerId in present) return@mapNotNull null
            // §142 F1: a two-way wipe leaves a list row too — the
            // wipe notice itself. applyWipe resets hiddenUntilMs
            // to 0 so the line resurfaces; without this branch
            // the row fell through to the friend notice below
            // (stale "你们已是好友" preview, old establishment
            // time) or vanished entirely when friendNoticeMs was
            // 0. The wipe is always later than the establishment,
            // so it wins over the friend notice; a delete after
            // the wipe (hiddenUntilMs past the wipe) still hides
            // the row, same as the friend notice.
            if (state.wipeNoticeMs > 0L && state.wipeNoticeMs > state.hiddenUntilMs) {
                return@mapNotNull ConversationSummary(
                    peerId = peerId,
                    lastMessage = wipeNoticeMessage(
                        peerId, myId, state.wipeNoticeMs, state.wipeNoticeByMe
                    ),
                    // §99.1: a notice-only row can be marked unread too.
                    unread = if (state.markedUnread) 1 else 0,
                    pinned = state.pinned
                )
            }
            if (state.friendNoticeMs <= 0L) return@mapNotNull null
            if (state.friendNoticeMs <= state.hiddenUntilMs) return@mapNotNull null
            ConversationSummary(
                peerId = peerId,
                lastMessage = friendNoticeMessage(peerId, myId, state.friendNoticeMs),
                // §99.1: a notice-only row can be marked unread too.
                unread = if (state.markedUnread) 1 else 0,
                pinned = state.pinned
            )
        }
        return (summaries + noticeSummaries).sortedWith(
            compareByDescending<ConversationSummary> { it.pinned }
                .thenByDescending { it.lastMessage.createdMs }
                .thenBy { it.peerId }
        )
    }

    // ---- chat timeline ----

    sealed interface TimelineItem {
        val key: String

        data class Separator(val label: String, val atMs: Long) : TimelineItem {
            override val key: String get() = "sep-$atMs"
        }

        data class Entry(val message: LocalMessage) : TimelineItem {
            override val key: String get() = "msg-${message.id}"
        }
    }

    private const val GAP_MS = 5 * 60 * 1000L

    /**
     * Inserts time separators: before the first message, whenever the
     * gap exceeds five minutes, and whenever the day changes.
     * Input must be sorted oldest first.
     */
    fun buildTimeline(
        messagesAsc: List<LocalMessage>,
        zone: ZoneId,
        nowMs: Long,
        labels: TimeLabels = TimeLabels()
    ): List<TimelineItem> {
        val items = mutableListOf<TimelineItem>()
        var previous: LocalMessage? = null
        for (message in messagesAsc) {
            val prev = previous
            val needSeparator = prev == null ||
                message.createdMs - prev.createdMs > GAP_MS ||
                dayOf(message.createdMs, zone) != dayOf(prev.createdMs, zone)
            if (needSeparator) {
                items += TimelineItem.Separator(
                    label = separatorLabel(message.createdMs, zone, nowMs, labels),
                    atMs = message.createdMs
                )
            }
            items += TimelineItem.Entry(message)
            previous = message
        }
        return items
    }

    private fun dayOf(epochMs: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val monthDayFormat = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)
    private val fullFormat = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm", Locale.CHINA)

    private val WEEKDAY_NAMES = listOf(
        "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"
    )

    /** Weekday name for a date inside the last week (WeChat-style labels). */
    private fun weekdayName(day: LocalDate): String =
        WEEKDAY_NAMES[day.dayOfWeek.value - 1]

    /**
     * Localized time labels (design card §17.4): the pure functions
     * below keep Chinese defaults so the unit tests pin the historic
     * behaviour, while the UI passes labels in the active language.
     */
    data class TimeLabels(
        val yesterday: String = "昨天",
        val weekdays: List<String> = WEEKDAY_NAMES,
        val monthDayPattern: String = "M月d日 HH:mm",
        val fullPattern: String = "yyyy年M月d日 HH:mm",
        val monthDayShortPattern: String = "M月d日"
    )

    /** True for dates 2–6 days before [today]: recent enough for a weekday label. */
    private fun isRecentWeekday(day: LocalDate, today: LocalDate): Boolean =
        day.isAfter(today.minusDays(7)) && day.isBefore(today.minusDays(1))

    fun separatorLabel(
        epochMs: Long,
        zone: ZoneId,
        nowMs: Long,
        labels: TimeLabels = TimeLabels()
    ): String {
        val dateTime = Instant.ofEpochMilli(epochMs).atZone(zone)
        val today = dayOf(nowMs, zone)
        val day = dateTime.toLocalDate()
        return when {
            day == today -> dateTime.format(timeFormat)
            day == today.minusDays(1) -> labels.yesterday + " " + dateTime.format(timeFormat)
            isRecentWeekday(day, today) ->
                labels.weekdays[day.dayOfWeek.value - 1] + " " + dateTime.format(timeFormat)
            day.year == today.year -> dateTime.format(
                DateTimeFormatter.ofPattern(labels.monthDayPattern, Locale.ROOT)
            )
            else -> dateTime.format(
                DateTimeFormatter.ofPattern(labels.fullPattern, Locale.ROOT)
            )
        }
    }

    /** Short time for the conversation list: HH:mm today, 昨天， weekday, or a date. */
    fun listTimeLabel(
        epochMs: Long,
        zone: ZoneId,
        nowMs: Long,
        labels: TimeLabels = TimeLabels()
    ): String {
        if (epochMs <= 0L) return ""
        val dateTime = Instant.ofEpochMilli(epochMs).atZone(zone)
        val today = dayOf(nowMs, zone)
        val day = dateTime.toLocalDate()
        return when {
            day == today -> dateTime.format(timeFormat)
            day == today.minusDays(1) -> labels.yesterday
            isRecentWeekday(day, today) -> labels.weekdays[day.dayOfWeek.value - 1]
            day.year == today.year -> dateTime.format(
                DateTimeFormatter.ofPattern(labels.monthDayShortPattern, Locale.ROOT)
            )
            else -> dateTime.format(
                DateTimeFormatter.ofPattern("yyyy/M/d", Locale.ROOT)
            )
        }
    }
}

/**
 * Which friendships count as "just established" (§28.8), decided
 * purely from two observations of the accepted-friend set:
 *
 * - The FIRST observation on a device (seen == null) only records
 *   the baseline — pre-existing friends must not sprout empty
 *   conversations after an upgrade.
 * - Afterwards, an id that is accepted now but was not accepted at
 *   the previous observation is an establishment event. Because the
 *   seen set is REPLACED by each observation (never unioned), a
 *   friend who is removed and later re-added counts as established
 *   again — while a conversation the user merely deleted from the
 *   list changes nothing here, so it can never resurrect itself.
 */
object FriendEstablishLogic {

    fun newlyEstablished(seen: Set<String>?, acceptedNow: Set<String>): Set<String> =
        if (seen == null) emptySet() else acceptedNow - seen
}

/**
 * The receipt-stamping plan for a batch of rows (§46 F4): which
 * ids still need their read stamp and which still need their
 * delivered stamp. Purely a function of the rows' current stamps —
 * the repository turns each set into ONE batched server update
 * (guarded by the matching IS-null filter, audit D18) and one
 * local batch write, instead of a round trip and a full-store
 * rewrite per row. Local-only rows never appear in either set:
 * they have no server copy to stamp.
 */
object ReceiptStampPlan {

    /** Ids per server update, so a huge backlog stays well inside URL limits. */
    const val CHUNK_SIZE = 200

    data class Plan(
        val needsReadStamp: List<String>,
        val needsDeliveredStamp: List<String>
    )

    fun plan(targets: List<LocalMessage>): Plan {
        val serverRows = targets.filterNot {
            it.id.startsWith(LocalChatStore.LOCAL_ID_PREFIX)
        }
        return Plan(
            needsReadStamp = serverRows
                .filter { it.readAt == null }
                .map { it.id },
            needsDeliveredStamp = serverRows
                .filter { it.deliveredAt == null }
                .map { it.id }
        )
    }

    /** [ids] split into update-sized chunks (order preserved). */
    fun chunked(ids: List<String>): List<List<String>> =
        ids.chunked(CHUNK_SIZE)
}
