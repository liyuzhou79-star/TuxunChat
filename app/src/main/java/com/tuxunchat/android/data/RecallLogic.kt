package com.tuxunchat.android.data

/**
 * Pure decisions for the v2.0.0 message interactions (design card
 * §17.6): the recall window and group @-mention text segmentation.
 * Everything here is unit-tested.
 */
object RecallLogic {

    /**
     * True when [message] may still be recalled by its sender:
     * mine and not already recalled. Since §59.15 (v2.3.0) there
     * is NO time window — the owner decided any message may be
     * recalled at any age; schema-v15 rewrote the server guard to
     * match. [nowMs] is kept in the signature for call-site
     * stability and is intentionally unused.
     */
    fun canRecall(
        isMine: Boolean,
        createdMs: Long,
        recalledAt: String?,
        nowMs: Long
    ): Boolean {
        if (!isMine || recalledAt != null || createdMs <= 0L) return false
        return true
    }
}

/**
 * The recall notice text (§59.15): a fixed fact segment that
 * always renders — the recaller can decorate it with a short
 * prefix/suffix but can never blank it out (a lone "." or space
 * trims to nothing and the fact segment still stands). The
 * rendered line is snapshotted into the row's recall_note at
 * recall time, so both sides see the recaller's wording.
 */
object RecallNoteLogic {

    /** Max length of each editable decoration segment, in characters. */
    const val SEGMENT_MAX = 12

    /** The fact segment, in the recaller's language at recall time. */
    fun factSegment(isMine: Boolean, senderName: String, mineText: String, peerText: String): String =
        if (isMine) mineText else peerText

    /**
     * The full recall line (§119): the name leads, then prefix +
     * fact + suffix. The name is just a name — never a sentence
     * that already contains the fact. The old call sites passed
     * chat_recall_you ("你撤回了一条消息") as the lead, so the fact
     * rendered twice: "你撤回了一条消息 撤回了一条消息，就当无事发生".
     */
    fun renderLine(
        name: String,
        prefix: String,
        fact: String,
        suffix: String
    ): String = name + " " + render(prefix, fact, suffix)

    /**
     * Renders the full notice from stored parts: the name leads
     * (added by the renderer), then prefix + fact + suffix. The
     * stored prefix/suffix are the recaller's own; the fact
     * segment is rendered in the VIEWER's language from the
     * recaller-perspective marker [note] format instead — see
     * [composeStored].
     */
    fun render(prefix: String, fact: String, suffix: String): String {
        val p = prefix.trim().take(SEGMENT_MAX)
        val s = suffix.trim().take(SEGMENT_MAX)
        return buildString {
            if (p.isNotEmpty()) append(p).append(' ')
            append(fact)
            if (s.isNotEmpty()) append(' ').append(s)
        }
    }

    /**
     * What gets stored in recall_note: "prefix\u0001suffix" of the
     * recaller (either side may be empty). The fact segment is NOT
     * stored — each side renders it in its own language, with the
     * correct perspective (the recaller sees "你…", the peer sees
     * "<name>…"). A stored value without the separator is a legacy
     * full-text note and renders as-is.
     */
    const val SEPARATOR = "\u0001"

    fun composeStored(prefix: String, suffix: String): String =
        prefix.trim().take(SEGMENT_MAX) + SEPARATOR + suffix.trim().take(SEGMENT_MAX)

    /** Splits a stored note into (prefix, suffix); null when not in stored form. */
    fun splitStored(note: String): Pair<String, String>? {
        val idx = note.indexOf(SEPARATOR)
        if (idx < 0) return null
        return note.substring(0, idx) to note.substring(idx + 1)
    }

    /** Preset templates (index-aligned with the settings UI): (prefix, suffix) pairs. */
    val PRESETS: List<Pair<String, String>> = listOf(
        "" to "",
        "嗖——" to "",
        "" to "，就當無事發生",
        "魔法時刻：" to "✨"
    )

    private val PUNCT_ONLY =
        Regex("^[\\s.。·•…,!?！？、,，;；:：'\"“”‘’\\-—_~]+$")

    /**
     * Whether one decoration segment may be saved (§59.15): an
     * empty segment is fine (no decoration), and any segment with
     * real content is fine — but a segment made ONLY of
     * punctuation/space (a lone "." is the canonical abuse) is
     * refused, so the decoration can never pretend to be the
     * whole notice. Emoji count as content.
     */
    fun segmentValid(segment: String): Boolean {
        if (segment.isEmpty()) return true
        val trimmed = segment.trim()
        // A segment the user actually filled in must carry real
        // content: all-spaces or all-punctuation does not save
        // (the owner's "a lone dot or space cannot save" rule).
        return trimmed.isNotEmpty() && !PUNCT_ONLY.matches(trimmed)
    }

    /** Both segments valid = the template may be saved. */
    fun templateValid(prefix: String, suffix: String): Boolean =
        segmentValid(prefix) && segmentValid(suffix)
}

/** Splits a group message body into plain / @-mention segments for highlighting. */
object MentionLogic {

    /** One run of text; [mention] runs render highlighted. */
    data class Segment(val text: String, val mention: Boolean)

    /**
     * Finds "@name" occurrences for every name in [names] (longest
     * first so "小明同学" wins over "小明"). A mention only counts
     * when the name is followed by whitespace, punctuation or the
     * end of the text — "@小明abc" is not a mention of 小明.
     */
    fun segments(body: String, names: Collection<String>): List<Segment> {
        val candidates = names.filter { it.isNotBlank() }.distinct()
            .sortedByDescending { it.length }
        if (candidates.isEmpty() || body.isEmpty()) {
            return listOf(Segment(body, mention = false))
        }
        val out = mutableListOf<Segment>()
        val plain = StringBuilder()
        var i = 0
        while (i < body.length) {
            var matched: String? = null
            if (body[i] == '@') {
                for (name in candidates) {
                    if (body.startsWith(name, i + 1)) {
                        val end = i + 1 + name.length
                        if (end >= body.length || !body[end].isLetterOrDigit()) {
                            matched = name
                            break
                        }
                    }
                }
            }
            if (matched != null) {
                if (plain.isNotEmpty()) {
                    out += Segment(plain.toString(), mention = false)
                    plain.clear()
                }
                out += Segment("@" + matched, mention = true)
                i += 1 + matched.length
            } else {
                plain.append(body[i])
                i++
            }
        }
        if (plain.isNotEmpty()) out += Segment(plain.toString(), mention = false)
        return out
    }
}
