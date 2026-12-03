package com.tuxunchat.android.data

/**
 * Unclaimed-transfer bookkeeping (§118.1): the pure decisions
 * behind "this transfer still needs picking up".
 *
 * A transfer is pending when the server cache says PENDING, or
 * when the cache has never seen it and it is still inside the
 * 24-hour claim window (§85.2 — after that the server refunds
 * it). A null state on a fresh transfer is pending, not unknown:
 * the cache only learns a transfer from a server read, and the
 * list must not wait for one to flag it.
 */
object TransferPendingLogic {

    /** A transfer auto-returns 24 h after it is sent (§85.2). */
    const val TRANSFER_TTL_MS = 24L * 60 * 60 * 1000

    /** The pending-transfer store keeps entries 48 h (§118.1). */
    const val STORE_RETENTION_MS = 48L * 60 * 60 * 1000

    /**
     * True when [transferId] (created at [createdMs]) still
     * needs picking up: the server cache says PENDING, or it has
     * never seen the transfer and the 24-hour window is still
     * open. CLAIMED / REFUNDED in the cache end it; a null cache
     * entry past the window ends it too.
     */
    fun isPending(
        transferId: String,
        createdMs: Long,
        states: Map<String, TcpayRepository.TransferState>,
        nowMs: Long
    ): Boolean {
        return when (states[transferId]?.status) {
            TcpayLogic.TransferStatus.PENDING -> true
            TcpayLogic.TransferStatus.CLAIMED,
            TcpayLogic.TransferStatus.REFUNDED -> false
            // No server read yet (or an UNKNOWN status): pending
            // only inside the claim window.
            null, TcpayLogic.TransferStatus.UNKNOWN ->
                createdMs > 0L && nowMs - createdMs < TRANSFER_TTL_MS
        }
    }

    /**
     * True when any transfer in [transfers] (transfer id ->
     * created ms, this peer's slice of the store) is still
     * pending. A null or empty map has none.
     */
    fun hasPendingTransfer(
        transfers: Map<String, Long>?,
        states: Map<String, TcpayRepository.TransferState>,
        nowMs: Long
    ): Boolean =
        transfers?.any { (id, createdMs) ->
            isPending(id, createdMs, states, nowMs)
        } == true

    /**
     * The message id of the newest still-pending transfer among
     * [candidates] (message id -> transfer id to created ms), or
     * null when none is pending. The chat's ^ button jumps to it.
     */
    fun latestPendingMessageId(
        candidates: Map<String, Pair<String, Long>>,
        states: Map<String, TcpayRepository.TransferState>,
        nowMs: Long
    ): String? =
        candidates.entries
            .filter { (_, transfer) ->
                isPending(transfer.first, transfer.second, states, nowMs)
            }
            .maxByOrNull { it.value.second }
            ?.key
}
