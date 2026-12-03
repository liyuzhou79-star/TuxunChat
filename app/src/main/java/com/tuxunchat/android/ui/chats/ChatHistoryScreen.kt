package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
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
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyStateContent
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.Str
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
    val summary: String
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
    LaunchedEffect(peerId) {
        if (peerId == myProfile.id) {
            peerKey = myProfile.publicKey.takeIf { it.isNotBlank() }?.let {
                runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull()
            }
            peerName = myProfile.shownName
        } else {
            peerKey = app.chat.peerPublicKey(peerId)
            val outcome = app.friends.profileById(peerId)
            if (outcome is com.tuxunchat.android.data.RepoOutcome.Ok) {
                outcome.value?.let { peerName = app.displayProfile(it).shownName }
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
                peerHistoryItem(app, message, key, myProfile.id, mine, peerName, editMap)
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
            filtered.mapNotNull { message -> groupHistoryItem(app, message, names, editMap) }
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
    edits: Map<String, com.tuxunchat.android.data.MessageEditLogic.EditedBody> = emptyMap()
): HItem? {
    if (message.isRecalled || message.isFriendNotice() ||
        message.pending || message.failed
    ) {
        return null
    }
    // A one-to-one row is either mine or the peer's — nothing else exists.
    val name = if (message.isMine(myId)) myName else peerName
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
                isSticker = message.isSticker()
            ),
            senderName = name,
            summary = ""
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
                    body = body
                ),
                senderName = name,
                summary = historySummary(decoded.copy(body = body))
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
    edits: Map<String, com.tuxunchat.android.data.MessageEditLogic.EditedBody> = emptyMap()
): HItem? {
    if (message.isRecalled || message.pending || message.failed) return null
    val name = names[message.senderId]
        ?: com.tuxunchat.android.data.DisplayNames.UNKNOWN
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
                isSticker = message.isSticker()
            ),
            senderName = name,
            summary = ""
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
                    body = body
                ),
                senderName = name,
                summary = historySummary(decoded.copy(body = body))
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

/** Date category: days with messages, grouped by month; a tap jumps to the day's first message. */
@Composable
private fun DateResults(
    items: List<HItem>,
    zone: ZoneId,
    onLocate: (HItem) -> Unit
) {
    val byId = remember(items) { items.associateBy { it.id } }
    val buckets = remember(items, zone) {
        HistoryLogic.dayBuckets(items.map { it.entry }, zone)
    }
    val grouped = remember(buckets, zone) {
        buckets.groupBy { monthLabel(it.dayStartMs, zone) }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for ((month, monthBuckets) in grouped) {
            item(key = "h-$month") {
                Text(
                    month,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            items(monthBuckets, key = { it.dayStartMs }) { bucket ->
                val dayLabel = Instant.ofEpochMilli(bucket.dayStartMs).atZone(zone)
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            byId[bucket.firstMessageId]?.let(onLocate)
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            dayLabel,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            stringResource(R.string.history_day_count, bucket.count),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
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
