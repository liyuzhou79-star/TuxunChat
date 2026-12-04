package com.tuxunchat.android.data

/**
 * Conversation-list preview resolution (design card §146 F2).
 *
 * The list used to decrypt the conversation's newest row ([last])
 * and show it as the preview. That row is not always a message
 * a human can see: a message edit arrives as its own `msgedit`
 * row whose body IS the new text, and group poll ballots, poll
 * closes and chain join/close/leave rows are data rows with an
 * empty (or incidental) body. All of them are `TYPE_TEXT` rows,
 * so no plaintext field tells them apart from a real message —
 * only decrypting the envelope reveals the kind.
 *
 * The visible symptoms, all from the same root cause:
 * - editing an old message hijacked the preview with that old
 *   message's new text, and bumped the conversation to the top;
 * - a group member voting in a poll blanked the group's preview
 *   (a ballot's body is ""), and bumped the group;
 * - editing the last message happened to preview correctly, but
 *   only because the edit row itself was `last` — §133.1's
 *   "the preview follows the new text" was the right conclusion
 *   for the wrong reason.
 *
 * [resolve] scans the conversation's rows newest-first and
 * returns the last row a human can actually see, with any edit
 * to it folded in — the same fold the chat screen, search and
 * favorites already apply (MessageEditLogic.editsFor), but
 * without decrypting the whole conversation: the scan stops at
 * the first real row, so in the common case (the newest row is
 * a real message) it costs exactly one decrypt, the same as the
 * old path. Only a tail of consecutive data rows costs more,
 * one decrypt per tail row.
 *
 * Rows come in store order (ascending by createdMs, then id —
 * the LocalChatStore/LocalGroupStore sort) and are scanned
 * reversed. The scan never mutates anything and never touches
 * the network; it is pure apart from the injected [RowView.decrypt].
 */
object ListPreviewLogic {

    /** What the preview pipeline stores: the visible source row and its decoded envelope (null = media / notice / undecryptable — the row's own flags carry those cases, exactly like the old path). */
    data class Resolved(
        val sourceId: String,
        val decoded: TextEnvelope.Decoded?
    )

    /**
     * Minimal view of a stored row the tail scan needs. [isRealPlaintext]
     * covers every row that is visible in the timeline on its own
     * face without decrypting (media kinds, recalled rows, synthetic
     * notice/card rows). [dataTarget] answers, for a decrypted text
     * row, whether it is a data row: null = a real message; a target
     * id = an edit row for that message; "" = some other data row
     * (a group ballot/close/join/leave) with nothing to fold.
     */
    interface RowView {
        val id: String
        val createdMs: Long
        val isRealPlaintext: Boolean
        fun decrypt(): TextEnvelope.Decoded?
        fun dataTarget(decoded: TextEnvelope.Decoded): String?
    }

    /**
     * Finds the last visible row in [rows] (store order, ascending)
     * and folds the newest edit to it, if any edit row sits in the
     * tail above it. Returns null when [rows] is empty — the caller
     * falls back to decrypting `last` directly, the pre-§146 path.
     *
     * Edit folding rule: edits are recorded while scanning down
     * from the newest row, so the first edit seen for a target is
     * its latest one; an edit whose target is not the source row
     * (an old message edited) is recorded and then ignored, which
     * is what keeps it from hijacking the preview.
     */
    fun resolve(rows: List<RowView>): Resolved? {
        val edits = HashMap<String, String>()
        for (row in rows.asReversed()) {
            if (row.isRealPlaintext) return Resolved(row.id, null)
            val decoded = row.decrypt() ?: return Resolved(row.id, null)
            val target = row.dataTarget(decoded)
            if (target == null) {
                val editedBody = edits[row.id]
                return Resolved(
                    row.id,
                    if (editedBody != null) decoded.copy(body = editedBody) else decoded
                )
            }
            if (target.isNotEmpty()) edits.putIfAbsent(target, decoded.body)
        }
        return null
    }

    /** Adapter for one-to-one rows (§146.8). */
    class PeerRow(
        private val message: LocalMessage,
        private val decryptFn: (LocalMessage) -> TextEnvelope.Decoded?
    ) : RowView {
        override val id: String get() = message.id
        override val createdMs: Long get() = message.createdMs
        override val isRealPlaintext: Boolean get() =
            message.isVideo() || message.isVoice() || message.isImage() || message.isSticker() ||
                message.isRecalled || message.isFriendNotice() || message.isWipeNotice() ||
                message.isKeyRotationNotice() || message.isKeyGateCard()
        override fun decrypt(): TextEnvelope.Decoded? = decryptFn(message)
        override fun dataTarget(decoded: TextEnvelope.Decoded): String? =
            if (decoded.isMsgEdit) decoded.editTargetId ?: "" else null
    }

    /** Adapter for group rows (§146.8). */
    class GroupRow(
        private val message: LocalGroupMessage,
        private val decryptFn: (LocalGroupMessage) -> TextEnvelope.Decoded?
    ) : RowView {
        override val id: String get() = message.id
        override val createdMs: Long get() = message.createdMs
        override val isRealPlaintext: Boolean get() =
            message.isVideo() || message.isVoice() || message.isImage() || message.isSticker() ||
                message.isRecalled
        override fun decrypt(): TextEnvelope.Decoded? = decryptFn(message)
        override fun dataTarget(decoded: TextEnvelope.Decoded): String? =
            if (decoded.isGroupDataRow) decoded.editTargetId ?: "" else null
    }
}
