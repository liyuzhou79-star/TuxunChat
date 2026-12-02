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
    @SerialName("cd") val callDurationSec: Int? = null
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
        val callDurationSec: Int? = null
    ) {
        val isPat: Boolean get() = kind == KIND_PAT
        val isCard: Boolean get() = kind == KIND_CARD && card != null
        val isLoc: Boolean get() = kind == KIND_LOC && location != null
        val isCallLog: Boolean get() = kind == KIND_CALLOG
    }

    const val KIND_PAT = "pat"
    const val KIND_CARD = "card"
    const val KIND_LOC = "loc"
    const val KIND_CALLOG = "callog"
    const val LOCATION_SUMMARY = "[位置]"
    const val CALL_SUMMARY = "[通话]"
    const val UNDECRYPTABLE_SUMMARY = "这条消息解不开"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    /** The plaintext to encrypt. Bare [body] when there is nothing extra to carry. */
    fun encode(
        body: String,
        quote: QuoteData? = null,
        forwarded: Boolean = false,
        mentions: List<String> = emptyList()
    ): String {
        if (quote == null && !forwarded && mentions.isEmpty()) return body
        return PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(body = body, quote = quote, forwarded = forwarded, mentions = mentions)
        )
    }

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
        suffix: String? = null
    ): String =
        PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(
                body = "",
                kind = KIND_PAT,
                patFrom = fromName,
                patTo = toName,
                patTargetId = targetId,
                patSuffix = suffix?.trim()?.takeIf { it.isNotEmpty() }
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
                callDurationSec = parsed.callDurationSec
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
        isVideo: Boolean = false
    ): String = when {
        isVideo -> Str.get(R.string.main_summary_video).ifEmpty { VIDEO_SUMMARY }
        isVoice -> Str.get(R.string.main_summary_voice).ifEmpty { VOICE_SUMMARY }
        isImage -> Str.get(R.string.main_summary_image).ifEmpty { IMAGE_SUMMARY }
        textBody != null -> summarizeText(textBody)
        else -> Str.get(R.string.main_summary_undecryptable)
            .ifEmpty { UNDECRYPTABLE_SUMMARY }
    }

    private val WHITESPACE = Regex("\\s+")
}
