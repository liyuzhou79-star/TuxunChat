package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.ChatJumpBus
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.DisplayNames
import com.tuxunchat.android.data.LocalGroupMessage
import com.tuxunchat.android.data.LocalMessage
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.displayName
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.SearchLogic
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.util.HapticLevel
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class RecordHit(
    val message: LocalMessage,
    val peer: Profile?,
    val plain: String,
    /** §159 F2: judged on the row's REAL body at scan time, never on the masked summary. */
    val hasLink: Boolean = false
)

private data class GroupRecordHit(
    val message: LocalGroupMessage,
    val groupName: String,
    val senderName: String,
    val plain: String,
    /** §159 F2: judged on the row's REAL body at scan time, never on the masked summary. */
    val hasLink: Boolean = false
)

/** One row of the merged chat-records section (§56 F2). */
private sealed interface RecordRow {
    val createdMs: Long
    val rowKey: String

    /** Plain (spoiler-masked) text the row matched on (§67 F3). */
    val plain: String

    /**
     * True when the row's REAL body carries a URL (§159 F2): the
     * LINKS filter judges this, never the masked summary, so a
     * spoiler row with a link still belongs in the LINKS filter —
     * exactly as the records page's LINK category judges the real
     * body (§86 F1's other half).
     */
    val hasLink: Boolean

    data class Peer(val hit: RecordHit) : RecordRow {
        override val createdMs: Long get() = hit.message.createdMs
        override val rowKey: String get() = "r-" + hit.message.id
        override val plain: String get() = hit.plain
        override val hasLink: Boolean get() = hit.hasLink
    }

    data class Group(val hit: GroupRecordHit) : RecordRow {
        override val createdMs: Long get() = hit.message.createdMs
        override val rowKey: String get() = "g-" + hit.message.id
        override val plain: String get() = hit.plain
        override val hasLink: Boolean get() = hit.hasLink
    }
}

/**
 * One image / video / voice row matched by conversation name
 * (§102.1): attachment rows carry no searchable text, so the match
 * key is the conversation's display name. [kind] is IMAGE for
 * pictures; VIDEO / VOICE are the FILES type.
 */
private data class MediaHit(
    val messageId: String,
    val isGroup: Boolean,
    val conversationId: String,
    val title: String,
    val kind: SearchLogic.AttachmentKind,
    val createdMs: Long
) {
    val rowKey: String get() = "m-" + messageId
}

/** What one debounced scan pass returns (§102.4). */
private data class ScanResult(
    val records: List<RecordRow>,
    val media: List<MediaHit>
)

/**
 * Global search (design card §9): contacts by name, and chat records
 * searched over the LOCAL ciphertext store — decryption happens in
 * memory on this device only, plaintext never leaves it. Keywords
 * are highlighted in both sections.
 */
