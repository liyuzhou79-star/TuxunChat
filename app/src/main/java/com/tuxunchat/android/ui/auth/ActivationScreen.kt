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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.Validation
import kotlinx.coroutines.launch

/** Gate shown to signed-in accounts that have not redeemed an invite code yet. */
@Composable
fun ActivationScreen(
    app: TuxunChatApp,
    profile: Profile?,
    onActivated: () -> Unit,
    onLogout: () -> Unit
) {
    var code by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // §24.1: before asking for anything, re-check the server once.
    // A code redeemed during registration can leave this screen
    // holding a stale unactivated profile; if the server already
    // says activated, walk straight through — the code is collected
    // exactly once in the whole flow, never re-asked here.
    var checking by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    val emptyCodeText = stringResource(R.string.auth_activation_empty)
    val badCodeText = stringResource(R.string.auth_activation_bad)
    val limitedText = stringResource(R.string.auth_activation_limited)
    val retryText = stringResource(R.string.auth_activation_retry)

    LaunchedEffect(Unit) {
        val fresh = app.auth.currentProfile(forceRefresh = true)
        checking = false
        if (fresh?.activated == true) {
            onActivated()
        }
    }

    if (checking) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            CircularProgressIndicator()
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(stringResource(R.string.auth_activation_title), style = MaterialTheme.typography.headlineSmall)
        Text(
            if (profile != null) {
                    stringResource(R.string.auth_activation_body_named, profile.shownName)
                } else {
                    stringResource(R.string.auth_activation_body)
                },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Card(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it; error = null },
                    label = { Text(stringResource(R.string.auth_invite_code)) },
                    leadingIcon = { Icon(Icons.Filled.Key, contentDescription = null) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { err -> { Text(err) } },
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        Button(
            onClick = {
                if (Validation.normalizeInviteCode(code).isEmpty()) {
                    error = emptyCodeText
                    app.haptics.perform(HapticLevel.L4)
                    return@Button
                }
                working = true
                error = null
                scope.launch {
                    val call = app.auth.redeemInviteCodeOutcome(code)
                    // §75.13 (the yz case, §24.1's authority rule
                    // applied to the submit path): whatever the
                    // local call reported, the server's activated
                    // flag decides. A response lost after the
                    // server committed — or a re-tap of the code
                    // the user's own first tap consumed — must
                    // walk straight through, never show "wrong or
                    // already used". One delayed second re-read
                    // covers commit-visibility lag on the UNKNOWN
                    // path before any message is shown.
                    var fresh = app.auth.currentProfile(forceRefresh = true)
                    if (fresh?.activated != true &&
                        call == com.tuxunchat.android.data.RedeemLogic.CallResult.UNKNOWN
                    ) {
                        kotlinx.coroutines.delay(700)
                        fresh = app.auth.currentProfile(forceRefresh = true)
                    }
                    working = false
                    when (
                        com.tuxunchat.android.data.RedeemLogic.verdict(
                            call, fresh?.activated == true
                        )
                    ) {
                        com.tuxunchat.android.data.RedeemLogic.Verdict.PASS -> {
                            app.haptics.perform(HapticLevel.L3)
                            onActivated()
                        }
                        com.tuxunchat.android.data.RedeemLogic.Verdict.LIMITED -> {
                            // §34.1: a lockout is not a bad code.
                            error = limitedText
                            app.haptics.perform(HapticLevel.L4)
                        }
                        com.tuxunchat.android.data.RedeemLogic.Verdict.RETRY -> {
                            error = retryText
                            app.haptics.perform(HapticLevel.L4)
                        }
                        com.tuxunchat.android.data.RedeemLogic.Verdict.BAD_CODE -> {
                            error = badCodeText
                            app.haptics.perform(HapticLevel.L4)
                        }
                    }
                }
            },
            enabled = !working,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
        ) {
            if (working) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp
                )
            } else {
                Text(stringResource(R.string.auth_activate))
            }
        }
        TextButton(onClick = onLogout) {
            Text(stringResource(R.string.settings_logout))
        }
    }
}
