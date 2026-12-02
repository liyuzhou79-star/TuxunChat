package com.tuxunchat.android.ui.auth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.AuthOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.SupabaseConfig
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.Validation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuthMode { Register, Login }
enum class AuthPhase { Form, Backup }

data class AuthUiState(
    val mode: AuthMode = AuthMode.Register,
    /** Login identifier (login mode). Registration derives its internal key from the TChatID (§59.22). */
    val username: String = "",
    /** Registration only (§59.22): the display name the user goes by. */
    val nickname: String = "",
    val password: String = "",
    /** Second password entry, registration only (§24.3). */
    val passwordConfirm: String = "",
    val inviteCode: String = "",
    /** Self-chosen TChatID (§21.2); REQUIRED at registration since §59.22. */
    val tchatId: String = "",
    val phase: AuthPhase = AuthPhase.Form,
    val submitting: Boolean = false,
    val error: String? = null,
    val submitAttempted: Boolean = false,
    val pendingProfile: Profile? = null,
    /** A non-fatal heads-up from registration (e.g. the invite code failed to redeem, C6). */
    val notice: String? = null,
    val serverNotConfigured: Boolean = !SupabaseConfig.isConfigured
) {
    val usernameError: String?
        get() = if (username.isNotEmpty() || submitAttempted) {
            // §24.2 + §59.23: this getter serves the LOGIN field
            // only — it takes a TChatID, so login only ever checks
            // "something was typed"; the server resolver decides
            // the rest. The registration username rules used to be
            // reachable from here whenever the form sat in Register
            // mode (the default tab, or the frames before an
            // expired-account prefill switched modes), which is how
            // a login attempt could flash a registration-rule error
            // ("用户名最多 20 个字符") on the sign-in page. Since
            // §59.22 the register form has no username field at
            // all, so the branch is gone for good.
            Validation.loginAccountError(username)
        } else {
            null
        }
    val passwordError: String?
        get() = if (submitAttempted) Validation.passwordError(password) else null
    /** Registration-only: the two password entries must agree (§24.3). */
    val passwordConfirmError: String?
        get() = if (mode == AuthMode.Register &&
            (passwordConfirm.isNotEmpty() || submitAttempted) &&
            passwordConfirm != password
        ) {
            com.tuxunchat.android.util.Str.get(com.tuxunchat.android.R.string.auth_passwords_differ)
                .ifEmpty { "两次输的密码不一样" }
        } else {
            null
        }
    /**
     * §59.22: the TChatID is the registration's login identity —
     * required, and shape-checked by the standing rules.
     */
    val tchatIdError: String?
        get() = if (mode == AuthMode.Register) {
            if (tchatId.isBlank()) {
                if (submitAttempted) {
                    com.tuxunchat.android.util.Str.get(
                        com.tuxunchat.android.R.string.auth_tchatid_required
                    )
                } else {
                    null
                }
            } else {
                com.tuxunchat.android.util.TChatIdRules.error(tchatId)
            }
        } else {
            null
        }
    /** Registration only: the nickname must satisfy the display-name rules. */
    val nicknameError: String?
        get() = if (mode == AuthMode.Register &&
            (nickname.isNotEmpty() || submitAttempted)
        ) {
            when (
                val result =
                    com.tuxunchat.android.util.DisplayNameRules.validate(nickname)
            ) {
                is com.tuxunchat.android.util.DisplayNameRules.Result.Error ->
                    result.message
                is com.tuxunchat.android.util.DisplayNameRules.Result.Ok -> null
            }
        } else {
            null
        }
}

class AuthViewModel(application: Application) : AndroidViewModel(application) {

    private val container = application as TuxunChatApp
    private val repo = container.auth
    private val haptics = container.haptics

    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    fun setMode(mode: AuthMode) {
        _state.update { it.copy(mode = mode, error = null, submitAttempted = false) }
        haptics.perform(HapticLevel.L1)
    }

