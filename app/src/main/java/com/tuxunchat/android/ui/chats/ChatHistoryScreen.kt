package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.HistoryLogic
import com.tuxunchat.android.data.LocalGroupMessage
import com.tuxunchat.android.data.LocalMessage
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.TextEnvelope
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyStateContent
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.Str
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One row of a history result, reduced from a decrypted message.
 * The owning variant keeps the source messages by id for thumbs
 * and media opening; this holder is display data only.
 */
private data class HItem(
    val entry: HistoryLogic.Entry,
    val senderName: String,
    val summary: String,
    /** §114: the sender's avatar path for the day-list rows (null = letter block). */
    val avatarPath: String? = null
) {
    val id: String get() = entry.id
    val createdMs: Long get() = entry.createdMs
}

private fun fullTimeLabel(createdMs: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(createdMs).atZone(zone)
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

private fun monthLabel(createdMs: Long, zone: ZoneId): String {
    val date = Instant.ofEpochMilli(createdMs).atZone(zone)
    return "${date.year}-${date.monthValue.toString().padStart(2, '0')}"
}

/**
 * Categorized chat-history search for a one-to-one conversation
 * (design card §29.2): a keyword box scoped to this conversation
 * plus the WeChat-style category grid — date, media, files,
 * links, cards, locations, stickers. Decryption happens on this
 * device only; rows that do not open are skipped, never shown as
 * ciphertext. Tapping a result asks the chat page (via
 * ChatJumpBus, wired by the caller) to scroll to the message.
 */
@Composable
fun ChatHistoryScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    peerId: String,
    onLocate: (messageId: String) -> Unit,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit,
    onBack: () -> Unit
) {
    val allMessages by app.chatStore.messages.collectAsState()
    val storeLoaded by app.chatStore.loaded.collectAsState()
    var peerKey by remember { mutableStateOf<ByteArray?>(null) }
    var peerName by remember { mutableStateOf(myProfile.shownName) }
    // §114: the peer's avatar path for the date view's day list.
    var peerAvatarPath by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(peerId) {
        if (peerId == myProfile.id) {
            peerKey = myProfile.publicKey.takeIf { it.isNotBlank() }?.let {
                runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull()
            }
            peerName = myProfile.shownName
            peerAvatarPath = myProfile.avatarPath
        } else {
            peerKey = app.chat.peerPublicKey(peerId)
            val outcome = app.friends.profileById(peerId)
            if (outcome is com.tuxunchat.android.data.RepoOutcome.Ok) {
                outcome.value?.let {
                    peerName = app.displayProfile(it).shownName
                    peerAvatarPath = it.avatarPath
                }
            }
        }
    }
    var items by remember { mutableStateOf<List<HItem>>(emptyList()) }
    var built by remember { mutableStateOf(false) }
    LaunchedEffect(allMessages, peerKey, peerName) {
        val key = peerKey
        if (key == null) {
            items = emptyList()
            built = storeLoaded
            return@LaunchedEffect
        }
        val mine = myProfile.shownName
        items = withContext(Dispatchers.Default) {
            // §60 F5: temp-room rows (§59.17) are not part of the
            // ordinary conversation's history either.
            val filtered = allMessages.filter {
                it.peerId(myProfile.id) == peerId && it.tempId == null
            }
            // §113: one edit map for this conversation, computed
            // in the same traversal — history rows show the edited
            // text, edit rows themselves never appear.
            val targets = filtered.associate { message ->
                message.id to com.tuxunchat.android.data.MessageEditLogic.Target(
                    messageId = message.id,
                    senderId = message.senderId,
                    createdMs = message.createdMs,
                    isText = message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                    burnSeconds = message.burnSeconds,
                    recalledAt = message.recalledAt
                )
            }
            val edits = filtered.mapNotNull { message ->
                if (message.msgType != com.tuxunchat.android.data.MessageRow.TYPE_TEXT) {
                    return@mapNotNull null
                }
                val decoded = app.chat.decryptEnvelope(message, key)
                if (decoded?.isMsgEdit == true && decoded.editTargetId != null) {
                    com.tuxunchat.android.data.MessageEditLogic.EditRow(
                        messageId = message.id,
                        senderId = message.senderId,
                        createdMs = message.createdMs,
                        failed = message.failed,
                        targetId = decoded.editTargetId,
                        newBody = decoded.body
                    )
                } else {
                    null
                }
            }
            val editMap = com.tuxunchat.android.data.MessageEditLogic
                .editsFor(targets, edits)
            filtered.mapNotNull { message ->
                peerHistoryItem(
                    app, message, key, myProfile.id, mine, peerName, editMap,
                    myAvatarPath = myProfile.avatarPath,
                    peerAvatarPath = peerAvatarPath
                )
            }
        }
        built = true
    }
    val byId = remember(allMessages, peerId) {
        allMessages.filter { it.peerId(myProfile.id) == peerId && it.tempId == null }
            .associateBy { it.id }
    }
    HistoryBody(
        app = app,
        items = items,
        ready = built,
        onLocate = onLocate,
        thumbLoader = { item ->
            val message = byId[item.id]
            val key = peerKey
            when {
                message == null || key == null -> null
                item.entry.isVideo -> app.chat.videoThumbBytes(message, key)
                item.entry.isSticker -> app.chat.stickerPlainBytes(message, key)
                item.entry.isImage -> app.chat.imagePlainBytes(message, key)
                else -> null
            }
        },
        onOpenMedia = { item ->
            val message = byId[item.id]
            val key = peerKey
            if (message != null && key != null) {
                openPeerMedia(app, message, key, onOpenImage, onOpenVideo)
            }
        },
        onBack = onBack
    )
}

