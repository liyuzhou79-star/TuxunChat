package com.tuxunchat.android.data

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * TCPay repository (design card §85.5/§85.6): the wallet, the
 * ledger and the transfer calls, all through the schema-v19
 * security-definer RPCs. The app never writes a tcpay table
 * directly (the schema grants no direct writes) and never treats
 * a local number as the balance — every balance shown comes from
 * a server read.
 *
 * Fail-soft (§85.1): when schema-v19 has not run yet, the RPCs
 * answer 404/PGRST202 and the wallet page says "the server still
 * needs one step" instead of pretending the wallet opened.
 */
class TcpayRepository {

    /** One transfer's server-known state, as the cards render it. */
    data class TransferState(
        val status: TcpayLogic.TransferStatus,
        val amount: Long,
        val claimedAtMs: Long = 0L,
        val expiresAtMs: Long = 0L
    )

    /** The wallet as the server reports it. */
    data class WalletState(
        val balance: Long,
        val welcomed: Boolean,
        /** Welcome coins granted by this very call (0 on a repeat open). */
        val granted: Long = 0L
    )

    /** A transfer just created by [sendTransfer]. */
    data class TransferCreated(val transferId: String, val expiresAtMs: Long)

    /** The result of [claimTransfer]. */
    data class ClaimResult(val status: TcpayLogic.TransferStatus, val amount: Long)

    /** One packet's server-known state, as the cards render it (§86.5). */
    data class PacketState(
        val packetId: String,
        val senderId: String,
        val scope: String,
        val kind: TcpayLogic.PacketKind,
        val skin: String?,
        val totalAmount: Long,
        val totalCount: Int,
        val claimedAmount: Long,
        val claimedCount: Int,
        val blessing: String?,
        val status: TcpayLogic.PacketStatus,
        val expiresAtMs: Long,
        /** My share, once I have claimed (0 otherwise). */
        val myClaimAmount: Long = 0L,
        val claims: List<PacketClaim> = emptyList()
    )

    /** One claim on a packet, in claim-time order (§86.5). */
    data class PacketClaim(
        val claimerId: String,
        val amount: Long,
        val createdAtMs: Long
    )

    /** A packet just created by [sendPacket]. */
    data class PacketCreated(val packetId: String, val expiresAtMs: Long)

    /** The result of [claimPacket]: the server status word and my share. */
    data class PacketClaimResult(
        val status: String,
        val amount: Long
    )

    // ---- Daily check-in + admin coin management (§90.4) ----

    /** Today's check-in state, as the server reports it (§90.1). */
    data class CheckinStatus(
        val checkedIn: Boolean,
        /** Coins granted today, when already checked in (null otherwise). */
        val amount: Long? = null,
        /** The server date the gate runs on (YYYY-MM-DD). */
        val serverDate: String = "",
        /** §121.14 (v29): consecutive days, counted by the server. */
        val streakDays: Int = 0,
        /** §121.14 (v29): today's streak bonus (0 when no milestone). */
        val bonus: Long = 0L
    )

    /** The result of [claimCheckin]: [already] is true on a replay. */
    data class CheckinResult(
        val already: Boolean,
        val amount: Long,
        val balance: Long,
        /** §121.14 (v29): consecutive days after this claim. */
        val streakDays: Int = 0,
        /** §121.14 (v29): the streak bonus granted with this claim. */
        val bonus: Long = 0L
    )

    /** The admin coin overview: site-wide totals (§90.1). */
    data class TcpayAdminOverview(
        val totalBalance: Long = 0L,
        val totalWelcome: Long = 0L,
        val totalAdminGranted: Long = 0L,
        /** Missing (0) on a server that still runs the v19 overview. */
        val totalCheckin: Long = 0L,
        val escrowPending: Long = 0L,
        /** §121.17 (v29): cosmetic spending site-wide. */
        val totalCosmetic: Long = 0L
    )

    /** The result of [adminGrant]: the target's new balance. */
    data class GrantResult(val balance: Long)

    /** Why a TCPay call failed, in user-presentable classes (§75.13: typed, never a bare false). */
    enum class Failure {
        NETWORK, NOT_FRIEND, NOT_MEMBER, INSUFFICIENT, LIMIT, RPC_MISSING, UNKNOWN,
        // §89.1: the wallet row does not exist yet — the page
        // guides the user to open it instead of failing blindly.
        NOT_OPENED,
        // §90.4: the caller is not the admin — the admin RPCs
        // refuse inside the function, so this is a server verdict,
        // never a client-side role guess.
        NOT_ADMIN,
        // §117.7: the login is dead — no user id to read with, or
        // the server answered 401 with an expired JWT. The wallet
        // page says so in words instead of the generic failure;
        // the login flow itself is v2.3.55's work, not this enum's.
        SESSION_EXPIRED,
        // §121.1: the payment PIN was wrong.
        WRONG_PIN,
        // §121.1: the PIN is locked after 5 wrong tries (15 min).
        PIN_LOCKED,
        // §121.10: the packet password was wrong.
        WRONG_PACKET_PASSWORD,
        // §121.1: forgot-PIN reset needs a login within 10 minutes.
        FRESH_LOGIN,
        // §121.9/§121.17: already done — already paid into this
        // collection, already own this frame. Not an error to retry.
        ALREADY_DONE,
        // §167.1: the order code names no order at all.
        ORDER_NOT_FOUND,
        // §167.1: the order expired (15 minutes, server-settled).
        ORDER_EXPIRED,
        // §167.1: the order is already paid. Not an error to retry —
        // a retry that lands on a paid order gets the paid result.
        ORDER_PAID
    }

