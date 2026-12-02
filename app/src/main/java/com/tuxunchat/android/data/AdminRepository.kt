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

/** The single row of the admin_overview RPC result (schema-v11 §30.3). */
@Serializable
data class AdminOverview(
    @SerialName("users_total") val usersTotal: Long = 0,
    @SerialName("users_activated") val usersActivated: Long = 0,
    @SerialName("codes_unused") val codesUnused: Long = 0,
    @SerialName("codes_used") val codesUsed: Long = 0,
    @SerialName("db_bytes") val dbBytes: Long = 0,
    @SerialName("storage_bytes") val storageBytes: Long = 0
)

/** One row of the admin_list_users RPC result (schema-v11 §30.3). */
@Serializable
data class AdminUserRow(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("tchat_id") val tchatId: String? = null,
    val activated: Boolean = false,
    val deactivated: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null
) {
    val shownName: String get() = displayName.ifBlank { username }
    val shownTChatId: String get() = tchatId?.takeIf { it.isNotBlank() } ?: username
}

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

    /**
     * The three-state admin check (§30.2, audit U4): a failed query
     * is NOT "not admin" — offline, a missing RPC and a real denial
     * each surface as [AdminCheck.Failed] with their kind, so the
     * UI can show the reason and offer a retry instead of silently
     * hiding the entry from the admin himself.
     */
    suspend fun adminCheck(): AdminCheck {
        val client = Backend.client
            ?: return AdminCheck.Failed(AdminFailureKind.UNKNOWN)
        return try {
            val result = client.postgrest.rpc("admin_am_i")
            val decoded = result.decodeAsOrNull<Boolean>()
            if (decoded != null) {
                if (decoded) AdminCheck.Admin else AdminCheck.NotAdmin
            } else {
                AdminLogic.fromRawResult(result.data)
            }
        } catch (e: Exception) {
            AdminCheck.Failed(
                AdminLogic.classifyError(
                    (e as? RestException)?.error, rawMessage(e), NetErrorLogic.isNetworkError(e)
                )
            )
        }
    }

    /** Boolean shortcut for older call sites: only a confirmed Admin reads true. */
    suspend fun amIAdmin(): Boolean = adminCheck() == AdminCheck.Admin

    /** Site-wide counts for the admin menu overview card (schema-v11). */
    suspend fun overview(): RepoOutcome<AdminOverview> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        return try {
            // The RPC returns a one-row table, which PostgREST sends
            // as a JSON array — decode it as a list and take the row.
            val row = client.postgrest.rpc("admin_overview")
                .decodeList<AdminOverview>().firstOrNull()
            if (row == null) {
                RepoOutcome.Failed(Str.get(R.string.admin_load_failed))
            } else {
                RepoOutcome.Ok(row)
            }
        } catch (e: Exception) {
            RepoOutcome.Failed(adminErrorMessage(e, Str.get(R.string.admin_load_failed)))
        }
    }

    /** Newest-first user list for the user-management page (schema-v11). */
    suspend fun listUsers(limit: Int = 200): RepoOutcome<List<AdminUserRow>> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        return try {
            val rows = client.postgrest.rpc(
                "admin_list_users",
                buildJsonObject { put("p_limit", limit) }
            ).decodeList<AdminUserRow>()
            RepoOutcome.Ok(rows)
        } catch (e: Exception) {
            RepoOutcome.Failed(adminErrorMessage(e, Str.get(R.string.admin_load_failed)))
        }
    }

    /** Sets or clears a user's deactivated flag; returns the flag's new value. */
    suspend fun setUserDeactivated(
        userId: String,
        deactivated: Boolean
    ): RepoOutcome<Boolean> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        return try {
            val result = client.postgrest.rpc(
                "admin_set_user_deactivated",
                buildJsonObject {
                    put("p_user", userId)
                    put("p_deactivated", deactivated)
                }
            )
            val value = result.decodeAsOrNull<Boolean>()
                ?: (result.data.trim().trim('"') == "true")
            RepoOutcome.Ok(value)
        } catch (e: Exception) {
            RepoOutcome.Failed(adminErrorMessage(e, Str.get(R.string.admin_operation_failed)))
        }
    }

    /** Replaces the site-wide announcement; empty text takes it down. */
    suspend fun setAnnouncement(text: String): RepoOutcome<Unit> =
        adminWrite("admin_set_announcement") { put("p_text", text) }

    /** Registration master switch + invite-code mode (schema-v11). */
    suspend fun setRegistration(open: Boolean, inviteRequired: Boolean): RepoOutcome<Unit> =
        adminWrite("admin_set_registration") {
            put("p_open", open)
            put("p_invite_required", inviteRequired)
        }

    /** The three site-wide feature flags: calls / moments / groups. */
    suspend fun setFeatureFlags(
        calls: Boolean,
        moments: Boolean,
        groups: Boolean
    ): RepoOutcome<Unit> =
        adminWrite("admin_set_feature_flags") {
            put("p_calls", calls)
            put("p_moments", moments)
            put("p_groups", groups)
        }

    /** Maintenance mode switch + its custom message. */
    suspend fun setMaintenance(on: Boolean, message: String): RepoOutcome<Unit> =
        adminWrite("admin_set_maintenance") {
            put("p_on", on)
            put("p_message", message)
        }

    /** The force-update floor; empty text removes it. */
    suspend fun setMinVersion(version: String): RepoOutcome<Unit> =
        adminWrite("admin_set_min_version") { put("p_version", version) }

    /** Shared body for the void admin write RPCs (schema-v11). */
    private suspend fun adminWrite(
        function: String,
        params: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit
    ): RepoOutcome<Unit> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        return try {
            client.postgrest.rpc(function, buildJsonObject(params))
            RepoOutcome.Ok(Unit)
        } catch (e: Exception) {
            RepoOutcome.Failed(adminErrorMessage(e, Str.get(R.string.admin_operation_failed)))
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
            // Same one-row-table shape as admin_overview: the reply
            // is a JSON array, so decode a list (decodeSingleOrNull
            // here silently failed on the array and the card showed
            // dashes forever).
            val row = client.postgrest.rpc("admin_storage_usage")
                .decodeList<StorageUsageRow>().firstOrNull() ?: return null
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
     * Public password proof for sensitive flows outside this file
     * (§31.4 export-and-destroy gates on it twice). Ok only when
     * the password actually verifies against the server.
     */
    suspend fun verifyLoginPassword(
        username: String,
        password: String
    ): RepoOutcome<Unit> {
        verifyPassword(username, password)?.let { return it }
        return RepoOutcome.Ok(Unit)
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
        // §59.23: the same wrong-door trap as login — a
        // pre-v1.9.1 account's mailbox lives under the legacy
        // domain, so password proof retries there on a
        // credentials refusal only (LoginFallbackLogic decides).
        val firstFailure = try {
            client.auth.signInWith(Email) {
                email = Validation.authEmail(username)
                this.password = password
            }
            null
        } catch (e: Exception) {
            e
        }
        if (firstFailure == null) return null
        val retry = com.tuxunchat.android.util.LoginFallbackLogic
            .shouldRetryWithLegacyDomain(
                NetErrorLogic.isNetworkError(firstFailure),
                rawMessage(firstFailure)
            )
        if (retry) {
            try {
                client.auth.signInWith(Email) {
                    email = Validation.authEmail(
                        username, Validation.LEGACY_AUTH_EMAIL_DOMAIN
                    )
                    this.password = password
                }
                return null
            } catch (e: Exception) {
                // Fall through to the first failure's verdict.
            }
        }
        // §59.23 addendum: the same classifier as the login page —
        // a transport failure or a 429 during password proof must
        // never read as "wrong password" either.
        val kind = com.tuxunchat.android.util.LoginErrorLogic.classify(
            NetErrorLogic.isNetworkError(firstFailure),
            rawMessage(firstFailure),
            (firstFailure as? RestException)?.statusCode ?: -1
        )
        return RepoOutcome.Failed(
            when (kind) {
                com.tuxunchat.android.util.LoginErrorLogic.Kind.CREDENTIALS ->
                    Str.get(R.string.account_password_wrong)
                com.tuxunchat.android.util.LoginErrorLogic.Kind.NETWORK ->
                    Str.get(R.string.common_network_error)
                com.tuxunchat.android.util.LoginErrorLogic.Kind.RATE_LIMITED ->
                    Str.get(R.string.auth_rate_limited)
                com.tuxunchat.android.util.LoginErrorLogic.Kind.SERVER ->
                    Str.get(R.string.auth_server_problem)
                else -> Str.get(R.string.admin_operation_failed)
            }
        )
    }

    // ---- plain-language error mapping (same shape as AuthRepository) ----

    /**
     * Error mapping for the schema-v11 admin RPCs: a missing
     * function means the server step has not run yet ("伺服器還差
     * 一步"), the RPCs' own guard messages get their own lines,
     * everything else falls back like the older admin calls.
     */
    private fun adminErrorMessage(e: Exception, fallback: String): String {
        val raw = rawMessage(e)
        return when {
            AdminLogic.isNeedsUpgrade((e as? RestException)?.error, raw) ->
                Str.get(R.string.admin_needs_upgrade)
            raw.contains("cannot deactivate yourself") ->
                Str.get(R.string.admin_users_cannot_self)
            raw.contains("user not found") ->
                Str.get(R.string.admin_users_not_found)
            raw.contains("announcement too long") ->
                Str.get(R.string.admin_announcement_too_long)
            raw.contains("maintenance message too long") ->
                Str.get(R.string.admin_maintenance_too_long)
            raw.contains("invalid version format") ->
                Str.get(R.string.admin_min_version_invalid)
            else -> errorMessage(e, fallback)
        }
    }

    private fun errorMessage(e: Exception, fallback: String): String {
        val raw = rawMessage(e)
        return when {
            raw.contains("42501") || raw.contains("permission denied") ->
                Str.get(R.string.admin_operation_failed)
            NetErrorLogic.isNetworkError(e) -> Str.get(R.string.common_network_error)
            // §74.3: generic branch keeps the error code (§73
            // status precedent) instead of swallowing it.
            (e as? RestException)?.error != null ->
                Str.get(R.string.common_failed_code, (e as? RestException)?.error ?: "")
            else -> fallback
        }
    }

    private fun rawMessage(e: Exception): String =
        ((e as? RestException)?.description ?: e.message ?: "").lowercase()

}
