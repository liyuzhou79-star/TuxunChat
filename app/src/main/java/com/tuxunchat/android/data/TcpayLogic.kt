package com.tuxunchat.android.data

/**
 * TCPay pure logic (design card §85): amounts, limits, transfer
 * states. No Android, no network — unit-tested.
 *
 * Money is integer coins only. The server is the authority on every
 * number; these checks exist so the page can explain a bad amount
 * before the round trip, never to overrule the server.
 */
object TcpayLogic {

    /** Welcome grant, tentative (design §85.0): the server's function holds the same number. */
    const val WELCOME_AMOUNT: Long = 200L

    /** Single-transfer cap, tentative (design §85.0). */
    const val MAX_TRANSFER: Long = 1000L

    /** Single-packet total cap, tentative (design §85.0; v2). */
    const val MAX_PACKET_TOTAL: Long = 2000L

    /** Per-person daily send cap (transfers + packets), tentative (design §85.0). */
    const val DAILY_SEND_MAX: Long = 5000L

    /** A pending transfer / packet lives this long before auto-refund. */
    const val CLAIM_WINDOW_HOURS: Long = 24L

    /** Transfer / packet note cap (characters). */
    const val NOTE_MAX: Int = 40

    /**
     * Sanitises a typed note: trimmed, capped at [NOTE_MAX]
     * characters. The server enforces the same cap; this only
     * keeps the page honest before the round trip.
     */
    fun sanitizeNote(text: String): String =
        text.trim().take(NOTE_MAX)

    /** What is wrong with a typed amount, if anything. */
    enum class AmountCheck {
        OK, EMPTY, NOT_POSITIVE, OVER_SINGLE_MAX, OVER_BALANCE
    }

    /**
     * Parses a typed amount: digits only, no sign, no decimal point.
     * Null for blank / non-digit / overflow input. Leading zeroes
     * are fine ("007" = 7) — the page normalises on confirm.
     */
    fun parseAmountInput(text: String): Long? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        if (!trimmed.all { it in '0'..'9' }) return null
        return trimmed.toLongOrNull()
    }

    /** Client-side amount verdict against the single cap and the known balance. */
    fun checkAmount(amount: Long?, balance: Long?): AmountCheck = when {
        amount == null -> AmountCheck.EMPTY
        amount < 1 -> AmountCheck.NOT_POSITIVE
        amount > MAX_TRANSFER -> AmountCheck.OVER_SINGLE_MAX
        balance != null && amount > balance -> AmountCheck.OVER_BALANCE
        else -> AmountCheck.OK
    }

    /** The server transfer lifecycle (§85.5). */
    enum class TransferStatus { PENDING, CLAIMED, REFUNDED, UNKNOWN }

    /** Parses the server status word; anything unrecognised is UNKNOWN, never a lie. */
    fun statusOf(raw: String?): TransferStatus = when (raw?.trim()?.lowercase()) {
        "pending" -> TransferStatus.PENDING
        "claimed" -> TransferStatus.CLAIMED
        "refunded", "expired" -> TransferStatus.REFUNDED
        else -> TransferStatus.UNKNOWN
    }

    /**
     * What the card shows (§85.3): a pending transfer whose server
     * expiry has passed is already a refund — the expiry instant is
     * server-set, so the local clock may flip the label; the next
     * server read confirms it (the claim path lazy-settles first).
     */
    fun displayStatus(
        status: TransferStatus,
        expiresAtMs: Long,
        nowMs: Long
    ): TransferStatus = when {
        status == TransferStatus.PENDING && expiresAtMs > 0 && nowMs > expiresAtMs ->
            TransferStatus.REFUNDED
        else -> status
    }

    /** True when the server expiry instant has passed. */
    fun isExpired(expiresAtMs: Long, nowMs: Long): Boolean =
        expiresAtMs > 0 && nowMs > expiresAtMs

    /** Parses an ISO-8601 instant (the shape PostgREST returns) to epoch ms; 0 when unreadable. */
    fun parseIsoMs(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        return runCatching {
            java.time.Instant.parse(raw).toEpochMilli()
        }.getOrDefault(0L)
    }

    /** Ledger kinds that put coins INTO the wallet (the rest take them out). */
    fun isInboundKind(kind: String): Boolean = when (kind) {
        "welcome", "admin_grant", "transfer_in", "packet_in",
        "packet_refund", "transfer_refund", "gift_in" -> true
        else -> false
    }

    /** Month key ("yyyy-MM") for ledger grouping, from an ISO instant; "" when unreadable. */
    fun monthKeyOf(isoCreatedAt: String?): String {
        if (isoCreatedAt.isNullOrBlank()) return ""
        return runCatching {
            val instant = java.time.Instant.parse(isoCreatedAt)
            val date = instant.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            "%04d-%02d".format(date.year, date.monthValue)
        }.getOrDefault("")
    }
}
