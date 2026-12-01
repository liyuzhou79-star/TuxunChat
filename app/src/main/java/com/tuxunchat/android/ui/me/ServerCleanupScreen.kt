package com.tuxunchat.android.ui.me

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.AuthorMomentsOutcome
import com.tuxunchat.android.data.DisplayNames
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.ServerFileEntry
import com.tuxunchat.android.data.ServerFileGroup
import com.tuxunchat.android.data.ServerFileKind
import com.tuxunchat.android.data.ServerFileTag
import com.tuxunchat.android.data.ServerFilesLogic
import com.tuxunchat.android.data.ServerFilesRepository
import com.tuxunchat.android.data.displayName
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.ProfileMediaPaths
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Manual server-file cleanup (design card §42). The server keeps
 * everything by default; this page lists what *I* uploaded (the
 * listing is server-driven, so orphans with no local record show
 * up too) and deletes the ticked files after a consequences
 * confirmation and the login password. Only the server copy goes
 * away — local downloads stay, exactly as the copy on the page
 * and in the dialogs says.
 */

private sealed interface CleanupUiState {
    data object Loading : CleanupUiState
    data class Failed(val message: String) : CleanupUiState
    data class Loaded(
        val entries: List<ServerFileEntry>,
        val truncated: Boolean
    ) : CleanupUiState
}

private data class CleanupReceipt(
    val deletedCount: Int,
    val freedBytes: Long,
    val failedCount: Int
)

