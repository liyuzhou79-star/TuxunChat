package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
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
    val focusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val messages by app.chatStore.messages.collectAsState()
    val recentSearches by app.settings.recentSearches.collectAsState(initial = emptyList())
    var friendsById by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var recordHits by remember { mutableStateOf<List<RecordHit>>(emptyList()) }
    val zone = remember { ZoneId.systemDefault() }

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

    // Chat records: decrypt locally, match, newest first.
    LaunchedEffect(trimmed, messages, friendsById) {
        if (trimmed.isEmpty()) {
            recordHits = emptyList()
            return@LaunchedEffect
        }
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
    }

    fun rememberAndGo(action: () -> Unit) {
        scope.launch { app.settings.rememberSearch(trimmed) }
        app.haptics.perform(HapticLevel.L1)
        action()
    }

    DetailScaffold(title = "搜一搜", onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索联系人、聊天记录") },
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
            when {
                trimmed.isEmpty() -> {
                    if (recentSearches.isEmpty()) {
                        EmptyState(
                            icon = Icons.Filled.Search,
                            title = "搜点什么试试",
                            subtitle = "能搜联系人的名字，也能搜你们聊过的话——在本机解密后搜，不经过服务器"
                        )
                    } else {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "最近搜索",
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
                contactHits.isEmpty() && recordHits.isEmpty() -> EmptyState(
                    icon = Icons.Filled.Search,
                    title = "没有找到「$trimmed」",
                    subtitle = "换个词试试，或者先去聊几句，记录攒起来就好搜了"
                )
                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    if (contactHits.isNotEmpty()) {
                        item(key = "contacts-header") {
                            SectionHeader("联系人")
                        }
                        items(contactHits, key = { "c-" + it.id }) { friend ->
                            ListItem(
                                headlineContent = {
                                    HighlightedText(text = friend.shownName, query = trimmed)
                                },
                                supportingContent = {
                                    Text("用户名：${friend.username}")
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
                        }
                    }
                    if (recordHits.isNotEmpty()) {
                        item(key = "records-header") {
                            SectionHeader("聊天记录")
                        }
                        items(recordHits, key = { "r-" + it.message.id }) { hit ->
                            val peer = hit.peer
                            ListItem(
                                headlineContent = {
                                    Text(
                                        peer?.let { app.displayName(it) } ?: "好友",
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
                                            hit.message.createdMs, zone, System.currentTimeMillis()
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
