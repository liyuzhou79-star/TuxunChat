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

    /** Why a TCPay call failed, in user-presentable classes (§75.13: typed, never a bare false). */
    enum class Failure {
        NETWORK, NOT_FRIEND, INSUFFICIENT, LIMIT, RPC_MISSING, UNKNOWN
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

    /** Account switch (§32.4): the outgoing account's card states go with it. */
    fun resetSessionState() {
        _statusCache.value = emptyMap()
    }

    private fun myId(): String? = Backend.client?.auth?.currentUserOrNull()?.id

    private fun classify(e: Exception): Failure {
        val raw = ((e as? RestException)?.description ?: e.message ?: "").lowercase()
        return when {
            NetErrorLogic.isNetworkError(e) -> Failure.NETWORK
            raw.contains("tcpay: not a friend") -> Failure.NOT_FRIEND
            raw.contains("tcpay: insufficient balance") -> Failure.INSUFFICIENT
            raw.contains("tcpay: daily limit exceeded") ||
                raw.contains("tcpay: amount out of range") -> Failure.LIMIT
            // A missing function is a missing schema: 404 / PGRST202,
            // or the function's own name in a "not found" error.
            raw.contains("404") || raw.contains("pgrst202") ||
                raw.contains("tcpay_open_wallet") ||
                raw.contains("tcpay_transfer") ||
                raw.contains("tcpay_claim_transfer") ||
                raw.contains("tcpay_transfer_status") -> Failure.RPC_MISSING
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
}
