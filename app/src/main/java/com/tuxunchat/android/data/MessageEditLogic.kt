package com.tuxunchat.android.data

/**
 * Pure decisions for message editing (design card §113.1).
 * Edits ride the envelope as a data row (kind "msgedit", like the
 * poll/chain data rows): the row names its target and carries the
 * replacement text, and every client holding the same rows folds
 * the same latest edit onto the target — zero backend schema.
 *
 * Time is each row's server timestamp ([EditRow.createdMs] /
 * [Target.createdMs]); ties break on the row id so every client
 * orders identically (same tie-break as [GroupFunLogic]).
 */
object MessageEditLogic {

    /** How long after sending a text may still be edited (§113.1): 5 minutes. */
    const val EDIT_WINDOW_MS = 5 * 60 * 1000L

    /**
     * Receiver-side slack (§113.1): an edit row may carry a
     * timestamp up to this far BEFORE its target — the sender's
     * local clock against the server clock. Anything earlier is
     * treated as a forged or broken row and dropped.
     */
    const val SKEW_TOLERANCE_MS = 60_000L

    /** The folded result for one target message. */
    data class EditedBody(
        /** The replacement text (already trimmed). */
        val body: String,
        /** When the winning edit row was created. */
        val editedAtMs: Long
    )

    /** What the fold needs to know about a candidate target row. */
    data class Target(
        val messageId: String,
        val senderId: String,
        val createdMs: Long,
        /** True when the row is a plain text row (msg_type text). */
        val isText: Boolean,
        /** Burn-after-reading seconds snapshot; null = does not burn. */
        val burnSeconds: Int?,
        /** Recall stamp; null while the message stands. */
        val recalledAt: String?
    )

    /** One decoded edit row, reduced to what the fold needs. */
    data class EditRow(
        val messageId: String,
        val senderId: String,
        val createdMs: Long,
        /** True when the row's send failed — it never reached the peer. */
        val failed: Boolean,
        val targetId: String,
        val newBody: String
    )

    /**
     * Folds [edits] onto [targets] (§113.1). A row only counts when
     * every check passes — anything else is dropped, never applied:
     * the send failed; the new text is blank; the target is absent,
     * not a text row, burning, or already recalled; the editor is
     * not the target's sender (the envelope is forgeable in-group,
     * so authority comes from the sender match, same as
     * [GroupFunLogic.tallyPoll] / [GroupFunLogic.chainState]); or
     * the edit falls outside the window around the target's own
     * send time. Several valid edits on one target resolve to the
     * latest one, ties broken by row id.
     */
    fun editsFor(
        targets: Map<String, Target>,
        edits: List<EditRow>
    ): Map<String, EditedBody> {
        val winners = mutableMapOf<String, EditRow>()
        for (edit in edits) {
            if (edit.failed) continue
            val body = edit.newBody.trim()
            if (body.isEmpty()) continue
            val target = targets[edit.targetId] ?: continue
            if (!target.isText) continue
            if (target.burnSeconds != null) continue
            if (target.recalledAt != null) continue
            if (edit.senderId != target.senderId) continue
            val delta = edit.createdMs - target.createdMs
            if (delta < -SKEW_TOLERANCE_MS || delta > EDIT_WINDOW_MS) continue
            val current = winners[edit.targetId]
            if (current == null ||
                edit.createdMs > current.createdMs ||
                (edit.createdMs == current.createdMs && edit.messageId > current.messageId)
            ) {
                winners[edit.targetId] = edit
            }
        }
        return winners.mapValues { (_, edit) ->
            EditedBody(body = edit.newBody.trim(), editedAtMs = edit.createdMs)
        }
    }

    /**
     * Whether the long-press menu may offer "Edit" for this row
     * (§113.1): my own plain text, inside the 5-minute window,
     * standing (not recalled), not burning, outside a temp room,
     * and settled (not pending / failed). Spoiler texts are never
     * editable — their ranges index the old body, so a rewrite
     * would lay the hidden text bare.
     */
    fun canEdit(
        isMine: Boolean,
        isText: Boolean,
        decoded: TextEnvelope.Decoded?,
        createdMs: Long,
        recalledAt: String?,
        burnSeconds: Int?,
        tempRoom: Boolean,
        pending: Boolean,
        failed: Boolean,
        nowMs: Long
    ): Boolean {
        if (!isMine || !isText || decoded == null) return false
        if (!decoded.isPlainText || decoded.hasSpoiler) return false
        if (recalledAt != null || burnSeconds != null) return false
        if (tempRoom || pending || failed) return false
        if (createdMs <= 0L) return false
        return nowMs - createdMs <= EDIT_WINDOW_MS
    }
}
