package com.tuxunchat.android.data

/**
 * Pure decisions for the v2.0.0 message interactions (design card
 * §17.6): the recall window and group @-mention text segmentation.
 * Everything here is unit-tested.
 */
object RecallLogic {

    /** WeChat's window: a message can be recalled within 2 minutes. */
    const val WINDOW_MS = 2 * 60 * 1000L

    /**
     * True when [message] may still be recalled by its sender: mine,
     * not already recalled, and inside the window. The server guard
     * (schema-v6) enforces the same window, so a stale UI can never
     * recall more than the server would accept anyway.
     */
    fun canRecall(
        isMine: Boolean,
        createdMs: Long,
        recalledAt: String?,
        nowMs: Long
    ): Boolean {
        if (!isMine || recalledAt != null || createdMs <= 0L) return false
        val age = nowMs - createdMs
        return age >= 0 && age <= WINDOW_MS
    }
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
