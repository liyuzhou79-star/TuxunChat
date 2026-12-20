package com.tuxunchat.android.data

import com.tuxunchat.android.R
import com.tuxunchat.android.util.Str
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A quoted message carried inside the v2 text envelope: the original
 * message's id (for tap-to-locate), the sender's shown name and a
 * one-line summary of its content.
 */
@Serializable
data class QuoteData(
    @SerialName("i") val messageId: String,
    @SerialName("s") val senderName: String,
    @SerialName("t") val summary: String
)

/**
 * One item inside a merged-forward record (§112.1): the sender's
 * name and the original send time are snapshots taken when the
 * record was built; text rides inline, media rides as a pointer
 * payload already sealed for the target conversation (see
 * [com.tuxunchat.android.data.Forwarder.forwardMerged]).
 */
@Serializable
data class MergeItem(
    /** "text" | "image" | "voice" | "video" (see MergeForwardLogic). */
    @SerialName("t") val type: String,
    @SerialName("n") val senderName: String,
    @SerialName("s") val sentMs: Long,
    /** Text items only. */
    @SerialName("b") val body: String? = null,
    /** Media items only: the full img2:/aud2:/vid2: (or gimg2:/gaud2:/gvid2:) payload. */
    @SerialName("p") val pointer: String? = null,
    /** Voice / video items only: clip length in seconds. */
    @SerialName("d") val durationSec: Int? = null
    // No separate thumb pointer: the video payload itself carries
    // the thumbnail path (§112.1), so one pointer opens both files.
)

