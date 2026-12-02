package com.tuxunchat.android.ui.me

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.DataDestroyLogic
import com.tuxunchat.android.data.DestroyRecord
import com.tuxunchat.android.data.DestroyScope
import com.tuxunchat.android.data.LocalMessage
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Export & destroy (design card §31.4): export a scope of one-to-one
 * chats as a readable zip, and the exported snapshot is destroyed
 * seven days later — locally, plus the rows and files that are mine
 * on the server. Destruction never happens silently: it needs the
 * final confirmation and the login password, both times.
 */

// ---------- shared execution ----------

/**
 * Runs one due (or manually confirmed) destruction and stamps the
 * receipt onto its record. Server copies go first (their ciphertext
 * decides which files exist), local rows second.
 */
suspend fun executeDestroy(
    app: TuxunChatApp,
    record: DestroyRecord
): DestroyRecord {
    val ids = record.messageIds.toSet()
    val rows = app.chatStore.messages.value.filter { it.id in ids }
    val server = app.chat.destroyServerCopies(rows)
    val localDeleted = app.chatStore.removeMessagesById(ids)
    val now = System.currentTimeMillis()
    app.destroySchedule.markExecuted(
        record.scopeKey, now, localDeleted,
        server.serverRowsDeleted, server.serverRowsFailed, server.filesDeleted
    )
    return record.copy(
        state = DestroyRecord.STATE_EXECUTED,
        executedAtMs = now,
        localDeleted = localDeleted,
        serverDeleted = server.serverRowsDeleted,
        serverFailed = server.serverRowsFailed,
        filesDeleted = server.filesDeleted
    )
}

// ---------- password gate ----------

/**
 * Login-password prompt shared by the export gate and the destroy
 * gate. [onVerified] runs only after the server confirms the
 * password; a wrong password stays in the dialog with its error.
 */
