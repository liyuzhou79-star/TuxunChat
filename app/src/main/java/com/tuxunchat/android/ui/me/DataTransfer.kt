package com.tuxunchat.android.ui.me

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.crypto.ChatExportCrypto
import com.tuxunchat.android.data.ChatExportLogic
import com.tuxunchat.android.data.ImportStats
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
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
                toast("导出好了，文件用你设的口令锁着，口令忘了就打不开了")
            } else {
                app.haptics.perform(HapticLevel.L4)
                toast("导出没成功，再试一次")
            }
        }
    }

    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        input.readBytes().toString(Charsets.UTF_8)
                    }
                }.getOrNull()
            }
            busy = false
            when {
                text == null -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast("这个文件读不出来")
                }
                !ChatExportCrypto.isExportText(text) -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast("这不是 TuxunChat 的聊天记录导出文件")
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
                headlineContent = { Text("导出聊天记录") },
                supportingContent = {
                    Text(
                        "把这台手机里的聊天记录打包成一个加密文件，换手机或重装后能导回来。" +
                            "文件用你设的口令锁着，口令忘了就再也打不开了，我们也没办法。" +
                            "导出的只是记录，加密身份密钥不在里面——它在「密钥备份与恢复」那边单独备份。"
                    )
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
            ListItem(
                headlineContent = { Text("导入聊天记录") },
                supportingContent = {
                    Text(
                        "选一个之前导出的文件，输当时的口令，把记录搬进来。" +
                            "已有的记录不会被覆盖，导入不会上传到服务器。"
                    )
                },
                leadingContent = { Icon(Icons.Filled.Download, contentDescription = null) },
                trailingContent = {
                    Icon(Icons.Filled.ChevronRight, contentDescription = null)
                },
                modifier = Modifier.clickableRow {
                    if (!busy) {
                        app.haptics.perform(HapticLevel.L1)
                        openDocument.launch(arrayOf("application/octet-stream", "*/*"))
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
                createDocument.launch("tuxunchat-backup-$stamp.tcex")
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
                            reportError("这是另一个账号导出的文件，不能导入到当前账号")
                        }
                        else -> {
                            app.haptics.perform(HapticLevel.L4)
                            reportError("口令不对，或者文件坏了")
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
            title = { Text("导入完成") },
            text = {
                Text(
                    "新搬进来：一对一消息 ${stats.chatAdded} 条、群消息 ${stats.groupAdded} 条、" +
                        "收藏 ${stats.favoritesAdded} 条、草稿 ${stats.draftsAdded} 条、" +
                        "备注 ${stats.remarksAdded} 条。原本就有的都自动跳过了。"
                )
            },
            confirmButton = {
                TextButton(onClick = { resultStats = null }) { Text("好") }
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
        title = { Text("给导出文件设个口令") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "这个口令是打开文件的唯一钥匙，至少 ${ChatExportLogic.MIN_PASSWORD_LENGTH} 个字符。" +
                        "忘了就再也打不开了，先记好再导出。",
                    style = MaterialTheme.typography.bodyMedium
                )
                PasswordField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = "口令",
                    visible = visible,
                    onToggleVisible = { visible = !visible }
                )
                PasswordField(
                    value = confirm,
                    onValueChange = { confirm = it; error = null },
                    label = "再输一遍",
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
            }) { Text("下一步") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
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
        title = { Text("输入导出时的口令") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PasswordField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = "口令",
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
            ) { Text(if (checking) "正在打开…" else "导入") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !checking) { Text("取消") }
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
                    contentDescription = if (visible) "隐藏口令" else "显示口令"
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    )
}