    fun setUsername(value: String) = _state.update { it.copy(username = value, error = null) }
    fun setNickname(value: String) = _state.update { it.copy(nickname = value, error = null) }
    fun setPassword(value: String) = _state.update { it.copy(password = value, error = null) }
    fun setPasswordConfirm(value: String) =
        _state.update { it.copy(passwordConfirm = value, error = null) }
    fun setInviteCode(value: String) = _state.update { it.copy(inviteCode = value, error = null) }
    fun setTchatId(value: String) = _state.update { it.copy(tchatId = value, error = null) }

    fun submit(onLoggedIn: (Profile) -> Unit, onNeedsRecovery: (Profile) -> Unit) {
        val current = _state.value
        if (current.submitting) return
        // §59.22: registration no longer validates a "username" —
        // the TChatID (required, shape-checked) IS the identity,
        // and the nickname is validated by the display-name rules.
        val usernameErr = if (current.mode == AuthMode.Login) {
            Validation.loginAccountError(current.username)
        } else {
            null
        }
        val passwordErr = Validation.passwordError(current.password)
        if (usernameErr != null || passwordErr != null || current.tchatIdError != null ||
            current.passwordConfirmError != null || current.nicknameError != null
        ) {
            _state.update { it.copy(submitAttempted = true) }
            haptics.perform(HapticLevel.L4)
            return
        }
        if (current.serverNotConfigured) {
            _state.update {
                it.copy(error = com.tuxunchat.android.util.Str.get(com.tuxunchat.android.R.string.auth_not_configured_register).ifEmpty { "服务器还没配置好：这个版本还没填好服务器钥匙，暂时注册不了，等配置好就能用了" })
            }
            haptics.perform(HapticLevel.L4)
            return
        }
        _state.update { it.copy(submitting = true, error = null, submitAttempted = true) }
        viewModelScope.launch {
            when (val outcome = if (current.mode == AuthMode.Register) {
                // §59.22: the internal username is DERIVED from the
                // TChatID (RegistrationIdentity.deriveUsername) —
                // the user never sees or types one.
                repo.register(
                    com.tuxunchat.android.data.RegistrationIdentity.deriveUsername(
                        current.tchatId
                    ),
                    current.password, current.inviteCode,
                    requestedTChatId = current.tchatId.trim(),
                    displayName = current.nickname.trim()
                )
            } else {
                repo.login(current.username, current.password)
            }) {
                is AuthOutcome.Success -> {
                    haptics.perform(HapticLevel.L3)
                    if (current.mode == AuthMode.Register && !outcome.skipBackup) {
                        // Keypair already generated inside register(); now the
                        // recovery-password backup step from the design card.
                        _state.update {
                            it.copy(
                                submitting = false,
                                phase = AuthPhase.Backup,
                                pendingProfile = outcome.profile,
                                notice = outcome.notice
                            )
                        }
                    } else {
                        _state.update { it.copy(submitting = false) }
                        onLoggedIn(outcome.profile)
                    }
                }
                is AuthOutcome.NeedsRecovery -> {
                    _state.update { it.copy(submitting = false) }
                    onNeedsRecovery(outcome.profile)
                }
                is AuthOutcome.Failure -> {
                    _state.update { it.copy(submitting = false, error = outcome.message) }
                    haptics.perform(HapticLevel.L4)
                }
                AuthOutcome.ServerNotConfigured -> {
                    _state.update {
                        it.copy(
                            submitting = false,
                            error = com.tuxunchat.android.util.Str.get(com.tuxunchat.android.R.string.auth_not_configured_login).ifEmpty { "服务器还没配置好：这个版本还没填好服务器钥匙，暂时用不了" }
                        )
                    }
                    haptics.perform(HapticLevel.L4)
                }
            }
        }
    }

    /** Called when the backup step finishes; hands the new profile to the gate. */
    fun backupDone(onReady: (Profile) -> Unit) {
        val profile = _state.value.pendingProfile ?: return
        _state.update { AuthUiState(serverNotConfigured = it.serverNotConfigured) }
        onReady(profile)
    }
}