    /** Result of a TCPay call: the value, or the failure class. */
    sealed interface Outcome<out T> {
        data class Ok<T>(val value: T) : Outcome<T>
        // §117.7: [detail] is the copyable one-line diagnosis for
        // the failure card ("Copy error details") — the exception's
        // type name plus a short, identifier-free message, built by
        // [TcpayLogic.shortErrorDetail]. Null when there is no
        // exception to report (NotConfigured, missing session).
        data class Failed(val failure: Failure, val detail: String? = null) : Outcome<Nothing>
        data object NotConfigured : Outcome<Nothing>
    }

    private val _statusCache =
        MutableStateFlow<Map<String, TransferState>>(emptyMap())
    /** Card statuses by transfer id; the chat screen refreshes the pending ones. */
    val statusCache: StateFlow<Map<String, TransferState>> = _statusCache.asStateFlow()

    private val _packetCache =
        MutableStateFlow<Map<String, PacketState>>(emptyMap())
    /** Packet states by packet id; the chat screens refresh the active ones. */
    val packetCache: StateFlow<Map<String, PacketState>> = _packetCache.asStateFlow()

    /** Account switch (§32.4): the outgoing account's card states go with it. */
    fun resetSessionState() {
        _statusCache.value = emptyMap()
        _packetCache.value = emptyMap()
    }

    private fun myId(): String? = Backend.client?.auth?.currentUserOrNull()?.id

    // §117.1: the mapping lives in TcpayLogic as a pure function
    // so unit tests can pin every shape; this stays a one-line
    // delegate so the call sites do not change.
    private fun classify(e: Exception): Failure {
        // §173.3: every money-path failure passes through here;
        // keep one diagnostic trace instead of dropping the
        // original exception behind the Failure enum.
        com.tuxunchat.android.util.AppLog.record("tcpay", e)
        return TcpayLogic.classifyTcpayFailure(e)
    }

    private fun parseObject(result: io.github.jan.supabase.postgrest.result.PostgrestResult): JsonObject? =
        result.decodeAsOrNull<JsonObject>()
            ?: runCatching {
                kotlinx.serialization.json.Json.parseToJsonElement(result.data)
                    as? JsonObject
            }.getOrNull()

    private fun JsonObject.long(key: String): Long? =
        this[key]?.jsonPrimitive?.longOrNull

    private fun JsonObject.text(key: String): String? =
        this[key]?.jsonPrimitive?.content?.takeIf { it != "null" }

