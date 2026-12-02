package com.tuxunchat.android.ui.me

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.crypto.ChatExportCrypto
import com.tuxunchat.android.data.ChatExportLogic
import com.tuxunchat.android.data.ImportStats
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.util.HapticLevel
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.storage.storage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The settings card for chat-history export / import (design card
 * §14.2). Everything is local: the export is one password-sealed
 * file the user saves wherever they like; importing merges it into
 * this device's stores and never talks to the server.
 */
/**
 * Drops one account's cloud-backup bookkeeping (§63 F4): the
 * last-backup time and the reminder switch are keyed by uid
 * (audit U15) but nothing removed them when the account left the
 * device, so a removed account's backup state lingered as an
 * orphan in this prefs file.
 */
fun clearCloudBackupPrefs(context: android.content.Context, uid: String) {
    context.getSharedPreferences("cloud_backup", android.content.Context.MODE_PRIVATE)
        .edit()
        .remove("last_ms_$uid")
        .remove("remind_$uid")
        .apply()
}

/** Outcome of the capped import read (audit U6). */
private sealed interface ImportRead {
    data class Ok(val text: String) : ImportRead
    data object TooLarge : ImportRead
}

/** Hard cap for an imported export file; real exports are far below it. */
private const val IMPORT_MAX_BYTES = 64L * 1024 * 1024

/**
 * Streams [input] into a String, giving up with
 * [ImportRead.TooLarge] the moment the cap is passed instead of
 * holding an unbounded file in memory.
 */
private fun readImportTextCapped(input: java.io.InputStream): ImportRead {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > IMPORT_MAX_BYTES) return ImportRead.TooLarge
        out.write(buffer, 0, read)
    }
    return ImportRead.Ok(out.toByteArray().toString(Charsets.UTF_8))
}

