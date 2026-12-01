package com.tuxunchat.android.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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

    val hasBackup = !profile.keyBackup.isNullOrBlank()
    val mismatch = app.auth.identityMismatch(profile)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp)
    ) {
        Text(text = "找回你的加密密钥", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = when {
                mismatch && hasBackup ->
                    "这台手机上的密钥，和你账号现在用的对不上（可能是在另一台手机上" +
                        "生成过新密钥）。服务器上存着一份用恢复密码锁好的备份，" +
                        "把恢复密码输进来，就能换回账号现在用的那把，聊天记录也能解开。"
                mismatch ->
                    "这台手机上的密钥，和你账号现在用的对不上（可能是在另一台手机上" +
                        "生成过新密钥），而且服务器上没有密钥备份，没法从备份找回。" +
                        "只能在本机生成新密钥，或者先去那台手机上做一次备份再回来。"
                hasBackup ->
                    "这台手机上还没有你的加密密钥。好消息是：服务器上存着一份你以前用" +
                        "恢复密码锁好的密钥备份。把恢复密码输进来，就能把原来的密钥找回来，" +
                        "以前的聊天记录也能重新解开。"
                else ->
                    "这台手机上还没有你的加密密钥，服务器上也没有密钥备份。" +
                        "只能生成一把新密钥继续用。"
            },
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
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            error = null
                        },
                        label = { Text("恢复密码") },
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
                            error = RecoveryLogic.failureHint(failedAttempts)
                            app.haptics.perform(HapticLevel.L4)
                        }
                    }
                },
                enabled = password.isNotEmpty() && !working,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp)
                    .height(56.dp)
            ) {
                if (working) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Text("正在找回…", modifier = Modifier.padding(start = 12.dp))
                } else {
                    Text("用这个密码找回密钥")
                }
            }
        }
        TextButton(
            onClick = { showNewKeyDialog = true },
            modifier = Modifier.padding(top = 8.dp)
        ) {
            Text(
                if (hasBackup) "恢复密码想不起来了，生成新密钥" else "生成新密钥，继续使用"
            )
        }
        TextButton(onClick = onLogout) {
            Text("换个账号登录")
        }
    }

    if (showNewKeyDialog) {
        AlertDialog(
            onDismissRequest = { showNewKeyDialog = false },
            title = { Text("真的要生成新密钥？") },
            text = {
                Text(
                    "生成新密钥之后，这台手机会用一把全新的钥匙。代价说清楚：" +
                        "以前的聊天记录再也解不开了（会显示「这条消息解不开」），" +
                        "好友那边看到的也会是新钥匙。恢复密码只要还有一点印象，" +
                        "都建议先多试几次。"
                )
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
                                    error = "服务器还没配置好，暂时恢复不了"
                                    app.haptics.perform(HapticLevel.L4)
                                }
                            }
                        }
                    }
                ) {
                    Text("生成新密钥", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewKeyDialog = false }) {
                    Text("再想想密码")
                }
            }
        )
    }
}
