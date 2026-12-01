package com.tuxunchat.android.ui.auth

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.crypto.KeyBackup
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.theme.AuthTitleStyle
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.Validation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AuthScreen(
    app: TuxunChatApp,
    onLoggedIn: (Profile) -> Unit,
    onRegistered: (Profile) -> Unit,
    onNeedsRecovery: (Profile) -> Unit,
    // §28.5: arriving from an expired saved account on the switch
    // page — the username comes prefilled, the form opens in login
    // mode with the password field focused, and a notice explains
    // why the user is here.
    prefillUsername: String = "",
    expiredNotice: Boolean = false
) {
    val viewModel: AuthViewModel = viewModel()
    val state by viewModel.state.collectAsState()

    Crossfade(targetState = state.phase, label = "authPhase") { phase ->
        when (phase) {
            AuthPhase.Form -> AuthForm(
                app = app,
                state = state,
                viewModel = viewModel,
                onLoggedIn = onLoggedIn,
                onNeedsRecovery = onNeedsRecovery,
                prefillUsername = prefillUsername,
                expiredNotice = expiredNotice
            )
            AuthPhase.Backup -> BackupStep(
                app = app,
                notice = state.notice,
                onDone = { viewModel.backupDone(onRegistered) }
            )
        }
    }
}

@Composable
private fun AuthForm(
    app: TuxunChatApp,
    state: AuthUiState,
    viewModel: AuthViewModel,
    onLoggedIn: (Profile) -> Unit,
    onNeedsRecovery: (Profile) -> Unit,
    prefillUsername: String = "",
    expiredNotice: Boolean = false
) {
    var passwordVisible by remember { mutableStateOf(false) }
    val isRegister = state.mode == AuthMode.Register
    val passwordFocus = remember { FocusRequester() }

    // §30.7: the public site config shapes the register form —
    // closed sign-ups get a card and a disabled submit button, an
    // optional invite code relabels its field. A failed load keeps
    // today's behaviour; the server trigger is the real gate.
    var siteConfig by remember {
        mutableStateOf<com.tuxunchat.android.data.SiteConfig?>(null)
    }
    LaunchedEffect(Unit) {
        val outcome = app.siteConfig.loadOutcome()
        if (outcome is com.tuxunchat.android.data.RepoOutcome.Ok) {
            siteConfig = outcome.value
        }
    }
    val registrationBlocked = isRegister &&
        com.tuxunchat.android.data.SiteConfigLogic.registrationBlocked(siteConfig)
    val inviteOptional =
        com.tuxunchat.android.data.SiteConfigLogic.inviteOptional(siteConfig)

    // §28.5: an expired-account arrival lands ready to type the
    // password — username prefilled, login mode forced, focus in
    // the password field. Runs once per arrival.
    LaunchedEffect(Unit) {
        if (prefillUsername.isNotBlank()) {
            viewModel.setUsername(prefillUsername)
            viewModel.setMode(AuthMode.Login)
        }
        if (expiredNotice) {
            passwordFocus.requestFocus()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // App mark: purple tile with the white bubble glyph.
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(64.dp)
            )
        }
        Text(
            text = "TuxunChat",
            style = AuthTitleStyle,
            modifier = Modifier.padding(top = 16.dp)
        )
        Text(
            text = if (isRegister) stringResource(R.string.auth_tagline_register) else stringResource(R.string.auth_tagline_login),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )

        if (expiredNotice && prefillUsername.isNotBlank()) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp)
            ) {
                Text(
                    text = stringResource(R.string.auth_expired_notice, prefillUsername),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }

        if (state.serverNotConfigured) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp)
            ) {
                Text(
                    text = stringResource(R.string.auth_server_not_ready),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }

        if (registrationBlocked) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.auth_registration_closed_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        text = stringResource(R.string.auth_registration_closed_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        Card(
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 24.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = state.username,
                    onValueChange = viewModel::setUsername,
                    label = {
                        Text(
                            stringResource(
                                if (isRegister) {
                                    R.string.auth_username
                                } else {
                                    R.string.auth_account_label
                                }
                            )
                        )
                    },
                    leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                    singleLine = true,
                    isError = state.usernameError != null,
                    supportingText = {
                        // §24.2: in login mode the field explains itself —
                        // username OR user ID both sign in. An error, when
                        // present, takes the line instead.
                        val err = state.usernameError
                        if (err != null) {
                            Text(err)
                        } else if (!isRegister) {
                            Text(stringResource(R.string.auth_login_id_hint))
                        }
                    },
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = state.password,
                    onValueChange = viewModel::setPassword,
                    label = { Text(stringResource(R.string.auth_password)) },
                    leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (passwordVisible) stringResource(R.string.auth_hide_password) else stringResource(R.string.auth_show_password)
                            )
                        }
                    },
                    singleLine = true,
                    isError = state.passwordError != null,
                    supportingText = state.passwordError?.let { err -> { Text(err) } },
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(passwordFocus)
                )
                AnimatedVisibility(visible = isRegister) {
                    OutlinedTextField(
                        value = state.passwordConfirm,
                        onValueChange = viewModel::setPasswordConfirm,
                        label = { Text(stringResource(R.string.auth_password_again)) },
                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                        singleLine = true,
                        isError = state.passwordConfirmError != null,
                        supportingText = state.passwordConfirmError?.let { err -> { Text(err) } },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                AnimatedVisibility(visible = isRegister) {
                    OutlinedTextField(
                        value = state.tchatId,
                        onValueChange = viewModel::setTchatId,
                        label = { Text(stringResource(R.string.auth_tchatid_label)) },
                        leadingIcon = { Icon(Icons.Filled.Badge, contentDescription = null) },
                        singleLine = true,
                        isError = state.tchatIdError != null,
                        supportingText = {
                            Text(
                                state.tchatIdError
                                    ?: stringResource(R.string.auth_tchatid_hint)
                            )
                        },
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                AnimatedVisibility(visible = isRegister) {
                    OutlinedTextField(
                        value = state.inviteCode,
                        onValueChange = viewModel::setInviteCode,
                        label = {
                            Text(
                                stringResource(
                                    if (inviteOptional) {
                                        R.string.auth_invite_optional
                                    } else {
                                        R.string.auth_invite_code
                                    }
                                )
                            )
                        },
                        leadingIcon = { Icon(Icons.Filled.Key, contentDescription = null) },
                        singleLine = true,
                        supportingText = if (inviteOptional) {
                            { Text(stringResource(R.string.auth_invite_optional_hint)) }
                        } else {
                            null
                        },
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                AnimatedContent(targetState = state.error, label = "authError") { error ->
                    if (error != null) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        Button(
            onClick = { viewModel.submit(onLoggedIn, onNeedsRecovery) },
            enabled = !state.submitting && !registrationBlocked,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 24.dp)
                .heightIn(min = 56.dp)
        ) {
            if (state.submitting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp
                )
                Text(
                    text = if (isRegister) stringResource(R.string.auth_registering) else stringResource(R.string.auth_logging_in),
                    modifier = Modifier.padding(start = 12.dp)
                )
            } else {
                Text(if (isRegister) stringResource(R.string.auth_register) else stringResource(R.string.auth_login))
            }
        }

        TextButton(
            onClick = {
                viewModel.setMode(if (isRegister) AuthMode.Login else AuthMode.Register)
            },
            modifier = Modifier.padding(top = 8.dp)
        ) {
            Text(if (isRegister) stringResource(R.string.auth_to_login) else stringResource(R.string.auth_to_register))
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

/**
 * Recovery-password backup step, shown right after registration and
 * reused from Settings. The user sets a recovery password, we seal the
 * identity secret key with it and keep the blob on this device.
 */
@Composable
fun BackupStep(
    app: TuxunChatApp,
    finishLabel: String? = null,
    notice: String? = null,
    onDone: () -> Unit
) {
    var recoveryPassword by remember { mutableStateOf("") }
    var recoveryConfirm by remember { mutableStateOf("") }
    var savedChecked by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var uploadNote by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val noKeyText = stringResource(R.string.auth_backup_no_key)
    val uploadFailedText = stringResource(R.string.auth_backup_upload_failed)

    val passwordError = if (recoveryPassword.isNotEmpty()) {
        Validation.passwordError(recoveryPassword)
    } else {
        null
    }
    val confirmError = if (recoveryConfirm.isNotEmpty() && recoveryConfirm != recoveryPassword) {
        stringResource(R.string.auth_passwords_differ)
    } else {
        null
    }
    val canContinue = passwordError == null && recoveryPassword.isNotEmpty() &&
        recoveryConfirm == recoveryPassword && savedChecked && !working

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp)
    ) {
        Text(text = stringResource(R.string.auth_backup_title), style = MaterialTheme.typography.headlineSmall)
        if (notice != null) {
            // C6: registration succeeded but something non-fatal needs
            // saying out loud (e.g. the invite code did not redeem).
            Card(
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp)
            ) {
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }
        Text(
            text = stringResource(R.string.auth_backup_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
        Card(
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 20.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = recoveryPassword,
                    onValueChange = { recoveryPassword = it },
                    label = { Text(stringResource(R.string.auth_recovery_password_label)) },
                    leadingIcon = { Icon(Icons.Filled.Key, contentDescription = null) },
                    singleLine = true,
                    isError = passwordError != null,
                    supportingText = passwordError?.let { err -> { Text(err) } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = recoveryConfirm,
                    onValueChange = { recoveryConfirm = it },
                    label = { Text(stringResource(R.string.auth_recovery_password_again)) },
                    singleLine = true,
                    isError = confirmError != null,
                    supportingText = confirmError?.let { err -> { Text(err) } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            savedChecked = !savedChecked
                            app.haptics.perform(HapticLevel.L2)
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = savedChecked, onCheckedChange = { savedChecked = it })
                    Text(
                        text = stringResource(R.string.auth_saved_checkbox),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
                if (error != null) {
                    Text(
                        text = error!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
        if (uploadNote != null) {
            Text(
                text = uploadNote!!,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 16.dp)
            )
        }
        Button(
            onClick = {
                if (uploadNote != null) {
                    onDone()
                    return@Button
                }
                working = true
                error = null
                scope.launch {
                    val secret = app.keyVault.loadSecretKey()
                    if (secret == null) {
                        error = noKeyText
                        working = false
                        app.haptics.perform(HapticLevel.L4)
                        return@launch
                    }
                    val blob = withContext(Dispatchers.Default) {
                        KeyBackup.encrypt(secret, recoveryPassword)
                    }
                    app.keyVault.saveBackupBlob(blob)
                    // Mirror the blob to the server profile so a new
                    // device can restore from it. Best-effort: when the
                    // server has no key_backup column yet (schema-v2
                    // not run) the local copy still stands, and we say
                    // so instead of pretending it uploaded.
                    val uploaded = app.auth.uploadKeyBackup(blob)
                    app.haptics.perform(HapticLevel.L3)
                    working = false
                    if (uploaded) {
                        onDone()
                    } else {
                        uploadNote = uploadFailedText
                    }
                }
            },
            enabled = canContinue || uploadNote != null,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 24.dp)
                .heightIn(min = 56.dp)
        ) {
            if (working) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp
                )
            } else {
                Text(if (uploadNote != null) stringResource(R.string.auth_got_it) else (finishLabel ?: stringResource(R.string.auth_backup_finish_default)))
            }
        }
    }
}
