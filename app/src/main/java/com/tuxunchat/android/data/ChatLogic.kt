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
}

/** Per-conversation local preferences. */
@Serializable
data class ConvState(
    val pinned: Boolean = false,
    /** "Delete conversation" hides everything up to this moment; newer messages resurface it. */
    val hiddenUntilMs: Long = 0L,
    /** Do-not-disturb for this conversation only (design card §11.4): unread still counts on the row, but no notification and no share of the nav badge. */
    val muted: Boolean = false,
    /** An unread group message @-mentions me (design card §17.6): the conversation row shows the red "[有人@我]" tag until the group is opened. */
    val mentionAlert: Boolean = false
)

/** Send-state of one of my bubbles (design card §3). */
enum class BubbleState { SENDING, FAILED, SENT, READ }

/**
 * Pure chat logic: time parsing, row conversion, the bubble state
 * machine, conversation aggregation, unread counting and the chat
 * timeline. Everything here is unit-tested.
 */
object ChatLogic {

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
        recalledAt = row.recalledAt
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
        convStates: Map<String, ConvState>
    ): Int = messages.count {
        // The self-chat never contributes to the badge (§17.6).
        it.peerId(myId) != myId &&
            isUnreadIncoming(it, myId) && convStates[it.peerId(myId)]?.muted != true
    }

    fun unreadFor(messages: List<LocalMessage>, myId: String, peerId: String): Int =
        messages.count { it.senderId == peerId && isUnreadIncoming(it, myId) }

    // ---- conversation aggregation ----

    data class ConversationSummary(
        val peerId: String,
        val lastMessage: LocalMessage,
        val unread: Int,
        val pinned: Boolean
    )

    /**
     * Groups messages into conversations: pinned first, then newest
     * first. A conversation hidden with "delete" only comes back when
     * a message newer than the hide moment exists.
     */
    fun buildConversations(
        messages: List<LocalMessage>,
        myId: String,
        convStates: Map<String, ConvState>
    ): List<ConversationSummary> {
        val byPeer = messages.groupBy { it.peerId(myId) }
        val summaries = byPeer.mapNotNull { (peerId, msgs) ->
            val state = convStates[peerId] ?: ConvState()
            val visible = msgs.filter { it.createdMs > state.hiddenUntilMs }
            if (visible.isEmpty()) return@mapNotNull null
            val last = visible.maxWithOrNull(
                compareBy<LocalMessage> { it.createdMs }.thenBy { it.id }
            ) ?: return@mapNotNull null
            ConversationSummary(
                peerId = peerId,
                lastMessage = last,
                // The self-chat (§17.6) never badges: notes to myself
                // are read by definition once they land in the list.
                unread = if (peerId == myId) 0 else unreadFor(visible, myId, peerId),
                pinned = state.pinned
            )
        }
        return summaries.sortedWith(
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
