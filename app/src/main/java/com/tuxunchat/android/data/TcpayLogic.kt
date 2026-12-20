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

    /**
     * §169.4: a pay failure that leaves the outcome uncertain
     * (the request may have landed and only the reply was lost)
     * must poll the order status before the page reports failure.
     * Deterministic verdicts (wrong PIN, short balance, expired)
     * never poll — the server already answered.
     */
    fun shouldPollOrderStatus(failureName: String): Boolean =
        failureName == "NETWORK" || failureName == "UNKNOWN"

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
        "welcome", "admin_grant", "checkin", "checkin_bonus",
        "transfer_in", "packet_in", "packet_refund", "transfer_refund",
        "gift_in", "appreciation_in", "collect_in" -> true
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
     * [code] is the PostgREST error code — [PostgrestRestException.code],
     * NOT RestException.error: for a PostgREST error that field holds
     * the human message (e.g. "Could not find the table ..."), and
     * the code lives in the description's "Code: ..." line (§117.7
     * correction, read from the supabase-kt 3.9.0 sources). [text]
     * the error description or message, either may be null.
     *
     * §128.11: the rule is deliberately narrow now. "function ...
     * does not exist" (42883) NEVER counts: a missing function
     * INSIDE a live RPC — pgcrypto's crypt() called from
     * tcpay_set_pay_password while pgcrypto lives in the
     * extensions schema — used to match the old "(tcpay && does
     * not exist)" branch, because the error message names the
     * missing function while the request URL names the tcpay RPC.
     * The pages then showed "the server still needs one step"
     * for a failure the server had nothing to do with, and the
     * real error stayed hidden. Only a missing TABLE / COLUMN is
     * a missing schema here; a genuinely missing RPC is
     * recognised by its PGRST202 wording further down in
     * [classifyTcpayFailureFacts], never by a bare function name.
     */
    fun isSchemaMissing(code: String?, text: String?): Boolean {
        val errorCode = code.orEmpty().uppercase()
        if (errorCode == "PGRST205" || errorCode == "42P01" ||
            errorCode == "42P02" || errorCode == "42703"
        ) return true
        val lower = text.orEmpty().lowercase()
        // A "function ... does not exist" (42883) is never a
        // missing schema, whatever else the text carries — the
        // PGRST202 shape says "could not find the function",
        // never "does not exist", so this cannot swallow it.
        if (lower.contains("function") && lower.contains("does not exist")) return false
        return lower.contains("schema cache") ||
            lower.contains("could not find the table") ||
            (lower.contains("relation") && lower.contains("does not exist"))
    }

    /**
     * The UI-safe facts of a TCPay failure, extracted from the thrown
     * exception (§117.7). The decision ([classifyTcpayFailureFacts])
     * and the copyable line ([shortErrorDetailFacts]) are pure
     * functions of these facts, so unit tests can pin every failure
     * shape with plain values: a real RestException needs a live
     * HttpResponse to construct (supabase-kt 3.9.0 sources:
     * `RestException(error, description, response)`), which unit
     * tests cannot build. [restError] is non-null exactly when the
     * failure is a RestException (the library's `error` is a
     * non-null String); for a PostgREST error it holds the human
     * message, while the machine code lives in [postgrestCode].
     */
    data class TcpayFailureFacts(
        val typeName: String,
        val postgrestCode: String?,
        val restError: String?,
        val restDescription: String?,
        val messageFirstLine: String?,
        val rawText: String,
        val isSerialization: Boolean,
        val isNetwork: Boolean,
    )

    /** Extracts [TcpayFailureFacts] from a thrown failure. */
    fun extractTcpayFailureFacts(e: Exception): TcpayFailureFacts {
        val postgrest =
            e as? io.github.jan.supabase.postgrest.exception.PostgrestRestException
        val rest = e as? io.github.jan.supabase.exceptions.RestException
        val raw = ((rest?.description ?: "") + " " + (e.message ?: "")).lowercase()
        return TcpayFailureFacts(
            typeName = e::class.simpleName ?: "Exception",
            postgrestCode = postgrest?.code,
            restError = rest?.error,
            restDescription = rest?.description,
            messageFirstLine = e.message
                ?.lineSequence()?.firstOrNull()?.trim()
                ?.takeIf { it.isNotEmpty() },
            rawText = raw,
            isSerialization = e is kotlinx.serialization.SerializationException,
            isNetwork = NetErrorLogic.isNetworkError(e),
        )
    }

    /**
     * §123.1: whether a failed `_pin` / `_pw` send may fall back
     * to the legacy v19 send RPC. Only true when the wrapper is
     * missing (RPC_MISSING) and no PIN or packet password was in
     * play — a PIN cannot exist on a server that never ran
     * schema-v27, so the fallback cannot bypass one; a set packet
     * password must never silently degrade to a plain packet.
     * Any other failure (wrong PIN, network, unknown) stays put.
     */
    fun fallbackToLegacySend(
        failure: TcpayRepository.Failure,
        payPassword: String,
        packetPassword: String?
    ): Boolean =
        failure == TcpayRepository.Failure.RPC_MISSING &&
            payPassword.isBlank() &&
            packetPassword.isNullOrBlank()

    /**
     * Why a TCPay call failed, in user-presentable classes (§75.13:
     * typed, never a bare false). Moved here from
     * [TcpayRepository] in §117 so unit tests can pin every shape
     * through [TcpayFailureFacts]. The branch order is the
     * v2.3.53 order, plus the §117.7 additions (decode-shape
     * array mismatch, expired session) and the §117.7 correction:
     * the PostgREST code is read from [TcpayFailureFacts.postgrestCode],
     * and the matched text is the description AND the message.
     * v2.3.53 matched the description only and read the code from
     * RestException.error — but for a PostgREST error that field is
     * the human message, so a real PGRST205 fell through every
     * branch to UNKNOWN (the "Code: PGRST205" line never matched
     * the "pgrst202" check, and "could not find the table" sat in
     * the message, which no branch read). That is the leak behind
     * the 2026-12-03 18:20 wallet screenshot, not the decode shape:
     * the API layer throws PostgrestRestException on any non-2xx
     * before decode, so the error object never reaches
     * decodeSingleOrNull (supabase-kt 3.9.0 sources:
     * SupabaseApi.kt throws on `!status.isSuccess()`,
     * PostgrestResult.decodeSingleOrNull decodes as a list).
     */
    fun classifyTcpayFailureFacts(f: TcpayFailureFacts): TcpayRepository.Failure {
        // The PostgREST code when there is one, else the rest
        // error string (a generic RestException's error word).
        val code = f.postgrestCode ?: f.restError
        val raw = f.rawText
        return when {
            f.isNetwork -> TcpayRepository.Failure.NETWORK
            // §88 F-T1: a missing table is a missing schema — the
            // wallet/transfer/packet pages answer "the server still
            // needs one step" instead of a generic failure.
            isSchemaMissing(code, raw) ->
                TcpayRepository.Failure.RPC_MISSING
            // §117.7: the login is dead — PostgREST 401 for an
            // expired JWT (PGRST301), or the same words in plain
            // text. A dead login is a fact about the session, not
            // a mystery failure; the page says so in words.
            code?.uppercase() == "PGRST301" ||
                raw.contains("jwt expired") ||
                raw.contains("invalid jwt") ||
                raw.contains("token expired") ||
                raw.contains("session expired") -> TcpayRepository.Failure.SESSION_EXPIRED
            raw.contains("tcpay: not a friend") -> TcpayRepository.Failure.NOT_FRIEND
            raw.contains("tcpay: not a group member") -> TcpayRepository.Failure.NOT_MEMBER
            // §90.4: the admin RPCs' own guard message — the server
            // refused because the caller is not the admin.
            raw.contains("tcpay: not admin") -> TcpayRepository.Failure.NOT_ADMIN
            raw.contains("tcpay: insufficient balance") -> TcpayRepository.Failure.INSUFFICIENT
            raw.contains("tcpay: daily limit exceeded") ||
                raw.contains("tcpay: amount out of range") -> TcpayRepository.Failure.LIMIT
            // §121.1/§121.10/§121.9/§121.17: the v27–v29 verdicts.
            raw.contains("tcpay: wrong pin") -> TcpayRepository.Failure.WRONG_PIN
            raw.contains("tcpay: pin locked") -> TcpayRepository.Failure.PIN_LOCKED
            raw.contains("tcpay: wrong packet password") ->
                TcpayRepository.Failure.WRONG_PACKET_PASSWORD
            raw.contains("tcpay: fresh login required") -> TcpayRepository.Failure.FRESH_LOGIN
            raw.contains("tcpay: already owned") ||
                raw.contains("tcpay: already paid") -> TcpayRepository.Failure.ALREADY_DONE
            // §167.1: the order verdicts. They sit with the v27–v29
            // verdicts, before the 404 branch — a server verdict is
            // never a missing schema. Note "tcpay: order paid" does
            // NOT collide with "tcpay: already paid" above: the
            // order functions never emit "already", and the test
            // pins both directions.
            raw.contains("tcpay: order not found") -> TcpayRepository.Failure.ORDER_NOT_FOUND
            raw.contains("tcpay: order expired") -> TcpayRepository.Failure.ORDER_EXPIRED
            raw.contains("tcpay: order paid") -> TcpayRepository.Failure.ORDER_PAID
            // A missing function is a missing schema: 404 / PGRST202,
            // or PostgREST saying it could not find the function.
            // §128.11: the old shape also matched bare tcpay_*
            // function-name substrings — but every error carries
            // the request URL, so a 42883 inside
            // tcpay_set_pay_password (a missing crypt(), not a
            // missing RPC) matched too and hid the real failure
            // behind the "server still needs one step" card. A
            // name alone never counts anymore; only the
            // not-found wording does.
            raw.contains("404") || raw.contains("pgrst202") ||
                raw.contains("could not find the function") ->
                TcpayRepository.Failure.RPC_MISSING
            // §117.7, defence in depth: a row query that gets a
            // non-row body is a missing-schema answer in disguise.
            // `decodeSingleOrNull` decodes the body AS A LIST, so a
            // 2xx object body throws "Expected start of the array
            // '[', but had '{' instead" (or the object twin) before
            // any field is read. That message names no table and no
            // code, so this branch matches the shape, not the name.
            // (An error body never reaches decode — the API layer
            // throws PostgrestRestException first — so this branch
            // guards the success-with-wrong-shape case, not PGRST205.)
            f.isSerialization &&
                (raw.contains("expected start of the array") ||
                    raw.contains("expected start of the object")) ->
                TcpayRepository.Failure.RPC_MISSING
            // §107.7: a decode failure that names a tcpay row
            // type is a missing-schema answer in disguise. Kept:
            // a MissingFieldException from another decode point
            // names the type in its message ("... serial name
            // '...TcpayWalletRow' ..."), so it lands here too.
            // Narrowed on purpose: only decode failures that name
            // tcpay types take this branch.
            f.isSerialization &&
                raw.contains("tcpay") -> TcpayRepository.Failure.RPC_MISSING
            else -> TcpayRepository.Failure.UNKNOWN
        }
    }

    /** [classifyTcpayFailureFacts] for a thrown failure. */
    fun classifyTcpayFailure(e: Exception): TcpayRepository.Failure =
        classifyTcpayFailureFacts(extractTcpayFailureFacts(e))

    /**
     * One copyable line of diagnosis for a TCPay failure (§117.7):
     * the exception's type name plus a short, identifier-free
     * message, for the failure card's "Copy error details" button.
     * NEVER the raw `message`: supabase-kt embeds the request URL
     * (path + query string, filter values like `user_id=eq.…`) and
     * masked request headers in it, and Ktor's response exceptions
     * do the same — so only the server's own `code`/`description`
     * fields (table/column/policy names, no accounts, no keys, no
     * tokens) and a decode error's first line are ever copied.
     * Other exception types contribute only their type name.
     */
    fun shortErrorDetailFacts(f: TcpayFailureFacts): String {
        val restError = f.restError
        if (restError != null) {
            val code = restError.takeIf { it.isNotBlank() }?.take(DETAIL_MAX)
            val desc = f.restDescription
                ?.lineSequence()?.firstOrNull()?.trim()
                ?.takeIf { it.isNotEmpty() }?.take(DETAIL_MAX)
            return buildString {
                append(f.typeName)
                if (code != null) append(": ").append(code)
                if (desc != null) append(": ").append(desc)
            }
        }
        if (f.isSerialization) {
            val firstLine = f.messageFirstLine?.take(DETAIL_MAX)
            return if (firstLine != null) "${f.typeName}: $firstLine" else f.typeName
        }
        return f.typeName
    }

    /** [shortErrorDetailFacts] for a thrown failure. */
    fun shortErrorDetail(e: Exception): String =
        shortErrorDetailFacts(extractTcpayFailureFacts(e))

    /**
     * Whether a wallet row that was already read still owes its
     * owner the welcome coins (§117.8): the row exists, but it
     * was created by a transfer claim before the wallet was ever
     * opened, so `welcomed` is still false and `openWallet()` was
     * never called. A null row (never opened) is NOT this case —
     * that road stays NeedOpen.
     */
    fun needsWelcomeOpen(wallet: TcpayRepository.WalletState?): Boolean =
        wallet != null && !wallet.welcomed

    /** Cap for one copied error-detail line (§117.7). */
    const val DETAIL_MAX: Int = 120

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

    // ---------- §121 钱包大版（v2.3.58）纯逻辑 ----------

    /** A 6-digit payment PIN: exactly six ASCII digits, nothing else. */
    fun isValidPayPin(pin: String): Boolean =
        pin.length == 6 && pin.all { it in '0'..'9' }

    /**
     * The streak-bonus rule (§121.14, server v29 literal mirror):
     * day 30, 60, … → +100; day 7, 14, … → +20; otherwise 0.
     * Day 30 takes only the +100 (no stacking).
     */
    fun streakBonusFor(streakDays: Int): Long =
        when {
            streakDays < 1 -> 0L
            streakDays % 30 == 0 -> 100L
            streakDays % 7 == 0 -> 20L
            else -> 0L
        }

    /**
     * Countdown text for a pending item (§121.16): whole hours while
     * >1h out, then whole minutes while >1min out, then seconds;
     * "已过期" at or past the deadline. [expiredText]/[hour]/[minute]/
     * [second] are the localised words ("已过期" / "小时" / "分钟" / "秒").
     */
    fun countdownText(
        expiresAtMs: Long,
        nowMs: Long,
        expiredText: String,
        hour: String,
        minute: String,
        second: String
    ): String {
        val remain = expiresAtMs - nowMs
        if (remain <= 0) return expiredText
        val totalSeconds = remain / 1000
        return when {
            totalSeconds >= 3600 -> "${totalSeconds / 3600}$hour"
            totalSeconds >= 60 -> "${totalSeconds / 60}$minute"
            else -> "${totalSeconds}$second"
        }
    }

    /** "快过期了" when under two hours remain (§121.16). */
    fun isExpiringSoon(expiresAtMs: Long, nowMs: Long): Boolean =
        expiresAtMs - nowMs in 1..(2L * 60 * 60 * 1000)

    /**
     * Which peer a pending row jumps to (§151 F1): the server's
     * `tcpay_pending_incoming` never returns `peer_id` — incoming
     * rows carry `sender_id`, outgoing transfers carry `other_id`
     * (the receiver). An outgoing packet's `other_id` is
     * coalesce(peer_id, group_id): a DM peer and a group are
     * indistinguishable there, so the row stays untappable (null)
     * until the server returns the scope — guessing would open a
     * 1:1 chat with a group id. A `peer_id` in the payload, if the
     * server ever adds one, still wins.
     */
    fun pendingPeerId(
        incoming: Boolean,
        kind: String,
        peerId: String?,
        senderId: String?,
        otherId: String?
    ): String? = when {
        incoming -> peerId ?: senderId
        kind == "transfer" -> peerId ?: otherId
        else -> null
    }

    /**
     * The ledger filter (§121.4): ALL passes every row; INCOME keeps
     * inbound kinds; OUTCOME keeps outbound kinds; the rest match one
     * family each — transfer (transfer_in/out), packet (packet_in/out),
     * gift (gift_in/out), checkin (checkin/checkin_bonus),
     * appreciation (appreciation_in/out), refund (transfer_refund /
     * packet_refund). Refunds are negative-delta but shown under
     * 退款, not 支出.
     */
    enum class LedgerFilter {
        ALL, INCOME, OUTCOME, TRANSFER, PACKET, GIFT,
        CHECKIN, APPRECIATION, REFUND
    }

    fun filterLedgerRows(
        rows: List<TcpayLedgerRow>,
        filter: LedgerFilter
    ): List<TcpayLedgerRow> {
        if (filter == LedgerFilter.ALL) return rows
        return rows.filter { row ->
            when (filter) {
                LedgerFilter.ALL -> true
                LedgerFilter.INCOME ->
                    isInboundKind(row.kind) && !isRefundKind(row.kind)
                LedgerFilter.OUTCOME ->
                    !isInboundKind(row.kind) && !isRefundKind(row.kind)
                LedgerFilter.TRANSFER ->
                    row.kind == "transfer_in" || row.kind == "transfer_out"
                LedgerFilter.PACKET ->
                    row.kind == "packet_in" || row.kind == "packet_out"
                LedgerFilter.GIFT ->
                    row.kind == "gift_in" || row.kind == "gift_out"
                LedgerFilter.CHECKIN ->
                    row.kind == "checkin" || row.kind == "checkin_bonus"
                LedgerFilter.APPRECIATION ->
                    row.kind == "appreciation_in" ||
                        row.kind == "appreciation_out"
                LedgerFilter.REFUND -> isRefundKind(row.kind)
            }
        }
    }

    /** Refund kinds: returned money, neither income nor expense. */
    fun isRefundKind(kind: String): Boolean =
        kind == "transfer_refund" || kind == "packet_refund"

    /**
     * Monthly chart geometry (§121.5): the last [monthCount] months
     * (oldest first), each with the inbound and outbound sums of the
     * loaded rows. A [maxValue] of 0 means the chart has no bar at
     * all (empty state). No money is computed here beyond summing
     * rows already loaded from the server.
     */
    data class MonthChartBar(
        val monthKey: String,
        val income: Long,
        val expense: Long
    )

    fun monthChartBars(
        rows: List<TcpayLedgerRow>,
        monthCount: Int = 6,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<List<MonthChartBar>, Long> {
        val zone = java.time.ZoneId.systemDefault()
        val now = java.time.Instant.ofEpochMilli(nowMs).atZone(zone)
        val keys = (monthCount - 1 downTo 0).map { back ->
            val ym = java.time.YearMonth.from(now).minusMonths(back.toLong())
            "%04d-%02d".format(ym.year, ym.monthValue)
        }
        val incomeByKey = mutableMapOf<String, Long>()
        val expenseByKey = mutableMapOf<String, Long>()
        for (row in rows) {
            val key = monthKeyOf(row.createdAt) ?: continue
            if (key !in keys) continue
            if (isInboundKind(row.kind)) {
                incomeByKey[key] = (incomeByKey[key] ?: 0L) + row.delta
            } else if (!isRefundKind(row.kind)) {
                expenseByKey[key] = (expenseByKey[key] ?: 0L) + (-row.delta)
            }
        }
        val bars = keys.map { key ->
            MonthChartBar(
                monthKey = key,
                income = incomeByKey[key] ?: 0L,
                expense = expenseByKey[key] ?: 0L
            )
        }
        val maxValue = bars.maxOfOrNull { maxOf(it.income, it.expense) } ?: 0L
        return bars to maxValue
    }

    /** Group-collection rules (§121.9): title ≤40 chars, each share 1–1000. */
    fun isValidCollectionTitle(title: String): Boolean =
        title.isNotBlank() && title.length <= 40

    fun isValidCollectionAmount(amount: Long): Boolean =
        amount in 1..1000

    /**
     * Appreciation settings (§121.18): copy ≤60 chars, exactly six
     * tiers when set, each 1–10000. An empty list means "unset"
     * (the pay page falls back to a free-amount input).
     */
    fun isValidAppreciationSettings(copy: String, amounts: List<Long>): Boolean {
        if (copy.length > 60) return false
        if (amounts.isEmpty()) return true
        if (amounts.size != 6) return false
        return amounts.all { it in 1..10000 }
    }

    /**
     * §132.1 F3: the single-appreciation cap the server enforces
     * (v29 tcpay_appreciate refuses over 1000) is LOWER than the
     * highest tier the settings page allows (10000) — a tier of
     * 2000/5000/10000 is tappable on the pay page but can never
     * be paid. The pay button stays disabled in that case; the
     * page shows the limit line instead of leaving the button
     * dead with no explanation.
     */
    fun appreciationExceedsSingleCap(amount: Long?): Boolean =
        amount != null && amount > MAX_TRANSFER

    /** Cosmetic frame prices (§121.17, server v29 literal mirror). */
    fun cosmeticPrice(key: String): Long? = when (key) {
        "gold" -> 50L
        "purple" -> 100L
        "rainbow" -> 200L
        "star" -> 500L
        else -> null
    }

    /** The four cosmetic frames, in shop order. */
    val cosmeticKeys: List<String> = listOf("gold", "purple", "rainbow", "star")
}
