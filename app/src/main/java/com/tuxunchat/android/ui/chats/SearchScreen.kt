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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.LocalMessage
import com.tuxunchat.android.data.Profile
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class RecordHit(
    val message: LocalMessage,
    val peer: Profile?,
    val plain: String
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
    onBack: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    // Result filter (§18.14): all / contacts / records / favorites.
    var filter by remember { mutableStateOf(0) }
    val favoriteEntries by app.favorites.entries.collectAsState()
    val focusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val messages by app.chatStore.messages.collectAsState()
    val recentSearches by app.settings.recentSearches.collectAsState(initial = emptyList())
    var friendsById by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var recordHits by remember { mutableStateOf<List<RecordHit>>(emptyList()) }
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
                        SearchLogic.matches(it.username, trimmed)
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

    // Chat records: decrypt locally, match, newest first.
    LaunchedEffect(trimmed, messages, friendsById) {
        if (trimmed.isEmpty()) {
            recordHits = emptyList()
            recordHitsQuery = ""
            searchingRecords = false
            return@LaunchedEffect
        }
        searchingRecords = true
        recordHits = withContext(Dispatchers.Default) {
            val hits = mutableListOf<RecordHit>()
            for (message in messages) {
                if (message.isImage() || message.isVoice() || message.pending || message.failed) continue
                val peer = friendsById[message.peerId(profile.id)] ?: continue
                val peerKey = peer.publicKey
                    .takeIf { it.isNotBlank() }
                    ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
                    ?: continue
                val plain = app.chat.decryptEnvelope(message, peerKey)?.body ?: continue
                if (SearchLogic.matches(plain, trimmed)) {
                    hits.add(RecordHit(message, peer, plain))
                }
            }
            hits.sortedByDescending { it.message.createdMs }
        }
        recordHitsQuery = trimmed
        searchingRecords = false
    }

    // Hits of a previous query never render under the current one.
    val visibleRecordHits =
        if (recordHitsQuery == trimmed) recordHits else emptyList()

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
    val showContacts = filter == 0 || filter == 1
    val showRecords = filter == 0 || filter == 2
    val showFavorites = filter == 0 || filter == 3
    // While the record search for this query is still running, the
    // page shows a "searching" state — never "nothing found".
    val nothingFound = !searchingRecords &&
        (!showContacts || contactHits.isEmpty()) &&
        (!showRecords || visibleRecordHits.isEmpty()) &&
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
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    val labels = listOf(
                        stringResource(com.tuxunchat.android.R.string.search_filter_all),
                        stringResource(com.tuxunchat.android.R.string.search_filter_contacts),
                        stringResource(com.tuxunchat.android.R.string.search_filter_records),
                        stringResource(com.tuxunchat.android.R.string.search_filter_favorites)
                    )
                    labels.forEachIndexed { index, label ->
                        androidx.compose.material3.FilterChip(
                            selected = filter == index,
                            onClick = { filter = index },
                            label = { Text(label) }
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
                            Text(
                                stringResource(R.string.search_recent),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
                    favoriteHits.isEmpty() && visibleRecordHits.isEmpty() -> Box(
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
                    title = stringResource(R.string.search_none_title, trimmed),
                    subtitle = stringResource(R.string.search_none_sub)
                )
                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    if (showContacts && contactHits.isNotEmpty()) {
                        item(key = "contacts-header") {
                            SectionHeader(stringResource(R.string.search_contacts))
                        }
                        itemsIndexed(contactHits, key = { _, item -> "c-" + item.id }) { index, friend ->
                            Column {
                                                            ListItem(
                                headlineContent = {
                                    HighlightedText(text = friend.shownName, query = trimmed)
                                },
                                supportingContent = {
                                    Text(stringResource(R.string.me_username_line, friend.username))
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
                    if (showRecords && visibleRecordHits.isNotEmpty()) {
                        item(key = "records-header") {
                            SectionHeader(stringResource(R.string.search_records))
                        }
                        itemsIndexed(visibleRecordHits, key = { _, item -> "r-" + item.message.id }) { index, hit ->
                            val peer = hit.peer
                            Column {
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
                                            onOpenChat(hit.message.peerId(profile.id))
                                        }
                                    }
                            )
                                if (index < visibleRecordHits.lastIndex) {
                                    GroupDivider(72.dp)
                                }
                            }
                        }
                    }
                    if (showFavorites && favoriteHits.isNotEmpty()) {
                        item(key = "favorites-header") {
                            SectionHeader(stringResource(com.tuxunchat.android.R.string.search_filter_favorites))
                        }
                        itemsIndexed(favoriteHits, key = { _, item -> "f-" + item.id }) { index, entry ->
                            Column {
                                                            ListItem(
                                headlineContent = {
                                    HighlightedText(
                                        text = entry.body.ifEmpty {
                                            entry.sourceName
                                        },
                                        query = trimmed
                                    )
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

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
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
