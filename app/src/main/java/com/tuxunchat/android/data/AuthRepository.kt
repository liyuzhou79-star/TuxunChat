package com.tuxunchat.android.data

import com.tuxunchat.android.crypto.IdentityKeyGenerator
import com.tuxunchat.android.crypto.KeyRecoveryFactory
import com.tuxunchat.android.crypto.KeyVault
import com.tuxunchat.android.crypto.RecoveryLogic
import com.tuxunchat.android.util.Validation
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed interface AuthOutcome {
    data class Success(val profile: Profile) : AuthOutcome
    data class Failure(val message: String) : AuthOutcome
    data object ServerNotConfigured : AuthOutcome

    /**
     * Signed in, but this device holds no identity while the server
     * profile carries a key backup: the UI must offer recovery
     * (restore with the recovery password, or knowingly mint a new
     * key) before entering the main UI.
     */
    data class NeedsRecovery(val profile: Profile) : AuthOutcome
}

/**
 * Account flows on top of Supabase Auth + the profiles table.
 *
 * Usernames map to synthetic Auth mailboxes (`name@tuxunboke.cc.cd`).
 * Registering also creates the local E2EE identity: the keypair is
 * generated on-device with libsodium, the secret key stays in the
 * Keystore-wrapped vault, and only the public key is uploaded.
 */
