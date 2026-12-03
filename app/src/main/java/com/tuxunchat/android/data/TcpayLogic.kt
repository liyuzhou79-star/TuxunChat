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

    /** Daily check-in grant, tentative (design §90.0: design doc suggests 5–10, takes 10). */
    const val CHECKIN_AMOUNT: Long = 10L

    /**
     * Single admin-grant cap, tentative (design §90.0: no suggested
     * value in the design doc — a client-side fat-finger guard
     * only; the server only refuses amounts below 1, and the admin
     * can always grant again for more).
     */
    const val ADMIN_GRANT_MAX: Long = 10000L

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
        "welcome", "admin_grant", "checkin", "transfer_in", "packet_in",
        "packet_refund", "transfer_refund", "gift_in" -> true
        else -> false
    }

    /** What is wrong with a typed admin-grant amount, if anything (§90.4). */
    enum class GrantCheck {
        OK, EMPTY, NOT_POSITIVE, OVER_MAX
    }

    /**
     * Client-side admin-grant verdict against the single-grant cap.
     * The balance plays no part — a grant mints coins, it does not
     * deduct them from the admin's own wallet; the server re-checks
     * the range and the admin identity.
     */
    fun checkGrantAmount(amount: Long?): GrantCheck = when {
        amount == null -> GrantCheck.EMPTY
        amount < 1 -> GrantCheck.NOT_POSITIVE
        amount > ADMIN_GRANT_MAX -> GrantCheck.OVER_MAX
        else -> GrantCheck.OK
    }

    /**
     * Detects "schema-v19 has not run yet" backend errors (§88
     * F-T1), so the pages can show the honest server-pending card
     * instead of a generic load failure. PostgREST reports a
     * missing table as PGRST205 / a schema-cache miss; Postgres
     * itself uses 42P01 ("relation ... does not exist") — the same
     * signals MomentsLogic.isSchemaMissing reads for the v2 tables.
     * [code] is the PostgREST error code (RestException.error),
     * [text] the error description or message, either may be null.
     */
    fun isSchemaMissing(code: String?, text: String?): Boolean {
        val errorCode = code.orEmpty().uppercase()
        if (errorCode == "PGRST205" || errorCode == "42P01") return true
        val lower = text.orEmpty().lowercase()
        return lower.contains("schema cache") ||
            lower.contains("could not find the table") ||
            (lower.contains("tcpay") && lower.contains("does not exist"))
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

    // ---- Red packets (§86) ----

    /** A packet's kind (§86.1): normal (equal shares), lucky (random shares), gift (a reskin of a 1-share packet). */
    enum class PacketKind { NORMAL, LUCKY, GIFT }

    /** Parses the server kind word; anything unrecognised is NORMAL, never a lie. */
    fun packetKindOf(raw: String?): PacketKind = when (raw?.trim()?.lowercase()) {
        "lucky" -> PacketKind.LUCKY
        "gift" -> PacketKind.GIFT
        else -> PacketKind.NORMAL
    }

    /** The server packet lifecycle (§86.5). */
    enum class PacketStatus { ACTIVE, DRAINED, CLOSED, UNKNOWN }

    /** Parses the server status word; anything unrecognised is UNKNOWN, never a lie. */
    fun packetStatusOf(raw: String?): PacketStatus = when (raw?.trim()?.lowercase()) {
        "active" -> PacketStatus.ACTIVE
        "drained" -> PacketStatus.DRAINED
        "closed" -> PacketStatus.CLOSED
        else -> PacketStatus.UNKNOWN
    }

    /**
     * What the card shows (§86.4): an active packet whose server
     * expiry has passed is already closed — the expiry instant is
     * server-set, so the local clock may flip the label; the next
     * server read confirms it (the claim/detail paths lazy-settle
     * first).
     */
    fun displayPacketStatus(
        status: PacketStatus,
        expiresAtMs: Long,
        nowMs: Long
    ): PacketStatus = when {
        status == PacketStatus.ACTIVE && expiresAtMs > 0 && nowMs > expiresAtMs ->
            PacketStatus.CLOSED
        else -> status
    }

    /** What is wrong with a typed packet total / share count, if anything. */
    enum class PacketCheck {
        OK, EMPTY, NOT_POSITIVE, OVER_TOTAL_MAX, OVER_BALANCE,
        TOO_SMALL, COUNT_INVALID, COUNT_OVER_GROUP
    }

    /**
     * Client-side packet verdict against the single-packet cap, the
     * known balance and (for groups) the member count. The server
     * re-checks everything — this only explains a bad form before
     * the round trip.
     */
    fun checkPacket(
        total: Long?,
        count: Int?,
        kind: PacketKind,
        balance: Long?,
        memberCount: Int?
    ): PacketCheck = when {
        total == null || count == null -> PacketCheck.EMPTY
        total < 1 || count < 1 -> PacketCheck.NOT_POSITIVE
        total > MAX_PACKET_TOTAL -> PacketCheck.OVER_TOTAL_MAX
        // Every share must be at least 1 coin, whichever kind —
        // a normal packet below its share count would hand out
        // 0-coin shares, and a lucky draw cannot draw from less
        // than one coin per share either.
        total < count -> PacketCheck.TOO_SMALL
        kind != PacketKind.GIFT && memberCount != null && count > memberCount ->
            PacketCheck.COUNT_OVER_GROUP
        kind == PacketKind.GIFT && count != 1 -> PacketCheck.COUNT_INVALID
        balance != null && total > balance -> PacketCheck.OVER_BALANCE
        else -> PacketCheck.OK
    }

    /**
     * A normal packet's shares (§86.5): equal integer division,
     * the remainder goes to the last share — the same rule the
     * server's claim function applies, so the shares always add up
     * to exactly [total]. Empty for a non-positive count.
     */
    fun splitNormal(total: Long, count: Int): List<Long> {
        if (count < 1 || total < 1) return emptyList()
        val base = total / count
        val remainder = total % count
        return List(count) { index ->
            base + if (index == count - 1) remainder else 0L
        }
    }

    /**
     * A lucky draw's upper bound (§86.5, double-mean rule): with
     * [remaining] coins left for [left] shares, one share is
     * 1..max(1, 2*remaining/left), capped so every later share
     * still gets at least 1 coin. Pure arithmetic — the randomness
     * lives server-side.
     */
    fun luckyMax(remaining: Long, left: Int): Long {
        if (left < 1 || remaining < 1) return 1L
        val mean2 = (2 * remaining) / left
        val capped = minOf(mean2, remaining - (left - 1))
        return maxOf(1L, capped)
    }

    /** Gift skins (§86.3): six looks, no external assets. */
    enum class GiftSkin(val key: String) {
        FLOWER("flower"),
        CAKE("cake"),
        STAR("star"),
        TROPHY("trophy"),
        HEART("heart"),
        ROCKET("rocket");

        companion object {
            fun ofKey(raw: String?): GiftSkin =
                entries.firstOrNull { it.key == raw?.trim()?.lowercase() }
                    ?: FLOWER
        }
    }

    // ---- Monthly statement (§95) ----

    /** One month's totals over the loaded ledger rows (delta sign is the truth: > 0 in, < 0 out). */
    data class MonthSummary(
        val monthKey: String,
        val income: Long,
        val expense: Long
    ) {
        /** Income minus expense, over the loaded rows only. */
        val balance: Long get() = income - expense
    }

    /**
     * Groups [rows] by month (newest month first, rows inside a
     * group keep the server's newest-first order). Rows whose date
     * cannot be read land in the "" group, which sorts last. Empty
     * in, empty out. Only the rows given are counted — a later
     * "load more" re-runs this over the longer list.
     */
    fun monthlySummaries(rows: List<TcpayLedgerRow>): List<MonthSummary> {
        val grouped = linkedMapOf<String, MonthSummary>()
        for (row in rows) {
            val key = monthKeyOf(row.createdAt)
            val current = grouped[key] ?: MonthSummary(key, 0L, 0L)
            grouped[key] = when {
                row.delta > 0 -> current.copy(income = current.income + row.delta)
                row.delta < 0 -> current.copy(expense = current.expense + (-row.delta))
                else -> current
            }
        }
        return grouped.values.sortedWith(
            compareByDescending<MonthSummary> { it.monthKey.isNotEmpty() }
                .thenByDescending { it.monthKey }
        )
    }

    /**
     * Display label for a "yyyy-MM" month key: "2026年12月" in
     * Chinese locales, "Dec 2026" elsewhere. "" for a bad key.
     */
    fun monthLabel(
        key: String,
        locale: java.util.Locale = java.util.Locale.getDefault()
    ): String {
        if (key.isBlank()) return ""
        return runCatching {
            val yearMonth = java.time.YearMonth.parse(key)
            if (locale.language == "zh") {
                "%d年%d月".format(yearMonth.year, yearMonth.monthValue)
            } else {
                yearMonth.format(
                    java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", locale)
                )
            }
        }.getOrDefault("")
    }

    /** Export date for one ledger row: "2026-12-03 14:20" in the system zone; "" when unreadable. */
    fun formatExportDate(isoCreatedAt: String?): String {
        val ms = parseIsoMs(isoCreatedAt)
        if (ms == 0L) return ""
        return runCatching {
            val dateTime = java.time.Instant.ofEpochMilli(ms)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
            "%04d-%02d-%02d %02d:%02d".format(
                dateTime.year, dateTime.monthValue, dateTime.dayOfMonth,
                dateTime.hour, dateTime.minute
            )
        }.getOrDefault("")
    }

    /**
     * One export line: date · kind · counterparty · signed amount ·
     * note. Any blank segment is dropped (no empty slot left
     * behind); the amount always carries its sign. [unit] is the
     * localised coin word ("金币" / "coins" — a space goes before a
     * Latin word, none before a CJK one); [noteLabel] carries its
     * own colon ("备注：" / "Note: ").
     */
    fun exportLedgerLine(
        date: String,
        kind: String,
        counterparty: String?,
        delta: Long,
        note: String?,
        unit: String,
        noteLabel: String
    ): String {
        val parts = mutableListOf<String>()
        if (date.isNotBlank()) parts += date
        if (kind.isNotBlank()) parts += kind
        if (!counterparty.isNullOrBlank()) parts += counterparty
        val signed = (if (delta >= 0) "+" else "") + delta.toString()
        val spaced = unit.firstOrNull()?.let { it in 'A'..'Z' || it in 'a'..'z' } == true
        parts += if (spaced) "$signed $unit" else "$signed$unit"
        if (!note.isNullOrBlank()) parts += "$noteLabel$note"
        return parts.joinToString(" · ")
    }

    /** The whole export text: header, one blank line, then one line per loaded row. */
    fun buildLedgerExport(header: String, lines: List<String>): String {
        val all = mutableListOf<String>()
        if (header.isNotBlank()) all += header
        all += ""
        all += lines
        return all.joinToString("\n")
    }
}
