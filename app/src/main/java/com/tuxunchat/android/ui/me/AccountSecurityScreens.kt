package com.tuxunchat.android.ui.me

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.crypto.AccountCodeLogic
import com.tuxunchat.android.crypto.KeyBackupList
import com.tuxunchat.android.crypto.KeyBackupSyncLogic
import com.tuxunchat.android.crypto.PublicKeyFingerprint
import com.tuxunchat.android.data.AuthOutcome
import com.tuxunchat.android.data.LoginQrLogic
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.CodeScannerScreen
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageSaver
import com.tuxunchat.android.util.KeyQrContent
import com.tuxunchat.android.util.LoginQrContent
import com.tuxunchat.android.util.QrBitmap
import com.tuxunchat.android.util.Str
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The consolidated account & security hub (design card §75.9):
 * one menu for the account code and key code, the login code,
 * the account password, chat records and key status — replacing
 * the backup / fingerprint / change-password entries that used
 * to be scattered across the account settings page.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AccountSecurityScreen(
    app: TuxunChatApp,
    profile: Profile,
    onOpenKeyQr: () -> Unit,
    onOpenChangePassword: () -> Unit,
    onOpenDataExport: () -> Unit,
    onOpenDataSettings: () -> Unit,
    onOpenEncryptionInfo: () -> Unit,
    onProfileUpdated: (Profile) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var currentProfile by remember { mutableStateOf(profile) }
    var code by remember { mutableStateOf(app.keyVault.accountCode()) }
    var backupEntries by remember { mutableStateOf(0) }
    // §148.6: true while this device's code has not reached the
    // server list — the stranded era the key page now heals and
    // warns about, instead of silently leaving behind.
    var backupStranded by remember { mutableStateOf(false) }
    var loginPayload by remember { mutableStateOf(app.keyVault.loginQrPayload()) }
    var loginStale by remember { mutableStateOf(app.keyVault.loginQrStale()) }
    var showRestore by remember { mutableStateOf(false) }
    var showRefresh by remember { mutableStateOf(false) }
    var showLoginSetup by remember { mutableStateOf(false) }
    var showLoginView by remember { mutableStateOf(false) }
    var confirmDisableLogin by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var scanTarget by remember { mutableStateOf<String?>(null) }
    val copiedText = stringResource(R.string.sec_code_copied)
    val clipLabel = stringResource(R.string.sec_title)

    // §75.10: opening the hub is a migration trigger — an account
    // without a code yet gets one minted for its CURRENT key.
    // §148.6: every open also reconciles — the old code only
    // minted when no local code existed, so a backup upload that
    // failed once (62 F4's stranded era) never healed on a key-page
    // visit even though the refresh notice promised it would.
    // ensureAccountCode is cheap when healthy (a local tag compare,
    // no network) and only fetches + re-uploads when the local
    // tag is missing server-side.
    LaunchedEffect(Unit) {
        val fresh = app.auth.currentProfile() ?: currentProfile
        currentProfile = fresh
        val localCode = code ?: app.keyVault.accountCode()
        val localTag = localCode?.let { AccountCodeLogic.tag(it) }
        val preStranded = KeyBackupSyncLogic.shouldReupload(
            localTag,
            KeyBackupList.parse(fresh.keyBackup).map { it.tag }
        )
        val ensured = runCatching { app.auth.ensureAccountCode(fresh) }.getOrNull()
        if (ensured != null) code = ensured
        if (preStranded) {
            // Confirm the heal against a fresh server read — the
            // cached profile may still carry the pre-upload list,
            // and a stale read would cry wolf. When the read
            // itself fails, keep the warning rather than claim
            // the backup is fine.
            val reloaded = app.friends.profileById(fresh.id, forceRefresh = true)
            val reloadedProfile = (reloaded as? RepoOutcome.Ok)?.value
            if (reloadedProfile != null) {
                currentProfile = reloadedProfile
                backupEntries = KeyBackupList.parse(reloadedProfile.keyBackup).size
                backupStranded = KeyBackupSyncLogic.shouldReupload(
                    localTag,
                    KeyBackupList.parse(reloadedProfile.keyBackup).map { it.tag }
                )
            } else {
                backupEntries = KeyBackupList.parse(fresh.keyBackup).size
                backupStranded = true
            }
        } else {
            val after = app.auth.currentProfile() ?: fresh
            currentProfile = after
            backupEntries = KeyBackupList.parse(after.keyBackup).size
            backupStranded = false
        }
    }

    fun copyCode() {
        val value = code ?: return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
            as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(clipLabel, value))
        Toast.makeText(context, copiedText, Toast.LENGTH_SHORT).show()
        app.haptics.perform(HapticLevel.L2)
    }

    DetailScaffold(title = stringResource(R.string.sec_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            // ① Code & key code.
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            stringResource(R.string.sec_code_card_title),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    Text(
                        stringResource(R.string.sec_code_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (code != null) {
                        Text(
                            text = AccountCodeLogic.grouped(code!!),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { copyCode() },
                                    onLongClick = { copyCode() }
                                )
                        )
                    } else {
                        Text(
                            stringResource(R.string.sec_code_none),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Text(
                        stringResource(R.string.sec_code_why_random),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // §148.6: the code is on this phone but has not
                    // reached the server yet — say so in red under
                    // the code, and only while the heal has not
                    // landed. Healthy visits never show this line.
                    if (backupStranded) {
                        Text(
                            stringResource(R.string.sec_backup_stranded),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { copyCode() },
                            enabled = code != null
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null)
                            Text(
                                stringResource(R.string.sec_code_copy),
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                onOpenKeyQr()
                            },
                            enabled = code != null
                        ) {
                            Icon(Icons.Filled.QrCode, contentDescription = null)
                            Text(
                                stringResource(R.string.sec_view_key_qr),
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showRestore = true }) {
                            Text(stringResource(R.string.sec_restore_by_code))
                        }
                        OutlinedButton(onClick = { showRefresh = true }) {
                            Icon(Icons.Filled.Refresh, contentDescription = null)
                            Text(
                                stringResource(R.string.sec_refresh_key),
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                    }
                }
            }
            // ② Login code.
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.QrCode,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            stringResource(R.string.sec_login_card_title),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    Text(
                        stringResource(R.string.sec_login_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        stringResource(R.string.sec_login_qr_password_role),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (loginStale && loginPayload != null) {
                        Text(
                            stringResource(R.string.sec_login_stale),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (loginPayload == null) {
                        Button(
                            onClick = { showLoginSetup = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.sec_login_enable))
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showLoginView = true }) {
                                Text(stringResource(R.string.sec_login_view))
                            }
                            OutlinedButton(onClick = { showLoginSetup = true }) {
                                Text(stringResource(R.string.sec_login_change_password))
                            }
                            OutlinedButton(
                                onClick = { confirmDisableLogin = true }
                            ) {
                                Text(stringResource(R.string.sec_login_disable))
                            }
                        }
                    }
                }
            }
            // ③ Account password.
            Card {
                ListItem(
                    headlineContent = {
                        Text(stringResource(R.string.sec_password_card_title))
                    },
                    leadingContent = {
                        Icon(Icons.Filled.Lock, contentDescription = null)
                    },
                    trailingContent = {
                        Icon(Icons.Filled.ChevronRight, contentDescription = null)
                    },
                    colors = CardRowColors(),
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenChangePassword()
                    }
                )
            }
            // ④ Chat records.
            Card {
                Column {
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.sec_records_export))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.Storage, contentDescription = null)
                        },
                        trailingContent = {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        },
                        colors = CardRowColors(),
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenDataExport()
                        }
                    )
                    GroupDivider(56.dp)
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.sec_records_data))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.Storage, contentDescription = null)
                        },
                        trailingContent = {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        },
                        colors = CardRowColors(),
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenDataSettings()
                        }
                    )
                }
            }
            // ⑤ Key status.
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        stringResource(R.string.sec_status_card_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    val publicKey = app.keyVault.publicKeyBase64()
                        ?: currentProfile.publicKey
                    val fingerprint = remember(publicKey) {
                        if (publicKey.isBlank()) {
                            null
                        } else {
                            PublicKeyFingerprint.ofBase64(publicKey)
                        }
                    }
                    Text(
                        stringResource(R.string.sec_status_fingerprint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (fingerprint != null) {
                        Text(fingerprint, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        stringResource(
                            R.string.sec_status_ring, app.keyVault.archivedCount()
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        stringResource(R.string.sec_status_backup, backupEntries),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedButton(onClick = {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenEncryptionInfo()
                    }) {
                        Text(stringResource(R.string.sec_status_info))
                    }
                }
            }
        }
    }

    if (showRestore) {
        CodeRestoreDialog(
            app = app,
            profile = currentProfile,
            onDismiss = { showRestore = false },
            onScanRequest = {
                showRestore = false
                scanTarget = "restore"
                scanning = true
            },
            onResult = { result ->
                showRestore = false
                val message = when (result) {
                    com.tuxunchat.android.data.AuthRepository.CodeRestoreResult
                        .RestoredCurrent -> R.string.restore_done_current
                    com.tuxunchat.android.data.AuthRepository.CodeRestoreResult
                        .RestoredArchived -> R.string.restore_done_archived
                    com.tuxunchat.android.data.AuthRepository.CodeRestoreResult
                        .AlreadyHeld -> R.string.restore_done_held
                    com.tuxunchat.android.data.AuthRepository.CodeRestoreResult
                        .WrongCode -> R.string.restore_wrong
                }
                Toast.makeText(context, Str.get(message), Toast.LENGTH_LONG).show()
                code = app.keyVault.accountCode()
            }
        )
    }
    if (showRefresh) {
        RefreshKeyDialog(
            app = app,
            profile = currentProfile,
            oldCode = code,
            onDismiss = { showRefresh = false },
            onRefreshed = { updated ->
                showRefresh = false
                currentProfile = updated
                code = app.keyVault.accountCode()
                loginStale = app.keyVault.loginQrStale()
                onProfileUpdated(updated)
            }
        )
    }
    if (showLoginSetup) {
        LoginQrSetupDialog(
            app = app,
            profile = currentProfile,
            changing = loginPayload != null,
            onDismiss = { showLoginSetup = false },
            onDone = {
                showLoginSetup = false
                loginPayload = app.keyVault.loginQrPayload()
                loginStale = app.keyVault.loginQrStale()
                Toast.makeText(
                    context, Str.get(R.string.loginqr_done), Toast.LENGTH_SHORT
                ).show()
            }
        )
    }
    if (showLoginView && loginPayload != null) {
        LoginQrViewDialog(
            app = app,
            sealedPayload = loginPayload!!,
            stale = loginStale,
            onDismiss = { showLoginView = false }
        )
    }
    if (confirmDisableLogin) {
        AlertDialog(
            onDismissRequest = { confirmDisableLogin = false },
            title = { Text(stringResource(R.string.sec_login_card_title)) },
            text = { Text(stringResource(R.string.loginqr_disable_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDisableLogin = false
                    app.keyVault.clearLoginQr()
                    loginPayload = null
                    loginStale = false
                }) {
                    Text(
                        stringResource(R.string.sec_login_disable),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDisableLogin = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
    if (scanning) {
        CodeScannerScreen(
            app = app,
            title = stringResource(R.string.restore_title),
            onBack = { scanning = false },
            onDecoded = { content ->
                scanning = false
                val scanned = KeyQrContent.parseCode(content)
                if (scanned == null) {
                    Toast.makeText(
                        context, Str.get(R.string.auth_login_qr_not_key),
                        Toast.LENGTH_LONG
                    ).show()
                } else if (scanTarget == "restore") {
                    scope.launch {
                        val result = app.auth.restoreWithCode(currentProfile, scanned)
                        val message = when (result) {
                            com.tuxunchat.android.data.AuthRepository
                                .CodeRestoreResult.RestoredCurrent ->
                                R.string.restore_done_current
                            com.tuxunchat.android.data.AuthRepository
                                .CodeRestoreResult.RestoredArchived ->
                                R.string.restore_done_archived
                            com.tuxunchat.android.data.AuthRepository
                                .CodeRestoreResult.AlreadyHeld ->
                                R.string.restore_done_held
                            com.tuxunchat.android.data.AuthRepository
                                .CodeRestoreResult.WrongCode -> R.string.restore_wrong
                        }
                        Toast.makeText(
                            context, Str.get(message), Toast.LENGTH_LONG
                        ).show()
                        code = app.keyVault.accountCode()
                    }
                }
            }
        )
    }
}

/** The key code page (§75.2): the picture IS the key — say so, and let it be saved. */
@Composable
fun KeyQrScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val code = app.keyVault.accountCode()
    var note by remember { mutableStateOf<String?>(null) }
    val savedText = stringResource(R.string.keyqr_saved)
    val failedText = stringResource(R.string.keyqr_save_failed)
    DetailScaffold(title = stringResource(R.string.keyqr_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (code != null) {
                        val bitmap = remember(code) {
                            QrBitmap.encode(KeyQrContent.build(code), 720)
                        }
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = stringResource(R.string.keyqr_title),
                                modifier = Modifier.size(260.dp)
                            )
                        }
                        Text(
                            AccountCodeLogic.grouped(code),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        stringResource(R.string.keyqr_warning),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    if (note != null) {
                        Text(note!!, style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(
                        onClick = {
                            if (code == null) return@Button
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    val bitmap = QrBitmap.encode(
                                        KeyQrContent.build(code), 1080
                                    ) ?: return@withContext false
                                    val out = ByteArrayOutputStream()
                                    bitmap.compress(
                                        android.graphics.Bitmap.CompressFormat.PNG,
                                        100, out
                                    )
                                    ImageSaver.saveToGallery(context, out.toByteArray())
                                }
                                note = if (ok) savedText else failedText
                                app.haptics.perform(
                                    if (ok) HapticLevel.L3 else HapticLevel.L4
                                )
                            }
                        },
                        enabled = code != null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.keyqr_save_album))
                    }
                }
            }
        }
    }
}

/**
 * Restore-a-key-by-code dialog (§75.1): type or paste the 32
 * digits, or hand over to the scanner. Shared by the security
 * hub, the recovery screen's prompt and the in-chat recovery
 * prompt (§75.8). A wrong code stays in the dialog as an inline
 * error; every other outcome is reported to the host.
 */
@Composable
fun CodeRestoreDialog(
    app: TuxunChatApp,
    profile: Profile,
    onDismiss: () -> Unit,
    onScanRequest: () -> Unit,
    onResult: (com.tuxunchat.android.data.AuthRepository.CodeRestoreResult) -> Unit
) {
    var input by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(R.string.restore_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it; wrong = false },
                    label = { Text(stringResource(R.string.restore_code_label)) },
                    singleLine = true,
                    isError = wrong,
                    supportingText = {
                        Text(
                            if (wrong) {
                                stringResource(R.string.restore_wrong)
                            } else {
                                stringResource(R.string.restore_hint)
                            }
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = onScanRequest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.QrCode, contentDescription = null)
                    Text(
                        stringResource(R.string.restore_scan),
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working &&
                    AccountCodeLogic.normalize(input) != null,
                onClick = {
                    working = true
                    scope.launch {
                        val result = app.auth.restoreWithCode(profile, input)
                        working = false
                        if (result == com.tuxunchat.android.data.AuthRepository
                                .CodeRestoreResult.WrongCode
                        ) {
                            wrong = true
                            app.haptics.perform(HapticLevel.L4)
                        } else {
                            app.haptics.perform(HapticLevel.L3)
                            onResult(result)
                        }
                    }
                }
            ) {
                if (working) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                } else {
                    Text(stringResource(R.string.restore_submit))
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
 * Refresh flow (§75.4): the OLD code is put in the user's face
 * first, with a saved-it checkbox gating the action — old
 * history opens only with the old code (and this device's
 * keyring), and that must be understood before the key turns.
 */
@Composable
private fun RefreshKeyDialog(
    app: TuxunChatApp,
    profile: Profile,
    oldCode: String?,
    onDismiss: () -> Unit,
    onRefreshed: (Profile) -> Unit
) {
    var savedChecked by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var newCode by remember { mutableStateOf<String?>(null) }
    var refreshedProfile by remember { mutableStateOf<Profile?>(null) }
    var refreshNotice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(R.string.refresh_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (newCode == null) {
                    Text(stringResource(R.string.refresh_old_first))
                    if (oldCode != null) {
                        Text(
                            AccountCodeLogic.grouped(oldCode),
                            style = MaterialTheme.typography.titleLarge
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Checkbox(
                            checked = savedChecked,
                            onCheckedChange = { savedChecked = it }
                        )
                        Text(stringResource(R.string.refresh_saved_check))
                    }
                    if (failed) {
                        Text(
                            stringResource(R.string.refresh_failed),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    Text(stringResource(R.string.refresh_done))
                    Text(
                        AccountCodeLogic.grouped(newCode!!),
                        style = MaterialTheme.typography.titleLarge
                    )
                    // §125.1: the key is refreshed, but the new code
                    // has not reached the server yet — say so plainly
                    // instead of reporting a clean success.
                    refreshNotice?.let { notice ->
                        Text(
                            notice,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (newCode == null) {
                TextButton(
                    enabled = savedChecked && !working,
                    onClick = {
                        working = true
                        failed = false
                        scope.launch {
                            when (val outcome = app.auth.refreshIdentity(profile)) {
                                is AuthOutcome.Success -> {
                                    working = false
                                    newCode = app.keyVault.accountCode()
                                    refreshedProfile = outcome.profile
                                    refreshNotice = outcome.notice
                                    app.haptics.perform(HapticLevel.L3)
                                }
                                else -> {
                                    working = false
                                    failed = true
                                    app.haptics.perform(HapticLevel.L4)
                                }
                            }
                        }
                    }
                ) {
                    if (working) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    } else {
                        Text(stringResource(R.string.refresh_confirm))
                    }
                }
            } else {
                TextButton(onClick = {
                    val updated = refreshedProfile
                    if (updated != null) {
                        onRefreshed(updated)
                    } else {
                        onDismiss()
                    }
                }) {
                    Text(stringResource(R.string.auth_got_it))
                }
            }
        },
        dismissButton = {
            if (newCode == null) {
                TextButton(onClick = onDismiss, enabled = !working) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        }
    )
}

/**
 * Login-code setup (§75.5): the account password must verify
 * before a payload is sealed — the code carries the login
 * credential itself, so enabling it is a credential-grade act.
 * The same dialog re-seals the payload under a new code
 * password (change mode).
 */
@Composable
private fun LoginQrSetupDialog(
    app: TuxunChatApp,
    profile: Profile,
    changing: Boolean,
    onDismiss: () -> Unit,
    onDone: () -> Unit
) {
    var accountPassword by remember { mutableStateOf("") }
    var qrPassword by remember { mutableStateOf("") }
    var qrConfirm by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val verifyFailedText = stringResource(R.string.loginqr_verify_failed)
    val differText = stringResource(R.string.loginqr_passwords_differ)
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = {
            Text(
                stringResource(
                    if (changing) {
                        R.string.loginqr_change_title
                    } else {
                        R.string.loginqr_setup_title
                    }
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.sec_login_qr_password_role),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = accountPassword,
                    onValueChange = { accountPassword = it; error = null },
                    label = { Text(stringResource(R.string.loginqr_account_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password
                    ),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = qrPassword,
                    onValueChange = { qrPassword = it; error = null },
                    label = { Text(stringResource(R.string.loginqr_qr_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password
                    ),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = qrConfirm,
                    onValueChange = { qrConfirm = it; error = null },
                    label = { Text(stringResource(R.string.loginqr_qr_password_again)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password
                    ),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    Text(
                        error!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working && accountPassword.isNotEmpty() &&
                    qrPassword.isNotEmpty(),
                onClick = {
                    if (qrPassword != qrConfirm) {
                        error = differText
                        return@TextButton
                    }
                    working = true
                    error = null
                    scope.launch {
                        val verified = app.admin.verifyLoginPassword(
                            profile.username, accountPassword
                        )
                        if (verified !is RepoOutcome.Ok) {
                            working = false
                            error = verifyFailedText
                            app.haptics.perform(HapticLevel.L4)
                            return@launch
                        }
                        val email = app.auth.currentLoginEmail()
                        var keyCode = app.keyVault.accountCode()
                        if (keyCode == null) {
                            keyCode = runCatching {
                                app.auth.ensureAccountCode(profile)
                            }.getOrNull()
                        }
                        if (email == null || keyCode == null) {
                            working = false
                            error = verifyFailedText
                            app.haptics.perform(HapticLevel.L4)
                            return@launch
                        }
                        val sealed = withContext(Dispatchers.Default) {
                            LoginQrLogic.seal(
                                LoginQrLogic.Payload(
                                    email = email,
                                    password = accountPassword,
                                    code = keyCode
                                ),
                                qrPassword
                            )
                        }
                        app.keyVault.saveLoginQr(sealed)
                        working = false
                        app.haptics.perform(HapticLevel.L3)
                        onDone()
                    }
                }
            ) {
                if (working) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                } else {
                    Text(stringResource(R.string.common_save))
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

/** The saved login code, big, with its album save (§75.5). */
@Composable
private fun LoginQrViewDialog(
    app: TuxunChatApp,
    sealedPayload: String,
    stale: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    val savedText = stringResource(R.string.keyqr_saved)
    val failedText = stringResource(R.string.keyqr_save_failed)
    val content = remember(sealedPayload) { LoginQrContent.build(sealedPayload) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.loginqr_view_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val bitmap = remember(content) { QrBitmap.encode(content, 720) }
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.loginqr_view_title),
                        modifier = Modifier.size(240.dp)
                    )
                }
                if (stale) {
                    Text(
                        stringResource(R.string.sec_login_stale),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                if (note != null) {
                    Text(note!!, style = MaterialTheme.typography.bodyMedium)
                }
                Button(
                    onClick = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                val bmp = QrBitmap.encode(content, 1080)
                                    ?: return@withContext false
                                val out = ByteArrayOutputStream()
                                bmp.compress(
                                    android.graphics.Bitmap.CompressFormat.PNG,
                                    100, out
                                )
                                ImageSaver.saveToGallery(context, out.toByteArray())
                            }
                            note = if (ok) savedText else failedText
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.loginqr_save_album))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.auth_got_it))
            }
        }
    )
}
