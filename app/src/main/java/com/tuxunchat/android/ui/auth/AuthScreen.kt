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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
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
    onNeedsRecovery: (Profile) -> Unit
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
                onNeedsRecovery = onNeedsRecovery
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
    onNeedsRecovery: (Profile) -> Unit
) {
    var passwordVisible by remember { mutableStateOf(false) }
    val isRegister = state.mode == AuthMode.Register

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
            text = if (isRegister) "和朋友们的小圈子，消息端到端加密" else "欢迎回来",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )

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
                    text = "服务器还没配置好：这个版本还没填服务器钥匙，" +
                        "注册和登录暂时用不了，填好就能正常用了。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(16.dp)
                )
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
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                OutlinedTextField(
                    value = state.username,
                    onValueChange = viewModel::setUsername,
                    label = { Text("用户名") },
                    leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                    singleLine = true,
                    isError = state.usernameError != null,
                    supportingText = state.usernameError?.let { err -> { Text(err) } },
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = state.password,
                    onValueChange = viewModel::setPassword,
                    label = { Text("密码") },
                    leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (passwordVisible) "隐藏密码" else "显示密码"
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
                    modifier = Modifier.fillMaxWidth()
                )
                AnimatedVisibility(visible = isRegister) {
                    OutlinedTextField(
                        value = state.inviteCode,
                        onValueChange = viewModel::setInviteCode,
                        label = { Text("邀请码") },
                        leadingIcon = { Icon(Icons.Filled.Key, contentDescription = null) },
                        singleLine = true,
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
            enabled = !state.submitting,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 24.dp)
                .height(56.dp)
        ) {
            if (state.submitting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp
                )
                Text(
                    text = if (isRegister) "正在生成加密密钥…" else "登录中…",
                    modifier = Modifier.padding(start = 12.dp)
                )
            } else {
                Text(if (isRegister) "注册" else "登录")
            }
        }

        TextButton(
            onClick = {
                viewModel.setMode(if (isRegister) AuthMode.Login else AuthMode.Register)
            },
            modifier = Modifier.padding(top = 8.dp)
        ) {
            Text(if (isRegister) "已有账号，去登录" else "还没有账号，去注册")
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
    finishLabel: String = "完成，进入 TuxunChat",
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

    val passwordError = if (recoveryPassword.isNotEmpty()) {
        Validation.passwordError(recoveryPassword)
    } else {
        null
    }
    val confirmError = if (recoveryConfirm.isNotEmpty() && recoveryConfirm != recoveryPassword) {
        "两次输的密码不一样"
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
        Text(text = "备份你的密钥", style = MaterialTheme.typography.headlineSmall)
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
            text = "你的加密密钥只存在这台手机里。设一个恢复密码，密钥会被它加密备份；" +
                "以后换手机，靠这个密码就能把密钥找回来。密码丢了，备份就解不开，谁也帮不了你。",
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
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                OutlinedTextField(
                    value = recoveryPassword,
                    onValueChange = { recoveryPassword = it },
                    label = { Text("恢复密码（至少 8 位）") },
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
                    label = { Text("再输一次恢复密码") },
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
                        text = "我已保存好恢复密码",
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
                        error = "没找到本机密钥，重启应用再试一次"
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
                        uploadNote = "备份已经存到这台手机上了，但传到服务器这一步没成功" +
                            "（可能服务器还没升级完）。换手机恢复要用到服务器上那份，" +
                            "等服务器弄好后，到「设置 → 密钥备份与恢复」里再存一次就行。"
                    }
                }
            },
            enabled = canContinue || uploadNote != null,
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
            } else {
                Text(if (uploadNote != null) "知道了" else finishLabel)
            }
        }
    }
}
