package com.tuxunchat.android.data

import com.tuxunchat.android.crypto.IdentityKeyGenerator
import com.tuxunchat.android.crypto.IdentityKeyPair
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
    data class Success(val profile: Profile, val notice: String? = null) : AuthOutcome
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
 * Three-state profile lookup (audit B5): "the query failed" and
 * "there is no row" used to collapse into the same null, which made
 * login and cold start blame a healthy account for a network hiccup.
 */
sealed interface ProfileLookup {
    data class Found(val profile: Profile) : ProfileLookup
    data object NotFound : ProfileLookup
    data class Failed(val message: String) : ProfileLookup
}

/**
 * Account flows on top of Supabase Auth + the profiles table.
 *
 * Usernames map to synthetic Auth mailboxes (`name@tuxunboke.cc.cd`).
 * Registering also creates the local E2EE identity: the keypair is
 * generated on-device with libsodium, the secret key stays in the
 * Keystore-wrapped vault, and only the public key is uploaded.
 *
 * Since 1.9.2 the vault is bound to the account being registered or
 * signed in before any key material is touched (audit A1), profile
 * lookups are three-state (B5), a half-finished registration heals
 * itself instead of locking the user out (B4), and the key backup
 * lives in the owner-only profile_secrets table (B1, schema-v5).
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
            // B4: "already registered" can mean OUR OWN half-finished
            // account (sign-up landed, profile insert did not). Try
            // to sign in and finish the job instead of blaming the
            // username.
            if (isAlreadyRegistered(e)) {
                return resumeHalfFinishedRegistration(client, name, password, inviteCode)
            }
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
                // C7: a network hiccup must not send the user to the
                // backend settings — only a real "not confirmed"
                // answer earns that message.
                return AuthOutcome.Failure(
                    when {
                        isNetwork(e) -> "网络连不上，检查一下网络再试"
                        isEmailNotConfirmed(e) ->
                            "注册还差一步：服务器开着邮箱确认，这个账号暂时登不进去。" +
                                "需要先在后台把邮箱确认关掉，再回来登录。"
                        else -> "注册没完成，稍后再试一次"
                    }
                )
            }
        }
        val id = uid ?: return AuthOutcome.Failure("注册没成功，稍后再试一次")
        return finishRegistration(client, id, name, inviteCode, resumed = false)
    }

    /**
     * B4 recovery path: the auth account exists but registration
     * never finished. With the right password we sign in, and if the
     * profile row is really missing we simply complete registration.
     * A profile that DOES exist means the name is genuinely taken.
     */
    private suspend fun resumeHalfFinishedRegistration(
        client: io.github.jan.supabase.SupabaseClient,
        name: String,
        password: String,
        inviteCode: String?
    ): AuthOutcome {
        try {
            client.auth.signInWith(Email) {
                email = Validation.authEmail(name)
                this.password = password
            }
        } catch (e: Exception) {
            return AuthOutcome.Failure(
                when {
                    isNetwork(e) -> "网络连不上，检查一下网络再试"
                    rawMessage(e).contains("invalid") && rawMessage(e).contains("credential") ->
                        "这个用户名已经被注册了，换一个试试"
                    else -> registerErrorMessage(e)
                }
            )
        }
        val uid = client.auth.currentUserOrNull()?.id
            ?: return AuthOutcome.Failure("注册没成功，稍后再试一次")
        vault.bindAccount(uid)
        return when (val lookup = fetchProfileOutcome(uid)) {
            is ProfileLookup.Found ->
                AuthOutcome.Failure("这个用户名已经被注册了，换一个试试")
            is ProfileLookup.Failed -> AuthOutcome.Failure(lookup.message)
            ProfileLookup.NotFound ->
                finishRegistration(client, uid, name, inviteCode, resumed = true)
        }
    }

    /**
     * Steps 2–4 of registration, shared by the fresh path and the
     * B4 resume path: identity keys (reused when resuming — the
     * half-finished attempt may already have stored a pair), the
     * profile row, and the optional invite-code redemption.
     */
    private suspend fun finishRegistration(
        client: io.github.jan.supabase.SupabaseClient,
        uid: String,
        name: String,
        inviteCode: String?,
        resumed: Boolean
    ): AuthOutcome {
        vault.bindAccount(uid)
        val keyPair = if (resumed) {
            vault.loadKeyPair() ?: generateAndStore()
        } else {
            generateAndStore()
        } ?: return AuthOutcome.Failure("加密密钥生成失败，重启应用再试一次")
        val profile = Profile(
            id = uid,
            username = name,
            displayName = name,
            publicKey = keyPair.publicKeyBase64
        )
        try {
            client.from("profiles").insert(
                ProfileInsert(
                    id = uid,
                    username = name,
                    displayName = name,
                    publicKey = keyPair.publicKeyBase64
                )
            )
        } catch (e: Exception) {
            return AuthOutcome.Failure(registerErrorMessage(e))
        }
        // Optional invite code redemption activates the account. A
        // code the server simply refuses (wrong / already used) is a
        // normal outcome the activation page explains; an EXCEPTION
        // (function missing, grants missing) used to vanish silently
        // (audit C6) — carry its reason along as a notice instead.
        val code = inviteCode?.let { Validation.normalizeInviteCode(it) }.orEmpty()
        if (code.isNotEmpty()) {
            redeemInviteCode(code)
        }
        val notice = if (code.isNotEmpty() && !lastRedeemOk && lastRedeemError != null) {
            "邀请码这次没核销成功：$lastRedeemError。激活页可以重新输入一次。"
        } else {
            null
        }
        val fresh = fetchProfile(uid)
        return AuthOutcome.Success(
            fresh ?: profile.copy(activated = code.isNotEmpty() && lastRedeemOk),
            notice
        )
    }

    private fun generateAndStore(): IdentityKeyPair? = try {
        identityKeys.generate().also { vault.store(it) }
    } catch (e: Exception) {
        null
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
        // A1: from here on, every key/store operation belongs to
        // THIS account, never to whoever used the phone before.
        vault.bindAccount(uid)
        val profile = when (val lookup = fetchProfileOutcome(uid)) {
            is ProfileLookup.Found -> lookup.profile
            is ProfileLookup.Failed -> return AuthOutcome.Failure(lookup.message)
            ProfileLookup.NotFound -> {
                // B4: an auth account without a profile row is a
                // registration that died halfway. Complete it here
                // instead of sending the user to a nonexistent admin.
                return finishRegistration(client, uid, name, inviteCode = null, resumed = true)
            }
        }
        // New device / reinstall with a server-side key backup: do NOT
        // mint a fresh key here — that would orphan every old message.
        // The UI runs the recovery flow first.
        if (RecoveryLogic.needsRecovery(vault.hasIdentity(), profile.keyBackup)) {
            return AuthOutcome.NeedsRecovery(profile)
        }
        // C3: a local identity that disagrees with the profile's
        // public key must not sail on silently — both directions of
        // the conversation would fail to decrypt with no hint why.
        if (!ensureLocalIdentity(profile)) {
            return AuthOutcome.NeedsRecovery(profile)
        }
        return AuthOutcome.Success(fetchProfile(uid) ?: profile)
    }

    /** True when [profile]'s account should go through key recovery on this device. */
    fun recoveryNeeded(profile: Profile): Boolean =
        RecoveryLogic.needsRecovery(vault.hasIdentity(), profile.keyBackup)

    /**
     * True when this device holds an identity whose public key is
     * NOT the one [profile] advertises (audit C3) — e.g. this phone
     * still carries the old key after a new key was adopted on
     * another device. The gate routes that case to recovery too.
     */
    fun identityMismatch(profile: Profile): Boolean {
        if (!vault.hasIdentity() || profile.publicKey.isBlank()) return false
        val local = vault.publicKeyBase64() ?: return false
        return local != profile.publicKey
    }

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
     * Uploads the recovery-password backup blob to the owner-only
     * profile_secrets table (schema-v5, audit B1). False when the
     * server has not run schema-v5 yet or the network failed — the
     * local copy in the vault still stands, so callers treat this as
     * best-effort and say so in the UI.
     */
    suspend fun uploadKeyBackup(blob: String): Boolean {
        val client = Backend.client ?: return false
        val uid = client.auth.currentUserOrNull()?.id ?: return false
        return try {
            client.from("profile_secrets").upsert(
                ProfileSecret(userId = uid, keyBackup = blob)
            )
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Makes sure this device holds an identity and the profile knows
     * its public key. Returns false on a key mismatch (audit C3):
     * the device holds SOME identity, the profile advertises a
     * different public key, and neither side can decrypt the other.
     */
    private suspend fun ensureLocalIdentity(profile: Profile): Boolean {
        val client = Backend.client ?: return true
        val hasLocal = vault.hasIdentity()
        val localPublic = if (hasLocal) vault.publicKeyBase64() else null
        return when (RecoveryLogic.identityDecision(hasLocal, localPublic, profile.publicKey)) {
            RecoveryLogic.IdentityDecision.GENERATE_AND_PUBLISH -> {
                val keyPair = try {
                    identityKeys.generate()
                } catch (e: Exception) {
                    return true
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
                true
            }
            RecoveryLogic.IdentityDecision.PUBLISH_LOCAL -> {
                val pub = localPublic ?: return true
                runCatching {
                    client.from("profiles").update({
                        set("public_key", pub)
                    }) {
                        filter { eq("id", profile.id) }
                    }
                }
                true
            }
            RecoveryLogic.IdentityDecision.CONSISTENT -> true
            RecoveryLogic.IdentityDecision.MISMATCH -> false
        }
    }

    private var lastRedeemOk: Boolean = false

    /** Why the last redemption threw (audit C6); null for a plain refusal. */
    private var lastRedeemError: String? = null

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
            lastRedeemError = null
            ok
        } catch (e: Exception) {
            lastRedeemOk = false
            lastRedeemError = redeemErrorMessage(e)
            false
        }
    }

    /** Three-state profile lookup (audit B5); see [ProfileLookup]. */
    suspend fun fetchProfileOutcome(userId: String): ProfileLookup {
        val client = Backend.client
            ?: return ProfileLookup.Failed("服务器还没配置好，暂时用不了")
        return try {
            val row = client.from("profiles").select {
                filter { eq("id", userId) }
            }.decodeSingleOrNull<Profile>()
            if (row == null) {
                ProfileLookup.NotFound
            } else {
                ProfileLookup.Found(withOwnSecret(client, row))
            }
        } catch (e: Exception) {
            ProfileLookup.Failed(profileErrorMessage(e))
        }
    }

    /**
     * Fills in MY OWN key backup from profile_secrets (audit B1).
     * Other people's profiles never carry a backup — the column no
     * longer exists on profiles, and the secrets table is owner-only.
     * A missing table (schema-v5 not run yet) just means "no backup".
     */
    private suspend fun withOwnSecret(
        client: io.github.jan.supabase.SupabaseClient,
        profile: Profile
    ): Profile {
        val me = client.auth.currentUserOrNull()?.id ?: return profile
        if (profile.id != me || profile.keyBackup != null) return profile
        return try {
            val secret = client.from("profile_secrets").select {
                filter { eq("user_id", profile.id) }
            }.decodeSingleOrNull<ProfileSecret>()
            if (secret == null) profile else profile.copy(keyBackup = secret.keyBackup)
        } catch (e: Exception) {
            profile
        }
    }

    suspend fun fetchProfile(userId: String): Profile? =
        (fetchProfileOutcome(userId) as? ProfileLookup.Found)?.profile

    suspend fun currentProfile(): Profile? {
        val client = Backend.client ?: return null
        val uid = client.auth.currentUserOrNull()?.id ?: return null
        return fetchProfile(uid)
    }

    /** Cold-start variant of [currentProfile] that keeps the error state (B5). */
    suspend fun currentProfileOutcome(): ProfileLookup {
        val client = Backend.client
            ?: return ProfileLookup.Failed("服务器还没配置好，暂时用不了")
        val uid = client.auth.currentUserOrNull()?.id
            ?: return ProfileLookup.NotFound
        return fetchProfileOutcome(uid)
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

    private fun isAlreadyRegistered(e: Exception): Boolean {
        val raw = rawMessage(e)
        return raw.contains("already registered") || raw.contains("already exists") ||
            raw.contains("user_already_exists")
    }

    private fun isEmailNotConfirmed(e: Exception): Boolean {
        val raw = rawMessage(e)
        return raw.contains("email_not_confirmed") || raw.contains("email not confirmed") ||
            raw.contains("not confirmed")
    }

    private fun registerErrorMessage(e: Exception): String {
        val raw = rawMessage(e)
        return when {
            raw.contains("already registered") || raw.contains("already exists") ||
                raw.contains("duplicate") || raw.contains("unique") ->
                "这个用户名已经被注册了，换一个试试"
            raw.contains("42501") || raw.contains("permission denied") ->
                "服务器还差一个授权补丁没跑，请联系管理员"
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
            raw.contains("42501") || raw.contains("permission denied") ->
                "服务器还差一个授权补丁没跑，请联系管理员"
            isNetwork(e) -> "网络连不上，检查一下网络再试"
            else -> "登录没成功，稍后再试一次"
        }
    }

    /** Why a profile query failed, in plain language (B5 + C4). */
    private fun profileErrorMessage(e: Exception): String {
        val raw = rawMessage(e)
        return when {
            raw.contains("42501") || raw.contains("permission denied") ->
                "服务器还差一个授权补丁没跑，请联系管理员"
            isNetwork(e) -> "网络连不上，检查一下网络再试"
            else -> "账号资料没加载出来，可能是服务器问题，稍后再试"
        }
    }

    /** Why an invite-code redemption threw, in plain language (C6 + C4). */
    private fun redeemErrorMessage(e: Exception): String {
        val raw = rawMessage(e)
        return when {
            raw.contains("42501") || raw.contains("permission denied") ->
                "服务器还差一个授权补丁没跑"
            raw.contains("pgrst202") || raw.contains("could not find the function") ||
                raw.contains("404") ->
                "服务器还没配好核销功能"
            isNetwork(e) -> "网络连不上"
            else -> "服务器那边出了点问题"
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