/** Group variant of the history pages (§29.2): same skeleton, group pipeline. */
@Composable
fun GroupChatHistoryScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    groupId: String,
    onLocate: (messageId: String) -> Unit,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit,
    onBack: () -> Unit
) {
    val allMessages by app.groupStore.messages.collectAsState()
    var names by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // §114: sender id -> avatar path for the date view's day list.
    var avatars by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }
    LaunchedEffect(groupId) {
        val membersOutcome = app.groups.loadMembers(groupId)
        if (membersOutcome is com.tuxunchat.android.data.GroupsOutcome.Ok) {
            val members = membersOutcome.value
            val profiles = app.friends.loadProfiles(members.map { it.userId })
            val profileMap = (profiles as? com.tuxunchat.android.data.RepoOutcome.Ok)
                ?.value ?: emptyMap()
            names = members.associate { member ->
                member.userId to (
                    member.nickname.takeIf { it.isNotBlank() }
                        ?: profileMap[member.userId]?.let { app.displayName(it) }
                        ?: com.tuxunchat.android.data.DisplayNames.UNKNOWN
                    )
            }
            // §114: same profiles, avatar paths; my own local
            // avatar wins for my id when the member list lags.
            avatars = members.associate { member ->
                member.userId to profileMap[member.userId]?.avatarPath
            } + (myProfile.id to myProfile.avatarPath)
        }
    }
    var items by remember { mutableStateOf<List<HItem>>(emptyList()) }
    var built by remember { mutableStateOf(false) }
    LaunchedEffect(allMessages, names) {
        items = withContext(Dispatchers.Default) {
            val filtered = allMessages.filter { it.groupId == groupId }
            // §113: one edit map for this conversation — history
            // rows show the edited text, edit rows never appear
            // (isGroupDataRow already covers them below).
            val targets = filtered.associate { message ->
                message.id to com.tuxunchat.android.data.MessageEditLogic.Target(
                    messageId = message.id,
                    senderId = message.senderId,
                    createdMs = message.createdMs,
                    isText = message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                    burnSeconds = message.burnSeconds,
                    recalledAt = message.recalledAt
                )
            }
            val edits = filtered.mapNotNull { message ->
                if (message.msgType != com.tuxunchat.android.data.MessageRow.TYPE_TEXT) {
                    return@mapNotNull null
                }
                val decoded = app.groups.decryptEnvelope(message)
                if (decoded?.isMsgEdit == true && decoded.editTargetId != null) {
                    com.tuxunchat.android.data.MessageEditLogic.EditRow(
                        messageId = message.id,
                        senderId = message.senderId,
                        createdMs = message.createdMs,
                        failed = message.failed,
                        targetId = decoded.editTargetId,
                        newBody = decoded.body
                    )
                } else {
                    null
                }
            }
            val editMap = com.tuxunchat.android.data.MessageEditLogic
                .editsFor(targets, edits)
            filtered.mapNotNull { message ->
                groupHistoryItem(app, message, names, editMap, avatars = avatars)
            }
        }
        built = true
    }
    val byId = remember(allMessages, groupId) {
        allMessages.filter { it.groupId == groupId }.associateBy { it.id }
    }
    HistoryBody(
        app = app,
        items = items,
        ready = built,
        onLocate = onLocate,
        thumbLoader = { item ->
            val message = byId[item.id] ?: return@HistoryBody null
            when {
                item.entry.isVideo -> app.groups.videoThumbBytes(message)
                item.entry.isSticker -> app.groups.stickerPlainBytes(message)
                item.entry.isImage -> app.groups.imagePlainBytes(message)
                else -> null
            }
        },
        onOpenMedia = { item ->
            val message = byId[item.id] ?: return@HistoryBody
            openGroupMedia(app, message, onOpenImage, onOpenVideo)
        },
        onBack = onBack
    )
}