    /**
     * Opens the wallet (first open grants the welcome coins — once
     * per account, server-enforced). Returns the balance as the
     * server reports it right now.
     */
    suspend fun openWallet(): Outcome<WalletState> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(client.postgrest.rpc("tcpay_open_wallet"))
                ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                WalletState(
                    balance = obj.long("balance") ?: 0L,
                    welcomed = obj["welcomed"]?.jsonPrimitive?.content == "true",
                    granted = obj.long("granted") ?: 0L
                )
            )
        } catch (e: Exception) {
            // §117.7: carry the copyable diagnosis for the wallet
            // failure card; the ledger call below does the same.
            Outcome.Failed(classify(e), TcpayLogic.shortErrorDetail(e))
        }
    }

    /** Reads my wallet row (null when the wallet was never opened). */
    suspend fun loadWallet(): Outcome<WalletState?> {
        val client = Backend.client ?: return Outcome.NotConfigured
        // §117.7: no user id means the login is dead — say so,
        // never the generic failure (there is no exception here
        // for classify() to read).
        val me = myId() ?: return Outcome.Failed(Failure.SESSION_EXPIRED)
        return try {
            val row = client.from("tcpay_wallets").select {
                filter { eq("user_id", me) }
            }.decodeSingleOrNull<TcpayWalletRow>()
            Outcome.Ok(
                row?.let { WalletState(balance = it.balance, welcomed = it.welcomed) }
            )
        } catch (e: Exception) {
            // §117.7: carry the copyable diagnosis for the wallet
            // failure card.
            Outcome.Failed(classify(e), TcpayLogic.shortErrorDetail(e))
        }
    }

    /**
     * Reads my wallet row, opening the wallet once when the row
     * exists but the welcome coins were never granted (§117.8):
     * a transfer claim creates the row first (welcomed=false),
     * so a plain read would show the balance without ever
     * triggering the welcome grant. The server grants by the
     * `welcomed` flag, idempotently, exactly once. A null row
     * (never opened) is returned as-is — NeedOpen stays the
     * caller's job. When the open call itself fails, the row
     * already read is returned instead, so a hiccup never hides
     * the balance the user already has; the next open retries.
     */
    suspend fun loadWalletEnsuringWelcome(): Outcome<WalletState?> {
        return when (val wallet = loadWallet()) {
            is Outcome.Ok -> {
                val row = wallet.value
                if (TcpayLogic.needsWelcomeOpen(row)) {
                    when (val opened = openWallet()) {
                        is Outcome.Ok -> Outcome.Ok(opened.value)
                        is Outcome.Failed -> Outcome.Ok(row)
                        Outcome.NotConfigured -> Outcome.Ok(row)
                    }
                } else {
                    wallet
                }
            }
            else -> wallet
        }
    }

    /** Newest-first ledger rows for my wallet. */
    suspend fun loadLedger(limit: Int = 100): Outcome<List<TcpayLedgerRow>> {
        val client = Backend.client ?: return Outcome.NotConfigured
        // §117.7: same dead-login answer as loadWallet — the
        // ledger rides on the same wallet page.
        val me = myId() ?: return Outcome.Failed(Failure.SESSION_EXPIRED)
        return try {
            val rows = client.from("tcpay_ledger").select {
                filter { eq("user_id", me) }
                order("created_at", Order.DESCENDING)
                limit(limit.toLong())
            }.decodeList<TcpayLedgerRow>()
            Outcome.Ok(rows)
        } catch (e: Exception) {
            // §117.7: carry the copyable diagnosis — a ledger
            // failure lands on the same wallet failure card.
            Outcome.Failed(classify(e), TcpayLogic.shortErrorDetail(e))
        }
    }

    /**
     * Sends a transfer (claim-to-receive, §85.2): the RPC deducts
     * the coins and mints the pending row; the caller then sends
     * the chat card carrying the returned id. The client token is
     * minted here so a retry of the same send replays instead of
     * double-charging (§2.4: the token is the idempotency key).
     */
    /**
     * Sends a transfer (§121.1/§121.17, §123.1): from v2.3.58 the
     * send goes through the PIN wrapper `tcpay_transfer_pin` — the
     * server checks the payment PIN before it moves any coin. An
     * empty [payPassword] means "no PIN set" and passes the
     * server's no-PIN path; the confirm page always asks the user
     * to set a PIN first, so a passwordless send never happens
     * from the UI. §123.1: the wrapper only exists after
     * schema-v27 runs — before that the call 404s, so a missing
     * wrapper with a blank PIN falls back to the legacy v19
     * `tcpay_transfer` with the same client token (a PIN cannot
     * exist on such a server, so nothing is bypassed; a non-blank
     * PIN never falls back). The client token is minted here so a
     * retry of the same send replays instead of double-charging.
     */
    suspend fun sendTransfer(
        toUserId: String,
        amount: Long,
        note: String?,
        payPassword: String = ""
    ): Outcome<TransferCreated> {
        val token = java.util.UUID.randomUUID().toString()
        val pinResult = sendTransferRpc(
            "tcpay_transfer_pin",
            TcpayRpc.transferPin(toUserId, amount, note, token, payPassword),
            amount
        )
        if (pinResult is Outcome.Ok) return pinResult
        val failure = (pinResult as? Outcome.Failed)?.failure
            ?: return pinResult
        if (!TcpayLogic.fallbackToLegacySend(failure, payPassword, null)) {
            return pinResult
        }
        return sendTransferRpc(
            "tcpay_transfer",
            TcpayRpc.transfer(toUserId, amount, note, token),
            amount
        )
    }

    /** One transfer-send RPC attempt (§123.1): parses the created row and warms the card cache. */
    private suspend fun sendTransferRpc(
        name: String,
        params: kotlinx.serialization.json.JsonObject,
        amount: Long
    ): Outcome<TransferCreated> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(name, params)
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            val id = obj.text("transfer_id")
                ?: return Outcome.Failed(Failure.UNKNOWN)
            val expiresAt = TcpayLogic.parseIsoMs(obj.text("expires_at"))
            _statusCache.value = _statusCache.value + (
                id to TransferState(
                    status = TcpayLogic.TransferStatus.PENDING,
                    amount = amount,
                    expiresAtMs = expiresAt
                )
            )
            Outcome.Ok(TransferCreated(id, expiresAt))
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Claims a pending transfer as its receiver. Updates the card cache on success. */
    suspend fun claimTransfer(transferId: String): Outcome<ClaimResult> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_claim_transfer",
                    TcpayRpc.claimTransfer(transferId)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            val status = TcpayLogic.statusOf(obj.text("status"))
            val amount = obj.long("amount") ?: 0L
            val current = _statusCache.value[transferId]
            _statusCache.value = _statusCache.value + (
                transferId to TransferState(
                    status = status,
                    amount = amount,
                    claimedAtMs = if (status == TcpayLogic.TransferStatus.CLAIMED) {
                        System.currentTimeMillis()
                    } else {
                        current?.claimedAtMs ?: 0L
                    },
                    expiresAtMs = current?.expiresAtMs ?: 0L
                )
            )
            Outcome.Ok(ClaimResult(status, amount))
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Reads one transfer's server state (card refresh, §85.3). Null when unreadable. */
    suspend fun refreshTransferStatus(transferId: String): TransferState? {
        val client = Backend.client ?: return null
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_transfer_status",
                    TcpayRpc.transferStatus(transferId)
                )
            ) ?: return null
            val state = TransferState(
                status = TcpayLogic.statusOf(obj.text("status")),
                amount = obj.long("amount") ?: 0L,
                claimedAtMs = TcpayLogic.parseIsoMs(obj.text("claimed_at")),
                expiresAtMs = TcpayLogic.parseIsoMs(obj.text("expires_at"))
            )
            _statusCache.value = _statusCache.value + (transferId to state)
            state
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            // §173.3: a failed status read must not look like
            // "no status" in the diagnostics.
            com.tuxunchat.android.util.AppLog.record("tcpay-transfer-status", e)
            null
        }
    }

    /**
     * Refreshes every still-pending transfer in [transferIds]
     * (chat entry + new messages, §85.3). Settled ones are never
     * re-read — claimed/refunded is terminal.
     */
    suspend fun refreshPendingStatuses(transferIds: Set<String>) {
        for (id in transferIds) {
            val cached = _statusCache.value[id]
            if (cached != null && cached.status != TcpayLogic.TransferStatus.PENDING) {
                continue
            }
            refreshTransferStatus(id)
        }
    }

    // ---- Red packets (§86.5) ----

    private fun parsePacketState(obj: JsonObject, packetId: String): PacketState? {
        val packet = obj["packet"]?.jsonObject ?: obj
        val claims = obj["claims"]?.jsonArray?.mapNotNull { element ->
            val claim = element.jsonObject
            val claimerId = claim["claimer_id"]?.jsonPrimitive?.content
                ?.takeIf { it != "null" } ?: return@mapNotNull null
            PacketClaim(
                claimerId = claimerId,
                amount = claim["amount"]?.jsonPrimitive?.longOrNull ?: 0L,
                createdAtMs = TcpayLogic.parseIsoMs(
                    claim["created_at"]?.jsonPrimitive?.content
                )
            )
        } ?: emptyList()
        val id = packet["id"]?.jsonPrimitive?.content
            ?.takeIf { it != "null" } ?: packetId
        val me = myId()
        val myClaim = claims.firstOrNull { it.claimerId == me }?.amount ?: 0L
        return PacketState(
            packetId = id,
            senderId = packet["sender_id"]?.jsonPrimitive?.content
                ?.takeIf { it != "null" } ?: "",
            scope = packet["scope"]?.jsonPrimitive?.content
                ?.takeIf { it != "null" } ?: "",
            kind = TcpayLogic.packetKindOf(
                packet["kind"]?.jsonPrimitive?.content
            ),
            skin = packet["skin"]?.jsonPrimitive?.content
                ?.takeIf { it != "null" },
            totalAmount = packet["total_amount"]?.jsonPrimitive?.longOrNull ?: 0L,
            totalCount = packet["total_count"]?.jsonPrimitive?.intOrNull ?: 0,
            claimedAmount = packet["claimed_amount"]?.jsonPrimitive?.longOrNull ?: 0L,
            claimedCount = packet["claimed_count"]?.jsonPrimitive?.intOrNull ?: 0,
            blessing = packet["blessing"]?.jsonPrimitive?.content
                ?.takeIf { it != "null" },
            status = TcpayLogic.packetStatusOf(
                packet["status"]?.jsonPrimitive?.content
            ),
            expiresAtMs = TcpayLogic.parseIsoMs(
                packet["expires_at"]?.jsonPrimitive?.content
            ),
            myClaimAmount = myClaim,
            claims = claims
        )
    }

    /**
     * Sends a packet (§86.2/§86.3, §121.1/§121.10, §123.1): from
     * v2.3.58 the send goes through the PIN wrappers —
     * `tcpay_send_packet_pw` when a packet password is set (the
     * password is stored as a salted hash server-side), else
     * `tcpay_send_packet_pin`. §123.1: a password packet never
     * falls back — a missing v28 is an honest RPC_MISSING, never
     * a silently plain packet. Without a password, a missing
     * wrapper with a blank PIN falls back to the legacy v19
     * `tcpay_send_packet` with the same client token (same rule
     * as [sendTransfer]: no PIN can exist before schema-v27).
     * The RPC deducts the coins and mints the packet row; the
     * caller then sends the chat card carrying the returned id.
     * The client token is minted here so a retry of the same send
     * replays instead of double-charging. [scope] is "dm" (peer
     * id) or "group" (group id).
     */
    suspend fun sendPacket(
        scope: String,
        peerOrGroupId: String,
        kind: TcpayLogic.PacketKind,
        total: Long,
        count: Int,
        blessing: String?,
        skin: TcpayLogic.GiftSkin?,
        payPassword: String = "",
        packetPassword: String? = null
    ): Outcome<PacketCreated> {
        val token = java.util.UUID.randomUUID().toString()
        val kindWord = when (kind) {
            TcpayLogic.PacketKind.NORMAL -> "normal"
            TcpayLogic.PacketKind.LUCKY -> "lucky"
            TcpayLogic.PacketKind.GIFT -> "gift"
        }
        if (!packetPassword.isNullOrBlank()) {
            return sendPacketRpc(
                "tcpay_send_packet_pw",
                TcpayRpc.sendPacketPw(
                    scope, peerOrGroupId, kindWord, total, count,
                    blessing, skin?.key, token, payPassword,
                    packetPassword
                ),
                scope, kind, total, count, blessing, skin
            )
        }
        val pinResult = sendPacketRpc(
            "tcpay_send_packet_pin",
            TcpayRpc.sendPacketPin(
                scope, peerOrGroupId, kindWord, total, count,
                blessing, skin?.key, token, payPassword
            ),
            scope, kind, total, count, blessing, skin
        )
        if (pinResult is Outcome.Ok) return pinResult
        val failure = (pinResult as? Outcome.Failed)?.failure
            ?: return pinResult
        if (!TcpayLogic.fallbackToLegacySend(failure, payPassword, null)) {
            return pinResult
        }
        return sendPacketRpc(
            "tcpay_send_packet",
            TcpayRpc.sendPacket(
                scope, peerOrGroupId, kindWord, total, count,
                blessing, skin?.key, token
            ),
            scope, kind, total, count, blessing, skin
        )
    }

    /** One packet-send RPC attempt (§123.1): parses the created row and warms the card cache. */
    private suspend fun sendPacketRpc(
        name: String,
        params: kotlinx.serialization.json.JsonObject,
        scope: String,
        kind: TcpayLogic.PacketKind,
        total: Long,
        count: Int,
        blessing: String?,
        skin: TcpayLogic.GiftSkin?
    ): Outcome<PacketCreated> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(name, params)
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            val id = obj.text("packet_id")
                ?: return Outcome.Failed(Failure.UNKNOWN)
            val expiresAt = TcpayLogic.parseIsoMs(obj.text("expires_at"))
            val me = myId() ?: ""
            _packetCache.value = _packetCache.value + (
                id to PacketState(
                    packetId = id,
                    senderId = me,
                    scope = scope,
                    kind = kind,
                    skin = skin?.key,
                    totalAmount = total,
                    totalCount = count,
                    claimedAmount = 0L,
                    claimedCount = 0,
                    blessing = blessing,
                    status = TcpayLogic.PacketStatus.ACTIVE,
                    expiresAtMs = expiresAt
                )
            )
            Outcome.Ok(PacketCreated(id, expiresAt))
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /**
     * Claims one share of a packet as a non-sender (§86.4, §121.10).
     * A password packet goes through `tcpay_claim_packet_pw` with
     * the spoken password; a plain packet keeps the old RPC. The
     * server answer is authoritative; the detail is re-read right
     * after so the card shows the fresh tally.
     */
    suspend fun claimPacket(
        packetId: String,
        packetPassword: String? = null
    ): Outcome<PacketClaimResult> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                if (!packetPassword.isNullOrBlank()) {
                    client.postgrest.rpc(
                        "tcpay_claim_packet_pw",
                        TcpayRpc.claimPacketPw(packetId, packetPassword)
                    )
                } else {
                    client.postgrest.rpc(
                        "tcpay_claim_packet",
                        TcpayRpc.claimPacket(packetId)
                    )
                }
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            val result = PacketClaimResult(
                status = obj.text("status") ?: "",
                amount = obj.long("amount") ?: 0L
            )
            refreshPacketDetail(packetId)
            Outcome.Ok(result)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Reads one packet's server state and claim list (§86.4). Null when unreadable. */
    suspend fun packetDetail(packetId: String): Outcome<PacketState?> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_packet_detail",
                    TcpayRpc.packetDetail(packetId)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            val state = parsePacketState(obj, packetId)
            if (state != null) {
                _packetCache.value = _packetCache.value + (packetId to state)
            }
            Outcome.Ok(state)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Re-reads one packet into the cache; null when unreadable (§86.4). */
    suspend fun refreshPacketDetail(packetId: String): PacketState? {
        return when (val detail = packetDetail(packetId)) {
            is Outcome.Ok -> detail.value
            else -> _packetCache.value[packetId]
        }
    }

    /**
     * Refreshes every still-active packet in [packetIds] (chat
     * entry + new messages, §86.4). Settled ones are never
     * re-read — drained/closed is terminal.
     */
    suspend fun refreshPendingPackets(packetIds: Set<String>) {
        for (id in packetIds) {
            val cached = _packetCache.value[id]
            if (cached != null && cached.status != TcpayLogic.PacketStatus.ACTIVE) {
                continue
            }
            refreshPacketDetail(id)
        }
    }

    // ---- Daily check-in + admin coin management (§90.4) ----

    /**
     * Today's check-in state (§90.1): the server date is the gate,
     * so the client never computes "have I checked in today" from
     * the local clock. A missing function (schema-v22 not run yet)
     * classifies as RPC_MISSING, never as "not checked in".
     */
    suspend fun checkinStatus(): Outcome<CheckinStatus> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(client.postgrest.rpc("tcpay_checkin_status"))
                ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                CheckinStatus(
                    checkedIn = obj["checked_in"]?.jsonPrimitive?.content == "true",
                    amount = obj.long("amount"),
                    serverDate = obj.text("checkin_date") ?: "",
                    streakDays = obj["streak_days"]?.jsonPrimitive?.intOrNull ?: 0,
                    bonus = obj.long("bonus") ?: 0L
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /**
     * Claims today's check-in coins (§90.1). The server enforces
     * once-per-day per account; a replay returns already=true with
     * the original amount instead of granting twice.
     */
    suspend fun claimCheckin(): Outcome<CheckinResult> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(client.postgrest.rpc("tcpay_checkin"))
                ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                CheckinResult(
                    already = obj["already"]?.jsonPrimitive?.content == "true",
                    amount = obj.long("amount") ?: 0L,
                    balance = obj.long("balance") ?: 0L,
                    streakDays = obj["streak_days"]?.jsonPrimitive?.intOrNull ?: 0,
                    bonus = obj.long("bonus") ?: 0L
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /**
     * The admin coin overview (§90.1): site-wide totals. The server
     * refuses non-admins inside the function (Failure.NOT_ADMIN);
     * the missing `total_checkin` key on a v19 server reads as 0.
     */
    suspend fun adminOverview(): Outcome<TcpayAdminOverview> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(client.postgrest.rpc("admin_tcpay_overview"))
                ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                TcpayAdminOverview(
                    totalBalance = obj.long("total_balance") ?: 0L,
                    totalWelcome = obj.long("total_welcome") ?: 0L,
                    totalAdminGranted = obj.long("total_admin_granted") ?: 0L,
                    totalCheckin = obj.long("total_checkin") ?: 0L,
                    escrowPending = obj.long("escrow_pending") ?: 0L,
                    totalCosmetic = obj.long("total_cosmetic") ?: 0L
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /**
     * Grants coins to [userId] as the admin (§90.1): the server
     * checks the admin identity and writes the admin_grant ledger
     * row. The returned balance is the target's new balance.
     */
    suspend fun adminGrant(
        userId: String,
        amount: Long,
        note: String?
    ): Outcome<GrantResult> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "admin_tcpay_grant",
                    TcpayRpc.adminGrant(userId, amount, note)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(GrantResult(balance = obj.long("balance") ?: 0L))
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /**
     * Reads [userId]'s newest-first ledger as the admin (§90.1).
     * The RPC returns a setof row array, decoded like the other
     * admin list RPCs — never through the wallet's own-ledger path.
     */
    suspend fun adminLedger(
        userId: String,
        limit: Int = 50
    ): Outcome<List<TcpayLedgerRow>> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val rows = client.postgrest.rpc(
                "admin_tcpay_ledger",
                TcpayRpc.adminLedger(userId, limit)
            ).decodeList<TcpayLedgerRow>()
            Outcome.Ok(rows)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    // ---- Wallet big version (§121, v2.3.58) ----

    /** Payment-PIN state (§121.1). */
    data class PayPinStatus(
        val hasPassword: Boolean,
        val lockedUntilMs: Long = 0L
    )

    /** Reads whether a payment PIN is set and until when it is locked (§121.1). */
    suspend fun payPasswordStatus(): Outcome<PayPinStatus> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_pay_password_status",
                    TcpayRpc.payPasswordStatus()
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                PayPinStatus(
                    hasPassword = obj["has_password"]?.jsonPrimitive?.content == "true",
                    lockedUntilMs = TcpayLogic.parseIsoMs(obj.text("locked_until"))
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Sets a PIN (no old PIN) or changes it (old PIN must verify) (§121.1). */
    suspend fun setPayPassword(
        oldPassword: String?,
        newPassword: String
    ): Outcome<Unit> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            parseObject(
                client.postgrest.rpc(
                    "tcpay_set_pay_password",
                    TcpayRpc.setPayPassword(oldPassword, newPassword)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(Unit)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Forgot-PIN reset (§121.1): the server requires a fresh login. */
    suspend fun resetPayPassword(newPassword: String): Outcome<Unit> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            parseObject(
                client.postgrest.rpc(
                    "tcpay_reset_pay_password",
                    TcpayRpc.resetPayPassword(newPassword)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(Unit)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /**
     * Recalls an unclaimed transfer (§121.12): the coins come back
     * and the card flips to refunded. The server answers the
     * current status when the transfer is already settled, so a
     * double-tap is harmless. The card cache is updated.
     */
    suspend fun recallTransfer(transferId: String): Outcome<TransferState?> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_recall_transfer",
                    TcpayRpc.recallTransfer(transferId)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            val state = TransferState(
                status = TcpayLogic.statusOf(obj.text("status")),
                amount = obj.long("amount") ?: 0L,
                claimedAtMs = TcpayLogic.parseIsoMs(obj.text("claimed_at")),
                expiresAtMs = TcpayLogic.parseIsoMs(obj.text("expires_at"))
            )
            _statusCache.value = _statusCache.value + (transferId to state)
            Outcome.Ok(state)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** One pending item (§121.15): a transfer or packet waiting on either side. */
    data class PendingItem(
        val kind: String,
        val id: String,
        val amount: Long,
        val peerId: String?,
        val groupId: String?,
        val expiresAtMs: Long,
        val note: String?
    )

    /** Pending incoming + outgoing (§121.15). */
    data class PendingIncoming(
        val incoming: List<PendingItem> = emptyList(),
        val outgoing: List<PendingItem> = emptyList()
    )

    private fun parsePendingItems(obj: JsonObject, key: String): List<PendingItem> =
        obj[key]?.jsonArray?.mapNotNull { element ->
            val item = element.jsonObject
            val id = item.text("id") ?: return@mapNotNull null
            val kind = item.text("kind") ?: ""
            PendingItem(
                kind = kind,
                id = id,
                amount = item.long("amount") ?: 0L,
                // §151 F1: the peer to jump to comes from sender_id /
                // other_id — the server never returns peer_id (see
                // TcpayLogic.pendingPeerId for the outgoing-packet gap).
                peerId = TcpayLogic.pendingPeerId(
                    incoming = key == "incoming",
                    kind = kind,
                    peerId = item.text("peer_id"),
                    senderId = item.text("sender_id"),
                    otherId = item.text("other_id")
                ),
                groupId = item.text("group_id"),
                expiresAtMs = TcpayLogic.parseIsoMs(item.text("expires_at")),
                note = item.text("note")
            )
        } ?: emptyList()

    /** Reads my pending incoming + outgoing transfers and packets (§121.15). */
    suspend fun pendingIncoming(): Outcome<PendingIncoming> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_pending_incoming",
                    TcpayRpc.pendingIncoming()
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                PendingIncoming(
                    incoming = parsePendingItems(obj, "incoming"),
                    outgoing = parsePendingItems(obj, "outgoing")
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    // ---- Group collections (§121.9) ----

    /** One payment into a collection (§121.9). */
    data class CollectionPayer(
        val payerId: String,
        val amount: Long,
        val paidAtMs: Long
    )

    /** One collection with its payers (§121.9). */
    data class CollectionDetail(
        val collectionId: String,
        val groupId: String,
        val creatorId: String,
        val title: String,
        val amountEach: Long,
        val status: String,
        val expiresAtMs: Long,
        val paidCount: Int,
        val memberCount: Int,
        val payers: List<CollectionPayer> = emptyList()
    )

    /** The result of creating a collection (§121.9). */
    data class CollectionCreated(
        val collectionId: String,
        val expiresAtMs: Long
    )

    /** Creates a group collection (§121.9). */
    suspend fun createCollection(
        groupId: String,
        title: String,
        amountEach: Long
    ): Outcome<CollectionCreated> {
        val client = Backend.client ?: return Outcome.NotConfigured
        val token = java.util.UUID.randomUUID().toString()
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_create_collection",
                    TcpayRpc.createCollection(groupId, title, amountEach, token)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            val id = obj.text("collection_id")
                ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                CollectionCreated(
                    id,
                    TcpayLogic.parseIsoMs(obj.text("expires_at"))
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Pays my share into a collection (§121.9). Returns the new balance. */
    suspend fun payCollection(
        collectionId: String,
        payPassword: String = ""
    ): Outcome<Long> {
        val client = Backend.client ?: return Outcome.NotConfigured
        val token = java.util.UUID.randomUUID().toString()
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_pay_collection",
                    TcpayRpc.payCollection(collectionId, token, payPassword)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            // The server's "already" replay carries no balance —
            // the caller re-reads the wallet in that case.
            Outcome.Ok(obj.long("balance") ?: -1L)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Reads one collection's detail (§121.9). Null when unreadable. */
    suspend fun collectionDetail(collectionId: String): Outcome<CollectionDetail?> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_collection_detail",
                    TcpayRpc.collectionDetail(collectionId)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            val collection = obj["collection"]?.jsonObject ?: obj
            val payers = obj["payers"]?.jsonArray?.mapNotNull { element ->
                val payer = element.jsonObject
                val payerId = payer.text("payer_id") ?: return@mapNotNull null
                CollectionPayer(
                    payerId = payerId,
                    amount = payer.long("amount") ?: 0L,
                    paidAtMs = TcpayLogic.parseIsoMs(payer.text("paid_at"))
                )
            } ?: emptyList()
            val id = collection.text("id") ?: collectionId
            Outcome.Ok(
                CollectionDetail(
                    collectionId = id,
                    groupId = collection.text("group_id") ?: "",
                    creatorId = collection.text("creator_id") ?: "",
                    title = collection.text("title") ?: "",
                    amountEach = collection.long("amount_each") ?: 0L,
                    status = collection.text("status") ?: "",
                    expiresAtMs = TcpayLogic.parseIsoMs(collection.text("expires_at")),
                    paidCount = collection["paid_count"]?.jsonPrimitive?.intOrNull ?: payers.size,
                    memberCount = collection["member_count"]?.jsonPrimitive?.intOrNull ?: 0,
                    payers = payers
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    // ---- Packet statistics (§121.6) ----

    /** One person's received-packet totals for the year (§121.6). */
    data class PacketStatsPerson(
        val userId: String,
        val total: Long,
        val count: Int
    )

    /** Packet statistics for one year (§121.6). */
    data class PacketStats(
        val totalReceived: Long = 0L,
        val receivedCount: Int = 0,
        val luckyBestCount: Int = 0,
        val byPerson: List<PacketStatsPerson> = emptyList()
    )

    /** Reads my packet statistics for [year] (§121.6). */
    suspend fun packetStats(year: Int): Outcome<PacketStats> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_packet_stats",
                    TcpayRpc.packetStats(year)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            val byPerson = obj["by_person"]?.jsonArray?.mapNotNull { element ->
                val person = element.jsonObject
                val userId = person.text("user_id") ?: return@mapNotNull null
                PacketStatsPerson(
                    userId = userId,
                    total = person.long("total") ?: 0L,
                    count = person["count"]?.jsonPrimitive?.intOrNull ?: 0
                )
            } ?: emptyList()
            Outcome.Ok(
                PacketStats(
                    totalReceived = obj.long("total_received") ?: 0L,
                    receivedCount = obj["received_count"]?.jsonPrimitive?.intOrNull ?: 0,
                    luckyBestCount = obj["lucky_best_count"]?.jsonPrimitive?.intOrNull ?: 0,
                    byPerson = byPerson
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    // ---- Cosmetics (§121.17) ----

    /** My frames: owned keys + the active one (§121.17). */
    data class MyCosmetics(
        val owned: List<String> = emptyList(),
        val active: String? = null
    )

    /** Reads my owned + active frames (§121.17). */
    suspend fun myCosmetics(): Outcome<MyCosmetics> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_my_cosmetics",
                    TcpayRpc.myCosmetics()
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                MyCosmetics(
                    owned = obj["owned"]?.jsonArray?.mapNotNull {
                        it.jsonPrimitive.content.takeIf { content -> content != "null" }
                    } ?: emptyList(),
                    active = obj.text("active")
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Buys a frame (§121.17). Returns my new balance. */
    suspend fun buyCosmetic(key: String): Outcome<Long> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_buy_cosmetic",
                    TcpayRpc.buyCosmetic(key)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(obj.long("balance") ?: 0L)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Wears a frame (empty key removes it) (§121.17). */
    suspend fun setCosmetic(key: String): Outcome<Unit> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            parseObject(
                client.postgrest.rpc(
                    "tcpay_set_cosmetic",
                    TcpayRpc.setCosmetic(key)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(Unit)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /**
     * Batch-reads the active frames of [userIds] (§121.17): the
     * active table is public-readable, so one direct select covers
     * a whole list page. Empty map when the table is not there yet
     * (v29 unrun) — frames are decoration, never a blocker.
     */
    suspend fun loadActiveCosmetics(userIds: Set<String>): Map<String, String> {
        val client = Backend.client ?: return emptyMap()
        if (userIds.isEmpty()) return emptyMap()
        return try {
            client.from("tcpay_cosmetics_active").select {
                filter { isIn("user_id", userIds.toList()) }
            }.decodeList<TcpayCosmeticsActiveRow>()
                .associate { it.userId to it.cosmeticKey }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    // ---- Appreciation (§121.18) ----

    /** One user's appreciation settings (§121.18). */
    data class AppreciationSettings(
        val copy: String = "",
        val amounts: List<Long> = emptyList()
    )

    /**
     * Reads [userId]'s appreciation settings (§121.18): the table
     * is public-readable, so this is a direct select. Null when
     * never set; RPC_MISSING when v29 has not run yet.
     */
    suspend fun loadAppreciationSettings(
        userId: String
    ): Outcome<AppreciationSettings?> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val row = client.from("tcpay_appreciation_settings").select {
                filter { eq("user_id", userId) }
            }.decodeSingleOrNull<TcpayAppreciationSettingsRow>()
            Outcome.Ok(
                row?.let {
                    AppreciationSettings(
                        copy = it.copyText,
                        amounts = it.amounts.map { amount -> amount.toLong() }
                    )
                }
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Saves my appreciation copy + six tiers (§121.18). */
    suspend fun setAppreciationSettings(
        copy: String,
        amounts: List<Long>
    ): Outcome<Unit> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            parseObject(
                client.postgrest.rpc(
                    "tcpay_set_appreciation_settings",
                    TcpayRpc.setAppreciationSettings(copy, amounts)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(Unit)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /**
     * Sends an appreciation (§121.18): the PIN is checked first
     * server-side, then the coins move. Returns my new balance.
     * [payPassword] is "" when no PIN is set.
     */
    suspend fun appreciate(
        toUserId: String,
        amount: Long,
        payPassword: String = ""
    ): Outcome<Long> {
        val client = Backend.client ?: return Outcome.NotConfigured
        val token = java.util.UUID.randomUUID().toString()
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_appreciate",
                    TcpayRpc.appreciate(toUserId, amount, token, payPassword)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(obj.long("balance") ?: 0L)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    // ---- Cross-app order-code payment (§167) ----

    /** One order, as the server reports it (§167.1). */
    data class OrderDetail(
        val orderId: String,
        val merchantApp: String,
        val merchantName: String,
        val item: String,
        val amount: Long,
        val status: String,
        val expiresAtMs: Long = 0L,
        val returnScheme: String = ""
    )

    /** The result of [payOrder]: the paid order + my new balance. */
    data class PayOrderResult(
        val orderId: String,
        val status: String,
        val balance: Long,
        val amount: Long
    )

    /**
     * Looks up an order by its 32-char code (§167.1). The merchant
     * name, item and locked amount on the confirm page all come
     * from here — never from the code or the link that carried it.
     */
    suspend fun orderDetail(code: String): Outcome<OrderDetail> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_order_detail",
                    TcpayRpc.orderDetail(code)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                OrderDetail(
                    orderId = obj.text("order_id") ?: "",
                    merchantApp = obj.text("merchant_app") ?: "",
                    merchantName = obj.text("merchant_name") ?: "",
                    item = obj.text("item") ?: "",
                    amount = obj.long("amount") ?: 0L,
                    status = obj.text("status") ?: "",
                    expiresAtMs = TcpayLogic.parseIsoMs(obj.text("expires_at")),
                    returnScheme = obj.text("return_scheme") ?: ""
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /**
     * Pays an order (§167.1): atomic server-side — the row lock +
     * status check stop double charges, and [clientToken] is the
     * retry key. [payPassword] is "" when no PIN is set (the UI
     * never sends a passwordless payment — see §167.7).
     */
    suspend fun payOrder(
        code: String,
        clientToken: String,
        payPassword: String = ""
    ): Outcome<PayOrderResult> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_pay_order",
                    TcpayRpc.payOrder(code, clientToken, payPassword)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                PayOrderResult(
                    orderId = obj.text("order_id") ?: "",
                    status = obj.text("status") ?: "",
                    balance = obj.long("balance") ?: 0L,
                    amount = obj.long("amount") ?: 0L
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /**
     * §169.4: order status by id — the payer side polls this
     * after an uncertain pay failure (timeout / lost reply) so a
     * payment that actually landed is reported as paid instead
     * of inviting a second payment. Returns the status string
     * ("pending" / "paid" / "expired").
     */
    suspend fun orderStatus(orderId: String): Outcome<String> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_order_status",
                    TcpayRpc.orderStatus(orderId)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(obj.text("status") ?: "")
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }
}
