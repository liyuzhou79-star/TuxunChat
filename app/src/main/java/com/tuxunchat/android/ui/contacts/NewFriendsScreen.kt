package com.tuxunchat.android.ui.contacts

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Friendship
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.launch
import androidx.compose.material3.Card
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.GroupDivider

private data class RequestRow(
    val friendship: Friendship,
    val other: Profile
)

private sealed interface NewFriendsUi {
    data object Loading : NewFriendsUi
    data class Failed(val message: String) : NewFriendsUi
    data class Loaded(
        val incoming: List<RequestRow>,
        val outgoing: List<RequestRow>
    ) : NewFriendsUi
}

@Composable
fun NewFriendsScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    onOpenFriendProfile: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<NewFriendsUi>(NewFriendsUi.Loading) }
    // Ids I just accepted: their rows stay visible, flipped to stringResource(R.string.contacts_added).
    var justAccepted by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busyId by remember { mutableStateOf<String?>(null) }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    val cannotLoadText = stringResource(R.string.contacts_cannot_load_requests)
    val notConfiguredText = stringResource(R.string.contacts_not_configured)
    val nowFriendsText = stringResource(R.string.contacts_now_friends)
    val rejectedText = stringResource(R.string.contacts_rejected)
    val withdrawnText = stringResource(R.string.contacts_withdrawn)

    suspend fun load() {
        when (val outcome = app.friends.loadFriendships()) {
            is RepoOutcome.Ok -> {
                val rows = outcome.value
                val ids = rows.flatMap { listOf(it.requesterId, it.addresseeId) }
                    .filter { it != myProfile.id }
                when (val profiles = app.friends.loadProfiles(ids)) {
                    is RepoOutcome.Ok -> {
                        val map = profiles.value
                        fun rowsOf(list: List<Friendship>): List<RequestRow> =
                            list.mapNotNull { f ->
                                map[f.otherId(myProfile.id)]?.let { RequestRow(f, it) }
                            }
                        val incomingRows =
                            rowsOf(Relations.incomingRequests(myProfile.id, rows))
                        // §136.1 F1: rows I just accepted stay visible,
                        // flipped to "已添加" — a realtime reload would
                        // otherwise drop them the moment the accept
                        // lands (they are no longer pending).
                        val acceptedRows = rows.filter {
                            it.status == Friendship.STATUS_ACCEPTED &&
                                it.otherId(myProfile.id) in justAccepted
                        }.mapNotNull { f ->
                            map[f.otherId(myProfile.id)]?.let { RequestRow(f, it) }
                        }
                        // §66 F3: the request list has been seen —
                        // the posted request notifications are
                        // stale now and go with the viewing, the
                        // same rule as opening a chat (§53).
                        for (row in incomingRows) {
                            app.interactionNotifier.cancel(
                                com.tuxunchat.android.util.InteractionNotifier
                                    .Kind.FRIEND_REQUEST,
                                row.other.id
                            )
                        }
                        ui = NewFriendsUi.Loaded(
                            incoming = incomingRows + acceptedRows,
                            outgoing = rowsOf(Relations.outgoingRequests(myProfile.id, rows))
                        )
                    }
                    is RepoOutcome.Failed -> ui = NewFriendsUi.Failed(profiles.message)
                    RepoOutcome.NotConfigured -> ui = NewFriendsUi.Failed(cannotLoadText)
                }
            }
            is RepoOutcome.Failed -> ui = NewFriendsUi.Failed(outcome.message)
            RepoOutcome.NotConfigured -> ui = NewFriendsUi.Failed(cannotLoadText)
        }
    }

    // Audit U11: an Error (not just an Exception) escaping an entry
    // load used to crash the whole page; land in the failed state
    // with a retry instead (the moments page set this precedent).
    LaunchedEffect(Unit) {
        try {
            load()
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ui = NewFriendsUi.Failed(cannotLoadText)
        }
    }

    // §136.1 F1: a request that arrives — or is answered or
    // withdrawn elsewhere — while this page is open reloads the
    // list. The bottom-nav badge already did this (MainScreen
    // C11: the same counter), the open page did not, so a new
    // request only surfaced on re-entry.
    val friendshipChanges by app.chat.friendshipChanges.collectAsState()
    LaunchedEffect(friendshipChanges) {
        if (friendshipChanges == 0) return@LaunchedEffect
        try {
            load()
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
    }

    fun accept(row: RequestRow) {
        busyId = row.other.id
        scope.launch {
            when (val outcome = app.friends.acceptRequest(row.other.id)) {
                is RepoOutcome.Ok -> {
                    app.haptics.perform(HapticLevel.L3)
                    toast(nowFriendsText.format(app.displayName(row.other)))
                    justAccepted = justAccepted + row.other.id
                }
                is RepoOutcome.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast(outcome.message)
                }
                RepoOutcome.NotConfigured -> toast(notConfiguredText)
            }
            busyId = null
        }
    }

    fun remove(row: RequestRow, doneText: String) {
        busyId = row.other.id
        scope.launch {
            when (val outcome = app.friends.removeRelation(row.other.id)) {
                is RepoOutcome.Ok -> {
                    app.haptics.perform(HapticLevel.L2)
                    toast(doneText)
                    load()
                }
                is RepoOutcome.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    toast(outcome.message)
                }
                RepoOutcome.NotConfigured -> toast(notConfiguredText)
            }
            busyId = null
        }
    }

    DetailScaffold(title = stringResource(R.string.contacts_new_title), onBack = onBack) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (val state = ui) {
                NewFriendsUi.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                is NewFriendsUi.Failed -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = state.message,
                    subtitle = stringResource(R.string.contacts_check_network),
                    buttonText = stringResource(R.string.common_retry),
                    onButton = {
                        ui = NewFriendsUi.Loading
                        scope.launch { load() }
                    }
                )
                is NewFriendsUi.Loaded -> {
                    if (state.incoming.isEmpty() && state.outgoing.isEmpty()) {
                        EmptyState(
                            icon = Icons.Filled.PersonAdd,
                            title = stringResource(R.string.contacts_empty_title),
                            subtitle = stringResource(R.string.contacts_empty_sub)
                        )
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(vertical = 8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (state.incoming.isNotEmpty()) {
                                item {
                                    SectionTitle(stringResource(R.string.contacts_received))
                                }
                                item(key = "incoming-card") {
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp)
                                    ) {
                                        Column {
                                            state.incoming.forEachIndexed { index, row ->
                                                val accepted = row.other.id in justAccepted
                                                IncomingRow(
                                                    app = app,
                                                    row = row,
                                                    accepted = accepted,
                                                    busy = busyId == row.other.id,
                                                    onAccept = { accept(row) },
                                                    onReject = { remove(row, rejectedText) },
                                                    onOpen = { onOpenFriendProfile(row.other.id) }
                                                )
                                                if (index < state.incoming.lastIndex) {
                                                    GroupDivider(72.dp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (state.outgoing.isNotEmpty()) {
                                item {
                                    SectionTitle(stringResource(R.string.contacts_sent))
                                }
                                item(key = "outgoing-card") {
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp)
                                    ) {
                                        Column {
                                            state.outgoing.forEachIndexed { index, row ->
                                                OutgoingRow(
                                                    app = app,
                                                    row = row,
                                                    busy = busyId == row.other.id,
                                                    onWithdraw = { remove(row, withdrawnText) },
                                                    onOpen = { onOpenFriendProfile(row.other.id) }
                                                )
                                                if (index < state.outgoing.lastIndex) {
                                                    GroupDivider(72.dp)
                                                }
                                            }
                                        }
                                    }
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
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
private fun IncomingRow(
    app: TuxunChatApp,
    row: RequestRow,
    accepted: Boolean,
    busy: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    ListItem(
        colors = CardRowColors(),
        headlineContent = { Text(app.displayName(row.other)) },
        supportingContent = {
            Text(
                if (accepted) stringResource(R.string.contacts_now_friends_short) else stringResource(R.string.me_username_line, row.other.shownTChatId)
            )
        },
        leadingContent = {
            AvatarBlock(
                displayName = app.displayName(row.other),
                username = row.other.username,
                size = 48,
                avatarPath = row.other.avatarPath
            )
        },
        trailingContent = {
            AnimatedVisibility(
                visible = !accepted,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                androidx.compose.foundation.layout.Row {
                    TextButton(onClick = onReject, enabled = !busy) { Text(stringResource(R.string.contacts_reject)) }
                    Button(onClick = onAccept, enabled = !busy) { Text(stringResource(R.string.contacts_accept)) }
                }
            }
            AnimatedVisibility(
                visible = accepted,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Text(
                    stringResource(R.string.contacts_added),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        modifier = modifier.clickableRow {
            app.haptics.perform(HapticLevel.L1)
            onOpen()
        }
    )
}

@Composable
private fun OutgoingRow(
    app: TuxunChatApp,
    row: RequestRow,
    busy: Boolean,
    onWithdraw: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    ListItem(
        colors = CardRowColors(),
        headlineContent = { Text(app.displayName(row.other)) },
        supportingContent = { Text(stringResource(R.string.me_username_line, row.other.shownTChatId)) },
        leadingContent = {
            AvatarBlock(
                displayName = app.displayName(row.other),
                username = row.other.username,
                size = 48,
                avatarPath = row.other.avatarPath
            )
        },
        trailingContent = {
            androidx.compose.foundation.layout.Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.contacts_waiting_short),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = onWithdraw, enabled = !busy) { Text(stringResource(R.string.contacts_withdraw)) }
            }
        },
        modifier = modifier.clickableRow {
            app.haptics.perform(HapticLevel.L1)
            onOpen()
        }
    )
}