class AuthRepository(
    private val identityKeys: IdentityKeyGenerator,
    private val vault: KeyVault
) {

    suspend fun register(
        username: String,
        password: String,
        inviteCode: String?
    ): AuthOutcome {
        val client = Backend.client ?: return AuthOutcome.ServerNotConfigured
        val name = username.trim()
        // 1) Auth account.
        val userId = try {
            val info = client.auth.signUpWith(Email) {
                email = Validation.authEmail(name)
                this.password = password
            }
            info?.id ?: client.auth.currentUserOrNull()?.id
        } catch (e: Exception) {
            return AuthOutcome.Failure(registerErrorMessage(e))
        }
        // Email confirmation switched on at the server means sign-up
        // returns no session; try signing in right away before giving up.
        var uid = userId
        if (client.auth.currentSessionOrNull() == null) {
            try {
                client.auth.signInWith(Email) {
                    email = Validation.authEmail(name)
                    this.password = password
                }
                uid = client.auth.currentUserOrNull()?.id ?: uid
            } catch (e: Exception) {
                return AuthOutcome.Failure(
                    "注册还差一步：服务器开着邮箱确认，这个账号暂时登不进去。" +
                        "需要先在后台把邮箱确认关掉，再回来登录。"
                )
            }
        }
        val id = uid ?: return AuthOutcome.Failure("注册没成功，稍后再试一次")
        // 2) Identity keys, generated locally; secret never leaves the vault.
        val keyPair = try {
            identityKeys.generate()
        } catch (e: Exception) {
            return AuthOutcome.Failure("加密密钥生成失败，重启应用再试一次")
        }
        vault.store(keyPair)
        // 3) Profile row carrying the public key. The insert body is a
        // dedicated DTO so it never mentions key_backup (that column
        // only exists after schema-v2 runs).
        val profile = Profile(
            id = id,
            username = name,
            displayName = name,
            publicKey = keyPair.publicKeyBase64
        )
        try {
            client.from("profiles").insert(
                ProfileInsert(
                    id = id,
                    username = name,
                    displayName = name,
                    publicKey = keyPair.publicKeyBase64
                )
            )
        } catch (e: Exception) {
            return AuthOutcome.Failure(registerErrorMessage(e))
        }
        // 4) Optional invite code redemption activates the account.
        val code = inviteCode?.let { Validation.normalizeInviteCode(it) }.orEmpty()
        if (code.isNotEmpty()) {
            redeemInviteCode(code)
        }
        val fresh = fetchProfile(id)
        return AuthOutcome.Success(fresh ?: profile.copy(activated = code.isNotEmpty() && lastRedeemOk))
    }

    suspend fun login(username: String, password: String): AuthOutcome {
        val client = Backend.client ?: return AuthOutcome.ServerNotConfigured
        val name = username.trim()
        try {
            client.auth.signInWith(Email) {
                email = Validation.authEmail(name)
                this.password = password
            }
        } catch (e: Exception) {
            return AuthOutcome.Failure(loginErrorMessage(e))
        }
        val uid = client.auth.currentUserOrNull()?.id
            ?: return AuthOutcome.Failure("登录没成功，稍后再试一次")
        val profile = fetchProfile(uid)
            ?: return AuthOutcome.Failure("没找到这个账号的资料，可能注册没走完，联系管理员看看")
        // New device / reinstall with a server-side key backup: do NOT
        // mint a fresh key here — that would orphan every old message.
        // The UI runs the recovery flow first.
        if (RecoveryLogic.needsRecovery(vault.hasIdentity(), profile.keyBackup)) {
            return AuthOutcome.NeedsRecovery(profile)
        }
        ensureLocalIdentity(profile)
        return AuthOutcome.Success(fetchProfile(uid) ?: profile)
    }

    /** True when [profile]'s account should go through key recovery on this device. */
    fun recoveryNeeded(profile: Profile): Boolean =
        RecoveryLogic.needsRecovery(vault.hasIdentity(), profile.keyBackup)

    /**
     * Tries to restore the original identity from the server backup
     * with [recoveryPassword]. On success the restored keypair is in
     * the vault (public key unchanged, history decryptable again) and
     * the blob is mirrored locally. False = wrong password or the
     * backup does not belong to this account's public key.
     */
    suspend fun tryRestoreFromBackup(profile: Profile, recoveryPassword: String): Boolean {
        val blob = profile.keyBackup?.takeIf { it.isNotBlank() } ?: return false
        val pair = try {
            KeyRecoveryFactory.create().restore(blob, recoveryPassword, profile.publicKey)
        } catch (e: Exception) {
            null
        } ?: return false
        vault.store(pair)
        vault.saveBackupBlob(blob)
        return true
    }

    /**
     * Knowingly abandons the backed-up identity and mints a new one
     * (the recovery page's escape hatch, behind a plain warning: old
     * messages will no longer decrypt on any device).
     */
    suspend fun adoptNewIdentity(profile: Profile): AuthOutcome {
        val client = Backend.client ?: return AuthOutcome.ServerNotConfigured
        val keyPair = try {
            identityKeys.generate()
        } catch (e: Exception) {
            return AuthOutcome.Failure("加密密钥生成失败，重启应用再试一次")
        }
        vault.store(keyPair)
        return try {
            client.from("profiles").update({
                set("public_key", keyPair.publicKeyBase64)
            }) {
                filter { eq("id", profile.id) }
            }
            AuthOutcome.Success(profile.copy(publicKey = keyPair.publicKeyBase64))
        } catch (e: Exception) {
            AuthOutcome.Failure("新密钥没能同步到服务器，检查网络再试一次")
        }
    }

    /**
     * Uploads the recovery-password backup blob to profiles.key_backup.
     * False when the server has no such column yet (schema-v2 not run)
     * or the network failed — the local copy in the vault still stands,
     * so callers treat this as best-effort and say so in the UI.
     */
    suspend fun uploadKeyBackup(blob: String): Boolean {
        val client = Backend.client ?: return false
        val uid = client.auth.currentUserOrNull()?.id ?: return false
        return try {
            client.from("profiles").update({
                set("key_backup", blob)
            }) {
                filter { eq("id", uid) }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Makes sure this device holds an identity and the profile knows its public key. */
    private suspend fun ensureLocalIdentity(profile: Profile) {
        val client = Backend.client ?: return
        if (!vault.hasIdentity()) {
            val keyPair = try {
                identityKeys.generate()
            } catch (e: Exception) {
                return
            }
            vault.store(keyPair)
            if (profile.publicKey != keyPair.publicKeyBase64) {
                runCatching {
                    client.from("profiles").update({
                        set("public_key", keyPair.publicKeyBase64)
                    }) {
                        filter { eq("id", profile.id) }
                    }
                }
            }
        } else if (profile.publicKey.isBlank()) {
            val localPublic = vault.publicKeyBase64() ?: return
            runCatching {
                client.from("profiles").update({
                    set("public_key", localPublic)
                }) {
                    filter { eq("id", profile.id) }
                }
            }
        }
    }

    private var lastRedeemOk: Boolean = false

    /** Redeems an invite code through the RPC; true when the account got activated. */
    suspend fun redeemInviteCode(code: String): Boolean {
        val client = Backend.client ?: return false
        val normalized = Validation.normalizeInviteCode(code)
        if (normalized.isEmpty()) return false
        return try {
            val result = client.postgrest.rpc(
                "redeem_invite_code",
                buildJsonObject { put("p_code", normalized) }
            )
            val ok = result.decodeAsOrNull<Boolean>()
                ?: result.data.trim().trim('"') == "true"
            lastRedeemOk = ok
            ok
        } catch (e: Exception) {
            lastRedeemOk = false
            false
        }
    }

    suspend fun fetchProfile(userId: String): Profile? {
        val client = Backend.client ?: return null
        return try {
            client.from("profiles").select {
                filter { eq("id", userId) }
            }.decodeSingleOrNull<Profile>()
        } catch (e: Exception) {
            null
        }
    }

    suspend fun currentProfile(): Profile? {
        val client = Backend.client ?: return null
        val uid = client.auth.currentUserOrNull()?.id ?: return null
        return fetchProfile(uid)
    }

    fun hasSession(): Boolean =
        Backend.client?.auth?.currentSessionOrNull() != null

    suspend fun signOut() {
        try {
            Backend.client?.auth?.signOut()
        } catch (e: Exception) {
            // Signing out locally is enough for the UI to return to auth.
        }
    }

    // ---- plain-language error mapping ----

    private fun registerErrorMessage(e: Exception): String {
        val raw = rawMessage(e)
        return when {
            raw.contains("already registered") || raw.contains("already exists") ||
                raw.contains("duplicate") || raw.contains("unique") ->
                "这个用户名已经被注册了，换一个试试"
            raw.contains("over_email_send_rate_limit") || raw.contains("rate limit") ->
                "注册太频繁，服务器的发信额度用完了，等一小时再试"
            raw.contains("email_address_invalid") ->
                "服务器不认这个账号邮箱（应用配置问题），请联系管理员"
            raw.contains("email") && raw.contains("invalid") ->
                "用户名里有不能用的字符，换一个试试"
            isNetwork(e) -> "网络连不上，检查一下网络再试"
            else -> "注册没成功，稍后再试一次"
        }
    }

    private fun loginErrorMessage(e: Exception): String {
        val raw = rawMessage(e)
        return when {
            raw.contains("invalid login credentials") || raw.contains("invalid credentials") ->
                "用户名或密码不对，再检查一下"
            raw.contains("email not confirmed") ->
                "这个账号还没完成确认，暂时登不进去，联系管理员看看"
            isNetwork(e) -> "网络连不上，检查一下网络再试"
            else -> "登录没成功，稍后再试一次"
        }
    }

    private fun rawMessage(e: Exception): String {
        val base = (e as? RestException)?.description ?: e.message ?: ""
        // Auth errors also carry a stable error code (e.g.
        // email_address_invalid, over_email_send_rate_limit); the
        // human-readable description alone does not always contain it,
        // so append it for the matchers above.
        val code = (e as? AuthRestException)?.errorCode?.value.orEmpty()
        return "$base $code".lowercase()
    }

    private fun isNetwork(e: Exception): Boolean {
        if (e is java.io.IOException) return true
        val raw = rawMessage(e)
        return raw.contains("unable to resolve host") || raw.contains("timeout") ||
            raw.contains("connection") || raw.contains("network")
    }
}