/** Reduces one one-to-one message to a history row, or null to skip it. */
private fun peerHistoryItem(
    app: TuxunChatApp,
    message: LocalMessage,
    peerKey: ByteArray,
    myId: String,
    myName: String,
    peerName: String,
    /** §113: the conversation's folded edit map (target id -> new text). */
    edits: Map<String, com.tuxunchat.android.data.MessageEditLogic.EditedBody> = emptyMap(),
    /** §114: avatar paths for the day-list rows. */
    myAvatarPath: String? = null,
    peerAvatarPath: String? = null
): HItem? {
    if (message.isFriendNotice() ||
        message.pending || message.failed
    ) {
        return null
    }
    // §114: a recalled row stays as a placeholder — the recall
    // note only, never the original content (no decryption at
    // all). It reaches the date view's day list; every other
    // category and the keyword search filter it out by the
    // empty body / kind / media flags (HistoryLogic pins it).
    if (message.isRecalled) {
        return HItem(
            entry = HistoryLogic.Entry(
                id = message.id,
                createdMs = message.createdMs,
                senderId = message.senderId,
                isRecalled = true
            ),
            senderName = if (message.isMine(myId)) myName else peerName,
            summary = message.recallNote?.takeIf { it.isNotBlank() }
                ?: Str.get(R.string.main_summary_recalled),
            avatarPath = if (message.isMine(myId)) myAvatarPath else peerAvatarPath
        )
    }
    // A one-to-one row is either mine or the peer's — nothing else exists.
    val name = if (message.isMine(myId)) myName else peerName
    val avatarPath = if (message.isMine(myId)) myAvatarPath else peerAvatarPath
    return when {
        message.isImage() || message.isVideo() || message.isVoice() ||
            message.isSticker() -> HItem(
            entry = HistoryLogic.Entry(
                id = message.id,
                createdMs = message.createdMs,
                senderId = message.senderId,
                isImage = message.isImage(),
                isVideo = message.isVideo(),
                isVoice = message.isVoice(),
                isSticker = message.isSticker(),
                // §114: burn rows never enter the date view.
                isBurn = message.burnSeconds != null
            ),
            senderName = name,
            summary = "",
            avatarPath = avatarPath
        )
        else -> {
            val decoded = app.chat.decryptEnvelope(message, peerKey) ?: return null
            if (decoded.isPat || decoded.isCallLog) return null
            // §79: share rows are system rows, not history entries.
            if (decoded.isShareRow) return null
            // §113: edit rows never appear; their target shows the
            // edited text (and the summary follows it).
            if (decoded.isMsgEdit) return null
            val body = edits[message.id]?.body ?: decoded.body
            HItem(
                entry = HistoryLogic.Entry(
                    id = message.id,
                    createdMs = message.createdMs,
                    senderId = message.senderId,
                    kind = decoded.kind,
                    body = body,
                    // §114: burn rows never enter the date view.
                    isBurn = message.burnSeconds != null
                ),
                senderName = name,
                summary = historySummary(decoded.copy(body = body)),
                avatarPath = avatarPath
            )
        }
    }
}