@Composable
fun ServerCleanupScreen(
    app: TuxunChatApp,
    profile: Profile,
    onBack: () -> Unit
) {
    val me = profile.id
    val scope = rememberCoroutineScope()
    val repository = remember { ServerFilesRepository() }
    var state by remember(me) { mutableStateOf<CleanupUiState>(CleanupUiState.Loading) }
    var selection by remember(me) { mutableStateOf<Set<String>>(emptySet()) }
    var peerProfiles by remember(me) { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var loadTick by remember(me) { mutableStateOf(0) }
    var confirmOpen by remember(me) { mutableStateOf(false) }
    var passwordOpen by remember(me) { mutableStateOf(false) }
    var deletingProgress by remember(me) { mutableStateOf<Pair<Int, Int>?>(null) }
    var receipt by remember(me) { mutableStateOf<CleanupReceipt?>(null) }

    LaunchedEffect(me, loadTick) {
        state = CleanupUiState.Loading
        val refs = buildServerFileRefs(app, me, profile)
        when (val outcome = repository.listMyFiles(me, refs)) {
            is ServerFilesRepository.ListOutcome.Ok -> {
                // Stale-assembly guard: the account changed under us.
                if (com.tuxunchat.android.data.AccountScope.currentUid != me) {
                    return@LaunchedEffect
                }
                val tagged = outcome.entries.map { entry ->
                    if (entry.tag == null &&
                        ProfileMediaPaths.isAvatarFileOf(entry.path, me)
                    ) {
                        entry.copy(tag = ServerFileTag.AVATAR)
                    } else {
                        entry
                    }
                }
                state = CleanupUiState.Loaded(tagged, outcome.truncated)
                selection = selection intersect tagged.map { it.key }.toSet()
                val peerIds = tagged.mapNotNull { entry ->
                    ServerFilesLogic.groupKeyOf(entry, me)
                        .takeIf { it.startsWith("peer:") }
                        ?.removePrefix("peer:")
                }.distinct()
                if (peerIds.isNotEmpty()) {
                    (app.friends.loadProfiles(peerIds) as? RepoOutcome.Ok)
                        ?.let { peerProfiles = it.value }
                }
            }
            is ServerFilesRepository.ListOutcome.Failed ->
                state = CleanupUiState.Failed(outcome.message)
            ServerFilesRepository.ListOutcome.NotConfigured ->
                state = CleanupUiState.Failed(
                    com.tuxunchat.android.util.Str.get(R.string.cleanup_load_failed)
                )
        }
    }

    val loaded = state as? CleanupUiState.Loaded
    val groups = loaded?.let { ServerFilesLogic.buildGroups(it.entries, me) }
        ?: emptyList()
    val selectedEntries = loaded?.entries?.filter { it.key in selection }
        ?: emptyList()

    DetailScaffold(title = stringResource(R.string.cleanup_title), onBack = onBack) { padding ->
        Column(modifier = Modifier.padding(padding)) {
            when (val current = state) {
                CleanupUiState.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            stringResource(R.string.cleanup_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                is CleanupUiState.Failed -> EmptyState(
                    icon = Icons.Filled.CloudOff,
                    title = current.message,
                    buttonText = stringResource(R.string.cleanup_retry),
                    onButton = { loadTick++ }
                )
                is CleanupUiState.Loaded -> if (current.entries.isEmpty()) {
                    EmptyState(
                        icon = Icons.Filled.DeleteSweep,
                        title = stringResource(R.string.cleanup_empty_title),
                        subtitle = stringResource(R.string.cleanup_empty_sub)
                    )
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        item {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp)
                            ) {
                                Text(
                                    stringResource(R.string.cleanup_intro),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                        item {
                            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                                Text(
                                    stringResource(
                                        R.string.cleanup_total,
                                        current.entries.size,
                                        cleanupSizeLabel(
                                            ServerFilesLogic.knownSizeTotal(current.entries)
                                        )
                                    ),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                val unknown =
                                    ServerFilesLogic.unknownSizeCount(current.entries)
                                if (unknown > 0) {
                                    Text(
                                        stringResource(R.string.cleanup_total_unknown, unknown),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (current.truncated) {
                                    Text(
                                        stringResource(R.string.cleanup_truncated),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        item {
                            val allSelected = selection.size == current.entries.size
                            ListItem(
                                headlineContent = {
                                    Text(
                                        stringResource(
                                            if (allSelected) {
                                                R.string.cleanup_unselect_all
                                            } else {
                                                R.string.cleanup_select_all
                                            }
                                        )
                                    )
                                },
                                trailingContent = {
                                    Checkbox(checked = allSelected, onCheckedChange = null)
                                },
                                colors = CardRowColors(),
                                modifier = Modifier.clickableRow {
                                    selection = if (allSelected) {
                                        emptySet()
                                    } else {
                                        current.entries.map { it.key }.toSet()
                                    }
                                }
                            )
                        }
                        for (group in groups) {
                            item(key = "head-${group.key}") {
                                CleanupGroupHeader(
                                    group = group,
                                    title = groupTitle(
                                        groupKey = group.key,
                                        app = app,
                                        me = me,
                                        myProfile = profile,
                                        peerProfiles = peerProfiles
                                    ),
                                    allSelected = group.entries.all { it.key in selection },
                                    onToggleGroup = {
                                        selection = ServerFilesLogic.toggleGroup(selection, group)
                                    }
                                )
                            }
                            items(group.entries, key = { it.key }) { entry ->
                                CleanupFileRow(
                                    entry = entry,
                                    checked = entry.key in selection,
                                    onToggle = {
                                        selection = ServerFilesLogic.toggleSelection(
                                            selection, entry.key
                                        )
                                    }
                                )
                            }
                        }
                        item { Spacer(Modifier.height(16.dp)) }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            stringResource(
                                R.string.cleanup_selected_bar,
                                selectedEntries.size,
                                cleanupSizeLabel(
                                    ServerFilesLogic.knownSizeTotal(selectedEntries)
                                )
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Button(
                            onClick = { confirmOpen = true },
                            enabled = selectedEntries.isNotEmpty() &&
                                deletingProgress == null
                        ) {
                            Text(stringResource(R.string.cleanup_delete_button))
                        }
                    }
                }
            }
        }
    }

    if (confirmOpen && loaded != null) {
        val includesProfileMedia = selectedEntries.any {
            it.tag == ServerFileTag.AVATAR || it.tag == ServerFileTag.COVER
        }
        AlertDialog(
            onDismissRequest = { confirmOpen = false },
            title = { Text(stringResource(R.string.cleanup_confirm_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        stringResource(
                            R.string.cleanup_confirm_body,
                            selectedEntries.size,
                            cleanupSizeLabel(
                                ServerFilesLogic.knownSizeTotal(selectedEntries)
                            )
                        )
                    )
                    if (includesProfileMedia) {
                        Text(stringResource(R.string.cleanup_confirm_avatar_note))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmOpen = false
                    passwordOpen = true
                }) {
                    Text(stringResource(R.string.cleanup_confirm_continue))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmOpen = false }) {
                    Text(stringResource(R.string.cleanup_cancel))
                }
            }
        )
    }

    if (passwordOpen && loaded != null) {
        CleanupPasswordDialog(
            app = app,
            username = profile.username,
            onDismiss = { passwordOpen = false },
            onVerified = {
                passwordOpen = false
                val targets = selectedEntries
                scope.launch {
                    deletingProgress = 0 to targets.size
                    val outcome = repository.deleteFiles(targets, me) { done ->
                        deletingProgress = done to targets.size
                    }
                    deletingProgress = null
                    val deletedKeys = outcome.deleted.map { it.key }.toSet()
                    val currentLoaded = state as? CleanupUiState.Loaded
                    if (currentLoaded != null) {
                        state = CleanupUiState.Loaded(
                            entries = currentLoaded.entries.filter {
                                it.key !in deletedKeys
                            },
                            truncated = currentLoaded.truncated
                        )
                    }
                    selection = selection - deletedKeys
                    receipt = CleanupReceipt(
                        deletedCount = outcome.deleted.size,
                        freedBytes = ServerFilesLogic.knownSizeTotal(outcome.deleted),
                        failedCount = outcome.failed.size
                    )
                }
            }
        )
    }

    deletingProgress?.let { (done, total) ->
        AlertDialog(
            onDismissRequest = {},
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.cleanup_deleting, done, total))
                }
            },
            confirmButton = {}
        )
    }

    receipt?.let { data ->
        AlertDialog(
            onDismissRequest = { receipt = null },
            title = { Text(stringResource(R.string.cleanup_receipt_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        stringResource(
                            R.string.cleanup_receipt_body,
                            data.deletedCount,
                            cleanupSizeLabel(data.freedBytes)
                        )
                    )
                    if (data.failedCount > 0) {
                        Text(
                            stringResource(R.string.cleanup_receipt_failed, data.failedCount)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { receipt = null }) {
                    Text(stringResource(R.string.cleanup_ok))
                }
            }
        )
    }
}

@Composable
private fun CleanupGroupHeader(
    group: ServerFileGroup,
    title: String,
    allSelected: Boolean,
    onToggleGroup: () -> Unit
) {
    ListItem(
        headlineContent = { Text(title, style = MaterialTheme.typography.titleSmall) },
        supportingContent = {
            Text(
                stringResource(
                    R.string.cleanup_group_count,
                    group.entries.size,
                    cleanupSizeLabel(group.totalBytes)
                )
            )
        },
        trailingContent = {
            Checkbox(checked = allSelected, onCheckedChange = null)
        },
        colors = CardRowColors(),
        modifier = Modifier.clickableRow(onClick = onToggleGroup)
    )
}

@Composable
private fun CleanupFileRow(
    entry: ServerFileEntry,
    checked: Boolean,
    onToggle: () -> Unit
) {
    val kind = ServerFilesLogic.kindOf(entry.tag, entry.name)
    val dateFormat = remember {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    }
    val sizeText = if (entry.sizeBytes < 0) {
        stringResource(R.string.cleanup_size_unknown)
    } else {
        cleanupSizeLabel(entry.sizeBytes)
    }
    val dateText = if (entry.createdMs > 0) {
        dateFormat.format(Date(entry.createdMs))
    } else {
        "—"
    }
    ListItem(
        headlineContent = { Text(stringResource(cleanupTagLabel(entry))) },
        supportingContent = {
            val tail = if (entry.orphan) {
                " · " + stringResource(R.string.cleanup_orphan)
            } else {
                ""
            }
            Text("$sizeText · $dateText$tail")
        },
        leadingContent = {
            Icon(
                when (kind) {
                    ServerFileKind.IMAGE -> Icons.Filled.Image
                    ServerFileKind.VIDEO -> Icons.Filled.Videocam
                    ServerFileKind.VOICE -> Icons.Filled.Mic
                    ServerFileKind.STICKER -> Icons.Filled.EmojiEmotions
                    ServerFileKind.FILE -> Icons.Filled.InsertDriveFile
                },
                contentDescription = null
            )
        },
        trailingContent = {
            Checkbox(checked = checked, onCheckedChange = null)
        },
        colors = CardRowColors(),
        modifier = Modifier.clickableRow(onClick = onToggle)
    )
}

/** The row's main label: the refs tag when known, the file kind otherwise. */
private fun cleanupTagLabel(entry: ServerFileEntry): Int = when (entry.tag) {
    ServerFileTag.CHAT_IMAGE -> R.string.cleanup_kind_chat_image
    ServerFileTag.CHAT_VOICE -> R.string.cleanup_kind_chat_voice
    ServerFileTag.CHAT_VIDEO -> R.string.cleanup_kind_chat_video
    ServerFileTag.CHAT_VIDEO_THUMB -> R.string.cleanup_kind_video_thumb
    ServerFileTag.CHAT_STICKER -> R.string.cleanup_kind_sticker
    ServerFileTag.MOMENT_IMAGE -> R.string.cleanup_kind_moment_image
    ServerFileTag.MOMENT_VIDEO -> R.string.cleanup_kind_moment_video
    ServerFileTag.AVATAR -> R.string.cleanup_kind_avatar
    ServerFileTag.COVER -> R.string.cleanup_kind_cover
    null -> when (ServerFilesLogic.kindOf(null, entry.name)) {
        ServerFileKind.IMAGE -> R.string.cleanup_kind_image
        ServerFileKind.VIDEO -> R.string.cleanup_kind_video
        ServerFileKind.VOICE -> R.string.cleanup_kind_voice
        ServerFileKind.STICKER -> R.string.cleanup_kind_sticker
        ServerFileKind.FILE -> R.string.cleanup_kind_attachment
    }
}

@Composable
private fun groupTitle(
    groupKey: String,
    app: TuxunChatApp,
    me: String,
    myProfile: Profile,
    peerProfiles: Map<String, Profile>
): String = when {
    groupKey == ServerFilesLogic.GROUP_MOMENTS ->
        stringResource(R.string.cleanup_group_moments)
    groupKey == ServerFilesLogic.GROUP_OTHER ->
        stringResource(R.string.cleanup_group_other)
    groupKey == ServerFilesLogic.GROUP_SELF ->
        DisplayNames.resolve(myProfile, null)
    groupKey.startsWith("group:") -> {
        val gid = groupKey.removePrefix("group:")
        app.groups.groupById(gid)?.displayName
            ?: com.tuxunchat.android.util.Str.get(R.string.notif_group_fallback)
    }
    groupKey.startsWith("peer:") -> {
        val pid = groupKey.removePrefix("peer:")
        DisplayNames.resolveOrUnknown(peerProfiles[pid], app.remarks.remarkFor(pid))
    }
    else -> stringResource(R.string.cleanup_group_other)
}

/**
 * The password gate, same shape as the destroy flow's (§31.4):
 * deletion of server files is irreversible, so the login password
 * is verified before anything is deleted.
 */
@Composable
private fun CleanupPasswordDialog(
    app: TuxunChatApp,
    username: String,
    onDismiss: () -> Unit,
    onVerified: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val wrongText = stringResource(R.string.cleanup_password_wrong)
    val failedText = stringResource(R.string.cleanup_password_failed)
    AlertDialog(
        onDismissRequest = { if (!checking) onDismiss() },
        title = { Text(stringResource(R.string.cleanup_password_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.cleanup_password_body))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text(stringResource(R.string.cleanup_password_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    isError = error != null,
                    supportingText = error?.let { msg -> { Text(msg) } },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = password.isNotEmpty() && !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        when (app.admin.verifyLoginPassword(username, password)) {
                            is RepoOutcome.Ok -> onVerified()
                            is RepoOutcome.Failed -> {
                                checking = false
                                error = wrongText
                            }
                            RepoOutcome.NotConfigured -> {
                                checking = false
                                error = failedText
                            }
                        }
                    }
                }
            ) {
                Text(stringResource(R.string.cleanup_confirm_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !checking) {
                Text(stringResource(R.string.cleanup_cancel))
            }
        }
    )
}

/**
 * Builds the refs map (path → what it is) from local data. Purely a
 * labelling aid for the listing: chat payloads give the media kind,
 * my own moments give the moment labels, the profile gives avatar
 * and cover. Any source failing just means fewer labels.
 */
private suspend fun buildServerFileRefs(
    app: TuxunChatApp,
    me: String,
    profile: Profile
): Map<String, ServerFileTag> {
    val refs = mutableMapOf<String, ServerFileTag>()
    val crypto = app.messageCrypto
    for (msg in app.chatStore.messages.value) {
        val c = msg.ciphertext
        val sticker = crypto.parseStickerPayload(c)
        val image = if (sticker == null) crypto.parseImagePayload(c) else null
        val voice = if (sticker == null && image == null) {
            crypto.parseVoicePayload(c)
        } else {
            null
        }
        when {
            sticker != null -> refs[sticker.path] = ServerFileTag.CHAT_STICKER
            image != null -> refs[image.path] = ServerFileTag.CHAT_IMAGE
            voice != null -> refs[voice.path] = ServerFileTag.CHAT_VOICE
            else -> crypto.parseVideoPayload(c)?.let {
                refs[it.videoPath] = ServerFileTag.CHAT_VIDEO
                refs[it.thumbPath] = ServerFileTag.CHAT_VIDEO_THUMB
            }
        }
    }
    for (msg in app.groupStore.messages.value) {
        val c = msg.ciphertext
        val sticker = crypto.parseGroupStickerPayload(c)
        val image = if (sticker == null) crypto.parseGroupImagePayload(c) else null
        val voice = if (sticker == null && image == null) {
            crypto.parseGroupVoicePayload(c)
        } else {
            null
        }
        when {
            sticker != null -> refs[sticker.path] = ServerFileTag.CHAT_STICKER
            image != null -> refs[image.path] = ServerFileTag.CHAT_IMAGE
            voice != null -> refs[voice.path] = ServerFileTag.CHAT_VOICE
            else -> crypto.parseGroupVideoPayload(c)?.let {
                refs[it.videoPath] = ServerFileTag.CHAT_VIDEO
                refs[it.thumbPath] = ServerFileTag.CHAT_VIDEO_THUMB
            }
        }
    }
    when (val outcome = app.moments.loadAuthorMoments(me, emptyList())) {
        is AuthorMomentsOutcome.Ready -> outcome.data.items.forEach { item ->
            item.moment.imagePaths.forEach {
                refs[it] = ServerFileTag.MOMENT_IMAGE
            }
            item.moment.videoPath?.let {
                refs[it] = ServerFileTag.MOMENT_VIDEO
            }
        }
        else -> Unit
    }
    profile.avatarPath?.let { refs[it] = ServerFileTag.AVATAR }
    refs[ProfileMediaPaths.coverPath(me)] = ServerFileTag.COVER
    return refs
}

/** Same size shape as the data page's storage card. */
private fun cleanupSizeLabel(bytes: Long): String {
    if (bytes < 0) return "0 B"
    val units = listOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return if (unit == 0) {
        "$bytes B"
    } else {
        String.format(Locale.US, "%.1f %s", value, units[unit])
    }
}
