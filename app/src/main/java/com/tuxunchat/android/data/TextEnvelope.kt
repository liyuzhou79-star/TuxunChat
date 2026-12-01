package com.tuxunchat.android.data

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
    @SerialName("f") val forwarded: Boolean = false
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
        val forwarded: Boolean = false
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    /** The plaintext to encrypt. Bare [body] when there is nothing extra to carry. */
    fun encode(body: String, quote: QuoteData? = null, forwarded: Boolean = false): String {
        if (quote == null && !forwarded) return body
        return PREFIX + json.encodeToString(
            EnvelopeJson.serializer(),
            EnvelopeJson(body = body, quote = quote, forwarded = forwarded)
        )
    }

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
            Decoded(body = parsed.body, quote = parsed.quote, forwarded = parsed.forwarded)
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

    /** Summary for quoting any message kind. */
    fun summarize(
        isVoice: Boolean,
        isImage: Boolean,
        textBody: String?,
        isVideo: Boolean = false
    ): String = when {
        isVideo -> VIDEO_SUMMARY
        isVoice -> VOICE_SUMMARY
        isImage -> IMAGE_SUMMARY
        textBody != null -> summarizeText(textBody)
        else -> "这条消息解不开"
    }

    private val WHITESPACE = Regex("\\s+")
}
