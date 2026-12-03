package com.tuxunchat.android.data

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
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
        val serverDate: String = ""
    )

    /** The result of [claimCheckin]: [already] is true on a replay. */
    data class CheckinResult(
        val already: Boolean,
        val amount: Long,
        val balance: Long
    )

    /** The admin coin overview: site-wide totals (§90.1). */
    data class TcpayAdminOverview(
        val totalBalance: Long = 0L,
        val totalWelcome: Long = 0L,
        val totalAdminGranted: Long = 0L,
        /** Missing (0) on a server that still runs the v19 overview. */
        val totalCheckin: Long = 0L,
        val escrowPending: Long = 0L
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
        NOT_ADMIN
    }

    /** Result of a TCPay call: the value, or the failure class. */
    sealed interface Outcome<out T> {
        data class Ok<T>(val value: T) : Outcome<T>
        data class Failed(val failure: Failure) : Outcome<Nothing>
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

    private fun classify(e: Exception): Failure {
        val rest = e as? RestException
        val raw = ((rest?.description ?: e.message) ?: "").lowercase()
        return when {
            NetErrorLogic.isNetworkError(e) -> Failure.NETWORK
            // §88 F-T1: a missing table is a missing schema — the
            // wallet/transfer/packet pages answer "the server still
            // needs one step" instead of a generic failure.
            TcpayLogic.isSchemaMissing(rest?.error, rest?.description ?: e.message) ->
                Failure.RPC_MISSING
            raw.contains("tcpay: not a friend") -> Failure.NOT_FRIEND
            raw.contains("tcpay: not a group member") -> Failure.NOT_MEMBER
            // §90.4: the admin RPCs' own guard message — the server
            // refused because the caller is not the admin.
            raw.contains("tcpay: not admin") -> Failure.NOT_ADMIN
            raw.contains("tcpay: insufficient balance") -> Failure.INSUFFICIENT
            raw.contains("tcpay: daily limit exceeded") ||
                raw.contains("tcpay: amount out of range") -> Failure.LIMIT
            // A missing function is a missing schema: 404 / PGRST202,
            // or the function's own name in a "not found" error.
            raw.contains("404") || raw.contains("pgrst202") ||
                raw.contains("tcpay_open_wallet") ||
                raw.contains("tcpay_transfer") ||
                raw.contains("tcpay_claim_transfer") ||
                raw.contains("tcpay_transfer_status") ||
                raw.contains("tcpay_send_packet") ||
                raw.contains("tcpay_claim_packet") ||
                raw.contains("tcpay_packet_detail") ||
                // §90.4: the check-in / admin functions are missing
                // when schema-v22 (check-in) or schema-v19 (admin)
                // has not run yet — same honest "server still needs
                // one step" answer as the older RPCs.
                raw.contains("tcpay_checkin") ||
                raw.contains("admin_tcpay_grant") ||
                raw.contains("admin_tcpay_overview") ||
                raw.contains("admin_tcpay_ledger") -> Failure.RPC_MISSING
            // §107.7: a decode failure that names a tcpay row
            // type is a missing-schema answer in disguise — the
            // PGRST205 error body is a JSON object, and decoding
            // it as TcpayWalletRow throws MissingFieldException
            // instead of arriving as a RestException carrying
            // PGRST205 (the §88 pure-function fix never saw this
            // shape; the wallet / packet pages proved it on device
            // in v2.3.43). Narrowed on purpose: only decode
            // failures that name tcpay types take this branch.
            e is kotlinx.serialization.SerializationException &&
                raw.contains("tcpay") -> Failure.RPC_MISSING
            else -> Failure.UNKNOWN
        }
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
            Outcome.Failed(classify(e))
        }
    }

    /** Reads my wallet row (null when the wallet was never opened). */
    suspend fun loadWallet(): Outcome<WalletState?> {
        val client = Backend.client ?: return Outcome.NotConfigured
        val me = myId() ?: return Outcome.Failed(Failure.UNKNOWN)
        return try {
            val row = client.from("tcpay_wallets").select {
                filter { eq("user_id", me) }
            }.decodeSingleOrNull<TcpayWalletRow>()
            Outcome.Ok(
                row?.let { WalletState(balance = it.balance, welcomed = it.welcomed) }
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Newest-first ledger rows for my wallet. */
    suspend fun loadLedger(limit: Int = 100): Outcome<List<TcpayLedgerRow>> {
        val client = Backend.client ?: return Outcome.NotConfigured
        val me = myId() ?: return Outcome.Failed(Failure.UNKNOWN)
        return try {
            val rows = client.from("tcpay_ledger").select {
                filter { eq("user_id", me) }
                order("created_at", Order.DESCENDING)
                limit(limit.toLong())
            }.decodeList<TcpayLedgerRow>()
            Outcome.Ok(rows)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /**
     * Sends a transfer (claim-to-receive, §85.2): the RPC deducts
     * the coins and mints the pending row; the caller then sends
     * the chat card carrying the returned id. The client token is
     * minted here so a retry of the same send replays instead of
     * double-charging (§2.4: the token is the idempotency key).
     */
    suspend fun sendTransfer(
        toUserId: String,
        amount: Long,
        note: String?
    ): Outcome<TransferCreated> {
        val client = Backend.client ?: return Outcome.NotConfigured
        val token = java.util.UUID.randomUUID().toString()
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_transfer",
                    TcpayRpc.transfer(toUserId, amount, note, token)
                )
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
     * Sends a packet (§86.2/§86.3): the RPC deducts the coins and
     * mints the packet row; the caller then sends the chat card
     * carrying the returned id. The client token is minted here so
     * a retry of the same send replays instead of double-charging.
     * [scope] is "dm" (peer id) or "group" (group id).
     */
    suspend fun sendPacket(
        scope: String,
        peerOrGroupId: String,
        kind: TcpayLogic.PacketKind,
        total: Long,
        count: Int,
        blessing: String?,
        skin: TcpayLogic.GiftSkin?
    ): Outcome<PacketCreated> {
        val client = Backend.client ?: return Outcome.NotConfigured
        val token = java.util.UUID.randomUUID().toString()
        val kindWord = when (kind) {
            TcpayLogic.PacketKind.NORMAL -> "normal"
            TcpayLogic.PacketKind.LUCKY -> "lucky"
            TcpayLogic.PacketKind.GIFT -> "gift"
        }
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_send_packet",
                    TcpayRpc.sendPacket(
                        scope, peerOrGroupId, kindWord, total, count,
                        blessing, skin?.key, token
                    )
                )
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
     * Claims one share of a packet as a non-sender (§86.4). The
     * server answer is authoritative; the detail is re-read right
     * after so the card shows the fresh tally.
     */
    suspend fun claimPacket(packetId: String): Outcome<PacketClaimResult> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "tcpay_claim_packet",
                    TcpayRpc.claimPacket(packetId)
                )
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
                    serverDate = obj.text("checkin_date") ?: ""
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
                    balance = obj.long("balance") ?: 0L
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
                    escrowPending = obj.long("escrow_pending") ?: 0L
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
}
