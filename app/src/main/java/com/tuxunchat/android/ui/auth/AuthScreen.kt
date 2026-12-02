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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.asImageBitmap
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

    // §59.21 (task B): the login page is no longer a dead end.
    // It carries its own saved-accounts view with three exits —
    // one-tap switch for healthy accounts, re-prefill for an
    // expired one, and a blank form for a different account —
    // and the system back key walks FORM ⇄ ACCOUNTS instead of
    // dropping out of the app (AuthLandingLogic decides).
    val accounts by app.auth.savedAccounts.collectAsState()
    // §75.5: the two-in-one login code — scan state and the
    // sealed payload waiting for its code password live here so
    // the scanner can cover the whole login page.
    var qrScanning by remember { mutableStateOf(false) }
    var qrSealed by remember { mutableStateOf<String?>(null) }
    var landingView by remember {
        mutableStateOf(com.tuxunchat.android.data.AuthLandingLogic.View.FORM)
    }
    var localPrefill by remember { mutableStateOf(prefillUsername) }
    var localExpired by remember { mutableStateOf(expiredNotice) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { app.auth.savedAccountsSnapshot() }
    androidx.activity.compose.BackHandler(
        enabled = com.tuxunchat.android.data.AuthLandingLogic.onBack(
            landingView, localPrefill.isNotBlank(), accounts.size
        ) != com.tuxunchat.android.data.AuthLandingLogic.BackAction.SYSTEM
    ) {
        when (
            com.tuxunchat.android.data.AuthLandingLogic.onBack(
                landingView, localPrefill.isNotBlank(), accounts.size
            )
        ) {
            com.tuxunchat.android.data.AuthLandingLogic.BackAction.SHOW_ACCOUNTS ->
                landingView = com.tuxunchat.android.data.AuthLandingLogic.View.ACCOUNTS
            com.tuxunchat.android.data.AuthLandingLogic.BackAction.SHOW_FORM ->
                landingView = com.tuxunchat.android.data.AuthLandingLogic.View.FORM
            com.tuxunchat.android.data.AuthLandingLogic.BackAction.SYSTEM -> Unit
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (landingView) {
            com.tuxunchat.android.data.AuthLandingLogic.View.ACCOUNTS ->
                SavedAccountsView(
                    app = app,
                    accounts = accounts,
                    onBack = {
                        landingView =
                            com.tuxunchat.android.data.AuthLandingLogic.View.FORM
                    },
                    onPickExpired = { username ->
                        localPrefill = username
                        localExpired = true
                        landingView =
                            com.tuxunchat.android.data.AuthLandingLogic.View.FORM
                    },
                    onUseOtherAccount = {
                        localPrefill = ""
                        localExpired = false
                        viewModel.setUsername("")
                        viewModel.setPassword("")
                        landingView =
                            com.tuxunchat.android.data.AuthLandingLogic.View.FORM
                    },
                    onSwitched = onLoggedIn,
                    onSwitchFailed = { message ->
                        scope.launch { snackbar.showSnackbar(message) }
                    }
                )
            com.tuxunchat.android.data.AuthLandingLogic.View.FORM ->
                Crossfade(targetState = state.phase, label = "authPhase") { phase ->
                    when (phase) {
                        AuthPhase.Form -> AuthForm(
                            app = app,
                            state = state,
                            viewModel = viewModel,
                            onLoggedIn = onLoggedIn,
                            onNeedsRecovery = onNeedsRecovery,
                            prefillUsername = localPrefill,
                            expiredNotice = localExpired,
                            accountsAvailable = com.tuxunchat.android.data
                                .AuthLandingLogic.accountsEntryVisible(accounts.size),
                            onShowAccounts = {
                                landingView =
                                    com.tuxunchat.android.data.AuthLandingLogic.View.ACCOUNTS
                            },
                            onClearPrefill = {
                                localPrefill = ""
                                localExpired = false
                                viewModel.setUsername("")
                                viewModel.setPassword("")
                            },
                            onScanLoginQr = { qrScanning = true }
                        )
                        AuthPhase.Backup -> CodeRevealStep(
                            app = app,
                            profile = state.pendingProfile,
                            notice = state.notice,
                            onDone = { viewModel.backupDone(onRegistered) }
                        )
                    }
                }
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
        if (qrScanning) {
            com.tuxunchat.android.ui.common.CodeScannerScreen(
                app = app,
                title = stringResource(R.string.auth_login_qr),
                onBack = { qrScanning = false },
                onDecoded = { content ->
                    qrScanning = false
                    val sealed =
                        com.tuxunchat.android.util.LoginQrContent.parseSealed(content)
                    if (sealed != null) {
                        qrSealed = sealed
                    } else {
                        scope.launch {
                            snackbar.showSnackbar(
                                com.tuxunchat.android.util.Str.get(
                                    R.string.auth_login_qr_not_login
                                )
                            )
                        }
                    }
                }
            )
        }
        if (qrSealed != null) {
            LoginQrPasswordDialog(
                app = app,
                sealed = qrSealed!!,
                onDismiss = { qrSealed = null },
                onLoggedIn = { profile ->
                    qrSealed = null
                    onLoggedIn(profile)
                },
                onNeedsRecovery = { profile ->
                    qrSealed = null
                    onNeedsRecovery(profile)
                },
                onFailed = { message ->
                    qrSealed = null
                    scope.launch { snackbar.showSnackbar(message) }
                }
            )
        }
    }
}

/**
 * The code-password prompt for a scanned login code (§75.5):
 * opens the sealed payload, then runs the ordinary post-sign-in
 * chain with the embedded key code riding along, so a fresh
 * device lands logged in AND key-synced in one pass.
 */
@Composable
private fun LoginQrPasswordDialog(
    app: TuxunChatApp,
    sealed: String,
    onDismiss: () -> Unit,
    onLoggedIn: (Profile) -> Unit,
    onNeedsRecovery: (Profile) -> Unit,
    onFailed: (String) -> Unit
) {
    var qrPassword by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(R.string.auth_login_qr_password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = qrPassword,
                    onValueChange = { qrPassword = it; wrong = false },
                    label = { Text(stringResource(R.string.loginqr_qr_password)) },
                    singleLine = true,
                    isError = wrong,
                    supportingText = if (wrong) {
                        { Text(stringResource(R.string.auth_login_qr_wrong)) }
                    } else {
                        null
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password
                    ),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working && qrPassword.isNotEmpty(),
                onClick = {
                    working = true
                    scope.launch {
                        val payload = withContext(Dispatchers.Default) {
                            com.tuxunchat.android.data.LoginQrLogic
                                .open(sealed, qrPassword)
                        }
                        if (payload == null) {
                            working = false
                            wrong = true
                            app.haptics.perform(HapticLevel.L4)
                            return@launch
                        }
                        when (
                            val outcome = app.auth.loginWithEmail(
                                payload.email, payload.password, payload.code
                            )
                        ) {
                            is com.tuxunchat.android.data.AuthOutcome.Success ->
                                onLoggedIn(outcome.profile)
                            is com.tuxunchat.android.data.AuthOutcome.NeedsRecovery ->
                                onNeedsRecovery(outcome.profile)
                            is com.tuxunchat.android.data.AuthOutcome.Failure ->
                                onFailed(outcome.message)
                            com.tuxunchat.android.data.AuthOutcome
                                .ServerNotConfigured ->
                                onFailed(
                                    com.tuxunchat.android.util.Str.get(
                                        R.string.auth_recovery_not_configured
                                    )
                                )
                        }
                    }
                }
            ) {
                if (working) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(stringResource(R.string.auth_login))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !working) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

/**
 * §59.21: the saved-accounts view inside the login page. Healthy
 * accounts switch in one tap; an expired one re-prefills the
 * form with itself; the bottom button opens a blank form for a
 * different account. Nothing here can strand the user.
 */
@Composable
private fun SavedAccountsView(
    app: TuxunChatApp,
    accounts: List<com.tuxunchat.android.data.SavedAccount>,
    onBack: () -> Unit,
    onPickExpired: (String) -> Unit,
    onUseOtherAccount: () -> Unit,
    onSwitched: (Profile) -> Unit,
    onSwitchFailed: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var switchingUid by remember { mutableStateOf<String?>(null) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.common_back)
                )
            }
            Text(
                text = stringResource(R.string.auth_accounts_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Card(
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                accounts.forEachIndexed { index, account ->
                    ListItem(
                        headlineContent = { Text(account.displayName) },
                        supportingContent = {
                            Column {
                                Text(account.username)
                                if (account.expired) {
                                    Text(
                                        stringResource(R.string.account_expired),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        },
                        leadingContent = {
                            com.tuxunchat.android.ui.common.AvatarBlock(
                                displayName = account.displayName,
                                username = account.username,
                                size = 48,
                                avatarPath = account.avatarPath
                            )
                        },
                        trailingContent = {
                            if (switchingUid == account.uid) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        modifier = Modifier.clickable {
                            if (switchingUid != null) return@clickable
                            if (account.expired) {
                                onPickExpired(account.username)
                                return@clickable
                            }
                            switchingUid = account.uid
                            scope.launch {
                                when (
                                    val result = app.auth.switchToAccount(account.uid)
                                ) {
                                    is com.tuxunchat.android.data.SwitchResult.Ok ->
                                        onSwitched(result.profile)
                                    is com.tuxunchat.android.data.SwitchResult.Failed -> {
                                        switchingUid = null
                                        onSwitchFailed(result.message)
                                    }
                                }
                            }
                        }
                    )
                    if (index < accounts.lastIndex) {
                        HorizontalDivider(modifier = Modifier.padding(start = 72.dp))
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        OutlinedButton(
            onClick = onUseOtherAccount,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.auth_use_other_account))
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
    expiredNotice: Boolean = false,
    // §59.21: the accounts-view exits (see AuthScreen).
    accountsAvailable: Boolean = false,
    onShowAccounts: () -> Unit = {},
    onClearPrefill: () -> Unit = {},
    // §75.5: the two-in-one login code entry (login mode only).
    onScanLoginQr: () -> Unit = {}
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
    // the password field. §59.21: keyed on the prefill itself, so
    // picking a different expired account in the accounts view
    // re-applies it.
    LaunchedEffect(prefillUsername, expiredNotice) {
        if (prefillUsername.isNotBlank()) {
            // §59.23: mode FIRST, value second — no frame may ever
            // judge a login value while the form still sits in
            // Register mode.
            viewModel.setMode(AuthMode.Login)
            viewModel.setUsername(prefillUsername)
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
        // §59.21: an explicit way back to the accounts view when
        // this form was reached from an expired account.
        if (accountsAvailable && prefillUsername.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onShowAccounts) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(
                            R.string.auth_accounts_title
                        )
                    )
                }
                Text(
                    text = stringResource(R.string.auth_accounts_title),
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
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
                if (isRegister) {
                    // §59.22: registration asks for a NICKNAME, not a
                    // "username" — the login identity is the TChatID
                    // field below.
                    OutlinedTextField(
                        value = state.nickname,
                        onValueChange = viewModel::setNickname,
                        label = { Text(stringResource(R.string.auth_nickname_label)) },
                        leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                        singleLine = true,
                        isError = state.nicknameError != null,
                        supportingText = state.nicknameError?.let { err -> { Text(err) } },
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = state.username,
                        onValueChange = viewModel::setUsername,
                        label = { Text(stringResource(R.string.auth_account_label)) },
                        leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                        singleLine = true,
                        isError = state.usernameError != null,
                        supportingText = {
                            // §24.2/§59.22: the field takes the
                            // TChatID (legacy login names still
                            // resolve server-side; the copy only
                            // advertises the TChatID).
                            val err = state.usernameError
                            if (err != null) {
                                Text(err)
                            } else {
                                Text(stringResource(R.string.auth_login_id_hint))
                            }
                        },
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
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
        // §75.5: scan a login code instead of typing — login
        // mode only; registration has nothing to scan into.
        if (!isRegister) {
            TextButton(onClick = onScanLoginQr) {
                Text(stringResource(R.string.auth_login_qr))
            }
        }
        // §59.21: the two remaining exits — the saved-accounts
        // view, and (while a prefill is showing) a blank form for
        // a different account. Neither strands the user here.
        if (accountsAvailable) {
            TextButton(onClick = onShowAccounts) {
                Text(stringResource(R.string.auth_accounts_title))
            }
        }
        if (prefillUsername.isNotBlank()) {
            TextButton(onClick = onClearPrefill) {
                Text(stringResource(R.string.auth_use_other_account))
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

/**
 * Post-registration code reveal (§75.9): the recovery-password
 * step is retired — the account's 32-digit code is generated for
 * the key the registration just created, shown big with its key
 * code, and the finish button stays gated on the saved-it
 * checkbox, exactly the discipline the old step taught.
 */
@Composable
fun CodeRevealStep(
    app: TuxunChatApp,
    profile: Profile?,
    notice: String? = null,
    onDone: () -> Unit
) {
    var code by remember { mutableStateOf(app.keyVault.accountCode()) }
    var savedChecked by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        if (code == null) {
            val fresh = profile ?: app.auth.currentProfile()
            if (fresh != null) {
                code = runCatching { app.auth.ensureAccountCode(fresh) }.getOrNull()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp)
    ) {
        Text(
            text = stringResource(R.string.auth_code_title),
            style = MaterialTheme.typography.headlineSmall
        )
        if (notice != null) {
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
            text = stringResource(R.string.auth_code_desc),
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (code != null) {
                    val bitmap = remember(code) {
                        com.tuxunchat.android.util.QrBitmap.encode(
                            com.tuxunchat.android.util.KeyQrContent.build(code!!), 720
                        )
                    }
                    if (bitmap != null) {
                        androidx.compose.foundation.Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.keyqr_title),
                            modifier = Modifier.size(220.dp)
                        )
                    }
                    Text(
                        text = com.tuxunchat.android.crypto.AccountCodeLogic
                            .grouped(code!!),
                        style = MaterialTheme.typography.titleLarge
                    )
                }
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
                        text = stringResource(R.string.auth_code_saved_check),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
        }
        Button(
            onClick = {
                app.haptics.perform(HapticLevel.L3)
                onDone()
            },
            enabled = savedChecked && code != null,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 24.dp)
                .heightIn(min = 56.dp)
        ) {
            Text(stringResource(R.string.auth_code_finish))
        }
    }
}