/** Reduces one group message to a history row, or null to skip it. */
private fun groupHistoryItem(
    app: TuxunChatApp,
    message: LocalGroupMessage,
    names: Map<String, String>,
    /** §113: the conversation's folded edit map (target id -> new text). */
    edits: Map<String, com.tuxunchat.android.data.MessageEditLogic.EditedBody> = emptyMap(),
    /** §114: sender id -> avatar path, for the day-list rows. */
    avatars: Map<String, String?> = emptyMap()
): HItem? {
    if (message.pending || message.failed) return null
    val name = names[message.senderId]
        ?: com.tuxunchat.android.data.DisplayNames.UNKNOWN
    val avatarPath = avatars[message.senderId]
    // §114: a recalled row stays as a placeholder — the recall
    // note only, never the original content (no decryption at
    // all). See peerHistoryItem for the full reasoning.
    if (message.isRecalled) {
        return HItem(
            entry = HistoryLogic.Entry(
                id = message.id,
                createdMs = message.createdMs,
                senderId = message.senderId,
                isRecalled = true
            ),
            senderName = name,
            summary = message.recallNote?.takeIf { it.isNotBlank() }
                ?: Str.get(R.string.main_summary_recalled),
            avatarPath = avatarPath
        )
    }
    return when {
        message.isImage() || message.isVideo() || message.isVoice() ||
            message.isSticker() -> HItem(
            entry = HistoryLogic.Entry(
                id = message.id,
                createdMs = message.createdMs,
                senderId = message.senderId,
                isImage = message.isImage(),
                isVideo = message.isVideo(),
                isVoice = message.isVoice(),
                isSticker = message.isSticker(),
                // §114: burn rows never enter the date view.
                isBurn = message.burnSeconds != null
            ),
            senderName = name,
            summary = "",
            avatarPath = avatarPath
        )
        else -> {
            val decoded = app.groups.decryptEnvelope(message) ?: return null
            if (decoded.isPat || decoded.isCallLog) return null
            // §77 F2: poll/chain data rows are not history entries
            // (a join would list its raw line; a ballot would list
            // an empty row).
            if (decoded.isGroupDataRow) return null
            // §113: the target shows the edited text (and the
            // summary follows it); edit rows are data rows, so
            // they never appear (the check above).
            val body = edits[message.id]?.body ?: decoded.body
            HItem(
                entry = HistoryLogic.Entry(
                    id = message.id,
                    createdMs = message.createdMs,
                    senderId = message.senderId,
                    kind = decoded.kind,
                    body = body,
                    // §114: burn rows never enter the date view.
                    isBurn = message.burnSeconds != null
                ),
                senderName = name,
                summary = historySummary(decoded.copy(body = body)),
                avatarPath = avatarPath
            )
        }
    }
}

/** One-line summary of a text row for the result lists. */
private fun historySummary(decoded: TextEnvelope.Decoded): String = when {
    decoded.isCard -> decoded.card?.name ?: ""
    decoded.isLoc -> decoded.location?.address?.takeIf { it.isNotBlank() }
        ?: Str.get(R.string.main_summary_loc).ifEmpty { TextEnvelope.LOCATION_SUMMARY }
    // §67 F3: spoiler rows summarize to the mask, never the body.
    else -> decoded.previewSummary(
        Str.get(R.string.chat_spoiler_preview)
            .ifEmpty { TextEnvelope.SPOILER_SUMMARY }
    )
}