@Serializable
private data class EnvelopeJson(
    @SerialName("b") val body: String,
    @SerialName("q") val quote: QuoteData? = null,
    @SerialName("f") val forwarded: Boolean = false,
    /** Message kind (design card §17.6): null = plain text, "pat", "card". */
    @SerialName("k") val kind: String? = null,
    /** Pat: display name of who patted (snapshot). */
    @SerialName("pf") val patFrom: String? = null,
    /** Pat: display name of who was patted (snapshot). */
    @SerialName("pt") val patTo: String? = null,
    /** Pat: user id of who was patted (for "拍了拍你" rendering). */
    @SerialName("pu") val patTargetId: String? = null,
    /** Pat: the patted person's suffix, snapshotted at send time (§29.3). */
    @SerialName("ps") val patSuffix: String? = null,
    /** Group @-mentions: user ids mentioned in [body] (§17.6). */
    @SerialName("m") val mentions: List<String> = emptyList(),
    /** Contact card: the shared profile's user id. */
    @SerialName("cu") val cardUserId: String? = null,
    /** Contact card: display-name snapshot. */
    @SerialName("cn") val cardName: String? = null,
    /** Contact card: username snapshot. */
    @SerialName("cun") val cardUsername: String? = null,
    /** Contact card: avatar path snapshot (nullable). */
    @SerialName("ca") val cardAvatarPath: String? = null,
    /** Location (§18.11): latitude / longitude / address snapshot. */
    @SerialName("la") val lat: Double? = null,
    @SerialName("ln") val lng: Double? = null,
    @SerialName("ad") val address: String? = null,
    /** Call log (§18.16): call duration in seconds for kind="callog". */
    @SerialName("cd") val callDurationSec: Int? = null,
    /** Mention-all flag (§59.4): set by a group owner/admin; receivers treat it as a mention. */
    @SerialName("ma") val mentionAll: Boolean = false,
    /**
     * Spoiler ranges (§59.18): flat [start, end) pairs in UTF-16
     * character indices over [body] (the same indices the input
     * field and the renderer both work in). Older builds ignore
     * this key and show the full text — a spoiler is etiquette,
     * not encryption.
     */
    @SerialName("sp") val spoiler: List<Int> = emptyList(),
    /** Burn-timer system line (§59.16): who set it (display-name snapshot). */
    @SerialName("bf") val burnFrom: String? = null,
    /** Burn-timer system line (§59.16): the new timer in seconds (0 = off). */
    @SerialName("bs") val burnSeconds: Int? = null,
    /**
     * Mute system line (§97.2): the muted member's display-name
     * snapshot. The line itself never names the admin ("muted by
     * an admin"), so no actor snapshot is carried.
     */
    @SerialName("mu") val muteTarget: String? = null,
    /**
     * Pat verb key (§76.5): the patted person's chosen action verb
     * (a [com.tuxunchat.android.util.PatVerbLogic] key), snapshotted
     * by the sender exactly like the suffix. Absent on every pat
     * sent before 2.3.19; older builds ignore the key entirely and
     * render their built-in verb — the documented graceful fallback.
     */
    @SerialName("pv") val patVerb: String? = null,
    /** Poll / poll-vote / poll-close (§76.3): the poll's id (sender-minted UUID). */
    @SerialName("pi") val pollId: String? = null,
    /** Poll header: the option labels. */
    @SerialName("po") val pollOptions: List<String> = emptyList(),
    /** Poll header: true = multi-choice ballot. */
    @SerialName("pm") val pollMulti: Boolean = false,
    /** Poll header: deadline as epoch ms (0 = no deadline). */
    @SerialName("px") val pollExpiresMs: Long = 0L,
    /** Poll vote: the selected option indexes. */
    @SerialName("vs") val voteSelections: List<Int> = emptyList(),
    /** Chain / chain-join (§76.4): the chain's id (sender-minted UUID). */
    @SerialName("ci") val chainId: String? = null,
    /** Chain header: the optional format hint line. */
    @SerialName("cf") val chainFormat: String? = null,
    /** Chain header: the optional description (§111.1). */
    @SerialName("ch") val chainDesc: String? = null,
    /** Screen-share family (§79): the request row's own message id, shared by its outcome rows. */
    @SerialName("sr") val shareRef: String? = null,
    /** TCPay transfer (§85.3): the server transfer id (the claim key). */
    @SerialName("ti") val transferId: String? = null,
    /** TCPay transfer (§85.3): amount in whole coins. */
    @SerialName("ta") val transferAmount: Long? = null,
    /** TCPay transfer (§85.3): sender's note snapshot. */
    @SerialName("tn") val transferNote: String? = null,
    /** TCPay packet (§86.1): the server packet id (the claim key). */
    @SerialName("pk") val packetId: String? = null,
    /** TCPay packet (§86.1): total amount snapshot. */
    @SerialName("pa") val packetAmount: Long? = null,
    /** TCPay packet (§86.1): share count snapshot. */
    @SerialName("pc") val packetCount: Int? = null,
    /** TCPay packet (§86.1): kind word — normal / lucky / gift. */
    @SerialName("pkd") val packetKind: String? = null,
    /** TCPay packet (§86.1): gift skin key (packets carry none). */
    @SerialName("psk") val packetSkin: String? = null,
    /** TCPay packet (§86.1): blessing snapshot. */
    @SerialName("pb") val packetBlessing: String? = null,
    /** TCPay password packet (§121.10): true when claiming needs the spoken password. */
    @SerialName("ppw") val packetPassword: Boolean? = null,
    /** TCPay group collection (§121.9): the server collection id. */
    @SerialName("co") val collectionId: String? = null,
    /** TCPay group collection (§121.9): title snapshot. */
    @SerialName("ct") val collectionTitle: String? = null,
    /** TCPay group collection (§121.9): amount per person snapshot. */
    @SerialName("cm") val collectionAmount: Long? = null,
    /** Merged forward (§112.1): the record's items, in send order. */
    @SerialName("mf") val mergeItems: List<MergeItem> = emptyList(),
    /** Merged forward (§112.1): the source conversation's display-name snapshot. */
    @SerialName("sn") val mergeSourceName: String? = null,
    /**
     * Message edit (§113.1): the id of the message this row
     * rewrites. The new text rides in [body] itself, so builds
     * from before 2.3.50 — which render the row as plain text —
     * still see the corrected text instead of an empty bubble.
     */
    @SerialName("ei") val editTargetId: String? = null,
    /**
     * Bot-join system line (§172.3): the bot display-name
     * snapshot. Older builds ignore the key and the unknown
     * kind, degrading to an empty system row instead of
     * crashing — the documented unknown-kind behaviour.
     */
    @SerialName("bn") val botName: String? = null
)

/** A location payload carried by a kind="loc" envelope (§18.11). */
data class LocationData(
    val lat: Double,
    val lng: Double,
    val address: String
)

/** A contact-card payload carried by a kind="card" envelope (§17.6). */
data class ContactCard(
    val userId: String,
    val name: String,
    val username: String,
    val avatarPath: String?
)

/**
 * The v2 plaintext envelope for text messages (design card §12.1).
 *
 * The outer wire formats (`v1:` crypto_box, `gv1:` group secretbox)
 * do not change; this versioning lives one layer in, in the plaintext
 * itself. A text that carries a quote and/or the forwarded flag is
 * sent as `env2:` + JSON; a plain text keeps the legacy bare
 * plaintext, so older builds render ordinary messages exactly as
 * before.
 *
 * Decoding never loses a message: anything that does not parse as an
 * envelope is treated as the body itself.
 */
object TextEnvelope {

    const val PREFIX = "env2:"
    const val SUMMARY_MAX = 60
    const val IMAGE_SUMMARY = "[图片]"
    const val VOICE_SUMMARY = "[语音]"
    const val VIDEO_SUMMARY = "[视频]"