@Composable
private fun WipePasswordDialog(
    app: TuxunChatApp,
    username: String,
    description: String,
    onDismiss: () -> Unit,
    onVerified: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val wrongText = stringResource(R.string.wipe_password_wrong)
    AlertDialog(
        onDismissRequest = { if (!checking) onDismiss() },
        title = { Text(stringResource(R.string.wipe_password_title)) },
        text = {
            // §39.5: the tallest dialogs get a scrollable text
            // area so the buttons stay reachable at fontScale
            // 1.3 on short screens (M3 AlertDialog never scrolls
            // its text slot by itself).
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(description, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text(stringResource(R.string.wipe_password_label)) },
                    singleLine = true,
                    enabled = !checking,
                    isError = error != null,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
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
                enabled = !checking && password.isNotEmpty(),
                onClick = {
                    checking = true
                    scope.launch {
                        when (val outcome =
                            app.admin.verifyLoginPassword(username, password)) {
                            is RepoOutcome.Ok -> {
                                checking = false
                                onVerified()
                            }
                            is RepoOutcome.Failed -> {
                                checking = false
                                error = outcome.message.ifBlank { wrongText }
                                app.haptics.perform(HapticLevel.L4)
                            }
                            RepoOutcome.NotConfigured -> {
                                checking = false
                                error = wrongText
                                app.haptics.perform(HapticLevel.L4)
                            }
                        }
                    }
                }
            ) {
                Text(
                    if (checking) {
                        stringResource(R.string.wipe_verifying)
                    } else {
                        stringResource(R.string.wipe_confirm_verify)
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !checking) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

/** The receipt dialog: what was deleted, and honestly what was not. */
@Composable
private fun WipeReceiptDialog(record: DestroyRecord, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wipe_receipt_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(
                        R.string.wipe_receipt_body,
                        record.localDeleted, record.serverDeleted, record.filesDeleted
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (record.serverFailed > 0) {
                    Text(
                        stringResource(
                            R.string.wipe_receipt_server_failed, record.serverFailed
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.wipe_receipt_done))
            }
        }
    )
}

// ---------- export building ----------

/** Localised labels the (non-composable) zip builder needs. */
private data class WipeLabels(
    val csvTime: String,
    val csvPeer: String,
    val csvDir: String,
    val csvType: String,
    val csvBody: String,
    val csvFile: String,
    val csvSize: String,
    val dirSent: String,
    val dirReceived: String,
    val typeText: String,
    val typeImage: String,
    val typeVoice: String,
    val typeVideo: String,
    val typeSticker: String,
    val typePat: String,
    val typeCard: String,
    val typeLocation: String,
    val typeCallLog: String,
    val failedNote: String,
    val recalledNote: String,
    val patLine: (String, String) -> String,
    val patLineSuffix: (String, String, String) -> String,
    val callLine: (String) -> String
)

@Composable
private fun rememberWipeLabels(): WipeLabels {
    val csvTime = stringResource(R.string.wipe_csv_time)
    val csvPeer = stringResource(R.string.wipe_csv_peer)
    val csvDir = stringResource(R.string.wipe_csv_dir)
    val csvType = stringResource(R.string.wipe_csv_type)
    val csvBody = stringResource(R.string.wipe_csv_body)
    val csvFile = stringResource(R.string.wipe_csv_file)
    val csvSize = stringResource(R.string.wipe_csv_size)
    val dirSent = stringResource(R.string.wipe_dir_sent)
    val dirReceived = stringResource(R.string.wipe_dir_received)
    val typeText = stringResource(R.string.wipe_type_text)
    val typeImage = stringResource(R.string.wipe_type_image)
    val typeVoice = stringResource(R.string.wipe_type_voice)
    val typeVideo = stringResource(R.string.wipe_type_video)
    val typeSticker = stringResource(R.string.wipe_type_sticker)
    val typePat = stringResource(R.string.wipe_type_pat)
    val typeCard = stringResource(R.string.wipe_type_card)
    val typeLocation = stringResource(R.string.wipe_type_location)
    val typeCallLog = stringResource(R.string.wipe_type_calllog)
    val failedNote = stringResource(R.string.wipe_failed_note)
    val recalledNote = stringResource(R.string.wipe_recalled_note)
    val patFmt = stringResource(R.string.wipe_pat_line)
    val patSuffixFmt = stringResource(R.string.wipe_pat_line_suffix)
    val callFmt = stringResource(R.string.wipe_call_line)
    return remember(
        csvTime, csvPeer, csvDir, csvType, csvBody, csvFile, csvSize,
        dirSent, dirReceived, typeText, typeImage, typeVoice, typeVideo,
        typeSticker, typePat, typeCard, typeLocation, typeCallLog,
        failedNote, recalledNote, patFmt, patSuffixFmt, callFmt
    ) {
        WipeLabels(
            csvTime, csvPeer, csvDir, csvType, csvBody, csvFile, csvSize,
            dirSent, dirReceived, typeText, typeImage, typeVoice, typeVideo,
            typeSticker, typePat, typeCard, typeLocation, typeCallLog,
            failedNote, recalledNote,
            patLine = { from, to -> patFmt.format(from, to) },
            patLineSuffix = { from, to, suffix -> patSuffixFmt.format(from, to, suffix) },
            callLine = { duration -> callFmt.format(duration) }
        )
    }
}

private data class BuiltExport(
    val file: File,
    val messageIds: List<String>
)

/**
 * Builds the zip: media originals under files/<peer>/, then the CSV
 * index. A message whose media cannot be opened still gets its CSV
 * row, marked as not exported — the export never fails wholesale
 * over one bad attachment, and never pretends a file is in there
 * when it is not.
 */
private suspend fun buildExportZip(
    app: TuxunChatApp,
    myId: String,
    scope: DestroyScope,
    peerLabels: Map<String, String>,
    labels: WipeLabels
): BuiltExport? = withContext(Dispatchers.IO) {
    runCatching {
        val messages = DataDestroyLogic.selectMessages(
            app.chatStore.messages.value, myId, scope
        )
        val tmp = File(app.cacheDir, "wipe-export-${System.currentTimeMillis()}.zip")
        val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val rows = mutableListOf<List<String>>()
        rows += listOf(
            labels.csvTime, labels.csvPeer, labels.csvDir, labels.csvType,
            labels.csvBody, labels.csvFile, labels.csvSize
        )
        var seq = 0
        ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
            val peerKeys = mutableMapOf<String, ByteArray?>()
            suspend fun peerKey(peerId: String): ByteArray? {
                if (peerId !in peerKeys) {
                    peerKeys[peerId] = app.chat.peerPublicKey(peerId)
                }
                return peerKeys[peerId]
            }

            suspend fun mediaRow(
                message: LocalMessage,
                peerLabel: String,
                type: String,
                extension: String,
                load: suspend () -> ByteArray?
            ): List<String> {
                val bytes = runCatching { load() }.getOrNull()
                val base = listOf(
                    timeFormat.format(Date(message.createdMs)),
                    peerLabel,
                    if (message.senderId == myId) labels.dirSent else labels.dirReceived,
                    type
                )
                if (bytes == null) {
                    return base + listOf(labels.failedNote, "", "0")
                }
                seq++
                val name = DataDestroyLogic.mediaFileName(message.createdMs, seq, extension)
                val entryName = "files/" +
                    DataDestroyLogic.peerSegment(peerLabel, message.peerId(myId)) +
                    "/" + name
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(bytes)
                zip.closeEntry()
                return base + listOf("", name, bytes.size.toString())
            }

            for (message in messages) {
                val peerId = message.peerId(myId)
                val peerLabel = peerLabels[peerId] ?: peerId.take(8)
                val timeText = timeFormat.format(Date(message.createdMs))
                val direction =
                    if (message.senderId == myId) labels.dirSent else labels.dirReceived
                when {
                    message.isRecalled -> rows += listOf(
                        timeText, peerLabel, direction, labels.typeText,
                        labels.recalledNote, "", "0"
                    )
                    message.isVoice() -> {
                        val key = peerKey(peerId)
                        rows += mediaRow(message, peerLabel, labels.typeVoice, "m4a") {
                            key?.let { app.chat.voicePlainBytes(message, it) }
                        }
                    }
                    message.isVideo() -> {
                        val key = peerKey(peerId)
                        rows += mediaRow(message, peerLabel, labels.typeVideo, "mp4") {
                            key?.let { app.chat.videoPlainBytes(message, it) }
                        }
                    }
                    message.isSticker() -> {
                        val key = peerKey(peerId)
                        rows += mediaRow(message, peerLabel, labels.typeSticker, "png") {
                            key?.let { app.chat.stickerPlainBytes(message, it) }
                        }
                    }
                    message.isImage() -> {
                        val key = peerKey(peerId)
                        rows += mediaRow(message, peerLabel, labels.typeImage, "jpg") {
                            key?.let { app.chat.imagePlainBytes(message, it) }
                        }
                    }
                    else -> {
                        val key = peerKey(peerId)
                        val envelope = key?.let { app.chat.decryptEnvelope(message, it) }
                        val (type, body) = when {
                            envelope == null ->
                                labels.typeText to labels.failedNote
                            envelope.isPat -> labels.typePat to (
                                envelope.patSuffix?.let { suffix ->
                                    labels.patLineSuffix(
                                        envelope.patFrom ?: "",
                                        envelope.patTo ?: "",
                                        suffix
                                    )
                                } ?: labels.patLine(
                                    envelope.patFrom ?: "",
                                    envelope.patTo ?: ""
                                )
                                )
                            envelope.isCard -> labels.typeCard to listOfNotNull(
                                envelope.card?.name?.takeIf { it.isNotBlank() },
                                envelope.card?.username?.takeIf { it.isNotBlank() }
                            ).joinToString(" ")
                            envelope.isLoc -> labels.typeLocation to (
                                envelope.location?.address?.takeIf { it.isNotBlank() }
                                    ?: envelope.location?.let {
                                        "${it.lat}, ${it.lng}"
                                    }
                                    ?: labels.failedNote
                                )
                            envelope.isCallLog -> labels.typeCallLog to labels.callLine(
                                formatCallDuration(envelope.callDurationSec ?: 0)
                            )
                            // §79: share rows export as their kind label, never an empty body.
                            envelope.isShareRow -> labels.typeText to
                                com.tuxunchat.android.data.TextEnvelope.SHARE_SUMMARY
                            else -> labels.typeText to envelope.body
                        }
                        rows += listOf(
                            timeText, peerLabel, direction, type, body, "",
                            body.toByteArray(Charsets.UTF_8).size.toString()
                        )
                    }
                }
            }
            val csv = buildString {
                append('\uFEFF')
                for (row in rows) {
                    append(DataDestroyLogic.csvRow(row))
                    append('\n')
                }
            }
            zip.putNextEntry(ZipEntry("messages.csv"))
            zip.write(csv.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        BuiltExport(tmp, messages.map { it.id })
    }.getOrNull()
}

private fun formatCallDuration(totalSec: Int): String {
    val safe = totalSec.coerceAtLeast(0)
    return "%d:%02d".format(safe / 60, safe % 60)
}

// ---------- the page ----------

@Composable
fun DataExportDestroyScreen(
    app: TuxunChatApp,
    profile: Profile,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val labels = rememberWipeLabels()
    val records by app.destroySchedule.records.collectAsState()
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(30_000)
        }
    }

    // Scope selection.
    var peerMode by remember { mutableStateOf(false) }
    var friends by remember { mutableStateOf<List<Profile>?>(null) }
    var friendsFailed by remember { mutableStateOf(false) }
    var selectedPeer by remember { mutableStateOf<Profile?>(null) }
    LaunchedEffect(Unit) {
        val outcome = app.friends.loadFriendships()
        val rows = (outcome as? RepoOutcome.Ok)?.value
        if (rows == null) {
            friendsFailed = true
        } else {
            val ids = Relations.friendIds(profile.id, rows)
            val profiles = when (val loaded = app.friends.loadProfiles(ids)) {
                is RepoOutcome.Ok -> loaded.value
                else -> emptyMap()
            }
            friends = ids.mapNotNull { profiles[it] }
                .sortedBy { it.shownName }
        }
    }

    // Export pipeline state.
    var passwordForExport by remember { mutableStateOf(false) }
    var building by remember { mutableStateOf(false) }
    var pendingBuilt by remember { mutableStateOf<BuiltExport?>(null) }
    var pendingScope by remember { mutableStateOf<DestroyScope?>(null) }
    var pendingScopeLabel by remember { mutableStateOf("") }

    val failedText = stringResource(R.string.wipe_export_failed)
    val doneText = stringResource(R.string.wipe_export_done)
    val emptyScopeText = stringResource(R.string.wipe_empty_scope)
    val allLabel = stringResource(R.string.wipe_record_all_label)

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }

    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val built = pendingBuilt
        val chosenScope = pendingScope
        val chosenLabel = pendingScopeLabel
        pendingBuilt = null
        pendingScope = null
        if (uri == null || built == null || chosenScope == null) {
            built?.file?.delete()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        built.file.inputStream().use { it.copyTo(out) }
                    } ?: error("cannot open output")
                }.isSuccess
            }
            built.file.delete()
            if (ok) {
                val exportedAt = System.currentTimeMillis()
                app.destroySchedule.upsert(
                    DestroyRecord(
                        scopeKey = DataDestroyLogic.scopeKey(chosenScope),
                        peerId = (chosenScope as? DestroyScope.Peer)?.peerId,
                        scopeLabel = chosenLabel,
                        exportedAtMs = exportedAt,
                        deadlineMs = DataDestroyLogic.deadlineFor(exportedAt),
                        messageIds = built.messageIds
                    )
                )
                app.haptics.perform(HapticLevel.L2)
                toast(doneText)
            } else {
                app.haptics.perform(HapticLevel.L4)
                toast(failedText)
            }
        }
    }

    // Destroy pipeline state (page-local; the app-level host covers
    // every other screen).
    var destroyTarget by remember { mutableStateOf<DestroyRecord?>(null) }
    var passwordForDestroy by remember { mutableStateOf(false) }
    var executing by remember { mutableStateOf(false) }
    var receipt by remember { mutableStateOf<DestroyRecord?>(null) }
    var stopTarget by remember { mutableStateOf<DestroyRecord?>(null) }

    DetailScaffold(title = stringResource(R.string.wipe_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        stringResource(R.string.wipe_how_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        stringResource(R.string.wipe_how_body),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Card {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    Text(
                        stringResource(R.string.wipe_scope_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickableRow {
                                peerMode = false
                                app.haptics.perform(HapticLevel.L1)
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        RadioButton(
                            selected = !peerMode,
                            onClick = { peerMode = false }
                        )
                        Text(
                            stringResource(R.string.wipe_scope_all),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickableRow {
                                peerMode = true
                                app.haptics.perform(HapticLevel.L1)
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        RadioButton(
                            selected = peerMode,
                            onClick = { peerMode = true }
                        )
                        Text(
                            stringResource(R.string.wipe_scope_peer),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    Text(
                        stringResource(R.string.wipe_scope_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
            }

            if (peerMode) {
                Card {
                    Column {
                        when {
                            friendsFailed -> Text(
                                stringResource(R.string.wipe_contacts_failed),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(16.dp)
                            )
                            friends == null -> Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp))
                            }
                            friends!!.isEmpty() -> Text(
                                stringResource(R.string.wipe_no_friends),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(16.dp)
                            )
                            else -> friends!!.forEachIndexed { index, friend ->
                                if (index > 0) GroupDivider(72.dp)
                                ListItem(
                                    colors = CardRowColors(),
                                    headlineContent = {
                                        Text(app.displayName(friend))
                                    },
                                    supportingContent = { Text(friend.username) },
                                    leadingContent = {
                                        AvatarBlock(
                                            displayName = friend.shownName,
                                            username = friend.username,
                                            size = 40,
                                            avatarPath = friend.avatarPath
                                        )
                                    },
                                    trailingContent = {
                                        RadioButton(
                                            selected = selectedPeer?.id == friend.id,
                                            onClick = { selectedPeer = friend }
                                        )
                                    },
                                    modifier = Modifier.clickableRow {
                                        selectedPeer = friend
                                        app.haptics.perform(HapticLevel.L1)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Button(
                onClick = {
                    val chosen: DestroyScope? = when {
                        building -> null
                        !peerMode -> DestroyScope.All
                        else -> selectedPeer?.let { DestroyScope.Peer(it.id) }
                    }
                    if (chosen == null) return@Button
                    val count = DataDestroyLogic.selectMessages(
                        app.chatStore.messages.value, profile.id, chosen
                    ).size
                    if (count == 0) {
                        toast(emptyScopeText)
                        return@Button
                    }
                    pendingScope = chosen
                    pendingScopeLabel = when (chosen) {
                        DestroyScope.All -> allLabel
                        is DestroyScope.Peer ->
                            selectedPeer?.let { app.displayName(it) } ?: allLabel
                    }
                    passwordForExport = true
                    app.haptics.perform(HapticLevel.L1)
                },
                enabled = !building && (!peerMode || selectedPeer != null),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (building) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Text(
                        stringResource(R.string.wipe_exporting),
                        modifier = Modifier.padding(start = 8.dp)
                    )
                } else {
                    Icon(Icons.Filled.Download, contentDescription = null)
                    Text(
                        stringResource(R.string.wipe_start),
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }

            val pending = records.filter { it.isPending }
            val executed = records.filter { !it.isPending }
            if (pending.isNotEmpty()) {
                Text(
                    stringResource(R.string.wipe_pending_title),
                    style = MaterialTheme.typography.titleMedium
                )
                pending.forEach { record ->
                    DestroyRecordCard(
                        record = record,
                        nowMs = nowMs,
                        busy = executing,
                        onDestroyNow = {
                            destroyTarget = record
                            passwordForDestroy = true
                        },
                        onStop = { stopTarget = record }
                    )
                }
            }
            executed.forEach { record ->
                ExecutedRecordCard(
                    record = record,
                    onDismissRecord = {
                        scope.launch { app.destroySchedule.remove(record.scopeKey) }
                    }
                )
            }
        }
    }

    if (passwordForExport) {
        WipePasswordDialog(
            app = app,
            username = profile.username,
            description = stringResource(R.string.wipe_password_desc_export),
            onDismiss = { passwordForExport = false },
            onVerified = {
                passwordForExport = false
                val chosen = pendingScope ?: return@WipePasswordDialog
                building = true
                scope.launch {
                    val peerIds = DataDestroyLogic
                        .selectMessages(app.chatStore.messages.value, profile.id, chosen)
                        .map { it.peerId(profile.id) }
                        .distinct()
                    val profiles = when (val loaded = app.friends.loadProfiles(peerIds)) {
                        is RepoOutcome.Ok -> loaded.value
                        else -> emptyMap()
                    }
                    val peerLabels = peerIds.associateWith { peerId ->
                        when {
                            peerId == profile.id -> app.displayName(profile)
                            profiles[peerId] != null ->
                                app.displayName(profiles.getValue(peerId))
                            else -> peerId.take(8)
                        }
                    }
                    val built = buildExportZip(app, profile.id, chosen, peerLabels, labels)
                    building = false
                    if (built == null) {
                        app.haptics.perform(HapticLevel.L4)
                        toast(failedText)
                    } else {
                        pendingBuilt = built
                        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US)
                            .format(Date())
                        com.tuxunchat.android.util.SafeLaunch.launch(
                            createDocument, "tuxunchat-export-$stamp.zip"
                        )
                    }
                }
            }
        )
    }

    if (passwordForDestroy && destroyTarget != null) {
        val target = destroyTarget!!
        WipePasswordDialog(
            app = app,
            username = profile.username,
            description = stringResource(R.string.wipe_password_desc_destroy),
            onDismiss = {
                passwordForDestroy = false
                destroyTarget = null
            },
            onVerified = {
                passwordForDestroy = false
                executing = true
                scope.launch {
                    val done = executeDestroy(app, target)
                    executing = false
                    destroyTarget = null
                    receipt = done
                    app.haptics.perform(HapticLevel.L3)
                }
            }
        )
    }

    if (stopTarget != null) {
        val target = stopTarget!!
        AlertDialog(
            onDismissRequest = { stopTarget = null },
            title = { Text(stringResource(R.string.wipe_stop_title)) },
            text = {
                Text(stringResource(R.string.wipe_stop_body, target.scopeLabel))
            },
            confirmButton = {
                TextButton(onClick = {
                    stopTarget = null
                    scope.launch {
                        app.destroySchedule.remove(target.scopeKey)
                        app.haptics.perform(HapticLevel.L2)
                    }
                }) {
                    Text(
                        stringResource(R.string.wipe_stop_confirm),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { stopTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (receipt != null) {
        WipeReceiptDialog(record = receipt!!, onDismiss = { receipt = null })
    }
}

@Composable
private fun DestroyRecordCard(
    record: DestroyRecord,
    nowMs: Long,
    busy: Boolean,
    onDestroyNow: () -> Unit,
    onStop: () -> Unit
) {
    val due = DataDestroyLogic.isDue(record, nowMs)
    val deadlineText = remember(record.deadlineMs) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            .format(Date(record.deadlineMs))
    }
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(record.scopeLabel, style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.wipe_record_count, record.messageIds.size),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (due) {
                Text(
                    stringResource(R.string.wipe_record_due),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            } else {
                Text(
                    stringResource(R.string.wipe_record_deadline, deadlineText),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    stringResource(
                        R.string.wipe_record_left,
                        DataDestroyLogic.remainingDays(record, nowMs)
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onDestroyNow, enabled = !busy) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                    Text(
                        stringResource(R.string.wipe_record_destroy_now),
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
                OutlinedButton(onClick = onStop, enabled = !busy) {
                    Text(stringResource(R.string.wipe_stop))
                }
            }
        }
    }
}

@Composable
private fun ExecutedRecordCard(
    record: DestroyRecord,
    onDismissRecord: () -> Unit
) {
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(R.string.wipe_receipt_title) + " · " + record.scopeLabel,
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                stringResource(
                    R.string.wipe_receipt_body,
                    record.localDeleted, record.serverDeleted, record.filesDeleted
                ),
                style = MaterialTheme.typography.bodyMedium
            )
            if (record.serverFailed > 0) {
                Text(
                    stringResource(
                        R.string.wipe_receipt_server_failed, record.serverFailed
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            TextButton(onClick = onDismissRecord) {
                Text(stringResource(R.string.wipe_record_dismiss))
            }
        }
    }
}

// ---------- app-level due host ----------

/**
 * The foreground half of the destruction schedule (§31.4): mounted
 * over the main UI, it re-checks the countdown book every 30
 * seconds and, when a record comes due, walks the owner through
 * the final confirmation + password + receipt. Dismissing with
 * "not now" only silences this session — the record stays due and
 * the next cold start asks again.
 */
@Composable
fun DestroyDueHost(app: TuxunChatApp, profile: Profile) {
    val scope = rememberCoroutineScope()
    val records by app.destroySchedule.records.collectAsState()
    var dismissed by remember(profile.id) { mutableStateOf<Set<String>>(emptySet()) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(profile.id) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(30_000)
        }
    }
    val due = records.firstOrNull {
        DataDestroyLogic.isDue(it, nowMs) && it.scopeKey !in dismissed
    }
    if (due != null) {
        DestroyDueDialogs(
            app = app,
            profile = profile,
            due = due,
            onPostpone = { dismissed = dismissed + due.scopeKey }
        )
    }
}

/** The dialog chain for one due record; a child so its state hooks stay unconditional. */
@Composable
private fun DestroyDueDialogs(
    app: TuxunChatApp,
    profile: Profile,
    due: DestroyRecord,
    onPostpone: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var passwordOpen by remember(due.scopeKey) { mutableStateOf(false) }
    var executing by remember(due.scopeKey) { mutableStateOf(false) }
    var receipt by remember(due.scopeKey) { mutableStateOf<DestroyRecord?>(null) }

    if (receipt != null) {
        WipeReceiptDialog(record = receipt!!, onDismiss = { receipt = null })
        return
    }
    if (passwordOpen) {
        WipePasswordDialog(
            app = app,
            username = profile.username,
            description = stringResource(R.string.wipe_password_desc_destroy),
            onDismiss = { passwordOpen = false },
            onVerified = {
                passwordOpen = false
                executing = true
                scope.launch {
                    val done = executeDestroy(app, due)
                    executing = false
                    receipt = done
                    app.haptics.perform(HapticLevel.L3)
                }
            }
        )
        return
    }
    AlertDialog(
        onDismissRequest = onPostpone,
        title = { Text(stringResource(R.string.wipe_due_title)) },
        text = {
            Text(
                stringResource(
                    R.string.wipe_due_body, due.scopeLabel, due.messageIds.size
                )
            )
        },
        confirmButton = {
            TextButton(
                enabled = !executing,
                onClick = { passwordOpen = true }
            ) {
                Text(
                    if (executing) {
                        stringResource(R.string.wipe_executing)
                    } else {
                        stringResource(R.string.wipe_due_confirm)
                    }
                )
            }
        },
        dismissButton = {
            TextButton(
                enabled = !executing,
                onClick = onPostpone
            ) {
                Text(stringResource(R.string.wipe_due_later))
            }
        }
    )
}
