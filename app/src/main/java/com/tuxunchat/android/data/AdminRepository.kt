package com.tuxunchat.android.data

import com.tuxunchat.android.R
import com.tuxunchat.android.util.Str
import com.tuxunchat.android.util.Validation
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One row of the admin_list_invite_codes RPC result (schema-v6 §7). */
@Serializable
data class InviteCodeRow(
    val code: String,
    val note: String = "",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("used_by") val usedBy: String? = null,
    @SerialName("used_at") val usedAt: String? = null,
    @SerialName("used_by_name") val usedByName: String? = null
) {
    val used: Boolean get() = usedBy != null
}

/** Parameters of admin_create_invite_codes. */
@Serializable
data class CreateInviteCodesParams(
    @SerialName("p_count") val count: Int,
    @SerialName("p_note") val note: String
)

/** Parameters of admin_revoke_invite_code. */
@Serializable
data class RevokeInviteCodeParams(
    @SerialName("p_code") val code: String
)

/** The single row of the admin_storage_usage RPC result (schema-v6 §7). */
@Serializable
data class StorageUsageRow(
    @SerialName("db_bytes") val dbBytes: Long = 0,
    @SerialName("storage_bytes") val storageBytes: Long = 0
)

/**
 * Admin tools + account security flows (schema-v6 §7).
 *
 * Every RPC re-checks admin status server-side, so a non-admin who
 * somehow calls one just gets an error — the UI only uses
 * [amIAdmin] to decide whether to show the entry points at all.
 * Password changes and account deletion verify the current password
 * on this device first (a fresh sign-in with the synthetic mailbox);
 * only a verified password may proceed to the actual change/delete.
 */
class AdminRepository {

    /** True when the current user is the app admin. Any failure reads as false. */
    suspend fun amIAdmin(): Boolean {
        val client = Backend.client ?: return false
        return try {
            val result = client.postgrest.rpc("admin_am_i")
            result.decodeAsOrNull<Boolean>()
                ?: result.data.trim().trim('"') == "true"
        } catch (e: Exception) {
            false
        }
    }

    /** Creates [count] invite codes tagged with [note]; returns the new codes. */
    suspend fun createInviteCodes(count: Int, note: String): RepoOutcome<List<String>> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        return try {
            val codes = client.postgrest.rpc(
                "admin_create_invite_codes",
                buildJsonObject {
                    put("p_count", count)
                    put("p_note", note.trim())
                }
            ).decodeList<String>()
            RepoOutcome.Ok(codes)
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, Str.get(R.string.admin_operation_failed)))
        }
    }

    /** All invite codes, newest first, with the using account's name when used. */
    suspend fun listInviteCodes(): RepoOutcome<List<InviteCodeRow>> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        return try {
            val rows = client.postgrest.rpc("admin_list_invite_codes")
                .decodeList<InviteCodeRow>()
            RepoOutcome.Ok(rows)
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, Str.get(R.string.admin_load_failed)))
        }
    }

    /** Revokes an unused invite code; false when it was already used or gone. */
    suspend fun revokeInviteCode(code: String): RepoOutcome<Boolean> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        return try {
            val result = client.postgrest.rpc(
                "admin_revoke_invite_code",
                buildJsonObject { put("p_code", code) }
            )
            val ok = result.decodeAsOrNull<Boolean>()
                ?: result.data.trim().trim('"') == "true"
            RepoOutcome.Ok(ok)
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, Str.get(R.string.admin_operation_failed)))
        }
    }

    /**
     * Server storage estimate as (database bytes, file storage bytes).
     * Null when the call fails for any reason, including not being admin.
     */
    suspend fun storageUsage(): Pair<Long, Long>? {
        val client = Backend.client ?: return null
        return try {
            val row = client.postgrest.rpc("admin_storage_usage")
                .decodeSingleOrNull<StorageUsageRow>() ?: return null
            row.dbBytes to row.storageBytes
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Changes the password after proving knowledge of the current one:
     * a fresh sign-in with [username]'s synthetic mailbox verifies
     * [current] (the session rotates but stays signed in), then the
     * auth user update sets [new].
     */
    suspend fun changePassword(
        username: String,
        current: String,
        new: String
    ): RepoOutcome<Unit> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        verifyPassword(username, current)?.let { return it }
        return try {
            client.auth.updateUser {
                password = new
            }
            RepoOutcome.Ok(Unit)
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, Str.get(R.string.account_change_failed)))
        }
    }

    /**
     * Deletes the current account via the delete_my_account RPC, but
     * only after [password] verifies — a failed verification never
     * reaches the RPC.
     */
    suspend fun deleteAccount(username: String, password: String): RepoOutcome<Unit> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        verifyPassword(username, password)?.let { return it }
        return try {
            client.postgrest.rpc("delete_my_account")
            RepoOutcome.Ok(Unit)
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, Str.get(R.string.account_delete_failed)))
        }
    }

    /**
     * Signs in again with the synthetic mailbox to prove the password.
     * Returns the failure to surface, or null when the password checks out.
     */
    private suspend fun verifyPassword(
        username: String,
        password: String
    ): RepoOutcome.Failed? {
        val client = Backend.client
            ?: return RepoOutcome.Failed(Str.get(R.string.admin_not_configured))
        return try {
            client.auth.signInWith(Email) {
                email = Validation.authEmail(username)
                this.password = password
            }
            null
        } catch (e: Exception) {
            val raw = rawMessage(e)
            RepoOutcome.Failed(
                when {
                    raw.contains("invalid login credentials") ||
                        raw.contains("invalid credentials") ->
                        Str.get(R.string.account_password_wrong)
                    isNetwork(e) -> Str.get(R.string.common_network_error)
                    else -> Str.get(R.string.admin_operation_failed)
                }
            )
        }
    }

    // ---- plain-language error mapping (same shape as AuthRepository) ----

    private fun errorMessage(e: Exception, fallback: String): String {
        val raw = rawMessage(e)
        return when {
            raw.contains("42501") || raw.contains("permission denied") ->
                Str.get(R.string.admin_operation_failed)
            isNetwork(e) -> Str.get(R.string.common_network_error)
            else -> fallback
        }
    }

    private fun rawMessage(e: Exception): String =
        ((e as? RestException)?.description ?: e.message ?: "").lowercase()

    private fun isNetwork(e: Exception): Boolean {
        if (e is java.io.IOException) return true
        val raw = rawMessage(e)
        return raw.contains("unable to resolve host") || raw.contains("timeout") ||
            raw.contains("connection") || raw.contains("network")
    }
}