@Composable
fun SearchScreen(
    app: TuxunChatApp,
    profile: Profile,
    onOpenFriendProfile: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenGroupChat: (String) -> Unit,
    onBack: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    // Result filter (§18.14, §102.1): all / contacts / messages /
    // images / files / links / favorites.
    var filter by remember { mutableStateOf(SearchLogic.SearchFilter.ALL) }
    val favoriteEntries by app.favorites.entries.collectAsState()
    val focusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val messages by app.chatStore.messages.collectAsState()
    val groupMessages by app.groupStore.messages.collectAsState()
    val myGroups by app.groups.myGroups.collectAsState()
    val recentSearches by app.settings.recentSearches.collectAsState(initial = emptyList())
    var friendsById by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    // §56 F7: profiles of people I have records with but who are no
    // longer in the friend list — their records still exist in the
    // chats, so they must stay searchable. Contacts still come from
    // friendsById alone; this map only feeds the records scan.
    var extraProfiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var recordHits by remember { mutableStateOf<List<RecordRow>>(emptyList()) }
    var mediaHits by remember { mutableStateOf<List<MediaHit>>(emptyList()) }
    val zone = remember { ZoneId.systemDefault() }
    val timeLabels = com.tuxunchat.android.ui.common.rememberTimeLabels()
    val friendFallback = stringResource(R.string.notif_friend_fallback)

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        val outcome = app.friends.loadFriendships()
        if (outcome is RepoOutcome.Ok) {
            val ids = Relations.friendIds(profile.id, outcome.value)
            val loaded = app.friends.loadProfiles(ids + profile.id)
            if (loaded is RepoOutcome.Ok) friendsById = loaded.value
        }
    }

    // §56 F7: top up profiles for record peers who are not friends
    // (any more). Runs when the message store or the friend map
    // changes; each id is fetched at most once per page visit.
    LaunchedEffect(messages, friendsById) {
        val missing = messages.map { it.peerId(profile.id) }
            .distinct()
            .filter { it != profile.id && it !in friendsById && it !in extraProfiles }
        if (missing.isNotEmpty()) {
            val loaded = app.friends.loadProfiles(missing)
            if (loaded is RepoOutcome.Ok) extraProfiles = extraProfiles + loaded.value
        }
    }

    val trimmed = query.trim()
    // Contacts are searched and shown under my remark when I set one (§13.2).
    val remarksMap by app.remarks.remarks.collectAsState()
    val contactHits = remember(trimmed, friendsById, remarksMap) {
        if (trimmed.isEmpty()) {
            emptyList()
        } else {
            friendsById.values
                .filter { it.id != profile.id }
                .map { app.displayProfile(it) }
                .filter {
                    SearchLogic.matches(it.shownName, trimmed) ||
                        SearchLogic.matches(it.username, trimmed) ||
                        // §59.9: pinyin (full + initials) on names.
                        com.tuxunchat.android.util.Pinyin.matches(
                            trimmed, it.shownName
                        )
                }
                .sortedBy { it.shownName }
        }
    }

    // Audit U17: which query the current recordHits belong to, and
    // whether the (async, decrypting) record search for the current
    // query is still running. Without this the page mixed the old
    // query's record hits with the new query's contact hits and
    // flashed "nothing found" mid-search.
    var recordHitsQuery by remember { mutableStateOf("") }
    var searchingRecords by remember { mutableStateOf(false) }

    // Chat records: decrypt locally, match, newest first. One-to-one
    // and group records share the section, merged by time (§56 F2).
    // Attachment rows ride the same pass, matched by conversation
    // name (§102.1) — they never decrypt.
    LaunchedEffect(trimmed, messages, groupMessages, friendsById, extraProfiles, myGroups) {
        if (trimmed.isEmpty()) {
            recordHits = emptyList()
            mediaHits = emptyList()
            recordHitsQuery = ""
            searchingRecords = false
            return@LaunchedEffect
        }
        searchingRecords = true
        // §56 F6: debounce — a newer keystroke cancels this effect
        // before the expensive decrypt scan even starts, and the
        // loops below bail out cooperatively when cancelled.
        delay(200)
        val scan = withContext(Dispatchers.Default) {
            val peers = friendsById + extraProfiles
            // §67 F3: the mask every spoiler hit displays instead
            // of its covered body.
            val spoilerMask = com.tuxunchat.android.util.Str.get(
                com.tuxunchat.android.R.string.chat_spoiler_preview
            ).ifEmpty { com.tuxunchat.android.data.TextEnvelope.SPOILER_SUMMARY }
            val rows = mutableListOf<RecordRow>()
            val media = mutableListOf<MediaHit>()
            var scanned = 0
            // §113: one edit map across all conversations
            // (message ids are globally unique), built in a first
            // decrypt pass — edit rows never match, targets match
            // on their edited text.
            val editTargets = messages.associate { message ->
                message.id to com.tuxunchat.android.data.MessageEditLogic.Target(
                    messageId = message.id,
                    senderId = message.senderId,
                    createdMs = message.createdMs,
                    isText = message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                    burnSeconds = message.burnSeconds,
                    recalledAt = message.recalledAt
                )
            }
            var editScanned = 0
            val editRows = messages.mapNotNull { message ->
                if (++editScanned % 64 == 0) currentCoroutineContext().ensureActive()
                if (message.msgType != com.tuxunchat.android.data.MessageRow.TYPE_TEXT ||
                    message.tempId != null || message.pending || message.failed ||
                    message.isRecalled
                ) {
                    return@mapNotNull null
                }
                val peer = peers[message.peerId(profile.id)] ?: return@mapNotNull null
                val peerKey = peer.publicKey
                    .takeIf { it.isNotBlank() }
                    ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
                    ?: return@mapNotNull null
                val decoded = app.chat.decryptEnvelope(message, peerKey)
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
            val peerEditMap = com.tuxunchat.android.data.MessageEditLogic
                .editsFor(editTargets, editRows)
            for (message in messages) {
                if (++scanned % 64 == 0) currentCoroutineContext().ensureActive()
                // §60 F5: temp-room rows (§59.17) are not ordinary
                // chat records — they never surface in search.
                if (message.tempId != null) continue
                if (message.pending || message.failed) continue
                // §56 F1: a recalled message's text is gone — it must
                // not surface here either (the history pages already
                // skip recalled rows).
                if (message.isRecalled) continue
                val peer = peers[message.peerId(profile.id)] ?: continue
                // §102.1: attachment rows carry no searchable text —
                // they match by conversation name, and never decrypt.
                if (message.isImage() || message.isVoice() ||
                    message.isVideo() || message.isSticker()
                ) {
                    val kind = SearchLogic.attachmentKind(
                        message.isImage(), message.isVoice(),
                        message.isVideo(), message.isSticker()
                    )
                    if (kind != null &&
                        SearchLogic.matches(app.displayName(peer), trimmed)
                    ) {
                        media.add(
                            MediaHit(
                                message.id, false,
                                message.peerId(profile.id),
                                app.displayName(peer), kind,
                                message.createdMs
                            )
                        )
                    }
                    continue
                }
                val peerKey = peer.publicKey
                    .takeIf { it.isNotBlank() }
                    ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
                    ?: continue
                val decoded = app.chat.decryptEnvelope(message, peerKey) ?: continue
                // §159 F1: pats / call logs / share rows / edit rows
                // are system / data rows, never searchable text — the
                // same gate the group loop and the history page
                // already had; the 1:1 loop was missing it (§113's
                // edit-row skip now rides inside the shared gate).
                if (!SearchLogic.isSearchableRow(decoded)) continue
                val body = peerEditMap[message.id]?.body ?: decoded.body
                // §67 F3: matching still runs on the real body (a
                // spoiler stays findable), but the hit carries the
                // masked summary — the snippet never shows the
                // covered text.
                if (SearchLogic.matches(body, trimmed)) {
                    rows.add(
                        RecordRow.Peer(
                            RecordHit(
                                message, peer,
                                decoded.copy(body = body).previewSummary(spoilerMask),
                                // §159 F2: the link-ness is judged on
                                // the real body, never the masked
                                // summary above.
                                hasLink = SearchLogic.containsUrl(body)
                            )
                        )
                    )
                }
            }
            // Group records: same rules as the group history page —
            // recalled / pending / failed rows and pats / call logs
            // never become hits, undecryptable rows are skipped.
            val groupsById = myGroups.associateBy { it.id }
            val groupHits = mutableListOf<GroupRecordHit>()
            // §113: the group edit map, same shape as the
            // one-to-one pass above (edit rows are data rows, so
            // the loop below already skips them; targets match on
            // their edited text).
            val groupEditTargets = groupMessages.associate { message ->
                message.id to com.tuxunchat.android.data.MessageEditLogic.Target(
                    messageId = message.id,
                    senderId = message.senderId,
                    createdMs = message.createdMs,
                    isText = message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                    burnSeconds = message.burnSeconds,
                    recalledAt = message.recalledAt
                )
            }
            var groupEditScanned = 0
            val groupEditRows = groupMessages.mapNotNull { message ->
                if (++groupEditScanned % 64 == 0) currentCoroutineContext().ensureActive()
                if (message.msgType != com.tuxunchat.android.data.MessageRow.TYPE_TEXT ||
                    message.pending || message.failed || message.isRecalled
                ) {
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
            val groupEditMap = com.tuxunchat.android.data.MessageEditLogic
                .editsFor(groupEditTargets, groupEditRows)
            scanned = 0
            for (message in groupMessages) {
                if (++scanned % 64 == 0) currentCoroutineContext().ensureActive()
                if (message.pending || message.failed || message.isRecalled) continue
                val group = groupsById[message.groupId] ?: continue
                // §102.1: attachment rows match by group name, never decrypt.
                if (message.isImage() || message.isVoice() ||
                    message.isVideo() || message.isSticker()
                ) {
                    val kind = SearchLogic.attachmentKind(
                        message.isImage(), message.isVoice(),
                        message.isVideo(), message.isSticker()
                    )
                    if (kind != null &&
                        SearchLogic.matches(group.displayName, trimmed)
                    ) {
                        media.add(
                            MediaHit(
                                message.id, true, message.groupId,
                                group.displayName, kind, message.createdMs
                            )
                        )
                    }
                    continue
                }
                val decoded = app.groups.decryptEnvelope(message) ?: continue
                // §159 F1: pats / call logs / share rows / edit rows
                // are system / data rows, never searchable text — the
                // shared gate with the 1:1 loop (edit rows are data
                // rows too, skipped again below).
                if (!SearchLogic.isSearchableRow(decoded)) continue
                // §77 F1: poll/chain data rows are not records — a
                // chain join's body is the member's filled line and
                // must never surface here as a text hit.
                if (decoded.isGroupDataRow) continue
                // §113: a target matches and previews on its edited
                // text (edit rows are data rows, skipped above).
                val body = groupEditMap[message.id]?.body ?: decoded.body
                if (SearchLogic.matches(body, trimmed)) {
                    groupHits.add(
                        GroupRecordHit(
                            message, group.displayName, "",
                            decoded.copy(body = body).previewSummary(spoilerMask),
                            // §159 F2: the link-ness is judged on the
                            // real body, never the masked summary above.
                            hasLink = SearchLogic.containsUrl(body)
                        )
                    )
                }
            }
            if (groupHits.isNotEmpty()) {
                val senderIds = groupHits.map { it.message.senderId }.distinct()
                val senderProfiles =
                    (app.friends.loadProfiles(senderIds) as? RepoOutcome.Ok)
                        ?.value ?: emptyMap()
                for (hit in groupHits) {
                    val senderName = if (hit.message.senderId == profile.id) {
                        profile.shownName
                    } else {
                        DisplayNames.nameOrUnknown(
                            senderProfiles[hit.message.senderId]
                                ?.let { app.displayProfile(it).shownName }
                        )
                    }
                    rows.add(RecordRow.Group(hit.copy(senderName = senderName)))
                }
            }
            ScanResult(
                rows.sortedByDescending { it.createdMs },
                media.sortedByDescending { it.createdMs }
            )
        }
        recordHits = scan.records
        mediaHits = scan.media
        recordHitsQuery = trimmed
        searchingRecords = false
    }

    // Hits of a previous query never render under the current one.
    val visibleRecordHits =
        if (recordHitsQuery == trimmed) recordHits else emptyList()

    // Media hits share the record scan's query gate (§102.4).
    val visibleMediaHits =
        if (recordHitsQuery == trimmed) mediaHits else emptyList()
    val imageHits = remember(visibleMediaHits) {
        visibleMediaHits.filter { it.kind == SearchLogic.AttachmentKind.IMAGE }
    }
    val fileHits = remember(visibleMediaHits) {
        visibleMediaHits.filter { it.kind != SearchLogic.AttachmentKind.IMAGE }
    }
    // Link rows are text rows whose REAL body carries a URL
    // (§102.1, §159 F2): the row's hasLink was judged on the real
    // body at scan time, never on the spoiler-masked summary —
    // judging the summary would drop spoiler rows that carry a
    // link, while the records page's LINK category lists them.
    val linkHits = remember(visibleRecordHits) {
        visibleRecordHits.filter { it.hasLink }
    }

    val favoriteHits = remember(trimmed, favoriteEntries) {
        if (trimmed.isEmpty()) {
            emptyList()
        } else {
            favoriteEntries.filter { entry ->
                SearchLogic.matches(entry.body, trimmed) ||
                    SearchLogic.matches(entry.sourceName, trimmed) ||
                    SearchLogic.matches(entry.senderName, trimmed)
            }
        }
    }
    val showContacts = filter == SearchLogic.SearchFilter.ALL ||
        filter == SearchLogic.SearchFilter.CONTACTS
    val showMessages = filter == SearchLogic.SearchFilter.ALL ||
        filter == SearchLogic.SearchFilter.MESSAGES
    val showImages = filter == SearchLogic.SearchFilter.ALL ||
        filter == SearchLogic.SearchFilter.IMAGES
    val showFiles = filter == SearchLogic.SearchFilter.ALL ||
        filter == SearchLogic.SearchFilter.FILES
    val showLinks = filter == SearchLogic.SearchFilter.ALL ||
        filter == SearchLogic.SearchFilter.LINKS
    val showFavorites = filter == SearchLogic.SearchFilter.ALL ||
        filter == SearchLogic.SearchFilter.FAVORITES
    // While the record search for this query is still running, the
    // page shows a "searching" state — never "nothing found".
    val nothingFound = !searchingRecords &&
        (!showContacts || contactHits.isEmpty()) &&
        (!showMessages || visibleRecordHits.isEmpty()) &&
        (!showImages || imageHits.isEmpty()) &&
        (!showFiles || fileHits.isEmpty()) &&
        (!showLinks || linkHits.isEmpty()) &&
        (!showFavorites || favoriteHits.isEmpty())

    fun rememberAndGo(action: () -> Unit) {
        scope.launch { app.settings.rememberSearch(trimmed) }
        app.haptics.perform(HapticLevel.L1)
        action()
    }

    DetailScaffold(title = stringResource(R.string.search_title), onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.search_placeholder)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (trimmed.isNotEmpty()) {
                            scope.launch { app.settings.rememberSearch(trimmed) }
                        }
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .focusRequester(focusRequester)
            )
            if (trimmed.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                ) {
                    SearchLogic.SearchFilter.values().forEach { type ->
                        androidx.compose.material3.FilterChip(
                            selected = filter == type,
                            onClick = { filter = type },
                            label = { Text(stringResource(type.labelRes)) }
                        )
                    }
                }
            }
            when {
                trimmed.isEmpty() -> {
                    if (recentSearches.isEmpty()) {
                        EmptyState(
                            icon = Icons.Filled.Search,
                            title = stringResource(R.string.search_empty_title),
                            subtitle = stringResource(R.string.search_empty_sub)
                        )
                    } else {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    stringResource(R.string.search_recent),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                // §56 F5: recent searches can be cleared.
                                TextButton(
                                    onClick = {
                                        scope.launch { app.settings.clearRecentSearches() }
                                    }
                                ) {
                                    Text(stringResource(R.string.search_recent_clear))
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                recentSearches.forEach { recent ->
                                    AssistChip(
                                        onClick = { query = recent },
                                        label = { Text(recent) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.History,
                                                contentDescription = null
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                searchingRecords && contactHits.isEmpty() &&
                    favoriteHits.isEmpty() && visibleRecordHits.isEmpty() &&
                    imageHits.isEmpty() && fileHits.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            stringResource(R.string.search_searching),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                nothingFound -> EmptyState(
                    icon = Icons.Filled.Search,
                    title = if (filter == SearchLogic.SearchFilter.ALL) {
                        stringResource(R.string.search_none_title, trimmed)
                    } else {
                        // §102.3: say which type came up empty.
                        stringResource(
                            R.string.search_none_typed_title,
                            trimmed,
                            stringResource(filter.labelRes)
                        )
                    },
                    subtitle = stringResource(R.string.search_none_sub)
                )
                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    if (showContacts && contactHits.isNotEmpty()) {
                        item(key = "contacts-header") {
                            SectionHeader(
                                stringResource(R.string.search_contacts),
                                contactHits.size,
                                onClick = { filter = SearchLogic.SearchFilter.CONTACTS }
                            )
                        }
                        itemsIndexed(contactHits, key = { _, item -> "c-" + item.id }) { index, friend ->
                            Column {
                                                            ListItem(
                                headlineContent = {
                                    HighlightedText(text = friend.shownName, query = trimmed)
                                },
                                supportingContent = {
                                    Text(stringResource(R.string.me_username_line, friend.shownTChatId))
                                },
                                leadingContent = {
                                    AvatarBlock(
                                        displayName = friend.shownName,
                                        username = friend.username,
                                        size = 44,
                                        avatarPath = friend.avatarPath
                                    )
                                },
                                modifier = Modifier
                                    .animateItem()
                                    .clickableRow {
                                        rememberAndGo { onOpenFriendProfile(friend.id) }
                                    }
                            )
                                if (index < contactHits.lastIndex) {
                                    GroupDivider(72.dp)
                                }
                            }
                        }
                    }
                    if (showMessages && visibleRecordHits.isNotEmpty()) {
                        item(key = "records-header") {
                            SectionHeader(
                                stringResource(R.string.search_filter_messages),
                                visibleRecordHits.size,
                                onClick = { filter = SearchLogic.SearchFilter.MESSAGES }
                            )
                        }
                        itemsIndexed(visibleRecordHits, key = { _, item -> item.rowKey }) { index, row ->
                            Column {
                                RecordRowItem(
                                    row = row,
                                    app = app,
                                    profile = profile,
                                    friendFallback = friendFallback,
                                    timeLabels = timeLabels,
                                    zone = zone,
                                    trimmed = trimmed,
                                    rememberAndGo = ::rememberAndGo,
                                    onOpenChat = onOpenChat,
                                    onOpenGroupChat = onOpenGroupChat
                                )
                                if (index < visibleRecordHits.lastIndex) {
                                    GroupDivider(72.dp)
                                }
                            }
                        }
                    }
                    if (showImages && imageHits.isNotEmpty()) {
                        item(key = "images-header") {
                            SectionHeader(
                                stringResource(R.string.search_filter_images),
                                imageHits.size,
                                onClick = { filter = SearchLogic.SearchFilter.IMAGES }
                            )
                        }
                        itemsIndexed(imageHits, key = { _, item -> item.rowKey }) { index, hit ->
                            Column {
                                MediaRowItem(
                                    hit = hit,
                                    timeLabels = timeLabels,
                                    zone = zone,
                                    rememberAndGo = ::rememberAndGo,
                                    onOpenChat = onOpenChat,
                                    onOpenGroupChat = onOpenGroupChat
                                )
                                if (index < imageHits.lastIndex) {
                                    GroupDivider(72.dp)
                                }
                            }
                        }
                    }
                    if (showFiles && fileHits.isNotEmpty()) {
                        item(key = "files-header") {
                            SectionHeader(
                                stringResource(R.string.search_filter_files),
                                fileHits.size,
                                onClick = { filter = SearchLogic.SearchFilter.FILES }
                            )
                        }
                        itemsIndexed(fileHits, key = { _, item -> item.rowKey }) { index, hit ->
                            Column {
                                MediaRowItem(
                                    hit = hit,
                                    timeLabels = timeLabels,
                                    zone = zone,
                                    rememberAndGo = ::rememberAndGo,
                                    onOpenChat = onOpenChat,
                                    onOpenGroupChat = onOpenGroupChat
                                )
                                if (index < fileHits.lastIndex) {
                                    GroupDivider(72.dp)
                                }
                            }
                        }
                    }
                    if (showLinks && linkHits.isNotEmpty()) {
                        item(key = "links-header") {
                            SectionHeader(
                                stringResource(R.string.search_filter_links),
                                linkHits.size,
                                onClick = { filter = SearchLogic.SearchFilter.LINKS }
                            )
                        }
                        itemsIndexed(linkHits, key = { _, item -> item.rowKey }) { index, row ->
                            Column {
                                RecordRowItem(
                                    row = row,
                                    app = app,
                                    profile = profile,
                                    friendFallback = friendFallback,
                                    timeLabels = timeLabels,
                                    zone = zone,
                                    trimmed = trimmed,
                                    rememberAndGo = ::rememberAndGo,
                                    onOpenChat = onOpenChat,
                                    onOpenGroupChat = onOpenGroupChat
                                )
                                if (index < linkHits.lastIndex) {
                                    GroupDivider(72.dp)
                                }
                            }
                        }
                    }
                    if (showFavorites && favoriteHits.isNotEmpty()) {
                        item(key = "favorites-header") {
                            SectionHeader(
                                stringResource(com.tuxunchat.android.R.string.search_filter_favorites),
                                favoriteHits.size,
                                onClick = { filter = SearchLogic.SearchFilter.FAVORITES }
                            )
                        }
                        itemsIndexed(favoriteHits, key = { _, item -> "f-" + item.id }) { index, entry ->
                            Column {
                                                            ListItem(
                                headlineContent = {
                                    // §67 F3: a spoiler favorite's
                                    // hit shows the mask, not the
                                    // covered body it matched on.
                                    if (entry.spoiler.isNotBlank()) {
                                        Text(
                                            stringResource(
                                                com.tuxunchat.android.R.string
                                                    .chat_spoiler_preview
                                            )
                                        )
                                    } else {
                                        HighlightedText(
                                            text = entry.body.ifEmpty {
                                                entry.sourceName
                                            },
                                            query = trimmed
                                        )
                                    }
                                },
                                supportingContent = {
                                    Text(
                                        com.tuxunchat.android.data.FavoritesLogic
                                            .sourceLabel(entry)
                                    )
                                },
                                modifier = Modifier
                                    .animateItem()
                                    .clickableRow {
                                        if (entry.sourceKind ==
                                            com.tuxunchat.android.data.FavoriteEntry
                                                .SOURCE_PEER
                                        ) {
                                            rememberAndGo {
                                                onOpenChat(entry.sourceId)
                                            }
                                        }
                                    }
                            )
                                if (index < favoriteHits.lastIndex) {
                                    GroupDivider(16.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * One text record row (§56 F2/F3): the same rendering the messages
 * section used inline, shared with the links section (§102.2) so
 * both kinds of text hits jump to the message the same way.
 */
@Composable
private fun LazyItemScope.RecordRowItem(
    row: RecordRow,
    app: TuxunChatApp,
    profile: Profile,
    friendFallback: String,
    timeLabels: ChatLogic.TimeLabels,
    zone: ZoneId,
    trimmed: String,
    rememberAndGo: (() -> Unit) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenGroupChat: (String) -> Unit
) {
    when (row) {
        is RecordRow.Peer -> {
            val hit = row.hit
            val peer = hit.peer
            ListItem(
                headlineContent = {
                    Text(
                        peer?.let { app.displayName(it) } ?: friendFallback,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                supportingContent = {
                    HighlightedText(
                        text = SearchLogic.makeSnippet(hit.plain, trimmed),
                        query = trimmed,
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                leadingContent = {
                    AvatarBlock(
                        displayName = peer?.let { app.displayName(it) } ?: "?",
                        username = peer?.username ?: hit.message.peerId(profile.id),
                        size = 44,
                        avatarPath = peer?.avatarPath
                    )
                },
                trailingContent = {
                    Text(
                        ChatLogic.listTimeLabel(
                            hit.message.createdMs, zone,
                            System.currentTimeMillis(), timeLabels
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                modifier = Modifier
                    .animateItem()
                    .clickableRow {
                        rememberAndGo {
                            // §56 F3: land on the message
                            // itself, like the history pages.
                            ChatJumpBus.request(
                                isGroup = false,
                                conversationId = hit.message.peerId(profile.id),
                                messageId = hit.message.id
                            )
                            onOpenChat(hit.message.peerId(profile.id))
                        }
                    }
            )
        }
        is RecordRow.Group -> {
            val hit = row.hit
            ListItem(
                headlineContent = {
                    Text(
                        hit.groupName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                supportingContent = {
                    HighlightedText(
                        text = hit.senderName + ": " +
                            SearchLogic.makeSnippet(hit.plain, trimmed),
                        query = trimmed,
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                leadingContent = {
                    AvatarBlock(
                        displayName = hit.groupName,
                        username = hit.message.groupId,
                        size = 44
                    )
                },
                trailingContent = {
                    Text(
                        ChatLogic.listTimeLabel(
                            hit.message.createdMs, zone,
                            System.currentTimeMillis(), timeLabels
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                modifier = Modifier
                    .animateItem()
                    .clickableRow {
                        rememberAndGo {
                            ChatJumpBus.request(
                                isGroup = true,
                                conversationId = hit.message.groupId,
                                messageId = hit.message.id
                            )
                            onOpenGroupChat(hit.message.groupId)
                        }
                    }
            )
        }
    }
}

/**
 * One image / video / voice row (§102.2): the headline is the
 * conversation the attachment came from — the match key — with the
 * kind and the time beside it. Tapping jumps to the message, like
 * a record row.
 */
@Composable
private fun LazyItemScope.MediaRowItem(
    hit: MediaHit,
    timeLabels: ChatLogic.TimeLabels,
    zone: ZoneId,
    rememberAndGo: (() -> Unit) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenGroupChat: (String) -> Unit
) {
    val kindLabel = when (hit.kind) {
        SearchLogic.AttachmentKind.IMAGE ->
            stringResource(R.string.chat_image_desc)
        SearchLogic.AttachmentKind.VIDEO ->
            stringResource(R.string.chat_video_desc)
        SearchLogic.AttachmentKind.VOICE ->
            stringResource(R.string.search_media_voice)
    }
    val kindIcon = when (hit.kind) {
        SearchLogic.AttachmentKind.IMAGE -> Icons.Filled.Image
        SearchLogic.AttachmentKind.VIDEO -> Icons.Filled.Videocam
        SearchLogic.AttachmentKind.VOICE -> Icons.Filled.Mic
    }
    ListItem(
        headlineContent = {
            Text(
                hit.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = {
            Text(
                kindLabel,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingContent = {
            Icon(kindIcon, contentDescription = null)
        },
        trailingContent = {
            Text(
                ChatLogic.listTimeLabel(
                    hit.createdMs, zone,
                    System.currentTimeMillis(), timeLabels
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        modifier = Modifier
            .animateItem()
            .clickableRow {
                rememberAndGo {
                    ChatJumpBus.request(
                        isGroup = hit.isGroup,
                        conversationId = hit.conversationId,
                        messageId = hit.messageId
                    )
                    if (hit.isGroup) onOpenGroupChat(hit.conversationId)
                    else onOpenChat(hit.conversationId)
                }
            }
    )
}

/**
 * Section header with a hit count (§102.2): "好友（3）". Tapping
 * jumps to that type's filter; in single-type mode the header is
 * already that type, so [onClick] is only set in the grouped view.
 */
@Composable
private fun SectionHeader(
    text: String,
    count: Int,
    onClick: (() -> Unit)? = null
) {
    val base = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    Text(
        text = "$text（$count）",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = if (onClick != null) base.clickableRow(onClick) else base
    )
}

/** Text with every keyword occurrence bolded in the primary colour. */
@Composable
fun HighlightedText(
    text: String,
    query: String,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleMedium
) {
    val primary = MaterialTheme.colorScheme.primary
    val annotated = remember(text, query, primary) {
        buildAnnotatedString {
            for (segment in SearchLogic.splitHighlight(text, query)) {
                if (segment.highlighted) {
                    withStyle(SpanStyle(color = primary, fontWeight = FontWeight.Bold)) {
                        append(segment.text)
                    }
                } else {
                    append(segment.text)
                }
            }
        }
    }
    Text(text = annotated, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
