package com.tuxunchat.android.data

import com.tuxunchat.android.crypto.IdentityKeyGenerator
import com.tuxunchat.android.R
import com.tuxunchat.android.util.Str
import com.tuxunchat.android.crypto.IdentityKeyPair
import com.tuxunchat.android.crypto.KeyBackupList
import com.tuxunchat.android.crypto.KeyRecoveryFactory
import com.tuxunchat.android.crypto.KeyVault
import com.tuxunchat.android.crypto.RecoveryLogic
import com.tuxunchat.android.util.Validation
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.user.UserSession
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * One account remembered on this device for one-tap switching
 * (design card §17.2). [sessionJson] is the serialized Supabase
 * session — the reusable login. It never leaves the device, and
 * removing the account deletes it together with the account's
 * local data (see [AuthRepository.removeSavedAccount]).
 */
@Serializable
data class SavedAccount(
    val uid: String,
    val username: String,
    val displayName: String,
    val avatarPath: String? = null,
    /** True once a switch attempt found the stored session dead. */
    val expired: Boolean = false,
    val sessionJson: String = ""
)

/** Outcome of an account switch (design card §17.2). */
sealed interface SwitchResult {
    data class Ok(val profile: Profile) : SwitchResult
    data class Failed(val message: String) : SwitchResult
}

