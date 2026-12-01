package com.tuxunchat.android.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.crypto.RecoveryLogic
import com.tuxunchat.android.data.AuthOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

/**
 * Key recovery on a new device / after reinstall: this device holds
 * no identity, but the server profile carries a backup blob sealed
 * with the recovery password. Restoring brings back the ORIGINAL
 * keypair (public key unchanged), so old messages decrypt again.
 * The escape hatch — minting a new key — sits behind a plain warning.
 *
 * Since 1.9.2 this screen also serves the mismatch case (audit C3):
 * the device DOES hold an identity, but not the one the profile
 * advertises. The copy branches on which situation brought the user
 * here, and when there is no backup at all the password card is
 * hidden (there is nothing it could open).
 */
@Composable
fun KeyRecoveryScreen(
    app: TuxunChatApp,
    profile: Profile,
    onRecovered: (Profile) -> Unit,
    onLogout: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var failedAttempts by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showNewKeyDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val notConfiguredText = stringResource(R.string.auth_recovery_not_configured)
    val hasBackup = !profile.keyBackup.isNullOrBlank()
    val mismatch = app.auth.identityMismatch(profile)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp)
    ) {
        Text(text = stringResource(R.string.auth_recovery_title), style = MaterialTheme.typography.headlineSmall)
        Text(
            text = stringResource(
                when {
                    mismatch && hasBackup -> R.string.auth_recovery_mismatch_backup
                    mismatch -> R.string.auth_recovery_mismatch_nobackup
                    hasBackup -> R.string.auth_recovery_fresh_backup
                    else -> R.string.auth_recovery_fresh_nobackup
                }
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
        if (hasBackup) {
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
                        value = password,
                        onValueChange = {
                            password = it
                            error = null
                        },
                        label = { Text(stringResource(R.string.auth_recovery_password)) },
                        leadingIcon = { Icon(Icons.Filled.Key, contentDescription = null) },
                        singleLine = true,
                        isError = error != null,
                        supportingText = error?.let { err -> { Text(err) } },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Button(
                onClick = {
                    if (password.isEmpty() || working) return@Button
                    working = true
                    error = null
                    scope.launch {
                        val ok = app.auth.tryRestoreFromBackup(profile, password)
                        working = false
                        if (ok) {
                            app.haptics.perform(HapticLevel.L3)
                            onRecovered(profile)
                        } else {
                            failedAttempts += 1
                            error = when (
                                val hint = RecoveryLogic.failureHint(failedAttempts)
                            ) {
                                RecoveryLogic.FailureHint.First ->
                                    com.tuxunchat.android.util.Str.get(
                                        R.string.recovery_hint_1
                                    )
                                is RecoveryLogic.FailureHint.Again ->
                                    com.tuxunchat.android.util.Str.get(
                                        R.string.recovery_hint_n, hint.attempts
                                    )
                            }
                            app.haptics.perform(HapticLevel.L4)
                        }
                    }
                },
                enabled = password.isNotEmpty() && !working,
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
                    Text(stringResource(R.string.auth_recovery_working), modifier = Modifier.padding(start = 12.dp))
                } else {
                    Text(stringResource(R.string.auth_recovery_submit))
                }
            }
        }
        TextButton(
            onClick = { showNewKeyDialog = true },
            modifier = Modifier.padding(top = 8.dp)
        ) {
            Text(
                if (hasBackup) stringResource(R.string.auth_recovery_forgot) else stringResource(R.string.auth_recovery_new_key)
            )
        }
        TextButton(onClick = onLogout) {
            Text(stringResource(R.string.auth_recovery_switch_account))
        }
    }

    if (showNewKeyDialog) {
        AlertDialog(
            onDismissRequest = { showNewKeyDialog = false },
            title = { Text(stringResource(R.string.auth_recovery_dialog_title)) },
            text = {
                Text(stringResource(R.string.auth_recovery_dialog_body))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showNewKeyDialog = false
                        working = true
                        scope.launch {
                            when (val outcome = app.auth.adoptNewIdentity(profile)) {
                                is AuthOutcome.Success -> {
                                    app.haptics.perform(HapticLevel.L3)
                                    onRecovered(outcome.profile)
                                }
                                is AuthOutcome.Failure -> {
                                    working = false
                                    error = outcome.message
                                    app.haptics.perform(HapticLevel.L4)
                                }
                                else -> {
                                    working = false
                                    error = notConfiguredText
                                    app.haptics.perform(HapticLevel.L4)
                                }
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.auth_recovery_generate), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewKeyDialog = false }) {
                    Text(stringResource(R.string.auth_recovery_think))
                }
            }
        )
    }
}