private suspend fun openPeerMedia(
    app: TuxunChatApp,
    message: LocalMessage,
    peerKey: ByteArray,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit
) {
    when {
        message.isVideo() -> {
            val bytes = app.chat.videoPlainBytes(message, peerKey)
            if (bytes != null) {
                VideoPlayerState.bytes = bytes
                onOpenVideo()
            }
        }
        message.isVoice() -> {
            val bytes = app.chat.voicePlainBytes(message, peerKey)
            if (bytes != null) app.voicePlayer.toggle(message.id, bytesProvider = { bytes })
        }
        else -> {
            val bytes = if (message.isSticker()) {
                app.chat.stickerPlainBytes(message, peerKey)
            } else {
                app.chat.imagePlainBytes(message, peerKey)
            }
            val bitmap = bytes?.let {
                runCatching { com.tuxunchat.android.util.ImageShrink.decodeBounded(it, 2048) }.getOrNull()
            }
            if (bitmap != null) {
                ImageViewerState.open(
                                    bitmap = bitmap.asImageBitmap(),
                                    bytes = null,
                                    saveAllowed = true,
                                    title = "",
                                    secure = false
                                )
                onOpenImage()
            }
        }
    }
}

private suspend fun openGroupMedia(
    app: TuxunChatApp,
    message: LocalGroupMessage,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit
) {
    when {
        message.isVideo() -> {
            val bytes = app.groups.videoPlainBytes(message)
            if (bytes != null) {
                VideoPlayerState.bytes = bytes
                onOpenVideo()
            }
        }
        message.isVoice() -> {
            val bytes = app.groups.voicePlainBytes(message)
            if (bytes != null) app.voicePlayer.toggle(message.id, bytesProvider = { bytes })
        }
        else -> {
            val bytes = if (message.isSticker()) {
                app.groups.stickerPlainBytes(message)
            } else {
                app.groups.imagePlainBytes(message)
            }
            val bitmap = bytes?.let {
                runCatching { com.tuxunchat.android.util.ImageShrink.decodeBounded(it, 2048) }.getOrNull()
            }
            if (bitmap != null) {
                ImageViewerState.open(
                                    bitmap = bitmap.asImageBitmap(),
                                    bytes = null,
                                    saveAllowed = true,
                                    title = "",
                                    secure = false
                                )
                onOpenImage()
            }
        }
    }
}

/**
 * The shared page skeleton: fixed keyword box on top, then one
 * scrolling list — the category grid at home, or the chosen
 * category's results.
 */
@Composable
private fun HistoryBody(
    app: TuxunChatApp,
    items: List<HItem>,
    ready: Boolean,
    onLocate: (messageId: String) -> Unit,
    thumbLoader: suspend (HItem) -> ByteArray?,
    onOpenMedia: suspend (HItem) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<HistoryLogic.Category?>(null) }
    val zone = remember { ZoneId.systemDefault() }
    val entries = remember(items) { items.map { it.entry } }
    val byId = remember(items) { items.associateBy { it.id } }

    DetailScaffold(title = stringResource(R.string.history_title), onBack = onBack) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.history_search_hint)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
            when {
                !ready -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                query.isNotBlank() -> {
                    val hits = HistoryLogic.search(entries, query)
                        .mapNotNull { byId[it.id] }
                    if (hits.isEmpty()) {
                        // §44 F1: centre the empty state like the
                        // full-page EmptyState instead of hugging the top.
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            EmptyStateContent(
                                icon = Icons.Filled.ImageSearch,
                                title = stringResource(R.string.history_search_empty),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 32.dp)
                            )
                        }
                    } else {
                        SummaryList(
                            rows = hits,
                            zone = zone,
                            onLocate = { item ->
                                app.haptics.perform(HapticLevel.L1)
                                onLocate(item.id)
                            }
                        )
                    }
                }
                category == null -> CategoryHome(
                    onPick = { picked ->
                        app.haptics.perform(HapticLevel.L1)
                        category = picked
                    }
                )
                else -> CategoryResults(
                    app = app,
                    category = category!!,
                    items = items,
                    zone = zone,
                    onLocate = { item ->
                        app.haptics.perform(HapticLevel.L1)
                        onLocate(item.id)
                    },
                    thumbLoader = thumbLoader,
                    onOpenMedia = { item -> scope.launch { onOpenMedia(item) } },
                    onCloseCategory = { category = null }
                )
            }
        }
    }
}