sealed interface AuthOutcome {
    /**
     * [skipBackup] marks a resumed registration whose profile row
     * already existed (§24.1): the account was created by an earlier
     * interrupted attempt, so the UI routes it like a login instead
     * of running the fresh-registration backup step again.
     */
    data class Success(
        val profile: Profile,
        val notice: String? = null,
        val skipBackup: Boolean = false
    ) : AuthOutcome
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
 * Outcome of resolving a typed login identifier (username or
 * TChatID) to the account's real username via the schema-v9
 * `resolve_login_id` RPC (§24.2). [Unavailable] means the resolver
 * could not answer at all (schema-v9 not run yet, or the call
 * failed) — login then falls back to treating the input as the
 * username, exactly the pre-v9 behaviour.
 */
sealed interface LoginResolution {
    data class Found(val username: String) : LoginResolution
    data object NotFound : LoginResolution
    data object Unavailable : LoginResolution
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
    private val vault: KeyVault,
    private val registryFile: File? = null
) {

    /**
     * §51 F2: fired when the saved-accounts registry was found
     * undecodable and preserved as evidence. This class holds no
     * Context, so the app wires the recovery-notice record here.
     */
    var onRegistryRecovered: (() -> Unit)? = null

    /**
     * Unified profile cache (§120), wired by the app; null until
     * then, and every read below falls back to the direct fetch.
     * The cache never holds key material: a row is stored with
     * its keyBackup stripped (see ProfileCache), so flows that
     * need the backup always read live via [forceRefresh].
     */
    var profileCache: ProfileCache? = null

    suspend fun register(
        username: String,
        password: String,
        inviteCode: String?,
        requestedTChatId: String? = null,
        // §59.22: the user-facing nickname. The [username] param is
        // the internal derived key (from the TChatID) and is never
        // shown to the user; the profile's display name comes from
        // here instead of defaulting to it.
        displayName: String? = null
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
                return resumeHalfFinishedRegistration(
                    client, name, password, inviteCode, requestedTChatId, displayName
                )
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
                        NetErrorLogic.isNetworkError(e) -> Str.get(R.string.common_network_error)
                        isEmailNotConfirmed(e) ->
                            Str.get(R.string.auth_register_email_confirm)
                        else -> Str.get(R.string.auth_register_incomplete)
                    }
                )
            }
        }
        val id = uid ?: return AuthOutcome.Failure(Str.get(R.string.auth_register_failed))
        return finishRegistration(
            client, id, name, inviteCode, resumed = false,
            requestedTChatId = requestedTChatId, displayName = displayName
        )
    }

    /**
     * B4 recovery path: the auth account exists but registration
     * never finished. With the right password we sign in, and if the
     * profile row is really missing we simply complete registration.
     * Since §24.1 a profile that DOES exist is treated as our own
     * interrupted registration too (the password just proved
     * ownership) and routed like a login; only a WRONG password
     * still earns the "already registered" answer.
     */
    private suspend fun resumeHalfFinishedRegistration(
        client: io.github.jan.supabase.SupabaseClient,
        name: String,
        password: String,
        inviteCode: String?,
        requestedTChatId: String? = null,
        displayName: String? = null
    ): AuthOutcome {
        try {
            client.auth.signInWith(Email) {
                email = Validation.authEmail(name)
                this.password = password
            }
        } catch (e: Exception) {
            return AuthOutcome.Failure(
                when {
                    NetErrorLogic.isNetworkError(e) -> Str.get(R.string.common_network_error)
                    rawMessage(e).contains("invalid") && rawMessage(e).contains("credential") ->
                        Str.get(R.string.auth_username_taken)
                    else -> registerErrorMessage(e)
                }
            )
        }
        val uid = client.auth.currentUserOrNull()?.id
            ?: return AuthOutcome.Failure(Str.get(R.string.auth_register_failed))
        vault.bindAccount(uid)
        return when (val lookup = fetchProfileOutcome(uid, forceRefresh = true)) {
            is ProfileLookup.Found -> {
                // §24.1: the password just signed in successfully, so
                // an existing profile row is OUR OWN interrupted
                // registration (account created, flow never finished)
                // — not a stranger's name. Route it exactly like a
                // login and skip the fresh-registration backup step;
                // the gate then sends an unactivated profile to the
                // activation page, which is the FIRST time a code is
                // asked for on this path.
                val profile = lookup.profile
                if (RecoveryLogic.needsRecovery(vault.hasIdentity(), profile.keyBackup)) {
                    AuthOutcome.NeedsRecovery(profile)
                } else {
                    when (ensureLocalIdentity(profile)) {
                        EnsureResult.OK ->
                            AuthOutcome.Success(profile, skipBackup = true)
                        EnsureResult.RECOVERY -> AuthOutcome.NeedsRecovery(profile)
                        EnsureResult.PUBLISH_FAILED -> AuthOutcome.Failure(
                            Str.get(R.string.auth_key_sync_failed)
                        )
                    }
                }
            }
            is ProfileLookup.Failed -> AuthOutcome.Failure(lookup.message)
            ProfileLookup.NotFound ->
                finishRegistration(
                    client, uid, name, inviteCode, resumed = true,
                    requestedTChatId = requestedTChatId, displayName = displayName
                )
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
        resumed: Boolean,
        requestedTChatId: String? = null,
        displayName: String? = null
    ): AuthOutcome {
        vault.bindAccount(uid)
        val keyPair = if (resumed) {
            vault.loadKeyPair() ?: generateAndStore()
        } else {
            generateAndStore()
        } ?: return AuthOutcome.Failure(Str.get(R.string.auth_keygen_failed))
        // The account's starting TChatID (§21.2): the ID typed on
        // the form when valid, else the username when IT fits the
        // shape, else nothing (the column stays NULL = "not set").
        val initialTChatId =
            com.tuxunchat.android.util.TChatIdRules.initialTChatId(
                requestedTChatId, name
            )
        // §59.22: the shown name is the nickname the user typed;
        // the internal key only fills it for legacy callers that
        // pass no nickname.
        val shownName = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: name
        val profile = Profile(
            id = uid,
            username = name,
            displayName = shownName,
            publicKey = keyPair.publicKeyBase64,
            tchatId = initialTChatId
        )
        try {
            client.from("profiles").insert(
                ProfileInsert(
                    id = uid,
                    username = name,
                    displayName = shownName,
                    publicKey = keyPair.publicKeyBase64
                )
            )
        } catch (e: Exception) {
            return AuthOutcome.Failure(registerErrorMessage(e))
        }
        // TChatID starting value (§21.2): written ONLY when a valid
        // initial value exists. Never write unconditionally — the
        // server format constraint hard-rejects values outside the
        // shape (23514), and a username that does not fit must
        // leave the column NULL instead. Best-effort: on a server
        // without schema-v6 the column does not exist and this
        // quietly does nothing.
        if (initialTChatId != null) {
            runCatching {
                client.from("profiles").update({
                    set("tchat_id", initialTChatId)
                }) {
                    filter { eq("id", uid) }
                }
            }
        }
        // Optional invite code redemption activates the account. A
        // code the server simply refuses (wrong / already used) is a
        // normal outcome the activation page explains; an EXCEPTION
        // (function missing, grants missing) used to vanish silently
        // (audit C6) — carry its reason along as a notice instead.
        val code = inviteCode?.let { Validation.normalizeInviteCode(it) }.orEmpty()
        val redeemed = code.isNotEmpty() && redeemInviteCode(code)
        val notice = if (code.isNotEmpty() && !redeemed && lastRedeemError != null) {
            Str.get(R.string.auth_redeem_failed_arg, lastRedeemError.orEmpty())
        } else {
            null
        }
        // §24.1: the redemption result is AUTHORITATIVE inside this
        // flow. The profile re-read below can lag behind the RPC's
        // own update (separate request, read-after-write), and an
        // unactivated re-read used to bounce an already-activated
        // user onto the activation page, where the same code —
        // already consumed — necessarily failed as "already used".
        // The code is collected exactly once, here; its outcome
        // travels with the returned profile.
        val fresh = fetchProfile(uid, forceRefresh = true)
        val base = fresh ?: profile
        return AuthOutcome.Success(
            base.copy(activated = base.activated || redeemed),
            notice
        )
    }

    private fun generateAndStore(): IdentityKeyPair? = try {
        identityKeys.generate().also {
            vault.store(it)
            // §74.9: freshly generated on this device — stamp the
            // birth so pre-existing messages are never misblamed.
            vault.markKeyBornNow()
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Resolves a typed login identifier to the real username via
     * the schema-v9 RPC (§24.2). Called on EVERY login — the mapping
     * is never cached on the device, so a TChatID changed a second
     * ago signs in with its new value. The function only ever
     * returns the username column; profiles itself stays behind RLS
     * for signed-out callers.
     */
    suspend fun resolveLoginId(normalizedId: String): LoginResolution {
        val client = Backend.client ?: return LoginResolution.Unavailable
        if (normalizedId.isEmpty()) return LoginResolution.NotFound
        return try {
            val result = client.postgrest.rpc(
                "resolve_login_id",
                buildJsonObject { put("p_id", normalizedId) }
            )
            val body = result.data.trim()
            if (body.isEmpty() || body == "null") {
                LoginResolution.NotFound
            } else {
                val username = result.decodeAsOrNull<String>()
                    ?: body.trim('"')
                if (username.isBlank()) {
                    LoginResolution.NotFound
                } else {
                    LoginResolution.Found(username)
                }
            }
        } catch (e: Exception) {
            // Function missing (schema-v9 not run), network down —
            // the caller degrades to the pre-v9 username-only path
            // instead of locking everyone out.
            LoginResolution.Unavailable
        }
    }

    suspend fun login(username: String, password: String): AuthOutcome {
        val client = Backend.client ?: return AuthOutcome.ServerNotConfigured
        // §24.2 chain: normalise → resolve live against the database
        // (username OR TChatID) → sign in with the synthetic mailbox
        // of the REAL username. An identifier that resolves to
        // nothing earns exactly the wrong-password message — never a
        // distinct "no such ID" answer that would let anyone probe
        // which IDs exist.
        val typed = com.tuxunchat.android.util.LoginIdRules.normalize(username)
        val name = when (val resolution = resolveLoginId(typed)) {
            is LoginResolution.Found -> resolution.username
            LoginResolution.NotFound ->
                return AuthOutcome.Failure(Str.get(R.string.auth_credentials_wrong))
            LoginResolution.Unavailable -> typed
        }
        // §59.23: accounts registered before v1.9.1 live under the
        // LEGACY mailbox domain — their email never moved when the
        // domain constant changed, so the current-domain door does
        // not exist for them and every correct password reads as
        // "invalid credentials". On exactly that refusal (never on
        // a network or other failure) retry once under the legacy
        // domain; success there is the account's real door. If the
        // legacy door also refuses, the FIRST failure's message is
        // what the user reads — the retry never leaks its shape.
        val firstFailure = try {
            client.auth.signInWith(Email) {
                email = Validation.authEmail(name)
                this.password = password
            }
            null
        } catch (e: Exception) {
            e
        }
        if (firstFailure != null) {
            val retry = com.tuxunchat.android.util.LoginFallbackLogic
                .shouldRetryWithLegacyDomain(
                    NetErrorLogic.isNetworkError(firstFailure),
                    rawMessage(firstFailure)
                )
            if (!retry) {
                return AuthOutcome.Failure(loginErrorMessage(firstFailure))
            }
            try {
                client.auth.signInWith(Email) {
                    email = Validation.authEmail(
                        name, Validation.LEGACY_AUTH_EMAIL_DOMAIN
                    )
                    this.password = password
                }
            } catch (e: Exception) {
                return AuthOutcome.Failure(loginErrorMessage(firstFailure))
            }
        }
        val uid = client.auth.currentUserOrNull()?.id
            ?: return AuthOutcome.Failure(Str.get(R.string.auth_login_failed))
        // A1: from here on, every key/store operation belongs to
        // THIS account, never to whoever used the phone before.
        vault.bindAccount(uid)
        val profile = when (val lookup = fetchProfileOutcome(uid, forceRefresh = true)) {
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
        when (ensureLocalIdentity(profile)) {
            EnsureResult.OK -> Unit
            EnsureResult.RECOVERY -> return AuthOutcome.NeedsRecovery(profile)
            EnsureResult.PUBLISH_FAILED -> return AuthOutcome.Failure(
                Str.get(R.string.auth_key_sync_failed)
            )
        }
        val settledLogin = fetchProfile(uid, forceRefresh = true) ?: profile
        // §75.10 migration: mint the account code for the existing
        // key, best-effort and off the login path.
        sessionScope.launch { runCatching { ensureAccountCode(settledLogin) } }
        return AuthOutcome.Success(settledLogin)
    }

    /** True when [profile]'s account should go through key recovery on this device. */
    fun recoveryNeeded(profile: Profile): Boolean =
        RecoveryLogic.needsRecovery(vault.hasIdentity(), profile.keyBackup) ||
            // §74.9: no local key at all, yet the account already
            // advertises a public key — the same shape login now
            // routes to recovery (e.g. the vault file was lost
            // while a session survived). Never sail on keyless.
            (!vault.hasIdentity() && profile.publicKey.isNotBlank())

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
        // §75.10: the column may now hold the TCKL1 list form; the
        // legacy password only ever opens the metadata-less legacy
        // entry (a bare pre-v2.3.18 blob). Code-sealed entries are
        // for restoreWithCode, never for this path.
        val raw = profile.keyBackup?.takeIf { it.isNotBlank() } ?: return false
        val legacyBlob = if (KeyBackupList.isListForm(raw)) {
            KeyBackupList.parse(raw).firstOrNull { it.pub == null }?.blob
        } else {
            raw
        } ?: return false
        val pair = try {
            KeyRecoveryFactory.create().restore(legacyBlob, recoveryPassword, profile.publicKey)
        } catch (e: Exception) {
            null
        } ?: return false
        vault.store(pair)
        // §74.9: a restored pair is the account's ORIGINAL key —
        // its birth stamp is 0, so old messages are never blamed
        // on "this device changed keys".
        vault.markKeyBornOriginal()
        vault.saveBackupBlob(raw)
        return true
    }

    // ---- §75: the 32-digit account code ----

    /** What restoring one account code did (design card §75.1/§75.3). */
    sealed interface CodeRestoreResult {
        /** The code's key is the account's current key; it is now this device's identity. */
        data object RestoredCurrent : CodeRestoreResult

        /** The code's key is a retired era; it joined the keyring and its history opens again. */
        data object RestoredArchived : CodeRestoreResult

        /** This device already holds that key. */
        data object AlreadyHeld : CodeRestoreResult

        /** The code opens nothing stored for this account. */
        data object WrongCode : CodeRestoreResult
    }

    /**
     * Migration + upkeep (§75.10): when this device holds an
     * identity but no account code yet, mint the code for the
     * CURRENT pair, seal its backup into the server list (legacy
     * entries preserved) and keep the code in the vault. Returns
     * the code (existing or new), null when there is no identity.
     * Best-effort by contract: callers never fail a login over it.
     *
     * §125.1: when a code already exists locally, reconcile it
     * before returning — if the server list does not contain this
     * code's tag (an earlier upload failed mid-flight), re-upload
     * the local blob so the code works on other devices too. The
     * re-upload is best-effort like everything else here: the code
     * is returned either way, but a stranded era heals itself on
     * the next login or key-page visit instead of staying stranded
     * forever behind the old early return.
     */
    suspend fun ensureAccountCode(profile: Profile): String? {
        if (!vault.hasIdentity()) return null
        vault.accountCode()?.let { existing ->
            val tag = com.tuxunchat.android.crypto.AccountCodeLogic.tag(existing)
            val serverTags =
                com.tuxunchat.android.crypto.KeyBackupList.parse(profile.keyBackup)
                    .map { it.tag }
            val missing = com.tuxunchat.android.crypto.KeyBackupSyncLogic
                .shouldReupload(tag, serverTags)
            if (missing) {
                // The passed profile may be stale; confirm against a
                // fresh read before spending an upload.
                val fresh = fetchProfile(profile.id, forceRefresh = true)
                val freshTags = fresh?.let {
                    com.tuxunchat.android.crypto.KeyBackupList.parse(it.keyBackup)
                        .map { entry -> entry.tag }
                } ?: serverTags
                if (com.tuxunchat.android.crypto.KeyBackupSyncLogic
                        .shouldReupload(tag, freshTags)
                ) {
                    vault.backupBlob()?.let { uploadKeyBackup(it) }
                }
            }
            return existing
        }
        val pair = vault.loadKeyPair() ?: return null
        val fresh = fetchProfile(profile.id, forceRefresh = true) ?: profile
        val code = com.tuxunchat.android.crypto.AccountCodeLogic.generate()
        val blob = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            com.tuxunchat.android.crypto.KeyBackup.encrypt(pair.secretKey, code)
        }
        val entries = com.tuxunchat.android.crypto.KeyBackupList.parse(fresh.keyBackup)
        val next = com.tuxunchat.android.crypto.KeyBackupList.upsert(
            entries,
            com.tuxunchat.android.crypto.KeyBackupList.Entry(
                pub = pair.publicKeyBase64,
                tag = com.tuxunchat.android.crypto.AccountCodeLogic.tag(code),
                blob = blob
            ),
            keepPub = pair.publicKeyBase64
        )
        val serialized = com.tuxunchat.android.crypto.KeyBackupList.serialize(next)
        vault.saveAccountCode(code)
        vault.saveBackupBlob(serialized)
        uploadKeyBackup(serialized)
        return code
    }

    /**
     * Restores a key from its 32-digit code (§75.1): finds the
     * backup entry the code selects, unseals it, and either makes
     * it this device's identity (when it is the account's current
     * key — any different local pair is archived first, never
     * dropped) or adds it to the keyring as a retired era.
     */
    suspend fun restoreWithCode(profile: Profile, rawCode: String): CodeRestoreResult {
        val code = com.tuxunchat.android.crypto.AccountCodeLogic.normalize(rawCode)
            ?: return CodeRestoreResult.WrongCode
        val fresh = fetchProfile(profile.id, forceRefresh = true) ?: profile
        val entries = com.tuxunchat.android.crypto.KeyBackupList.parse(fresh.keyBackup)
        if (entries.isEmpty()) return CodeRestoreResult.WrongCode
        val tag = com.tuxunchat.android.crypto.AccountCodeLogic.tag(code)
        val entry = com.tuxunchat.android.crypto.KeyBackupList.findByTag(entries, tag)
            ?: return CodeRestoreResult.WrongCode
        val expectedPub = entry.pub ?: fresh.publicKey
        val pair = try {
            KeyRecoveryFactory.create().restore(entry.blob, code, expectedPub)
        } catch (e: Exception) {
            null
        } ?: return CodeRestoreResult.WrongCode
        if (vault.allPairs().any { it.publicKeyBase64 == pair.publicKeyBase64 }) {
            return CodeRestoreResult.AlreadyHeld
        }
        return if (pair.publicKeyBase64 == fresh.publicKey) {
            vault.loadKeyPair()?.let { vault.archivePair(it) }
            vault.store(pair)
            vault.markKeyBornOriginal()
            vault.saveAccountCode(code)
            vault.saveBackupBlob(
                com.tuxunchat.android.crypto.KeyBackupList.serialize(entries)
            )
            CodeRestoreResult.RestoredCurrent
        } else {
            vault.archivePair(pair)
            CodeRestoreResult.RestoredArchived
        }
    }

    /**
     * Refreshes the identity key (§75.4): the current pair retires
     * into the keyring, a fresh pair is generated and published
     * FIRST (the §74.9 order — a failed publish changes nothing),
     * and a NEW account code seals the new key into the server
     * list alongside the old eras. The caller (settings UI) is
     * responsible for showing the old code to the user before
     * invoking this.
     */
    suspend fun refreshIdentity(profile: Profile): AuthOutcome {
        val client = Backend.client ?: return AuthOutcome.ServerNotConfigured
        val oldPair = vault.loadKeyPair()
            ?: return AuthOutcome.Failure(Str.get(R.string.auth_keygen_failed))
        val newPair = try {
            identityKeys.generate()
        } catch (e: Exception) {
            return AuthOutcome.Failure(Str.get(R.string.auth_keygen_failed))
        }
        val published = try {
            client.from("profiles").update({
                set("public_key", newPair.publicKeyBase64)
            }) {
                filter { eq("id", profile.id) }
            }
            true
        } catch (e: Exception) {
            false
        }
        if (!published) {
            return AuthOutcome.Failure(Str.get(R.string.auth_key_sync_failed))
        }
        vault.archivePair(oldPair)
        vault.store(newPair)
        vault.markKeyBornNow()
        val code = com.tuxunchat.android.crypto.AccountCodeLogic.generate()
        val blob = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            com.tuxunchat.android.crypto.KeyBackup.encrypt(newPair.secretKey, code)
        }
        val fresh = fetchProfile(profile.id, forceRefresh = true) ?: profile
        val entries = com.tuxunchat.android.crypto.KeyBackupList.parse(fresh.keyBackup)
        val next = com.tuxunchat.android.crypto.KeyBackupList.upsert(
            entries,
            com.tuxunchat.android.crypto.KeyBackupList.Entry(
                pub = newPair.publicKeyBase64,
                tag = com.tuxunchat.android.crypto.AccountCodeLogic.tag(code),
                blob = blob
            ),
            keepPub = newPair.publicKeyBase64
        )
        val serialized = com.tuxunchat.android.crypto.KeyBackupList.serialize(next)
        vault.saveAccountCode(code)
        vault.saveBackupBlob(serialized)
        // §125.1: the refresh itself is done — the key is published
        // and stored — but when this upload fails the new code only
        // works on this device. Say so in the outcome instead of
        // reporting a clean success: the dialog shows the notice
        // under the new code, and the next key-page visit re-uploads
        // the stranded era (see ensureAccountCode).
        val uploaded = uploadKeyBackup(serialized)
        if (vault.loginQrPayload() != null) vault.markLoginQrStale()
        return AuthOutcome.Success(
            profile.copy(publicKey = newPair.publicKeyBase64, keyBackup = serialized),
            notice = if (!uploaded) {
                Str.get(R.string.refresh_backup_not_uploaded)
            } else {
                null
            }
        )
    }

    /** The mailbox the current session actually signs in with (either domain era). */
    fun currentLoginEmail(): String? {
        val client = Backend.client ?: return null
        return client.auth.currentUserOrNull()?.email
    }

    /**
     * Login with a raw synthetic email + password — the login
     * code's door (§75.5). Runs the same post-sign-in chain as the
     * account-id login; when the code carried a key code, the key
     * restore is attempted before the recovery gate is consulted,
     * so a two-in-one code lands fully synced in one pass.
     */
    suspend fun loginWithEmail(
        email: String,
        password: String,
        keyCode: String?
    ): AuthOutcome {
        val client = Backend.client ?: return AuthOutcome.ServerNotConfigured
        try {
            client.auth.signInWith(Email) {
                this.email = email
                this.password = password
            }
        } catch (e: Exception) {
            return AuthOutcome.Failure(loginErrorMessage(e))
        }
        val uid = client.auth.currentUserOrNull()?.id
            ?: return AuthOutcome.Failure(Str.get(R.string.auth_login_failed))
        vault.bindAccount(uid)
        val profile = when (val lookup = fetchProfileOutcome(uid, forceRefresh = true)) {
            is ProfileLookup.Found -> lookup.profile
            is ProfileLookup.Failed -> return AuthOutcome.Failure(lookup.message)
            ProfileLookup.NotFound ->
                return AuthOutcome.Failure(Str.get(R.string.auth_login_failed))
        }
        if (keyCode != null) {
            runCatching { restoreWithCode(profile, keyCode) }
        }
        if (RecoveryLogic.needsRecovery(vault.hasIdentity(), profile.keyBackup)) {
            return AuthOutcome.NeedsRecovery(profile)
        }
        when (ensureLocalIdentity(profile)) {
            EnsureResult.OK -> Unit
            EnsureResult.RECOVERY -> return AuthOutcome.NeedsRecovery(profile)
            EnsureResult.PUBLISH_FAILED -> return AuthOutcome.Failure(
                Str.get(R.string.auth_key_sync_failed)
            )
        }
        val settled = fetchProfile(uid, forceRefresh = true) ?: profile
        sessionScope.launch { runCatching { ensureAccountCode(settled) } }
        return AuthOutcome.Success(settled)
    }

    /**
     * Knowingly abandons the backed-up identity and mints a new one
     * (the recovery page's escape hatch, behind a plain warning: old
     * messages will no longer decrypt on any device).
     *
     * Audit D3 (§32.3): the sequencing lives in [IdentityAdoptionFlow]
     * — publish the new public key to the server FIRST and only then
     * store the keypair locally, so a failed publish leaves the old
     * identity fully intact and a retry is truly lossless. The old
     * key's recovery backup is cleared afterwards (best-effort).
     */
    suspend fun adoptNewIdentity(profile: Profile): AuthOutcome {
        val client = Backend.client ?: return AuthOutcome.ServerNotConfigured
        val flow = IdentityAdoptionFlow(
            generate = {
                try {
                    identityKeys.generate()
                } catch (e: Exception) {
                    null
                }
            },
            publish = { keyPair ->
                try {
                    client.from("profiles").update({
                        set("public_key", keyPair.publicKeyBase64)
                    }) {
                        filter { eq("id", profile.id) }
                    }
                    true
                } catch (e: Exception) {
                    false
                }
            },
            storeLocal = { keyPair ->
                vault.store(keyPair)
                // §74.9: an adopted pair is freshly generated here;
                // messages older than this moment were sealed to
                // the abandoned key and the copy may say so.
                vault.markKeyBornNow()
            },
            clearBackups = {
                vault.clearBackupBlob()
                deleteServerKeyBackup(profile.id)
            }
        )
        return when (val outcome = flow.run()) {
            is IdentityAdoptionFlow.Outcome.Adopted -> {
                // §164 F1: the adopted key needs its own code and
                // server backup — without them the key page keeps
                // showing the old (now dead) code, the new key has
                // no backup anywhere, and the 85 F1 heal path
                // cannot fix it: its re-upload needs the local
                // blob clearBackups just deleted. Same shape as
                // refreshIdentity's tail (mint, save locally,
                // best-effort upload, stale the login code).
                val pair = outcome.keyPair
                val code = com.tuxunchat.android.crypto.AccountCodeLogic.generate()
                val blob = kotlinx.coroutines.withContext(
                    kotlinx.coroutines.Dispatchers.Default
                ) {
                    com.tuxunchat.android.crypto.KeyBackup.encrypt(
                        pair.secretKey, code
                    )
                }
                val fresh = fetchProfile(profile.id, forceRefresh = true) ?: profile
                val entries = com.tuxunchat.android.crypto.KeyBackupList.parse(
                    fresh.keyBackup
                )
                val next = com.tuxunchat.android.crypto.KeyBackupList.upsert(
                    entries,
                    com.tuxunchat.android.crypto.KeyBackupList.Entry(
                        pub = pair.publicKeyBase64,
                        tag = com.tuxunchat.android.crypto.AccountCodeLogic.tag(code),
                        blob = blob
                    ),
                    keepPub = pair.publicKeyBase64
                )
                val serialized =
                    com.tuxunchat.android.crypto.KeyBackupList.serialize(next)
                vault.saveAccountCode(code)
                vault.saveBackupBlob(serialized)
                // Best-effort like refreshIdentity: a failed upload
                // leaves the local blob in place, so the key page's
                // 85 F1 reconcile heals it on the next visit
                // instead of stranding the era.
                uploadKeyBackup(serialized)
                if (vault.loginQrPayload() != null) vault.markLoginQrStale()
                AuthOutcome.Success(
                    profile.copy(
                        publicKey = pair.publicKeyBase64,
                        keyBackup = serialized
                    )
                )
            }
            IdentityAdoptionFlow.Outcome.GenerationFailed ->
                AuthOutcome.Failure(Str.get(R.string.auth_keygen_failed))
            IdentityAdoptionFlow.Outcome.PublishFailed ->
                AuthOutcome.Failure(Str.get(R.string.auth_key_sync_failed))
            IdentityAdoptionFlow.Outcome.StoreFailed ->
                AuthOutcome.Failure(Str.get(R.string.auth_key_save_failed))
        }
    }

    /**
     * Deletes my recovery-backup row from profile_secrets
     * (best-effort, audit D3). False when the row could not be
     * removed — the stale blob still fails safe on other devices
     * because a restore checks the derived public key against the
     * profile, but the caller reports the miss honestly.
     */
    private suspend fun deleteServerKeyBackup(userId: String): Boolean {
        val client = Backend.client ?: return false
        return try {
            client.from("profile_secrets").delete {
                filter { eq("user_id", userId) }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Uploads the recovery-password backup blob to the owner-only
     * profile_secrets table (schema-v5, audit B1). False when the
     * server has not run schema-v5 yet or the network failed — the
     * local copy in the vault still stands, so callers treat this as
     * best-effort and say so in the UI.
     */
    /**
     * Uploads the key-backup list to the server (owner-only column).
     * §125.1: the list is the only copy another device can reach,
     * so a transient failure is retried in here (3 attempts, 400 ms
     * apart) instead of being silently swallowed by the caller — a
     * single dropped packet used to strand a whole key era on this
     * device with no signal anywhere.
     */
    suspend fun uploadKeyBackup(blob: String): Boolean {
        val client = Backend.client ?: return false
        val uid = client.auth.currentUserOrNull()?.id ?: return false
        repeat(3) { attempt ->
            val ok = try {
                client.from("profile_secrets").upsert(
                    ProfileSecret(userId = uid, keyBackup = blob)
                )
                true
            } catch (e: Exception) {
                false
            }
            if (ok) return true
            if (attempt < 2) kotlinx.coroutines.delay(400L)
        }
        return false
    }

    /** Outcome of [ensureLocalIdentity] (§74.9). */
    private enum class EnsureResult {
        /** Identity is in place and the profile agrees. */
        OK,

        /** Route to the recovery flow (mismatch, or no local key while the account has one). */
        RECOVERY,

        /** The public key could not be published — login must fail honestly, not sail on. */
        PUBLISH_FAILED
    }

    /**
     * Makes sure this device holds an identity and the profile knows
     * its public key.
     *
     * §74.9 rework. Until now the no-local-key branch generated a
     * fresh pair and overwrote profiles.public_key unconditionally,
     * with the publish wrapped in runCatching: a fresh install of
     * an account that already had a key (and no backup on this
     * path) silently rotated the account's key — history on the
     * new device was orphaned without a word of guidance, and
     * every OTHER install of the account was wedged (its key
     * stopped matching the profile; even its backup restore then
     * failed the public-key check). Now: generation is allowed
     * only when the profile advertises no key at all; the
     * account-has-key shape routes to recovery; and publishing
     * happens BEFORE the pair is stored locally (the D3 order),
     * with a failure reported as a login failure instead of a
     * swallowed half-identity.
     */
    private suspend fun ensureLocalIdentity(profile: Profile): EnsureResult {
        val client = Backend.client ?: return EnsureResult.OK
        val hasLocal = vault.hasIdentity()
        val localPublic = if (hasLocal) vault.publicKeyBase64() else null

        suspend fun publish(publicKey: String): Boolean = try {
            client.from("profiles").update({
                set("public_key", publicKey)
            }) {
                filter { eq("id", profile.id) }
            }
            true
        } catch (e: Exception) {
            false
        }

        return when (RecoveryLogic.identityDecision(hasLocal, localPublic, profile.publicKey)) {
            RecoveryLogic.IdentityDecision.GENERATE_AND_PUBLISH -> {
                val keyPair = try {
                    identityKeys.generate()
                } catch (e: Exception) {
                    // §125.4: a failed generation is a failed login,
                    // not a keyless sail-on — the design (§74.9) says
                    // failures surface as login failures.
                    return EnsureResult.PUBLISH_FAILED
                }
                if (!publish(keyPair.publicKeyBase64)) {
                    return EnsureResult.PUBLISH_FAILED
                }
                vault.store(keyPair)
                vault.markKeyBornNow()
                EnsureResult.OK
            }
            RecoveryLogic.IdentityDecision.NO_LOCAL_BUT_SERVER_HAS_KEY ->
                EnsureResult.RECOVERY
            RecoveryLogic.IdentityDecision.PUBLISH_LOCAL -> {
                val pub = localPublic ?: return EnsureResult.OK
                if (publish(pub)) {
                    EnsureResult.OK
                } else {
                    EnsureResult.PUBLISH_FAILED
                }
            }
            RecoveryLogic.IdentityDecision.CONSISTENT -> EnsureResult.OK
            RecoveryLogic.IdentityDecision.MISMATCH -> EnsureResult.RECOVERY
        }
    }

    private var lastRedeemOk: Boolean = false

    /** Why the last redemption threw (audit C6); null for a plain refusal. */
    private var lastRedeemError: String? = null

    /**
     * True when the last redemption was refused by the server-side
     * rate limiter (schema-v14, design card §34.1). The activation
     * page reads this to show "too many tries" instead of the
     * wrong-code message — a lockout must never be reported as a
     * bad code, or the user goes hunting for another code.
     */
    var lastRedeemLimited: Boolean = false
        private set

    /** Redeems an invite code through the RPC; true when the account got activated. */
    suspend fun redeemInviteCode(code: String): Boolean =
        redeemInviteCodeOutcome(code) == RedeemLogic.CallResult.ACTIVATED

    /**
     * Typed redemption (§75.13): an exception is UNKNOWN, never a
     * refusal — the RPC is one POST, and a response lost after
     * the server committed reads exactly like a failure here
     * while the code is in fact consumed and the account
     * activated. Callers that gate a flow on redemption must
     * re-read the server's activated flag and combine both
     * through [RedeemLogic.verdict]; the Boolean wrapper above
     * stays for the registration flow, whose §24.1 handling
     * already carries the outcome explicitly.
     */
    suspend fun redeemInviteCodeOutcome(code: String): RedeemLogic.CallResult {
        val client = Backend.client ?: return RedeemLogic.CallResult.UNKNOWN
        val normalized = Validation.normalizeInviteCode(code)
        if (normalized.isEmpty()) return RedeemLogic.CallResult.REFUSED
        return try {
            val result = client.postgrest.rpc(
                "redeem_invite_code",
                buildJsonObject { put("p_code", normalized) }
            )
            val ok = result.decodeAsOrNull<Boolean>()
                ?: result.data.trim().trim('"') == "true"
            lastRedeemOk = ok
            lastRedeemError = null
            lastRedeemLimited = false
            if (ok) {
                RedeemLogic.CallResult.ACTIVATED
            } else {
                RedeemLogic.CallResult.REFUSED
            }
        } catch (e: Exception) {
            lastRedeemOk = false
            lastRedeemLimited = RedeemLogic.isRateLimited(rawMessage(e))
            lastRedeemError = redeemErrorMessage(e)
            if (lastRedeemLimited) {
                RedeemLogic.CallResult.LIMITED
            } else {
                RedeemLogic.CallResult.UNKNOWN
            }
        }
    }

    /**
     * Three-state profile lookup (audit B5); see [ProfileLookup].
     * §120: a fresh cached row answers without a network round
     * trip; a stale row is ignored here (the caller re-reads live),
     * and a failed live read falls back to whatever the cache has
     * instead of failing the screen. Pass [forceRefresh] when the
     * caller needs the live row — every auth flow inside this file
     * does, because the key backup and the activated flag must
     * never come from a cache.
     */
    suspend fun fetchProfileOutcome(userId: String, forceRefresh: Boolean = false): ProfileLookup {
        if (!forceRefresh) {
            val cache = profileCache
            if (cache != null) {
                val cached = cache.snapshot(listOf(userId))[userId]
                val fetchedAt = cache.fetchedMs(userId) ?: 0L
                if (cached != null && com.tuxunchat.android.util.ProfileCacheLogic.isFresh(
                        fetchedAt, System.currentTimeMillis()
                    )
                ) {
                    return ProfileLookup.Found(cached)
                }
            }
        }
        val client = Backend.client
            ?: return ProfileLookup.Failed(Str.get(R.string.admin_not_configured))
        // The cache put stays outside the try: a cancelled put
        // must propagate as cancellation, never land as Failed.
        val outcome: ProfileLookup = try {
            val row = client.from("profiles").select {
                filter { eq("id", userId) }
            }.decodeSingleOrNull<Profile>()
            if (row == null) {
                ProfileLookup.NotFound
            } else {
                ProfileLookup.Found(withOwnSecret(client, row))
            }
        } catch (e: Exception) {
            if (!forceRefresh) {
                val stale = profileCache?.snapshot(listOf(userId))?.get(userId)
                if (stale != null) return ProfileLookup.Found(stale)
            }
            ProfileLookup.Failed(profileErrorMessage(e))
        }
        if (outcome is ProfileLookup.Found) profileCache?.put(outcome.profile)
        return outcome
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

    suspend fun fetchProfile(userId: String, forceRefresh: Boolean = false): Profile? =
        (fetchProfileOutcome(userId, forceRefresh) as? ProfileLookup.Found)?.profile

    suspend fun currentProfile(forceRefresh: Boolean = false): Profile? {
        val client = Backend.client ?: return null
        val uid = client.auth.currentUserOrNull()?.id ?: return null
        return fetchProfile(uid, forceRefresh)
    }

    /**
     * Cold-start variant of [currentProfile] that keeps the error state (B5).
     * §120: never cached — the cold-start gate (MainActivity) must
     * verify liveness against the server, not trust a stored row.
     */
    suspend fun currentProfileOutcome(): ProfileLookup {
        val client = Backend.client
            ?: return ProfileLookup.Failed(Str.get(R.string.admin_not_configured))
        val uid = client.auth.currentUserOrNull()?.id
            ?: return ProfileLookup.NotFound
        return fetchProfileOutcome(uid, forceRefresh = true)
    }

    fun hasSession(): Boolean =
        Backend.client?.auth?.currentSessionOrNull() != null

    /**
     * §131.1: signing out must take the saved session snapshot
     * with it. The SDK's signOut (supabase-kt 3.9.0, Kotlin
     * defaults to the LOCAL scope) only best-effort revokes the
     * refresh token on the server — offline it does nothing, and
     * onLogout's un-awaited launch can also die mid-revoke. The
     * registry row still held the live refresh token, so the next
     * cold start's tryImportSavedSession re-imported it and landed
     * straight in Main with no password: logout silently undid
     * itself. The uid is captured BEFORE the SDK signs out (after
     * it, currentUserOrNull is null), then the saved row is
     * expired and its sessionJson blanked so no live credential
     * lingers on disk even when the revoke never landed.
     * Re-login re-saves a fresh row via rememberAccount; the
     * profile cache is untouched on purpose (§120: logout keeps
     * it, only remove-account deletes it).
     */
    suspend fun signOut() {
        val uid = Backend.client?.auth?.currentUserOrNull()?.id
        try {
            Backend.client?.auth?.signOut()
        } catch (e: Exception) {
            // Signing out locally is enough for the UI to return to auth.
        } finally {
            if (uid != null) invalidateSavedSession(uid)
        }
    }

    /** Expires [uid]'s registry row and drops its stored session. */
    private fun invalidateSavedSession(uid: String) {
        loadRegistry()
        _savedAccounts.value = _savedAccounts.value.map {
            if (it.uid == uid) it.copy(expired = true, sessionJson = "") else it
        }
        persistRegistry()
    }

    // ---- multi-account registry (design card §17.2) ----

    private val registryJson = Json { ignoreUnknownKeys = true }

    private val _savedAccounts = MutableStateFlow<List<SavedAccount>>(emptyList())
    val savedAccounts: StateFlow<List<SavedAccount>> = _savedAccounts

    /**
     * The registry, loaded on demand (§21.6): the cold-start gate's
     * failure screen needs the account list before any successful
     * gate pass had a chance to call rememberAccount.
     */
    fun savedAccountsSnapshot(): List<SavedAccount> {
        loadRegistry()
        return _savedAccounts.value
    }

    private var registryLoaded = false

    private fun loadRegistry() {
        if (registryLoaded) return
        registryLoaded = true
        val file = registryFile ?: return
        val decoded = try {
            if (file.exists()) {
                registryJson.decodeFromString<List<SavedAccount>>(file.readText())
            } else {
                emptyList()
            }
        } catch (e: Exception) {
            // Audit D12: an undecodable registry used to fall back to
            // empty and let the next persistRegistry silently wipe
            // every saved account's session. Preserve the bad file
            // first — the accounts stay recoverable by hand.
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)) {
                onRegistryRecovered?.invoke()
            }
            emptyList()
        }
        _savedAccounts.value = decoded
    }

    private fun persistRegistry() {
        val file = registryFile ?: return
        try {
            // Audit D12: temp file + rename, never a half-written registry.
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                file, registryJson.encodeToString(_savedAccounts.value)
            )
        } catch (e: Exception) {
            // A failed registry write only loses the switch shortcut;
            // the live session and the account itself are unaffected.
        }
    }

    /**
     * Remembers the CURRENT session under [profile]'s account (or
     * refreshes the stored copy — refresh tokens rotate, so every
     * gate pass re-saves). Called on cold-start restore, login and
     * registration; cheap and silent by design.
     */
    fun rememberAccount(profile: Profile) {
        loadRegistry()
        val session = Backend.client?.auth?.currentSessionOrNull() ?: return
        val json = try {
            registryJson.encodeToString(UserSession.serializer(), session)
        } catch (e: Exception) {
            return
        }
        val entry = SavedAccount(
            uid = profile.id,
            username = profile.username,
            displayName = profile.shownName,
            avatarPath = profile.avatarPath,
            expired = false,
            sessionJson = json
        )
        _savedAccounts.value =
            listOf(entry) + _savedAccounts.value.filterNot { it.uid == profile.id }
        persistRegistry()
        // §59.21: the profile cache rides along — it is what lets
        // a cold start enter the main UI from local data while
        // the network is still deciding.
        writeProfileCache(profile)
    }

    // ---- session snapshot health (§59.21) ----

    private val sessionScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO +
            com.tuxunchat.android.util.CrashGuard.backgroundHandler
    )

    @Volatile
    private var snapshotSyncStarted = false

    /**
     * Follows the SDK's own session lifecycle: every time the
     * auth state settles into Authenticated, the registry snapshot
     * is refreshed from the LIVE session — refresh tokens rotate
     * under us, and a snapshot that does not follow the rotation
     * is a snapshot that dies (§59.21). Started once from the app
     * container. §118.7: the snapshot belongs to the session's own
     * account — the device binding never gates the write (a null
     * binding used to drop the rotation that followed a cold-start
     * import, and the stale snapshot killed the next cold start).
     */
    fun startSessionSnapshotSync() {
        if (snapshotSyncStarted) return
        snapshotSyncStarted = true
        val client = Backend.client ?: return
        sessionScope.launch {
            client.auth.sessionStatus.collect { status ->
                if (status is io.github.jan.supabase.auth.status.SessionStatus.Authenticated) {
                    val session = client.auth.currentSessionOrNull() ?: return@collect
                    val uid = SessionHealthLogic.snapshotUid(
                        session.user?.id, AccountScope.currentUid
                    ) ?: return@collect
                    updateSessionSnapshot(uid, session)
                }
            }
        }
    }

    /**
     * Rewrites ONLY the sessionJson (+ expired flag) of [uid]'s
     * registry entry from [session]. Throttled by
     * [SessionHealthLogic.shouldPersistSnapshot]: an unchanged
     * refresh token writes nothing. Entries that do not exist
     * are left alone — a full entry is rememberAccount's job,
     * and it needs a profile this path may not have.
     */
    fun updateSessionSnapshot(uid: String, session: UserSession) {
        loadRegistry()
        val entry = _savedAccounts.value.firstOrNull { it.uid == uid } ?: return
        val storedToken = try {
            registryJson.decodeFromString(UserSession.serializer(), entry.sessionJson)
                .refreshToken
        } catch (e: Exception) {
            null
        }
        if (!SessionHealthLogic.shouldPersistSnapshot(storedToken, session.refreshToken)) {
            return
        }
        val json = try {
            registryJson.encodeToString(UserSession.serializer(), session)
        } catch (e: Exception) {
            return
        }
        _savedAccounts.value = _savedAccounts.value.map {
            if (it.uid == uid) it.copy(sessionJson = json, expired = false) else it
        }
        persistRegistry()
    }

    /**
     * Saves the CURRENTLY ACTIVE account's live session back to
     * its registry entry. Runs before any account switch (§59.21
     * fix 2): the side being left must never be left holding a
     * stale snapshot.
     */
    fun persistCurrentSessionSnapshot() {
        val client = Backend.client ?: return
        val session = client.auth.currentSessionOrNull() ?: return
        val uid = session.user?.id ?: client.auth.currentUserOrNull()?.id ?: return
        updateSessionSnapshot(uid, session)
    }

    /** Outcome of importing a saved snapshot at the cold-start gate (§59.21). */
    enum class SnapshotImportOutcome { OK, NETWORK, REJECTED, UNKNOWN, NO_SESSION }

    /**
     * Imports [entry]'s stored session once (the gate's recovery
     * attempt when the SDK's own restore came up empty). Only a
     * REJECTED verdict marks the account expired — a network
     * failure must never do that (§59.21 fix 3/4).
     */
    suspend fun tryImportSavedSession(entry: SavedAccount): SnapshotImportOutcome {
        val client = Backend.client ?: return SnapshotImportOutcome.UNKNOWN
        val session = try {
            registryJson.decodeFromString(UserSession.serializer(), entry.sessionJson)
        } catch (e: Exception) {
            return SnapshotImportOutcome.NO_SESSION
        }
        return try {
            client.auth.importSession(session)
            if (client.auth.currentUserOrNull()?.id == entry.uid) {
                // §118.7: the import just rotated the token — the
                // fresh live session goes into the snapshot NOW,
                // before the gate's profile lookup can fail and
                // walk away without remembering it. Without this
                // the next cold start imports the already-rotated
                // token and GoTrue revokes the whole session family.
                val live = client.auth.currentSessionOrNull() ?: session
                updateSessionSnapshot(entry.uid, live)
                SnapshotImportOutcome.OK
            } else {
                SnapshotImportOutcome.UNKNOWN
            }
        } catch (e: Exception) {
            when (SessionHealthLogic.classifyFailure(e)) {
                SessionHealthLogic.FailureKind.NETWORK -> SnapshotImportOutcome.NETWORK
                SessionHealthLogic.FailureKind.REJECTED -> {
                    markAccountExpired(entry.uid)
                    SnapshotImportOutcome.REJECTED
                }
                SessionHealthLogic.FailureKind.UNKNOWN -> SnapshotImportOutcome.UNKNOWN
            }
        }
    }

    // ---- profile cache (§59.21 / §59.20: cache-first cold start) ----

    private fun profileCacheFile(uid: String): File? =
        registryFile?.parentFile?.let { File(it, "profile_cache_$uid.json") }

    /** The last profile this device loaded for [uid], if any. */
    fun cachedProfile(uid: String): Profile? {
        val file = profileCacheFile(uid) ?: return null
        return try {
            if (file.exists()) {
                registryJson.decodeFromString(Profile.serializer(), file.readText())
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun writeProfileCache(profile: Profile) {
        val file = profileCacheFile(profile.id) ?: return
        runCatching {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                file, registryJson.encodeToString(Profile.serializer(), profile)
            )
        }
    }

    /**
     * Switches to a remembered account: imports its stored session
     * (no password needed), binds the local stores to it and loads
     * its profile. A stored session the server no longer accepts is
     * marked expired on the row — the switch never fakes success.
     */
    suspend fun switchToAccount(uid: String): SwitchResult {
        val client = Backend.client
            ?: return SwitchResult.Failed(Str.get(R.string.admin_not_configured))
        loadRegistry()
        // §59.21 fix 2: before leaving the current account, its
        // live session goes back into its registry snapshot.
        persistCurrentSessionSnapshot()
        val entry = _savedAccounts.value.firstOrNull { it.uid == uid }
            ?: return SwitchResult.Failed(Str.get(R.string.auth_account_not_listed))
        val session = try {
            registryJson.decodeFromString(UserSession.serializer(), entry.sessionJson)
        } catch (e: Exception) {
            null
        } ?: run {
            markAccountExpired(uid)
            return SwitchResult.Failed(Str.get(R.string.auth_session_expired))
        }
        try {
            client.auth.importSession(session)
        } catch (e: Exception) {
            // §59.21 fix 3: only a server REJECTION may mark the
            // account expired. A network failure (which used to
            // mark it too — the mark ran before the message was
            // even chosen) and an unclassifiable failure both
            // leave the account's standing untouched.
            return when (SessionHealthLogic.classifyFailure(e)) {
                SessionHealthLogic.FailureKind.NETWORK ->
                    SwitchResult.Failed(Str.get(R.string.auth_switch_network_failed))
                SessionHealthLogic.FailureKind.REJECTED -> {
                    markAccountExpired(uid)
                    SwitchResult.Failed(Str.get(R.string.auth_session_expired))
                }
                SessionHealthLogic.FailureKind.UNKNOWN ->
                    SwitchResult.Failed(Str.get(R.string.auth_switch_failed))
            }
        }
        val currentUid = client.auth.currentUserOrNull()?.id
        if (currentUid != uid) {
            markAccountExpired(uid)
            return SwitchResult.Failed(Str.get(R.string.auth_session_expired))
        }
        // §118.7: same immediate snapshot as the cold-start import
        // — the profile fetch below may fail, and the rotated token
        // must not be lost with it.
        val live = client.auth.currentSessionOrNull() ?: session
        updateSessionSnapshot(uid, live)
        vault.bindAccount(uid)
        return when (val lookup = fetchProfileOutcome(uid, forceRefresh = true)) {
            is ProfileLookup.Found -> {
                rememberAccount(lookup.profile)
                SwitchResult.Ok(lookup.profile)
            }
            is ProfileLookup.Failed -> SwitchResult.Failed(lookup.message)
            ProfileLookup.NotFound ->
                SwitchResult.Failed(Str.get(R.string.auth_profile_missing))
        }
    }

    private fun markAccountExpired(uid: String) {
        _savedAccounts.value = _savedAccounts.value.map {
            if (it.uid == uid) it.copy(expired = true) else it
        }
        persistRegistry()
    }

    /**
     * Removes an account from this device (§17.2): its registry
     * entry, its stored session and ALL of its per-account local
     * files (chat stores, favorites, drafts, remarks, identity and
     * group keys, local avatar, stickers). Removing the CURRENT
     * account is the caller's cue to sign out right after.
     */
    fun removeSavedAccount(uid: String) {
        loadRegistry()
        _savedAccounts.value = _savedAccounts.value.filterNot { it.uid == uid }
        persistRegistry()
        registryFile?.parentFile?.let { AccountScope.deleteAccountFiles(it, uid) }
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
            // §30.3: the server-side registration switch (schema-v11
            // trigger) refused the profile insert.
            raw.contains("registration closed") ->
                Str.get(R.string.auth_registration_closed)
            raw.contains("already registered") || raw.contains("already exists") ||
                raw.contains("duplicate") || raw.contains("unique") ->
                Str.get(R.string.auth_username_taken)
            raw.contains("42501") || raw.contains("permission denied") ->
                Str.get(R.string.auth_grant_patch_missing)
            raw.contains("over_email_send_rate_limit") || raw.contains("rate limit") ->
                Str.get(R.string.auth_rate_limited)
            raw.contains("email_address_invalid") ->
                Str.get(R.string.auth_email_rejected)
            raw.contains("email") && raw.contains("invalid") ->
                Str.get(R.string.auth_username_chars)
            NetErrorLogic.isNetworkError(e) -> Str.get(R.string.common_network_error)
            // §74.3: generic branch keeps the error code (§73
            // status precedent) instead of swallowing it.
            (e as? RestException)?.error != null ->
                Str.get(R.string.common_failed_code, (e as? RestException)?.error ?: "")
            else -> Str.get(R.string.auth_register_failed)
        }
    }

    /**
     * Why a sign-in failed, in plain language (§59.23 addendum:
     * classified by [com.tuxunchat.android.util.LoginErrorLogic] —
     * "wrong password" is spoken ONLY for an explicit credentials
     * refusal; transport forms, 429s and 5xxs each get their own
     * honest wording and can never fall through to it).
     */
    private fun loginErrorMessage(e: Exception): String {
        val kind = com.tuxunchat.android.util.LoginErrorLogic.classify(
            NetErrorLogic.isNetworkError(e),
            rawMessage(e),
            (e as? RestException)?.statusCode ?: -1
        )
        return when (kind) {
            com.tuxunchat.android.util.LoginErrorLogic.Kind.CREDENTIALS ->
                Str.get(R.string.auth_credentials_wrong)
            com.tuxunchat.android.util.LoginErrorLogic.Kind.NOT_CONFIRMED ->
                Str.get(R.string.auth_not_confirmed)
            com.tuxunchat.android.util.LoginErrorLogic.Kind.GRANT_MISSING ->
                Str.get(R.string.auth_grant_patch_missing)
            com.tuxunchat.android.util.LoginErrorLogic.Kind.RATE_LIMITED ->
                Str.get(R.string.auth_rate_limited)
            com.tuxunchat.android.util.LoginErrorLogic.Kind.NETWORK ->
                Str.get(R.string.common_network_error)
            com.tuxunchat.android.util.LoginErrorLogic.Kind.SERVER ->
                Str.get(R.string.auth_server_problem)
            com.tuxunchat.android.util.LoginErrorLogic.Kind.UNKNOWN ->
                Str.get(R.string.auth_login_failed)
        }
    }

    /** Why a profile query failed, in plain language (B5 + C4). */
    private fun profileErrorMessage(e: Exception): String {
        val kind = com.tuxunchat.android.util.LoginErrorLogic.classify(
            NetErrorLogic.isNetworkError(e),
            rawMessage(e),
            (e as? RestException)?.statusCode ?: -1
        )
        return when (kind) {
            com.tuxunchat.android.util.LoginErrorLogic.Kind.GRANT_MISSING ->
                Str.get(R.string.auth_grant_patch_missing)
            com.tuxunchat.android.util.LoginErrorLogic.Kind.NETWORK ->
                Str.get(R.string.common_network_error)
            com.tuxunchat.android.util.LoginErrorLogic.Kind.RATE_LIMITED,
            com.tuxunchat.android.util.LoginErrorLogic.Kind.SERVER ->
                Str.get(R.string.auth_server_problem)
            else -> Str.get(R.string.auth_profile_load_failed)
        }
    }

    /** Why an invite-code redemption threw, in plain language (C6 + C4). */
    private fun redeemErrorMessage(e: Exception): String {
        val raw = rawMessage(e)
        return when {
            // §34.1: the rate limiter speaks first — its message is
            // the honest one ("wait a bit"), not a server problem.
            RedeemLogic.isRateLimited(raw) ->
                Str.get(R.string.auth_activation_limited)
            raw.contains("42501") || raw.contains("permission denied") ->
                Str.get(R.string.auth_grant_patch_missing_bare)
            raw.contains("pgrst202") || raw.contains("could not find the function") ||
                raw.contains("404") ->
                Str.get(R.string.auth_redeem_not_ready)
            NetErrorLogic.isNetworkError(e) -> Str.get(R.string.auth_network_bare)
            else -> Str.get(R.string.auth_server_problem)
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

}