@Composable
fun DataTransferCard(app: TuxunChatApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var pendingExportPassword by remember { mutableStateOf<String?>(null) }
    var importText by remember { mutableStateOf<String?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }
    var resultStats by remember { mutableStateOf<ImportStats?>(null) }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }

    val exportDoneText = stringResource(R.string.transfer_export_done)
    val exportFailedText = stringResource(R.string.transfer_export_failed)
    val fileUnreadableText = stringResource(R.string.transfer_file_unreadable)
    val fileNotExportText = stringResource(R.string.transfer_file_not_export)
    val fileTooLargeText = stringResource(R.string.transfer_file_too_large)
    val wrongOwnerText = stringResource(R.string.transfer_wrong_owner)
    val wrongPasswordText = stringResource(R.string.transfer_wrong_password)

    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val password = pendingExportPassword
        pendingExportPassword = null
        if (uri == null || password == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val text = app.chatExporter.exportText(password)
                    val stream = context.contentResolver.openOutputStream(uri)
                        ?: error("cannot open output")
                    stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }.isSuccess
            }
            busy = false
            if (ok) {
                app.haptics.perform(HapticLevel.L2)
                toast(exportDoneText)
            } else {
                app.haptics.perform(HapticLevel.L4)
                toast(exportFailedText)
            }
        }
    }

    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            // Audit U6: the import used to readBytes() the whole
            // picked file into memory — a huge or hostile file could
            // OOM the app. Stream it with a hard cap instead.
            val read = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        readImportTextCapped(input)
                    }
                }.getOrNull()
            }
            busy = false
            val text = (read as? ImportRead.Ok)?.text
            when {
                read is ImportRead.TooLarge -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast(fileTooLargeText)
                }
                text == null -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast(fileUnreadableText)
                }
                !ChatExportCrypto.isExportText(text) -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast(fileNotExportText)
                }
                else -> {
                    importText = text
                    showImportDialog = true
                }
            }
        }
    }

    Card {
        Column {
            ListItem(
                colors = CardRowColors(),
                headlineContent = { Text(stringResource(R.string.transfer_export_title)) },
                supportingContent = {
                    Text(stringResource(R.string.transfer_export_desc))
                },
                leadingContent = { Icon(Icons.Filled.Upload, contentDescription = null) },
                trailingContent = {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    } else {
                        Icon(Icons.Filled.ChevronRight, contentDescription = null)
                    }
                },
                modifier = Modifier.clickableRow {
                    if (!busy) {
                        app.haptics.perform(HapticLevel.L1)
                        showExportDialog = true
                    }
                }
            )
            GroupDivider(56.dp)
            ListItem(
                colors = CardRowColors(),
                headlineContent = { Text(stringResource(R.string.transfer_import_title)) },
                supportingContent = {
                    Text(stringResource(R.string.transfer_import_desc))
                },
                leadingContent = { Icon(Icons.Filled.Download, contentDescription = null) },
                trailingContent = {
                    Icon(Icons.Filled.ChevronRight, contentDescription = null)
                },
                modifier = Modifier.clickableRow {
                    if (!busy) {
                        app.haptics.perform(HapticLevel.L1)
                        com.tuxunchat.android.util.SafeLaunch.launch(
                            openDocument, arrayOf("application/octet-stream", "*/*")
                        )
                    }
                }
            )
        }
    }

    if (showExportDialog) {
        ExportPasswordDialog(
            onDismiss = { showExportDialog = false },
            onConfirm = { password ->
                showExportDialog = false
                pendingExportPassword = password
                val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                com.tuxunchat.android.util.SafeLaunch.launch(
                    createDocument, "tuxunchat-backup-$stamp.tcex"
                )
            }
        )
    }

    if (showImportDialog && importText != null) {
        ImportPasswordDialog(
            onDismiss = {
                showImportDialog = false
                importText = null
            },
            onConfirm = { password, reportError ->
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            app.chatExporter.importText(importText!!, password)
                        }.getOrNull()
                    }
                    busy = false
                    when (result) {
                        is com.tuxunchat.android.data.ChatExporter.ImportResult.Done -> {
                            app.haptics.perform(HapticLevel.L3)
                            showImportDialog = false
                            importText = null
                            resultStats = result.stats
                        }
                        // C8: the file belongs to another account —
                        // say exactly that instead of "wrong password".
                        com.tuxunchat.android.data.ChatExporter.ImportResult.WrongOwner -> {
                            app.haptics.perform(HapticLevel.L4)
                            reportError(wrongOwnerText)
                        }
                        else -> {
                            app.haptics.perform(HapticLevel.L4)
                            reportError(wrongPasswordText)
                        }
                    }
                }
            }
        )
    }

    if (resultStats != null) {
        val stats = resultStats!!
        AlertDialog(
            onDismissRequest = { resultStats = null },
            title = { Text(stringResource(R.string.transfer_import_done_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.transfer_import_done_body,
                        stats.chatAdded, stats.groupAdded, stats.favoritesAdded,
                        stats.draftsAdded, stats.remarksAdded
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { resultStats = null }) {
                    Text(stringResource(R.string.transfer_ok))
                }
            }
        )
    }
}