/** The category grid (WeChat layout: three text columns, thin dividers). */
@Composable
private fun CategoryHome(onPick: (HistoryLogic.Category) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                stringResource(R.string.history_section_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column {
                    HistoryLogic.GRID_ORDER.chunked(3).forEachIndexed { rowIndex, row ->
                        if (rowIndex > 0) GroupDivider(0.dp)
                        Row(modifier = Modifier.fillMaxWidth()) {
                            row.forEachIndexed { colIndex, cat ->
                                if (colIndex > 0) {
                                    // Thin vertical rule between columns.
                                    Box(
                                        modifier = Modifier
                                            .padding(vertical = 10.dp)
                                            .size(width = 1.dp, height = 36.dp)
                                            .background(
                                                MaterialTheme.colorScheme.outlineVariant
                                            )
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onPick(cat) }
                                        .padding(vertical = 18.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        stringResource(categoryLabel(cat)),
                                        style = MaterialTheme.typography.bodyLarge,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                            // Pad a short last row to three columns.
                            repeat(3 - row.size) {
                                Box(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun categoryLabel(category: HistoryLogic.Category): Int = when (category) {
    HistoryLogic.Category.DATE -> R.string.history_cat_date
    HistoryLogic.Category.MEDIA -> R.string.history_cat_media
    HistoryLogic.Category.FILES -> R.string.history_cat_files
    HistoryLogic.Category.LINK -> R.string.history_cat_link
    HistoryLogic.Category.CARD -> R.string.history_cat_card
    HistoryLogic.Category.LOCATION -> R.string.history_cat_location
    HistoryLogic.Category.STICKER -> R.string.history_cat_sticker
}

/** Results of one category, with a header row that returns to the grid. */
@Composable
private fun CategoryResults(
    app: TuxunChatApp,
    category: HistoryLogic.Category,
    items: List<HItem>,
    zone: ZoneId,
    onLocate: (HItem) -> Unit,
    thumbLoader: suspend (HItem) -> ByteArray?,
    onOpenMedia: (HItem) -> Unit,
    onCloseCategory: () -> Unit
) {
    val filtered = remember(items, category) {
        val ids = HistoryLogic.filter(items.map { it.entry }, category)
            .map { it.id }.toSet()
        items.filter { it.id in ids }
            .sortedByDescending { it.createdMs }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCloseCategory() }
        ) {
            Text(
                "‹ " + stringResource(R.string.history_all_types) +
                    " · " + stringResource(categoryLabel(category)),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
        when {
            filtered.isEmpty() -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                EmptyStateContent(
                    icon = Icons.Filled.ImageSearch,
                    title = stringResource(R.string.history_category_empty),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp)
                )
            }
            category == HistoryLogic.Category.DATE -> DateResults(
                items = items,
                zone = zone,
                onLocate = onLocate
            )
            category == HistoryLogic.Category.MEDIA ||
                category == HistoryLogic.Category.STICKER -> MediaGrid(
                rows = filtered,
                thumbLoader = thumbLoader,
                onOpenMedia = onOpenMedia
            )
            category == HistoryLogic.Category.FILES -> FileResults(
                rows = filtered,
                zone = zone,
                onLocate = onLocate
            )
            else -> SummaryList(
                rows = filtered,
                zone = zone,
                onLocate = onLocate
            )
        }
    }
}

/** §114: date category — a WeChat-style calendar, then one day's rows.
 *
 * The calendar opens on the current month; days with messages get
 * a dot underneath, days without (and future days) are grey and
 * untappable. Tapping a dotted day lists that day's rows oldest
 * first; tapping a row jumps back to the message in the chat
 * (the existing ChatJumpBus path — the recall placeholder lands
 * on the timeline's recall notice, which is a real Entry there).
 * Burn rows never reach this view (HistoryLogic filters them out
 * of the buckets and the day list alike).
 */
@Composable
private fun DateResults(
    items: List<HItem>,
    zone: ZoneId,
    onLocate: (HItem) -> Unit
) {
    val entries = remember(items) { items.map { it.entry } }
    val buckets = remember(entries, zone) {
        HistoryLogic.dayBuckets(entries, zone)
    }
    val daysWith = remember(buckets, zone) {
        buckets.map {
            Instant.ofEpochMilli(it.dayStartMs).atZone(zone).toLocalDate()
        }.toSet()
    }
    val range = remember(entries, zone) {
        HistoryLogic.visibleMonthRange(entries, zone, System.currentTimeMillis())
    }
    val today = remember(zone) { LocalDate.now(zone) }
    var month by remember { mutableStateOf(YearMonth.now(zone)) }
    var selectedDay by remember { mutableStateOf<LocalDate?>(null) }
    // The range is non-null whenever this view renders (an empty
    // date category shows the empty state one level up); the
    // fallbacks only keep the nav buttons honest if it ever is.
    val minMonth = range?.first ?: month
    val maxMonth = range?.second ?: month

    val day = selectedDay
    if (day != null) {
        DayResults(
            items = items,
            day = day,
            zone = zone,
            onLocate = onLocate,
            onBackToCalendar = { selectedDay = null }
        )
        return
    }

    val monthName = month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    val weekdays = remember {
        // Split once per language; both locales carry seven items.
        Str.get(R.string.history_weekdays).split(" ").filter { it.isNotEmpty() }
    }
    val cells = remember(month) { HistoryLogic.monthGrid(month) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { month = month.minusMonths(1) },
                enabled = month > minMonth
            ) {
                Icon(Icons.Filled.ChevronLeft, contentDescription = null)
            }
            Text(
                stringResource(
                    R.string.history_month_title,
                    month.year, month.monthValue, monthName
                ),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = { month = YearMonth.now(zone) },
                enabled = month != YearMonth.now(zone)
            ) {
                Text(stringResource(R.string.history_calendar_today))
            }
            IconButton(
                onClick = { month = month.plusMonths(1) },
                enabled = month < maxMonth
            ) {
                Icon(Icons.Filled.ChevronRight, contentDescription = null)
            }
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            for (index in 0 until 7) {
                Text(
                    weekdays.getOrElse(index) { "" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        for (row in cells.chunked(7)) {
            Row(modifier = Modifier.fillMaxWidth()) {
                for (cellDay in row) {
                    if (cellDay == null) {
                        Box(modifier = Modifier.weight(1f).height(48.dp))
                    } else {
                        val hasMessages = cellDay in daysWith
                        val isToday = cellDay == today
                        val tappable = hasMessages
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .then(
                                        if (isToday) Modifier.border(
                                            1.dp,
                                            MaterialTheme.colorScheme.primary,
                                            CircleShape
                                        ) else Modifier
                                    )
                                    .then(
                                        if (tappable) Modifier.clickable {
                                            selectedDay = cellDay
                                        } else Modifier
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        cellDay.dayOfMonth.toString(),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = when {
                                            !hasMessages ->
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                                    .copy(alpha = 0.38f)
                                            else -> MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(4.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (hasMessages) {
                                                    MaterialTheme.colorScheme.primary
                                                } else Color.Transparent
                                            )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** §114: one day's rows, oldest first; a tap jumps back to the message. */
@Composable
private fun DayResults(
    items: List<HItem>,
    day: LocalDate,
    zone: ZoneId,
    onLocate: (HItem) -> Unit,
    onBackToCalendar: () -> Unit
) {
    val entries = remember(items) { items.map { it.entry } }
    val dayItems = remember(entries, day, zone) {
        val byId = items.associateBy { it.id }
        HistoryLogic.entriesOnDay(entries, day, zone)
            .mapNotNull { byId[it.id] }
    }
    val dayName = day.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onBackToCalendar() }
        ) {
            Text(
                "‹ " + stringResource(
                    R.string.history_day_title,
                    day.year, day.monthValue, day.dayOfMonth, dayName
                ) + " · " + stringResource(
                    R.string.history_day_count, dayItems.size
                ),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(dayItems, key = { it.id }) { item ->
                val headline = when {
                    item.entry.isRecalled -> item.summary
                    item.entry.isImage -> stringResource(R.string.main_summary_image)
                    item.entry.isVideo -> stringResource(R.string.main_summary_video)
                    item.entry.isVoice -> stringResource(R.string.main_summary_voice)
                    item.entry.isSticker -> stringResource(R.string.main_summary_sticker)
                    else -> item.summary.ifBlank {
                        stringResource(R.string.history_no_text)
                    }
                }
                val timeLabel = Instant.ofEpochMilli(item.createdMs).atZone(zone)
                    .format(DateTimeFormatter.ofPattern("HH:mm"))
                ListItem(
                    colors = CardRowColors(),
                    leadingContent = {
                        AvatarBlock(
                            displayName = item.senderName,
                            username = item.entry.senderId,
                            size = 36,
                            avatarPath = item.avatarPath
                        )
                    },
                    headlineContent = {
                        Text(
                            headline,
                            maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    },
                    supportingContent = {
                        Text("${item.senderName} · $timeLabel")
                    },
                    modifier = Modifier.clickableRow { onLocate(item) }
                )
                GroupDivider(16.dp)
            }
        }
    }
}

/** Media/sticker results: a three-column thumbnail grid; a tap opens the viewer/player. */
@Composable
private fun MediaGrid(
    rows: List<HItem>,
    thumbLoader: suspend (HItem) -> ByteArray?,
    onOpenMedia: (HItem) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(rows.chunked(3), key = { row -> row.first().id }) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (item in row) {
                    MediaCell(
                        item = item,
                        thumbLoader = thumbLoader,
                        onClick = { onOpenMedia(item) },
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(3 - row.size) {
                    Box(modifier = Modifier.weight(1f).aspectRatio(1f))
                }
            }
        }
    }
}

@Composable
private fun MediaCell(
    item: HItem,
    thumbLoader: suspend (HItem) -> ByteArray?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var thumb by remember(item.id) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(item.id) { thumb = thumbLoader(item) }
    val bitmap = remember(thumb) {
        thumb?.let {
            runCatching {
                // §64 F4: bounded decode like every other surface
                // (§54 F2) — a fixed inSampleSize does not cap the
                // output edge, and §59.3 originals can be huge.
                com.tuxunchat.android.util.ImageShrink.decodeBounded(it, 512)
                    ?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                // §39.6: the cell is an image-only tap target;
                // give it the same description the bubbles use.
                contentDescription = stringResource(
                    if (item.entry.isVideo) {
                        R.string.chat_video_desc
                    } else {
                        R.string.chat_image_desc
                    }
                ),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                }
            }
        }
        if (item.entry.isVideo) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/** Files results: every attachment, month-grouped; a tap jumps back to the message. */
@Composable
private fun FileResults(
    rows: List<HItem>,
    zone: ZoneId,
    onLocate: (HItem) -> Unit
) {
    val grouped = remember(rows, zone) { rows.groupBy { monthLabel(it.createdMs, zone) } }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for ((month, monthRows) in grouped) {
            item(key = "h-$month") {
                Text(
                    month,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            items(monthRows, key = { it.id }) { item ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onLocate(item) }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            when {
                                item.entry.isVoice -> Icons.Filled.Mic
                                item.entry.isVideo -> Icons.Filled.PlayArrow
                                else -> Icons.Filled.Image
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.padding(start = 12.dp)) {
                            Text(
                                stringResource(
                                    when {
                                        item.entry.isVideo -> R.string.main_summary_video
                                        item.entry.isVoice -> R.string.main_summary_voice
                                        else -> R.string.main_summary_image
                                    }
                                ),
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Text(
                                "${item.senderName} · ${fullTimeLabel(item.createdMs, zone)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Text-shaped results (links, cards, locations, keyword hits): tap jumps back. */
@Composable
private fun SummaryList(
    rows: List<HItem>,
    zone: ZoneId,
    onLocate: (HItem) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp)
    ) {
        items(rows, key = { it.id }) { item ->
            ListItem(
                colors = CardRowColors(),
                headlineContent = {
                    Text(
                        item.summary.ifBlank {
                            stringResource(R.string.history_no_text)
                        },
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                },
                supportingContent = {
                    Text("${item.senderName} · ${fullTimeLabel(item.createdMs, zone)}")
                },
                modifier = Modifier.clickableRow { onLocate(item) }
            )
            GroupDivider(16.dp)
        }
    }
}