    data class Decoded(
        val body: String,
        val quote: QuoteData? = null,
        val forwarded: Boolean = false,
        val kind: String? = null,
        val patFrom: String? = null,
        val patTo: String? = null,
        val patTargetId: String? = null,
        val patSuffix: String? = null,
        val mentions: List<String> = emptyList(),
        val card: ContactCard? = null,
        val location: LocationData? = null,
        val callDurationSec: Int? = null,
        val mentionAll: Boolean = false,
        val spoilerRanges: List<IntRange> = emptyList(),
        val burnFrom: String? = null,
        val burnSeconds: Int? = null,
        /** §97.2: the muted member's display-name snapshot (mute lines only). */
        val muteTarget: String? = null,
        /** Pat verb key (§76.5); null on every pat sent before 2.3.19. */
        val patVerb: String? = null,
        /** Poll family (§76.3): the poll id shared by header/vote/close rows. */
        val pollId: String? = null,
        val pollOptions: List<String> = emptyList(),
        val pollMulti: Boolean = false,
        val pollExpiresMs: Long = 0L,
        val voteSelections: List<Int> = emptyList(),
        /** Chain family (§76.4): the chain id shared by header/join rows. */
        val chainId: String? = null,
        val chainFormat: String? = null,
        /** Chain header description (§111.1). */
        val chainDesc: String? = null,
        /** Screen-share family (§79): outcome rows carry the request row's id. */
        val shareRef: String? = null,
        /** TCPay transfer (§85.3): the server transfer id (the claim key). */
        val transferId: String? = null,
        /** TCPay transfer (§85.3): amount in whole coins. */
        val transferAmount: Long? = null,
        /** TCPay transfer (§85.3): sender's note snapshot. */
        val transferNote: String? = null,
        /** TCPay packet (§86.1): the server packet id (the claim key). */
        val packetId: String? = null,
        /** TCPay packet (§86.1): total amount snapshot. */
        val packetAmount: Long? = null,
        /** TCPay packet (§86.1): share count snapshot. */
        val packetCount: Int? = null,
        /** TCPay packet (§86.1): kind word — normal / lucky / gift. */
        val packetKind: String? = null,
        /** TCPay packet (§86.1): gift skin key (packets carry none). */
        val packetSkin: String? = null,
        /** TCPay packet (§86.1): blessing snapshot. */
        val packetBlessing: String? = null,
        /** TCPay password packet (§121.10): true when claiming needs the spoken password. */
        val packetPassword: Boolean? = null,
        /** TCPay group collection (§121.9): the server collection id. */
        val collectionId: String? = null,
        /** TCPay group collection (§121.9): title snapshot. */
        val collectionTitle: String? = null,
        /** TCPay group collection (§121.9): amount per person snapshot. */
        val collectionAmount: Long? = null,
        /** Merged forward (§112.1): the record's items, in send order. */
        val mergeItems: List<MergeItem> = emptyList(),
        /** Merged forward (§112.1): the source conversation's display-name snapshot. */
        val mergeSourceName: String? = null,
        /** Message edit (§113.1): the id of the message this row rewrites. */
        val editTargetId: String? = null,
        /** Bot-join system line (§172.3): the bot name snapshot. */
        val botName: String? = null
    ) {
        val isPat: Boolean get() = kind == KIND_PAT
        val isCard: Boolean get() = kind == KIND_CARD && card != null
        val isLoc: Boolean get() = kind == KIND_LOC && location != null
        val isCallLog: Boolean get() = kind == KIND_CALLOG
        val isBurnSet: Boolean get() = kind == KIND_BURNSET
        /** §97.2: a mute / unmute system line (the target name rides in [muteTarget]). */
        val isMuteNotice: Boolean get() = kind == KIND_MUTESET || kind == KIND_MUTELIFT
        /** §172.3: a bot joined the group — the informed-consent system line. */
        val isBotJoin: Boolean get() = kind == KIND_BOTJOIN
        val isTempInvite: Boolean get() = kind == KIND_TEMPINVITE
        val hasSpoiler: Boolean get() = spoilerRanges.isNotEmpty()
        val isPoll: Boolean get() = kind == KIND_POLL && pollId != null
        val isPollVote: Boolean get() = kind == KIND_POLL_VOTE && pollId != null
        val isPollClose: Boolean get() = kind == KIND_POLL_CLOSE && pollId != null
        val isChain: Boolean get() = kind == KIND_CHAIN && chainId != null
        val isChainJoin: Boolean get() = kind == KIND_CHAIN_JOIN && chainId != null
        /** §111.1: the initiator ends the chain early (only their row counts). */
        val isChainClose: Boolean get() = kind == KIND_CHAIN_CLOSE && chainId != null
        /** §111.1: a member leaves the chain (their line is removed). */
        val isChainLeave: Boolean get() = kind == KIND_CHAIN_LEAVE && chainId != null
        val isShareReq: Boolean get() = kind == KIND_SHARE_REQ
        val isShareRej: Boolean get() = kind == KIND_SHARE_REJ && shareRef != null
        val isShareBegin: Boolean get() = kind == KIND_SHARE_BEGIN && shareRef != null
        val isShareEnd: Boolean get() = kind == KIND_SHARE_END && shareRef != null
        /** §85.3: a TCPay transfer card (the server id is the claim key). */
        val isTransfer: Boolean get() = kind == KIND_TRANSFER && transferId != null
        /** §86.1: a TCPay packet card (the server id is the claim key). */
        val isPacket: Boolean get() = kind == KIND_PACKET && packetId != null
        /** §86.1: this packet card is a gift (a reskinned 1-share packet). */
        val isGift: Boolean get() = isPacket && packetKind == "gift"
        /** §121.9: a TCPay group-collection card. */
        val isCollection: Boolean get() = kind == KIND_COLLECT && collectionId != null

        /**
         * §112.1: a merged-forward record card. An empty item list
         * never counts — a damaged or hand-made envelope with the
         * kind but no items renders as plain text, not as a card.
         */
        val isMergeForward: Boolean
            get() = kind == KIND_MERGE_FORWARD && mergeItems.isNotEmpty()

        /**
         * §113.1: a message-edit row. A missing target id never
         * counts — a damaged or hand-made envelope with the kind
         * but no target rewrites nothing.
         */
        /** Message edit (§113.1): a msgedit row with a real target id. */
        val isMsgEdit: Boolean
            get() = kind == KIND_MSG_EDIT && !editTargetId.isNullOrBlank()

        /** §79: any screen-share row (the request card or one of its outcome lines). */
        val isShareRow: Boolean
            get() = isShareReq || isShareRej || isShareBegin || isShareEnd

        /**
         * §109: a plain text message — the envelope carries no kind
         * (plain `encode()` returns the raw body when there is no
         * quote / forward / mention / spoiler). Every special kind
         * sets one, so this is the only gate the translate entry
         * needs: name cards, locations, polls, chains, share rows,
         * transfer/packet cards, pat and system lines are all
         * excluded by construction.
         */
        val isPlainText: Boolean get() = kind == null

        /**
         * §76.3/§76.4: rows that exist only to feed a poll/chain
         * card's local tally. They never render as bubbles and stay
         * out of reply/forward/multi-select, exactly like the data
         * they are.
         */
        val isGroupDataRow: Boolean get() = isPollVote || isPollClose || isChainJoin ||
            isChainClose || isChainLeave || isMsgEdit

        /**
         * §67 F3: the one-line summary any surface outside the
         * conversation itself may show for this text. A spoiler
         * body never appears in a summary — the caller-supplied
         * [mask] (the localized spoiler placeholder) stands in for
         * the whole body; anything else folds as before. A transfer
         * card (§85.3) always previews as its kind label, never as
         * the note — the note is a snapshot, the money is the point.
         */
        fun previewSummary(mask: String): String =
            if (isTransfer) {
                Str.get(R.string.main_summary_transfer)
                    .ifEmpty { TRANSFER_SUMMARY }
            } else if (isPacket) {
                if (isGift) {
                    Str.get(R.string.main_summary_gift).ifEmpty { GIFT_SUMMARY }
                } else {
                    Str.get(R.string.main_summary_packet).ifEmpty { PACKET_SUMMARY }
                }
            } else if (hasSpoiler) mask else summarizeText(body)
    }

