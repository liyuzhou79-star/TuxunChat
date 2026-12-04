package com.tuxunchat.android.data

/**
 * Which reason a multi-select one-by-one forward shows when
 * nothing was forwardable (design card §146 F1).
 *
 * The old branch only knew two kinds: all-packets showed the
 * packet copy, everything else showed the transfer copy — so a
 * selection of merged records only was announced as "transfer
 * cards can't be forwarded", and the group side announced every
 * all-blocked selection as "packet cards can't be forwarded".
 * A merged record is neither: it CAN be merged-forwarded, it
 * just can't be forwarded one by one (it would arrive as its
 * bare "[聊天记录]" title, §112.1). The copy has to name the
 * mode, not just the kind.
 *
 * [pickAllBlocked] takes the counts the two screens already
 * compute; `transfers` is `skipped - packets - merged` on the
 * one-to-one side (the same elimination ForwardBus uses for its
 * bookkeeping) and 0 on the group side, where a transfer card
 * passes the one-by-one filter. A mixed selection — or one
 * containing rows that would not decrypt — names no kind and
 * gets the generic copy, because no single kind is true of it.
 */
object MultiForwardSkippedLogic {

    enum class AllBlocked {
        MERGED,
        PACKET,
        TRANSFER,
        GENERIC
    }

    fun pickAllBlocked(
        packets: Int,
        merged: Int,
        transfers: Int,
        total: Int
    ): AllBlocked = when {
        total <= 0 -> AllBlocked.GENERIC
        merged > 0 && merged == total -> AllBlocked.MERGED
        packets > 0 && packets == total -> AllBlocked.PACKET
        transfers > 0 && transfers == total -> AllBlocked.TRANSFER
        else -> AllBlocked.GENERIC
    }
}
