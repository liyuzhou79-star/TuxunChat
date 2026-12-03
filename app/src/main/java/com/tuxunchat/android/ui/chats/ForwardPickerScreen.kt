package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.ForwardBus
import com.tuxunchat.android.data.ForwardSource
import com.tuxunchat.android.data.ForwardTarget
import com.tuxunchat.android.data.Friendship
import com.tuxunchat.android.data.GroupRow
import com.tuxunchat.android.data.displayName
import com.tuxunchat.android.data.GroupsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.GroupAvatar
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch

private sealed interface PickerUi {
    data object Loading : PickerUi
    data object NoSource : PickerUi
    data class Failed(val message: String) : PickerUi
    data object Ready : PickerUi
}

/**
 * Forward target picker (design card §12.3): friends and my groups,
 * multi-select, then the [com.tuxunchat.android.data.Forwarder]
 * re-encrypts the stashed message for each chosen conversation.
 * One target failing never blocks the others; the result is summed
 * up in a snackbar before returning.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForwardPickerScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    onDone: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    // Multi-select forwarding (§13.5) stashes a list; the long-press
    // path stashes a single source. The list wins when present.
    val sources = remember {
        ForwardBus.sources.ifEmpty { listOfNotNull(ForwardBus.source) }
    }
    val source = sources.firstOrNull()
    // §85.3: the multi-select forward may have filtered transfer
    // cards out — read the count once here, then clear the bus so
    // the next forward starts clean.
    val skippedTransfers = remember {
        ForwardBus.skippedTransferCount
    }
    // §86.1: the same, for packet cards filtered out of a
    // multi-select forward.
    val skippedPackets = remember {
        ForwardBus.skippedPacketCount
    }
    // §112.1: merged forwarding stashes one draft instead of a
    // source list. Merged mode wins when both are set — the two
    // modes are mutually exclusive by construction (multiForward
    // never touches the draft, multiMergeForward clears sources),
    // but the picker trusts the draft first either way.
    val mergedDraft = remember { ForwardBus.mergedDraft }
    val isMerged = mergedDraft != null
    // §112.1: the same, for rows the merged-forward classifier
    // filtered out (or merged records filtered out of a
    // one-by-one forward).
    val skippedMerge = remember {
        ForwardBus.skippedMergeCount
    }
    LaunchedEffect(Unit) {
        ForwardBus.skippedTransferCount = 0
        ForwardBus.skippedPacketCount = 0
        ForwardBus.skippedMergeCount = 0
    }

    var ui by remember { mutableStateOf<PickerUi>(PickerUi.Loading) }
    var friends by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var groups by remember { mutableStateOf<List<GroupRow>>(emptyList()) }
    var groupMembers by remember { mutableStateOf<Map<String, List<Profile>>>(emptyMap()) }
    var selectedPeers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedGroups by remember { mutableStateOf<Set<String>>(emptySet()) }
    var query by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val notConfiguredText = stringResource(R.string.contacts_not_configured)
    val noneFailedText = stringResource(R.string.picker_forward_none_failed)
    val partialText = stringResource(R.string.picker_forward_partial)
    val loadFailedText = stringResource(R.string.common_load_failed)

    suspend fun load() {
        if (source == null && mergedDraft == null) {
            ui = PickerUi.NoSource
            return
        }
        when (val fr = app.friends.loadFriendships()) {
            is RepoOutcome.Ok -> {
                val friendIds = fr.value
                    .filter { it.status == Friendship.STATUS_ACCEPTED }
                    .map { it.otherId(myProfile.id) }
                val profiles = app.friends.loadProfiles(friendIds)
                friends = if (profiles is RepoOutcome.Ok) {
                    friendIds.mapNotNull { profiles.value[it] }
                        .map { app.displayProfile(it) }
                        .sortedBy { it.shownName }
                } else {
                    emptyList()
                }
            }
            is RepoOutcome.Failed -> {
                ui = PickerUi.Failed(fr.message)
                return
            }
            RepoOutcome.NotConfigured -> {
                ui = PickerUi.Failed(notConfiguredText)
                return
            }
        }
        when (val gr = app.groups.refreshMyGroups()) {
            is GroupsOutcome.Ok -> {
                groups = gr.value
                // Member profiles for the collage avatars; best effort.
                val memberMap = mutableMapOf<String, List<Profile>>()
                for (group in gr.value) {
                    val members = app.groups.loadMembers(group.id)
                    if (members is GroupsOutcome.Ok) {
                        val loaded = app.friends.loadProfiles(
                            members.value.map { it.userId }
                        )
                        if (loaded is RepoOutcome.Ok) {
                            memberMap[group.id] = members.value.mapNotNull {
                                loaded.value[it.userId]
                            }
                        }
                    }
                }
                groupMembers = memberMap
            }
            else -> groups = emptyList()
        }
        ui = PickerUi.Ready
    }

    // Audit U11: an Error (not just an Exception) escaping an entry
    // load used to crash the whole page; land in the failed state
    // with a retry instead (the moments page set this precedent).
    LaunchedEffect(Unit) {
        try {
            load()
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ui = PickerUi.Failed(loadFailedText)
        }
    }

    val selectedCount = selectedPeers.size + selectedGroups.size

    // §62 F6: (message × target) pairs that already landed in
    // this picker session. A partial failure keeps the sources
    // and the selection so the user can retry — without this
    // record the retry would re-send the pairs that already
    // succeeded and duplicate them in the target conversations.
    val completedPairs = remember { mutableSetOf<String>() }

    fun pairKey(source: ForwardSource, targetKey: String): String {
        val messageId = when (source) {
            is ForwardSource.Peer -> source.message.id
            is ForwardSource.Group -> source.message.id
        }
        return "$messageId→$targetKey"
    }

    fun sendAll() {
        if (sources.isEmpty() && mergedDraft == null) return
        sending = true
        scope.launch {
            var okCount = 0
            var failCount = 0
            if (mergedDraft != null) {
                // §112.1: one merged send per target — the record
                // is a single message, not one send per item. The
                // pair key is keyed on the draft id so a retry
                // never re-sends a target that already got it.
                val draft = mergedDraft
                for (peerId in selectedPeers) {
                    val key = "merged:${draft.id}→peer:$peerId"
                    if (key in completedPairs) continue
                    if (app.forwarder.forwardMerged(draft, ForwardTarget.Peer(peerId))) {
                        completedPairs += key
                        okCount++
                    } else {
                        failCount++
                    }
                }
                for (groupId in selectedGroups) {
                    val key = "merged:${draft.id}→group:$groupId"
                    if (key in completedPairs) continue
                    if (app.forwarder.forwardMerged(draft, ForwardTarget.Group(groupId))) {
                        completedPairs += key
                        okCount++
                    } else {
                        failCount++
                    }
                }
            } else {
                for (peerId in selectedPeers) {
                    for (src in sources) {
                        val key = pairKey(src, "peer:$peerId")
                        if (key in completedPairs) continue
                        if (app.forwarder.forward(src, ForwardTarget.Peer(peerId))) {
                            completedPairs += key
                            okCount++
                        } else {
                            failCount++
                        }
                    }
                }
                for (groupId in selectedGroups) {
                    for (src in sources) {
                        val key = pairKey(src, "group:$groupId")
                        if (key in completedPairs) continue
                        if (app.forwarder.forward(src, ForwardTarget.Group(groupId))) {
                            completedPairs += key
                            okCount++
                        } else {
                            failCount++
                        }
                    }
                }
            }
            sending = false
            when {
                failCount == 0 -> {
                    app.haptics.perform(HapticLevel.L2)
                    ForwardBus.source = null
                    ForwardBus.sources = emptyList()
                    // §112.1: the draft is spent — a second picker
                    // open must not re-send the same record.
                    ForwardBus.mergedDraft = null
                    onDone()
                }
                okCount == 0 -> {
                    app.haptics.perform(HapticLevel.L4)
                    snackbar.showSnackbar(noneFailedText)
                }
                else -> {
                    app.haptics.perform(HapticLevel.L4)
                    snackbar.showSnackbar(partialText.format(okCount, failCount))
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (isMerged) {
                                R.string.merge_forward_title
                            } else {
                                R.string.picker_forward_title
                            }
                        )
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                }
            )
        },
        bottomBar = {
            if (ui == PickerUi.Ready && (friends.isNotEmpty() || groups.isNotEmpty())) {
                Button(
                    onClick = { sendAll() },
                    enabled = selectedCount > 0 && !sending,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Icon(Icons.Filled.Send, contentDescription = null)
                    Text(
                        if (sending) stringResource(R.string.picker_forward_sending) else stringResource(R.string.picker_forward_send, selectedCount),
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (val state = ui) {
                PickerUi.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                PickerUi.NoSource -> EmptyState(
                    icon = Icons.Filled.Send,
                    title = stringResource(R.string.picker_forward_no_source_title),
                    subtitle = stringResource(R.string.picker_forward_no_source_sub),
                    buttonText = stringResource(R.string.common_back),
                    onButton = onBack
                )
                is PickerUi.Failed -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = state.message,
                    subtitle = stringResource(R.string.contacts_check_network),
                    buttonText = stringResource(R.string.common_retry),
                    onButton = {
                        ui = PickerUi.Loading
                        scope.launch { load() }
                    }
                )
                PickerUi.Ready -> if (friends.isEmpty() && groups.isEmpty()) {
                    EmptyState(
                        icon = Icons.Filled.PersonOff,
                        title = stringResource(R.string.picker_forward_no_targets_title),
                        subtitle = stringResource(R.string.picker_forward_no_targets_sub),
                        buttonText = stringResource(R.string.common_back),
                        onButton = onBack
                    )
                } else {
                    // §59.9: search filters the visible rows;
                    // selections live in id sets and survive it.
                    val shownFriends = friends.filter { friend ->
                        query.isBlank() ||
                            com.tuxunchat.android.util.Pinyin.matches(
                                query, friend.shownName
                            ) ||
                            friend.username.contains(query.trim(), ignoreCase = true) ||
                            friend.shownTChatId.contains(query.trim(), ignoreCase = true)
                    }
                    val shownGroups = groups.filter { group ->
                        query.isBlank() ||
                            com.tuxunchat.android.util.Pinyin.matches(
                                query, group.displayName
                            )
                    }
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        // §85.3: the multi-select forward filtered
                        // transfer cards out — one line says how many.
                        if (skippedTransfers > 0) {
                            item(key = "forward-skipped-transfers") {
                                Text(
                                    stringResource(
                                        R.string.tcpay_forward_skipped_some,
                                        skippedTransfers
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp, vertical = 8.dp
                                    )
                                )
                            }
                        }
                        // §86.1: the same, for packet cards.
                        if (skippedPackets > 0) {
                            item(key = "forward-skipped-packets") {
                                Text(
                                    stringResource(
                                        R.string.tcpay_packet_forward_skipped_some,
                                        skippedPackets
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp, vertical = 8.dp
                                    )
                                )
                            }
                        }
                        // §112.1: the same, for rows the merged
                        // classifier filtered out — and for merged
                        // records filtered out of a one-by-one
                        // forward. Shown in both modes.
                        if (skippedMerge > 0) {
                            item(key = "forward-skipped-merge") {
                                Text(
                                    stringResource(
                                        R.string.merge_forward_skipped_some,
                                        skippedMerge
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp, vertical = 8.dp
                                    )
                                )
                            }
                        }
                        item(key = "picker-search") {
                            androidx.compose.material3.OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                placeholder = {
                                    Text(stringResource(R.string.picker_search_hint))
                                },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                        if (shownFriends.isNotEmpty()) {
                            item(key = "friends-header") {
                                Text(
                                    stringResource(R.string.picker_forward_friends),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp, vertical = 12.dp
                                    )
                                )
                            }
                            itemsIndexed(shownFriends, key = { _, item -> "peer-${item.id}" }) { index, friend ->
                                Column {
                                                                    ListItem(
                                    headlineContent = { Text(friend.shownName) },
                                    supportingContent = { Text(stringResource(R.string.me_username_line, friend.shownTChatId)) },
                                    leadingContent = {
                                        AvatarBlock(
                                            displayName = friend.shownName,
                                            username = friend.username,
                                            size = 44,
                                            avatarPath = friend.avatarPath
                                        )
                                    },
                                    trailingContent = {
                                        Checkbox(
                                            checked = friend.id in selectedPeers,
                                            onCheckedChange = null
                                        )
                                    },
                                    modifier = Modifier.clickableRow {
                                        app.haptics.perform(HapticLevel.L1)
                                        selectedPeers = if (friend.id in selectedPeers) {
                                            selectedPeers - friend.id
                                        } else {
                                            selectedPeers + friend.id
                                        }
                                    }
                                )
                                    if (index < shownFriends.lastIndex) {
                                        GroupDivider(72.dp)
                                    }
                                }
                            }
                        }
                        if (shownGroups.isNotEmpty()) {
                            item(key = "groups-header") {
                                Text(
                                    stringResource(R.string.picker_forward_groups),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp, vertical = 12.dp
                                    )
                                )
                            }
                            itemsIndexed(shownGroups, key = { _, item -> "group-${item.id}" }) { index, group ->
                                Column {
                                                                    ListItem(
                                    headlineContent = { Text(group.displayName) },
                                    leadingContent = {
                                        val members = groupMembers[group.id]
                                        if (members != null) {
                                            GroupAvatar(members = members, size = 44)
                                        } else {
                                            Icon(
                                                Icons.Filled.Groups,
                                                contentDescription = null
                                            )
                                        }
                                    },
                                    trailingContent = {
                                        Checkbox(
                                            checked = group.id in selectedGroups,
                                            onCheckedChange = null
                                        )
                                    },
                                    modifier = Modifier.clickableRow {
                                        app.haptics.perform(HapticLevel.L1)
                                        selectedGroups = if (group.id in selectedGroups) {
                                            selectedGroups - group.id
                                        } else {
                                            selectedGroups + group.id
                                        }
                                    }
                                )
                                    if (index < shownGroups.lastIndex) {
                                        GroupDivider(72.dp)
                                    }
                                }
                            }
                        }
                        item(key = "tail") {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    stringResource(R.string.picker_forward_note),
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
}