    const val KIND_PAT = "pat"
    const val KIND_CARD = "card"
    const val KIND_LOC = "loc"
    const val KIND_CALLOG = "callog"
    const val KIND_BURNSET = "burnset"
    const val KIND_MUTESET = "muteset"
    const val KIND_MUTELIFT = "mutelift"
    const val KIND_TEMPINVITE = "tempinvite"
    const val KIND_POLL = "poll"
    const val KIND_POLL_VOTE = "pollvote"
    const val KIND_POLL_CLOSE = "pollclose"
    const val KIND_CHAIN = "chain"
    const val KIND_CHAIN_JOIN = "chainjoin"
    const val KIND_CHAIN_CLOSE = "chainclose"
    const val KIND_CHAIN_LEAVE = "chainleave"
    const val KIND_SHARE_REQ = "sharereq"
    const val KIND_SHARE_REJ = "sharerej"
    const val KIND_SHARE_BEGIN = "sharebegin"
    const val KIND_SHARE_END = "shareend"
    const val KIND_TRANSFER = "transfer"
    const val TRANSFER_SUMMARY = "[转账]"
    const val KIND_PACKET = "packet"
    const val PACKET_SUMMARY = "[红包]"
    const val GIFT_SUMMARY = "[礼物]"
    const val KIND_COLLECT = "collect"
    const val COLLECT_SUMMARY = "[群收款]"
    const val KIND_MERGE_FORWARD = "mergefwd"
    const val MERGE_SUMMARY = "[聊天记录]"
    const val KIND_MSG_EDIT = "msgedit"
    const val KIND_BOTJOIN = "botjoin"
    const val LOCATION_SUMMARY = "[位置]"
    const val CALL_SUMMARY = "[通话]"
    const val POLL_SUMMARY = "[投票]"
    const val CHAIN_SUMMARY = "[接龙]"
    const val SHARE_SUMMARY = "[屏幕共享]"
    /** §109: the other share outcome rows' fallback bodies (§79, same reason as [SHARE_SUMMARY]). */
    const val SHARE_REJECTED_SUMMARY = "[屏幕共享已拒绝]"
    const val SHARE_BEGAN_SUMMARY = "[屏幕共享开始]"
    const val SHARE_ENDED_SUMMARY = "[屏幕共享结束]"
    const val UNDECRYPTABLE_SUMMARY = "这条消息解不开"
    const val SPOILER_SUMMARY = "剧透消息，点开查看"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    /** The plaintext to encrypt. Bare [body] when there is nothing extra to carry. */
    fun encode(
        body: String,
        quote: QuoteData? = null,
        forwarded: Boolean = false,
        mentions: List<String> = emptyList(),
        mentionAll: Boolean = false,
        spoilerRanges: List<IntRange> = emptyList()
    ): String {
        if (quote == null && !forwarded && mentions.isEmpty() &&
            !mentionAll && spoilerRanges.isEmpty()
        ) {
            return body
        }
        return PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = body, quote = quote, forwarded = forwarded,
                mentions = mentions, mentionAll = mentionAll,
                spoiler = spoilerRanges.flatMap { listOf(it.first, it.last + 1) }
            )
        )
    }

    /**
     * A burn-timer system line (§59.16): carries who changed the
     * conversation's burn timer and the new value (0 = off), so
     * both timelines render the same notice.
     */
    fun encodeBurnSet(fromName: String, seconds: Int): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = "",
                kind = KIND_BURNSET,
                burnFrom = fromName,
                burnSeconds = seconds
            )
        )

    /**
     * A mute system line (§97.2): carries the muted member's
     * display-name snapshot, so every device renders the same
     * notice ("X was muted by an admin"). The admin's own name is
     * deliberately not carried — the line never names them.
     */
    fun encodeMuteSet(targetName: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = "",
                kind = KIND_MUTESET,
                muteTarget = targetName
            )
        )

    /** The unmute companion of [encodeMuteSet]. */
    fun encodeMuteLift(targetName: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = "",
                kind = KIND_MUTELIFT,
                muteTarget = targetName
            )
        )

    /**
     * A bot-join system line (§172.3): carries the bot display
     * name snapshot, so every member sees the same informed
     * line ("X is an AI bot, can decrypt this group, replies
     * only when @-mentioned"). Posted by the inviter client
     * after a successful invite, best-effort.
     */
    fun encodeBotJoin(botName: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = "",
                kind = KIND_BOTJOIN,
                botName = botName
            )
        )

    /**
     * A screenshot-blocked temp-session invite (§59.17): the body
     * carries the temp room id; both timelines render the notice
     * line plus a capsule button that opens the room.
     */
    fun encodeTempInvite(roomId: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(body = roomId, kind = KIND_TEMPINVITE)
        )

    /**
     * A pat message (§17.6): no body, just who patted whom. The
     * target's suffix (§29.3) is snapshotted into the envelope by
     * the sender, so later suffix changes never rewrite history;
     * a null/blank suffix keeps the historic plain rendering.
     */
    fun encodePat(
        fromName: String,
        toName: String,
        targetId: String,
        suffix: String? = null,
        verb: String? = null
    ): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = "",
                kind = KIND_PAT,
                patFrom = fromName,
                patTo = toName,
                patTargetId = targetId,
                patSuffix = suffix?.trim()?.takeIf { it.isNotEmpty() },
                patVerb = verb?.trim()?.takeIf { it.isNotEmpty() }
            )
        )

    /**
     * A group poll header (§76.3): [body] is the question; the id is
     * minted by the sender and shared by every vote/close row.
     * [expiresMs] is an epoch deadline, 0 = runs until closed.
     */
    fun encodePoll(
        question: String,
        pollId: String,
        options: List<String>,
        multi: Boolean,
        expiresMs: Long
    ): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = question,
                kind = KIND_POLL,
                pollId = pollId,
                pollOptions = options,
                pollMulti = multi,
                pollExpiresMs = expiresMs
            )
        )

    /** A poll ballot (§76.3): the sender's current selections for [pollId]. */
    fun encodePollVote(pollId: String, selections: List<Int>): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = "",
                kind = KIND_POLL_VOTE,
                pollId = pollId,
                voteSelections = selections
            )
        )

    /** The initiator closing a poll early (§76.3). */
    fun encodePollClose(pollId: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(body = "", kind = KIND_POLL_CLOSE, pollId = pollId)
        )

    /** A sign-up chain header (§76.4): [body] is the topic. */
    fun encodeChain(
        topic: String,
        chainId: String,
        format: String?,
        description: String? = null
    ): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = topic,
                kind = KIND_CHAIN,
                chainId = chainId,
                chainFormat = format?.trim()?.takeIf { it.isNotEmpty() },
                chainDesc = description?.trim()?.takeIf { it.isNotEmpty() }?.take(100)
            )
        )

    /** One member's line in a chain (§76.4): [body] is the line itself. */
    fun encodeChainJoin(chainId: String, text: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(body = text, kind = KIND_CHAIN_JOIN, chainId = chainId)
        )

    /** The initiator ends a chain early (§111.1). */
    fun encodeChainClose(chainId: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(body = "", kind = KIND_CHAIN_CLOSE, chainId = chainId)
        )

    /** A member leaves a chain (§111.1): their line is removed. */
    fun encodeChainLeave(chainId: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(body = "", kind = KIND_CHAIN_LEAVE, chainId = chainId)
        )

    /**
     * A screen-share request card (§79): the body carries
     * "[屏幕共享]" so builds from before 2.3.20 — which render
     * the envelope as plain text — still see a label instead of
     * an empty bubble (§109); current builds render the card
     * from the kind and never show the body. The row's own
     * message id is the request id every outcome row references.
     */
    fun encodeShareReq(): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(body = SHARE_SUMMARY, kind = KIND_SHARE_REQ)
        )

    /** The peer declined a screen-share request (§79). */
    fun encodeShareRej(requestId: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(body = SHARE_REJECTED_SUMMARY, kind = KIND_SHARE_REJ, shareRef = requestId)
        )

    /** Sharing actually started (§79): sent by the sharer once the session is up. */
    fun encodeShareBegin(requestId: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(body = SHARE_BEGAN_SUMMARY, kind = KIND_SHARE_BEGIN, shareRef = requestId)
        )

    /** Sharing ended or never connected (§79): sent once, by the sharer side. */
    fun encodeShareEnd(requestId: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(body = SHARE_ENDED_SUMMARY, kind = KIND_SHARE_END, shareRef = requestId)
        )

    /**
     * A TCPay transfer card (§85.3): the server transfer id is the
     * claim key, the amount and note ride as snapshots. The body
     * carries "[转账]" (plus the note) so builds from before 2.3.23
     * — which render the envelope as plain text — still see a
     * transfer label instead of an empty bubble; current builds
     * render the card from ti/ta/tn and never show the body.
     */
    fun encodeTransfer(transferId: String, amount: Long, note: String?): String {
        val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }
        val body = if (cleanNote != null) "$TRANSFER_SUMMARY $cleanNote" else TRANSFER_SUMMARY
        return PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = body,
                kind = KIND_TRANSFER,
                transferId = transferId,
                transferAmount = amount,
                transferNote = cleanNote
            )
        )
    }

    /**
     * A TCPay packet card (§86.1): the server packet id is the
     * claim key; the total, the share count, the kind, the gift
     * skin and the blessing ride as snapshots. The body carries
     * "[红包]" / "[礼物]" (plus the blessing) so builds from
     * before 2.3.24 — which render the envelope as plain text —
     * still see a packet label instead of an empty bubble; current
     * builds render the card from pk/pa/pc/pkd/psk/pb and never
     * show the body (or the total, which stays hidden until opened).
     */
    fun encodePacket(
        packetId: String,
        totalAmount: Long,
        totalCount: Int,
        kind: String,
        skin: String?,
        blessing: String?,
        hasPassword: Boolean = false
    ): String {
        val cleanBlessing = blessing?.trim()?.takeIf { it.isNotEmpty() }
        val label = if (kind == "gift") GIFT_SUMMARY else PACKET_SUMMARY
        val body = if (cleanBlessing != null) "$label $cleanBlessing" else label
        return PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = body,
                kind = KIND_PACKET,
                packetId = packetId,
                packetAmount = totalAmount,
                packetCount = totalCount,
                packetKind = kind,
                packetSkin = skin,
                packetBlessing = cleanBlessing,
                packetPassword = hasPassword.takeIf { it }
            )
        )
    }

    /**
     * A TCPay group-collection card (§121.9): the server collection
     * id is the key; the title and the per-person amount ride as
     * snapshots. The body carries "[群收款]" (plus the title) so
     * builds from before 2.3.58 — which render the envelope as
     * plain text — still see a label instead of an empty bubble.
     */
    fun encodeCollection(
        collectionId: String,
        title: String,
        amountEach: Long
    ): String {
        val cleanTitle = title.trim().takeIf { it.isNotEmpty() }
        val body = if (cleanTitle != null) "$COLLECT_SUMMARY $cleanTitle" else COLLECT_SUMMARY
        return PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = body,
                kind = KIND_COLLECT,
                collectionId = collectionId,
                collectionTitle = cleanTitle,
                collectionAmount = amountEach
            )
        )
    }

    /**
     * A merged-forward record (§112.1): [items] in send order and
     * the source conversation's display-name snapshot. The body
     * carries "[聊天记录]" so builds from before 2.3.49 — which
     * render the envelope as plain text — still see a label
     * instead of an empty bubble (§109); current builds render
     * the card from the kind and never show the body.
     */
    fun encodeMergeForward(
        items: List<MergeItem>,
        sourceName: String?
    ): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = MERGE_SUMMARY,
                kind = KIND_MERGE_FORWARD,
                mergeItems = items,
                mergeSourceName = sourceName?.trim()?.takeIf { it.isNotEmpty() }
            )
        )

    /**
     * A message edit (§113.1): [newText] is the replacement body
     * for the message with id [targetId]. The body carries the new
     * text itself (not a label), so builds from before 2.3.50 —
     * which render the envelope as plain text — show the corrected
     * text as its own bubble while the original stays untouched.
     */
    fun encodeMsgEdit(targetId: String, newText: String): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = newText.trim(),
                kind = KIND_MSG_EDIT,
                editTargetId = targetId
            )
        )

    /** A contact-card message (§17.6): the profile snapshot rides the envelope. */
    fun encodeCard(card: ContactCard): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = "",
                kind = KIND_CARD,
                cardUserId = card.userId,
                cardName = card.name,
                cardUsername = card.username,
                cardAvatarPath = card.avatarPath
            )
        )

    /** A location message (§18.11): coordinates + address snapshot. */
    fun encodeLocation(location: LocationData): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = "",
                kind = KIND_LOC,
                lat = location.lat,
                lng = location.lng,
                address = location.address
            )
        )

    /**
     * A call-log system entry (§18.16): [body] carries the sub-kind
     * ("ended" / "missed" / "rejected" / "cancelled"); the display
     * text is rendered locally from the sub-kind + duration.
     */
    fun encodeCallLog(subKind: String, durationSec: Int): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = subKind,
                kind = KIND_CALLOG,
                callDurationSec = durationSec
            )
        )

    /** Splits a decrypted plaintext into body + quote + forwarded flag. */
    fun decode(plain: String): Decoded {
        if (!plain.startsWith(PREFIX)) return Decoded(body = plain)
        val parsed = try {
            json.decodeFromString(
                EnvelopeJson.serializer(),
                plain.substring(PREFIX.length)
            )
        } catch (e: Exception) {
            null
        }
        return if (parsed == null) {
            // A body that merely starts with the marker, or a damaged
            // envelope: show it whole rather than dropping the message.
            Decoded(body = plain)
        } else {
            Decoded(
                body = parsed.body,
                quote = parsed.quote,
                forwarded = parsed.forwarded,
                kind = parsed.kind,
                patFrom = parsed.patFrom,
                patTo = parsed.patTo,
                patTargetId = parsed.patTargetId,
                patSuffix = parsed.patSuffix,
                mentions = parsed.mentions,
                card = parsed.cardUserId?.let { uid ->
                    ContactCard(
                        userId = uid,
                        name = parsed.cardName ?: "",
                        username = parsed.cardUsername ?: "",
                        avatarPath = parsed.cardAvatarPath
                    )
                },
                location = if (parsed.lat != null && parsed.lng != null) {
                    LocationData(
                        lat = parsed.lat,
                        lng = parsed.lng,
                        address = parsed.address ?: ""
                    )
                } else {
                    null
                },
                callDurationSec = parsed.callDurationSec,
                mentionAll = parsed.mentionAll,
                spoilerRanges = parsed.spoiler.chunked(2).mapNotNull { pair ->
                    if (pair.size == 2 && pair[1] > pair[0]) {
                        pair[0] until pair[1]
                    } else {
                        null
                    }
                },
                burnFrom = parsed.burnFrom,
                burnSeconds = parsed.burnSeconds,
                muteTarget = parsed.muteTarget,
                patVerb = parsed.patVerb,
                pollId = parsed.pollId,
                pollOptions = parsed.pollOptions,
                pollMulti = parsed.pollMulti,
                pollExpiresMs = parsed.pollExpiresMs,
                voteSelections = parsed.voteSelections,
                chainId = parsed.chainId,
                chainFormat = parsed.chainFormat,
                chainDesc = parsed.chainDesc,
                shareRef = parsed.shareRef,
                transferId = parsed.transferId,
                transferAmount = parsed.transferAmount,
                transferNote = parsed.transferNote,
                packetId = parsed.packetId,
                packetAmount = parsed.packetAmount,
                packetCount = parsed.packetCount,
                packetKind = parsed.packetKind,
                packetSkin = parsed.packetSkin,
                packetBlessing = parsed.packetBlessing,
                packetPassword = parsed.packetPassword,
                collectionId = parsed.collectionId,
                collectionTitle = parsed.collectionTitle,
                collectionAmount = parsed.collectionAmount,
                mergeItems = parsed.mergeItems,
                mergeSourceName = parsed.mergeSourceName,
                editTargetId = parsed.editTargetId,
                botName = parsed.botName
            )
        }
    }

    /**
     * The quote to actually send (§55.3 F3): a quote is a snapshot
     * taken when the user picked it, but if the target has been
     * recalled since, sending would re-publish the recalled
     * content's summary — the quote is dropped and the text goes
     * out plain. A target that is merely deleted on this device
     * keeps its quote (the other side can still locate theirs).
     */
    fun liveQuote(quote: QuoteData?, targetRecalled: Boolean): QuoteData? =
        if (targetRecalled) null else quote

    /**
     * §67 F3: spoiler ranges flattened for local stores that keep
     * a decoded body (favorites): "first-last,first-last" with
     * inclusive ends, exactly the ranges [Decoded.spoilerRanges]
     * carries. Empty ranges flatten to the empty string.
     */
    fun encodeRangeList(ranges: List<IntRange>): String =
        ranges.joinToString(",") { "${it.first}-${it.last}" }

    /** Inverse of [encodeRangeList]; anything malformed is dropped. */
    fun parseRangeList(raw: String?): List<IntRange> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(",").mapNotNull { part ->
            val bits = part.trim().split("-")
            if (bits.size != 2) return@mapNotNull null
            val a = bits[0].toIntOrNull() ?: return@mapNotNull null
            val b = bits[1].toIntOrNull() ?: return@mapNotNull null
            if (a < 0 || b < a) null else a..b
        }
    }

    /** One-line quote summary of a text body: whitespace folded, capped. */
    fun summarizeText(body: String): String {
        val oneLine = body.replace(WHITESPACE, " ").trim()
        return if (oneLine.length <= SUMMARY_MAX) {
            oneLine
        } else {
            oneLine.take(SUMMARY_MAX) + "…"
        }
    }

    /**
     * Summary for quoting any message kind. §35.1: the kind labels
     * resolve through string resources (the same main_summary_*
     * values the conversation list already uses), so the snapshot
     * is written in the sender's language — the same snapshot
     * semantics as the pat suffix. The constants stay as the
     * resource-missing fallback, byte-identical to the historic
     * values; nothing anywhere compares summary text for equality
     * (quote lookup is by message id), so this cannot mismatch.
     */
    fun summarize(
        isVoice: Boolean,
        isImage: Boolean,
        textBody: String?,
        isVideo: Boolean = false,
        hasSpoiler: Boolean = false,
        /** §85.3: a transfer card quotes as its kind label, never the note. */
        kind: String? = null
    ): String = when {
        kind == KIND_TRANSFER ->
            Str.get(R.string.main_summary_transfer).ifEmpty { TRANSFER_SUMMARY }
        kind == KIND_PACKET -> {
            // §86.1: a packet card quotes as its kind label, never
            // the blessing — but the body alone cannot say gift
            // from packet, so a gift snapshot quotes as [礼物]
            // only when the caller passes the gift kind through;
            // plain packet bodies quote as [红包].
            if (textBody?.startsWith(GIFT_SUMMARY) == true) {
                Str.get(R.string.main_summary_gift).ifEmpty { GIFT_SUMMARY }
            } else {
                Str.get(R.string.main_summary_packet).ifEmpty { PACKET_SUMMARY }
            }
        }
        kind == KIND_COLLECT ->
            Str.get(R.string.main_summary_collection).ifEmpty { COLLECT_SUMMARY }
        isVideo -> Str.get(R.string.main_summary_video).ifEmpty { VIDEO_SUMMARY }
        isVoice -> Str.get(R.string.main_summary_voice).ifEmpty { VOICE_SUMMARY }
        isImage -> Str.get(R.string.main_summary_image).ifEmpty { IMAGE_SUMMARY }
        // §67 F3: a spoiler's quote snapshot is the mask, never
        // the body — the snapshot is stored in the quoting
        // message and shown to whoever sees that message.
        textBody != null && hasSpoiler ->
            Str.get(R.string.chat_spoiler_preview).ifEmpty { SPOILER_SUMMARY }
        textBody != null -> summarizeText(textBody)
        else -> Str.get(R.string.main_summary_undecryptable)
            .ifEmpty { UNDECRYPTABLE_SUMMARY }
    }

    private val WHITESPACE = Regex("\\s+")
}