@Composable
private fun ExportPasswordDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var visible by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.transfer_export_dialog_title)) },
        text = {
            // §39.5: scrollable dialog text — buttons stay
            // reachable at fontScale 1.3 on short screens.
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    stringResource(
                        R.string.transfer_export_dialog_desc,
                        ChatExportLogic.MIN_PASSWORD_LENGTH
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                PasswordField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = stringResource(R.string.transfer_password),
                    visible = visible,
                    onToggleVisible = { visible = !visible }
                )
                PasswordField(
                    value = confirm,
                    onValueChange = { confirm = it; error = null },
                    label = stringResource(R.string.transfer_password_again),
                    visible = visible,
                    onToggleVisible = { visible = !visible }
                )
                if (error != null) {
                    Text(
                        error!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val problem = ChatExportLogic.validateExportPassword(password, confirm)
                if (problem != null) {
                    error = problem
                } else {
                    onConfirm(password)
                }
            }) { Text(stringResource(R.string.transfer_next)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

@Composable
private fun ImportPasswordDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, (String) -> Unit) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var visible by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.transfer_import_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PasswordField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = stringResource(R.string.transfer_password),
                    visible = visible,
                    onToggleVisible = { visible = !visible },
                    enabled = !checking
                )
                if (error != null) {
                    Text(
                        error!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (password.isEmpty() || checking) return@TextButton
                    checking = true
                    onConfirm(password) { message ->
                        checking = false
                        error = message
                    }
                },
                enabled = !checking
            ) { Text(if (checking) stringResource(R.string.transfer_opening) else stringResource(R.string.transfer_import)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !checking) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    enabled: Boolean = true
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (visible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (visible) stringResource(R.string.transfer_hide_password) else stringResource(R.string.transfer_show_password)
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    )
}

/**
 * Cloud backup card (§18.15): the same TCEX1 sealed export as the
 * local file flow, uploaded into the caller's own `backups` bucket
 * folder. The server only ever holds ciphertext; the password is
 * the only key, and the copy says so. Last-backup time and the
 * periodic-reminder switch live in a small local prefs file.
 */
@Composable
fun CloudBackupCard(app: TuxunChatApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.getSharedPreferences("cloud_backup", android.content.Context.MODE_PRIVATE)
    }
    var busy by remember { mutableStateOf(false) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var cloudImportText by remember { mutableStateOf<String?>(null) }
    var showCloudImportDialog by remember { mutableStateOf(false) }
    var resultStats by remember { mutableStateOf<ImportStats?>(null) }
    // Audit U15: last-backup time and the reminder switch describe
    // ONE account's backup state; on a shared phone the next
    // account used to inherit them. Keys carry the uid (the legacy
    // un-suffixed keys are the fallback while no account is bound).
    val backupUid = com.tuxunchat.android.data.AccountScope.currentUid
    val lastKey = if (backupUid != null) "last_ms_$backupUid" else "last_ms"
    val remindKey = if (backupUid != null) "remind_$backupUid" else "remind"
    var lastMs by remember {
        mutableStateOf(prefs.getLong(lastKey, 0L))
    }
    var remind by remember {
        mutableStateOf(prefs.getBoolean(remindKey, false))
    }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
    val doneText = stringResource(R.string.cloud_done)
    val failedText = stringResource(R.string.cloud_failed)
    val noneText = stringResource(R.string.cloud_none)
    val downloadFailedText = stringResource(R.string.cloud_download_failed)
    val wrongOwnerText = stringResource(R.string.transfer_wrong_owner)
    val wrongPasswordText = stringResource(R.string.transfer_wrong_password)

    fun myUid(): String? =
        com.tuxunchat.android.data.Backend.client?.auth?.currentUserOrNull()?.id

    Card {
        Column {
            ListItem(
                colors = CardRowColors(),
                headlineContent = { Text(stringResource(R.string.cloud_title)) },
                supportingContent = { Text(stringResource(R.string.cloud_desc)) }
            )
            if (remind && lastMs > 0 &&
                System.currentTimeMillis() - lastMs > 7L * 24 * 3600 * 1000
            ) {
                Text(
                    stringResource(R.string.cloud_overdue),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            Text(
                if (lastMs > 0) {
                    stringResource(
                        R.string.cloud_last,
                        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                            .format(Date(lastMs))
                    )
                } else {
                    stringResource(R.string.cloud_never)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            ListItem(
                colors = CardRowColors(),
                headlineContent = { Text(stringResource(R.string.cloud_backup_now)) },
                leadingContent = {
                    Icon(
                        Icons.Filled.Upload,
                        contentDescription = null
                    )
                },
                trailingContent = {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    } else {
                        Icon(Icons.Filled.ChevronRight, contentDescription = null)
                    }
                },
                modifier = Modifier.clickableRow {
                    if (!busy) {
                        app.haptics.perform(HapticLevel.L1)
                        showBackupDialog = true
                    }
                }
            )
            GroupDivider(56.dp)
            ListItem(
                colors = CardRowColors(),
                headlineContent = { Text(stringResource(R.string.cloud_restore)) },
                leadingContent = {
                    Icon(
                        Icons.Filled.Download,
                        contentDescription = null
                    )
                },
                trailingContent = {
                    Icon(Icons.Filled.ChevronRight, contentDescription = null)
                },
                modifier = Modifier.clickableRow {
                    if (!busy) {
                        app.haptics.perform(HapticLevel.L1)
                        val uid = myUid()
                        val client = com.tuxunchat.android.data.Backend.client
                        if (uid == null || client == null) {
                            toast(failedText)
                        } else {
                            busy = true
                            scope.launch {
                                val bytes = withContext(Dispatchers.IO) {
                                    runCatching {
                                        client.storage.from("backups")
                                            .downloadAuthenticated("$uid/chat-backup.tcex")
                                    }.getOrNull()
                                }
                                busy = false
                                when {
                                    bytes == null -> {
                                        app.haptics.perform(HapticLevel.L4)
                                        toast(downloadFailedText)
                                    }
                                    !ChatExportCrypto.isExportText(
                                        bytes.toString(Charsets.UTF_8)
                                    ) -> {
                                        app.haptics.perform(HapticLevel.L4)
                                        toast(noneText)
                                    }
                                    else -> {
                                        cloudImportText =
                                            bytes.toString(Charsets.UTF_8)
                                        showCloudImportDialog = true
                                    }
                                }
                            }
                        }
                    }
                }
            )
            GroupDivider(56.dp)
            ListItem(
                colors = CardRowColors(),
                headlineContent = { Text(stringResource(R.string.cloud_reminder)) },
                supportingContent = { Text(stringResource(R.string.cloud_reminder_sub)) },
                trailingContent = {
                    androidx.compose.material3.Switch(
                        checked = remind,
                        onCheckedChange = { on ->
                            remind = on
                            prefs.edit().putBoolean(remindKey, on).apply()
                            app.haptics.perform(HapticLevel.L2)
                        }
                    )
                }
            )
        }
    }

    if (showBackupDialog) {
        ExportPasswordDialog(
            onDismiss = { showBackupDialog = false },
            onConfirm = { password ->
                showBackupDialog = false
                val uid = myUid()
                val client = com.tuxunchat.android.data.Backend.client
                if (uid == null || client == null) {
                    toast(failedText)
                } else {
                    busy = true
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching {
                                val text = app.chatExporter.exportText(password)
                                val bytes = text.toByteArray(Charsets.UTF_8)
                                val bucket = client.storage.from("backups")
                                val path = "$uid/chat-backup.tcex"
                                // First backup uploads; later ones update
                                // the same object (no options overload).
                                if (runCatching {
                                        bucket.downloadAuthenticated(path)
                                    }.isSuccess
                                ) {
                                    bucket.update(path, bytes)
                                } else {
                                    bucket.upload(path, bytes)
                                }
                            }.isSuccess
                        }
                        busy = false
                        if (ok) {
                            lastMs = System.currentTimeMillis()
                            prefs.edit().putLong(lastKey, lastMs).apply()
                            app.haptics.perform(HapticLevel.L2)
                            toast(doneText)
                        } else {
                            app.haptics.perform(HapticLevel.L4)
                            toast(failedText)
                        }
                    }
                }
            }
        )
    }

    if (showCloudImportDialog && cloudImportText != null) {
        ImportPasswordDialog(
            onDismiss = {
                showCloudImportDialog = false
                cloudImportText = null
            },
            onConfirm = { password, reportError ->
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            app.chatExporter.importText(cloudImportText!!, password)
                        }.getOrNull()
                    }
                    busy = false
                    when (result) {
                        is com.tuxunchat.android.data.ChatExporter.ImportResult.Done -> {
                            app.haptics.perform(HapticLevel.L3)
                            showCloudImportDialog = false
                            cloudImportText = null
                            resultStats = result.stats
                        }
                        com.tuxunchat.android.data.ChatExporter.ImportResult.WrongOwner -> {
                            app.haptics.perform(HapticLevel.L4)
                            reportError(wrongOwnerText)
                        }
                        else -> {
                            app.haptics.perform(HapticLevel.L4)
                            reportError(wrongPasswordText)
                        }
                    }
                }
            }
        )
    }

    if (resultStats != null) {
        val stats = resultStats!!
        AlertDialog(
            onDismissRequest = { resultStats = null },
            title = { Text(stringResource(R.string.transfer_import_done_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.transfer_import_done_body,
                        stats.chatAdded, stats.groupAdded, stats.favoritesAdded,
                        stats.draftsAdded, stats.remarksAdded
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { resultStats = null }) {
                    Text(stringResource(R.string.transfer_ok))
                }
            }
        )
    }
}
