package com.tuxunchat.android.data

/**
 * Ownership gate for every server row that is about to enter a
 * per-account local store (audit D1, design card §25.1).
 *
 * A realtime callback or an async pull captures the account that
 * started it. The row may be merged only while that exact account is
 * still the bound account, and only when the row itself belongs to
 * that account. Anything else is dropped before it can be persisted,
 * notified about or receipted under the wrong identity.
 */
object SyncOwnership {

    fun isCurrent(capturedUid: String?, currentUid: String?): Boolean =
        capturedUid != null && capturedUid == currentUid

    fun ownsDirectRow(
        capturedUid: String?,
        currentUid: String?,
        senderId: String,
        recipientId: String
    ): Boolean =
        isCurrent(capturedUid, currentUid) &&
            (senderId == capturedUid || recipientId == capturedUid)

    fun ownsGroupRow(
        capturedUid: String?,
        currentUid: String?,
        groupId: String,
        currentGroupIds: Set<String>
    ): Boolean =
        isCurrent(capturedUid, currentUid) && groupId in currentGroupIds
}
